// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/routing/activity_context.py
package io.github.kotlinmania.msteams.apps.routing

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.HTTPStatusError
import io.github.kotlinmania.kmpy.lang.PyBase64
import io.github.kotlinmania.kmpy.lang.PyDeprecationWarning
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyWarnings
import io.github.kotlinmania.kmpy.lang.pyGetAttr
import io.github.kotlinmania.kmpy.lang.pyUse
import io.github.kotlinmania.msteams.api.activities.ActivityParams
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivityInput
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.JsonWebToken
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.clients.ApiClient
import io.github.kotlinmania.msteams.api.clients.bot.GetBotSignInResourceParams
import io.github.kotlinmania.msteams.api.clients.user.GetUserTokenParams
import io.github.kotlinmania.msteams.api.clients.user.GetUserTokenStatusParams
import io.github.kotlinmania.msteams.api.clients.user.SignOutUserParams
import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.attachment.OAuthCardAttachment
import io.github.kotlinmania.msteams.api.models.attachment.cardAttachment
import io.github.kotlinmania.msteams.api.models.card.CardAction
import io.github.kotlinmania.msteams.api.models.card.CardActionType
import io.github.kotlinmania.msteams.api.models.channeldata.ChannelData
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.api.models.oauth.OAuthCard
import io.github.kotlinmania.msteams.api.models.token.TokenPostResource
import io.github.kotlinmania.msteams.api.models.token.TokenStatus
import io.github.kotlinmania.msteams.api.models.tokenexchange.TokenExchangeResource
import io.github.kotlinmania.msteams.api.models.tokenexchange.TokenExchangeState
import io.github.kotlinmania.msteams.apps.HttpStream
import io.github.kotlinmania.msteams.apps.Plan
import io.github.kotlinmania.msteams.apps.PlanReplyChain
import io.github.kotlinmania.msteams.apps.StreamOptions
import io.github.kotlinmania.msteams.apps.StreamReplyChain
import io.github.kotlinmania.msteams.apps.connectionLookupKey
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_ALL_CONNECTIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_OPERATIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_RESULTS
import io.github.kotlinmania.msteams.apps.diagnostics.OAuthOperationTelemetry
import io.github.kotlinmania.msteams.apps.diagnostics.traceOauthOperation
import io.github.kotlinmania.msteams.apps.files.BotApiCredential
import io.github.kotlinmania.msteams.apps.files.FilesAccessor
import io.github.kotlinmania.msteams.apps.files.GraphCredential
import io.github.kotlinmania.msteams.apps.getPendingOauthSignIns
import io.github.kotlinmania.msteams.apps.normalizeConnectionName
import io.github.kotlinmania.msteams.apps.plugins.StreamerProtocol
import io.github.kotlinmania.msteams.apps.recordPendingOauthSignIn
import io.github.kotlinmania.msteams.apps.replacePendingOauthSignIns
import io.github.kotlinmania.msteams.apps.sendOrUpdateActivity
import io.github.kotlinmania.msteams.apps.state.TurnStateContainer
import io.github.kotlinmania.msteams.apps.utils.GraphServiceClient
import io.github.kotlinmania.msteams.apps.utils.createGraphClient
import io.github.kotlinmania.msteams.cards.AdaptiveCard
import io.github.kotlinmania.msteams.common.storage.Storage

private val logger: PyLogger = PyLogging.getLogger("apps.routing.activity_context")
private val NUMERIC_MESSAGE_ID: Regex = Regex("^0*[1-9][0-9]*$")

const val CONVERSATION_REF_SEND_DEPRECATION: String =
    "Passing a conversation reference is deprecated and will be removed in a future release. " +
        "Use `App.send()` to send to a different conversation."

private fun isQuotableActivity(activity: Activity): Boolean = NUMERIC_MESSAGE_ID.matches(activity.id)

private fun hasSourceName(channelData: ChannelData?): Boolean {
    val name = channelData?.source?.name
    return !name.isNullOrEmpty()
}

