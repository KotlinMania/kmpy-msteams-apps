// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/app_process.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyDeprecationWarning
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.kmpy.lang.PyWarnings
import io.github.kotlinmania.kmpy.lang.pyAsync
import io.github.kotlinmania.kmpy.lang.pyUse
import io.github.kotlinmania.msteams.api.activities.InvokeActivity
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.TypingActivity
import io.github.kotlinmania.msteams.api.activities.command.CommandResultActivity
import io.github.kotlinmania.msteams.api.activities.command.CommandSendActivity
import io.github.kotlinmania.msteams.api.activities.conversation.ConversationUpdateActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingEndEventActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingParticipantJoinEventActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingParticipantLeaveEventActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingStartEventActivity
import io.github.kotlinmania.msteams.api.activities.event.ReadReceiptEventActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserDeletedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserDisabledActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserEnabledActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserIdentityCreatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserIdentityUpdatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserManagerUpdatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserUndeletedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserWorkloadOnboardingUpdatedActivity
import io.github.kotlinmania.msteams.api.activities.installupdate.InstalledActivity
import io.github.kotlinmania.msteams.api.activities.installupdate.InstalledUpgradeActivity
import io.github.kotlinmania.msteams.api.activities.installupdate.UninstalledActivity
import io.github.kotlinmania.msteams.api.activities.invoke.ExecuteActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.FileConsentInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.HandoffActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.SearchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.SuggestedActionSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.adaptivecard.AdaptiveCardInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.config.ConfigFetchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.config.ConfigSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.htmlwidget.HtmlWidgetCallToolInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.message.MessageFetchTaskInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.message.MessageSubmitActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionAnonQueryLinkInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionCardButtonClickedInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionFetchTaskInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionQueryInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionQueryLinkInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionQuerySettingUrlInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionSelectItemInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionSettingInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionSubmitActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInFailureInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInTokenExchangeInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInVerifyStateInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.tab.TabFetchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.tab.TabSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.task.TaskFetchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.task.TaskSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageDeleteActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageReactionActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageUpdateActivity
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.clients.ApiClient
import io.github.kotlinmania.msteams.api.clients.ApiClientSettings
import io.github.kotlinmania.msteams.api.clients.user.GetUserTokenParams
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.AgenticIdentity
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.api.models.isInvokeResponse
import io.github.kotlinmania.msteams.apps.diagnostics.APP_ATTRIBUTE_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_HANDLER_DISPATCHES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_SPAN_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.Agent365BaggageOptions
import io.github.kotlinmania.msteams.apps.diagnostics.agent365Baggage
import io.github.kotlinmania.msteams.apps.diagnostics.getTracer
import io.github.kotlinmania.msteams.apps.diagnostics.recordActivityReceived
import io.github.kotlinmania.msteams.apps.diagnostics.recordException
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerDispatched
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerDuration
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerFailure
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerUnmatched
import io.github.kotlinmania.msteams.apps.diagnostics.recordTurnDuration
import io.github.kotlinmania.msteams.apps.events.ActivityEvent
import io.github.kotlinmania.msteams.apps.events.ActivityResponseEvent
import io.github.kotlinmania.msteams.apps.events.ActivitySentEvent
import io.github.kotlinmania.msteams.apps.events.ErrorEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginActivityEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginBase
import io.github.kotlinmania.msteams.apps.routing.ActivityContext
import io.github.kotlinmania.msteams.apps.routing.ActivityHandler
import io.github.kotlinmania.msteams.apps.routing.ActivityRouter
import io.github.kotlinmania.msteams.apps.routing.CONVERSATION_REF_SEND_DEPRECATION
import io.github.kotlinmania.msteams.apps.state.TurnStateLoader
import io.github.kotlinmania.msteams.apps.utils.extractTenantId
import io.github.kotlinmania.msteams.common.http.Client
import io.github.kotlinmania.msteams.common.storage.Storage

private val processLogger: PyLogger = PyLogging.getLogger("apps.app_process")

/**
 * Discriminate and validate an inbound activity dictionary into its concrete [Activity] subtype.
 */
