// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/http_stream.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.HTTPStatusError
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.msteams.api.activities.ActivityParams
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.TypingActivityInput
import io.github.kotlinmania.msteams.api.activities.message.MessageActivityInput
import io.github.kotlinmania.msteams.api.clients.ApiClient
import io.github.kotlinmania.msteams.api.models.TextFormat
import io.github.kotlinmania.msteams.api.models.attachment.Attachment
import io.github.kotlinmania.msteams.api.models.channeldata.ChannelData
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.api.models.entity.Entity
import io.github.kotlinmania.msteams.api.models.entity.PlanInfoEntity
import io.github.kotlinmania.msteams.api.models.entity.StreamInfoEntity
import io.github.kotlinmania.msteams.apps.plugins.PlanConflictStreamError
import io.github.kotlinmania.msteams.apps.plugins.StreamNotAllowedError
import io.github.kotlinmania.msteams.apps.plugins.StreamTimedOutError
import io.github.kotlinmania.msteams.apps.plugins.StreamerProtocol
import io.github.kotlinmania.msteams.apps.utils.RetryOptions
import io.github.kotlinmania.msteams.apps.utils.retry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val logger: PyLogger = PyLogging.getLogger("apps.http_stream")

data class StreamReplyChain(
    val chatOrChannelId: String,
    val replyChainId: String,
)

data class StreamOptions(
    val replyChain: StreamReplyChain? = null,
)

/**
 * Pure-KMP HTTP streamer for Teams streaming responses over Bot Framework API.
 *
 * Buffers emitted text, attachments, entities, and channel data, flushes informative / streaming
 * typing updates, and finalizes the stream with a closing [MessageActivityInput].
 */