private fun messagePayloadId(value: Any?): String? {
    if (value is Map<*, *>) {
        val payload = value["messagePayload"] as? Map<*, *>
        return payload?.get("id") as? String
    }
    val payload = pyGetAttr(value, "message_payload", defaultValue = null)
    return pyGetAttr(payload, "id", defaultValue = null) as? String
}

data class SignInOptions(
    val oauthCardText: String = "Please Sign In...",
    val signInButtonText: String = "Sign In",
    val connectionName: String? = null,
    val overrideSignInActivity: ((TokenExchangeResource?, TokenPostResource?, String?) -> ActivityParams)? = null,
)

val DEFAULT_SIGNIN_OPTIONS: SignInOptions = SignInOptions()

internal data class ReplyChainPlacement(
    val chatOrChannelId: String,
    val replyChainId: String,
    val inChannel: Boolean,
)

/**
 * Context object passed to activity handlers with middleware support.
 */
@Suppress("TooManyFunctions")
class ActivityContext<out T : Activity>(
    val activity: T,
    val appId: String,
    val storage: Storage<String, Any?>,
    val api: ApiClient,
    var userToken: String?,
    val conversationRef: ConversationReference,
    var isSignedIn: Boolean,
    val connectionName: String,
    private val appToken: Any?,
    val cloud: CloudEnvironment = PUBLIC,
    oauthConnectionNames: List<String>? = null,
    private val filesCredential: GraphCredential? = null,
    private val filesBotApiCredential: BotApiCredential? = null,
) {
    val logger: PyLogger = io.github.kotlinmania.msteams.apps.routing.logger
    var state: TurnStateContainer? = null

    private val oauthConnectionNames: List<String> = oauthConnectionNames.orEmpty().toList()
    private var backingStream: StreamerProtocol? = null
    private var backingPlan: Plan? = null
    private var backingFiles: FilesAccessor? = null
    private var nextHandler: (suspend () -> Unit)? = null
    private var backingUserGraph: GraphServiceClient? = null
    private var backingAppGraph: GraphServiceClient? = null

    internal var sendOverride: (suspend (Any, ConversationReference?) -> SentActivity)? = null
    internal var planObserver: ((Plan) -> Unit)? = null

    val stream: StreamerProtocol
        get() {
            val existing = backingStream
            if (existing != null) {
                return existing
            }
            val placement = getInboundReplyChainPlacement()
            val created =
                HttpStream(
                    api,
                    conversationRef,
                    placement?.let { StreamOptions(StreamReplyChain(it.chatOrChannelId, it.replyChainId)) },
                )
            backingStream = created
            return created
        }

    val files: FilesAccessor
        get() {
            val existing = backingFiles
            if (existing != null) {
                return existing
            }
            val created =
                FilesAccessor(
                    activity,
                    api.http.http,
                    filesCredential,
                    filesBotApiCredential,
                )
            backingFiles = created
            return created
        }

    fun plan(): Plan {
        val existing = backingPlan
        if (existing != null) {
            return existing
        }
        val placement = getInboundReplyChainPlacement()
        val created =
            Plan(
                mapOf(
                    "conversation_id" to conversationRef.conversation.id,
                    "reply_to_id" to activity.id,
                    "reply_chain" to
                        if (placement != null && !placement.inChannel) {
                            PlanReplyChain(
                                chatOrChannelId = placement.chatOrChannelId,
                                replyChainId = placement.replyChainId,
                            )
                        } else {
                            null
                        },
                    "api_client" to api.fromServiceUrl(conversationRef.serviceUrl),
                ),
            )
        planObserver?.invoke(created)
        backingPlan = created
        return created
    }

    val userGraph: GraphServiceClient
        get() {
            if (!isSignedIn) {
                throw IllegalArgumentException("User must be signed in to access Graph client")
            }
            val rawToken = userToken
            if (rawToken.isNullOrEmpty()) {
                throw IllegalArgumentException("No user token available for Graph client")
            }
            val existing = backingUserGraph
            if (existing != null) {
                return existing
            }
            val created = createGraphClient(JsonWebToken(rawToken), cloud = cloud)
            backingUserGraph = created
            return created
        }

    val appGraph: GraphServiceClient
        get() {
            val existing = backingAppGraph
            if (existing != null) {
                return existing
            }
            val created = createGraphClient(appToken, cloud = cloud)
            backingAppGraph = created
            return created
        }

    suspend fun send(
        message: Any,
        conversationRef: ConversationReference? = null,
    ): SentActivity {
        val override = sendOverride
        if (override != null) {
            return override(message, conversationRef)
        }
        if (conversationRef != null) {
            PyWarnings.warn(PyDeprecationWarning(CONVERSATION_REF_SEND_DEPRECATION))
        }
        return sendInternal(message, conversationRef)
    }

    internal suspend fun sendInternal(
        message: Any,
        conversationRef: ConversationReference? = null,
    ): SentActivity {
        val outbound: ActivityParams =
            when (message) {
                is String -> MessageActivityInput(text = message)
                is AdaptiveCard -> MessageActivityInput().addCard(message)
                is ActivityParams -> message
                else -> throw IllegalArgumentException("Unsupported message type: $message")
            }

        if (shouldOutboundBeAutoTargeted(outbound, conversationRef)) {
            applyTargetedRecipient(outbound)
        }
        addTargetedMessageInfoEntity(outbound)

        val ref = conversationRef ?: this.conversationRef
        val placement = getChatReplyChainPlacement(outbound, conversationRef)
        if (placement != null) {
            try {
                val placedRef =
                    ConversationReference.modelValidate(
                        ref.modelDump(byAlias = false) +
                            ("conversation" to (ref.conversation.modelDump(byAlias = false) + ("id" to placement.chatOrChannelId))),
                    )
                return sendOrUpdateActivity(
                    api,
                    outbound,
                    placedRef,
                    agenticIdentity = activity.recipient.agenticIdentity,
                    replyChainId = placement.replyChainId,
                )
            } catch (e: HTTPStatusError) {
                if (!placement.inChannel || e.response.statusCode != 404) {
                    throw e
                }
            }
        }

        return sendOrUpdateActivity(
            api,
            outbound,
            ref,
            agenticIdentity = activity.recipient.agenticIdentity,
        )
    }

    suspend fun reply(input: Any): SentActivity {
        if (isQuotableActivity(activity)) {
            return quote(activity.id, input)
        }
        val outbound = if (input is String) MessageActivityInput(text = input) else input
        return send(outbound)
    }

    suspend fun quote(messageId: String, input: Any): SentActivity {
        val outbound: Any = if (input is String) MessageActivityInput(text = input) else input
        if (outbound is MessageActivityInput) {
            outbound.prependQuote(messageId)
        }
        return send(outbound)
    }

    suspend fun next() {
        nextHandler?.invoke()
    }

    fun setNext(handler: suspend () -> Unit) {
        nextHandler = handler
    }

    private fun incomingTargetedSender(): Account? {
        if (activity !is MessageActivity) {
            return null
        }
        if (activity.recipient.isTargeted != true) {
            return null
        }
        return activity.from
    }

    private fun shouldOutboundBeAutoTargeted(
        outbound: ActivityParams,
        ref: ConversationReference?,
    ): Boolean {
        if (outbound !is MessageActivityInput) {
            return false
        }
        if (incomingTargetedSender() == null) {
            return false
        }
        if (!isSameConversation(ref)) {
            return false
        }
        return outbound.id.isNullOrEmpty() && outbound.recipient == null
    }

    private fun getInboundReplyChainPlacement(): ReplyChainPlacement? {
        val conversationType = activity.conversation.conversationType
        val channelData = activity.channelData
        val replyChainId = channelData?.replyChain?.id
        if (replyChainId.isNullOrBlank()) {
            return null
        }
        if (conversationType == "channel") {
            val channelId = channelData.channel?.id
            if (activity.type != "message" || channelId.isNullOrBlank()) {
                return null
            }
            return ReplyChainPlacement(channelId, replyChainId, inChannel = true)
        }
        val chatId = channelData.chat?.id
        if (chatId.isNullOrBlank() || !isInsideThread(replyChainId)) {
            return null
        }
        return ReplyChainPlacement(chatId, replyChainId, inChannel = false)
    }

    private fun isInsideThread(replyChainId: String): Boolean {
        val activityType = activity.type
        fun isOtherPlainId(messageId: String?): Boolean =
            !messageId.isNullOrEmpty() &&
                messageId.all { it in '0'..'9' } &&
                messageId.any { it != '0' } &&
                messageId != replyChainId

        return when (activityType) {
            "message" -> {
                if (hasSourceName(activity.channelData)) {
                    isOtherPlainId(activity.replyToId)
                } else {
                    activity.id != replyChainId
                }
            }
            "messageUpdate", "messageDelete" -> activity.id != replyChainId
            "messageReaction" -> isOtherPlainId(activity.replyToId)
            "invoke" -> {
                val value = pyGetAttr(activity, "value", defaultValue = null)
                val messageId = messagePayloadId(value) ?: activity.replyToId
                if (messageId == null) true else isOtherPlainId(messageId)
            }
            else -> false
        }
    }

    private fun getChatReplyChainPlacement(
        outbound: ActivityParams,
        ref: ConversationReference?,
    ): ReplyChainPlacement? {
        if (outbound !is MessageActivityInput || !outbound.id.isNullOrEmpty() || !isSameConversation(ref)) {
            return null
        }
        return getInboundReplyChainPlacement()
    }

    private fun isSameConversation(ref: ConversationReference?): Boolean =
        ref == null || ref.conversation.id == conversationRef.conversation.id

    private fun applyTargetedRecipient(outbound: ActivityParams) {
        val sender = incomingTargetedSender() ?: return
        val copied = Account.modelValidate(sender.modelDump(byAlias = false))
        copied.isTargeted = true
        outbound.recipient = copied
    }

    private fun isTargetedOutbound(outbound: ActivityParams): Boolean =
        outbound is MessageActivityInput && outbound.recipient?.isTargeted == true

    private fun addTargetedMessageInfoEntity(outbound: ActivityParams) {
        if (incomingTargetedSender() == null) {
            return
        }
        if (!isTargetedOutbound(outbound)) {
            return
        }
        if (outbound is MessageActivityInput) {
            outbound.addTargetedMessageInfo(activity.id)
        }
    }

    suspend fun signIn(options: SignInOptions? = null): String? {
        val signinOpts = options ?: DEFAULT_SIGNIN_OPTIONS
        val resolvedConnectionName = normalizeConnectionName(signinOpts.connectionName ?: connectionName)
        try {
            val res =
                api.users.getToken(
                    GetUserTokenParams(
                        channelId = activity.channelId,
                        userId = activity.from.id,
                        connectionName = resolvedConnectionName,
                    ),
                )
            return res.token
        } catch (e: HTTPStatusError) {
            if (e.response.statusCode != 404) {
                throw e
            }
        }

        val tokenExchangeState =
            TokenExchangeState(
                connectionName = resolvedConnectionName,
                conversation = conversationRef,
                msAppId = appId,
            )
        val encodedState =
            PyBase64.b64encode(PyJson.dumps(tokenExchangeState.modelDump()).encodeToByteArray()).decodeToString()

        @Suppress("DEPRECATION")
        val resource = api.bots.signIn.getResource(GetBotSignInResourceParams(state = encodedState))

        val isGroup = activity.conversation.isGroup == true
        val isChannel = activity.conversation.conversationType == "channel"
        val recipient = Account.modelValidate(activity.from.modelDump(byAlias = false))
        if (isGroup) {
            recipient.isTargeted = true
        }
        val tokenExchangeResource = if (isChannel) null else resource.tokenExchangeResource
        val payload: ActivityParams =
            if (signinOpts.overrideSignInActivity != null) {
                val custom =
                    signinOpts.overrideSignInActivity.invoke(
                        tokenExchangeResource,
                        resource.tokenPostResource,
                        resource.signInLink,
                    )
                if (isGroup && custom.recipient == null) {
                    custom.recipient = recipient
                }
                custom
            } else {
                MessageActivityInput(recipient = recipient).addAttachments(
                    cardAttachment(
                        attachment =
                            OAuthCardAttachment(
                                content =
                                    OAuthCard(
                                        text = signinOpts.oauthCardText,
                                        connectionName = resolvedConnectionName,
                                        tokenExchangeResource = tokenExchangeResource,
                                        tokenPostResource = resource.tokenPostResource,
                                        buttons =
                                            listOf(
                                                CardAction(
                                                    type = CardActionType.SIGN_IN,
                                                    title = signinOpts.signInButtonText,
                                                    value = resource.signInLink,
                                                ),
                                            ),
                                    ),
                            ),
                    ),
                )
            }

        val previousPending = getPendingOauthSignIns(state, activity.conversation.id, activity.from.id)
        try {
            recordPendingOauthSignIn(
                state,
                resolvedConnectionName,
                ssoOffered = tokenExchangeResource != null,
                conversationId = activity.conversation.id,
                userId = activity.from.id,
            )
            state?.save()
            send(payload)
        } catch (error: Exception) {
            try {
                replacePendingOauthSignIns(
                    state,
                    previousPending,
                    activity.conversation.id,
                    activity.from.id,
                )
                state?.user?.markDirty()
                state?.save()
            } catch (_: Exception) {
                logger.warning("Failed to roll back pending OAuth sign-in state for connection '$resolvedConnectionName'.")
            }
            throw error
        }
        return null
    }

    suspend fun signOut(connectionName: String? = null) {
        val resolvedConnectionName = normalizeConnectionName(connectionName ?: this.connectionName)
        api.users.signOut(
            SignOutUserParams(
                channelId = activity.channelId,
                userId = activity.from.id,
                connectionName = resolvedConnectionName,
            ),
        )
        logger.debug("User ${activity.from.id} signed out of '$resolvedConnectionName'.")
    }

    suspend fun getUserToken(connectionName: String? = null): String? =
        try {
            val res =
                api.users.getToken(
                    GetUserTokenParams(
                        channelId = activity.channelId,
                        userId = activity.from.id,
                        connectionName = connectionName ?: this.connectionName,
                    ),
                )
            res.token
        } catch (e: HTTPStatusError) {
            if (e.response.statusCode == 404) null else throw e
        }

    suspend fun getConnectionStatus(): List<TokenStatus> =
        traceOauthOperation(APP_OAUTH_ALL_CONNECTIONS, APP_OAUTH_OPERATIONS.connectionStatus).pyUse { pair ->
            val telemetry = pair[1] as OAuthOperationTelemetry
            val statuses =
                api.users.getTokenStatus(
                    GetUserTokenStatusParams(
                        channelId = activity.channelId,
                        userId = activity.from.id,
                    ),
                )
            if (oauthConnectionNames.isEmpty()) {
                telemetry.result = APP_OAUTH_RESULTS.success
                return@pyUse statuses
            }
            val registered = LinkedHashMap<String, String>()
            for (name in oauthConnectionNames) {
                val key = connectionLookupKey(name)
                if (key != null) {
                    registered[key] = name
                }
            }
            val corrected = mutableListOf<TokenStatus>()
            val resolved = LinkedHashSet<String>()
            for (status in statuses) {
                val key = connectionLookupKey(status.connectionName)
                if (key != null) {
                    resolved.add(key)
                }
                if (key == null || key !in registered || status.hasToken) {
                    corrected.add(status)
                    continue
                }
                if (getUserToken(registered.getValue(key)) != null) {
                    corrected.add(
                        TokenStatus.modelValidate(status.modelDump(byAlias = false) + mapOf("has_token" to true)),
                    )
                } else {
                    corrected.add(status)
                }
            }
            for ((key, name) in registered) {
                if (key in resolved) {
                    continue
                }
                corrected.add(
                    TokenStatus(
                        channelId = activity.channelId,
                        connectionName = name,
                        hasToken = getUserToken(name) != null,
                        serviceProviderDisplayName = "",
                    ),
                )
            }
            telemetry.result = APP_OAUTH_RESULTS.success
            corrected
        }
}
