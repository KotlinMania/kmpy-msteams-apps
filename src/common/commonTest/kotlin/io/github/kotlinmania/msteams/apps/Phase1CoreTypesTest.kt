package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyHttpRequest
import io.github.kotlinmania.kmpy.lang.PyHttpResponse
import io.github.kotlinmania.kmpy.lang.PyHttpStatusError
import io.github.kotlinmania.kmpy.lang.PyHttpUrl
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivityInput
import io.github.kotlinmania.msteams.api.auth.CallerIds
import io.github.kotlinmania.msteams.api.auth.CallerType
import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.ConversationAccount
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.apps.contexts.ClientContext
import io.github.kotlinmania.msteams.apps.events.EventProtocol
import io.github.kotlinmania.msteams.apps.http.HttpMethod
import io.github.kotlinmania.msteams.apps.http.HttpRouteHandler
import io.github.kotlinmania.msteams.apps.http.HttpServerAdapter
import io.github.kotlinmania.msteams.apps.plugins.PlanConflictStreamError
import io.github.kotlinmania.msteams.apps.plugins.PluginActivityEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginActivityResponseEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginActivitySentEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginBase
import io.github.kotlinmania.msteams.apps.plugins.PluginErrorEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginStartEvent
import io.github.kotlinmania.msteams.apps.plugins.StreamCancelledError
import io.github.kotlinmania.msteams.apps.plugins.StreamNotAllowedError
import io.github.kotlinmania.msteams.apps.plugins.StreamTimedOutError
import io.github.kotlinmania.msteams.apps.plugins.TerminalStreamError
import io.github.kotlinmania.msteams.apps.state.StateOptions
import io.github.kotlinmania.msteams.common.storage.LocalStorage
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

private class StubToken : TokenProtocol {
    override val appId: String = "app-1"
    override val appDisplayName: String? = "Stub App"
    override val tenantId: String? = "tenant-1"
    override val serviceUrl: String = "https://smba.trafficmanager.net/teams/"
    override val from: CallerType = CallerIds.BOT.value
    override val fromId: String = "bot-1"
    override val expiration: Long? = null

    override fun isExpired(bufferMs: Int): Boolean = false

    override fun toString(): String = "stub-token"
}

class Phase1CoreTypesTest {
    @Test
    fun oauthConnectionNormalizationAndLookupWork() {
        assertEquals("graph", normalizeConnectionName("  graph  "))
        assertFailsWith<IllegalArgumentException> {
            normalizeConnectionName("   ")
        }

        assertNull(connectionLookupKey(null))
        assertNull(connectionLookupKey(123))
        assertNull(connectionLookupKey("   "))
        assertEquals("graph", connectionLookupKey(" graph "))
    }

    @Test
    fun stateOptionsAndClientContextWork() {
        val defaultOptions = StateOptions()
        assertNull(defaultOptions.storage)
        assertEquals("ts", defaultOptions.keyPrefix)

        val storage = LocalStorage<Any?>()
        val customOptions = StateOptions(storage = storage, keyPrefix = "custom")
        assertSame(storage, customOptions.storage)
        assertEquals("custom", customOptions.keyPrefix)

        val context =
            ClientContext(
                appSessionId = "session-1",
                tenantId = "tenant-1",
                userId = "user-1",
                userName = "User One",
                pageId = "page-1",
                authToken = "token-1",
            )
        assertNull(context.appId)
        assertNull(context.conversationId)
        context.resolvedConversationId = "19:conv@thread.tacv2"
        assertEquals("19:conv@thread.tacv2", context.conversationId)
    }

    @Test
    fun pluginEventsAndLifecycleWork() =
        runTest {
            val botAccount = Account(id = "bot-1")
            val userAccount = Account(id = "user-1")
            val conversation = ConversationAccount(id = "19:conv")
            val activity =
                Activity(
                    from = userAccount,
                    conversation = conversation,
                    type = "message",
                    id = "act-1",
                    recipient = botAccount,
                )
            val convRef =
                ConversationReference(
                    bot = botAccount,
                    conversation = conversation,
                    channelId = "msteams",
                    serviceUrl = "https://smba.trafficmanager.net/teams/",
                )
            val sent = SentActivity(id = "sent-1", activityParams = MessageActivityInput().withText("hi"))
            val invokeResp = InvokeResponse<Any?>(status = 200, body = mapOf("ok" to true))
            val err = IllegalStateException("boom")

            val startEvent = PluginStartEvent(port = 3978)
            assertEquals(3978, startEvent.port)

            val errorEvent = PluginErrorEvent(error = err, activity = activity)
            assertSame(err, errorEvent.error)
            assertSame(activity, errorEvent.activity)

            val activityEvent = PluginActivityEvent(token = StubToken(), activity = activity, conversationRef = convRef)
            assertEquals("app-1", activityEvent.token.appId)

            val sentEvent = PluginActivitySentEvent(activity = sent, conversationRef = convRef)
            assertEquals("sent-1", sentEvent.activity.id)

            val respEvent = PluginActivityResponseEvent(activity = activity, conversationRef = convRef, response = invokeResp)
            assertEquals(200, respEvent.response?.status)

            val plugin = PluginBase()
            plugin.onInit()
            plugin.onStart(startEvent)
            plugin.onStop()
        }

    @Test
    fun streamerErrorsHttpAdapterAndEventProtocolWork() =
        runTest {
            val timedOut = StreamTimedOutError("timeout")
            val notAllowed = StreamNotAllowedError("forbidden")
            val timedOutAsTerminal: TerminalStreamError = timedOut
            val notAllowedAsTerminal: TerminalStreamError = notAllowed
            assertSame(timedOut, timedOutAsTerminal)
            assertSame(notAllowed, notAllowedAsTerminal)

            val req = PyHttpRequest(method = "PUT", url = PyHttpUrl("https://example.test/stream"))
            val resp = PyHttpResponse(statusCode = 409, request = req)
            val conflict = PlanConflictStreamError("conflict", req, resp)
            val conflictAsHttpError: PyHttpStatusError = conflict
            assertSame(conflict, conflictAsHttpError)
            assertEquals(409, conflict.response.statusCode)

            @Suppress("DEPRECATION")
            val cancelled = StreamCancelledError("deprecated cancel")
            val cancelledAsCancellation: CancellationException = cancelled
            assertSame(cancelled, cancelledAsCancellation)

            val adapter =
                object : HttpServerAdapter {
                    override fun registerRoute(
                        method: HttpMethod,
                        path: String,
                        handler: HttpRouteHandler,
                    ) {
                    }

                    override fun serveStatic(
                        path: String,
                        directory: String,
                    ) {
                    }

                    override suspend fun stop() {
                    }
                }
            assertFailsWith<NotImplementedError> {
                adapter.start(3978)
            }

            val event =
                object : EventProtocol {
                    override fun repr(): String = "EventProtocol(ok)"
                }
            assertEquals("EventProtocol(ok)", event.repr())
        }
}