fun validateActivity(data: Map<String, Any?>): Activity {
    val type = data["type"] as? String
    val name = data["name"] as? String
    val action = data["action"] as? String
    return when (type) {
        "message" -> MessageActivity.modelValidate(data)
        "messageUpdate" -> MessageUpdateActivity.modelValidate(data)
        "messageDelete" -> MessageDeleteActivity.modelValidate(data)
        "messageReaction" -> MessageReactionActivity.modelValidate(data)
        "typing" -> TypingActivity.modelValidate(data)
        "conversationUpdate" -> ConversationUpdateActivity.modelValidate(data)
        "command" -> CommandSendActivity.modelValidate(data)
        "commandResult" -> CommandResultActivity.modelValidate(data)
        "installationUpdate" ->
            when (action) {
                "add" -> InstalledActivity.modelValidate(data)
                "remove" -> UninstalledActivity.modelValidate(data)
                "add-upgrade" -> InstalledUpgradeActivity.modelValidate(data)
                else -> Activity.modelValidate(data)
            }
        "event" -> validateEventActivity(name, data)
        "invoke" -> validateInvokeActivity(name, data)
        else -> Activity.modelValidate(data)
    }
}

private fun validateEventActivity(name: String?, data: Map<String, Any?>): Activity =
    when (name) {
        "application/vnd.microsoft.readReceipt" -> ReadReceiptEventActivity.modelValidate(data)
        "application/vnd.microsoft.meetingStart" -> MeetingStartEventActivity.modelValidate(data)
        "application/vnd.microsoft.meetingEnd" -> MeetingEndEventActivity.modelValidate(data)
        "application/vnd.microsoft.meetingParticipantJoin" -> MeetingParticipantJoinEventActivity.modelValidate(data)
        "application/vnd.microsoft.meetingParticipantLeave" -> MeetingParticipantLeaveEventActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserIdentityCreated" ->
            AgenticUserIdentityCreatedActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserIdentityUpdated" ->
            AgenticUserIdentityUpdatedActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserManagerUpdated" ->
            AgenticUserManagerUpdatedActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserEnabled" ->
            AgenticUserEnabledActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserDisabled" ->
            AgenticUserDisabledActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserDeleted" ->
            AgenticUserDeletedActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserUndeleted" ->
            AgenticUserUndeletedActivity.modelValidate(data)
        "application/vnd.microsoft.a365.notifications.agentLifecycle.agenticUserWorkloadOnboardingUpdated" ->
            AgenticUserWorkloadOnboardingUpdatedActivity.modelValidate(data)
        else -> Activity.modelValidate(data)
    }

private fun validateInvokeActivity(name: String?, data: Map<String, Any?>): Activity =
    when (name) {
        "adaptiveCard/action" -> AdaptiveCardInvokeActivity.modelValidate(data)
        "actionableMessage/executeAction" -> ExecuteActionInvokeActivity.modelValidate(data)
        "application/search" -> SearchInvokeActivity.modelValidate(data)
        "config/fetch" -> ConfigFetchInvokeActivity.modelValidate(data)
        "config/submit" -> ConfigSubmitInvokeActivity.modelValidate(data)
        "fileConsent/invoke" -> FileConsentInvokeActivity.modelValidate(data)
        "handoff/action" -> HandoffActionInvokeActivity.modelValidate(data)
        "message/fetchTask" -> MessageFetchTaskInvokeActivity.modelValidate(data)
        "message/submitAction" -> MessageSubmitActionInvokeActivity.modelValidate(data)
        "suggestedAction/submit" -> SuggestedActionSubmitInvokeActivity.modelValidate(data)
        "signin/tokenExchange" -> SignInTokenExchangeInvokeActivity.modelValidate(data)
        "signin/verifyState" -> SignInVerifyStateInvokeActivity.modelValidate(data)
        "signin/failure" -> SignInFailureInvokeActivity.modelValidate(data)
        "tab/fetch" -> TabFetchInvokeActivity.modelValidate(data)
        "tab/submit" -> TabSubmitInvokeActivity.modelValidate(data)
        "task/fetch" -> TaskFetchInvokeActivity.modelValidate(data)
        "task/submit" -> TaskSubmitInvokeActivity.modelValidate(data)
        "composeExtension/query" -> MessageExtensionQueryInvokeActivity.modelValidate(data)
        "composeExtension/queryLink" -> MessageExtensionQueryLinkInvokeActivity.modelValidate(data)
        "composeExtension/anonymousQueryLink" -> MessageExtensionAnonQueryLinkInvokeActivity.modelValidate(data)
        "composeExtension/selectItem" -> MessageExtensionSelectItemInvokeActivity.modelValidate(data)
        "composeExtension/submitAction" -> MessageExtensionSubmitActionInvokeActivity.modelValidate(data)
        "composeExtension/fetchTask" -> MessageExtensionFetchTaskInvokeActivity.modelValidate(data)
        "composeExtension/querySettingUrl" -> MessageExtensionQuerySettingUrlInvokeActivity.modelValidate(data)
        "composeExtension/setting" -> MessageExtensionSettingInvokeActivity.modelValidate(data)
        "composeExtension/onCardButtonClicked" -> MessageExtensionCardButtonClickedInvokeActivity.modelValidate(data)
        "htmlWidget/callTool" -> HtmlWidgetCallToolInvokeActivity.modelValidate(data)
        else -> InvokeActivity.modelValidate(data)
    }

