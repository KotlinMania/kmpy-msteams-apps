// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/app_oauth.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.HTTPStatusError
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.kmpy.lang.pyUse
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInFailureInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInTokenExchangeInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInVerifyStateInvokeActivity
import io.github.kotlinmania.msteams.api.clients.user.ExchangeUserTokenParams
import io.github.kotlinmania.msteams.api.clients.user.GetUserTokenParams
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.api.models.token.TokenResponse
import io.github.kotlinmania.msteams.api.models.tokenexchange.TokenExchangeInvokeResponse
import io.github.kotlinmania.msteams.api.models.tokenexchange.TokenExchangeRequest
import io.github.kotlinmania.msteams.apps.diagnostics.APP_ATTRIBUTE_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_ERROR_TYPES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_OPERATIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_RESULTS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_SPAN_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.getTracer
import io.github.kotlinmania.msteams.apps.diagnostics.recordException
import io.github.kotlinmania.msteams.apps.diagnostics.recordOauthError
import io.github.kotlinmania.msteams.apps.diagnostics.recordOauthOperation
import io.github.kotlinmania.msteams.apps.events.SignInEvent
import io.github.kotlinmania.msteams.apps.events.SignInFailureEvent
import io.github.kotlinmania.msteams.apps.routing.ActivityContext
import io.github.kotlinmania.msteams.common.events.EventEmitter

private val logger: PyLogger = PyLogging.getLogger("apps.app_oauth")

/**
 * Default OAuth invoke handlers (`signin/tokenExchange`, `signin/verifyState`, `signin/failure`)
 * with multi-connection routing and token-exchange deduplication.
 */
