// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/oauth_flow.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.pyUse
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_OPERATIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_RESULTS
import io.github.kotlinmania.msteams.apps.diagnostics.OAuthOperationTelemetry
import io.github.kotlinmania.msteams.apps.diagnostics.traceOauthOperation
import io.github.kotlinmania.msteams.apps.events.SignInEvent
import io.github.kotlinmania.msteams.apps.events.SignInFailureEvent
import io.github.kotlinmania.msteams.apps.routing.ActivityContext
import io.github.kotlinmania.msteams.apps.routing.SignInOptions

const val DEFAULT_OAUTH_CARD_TEXT: String = "Please Sign In..."
const val DEFAULT_SIGN_IN_BUTTON_TEXT: String = "Sign In"

typealias SignInHandler = suspend (SignInEvent) -> Unit
typealias SignInFailureHandler = suspend (SignInFailureEvent) -> Unit

/**
 * Multi-connection OAuth flow pinned to one configured Azure Bot OAuth connection.
 */
class OAuthFlow(
    connectionName: String,
    val oauthCardText: String = DEFAULT_OAUTH_CARD_TEXT,
    val signInButtonText: String = DEFAULT_SIGN_IN_BUTTON_TEXT,
) {
    val connectionName: String = normalizeConnectionName(connectionName)

    private val signinHandlers: MutableList<SignInHandler> = mutableListOf()
    private val failureHandlers: MutableList<SignInFailureHandler> = mutableListOf()

    fun onSignIn(handler: SignInHandler): SignInHandler {
        signinHandlers.add(handler)
        return handler
    }

    fun onFailure(handler: SignInFailureHandler): SignInFailureHandler {
        failureHandlers.add(handler)
        return handler
    }

    internal fun hasSigninHandlers(): Boolean = signinHandlers.isNotEmpty()

    internal fun hasFailureHandlers(): Boolean = failureHandlers.isNotEmpty()

    internal suspend fun invokeSigninHandlers(event: SignInEvent) {
        for (handler in signinHandlers) {
            handler(event)
        }
    }

    internal suspend fun invokeFailureHandlers(event: SignInFailureEvent) {
        for (handler in failureHandlers) {
            handler(event)
        }
    }

    suspend fun getToken(ctx: ActivityContext<Activity>): String? =
        traceOauthOperation(connectionName, APP_OAUTH_OPERATIONS.getToken).pyUse { pair ->
            val telemetry = pair[1] as OAuthOperationTelemetry
            val token = ctx.getUserToken(connectionName)
            telemetry.result = if (token != null) APP_OAUTH_RESULTS.hit else APP_OAUTH_RESULTS.miss
            token
        }

    suspend fun isSignedIn(ctx: ActivityContext<Activity>): Boolean = getToken(ctx) != null

    suspend fun signIn(
        ctx: ActivityContext<Activity>,
        options: SignInOptions? = null,
    ): String? =
        traceOauthOperation(connectionName, APP_OAUTH_OPERATIONS.signin).pyUse { pair ->
            val telemetry = pair[1] as OAuthOperationTelemetry
            val effectiveOptions =
                SignInOptions(
                    oauthCardText = options?.oauthCardText ?: oauthCardText,
                    signInButtonText = options?.signInButtonText ?: signInButtonText,
                    connectionName = connectionName,
                    overrideSignInActivity = options?.overrideSignInActivity,
                )
            val token = ctx.signIn(effectiveOptions)
            telemetry.result = if (token != null) APP_OAUTH_RESULTS.cached else APP_OAUTH_RESULTS.cardSent
            token
        }

    suspend fun signOut(ctx: ActivityContext<Activity>) {
        traceOauthOperation(connectionName, APP_OAUTH_OPERATIONS.signout).pyUse { pair ->
            val telemetry = pair[1] as OAuthOperationTelemetry
            ctx.signOut(connectionName)
            telemetry.result = APP_OAUTH_RESULTS.success
        }
    }
}

/**
 * Case-insensitive registry of named [OAuthFlow] instances preserving registration order.
 */
class OAuthFlowRegistry {
    private val flows: LinkedHashMap<String, OAuthFlow> = LinkedHashMap()

    fun add(flow: OAuthFlow): OAuthFlow {
        val key =
            connectionLookupKey(flow.connectionName)
                ?: throw IllegalArgumentException("OAuth connection name must not be blank.")
        if (key in flows) {
            throw IllegalArgumentException(
                "An OAuth flow for connection '${flow.connectionName}' is already registered.",
            )
        }
        flows[key] = flow
        return flow
    }

    fun get(connectionName: String?): OAuthFlow? {
        val key = connectionLookupKey(connectionName) ?: return null
        return flows[key]
    }

    fun values(): List<OAuthFlow> = flows.values.toList()

    fun connectionNames(): List<String> = flows.values.map { it.connectionName }

    fun isEmpty(): Boolean = flows.isEmpty()

    internal fun clearPending(ctx: ActivityContext<Activity>, connectionName: String) {
        clearPendingOauthSignIn(
            ctx.state,
            connectionName,
            conversationId = ctx.activity.conversation.id,
            userId = ctx.activity.from.id,
        )
    }

    internal fun verifyStateCandidates(
        ctx: ActivityContext<Activity>,
        defaultConnectionName: String,
    ): List<String> {
        val result = mutableListOf<String>()
        val seen = LinkedHashSet<String>()
        fun addUnique(name: String) {
            val key = connectionLookupKey(name) ?: return
            if (seen.add(key)) {
                result.add(flows[key]?.connectionName ?: name.trim())
            }
        }
        val pending = getPendingOauthSignIns(ctx.state, ctx.activity.conversation.id, ctx.activity.from.id)
        for (hint in pending) {
            addUnique(hint.connectionName)
        }
        for (flow in flows.values) {
            addUnique(flow.connectionName)
        }
        if (defaultConnectionName.isNotBlank()) {
            addUnique(defaultConnectionName)
        }
        return result
    }

    internal fun ssoFailureTargets(ctx: ActivityContext<Activity>): Pair<String?, List<OAuthFlow>> {
        val pending = getPendingOauthSignIns(ctx.state, ctx.activity.conversation.id, ctx.activity.from.id)
        val ssoHint = pending.firstOrNull { it.ssoOffered }
        if (ssoHint != null) {
            val matchedFlow = get(ssoHint.connectionName)
            return ssoHint.connectionName to listOfNotNull(matchedFlow)
        }
        if (flows.size == 1) {
            val sole = flows.values.first()
            return sole.connectionName to listOf(sole)
        }
        return null to flows.values.toList()
    }
}
