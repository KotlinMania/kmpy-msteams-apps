// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_plan.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyHttpAsyncClient
import io.github.kotlinmania.kmpy.lang.PyHttpMockTransport
import io.github.kotlinmania.kmpy.lang.PyHttpRequest
import io.github.kotlinmania.kmpy.lang.PyHttpResponse
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyUrl
import io.github.kotlinmania.kmpy.lang.PyWarnings
import io.github.kotlinmania.msteams.api.activities.SentActivity
import io.github.kotlinmania.msteams.api.activities.TypingActivityInput
import io.github.kotlinmania.msteams.api.activities.message.MessageActivityInput
import io.github.kotlinmania.msteams.api.auth.AgenticAppTokenProviderProtocol
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.clients.ApiClient
import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.AgenticIdentity
import io.github.kotlinmania.msteams.api.models.ConversationAccount
import io.github.kotlinmania.msteams.api.models.channeldata.ChannelData
import io.github.kotlinmania.msteams.api.models.conversation.ConversationReference
import io.github.kotlinmania.msteams.api.models.entity.PlanInfoEntity
import io.github.kotlinmania.msteams.api.models.entity.Step
import io.github.kotlinmania.msteams.api.models.entity.UnknownEntity
import io.github.kotlinmania.msteams.cards.AdaptiveCard
import io.github.kotlinmania.msteams.cards.TextBlock
import io.github.kotlinmania.msteams.common.ExperimentalWarning
import io.github.kotlinmania.msteams.common.http.Client
import io.github.kotlinmania.msteams.common.http.ClientOptions
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_plan.py.
// Note: ActivityContext.plan() factory tests remain deferred until ActivityContext is transliterated.
class PlanTest {
    private class PlanHttpRecorder(
        private val failNextRequest: Boolean = false,
    ) {
        val requests: MutableList<PyHttpRequest> = mutableListOf()

        fun buildApiClient(): ApiClient {
            val transport =
                PyHttpMockTransport { request ->
                    requests += request
                    if (failNextRequest) {
                        throw RuntimeException("Plan send failed")
                    }
                    val url = request.url.toString()
                    val body: Map<String, Any?> =
                        when {
                            "replyChains" in url -> mapOf("id" to "reply")
                            request.method == "PUT" -> mapOf("id" to "updated")
                            else -> mapOf("id" to "answer")
                        }
                    PyHttpResponse(
                        statusCode = 200,
                        json = body,
                        headers = mapOf("content-type" to "application/json"),
                    )
                }
            val http =
                Client(
                    ClientOptions(baseUrl = "https://example.com"),
                    http = PyHttpAsyncClient(baseUrl = "https://example.com", transport = transport),
                )
            return ApiClient(serviceUrl = "https://example.com", options = http)
        }

        @Suppress("UNCHECKED_CAST")
        fun requestJson(index: Int): Map<String, Any?> =
            PyJson.loads(requests[index].content.decodeToString()) as Map<String, Any?>
    }

    private fun targetOptions(
        api: ApiClient,
        replyToId: String = "prompt",
        replyChain: PlanReplyChain? = null,
    ): Map<String, Any?> =
        buildMap {
            put("conversation_id", "chat")
            put("reply_to_id", replyToId)
            put("api_client", api)
            if (replyChain != null) {
                put("reply_chain", replyChain)
            }
        }

    @Test
    fun constructorEmitsPreviewWarningWithoutNetworkCalls() {
        val recorder = PlanHttpRecorder()
        val api = recorder.buildApiClient()
        PyWarnings.catchWarnings(record = true) { caught ->
            Plan(targetOptions(api))
            assertTrue(caught.any { it.warning is ExperimentalWarning && "ExperimentalTeamsPlan" in it.message })
        }
        assertEquals(0, recorder.requests.size)
    }