class OauthHandlers(
    private val defaultConnectionName: String,
    private val eventEmitter: EventEmitter<CharSequence>,
    private val oauthRegistry: OAuthFlowRegistry = OAuthFlowRegistry(),
) {
    private val completedExchanges: LinkedHashMap<String, Double> = LinkedHashMap()

    suspend fun signInTokenExchange(
        ctx: ActivityContext<SignInTokenExchangeInvokeActivity>,
    ): InvokeResponse<TokenExchangeInvokeResponse?> {
        val activity = ctx.activity
        val exchangeId = activity.value.id
        val connectionName = normalizeConnectionName(activity.value.connectionName)
        val startedAt = PyTime.perfCounter()
        var result = APP_OAUTH_RESULTS.failure

        return try {
            getTracer()
                .startAsCurrentSpan(
                    APP_SPAN_NAMES.oauth,
                    recordException = false,
                    setStatusOnException = false,
                ).pyUse { span ->
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthConnection, connectionName)
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthOperation, APP_OAUTH_OPERATIONS.tokenExchange)

                    val dedupKey = "${activity.conversation.id}:$exchangeId"
                    pruneLocalCompleted()
                    if (dedupKey in completedExchanges || hasCompletedTokenExchange(ctx.state, exchangeId)) {
                        result = APP_OAUTH_RESULTS.duplicate
                        span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                        span.setAttribute(APP_ATTRIBUTE_NAMES.invokeResponseStatus, 200)
                        return@pyUse InvokeResponse(status = 200, body = null)
                    }

                    val token: TokenResponse =
                        try {
                            ctx.api.users.exchangeToken(
                                ExchangeUserTokenParams(
                                    channelId = activity.channelId,
                                    userId = activity.from.id,
                                    connectionName = connectionName,
                                    exchangeRequest = TokenExchangeRequest(token = activity.value.token),
                                ),
                            )
                        } catch (e: HTTPStatusError) {
                            val status = e.response.statusCode
                            val errorType = APP_OAUTH_ERROR_TYPES.httpError
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthErrorType, errorType)
                            recordException(span, e)
                            recordOauthError(connectionName, APP_OAUTH_OPERATIONS.tokenExchange, errorType)
                            val responseStatus = if (status in listOf(400, 404, 412)) 412 else status
                            span.setAttribute(APP_ATTRIBUTE_NAMES.invokeResponseStatus, responseStatus)
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                            return@pyUse InvokeResponse(
                                status = responseStatus,
                                body =
                                    TokenExchangeInvokeResponse(
                                        id = exchangeId,
                                        connectionName = connectionName,
                                        failureDetail = e.message ?: "Token exchange failed",
                                    ),
                            )
                        } catch (e: Exception) {
                            val errorType = APP_OAUTH_ERROR_TYPES.exception
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthErrorType, errorType)
                            recordException(span, e)
                            recordOauthError(connectionName, APP_OAUTH_OPERATIONS.tokenExchange, errorType)
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                            throw e
                        }

                    completedExchanges[dedupKey] = PyTime.time()
                    recordCompletedTokenExchange(ctx.state, exchangeId)
                    oauthRegistry.clearPending(ctx, connectionName)
                    ctx.isSignedIn = true
                    ctx.userToken = token.token

                    val event =
                        SignInEvent(
                            activityCtx = ctx,
                            tokenResponse = token,
                            connectionName = connectionName,
                        )
                    result = APP_OAUTH_RESULTS.success
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                    span.setAttribute(APP_ATTRIBUTE_NAMES.invokeResponseStatus, 200)
                    eventEmitter.emitAsync("sign_in", event)
                    val flow = oauthRegistry.get(connectionName)
                    if (flow != null) {
                        flow.invokeSigninHandlers(event)
                        if (flow.hasSigninHandlers()) {
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthCallbackInvoked, true)
                        }
                    }
                    InvokeResponse(status = 200, body = null)
                }
        } finally {
            recordOauthOperation(
                connectionName,
                APP_OAUTH_OPERATIONS.tokenExchange,
                result,
                (PyTime.perfCounter() - startedAt) * 1000.0,
            )
        }
    }

    suspend fun signInVerifyState(
        ctx: ActivityContext<SignInVerifyStateInvokeActivity>,
    ): InvokeResponse<Any?> {
        val stateCode = ctx.activity.value.state
        if (stateCode.isNullOrEmpty()) {
            logger.debug("No state found in signin/verifyState activity")
            return InvokeResponse(status = 404, body = null)
        }
        val candidates = oauthRegistry.verifyStateCandidates(ctx, defaultConnectionName)
        var lastErrorStatus: Int? = null
        for (connectionName in candidates) {
            val (verified, errorStatus) = verifySingleConnection(ctx, connectionName, stateCode)
            if (verified) {
                return InvokeResponse(status = 200, body = null)
            }
            if (errorStatus != null) {
                lastErrorStatus = errorStatus
            }
        }
        return InvokeResponse(status = lastErrorStatus ?: 404, body = null)
    }

    suspend fun signInFailure(
        ctx: ActivityContext<SignInFailureInvokeActivity>,
    ): InvokeResponse<Any?> {
        val startedAt = PyTime.perfCounter()
        val (connectionName, targets) = oauthRegistry.ssoFailureTargets(ctx)
        val event =
            SignInFailureEvent(
                activityCtx = ctx,
                connectionName = connectionName,
                code = ctx.activity.value.code,
                message = ctx.activity.value.message,
            )
        return try {
            getTracer()
                .startAsCurrentSpan(
                    APP_SPAN_NAMES.oauth,
                    recordException = false,
                    setStatusOnException = false,
                ).pyUse { span ->
                    if (connectionName != null) {
                        span.setAttribute(APP_ATTRIBUTE_NAMES.oauthConnection, connectionName)
                        oauthRegistry.clearPending(ctx, connectionName)
                    }
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthOperation, APP_OAUTH_OPERATIONS.signinFailure)
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, APP_OAUTH_RESULTS.failure)
                    span.setAttribute(APP_ATTRIBUTE_NAMES.invokeResponseStatus, 200)
                    eventEmitter.emitAsync("sign_in_failure", event)
                    for (flow in targets) {
                        flow.invokeFailureHandlers(event)
                        if (flow.hasFailureHandlers()) {
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthCallbackInvoked, true)
                        }
                    }
                    InvokeResponse(status = 200, body = null)
                }
        } finally {
            recordOauthOperation(
                connectionName,
                APP_OAUTH_OPERATIONS.signinFailure,
                APP_OAUTH_RESULTS.failure,
                (PyTime.perfCounter() - startedAt) * 1000.0,
            )
        }
    }

    private suspend fun verifySingleConnection(
        ctx: ActivityContext<SignInVerifyStateInvokeActivity>,
        connectionName: String,
        stateCode: String,
    ): Pair<Boolean, Int?> {
        val activity = ctx.activity
        val startedAt = PyTime.perfCounter()
        var result = APP_OAUTH_RESULTS.failure
        val flow = oauthRegistry.get(connectionName)

        return try {
            getTracer()
                .startAsCurrentSpan(
                    APP_SPAN_NAMES.oauth,
                    recordException = false,
                    setStatusOnException = false,
                ).pyUse { span ->
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthConnection, connectionName)
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthOperation, APP_OAUTH_OPERATIONS.verifyState)

                    val token: TokenResponse =
                        try {
                            ctx.api.users.getToken(
                                GetUserTokenParams(
                                    channelId = activity.channelId,
                                    userId = activity.from.id,
                                    connectionName = connectionName,
                                    code = stateCode,
                                ),
                            )
                        } catch (e: HTTPStatusError) {
                            val status = e.response.statusCode
                            if (status == 404) {
                                result = APP_OAUTH_RESULTS.noToken
                                span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                                return@pyUse false to null
                            }
                            val errorType = APP_OAUTH_ERROR_TYPES.httpError
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthErrorType, errorType)
                            recordException(span, e)
                            recordOauthError(connectionName, APP_OAUTH_OPERATIONS.verifyState, errorType)
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                            return@pyUse false to status
                        } catch (e: Exception) {
                            logger.error("Error verifying sign-in state for user ${activity.from.id}: $e")
                            val errorType = APP_OAUTH_ERROR_TYPES.exception
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthErrorType, errorType)
                            recordException(span, e)
                            recordOauthError(connectionName, APP_OAUTH_OPERATIONS.verifyState, errorType)
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                            throw e
                        }

                    ctx.isSignedIn = true
                    ctx.userToken = token.token
                    oauthRegistry.clearPending(ctx, connectionName)
                    val event =
                        SignInEvent(
                            activityCtx = ctx,
                            tokenResponse = token,
                            connectionName = connectionName,
                        )
                    result = APP_OAUTH_RESULTS.success
                    span.setAttribute(APP_ATTRIBUTE_NAMES.oauthResult, result)
                    span.setAttribute(APP_ATTRIBUTE_NAMES.invokeResponseStatus, 200)
                    eventEmitter.emitAsync("sign_in", event)
                    if (flow != null) {
                        flow.invokeSigninHandlers(event)
                        if (flow.hasSigninHandlers()) {
                            span.setAttribute(APP_ATTRIBUTE_NAMES.oauthCallbackInvoked, true)
                        }
                    }
                    true to null
                }
        } finally {
            recordOauthOperation(
                connectionName,
                APP_OAUTH_OPERATIONS.verifyState,
                result,
                (PyTime.perfCounter() - startedAt) * 1000.0,
            )
        }
    }

    private fun pruneLocalCompleted() {
        val now = PyTime.time()
        val expired = completedExchanges.entries.filter { now - it.value > TOKEN_EXCHANGE_DEDUP_TTL_SECONDS }.map { it.key }
        for (key in expired) {
            completedExchanges.remove(key)
        }
    }
}
