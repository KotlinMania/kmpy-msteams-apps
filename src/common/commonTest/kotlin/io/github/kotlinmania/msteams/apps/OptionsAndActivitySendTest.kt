// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_activity_send.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyHttpAsyncClient
import io.github.kotlinmania.kmpy.lang.PyHttpMockTransport
import io.github.kotlinmania.kmpy.lang.PyHttpRequest
import io.github.kotlinmania.kmpy.lang.PyHttpResponse
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyOs
import io.github.kotlinmania.kmpy.lang.PyWarnings
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivityInput
import io.github.kotlinmania.msteams.api.clients.ApiClient
import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.AgenticIdentity
import io.github.kotlinmania.msteams.api.models.ConversationAccount
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.apps.contexts.FunctionContext
import io.github.kotlinmania.msteams.cards.AdaptiveCard
import io.github.kotlinmania.msteams.common.http.Client
import io.github.kotlinmania.msteams.common.http.ClientOptions
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SERVICE_URL = "https://service.example"

private class ActivityHttpRecorder {
    val requests: MutableList<PyHttpRequest> = mutableListOf()

    fun buildApiClient(): ApiClient {
        val transport =
            PyHttpMockTransport { request ->
                requests.add(request)
                val url = request.url.toString()
                val body: Map<String, Any?> =
                    when {
                        "/members/" in url -> mapOf("id" to "user-456", "name" to "Test User")
                        url.endsWith("/v3/conversations") -> mapOf("id" to "new-conv")
                        request.method == "PUT" && "isTargetedActivity=true" in url -> mapOf("id" to "updated-targeted")
                        request.method == "PUT" -> mapOf("id" to "updated")
                        "replyChains" in url && "isTargetedActivity=true" in url -> mapOf("id" to "reply-targeted")
                        "replyChains" in url -> mapOf("id" to "reply")
                        "isTargetedActivity=true" in url -> mapOf("id" to "created-targeted")
                        else -> mapOf("id" to "created")
                    }
                PyHttpResponse(
                    statusCode = 200,
                    json = body,
                    headers = mapOf("content-type" to "application/json"),
                )
            }
        val http =
            Client(
                ClientOptions(baseUrl = SERVICE_URL),
                http = PyHttpAsyncClient(baseUrl = SERVICE_URL, transport = transport),
            )
        return ApiClient(serviceUrl = SERVICE_URL, options = http)
    }

    @Suppress("UNCHECKED_CAST")
    fun requestJson(index: Int): Map<String, Any?> =
        PyJson.loads(requests[index].content.decodeToString()) as Map<String, Any?>
}

class OptionsAndActivitySendTest {
    private fun sampleRef(): ConversationReference =
        ConversationReference(
            bot = Account(id = "bot-id", name = "Bot"),
            conversation = ConversationAccount(id = "chat-1"),
            channelId = "msteams",
            serviceUrl = SERVICE_URL,
        )

    private fun targetedMessage(text: String = "hello"): MessageActivityInput =
        MessageActivityInput(text = text).withRecipient(
            Account(id = "user-1", name = "User", role = "user"),
            isTargeted = true,
        )

    @Test
    fun parseBoolEnvVarHandlesAcceptedFormsAndRejectsInvalid() {
        PyOs.environ.withOverride("TEST_BOOL_FLAG", null) {
            assertNull(parseBoolEnvVar("TEST_BOOL_FLAG"))
        }
        PyOs.environ.withOverride("TEST_BOOL_FLAG", "   ") {
            assertNull(parseBoolEnvVar("TEST_BOOL_FLAG"))
        }
        for (truthy in listOf("1", "true", "YES", "On")) {
            PyOs.environ.withOverride("TEST_BOOL_FLAG", truthy) {
                assertEquals(true, parseBoolEnvVar("TEST_BOOL_FLAG"))
            }
        }
        for (falsy in listOf("0", "false", "NO", "Off")) {
            PyOs.environ.withOverride("TEST_BOOL_FLAG", falsy) {
                assertEquals(false, parseBoolEnvVar("TEST_BOOL_FLAG"))
            }
        }
        PyOs.environ.withOverride("TEST_BOOL_FLAG", "maybe") {
            assertFailsWith<IllegalArgumentException> {
                parseBoolEnvVar("TEST_BOOL_FLAG")
            }
        }
    }

    @Test
    fun internalAppOptionsFromTypeddictResolvesDefaultsAndOverrides() {
        PyWarnings.catchWarnings(record = false) {
            val defaults = InternalAppOptions.fromTypeddict(emptyMap())
            assertFalse(defaults.dangerouslyAllowUnauthenticatedRequests)
            assertEquals("graph", defaults.defaultConnectionName)
            assertFalse(defaults.fetchUserToken)
            assertEquals("/api/messages", defaults.messagingEndpoint)

            val autoFetch =
                InternalAppOptions.fromTypeddict(
                    mapOf("default_connection_name" to "custom-conn"),
                )
            assertEquals("custom-conn", autoFetch.defaultConnectionName)
            assertTrue(autoFetch.fetchUserToken)

            val skipAuthCompat =
                InternalAppOptions.fromTypeddict(
                    mapOf("skip_auth" to true, "fetch_user_token" to false),
                )
            assertTrue(skipAuthCompat.dangerouslyAllowUnauthenticatedRequests)
            assertFalse(skipAuthCompat.fetchUserToken)

            PyOs.environ.withOverride(DANGEROUSLY_ALLOW_UNAUTHENTICATED_REQUESTS_ENV_VAR, "true") {
                val fromEnv = InternalAppOptions.fromTypeddict(emptyMap())
                assertTrue(fromEnv.dangerouslyAllowUnauthenticatedRequests)
            }
        }
    }