    @Test
    fun lifecycleControlsSendTypingActivitiesAndEmitSentEvent() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                val steps = listOf(Step(id = "lookup", version = 1, title = "Lookup", status = "active"))
                val cases =
                    listOf(
                        "start" to "start",
                        "update" to "continue",
                        "stop" to "stop",
                        "error" to "error",
                    )
                for ((method, operation) in cases) {
                    val recorder = PlanHttpRecorder()
                    val api = recorder.buildApiClient()
                    val plan = Plan(targetOptions(api, replyToId = "original-prompt"))
                    val sentEvents = mutableListOf<Any?>()
                    plan.events.on("sent") { value: Any? -> sentEvents += value }
                    when (method) {
                        "start" -> plan.start(steps)
                        "update" -> plan.update(steps)
                        "stop" -> plan.stop()
                        else -> plan.error()
                    }
                    assertEquals(1, recorder.requests.size)
                    val payload = recorder.requestJson(0)
                    val expectedEntity =
                        buildMap<String, Any?> {
                            put("type", "planInfo")
                            put("planType", operation)
                            if (method == "start" || method == "update") {
                                put(
                                    "steps",
                                    listOf(
                                        mapOf(
                                            "id" to "lookup",
                                            "version" to 1L,
                                            "title" to "Lookup",
                                            "status" to "active",
                                        ),
                                    ),
                                )
                            }
                        }
                    assertEquals(
                        mapOf<String, Any?>(
                            "type" to "typing",
                            "replyToId" to "original-prompt",
                            "conversation" to mapOf("id" to "chat"),
                            "entities" to listOf(expectedEntity),
                        ),
                        payload,
                    )
                    assertEquals(1, sentEvents.size)
                    val sent = sentEvents[0] as SentActivity
                    assertEquals("DO_NOT_USE_PLACEHOLDER_ID", sent.id)
                }
            }
        }

    @Test
    fun completeStringAddsCompletionEntityAndEmitsSent() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                val recorder = PlanHttpRecorder()
                val plan = Plan(targetOptions(recorder.buildApiClient()))
                val sentEvents = mutableListOf<Any?>()
                plan.events.on("sent") { value: Any? -> sentEvents += value }
                val result = plan.complete("Done")

                assertEquals(1, recorder.requests.size)
                assertEquals("answer", result.id)
                assertEquals(1, sentEvents.size)
                assertEquals(result, sentEvents[0])
                val payload = recorder.requestJson(0)
                assertEquals("Done", payload["text"])
                assertEquals("prompt", payload["replyToId"])
                assertEquals(mapOf("id" to "chat"), payload["conversation"])
                assertEquals(listOf(mapOf("type" to "planInfo", "planType" to "complete")), payload["entities"])
            }
        }

    @Test
    fun completionBuildsIndependentMessagesWithoutSending() {
        PyWarnings.catchWarnings(record = false) {
            val recorder = PlanHttpRecorder()
            val plan = Plan(targetOptions(recorder.buildApiClient()))
            val original = plan.modelDump()

            val first = plan.completion()
            val second = plan.completion()
            val secondDump = second.modelDump()
            assertEquals(
                mapOf<String, Any?>(
                    "type" to "message",
                    "replyToId" to "prompt",
                    "entities" to listOf(mapOf("type" to "planInfo", "planType" to "complete")),
                ),
                first.modelDump(byAlias = true, excludeNone = true),
            )
            assertEquals(original, plan.modelDump())
            assertEquals(0, recorder.requests.size)

            assertNotSame(first, second)
            assertNotSame(first.entities, second.entities)
            first.withText("Only the first message").withTextFormat("markdown")
            first.addEntity(UnknownEntity.modelValidate(mapOf("type" to "appMetadata", "value" to "kept")))
            first.replyToId = "other-prompt"
            assertEquals(secondDump, second.modelDump())
            assertEquals(secondDump, plan.completion().modelDump())
            assertEquals("prompt", plan.replyToId)
        }
    }

    @Test
    fun failedAndRejectedSendsDoNotEmitSent() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                val failRecorder = PlanHttpRecorder(failNextRequest = true)
                val failPlan = Plan(targetOptions(failRecorder.buildApiClient()))
                val failEvents = mutableListOf<Any?>()
                failPlan.events.on("sent") { value: Any? -> failEvents += value }
                assertFailsWith<RuntimeException> {
                    failPlan.complete("Done")
                }
                assertEquals(0, failEvents.size)

                for (op in listOf("start", "continue", "stop", "error")) {
                    val recorder = PlanHttpRecorder()
                    val plan = Plan(targetOptions(recorder.buildApiClient()))
                    val events = mutableListOf<Any?>()
                    plan.events.on("sent") { value: Any? -> events += value }
                    val msg =
                        plan
                            .completion()
                            .withText("Done")
                            .addEntity(PlanInfoEntity(planType = op))
                    val before = msg.modelDump()
                    assertFailsWith<IllegalArgumentException> {
                        plan.complete(msg)
                    }
                    assertEquals(0, recorder.requests.size)
                    assertEquals(0, events.size)
                    assertEquals(before, msg.modelDump())
                }
            }
        }

    @Test
    fun completeMessagePreservesMetadataWithoutMutatingInput() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                for (hasCompletion in listOf(false, true)) {
                    val recorder = PlanHttpRecorder()
                    val plan = Plan(targetOptions(recorder.buildApiClient()))
                    val card = AdaptiveCard(version = "1.5", body = listOf(TextBlock(text = "Card answer")))
                    val channelData = ChannelData.modelValidate(mapOf("channel" to mapOf("id" to "channel")))
                    val metadata =
                        UnknownEntity.modelValidate(
                            mapOf("type" to "appMetadata", "value" to mapOf("items" to listOf("kept"))),
                        )
                    val message = (if (hasCompletion) plan.completion() else MessageActivityInput())
                    message
                        .withText("Done")
                        .withTextFormat("markdown")
                        .addCard(card)
                        .withChannelData(channelData)
                    message.addEntity(metadata)
                    message.replyToId = "other"
                    message.conversation = ConversationAccount(id = "other-chat")
                    val before = message.modelDump()

                    plan.complete(message)
                    assertEquals(before, message.modelDump())
                    assertEquals(1, recorder.requests.size)
                    val payload = recorder.requestJson(0)
                    assertEquals("Done", payload["text"])
                    assertEquals("markdown", payload["textFormat"])
                    assertEquals("prompt", payload["replyToId"])
                    assertEquals(mapOf("id" to "chat"), payload["conversation"])
                }
            }
        }

    @Test
    fun planUsesRuntimeEndpointAndTokenProviderForBotAndAgenticCallers() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                for (agentic in listOf(false, true)) {
                    val requests = mutableListOf<PyHttpRequest>()
                    val transport =
                        PyHttpMockTransport { request ->
                            requests += request
                            PyHttpResponse(statusCode = 202)
                        }
                    var appCalls = 0
                    var agenticCalls = 0
                    val provider =
                        object : AgenticAppTokenProviderProtocol {
                            override fun getAppToken(scope: String, tenantId: String?): Any {
                                appCalls += 1
                                assertEquals(PUBLIC.botScope, scope)
                                return "test-bot-token"
                            }

                            override fun getAgenticAppToken(
                                scope: String,
                                agenticAppId: String,
                                tenantId: String?,
                            ): Any {
                                agenticCalls += 1
                                assertEquals(PUBLIC.agentBotScope, scope)
                                assertEquals("agent", agenticAppId)
                                assertEquals("tenant", tenantId)
                                return "test-agent-token"
                            }
                        }
                    val identity =
                        AgenticIdentity(
                            agenticAppBlueprintId = "blueprint",
                            agenticAppId = "agent",
                            tenantId = "tenant",
                        )
                    val httpClient = PyHttpAsyncClient(transport = transport)
                    try {
                        val api =
                            ApiClient(
                                "https://different.example.com",
                                Client(ClientOptions(baseUrl = "https://different.example.com"), http = httpClient),
                                tokenProvider = provider,
                                agenticIdentity = if (agentic) identity else null,
                            )
                        Plan(targetOptions(api)).stop()
                    } finally {
                        httpClient.aclose()
                    }
                    assertEquals(1, requests.size)
                    val parsedRequestUrl = PyUrl.urlsplit(requests[0].url.toString())
                    assertEquals("different.example.com", parsedRequestUrl.hostname)
                    assertEquals("/v3/conversations/chat/activities", parsedRequestUrl.path)
                    assertEquals(
                        mapOf<String, Any?>(
                            "type" to "typing",
                            "replyToId" to "prompt",
                            "conversation" to mapOf("id" to "chat"),
                            "entities" to listOf(mapOf("type" to "planInfo", "planType" to "stop")),
                        ),
                        PyJson.loads(requests[0].content.decodeToString()),
                    )
                    if (agentic) {
                        assertEquals("Bearer test-agent-token", requests[0].headers["authorization"])
                        assertEquals(0, appCalls)
                        assertEquals(1, agenticCalls)
                    } else {
                        assertEquals("Bearer test-bot-token", requests[0].headers["authorization"])
                        assertEquals(1, appCalls)
                        assertEquals(0, agenticCalls)
                    }
                }
            }
        }

    @Test
    fun sendRoutesPlanWithExistingIdToCreateNotUpdate() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                val recorder = PlanHttpRecorder()
                val api = recorder.buildApiClient()
                val ref =
                    ConversationReference(
                        activityId = "prompt",
                        bot = Account(id = "bot"),
                        conversation = ConversationAccount(id = "chat"),
                        channelId = "msteams",
                        serviceUrl = "https://example.com",
                    )
                val activity =
                    MessageActivityInput(
                        id = "answer",
                        text = "Done",
                        replyToId = "prompt",
                        entities = listOf(PlanInfoEntity(planType = "complete")),
                    )
                val result = sendOrUpdateActivity(api, activity, ref)
                assertEquals("POST", recorder.requests[0].method)
                assertEquals("answer", result.id)
            }
        }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun serializationAndReplyChainRoutingPreservePlacementAndTypingTarget() =
        runTest {
            PyWarnings.catchWarningsSuspend(record = false) {
                val recorder = PlanHttpRecorder()
                val api = recorder.buildApiClient()
                val chain = PlanReplyChain(chatOrChannelId = "19:chat@unq.gbl.spaces", replyChainId = "root")
                val original = Plan(targetOptions(api, replyChain = chain))
                val dumped = original.modelDump(byAlias = false)
                assertEquals(
                    mapOf<String, Any?>(
                        "conversation_id" to "chat",
                        "reply_to_id" to "prompt",
                        "reply_chain" to
                            mapOf(
                                "chat_or_channel_id" to "19:chat@unq.gbl.spaces",
                                "reply_chain_id" to "root",
                            ),
                    ),
                    dumped,
                )

                // Restoring with replyChain: complete posts to replyChains, stop posts to conversation
                val restoredChain = PlanReplyChain.modelValidate(dumped["reply_chain"] as Map<String, Any?>)
                val restored = Plan(targetOptions(api, replyChain = restoredChain))
                restored.complete("Done")
                val replyChainUrl = recorder.requests[0].url.toString()
                assertTrue("/v3/conversations/19%3Achat%40unq.gbl.spaces/replyChains/root" in replyChainUrl)
                val completePayload = recorder.requestJson(0)
                assertEquals("prompt", completePayload["replyToId"])
                assertEquals(mapOf("id" to "19:chat@unq.gbl.spaces"), completePayload["conversation"])

                restored.stop()
                val stopUrl = recorder.requests[1].url.toString()
                assertTrue(stopUrl.endsWith("/v3/conversations/chat/activities"))
                assertEquals(TypingActivityInput().type, recorder.requestJson(1)["type"])

                // Without reply_chain: modelDump omits reply_chain and supports byAlias=true
                val noChain = Plan(targetOptions(api))
                assertEquals(
                    mapOf("conversation_id" to "chat", "reply_to_id" to "prompt"),
                    noChain.modelDump(byAlias = false),
                )
                assertEquals(
                    mapOf("conversationId" to "chat", "replyToId" to "prompt"),
                    noChain.modelDump(byAlias = true),
                )
            }
        }
}