class HttpStream(
    private val client: ApiClient,
    private val ref: ConversationReference,
    private val options: StreamOptions? = null,
) : StreamerProtocol {
    private val mutex: Mutex = Mutex()
    private val chunkHandlers: MutableList<suspend (SentActivity) -> Unit> = mutableListOf()
    private val closeHandlers: MutableList<suspend (SentActivity) -> Unit> = mutableListOf()
    private val queue: MutableList<Any> = mutableListOf()
    private val attachments: MutableList<Attachment> = mutableListOf()
    private val entities: MutableList<Entity> = mutableListOf()

    private var streamId: String? = null
    private var accumulatedText: String = ""
    private var accumulatedTextFormat: TextFormat? = null
    private var accumulatedChannelData: ChannelData? = null
    private var lastUpdateText: String? = null
    private var lastUpdateTextFormat: TextFormat? = null
    private var replyToId: String? = null
    private var backingClosed: Boolean = false
    private var backingCount: Int = 0
    private var backingSequence: Int = 0

    override val canceled: Boolean
        get() = false

    override val closed: Boolean
        get() = backingClosed

    override val count: Int
        get() = backingCount

    override val sequence: Int
        get() = backingSequence

    override fun onChunk(handler: suspend (SentActivity) -> Unit) {
        chunkHandlers.add(handler)
    }

    override fun onClose(handler: suspend (SentActivity) -> Unit) {
        closeHandlers.add(handler)
    }

    override fun emit(activity: Any) {
        if (backingClosed) {
            resetForNewMessage()
        }
        backingCount += 1
        queue.add(activity)
        when (activity) {
            is String -> accumulatedText += activity
            is MessageActivityInput -> {
                if (!activity.text.isNullOrEmpty()) {
                    accumulatedText += activity.text
                }
                if (activity.textFormat != null) {
                    accumulatedTextFormat = activity.textFormat
                }
                activity.attachments?.let { attachments.addAll(it) }
                activity.entities?.let { entities.addAll(it) }
                if (activity.channelData != null) {
                    accumulatedChannelData = activity.channelData
                }
                if (!activity.replyToId.isNullOrEmpty()) {
                    replyToId = activity.replyToId
                }
            }
            is TypingActivityInput -> {
                if (!activity.text.isNullOrEmpty()) {
                    lastUpdateText = activity.text
                }
                if (activity.textFormat != null) {
                    lastUpdateTextFormat = activity.textFormat
                }
            }
        }
    }

    override fun update(text: String, textFormat: TextFormat?) {
        if (backingClosed) {
            resetForNewMessage()
        }
        backingCount += 1
        lastUpdateText = text
        lastUpdateTextFormat = textFormat
        queue.add(TypingActivityInput(text = text, textFormat = textFormat))
    }

    override fun clearText() {
        accumulatedText = ""
    }

    suspend fun flush(): SentActivity? =
        mutex.withLock {
            if (queue.isEmpty()) {
                return@withLock null
            }
            queue.clear()
            backingSequence += 1
            val isInformative = accumulatedText.isEmpty() && lastUpdateText != null
            val streamEntity =
                StreamInfoEntity(
                    streamId = streamId,
                    streamType = if (isInformative) "informative" else "streaming",
                    streamSequence = backingSequence,
                )
            val typing =
                TypingActivityInput(
                    id = streamId,
                    text = if (isInformative) lastUpdateText else accumulatedText,
                    textFormat = if (isInformative) lastUpdateTextFormat else accumulatedTextFormat,
                    entities = listOf(streamEntity),
                    channelData = accumulatedChannelData,
                )
            val sent = sendStreamActivity(typing)
            if (streamId == null) {
                streamId = sent.id
            }
            for (handler in chunkHandlers) {
                handler(sent)
            }
            sent
        }

    override suspend fun close(): SentActivity? =
        mutex.withLock {
            if (backingClosed) {
                return@withLock null
            }
            val hasPayload =
                backingCount > 0 ||
                    accumulatedText.isNotEmpty() ||
                    attachments.isNotEmpty() ||
                    entities.isNotEmpty()
            backingClosed = true
            if (!hasPayload) {
                return@withLock null
            }
            val finalEntities = entities.toMutableList()
            val currentStreamId = streamId
            if (currentStreamId != null) {
                finalEntities.add(
                    StreamInfoEntity(
                        streamId = currentStreamId,
                        streamType = "final",
                    ),
                )
            }
            val finalActivity =
                MessageActivityInput(
                    id = currentStreamId,
                    text = accumulatedText.ifEmpty { null },
                    textFormat = accumulatedTextFormat,
                    attachments = attachments.takeIf { it.isNotEmpty() }?.toList(),
                    entities = finalEntities.takeIf { it.isNotEmpty() }?.toList(),
                    channelData = accumulatedChannelData,
                    replyToId = replyToId,
                )
            val sent = sendStreamActivity(finalActivity)
            for (handler in closeHandlers) {
                handler(sent)
            }
            sent
        }

    private fun resetForNewMessage() {
        streamId = null
        accumulatedText = ""
        accumulatedTextFormat = null
        accumulatedChannelData = null
        lastUpdateText = null
        lastUpdateTextFormat = null
        replyToId = null
        attachments.clear()
        entities.clear()
        queue.clear()
        backingClosed = false
        backingCount = 0
        backingSequence = 0
    }

    private suspend fun createInReplyChain(
        scopedApi: ApiClient,
        replyChain: StreamReplyChain,
        activity: ActivityParams,
    ): SentActivity {
        try {
            return SentActivity.merge(
                activity,
                scopedApi.conversations.createReplyChainActivity(
                    replyChain.chatOrChannelId,
                    replyChain.replyChainId,
                    activity,
                ),
            )
        } catch (error: HTTPStatusError) {
            val replyChainId = replyChain.replyChainId
            val isChannelPlainNumeric =
                ref.conversation.conversationType == "channel" &&
                    replyChainId.isNotEmpty() &&
                    replyChainId.all { it in '0'..'9' } &&
                    replyChainId.any { it != '0' }
            if (error.response.statusCode != 404 || !isChannelPlainNumeric) {
                throw error
            }
            return SentActivity.merge(
                activity,
                scopedApi.conversations.createActivity(ref.conversation.id, activity),
            )
        }
    }

    private suspend fun sendStreamActivity(activity: ActivityParams): SentActivity {
        activity.from = ref.bot
        activity.conversation = ref.conversation
        if (activity.replyToId == null) {
            activity.replyToId = ref.activityId
        }
        val scopedApi =
            if (ref.serviceUrl.trimEnd { it == '/' } == client.serviceUrl) {
                client
            } else {
                client.clone(serviceUrl = ref.serviceUrl)
            }
        val replyChain = options?.replyChain
        val hasStreamInfo = activity.entities.orEmpty().any { it.type == "streaminfo" }
        return try {
            retry(
                factory = {
                    val sent: SentActivity =
                        when {
                            !activity.id.isNullOrEmpty() && !hasStreamInfo ->
                                SentActivity.merge(
                                    activity,
                                    scopedApi.conversations.updateActivity(
                                        ref.conversation.id,
                                        checkNotNull(activity.id),
                                        activity,
                                    ),
                                )
                            replyChain != null && activity.id.isNullOrEmpty() ->
                                createInReplyChain(scopedApi, replyChain, activity)
                            else ->
                                SentActivity.merge(
                                    activity,
                                    scopedApi.conversations.createActivity(ref.conversation.id, activity),
                                )
                        }
                    val preservedId = activity.id
                    if (!preservedId.isNullOrEmpty() && sent.id != preservedId) {
                        SentActivity(id = preservedId, activityParams = sent.activityParams).also { wrapped ->
                            if (sent.modelExtra.isNotEmpty()) {
                                wrapped.putModelExtra(sent.modelExtra)
                            }
                        }
                    } else {
                        sent
                    }
                },
                options = RetryOptions(maxAttempts = 3, delay = 0.2),
            )
        } catch (error: HTTPStatusError) {
            classifyStreamHttpError(error, activity)
        }
    }

    private fun classifyStreamHttpError(error: HTTPStatusError, activity: ActivityParams): Nothing {
        val status = error.response.statusCode
        val bodyText = error.response.text
        if (status == 403 && bodyText.contains("StreamingNotAllowed", ignoreCase = true)) {
            throw StreamNotAllowedError("Streaming is not allowed: $bodyText", error)
        }
        if (status == 409 && bodyText.contains("PlanConflict", ignoreCase = true)) {
            throw PlanConflictStreamError(error.message ?: "PlanConflict", error.request, error.response, error)
        }
        if (status == 408 || bodyText.contains("StreamTimedOut", ignoreCase = true)) {
            val hasPlan = activity.entities.orEmpty().any { it is PlanInfoEntity }
            logger.debug("Stream timed out (has_plan=$hasPlan)")
            throw StreamTimedOutError("Stream timed out: $bodyText", error)
        }
        throw error
    }
}