    @Test
    fun sendOrUpdateActivityCoversCreateReplyChainUpdateAndTargeted() =
        runTest {
            val recorder = ActivityHttpRecorder()
            val api = recorder.buildApiClient()
            val ref = sampleRef()

            val created = sendOrUpdateActivity(api, MessageActivityInput(text = "hello"), ref)
            assertEquals("created", created.id)
            assertEquals("POST", recorder.requests[0].method)
            val createdUrl = recorder.requests[0].url.toString()
            assertTrue(createdUrl.endsWith("/v3/conversations/chat-1/activities"))

            val reply = sendOrUpdateActivity(api, MessageActivityInput(text = "hello"), ref, replyChainId = "root-1")
            assertEquals("reply", reply.id)
            assertTrue("/v3/conversations/chat-1/replyChains/root-1" in recorder.requests[1].url.toString())

            val replyTargeted = sendOrUpdateActivity(api, targetedMessage(), ref, replyChainId = "root-1")
            assertEquals("reply-targeted", replyTargeted.id)
            assertTrue(
                "/v3/conversations/chat-1/replyChains/root-1?isTargetedActivity=true" in
                    recorder.requests[2].url.toString(),
            )

            val existing = MessageActivityInput(text = "edited").also { it.id = "existing-1" }
            val updated = sendOrUpdateActivity(api, existing, ref, replyChainId = "root-1")
            assertEquals("updated", updated.id)
            assertEquals("PUT", recorder.requests[3].method)
            val updatedUrl = recorder.requests[3].url.toString()
            assertTrue(updatedUrl.endsWith("/v3/conversations/chat-1/activities/existing-1"))

            val existingTargeted = targetedMessage("edited-targeted").also { it.id = "existing-2" }
            val updatedTargeted =
                sendOrUpdateActivity(
                    api,
                    existingTargeted,
                    ref,
                    agenticIdentity = AgenticIdentity(agenticAppBlueprintId = "bp-1"),
                    replyChainId = "root-1",
                )
            assertEquals("updated-targeted", updatedTargeted.id)
            assertEquals("PUT", recorder.requests[4].method)
            assertTrue("isTargetedActivity=true" in recorder.requests[4].url.toString())
            val outboundTargeted = recorder.requestJson(4)
            assertFalse("recipient" in outboundTargeted)
            assertNotNull(updatedTargeted.activityParams.recipient)
            assertEquals("user-1", updatedTargeted.activityParams.recipient?.id)
        }

    @Test
    fun functionContextSendResolvesConversationAndHandlesAllInputs() =
        runTest {
            val recorder = ActivityHttpRecorder()
            val api = recorder.buildApiClient()

            val unstarted =
                FunctionContext(
                    appSessionId = "session-1",
                    tenantId = "tenant-789",
                    userId = "user-456",
                    userName = "Test User",
                    pageId = "page-001",
                    authToken = "token-abc",
                    id = null,
                    name = null,
                    api = api,
                    data = mapOf("k" to "v"),
                )
            assertFailsWith<IllegalArgumentException> {
                unstarted.send("Hello")
            }

            val withChat =
                FunctionContext(
                    appSessionId = "session-1",
                    tenantId = "tenant-789",
                    userId = "user-456",
                    userName = "Test User",
                    pageId = "page-001",
                    authToken = "token-abc",
                    chatId = "conv-123",
                    id = "bot-123",
                    name = "Test Bot",
                    api = api,
                    data = mapOf("k" to "v"),
                )
            val sentStr: SentActivity? = withChat.send("Hello world")
            assertNotNull(sentStr)
            assertEquals("created", sentStr.id)
            assertTrue("/v3/conversations/conv-123/members/user-456" in recorder.requests[0].url.toString())
            val sentUrl = recorder.requests[1].url.toString()
            assertTrue(sentUrl.endsWith("/v3/conversations/conv-123/activities"))
            val bodyStr = recorder.requestJson(1)
            assertEquals("Hello world", bodyStr["text"])

            val sentCard = withChat.send(AdaptiveCard(version = "1.4"))
            assertNotNull(sentCard)
            assertEquals("created", sentCard.id)

            val noChatCtx =
                FunctionContext(
                    appSessionId = "session-1",
                    tenantId = "tenant-789",
                    userId = "user-456",
                    userName = "Test User",
                    pageId = "page-001",
                    authToken = "token-abc",
                    id = "bot-123",
                    name = "Test Bot",
                    api = api,
                    data = mapOf("k" to "v"),
                )
            val createdConvResult = noChatCtx.send(MessageActivityInput(text = "Personal DM"))
            assertNotNull(createdConvResult)
            assertEquals("new-conv", noChatCtx.resolvedConversationId)
            assertTrue(recorder.requests.any { it.url.toString().endsWith("/v3/conversations/new-conv/activities") })
        }
}