/**
 * Provides activity processing functionality with middleware chain support.
 */
open class ActivityProcessor(
    val router: ActivityRouter,
    val id: String?,
    val storage: Storage<String, Any?>,
    val defaultConnectionName: String,
    val httpClient: Client,
    val tokenProvider: AppTokenProvider,
    val getAppGraphToken: suspend (String?) -> TokenProtocol?,
    val getAgenticGraphToken: suspend (AgenticIdentity, String?) -> TokenProtocol?,
    val apiClientSettings: ApiClientSettings?,
    val cloud: CloudEnvironment = PUBLIC,
    val graphBaseUrlRoot: String? = null,
    val fetchUserToken: Boolean = true,
    val agent365BaggageOptions: Any? = null,
    var stateLoader: TurnStateLoader? = null,
    val oauthRegistry: OAuthFlowRegistry? = null,
) {
    /** Set after [EventManager] is initialized due to circular dependency. */
    var eventManager: EventManager? = null

    private suspend fun buildContext(
        activity: Activity,
        token: TokenProtocol,
        plugins: List<PluginBase>,
    ): ActivityContext<Activity> {
        val serviceUrl = activity.serviceUrl ?: token.serviceUrl
        val conversationRef =
            ConversationReference(
                serviceUrl = serviceUrl,
                activityId = activity.id,
                bot = activity.recipient,
                channelId = activity.channelId,
                conversation = activity.conversation,
                locale = activity.locale,
                user = activity.from,
            )
        val apiClient =
            ApiClient(
                serviceUrl = serviceUrl,
                options = httpClient.clone(shareHttp = true),
                apiClientSettings = apiClientSettings,
                cloud = cloud,
                tokenProvider = tokenProvider,
                agenticIdentity = activity.recipient.agenticIdentity,
            )

        var isSignedIn = false
        var userToken: String? = null
        if (fetchUserToken) {
            try {
                val userTokenRes =
                    apiClient.users.getToken(
                        GetUserTokenParams(
                            channelId = activity.channelId,
                            userId = activity.from.id,
                            connectionName = defaultConnectionName,
                        ),
                    )
                userToken = userTokenRes.token
                isSignedIn = true
            } catch (_: Exception) {
                processLogger.debug("No user token available")
            }
        }

        val tenantId = extractTenantId(activity)

        val filesCredential =
            selectFilesCredential(
                agenticIdentity = activity.recipient.agenticIdentity,
                graphBaseUrlRoot = graphBaseUrlRoot,
                getAppGraphToken = { getAppGraphToken(tenantId) },
                getAgenticGraphToken = { identity -> getAgenticGraphToken(identity, tenantId) },
            )

        val filesBotApiCredential =
            selectInlineImageCredential(
                agenticIdentity = activity.recipient.agenticIdentity,
                serviceUrl = activity.serviceUrl,
                getToken = { apiClient.http.token },
            )

        val activityCtx =
            ActivityContext(
                activity = activity,
                appId = id.orEmpty(),
                storage = storage,
                api = apiClient,
                userToken = userToken,
                conversationRef = conversationRef,
                isSignedIn = isSignedIn,
                connectionName = defaultConnectionName,
                appToken = { pyAsync { getAppGraphToken(tenantId) } },
                cloud = cloud,
                oauthConnectionNames = oauthRegistry?.connectionNames(),
                filesCredential = filesCredential,
                filesBotApiCredential = filesBotApiCredential,
            )

        activityCtx.sendOverride = { message: Any, refOverride: ConversationReference? ->
            if (refOverride != null) {
                PyWarnings.warn(CONVERSATION_REF_SEND_DEPRECATION, ::PyDeprecationWarning, stacklevel = 2)
            }
            val res = activityCtx.sendInternal(message, refOverride)
            val em = eventManager ?: throw IllegalArgumentException("EventManager was not initialized properly")
            processLogger.debug("Calling on_activity_sent for plugins")
            val ref = refOverride ?: activityCtx.conversationRef
            em.onActivitySent(
                ActivitySentEvent(activity = res, conversationRef = ref),
                plugins = plugins,
            )
            res
        }

        activityCtx.planObserver = { plan ->
            val refCopy = ConversationReference.modelValidate(activityCtx.conversationRef.modelDump(byAlias = false))
            plan.events.on("sent") { sent: Any? ->
                pyAsync {
                    val em = eventManager ?: throw IllegalArgumentException("EventManager was not initialized properly")
                    val sentActivity = sent as? SentActivity ?: return@pyAsync
                    em.onActivitySent(
                        ActivitySentEvent(
                            activity = sentActivity,
                            conversationRef = ConversationReference.modelValidate(refCopy.modelDump(byAlias = false)),
                        ),
                        plugins = plugins,
                    )
                }
            }
        }

        activityCtx.stream.onChunk { chunkActivity ->
            eventManager?.onActivitySent(
                ActivitySentEvent(activity = chunkActivity, conversationRef = conversationRef),
                plugins = plugins,
            )
        }
        activityCtx.stream.onClose { closeActivity ->
            eventManager?.onActivitySent(
                ActivitySentEvent(activity = closeActivity, conversationRef = conversationRef),
                plugins = plugins,
            )
        }

        return activityCtx
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun processActivity(plugins: List<PluginBase>, event: ActivityEvent): InvokeResponse<Any?> {
        val activityDict = event.body.modelDump(byAlias = true, excludeNone = true)
        val activity = validateActivity(activityDict)
        val options = agent365BaggageOptions
        if (options is Agent365BaggageOptions) {
            return agent365Baggage(
                source = activity,
                include = options.include,
                operationSource = options.operationSource,
                channelLink = options.channelLink,
                additionalBaggage = options.additionalBaggage,
            ).pyUse {
                traceActivity(plugins, event, activity)
            }
        }
        if (options is Map<*, *>) {
            return agent365Baggage(
                source = activity,
                include = options["include"] as? Iterable<String>,
                operationSource = options["operation_source"],
                channelLink = options["channel_link"],
                additionalBaggage = options["additional_baggage"] as? Map<String, Any?>,
            ).pyUse {
                traceActivity(plugins, event, activity)
            }
        }
        if (options == false) {
            return traceActivity(plugins, event, activity)
        }
        return agent365Baggage(activity).pyUse {
            traceActivity(plugins, event, activity)
        }
    }

    private suspend fun traceActivity(
        plugins: List<PluginBase>,
        event: ActivityEvent,
        activity: Activity,
    ): InvokeResponse<Any?> {
        val activityType = activity.type
        recordActivityReceived(activityType)

        return getTracer()
            .startAsCurrentSpan(
                name = APP_SPAN_NAMES.turn,
                recordException = false,
                setStatusOnException = false,
            ).pyUse { turnSpan ->
                for ((key, value) in activityAttributes(activity)) {
                    turnSpan.setAttribute(key, value)
                }
                val startedAt = PyTime.perfCounter()
                try {
                    processActivityCore(plugins, event, activity)
                } catch (error: Exception) {
                    recordException(turnSpan, error)
                    throw error
                } finally {
                    recordTurnDuration((PyTime.perfCounter() - startedAt) * 1000.0, activityType)
                }
            }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun processActivityCore(
        plugins: List<PluginBase>,
        event: ActivityEvent,
        activity: Activity,
    ): InvokeResponse<Any?> {
        val activityCtx = buildContext(activity, event.token, plugins)
        processLogger.debug("Received activity: ${activityCtx.activity}")

        val routedHandlers = router.selectHandlers(activityCtx.activity)
        val pluginRoutes: List<ActivityHandler> =
            plugins.map { plugin ->
                { ctx ->
                    plugin.onActivity(
                        PluginActivityEvent(
                            activity = activity,
                            token = event.token,
                            conversationRef = activityCtx.conversationRef,
                        ),
                    )
                    ctx.next()
                    null
                }
            }
        val handlers = pluginRoutes + routedHandlers

        if (handlers.isEmpty()) {
            recordHandlerUnmatched(activity.type, invokeName(activity))
        }

        val em = eventManager ?: throw IllegalArgumentException("EventManager was not initialized properly")

        var processingCompleted = false
        var persistError: Exception? = null
        val response: InvokeResponse<Any?> =
            try {
                loadTurnState(activityCtx, activity)
                val middlewareResult = executeMiddlewareChain(activityCtx, handlers)
                activityCtx.stream.close()
                val res: InvokeResponse<Any?> =
                    when {
                        middlewareResult is InvokeResponse<*> ->
                            InvokeResponse<Any?>(status = middlewareResult.status, body = middlewareResult.body)
                        isInvokeResponse(middlewareResult) ->
                            InvokeResponse.modelValidate(middlewareResult as Map<String, Any?>)
                        else -> InvokeResponse<Any?>(status = 200, body = middlewareResult)
                    }
                processingCompleted = true
                res
            } catch (error: Exception) {
                em.onError(ErrorEvent(error = error, activity = activity), plugins)
                throw error
            } finally {
                try {
                    persistTurnState(activityCtx)
                } catch (error: Exception) {
                    try {
                        em.onError(ErrorEvent(error = error, activity = activity), plugins)
                    } catch (_: Exception) {
                        processLogger.error("Error handler failed while reporting state persistence failure")
                    }
                    if (processingCompleted) {
                        persistError = error
                    }
                }
            }
        persistError?.let { throw it }

        try {
            em.onActivityResponse(
                ActivityResponseEvent(
                    activity = activity,
                    response = response,
                    conversationRef = activityCtx.conversationRef,
                ),
                plugins = plugins,
            )
        } catch (error: Exception) {
            em.onError(ErrorEvent(error = error, activity = activity), plugins)
            throw error
        }

        processLogger.debug("Completed processing activity")
        return response
    }

    private suspend fun loadTurnState(ctx: ActivityContext<Activity>, activity: Activity) {
        val loader = stateLoader ?: return
        ctx.state = loader.load(activity.conversation.id, activity.from.id.ifEmpty { null })
    }

    private suspend fun persistTurnState(ctx: ActivityContext<Activity>) {
        val loader = stateLoader ?: return
        val container = ctx.state ?: return
        try {
            loader.save(container)
        } finally {
            container.seal()
        }
    }

    private fun activityAttributes(activity: Activity): Map<String, String> {
        val attributes =
            linkedMapOf(
                APP_ATTRIBUTE_NAMES.activityType to activity.type,
                APP_ATTRIBUTE_NAMES.activityId to activity.id,
                APP_ATTRIBUTE_NAMES.conversationId to activity.conversation.id,
                APP_ATTRIBUTE_NAMES.channelId to activity.channelId,
                APP_ATTRIBUTE_NAMES.botId to activity.recipient.id,
            )
        val serviceUrl = activity.serviceUrl
        if (!serviceUrl.isNullOrEmpty()) {
            attributes[APP_ATTRIBUTE_NAMES.serviceUrl] = serviceUrl
        }
        return attributes
    }

    private fun handlerDispatch(activity: Activity): String =
        if (activity is InvokeActivity) APP_HANDLER_DISPATCHES.invoke else APP_HANDLER_DISPATCHES.type

    private fun handlerType(activity: Activity): String =
        if (activity is InvokeActivity) activity.name else activity.type

    private fun invokeName(activity: Activity): String? =
        if (activity is InvokeActivity) activity.name else null

    suspend fun executeMiddlewareChain(
        ctx: ActivityContext<Activity>,
        handlers: List<ActivityHandler>,
    ): Any? {
        if (handlers.isEmpty()) {
            return null
        }

        var response: Any? = null

        fun createNext(index: Int): suspend () -> Unit =
            suspend {
                if (index < handlers.size) {
                    if (index + 1 < handlers.size) {
                        ctx.setNext(createNext(index + 1))
                    } else {
                        ctx.setNext { }
                    }
                    val result = executeHandler(ctx, handlers[index])
                    if (result != null) {
                        response = result
                    }
                }
            }

        createNext(0).invoke()
        return response
    }

    private suspend fun executeHandler(ctx: ActivityContext<Activity>, handler: ActivityHandler): Any? {
        val hType = handlerType(ctx.activity)
        val hDispatch = handlerDispatch(ctx.activity)
        recordHandlerDispatched(hType, hDispatch)
        val startedAt = PyTime.perfCounter()
        return getTracer()
            .startAsCurrentSpan(
                name = APP_SPAN_NAMES.handler,
                recordException = false,
                setStatusOnException = false,
            ).pyUse { span ->
                span.setAttribute(APP_ATTRIBUTE_NAMES.handlerType, hType)
                span.setAttribute(APP_ATTRIBUTE_NAMES.handlerDispatch, hDispatch)
                try {
                    handler(ctx)
                } catch (exception: Exception) {
                    recordException(span, exception)
                    recordHandlerFailure(hType, hDispatch)
                    throw exception
                } finally {
                    recordHandlerDuration((PyTime.perfCounter() - startedAt) * 1000.0, hType, hDispatch)
                }
            }
    }
}
