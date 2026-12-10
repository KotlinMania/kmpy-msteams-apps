package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.httpx2.MockTransport
import io.github.kotlinmania.httpx2.Request
import io.github.kotlinmania.httpx2.Response
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.msteams.api.auth.ClientCredentials
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.apps.auth.InboundActivityTokenValidator
import io.github.kotlinmania.msteams.apps.http.FastAPIAdapter
import io.github.kotlinmania.msteams.apps.http.HttpServer
import io.github.kotlinmania.msteams.apps.socketmode.SocketActivityEnvelope
import io.github.kotlinmania.msteams.apps.socketmode.SocketModeAdapter
import io.github.kotlinmania.msteams.apps.socketmode.SocketModeOptions
import io.github.kotlinmania.msteams.common.http.Client
import io.github.kotlinmania.msteams.common.http.ClientOptions
import io.github.kotlinmania.pyjwt.encode
import io.github.kotlinmania.pyjwt.getDefaultAlgorithms
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val TEST_RSA_KID: String = "test-kid-1"

private const val TEST_RSA_PRIV_JWK_JSON: String =
    """{"kty":"RSA","kid":"test-kid-1","use":"sig","alg":"RS256","n":"n4EPtAOCc9AlkeQHPzHStgAbgs7bTZLwUBZdR8_KuKPEHLd4rHVTeT-O-XV2jRojdNhxJWTDvNd7nqQ0VEiZQHz_AJmSCpMaJMRBSFKrKb2wqVwGU_NsYOYL-QtiWN2lbzcEe6XC0dApr5ydQLrHqkHHig3RBordaZ6Aj-oBHqFEHYpPe7Tpe-OfVfHd1E6cS6M1FZcD1NNLYD5lFHpPI9bTwJlsde3uhGqC0ZCuEHg8lhzwOHrtIQbS0FVbb9k3-tVTU4fg_3L_vniUFAKwuCLqKnS2BYwdq_mzSnbLY7h_qixoR7jig3__kRhuaxwUkRz5iaiQkqgc5gHdrNP5zw","e":"AQAB","d":"bWUC9B-EFRIo8kpGfh0ZuyGPvMNKvYWNtB_ikiH9k20eT-O1q_I78eiZkpXxXQ0UTEs2LsNRS-8uJbvQ-A1irkwMSMkK1J3XTGgdrhCku9gRldY7sNA_AKZGh-Q661_42rINLRCe8W-nZ34ui_qOfkLnK9QWDDqpaIsA-bMwWWSDFu2MUBYwkHTMEzLYGqOe04noqeq1hExBTHBOBdkMXiuFhUq1BU6l-DqEiWxqg82sXt2h-LMnT3046AOYJoRioz75tSUQfGCshWTBnP5uDjd18kKhyv07lhfSJdrPdM5Plyl21hsFf4L_mHCuoFau7gdsPfHPxxjVOcOpBrQzwQ","p":"3Slxg_DwTXJcb6095RoXygQCAZ5RnAvZlno1yhHtnUex_fp7AZ_9nRaO7HX_-SFfGQeutao2TDjDAWU4Vupk8rw9JR0AzZ0N2fvuIAmr_WCsmGpeNqQnev1T7IyEsnh8UMt-n5CafhkikzhEsrmndH6LxOrvRJlsPp6Zv8bUq0k","q":"uKE2dh-cTf6ERF4k4e_jy78GfPYUIaUyoSSJuBzp3Cubk3OCqs6grT8bR_cu0Dm1MZwWmtdqDyI95HrUeq3MP15vMMON8lHTeZu2lmKvwqW7anV5UzhM1iZ7z4yMkuUwFWoBvyY898EXvRD-hdqRxHlSqAZ192zB3pVFJ0s7pFc","dp":"B8PVvXkvJrj2L-GYQ7v3y9r6Kw5g9SahXBwsWUzp19TVlgI-YV85q1NIb1rxQtD-IsXXR3-TanevuRPRt5OBOdiMGQp8pbt26gljYfKU_E9xn-RULHz0-ed9E9gXLKD4VGngpz-PfQ_q29pk5xWHoJp009Qf1HvChixRX59ehik","dq":"CLDmDGduhylc9o7r84rEUVn7pzQ6PF83Y-iBZx5NT-TpnOZKF1pErAMVeKzFEl41DlHHqqBLSM0W1sOFbwTxYWZDm6sI6og5iTbwQGIC3gnJKbi_7k_vJgGHwHxgPaX2PnvP-zyEkDERuf-ry4c_Z11Cq9AqC2yeL6kdKT1cYF8","qi":"3PiqvXQN0zwMeE-sBvZgi289XP9XCQF3VWqPzMKnIgQp7_Tugo6-NZBKCQsMf3HaEGBjTVJs_jcK8-TRXvaKe-7ZMaQj8VfBdYkssbu0NKDDhjJ-GtiseaDVWt7dcH0cfwxgFUHpQh7FoCrjFJ6h6ZEpMF6xmujs4qMpPz8aaI4"}"""

private const val TEST_RSA_PUB_JWK_JSON: String =
    """{"kty":"RSA","kid":"test-kid-1","use":"sig","alg":"RS256","n":"n4EPtAOCc9AlkeQHPzHStgAbgs7bTZLwUBZdR8_KuKPEHLd4rHVTeT-O-XV2jRojdNhxJWTDvNd7nqQ0VEiZQHz_AJmSCpMaJMRBSFKrKb2wqVwGU_NsYOYL-QtiWN2lbzcEe6XC0dApr5ydQLrHqkHHig3RBordaZ6Aj-oBHqFEHYpPe7Tpe-OfVfHd1E6cS6M1FZcD1NNLYD5lFHpPI9bTwJlsde3uhGqC0ZCuEHg8lhzwOHrtIQbS0FVbb9k3-tVTU4fg_3L_vniUFAKwuCLqKnS2BYwdq_mzSnbLY7h_qixoR7jig3__kRhuaxwUkRz5iaiQkqgc5gHdrNP5zw","e":"AQAB"}"""

private fun sampleMessageActivity(
    id: String = "msg-1",
    text: String = "hello bot",
    attachments: List<Map<String, Any?>>? = null,
): Map<String, Any?> =
    buildMap {
        put("type", "message")
        put("id", id)
        put("channelId", "msteams")
        put("serviceUrl", "https://smba.trafficmanager.net/teams")
        put("from", mapOf("id" to "user-1", "name" to "Alice"))
        put("recipient", mapOf("id" to "bot-1", "name" to "TeamsBot"))
        put("conversation", mapOf("id" to "conv-1", "conversationType" to "personal"))
        put("text", text)
        if (attachments != null) {
            put("attachments", attachments)
        }
    }

class TeamsAppsTest {
    @Test
    fun testAppMessagePatternRoutingAndReplyOverMockTransport() =
        runTest {
            val outboundRequests = mutableListOf<Pair<String, Map<*, *>?>>()
            val transport =
                MockTransport { req: Request ->
                    if (req.url.path.endsWith("/oauth2/v2.0/token")) {
                        val fakeJwt =
                            encode(
                                payload =
                                    mapOf(
                                        "appid" to "app-1",
                                        "tid" to "tenant-1",
                                        "exp" to (PyTime.time().toLong() + 3600L),
                                    ),
                                key = "local-hs256-secret",
                                algorithm = "HS256",
                            )
                        Response(200, json = mapOf("access_token" to fakeJwt, "expires_in" to 3600), request = req)
                    } else if (req.method == "POST" && req.url.path.endsWith("/activities")) {
                        val parsed = PyJson.loads(req.content.decodeToString()) as? Map<*, *>
                        outboundRequests.add(req.url.toString() to parsed)
                        Response(201, json = mapOf("id" to "reply-99"), request = req)
                    } else {
                        Response(404, request = req)
                    }
                }

            val adapter = FastAPIAdapter()
            val mockAsyncClient = AsyncClient(transport = transport)
            val app =
                App(
                    clientId = "app-1",
                    clientSecret = "secret-1",
                    tenantId = "tenant-1",
                    client = Client(options = ClientOptions(), http = mockAsyncClient),
                    httpServerAdapter = adapter,
                    dangerouslyAllowUnauthenticatedRequests = true,
                    tokenHttpClient = mockAsyncClient,
                )

            val receivedTexts = mutableListOf<String>()
            app.onMessagePattern(Regex("^hello\\s+(.+)$")) { ctx ->
                receivedTexts.add(ctx.activity.text)
                ctx.send("Echo: ${ctx.activity.text}")
            }

            app.initialize()

            val response =
                adapter.dispatch(
                    "POST",
                    "/api/messages",
                    mapOf(
                        "headers" to emptyMap<String, String>(),
                        "body" to sampleMessageActivity(text = "hello teams"),
                    ),
                )

            assertEquals(200, response["status"])
            assertEquals(listOf("hello teams"), receivedTexts)
            assertEquals(1, outboundRequests.size)
            assertEquals("Echo: hello teams", outboundRequests.first().second?.get("text"))
        }

    @Test
    fun testHttpServerValidatesRealRs256JwtViaJwks() =
        runTest {
            val rsaPrivateKey = checkNotNull(getDefaultAlgorithms().getValue("RS256").fromJwk(TEST_RSA_PRIV_JWK_JSON))
            val jwk = PyJson.loads(TEST_RSA_PUB_JWK_JSON)

            val jwksTransport =
                MockTransport { req: Request ->
                    when {
                        req.url.path.endsWith("/keys") || req.url.path.endsWith("/jwks") ->
                            Response(
                                200,
                                json = mapOf("keys" to listOf(jwk)),
                                request = req,
                            )
                        else -> Response(404, request = req)
                    }
                }

            val validator =
                InboundActivityTokenValidator(
                    appId = "app-rs256",
                    httpClient = AsyncClient(transport = jwksTransport),
                )

            val adapter = FastAPIAdapter()
            val server = HttpServer(adapter)
            var seenActivityId: String? = null
            server.onRequest = { event ->
                seenActivityId = event.body.id
                InvokeResponse(status = 200, body = mapOf("ok" to true))
            }
            server.initialize(
                credentials = ClientCredentials(clientId = "app-rs256", clientSecret = "s", tenantId = "t"),
                tokenValidatorOverride = validator,
            )

            // 1. Missing Authorization header -> 401
            val unauthResp =
                adapter.dispatch(
                    "POST",
                    "/api/messages",
                    mapOf("headers" to emptyMap<String, String>(), "body" to sampleMessageActivity()),
                )
            assertEquals(401, unauthResp["status"])

            // 2. Valid RS256-signed Bot Framework JWT -> 200
            val now = PyTime.time().toLong()
            val validToken =
                encode(
                    payload =
                        mapOf(
                            "iss" to "https://api.botframework.com",
                            "aud" to "app-rs256",
                            "serviceurl" to "https://smba.trafficmanager.net/teams",
                            "iat" to (now - 10L),
                            "nbf" to (now - 10L),
                            "exp" to (now + 3600L),
                        ),
                    key = rsaPrivateKey,
                    algorithm = "RS256",
                    headers = mapOf("kid" to TEST_RSA_KID),
                )

            val okResp =
                adapter.dispatch(
                    "POST",
                    "/api/messages",
                    mapOf(
                        "headers" to mapOf("Authorization" to "Bearer $validToken"),
                        "body" to sampleMessageActivity(id = "msg-rs256"),
                    ),
                )
            assertEquals(200, okResp["status"])
            assertEquals("msg-rs256", seenActivityId)
        }

    @Test
    fun testTokenManagerOAuth2ClientCredentialsCaching() =
        runTest {
            var tokenCalls = 0
            val transport =
                MockTransport { req: Request ->
                    tokenCalls += 1
                    val jwt =
                        encode(
                            payload =
                                mapOf(
                                    "appid" to "app-1",
                                    "tid" to "tenant-1",
                                    "exp" to (PyTime.time().toLong() + 3600L),
                                ),
                            key = "secret",
                            algorithm = "HS256",
                        )
                    Response(200, json = mapOf("access_token" to jwt, "expires_in" to 3600), request = req)
                }

            val manager =
                TokenManager(
                    credentials = ClientCredentials(clientId = "app-1", clientSecret = "sec-1", tenantId = "tenant-1"),
                    httpClient = AsyncClient(transport = transport),
                )

            val first = manager.getBotToken()
            val second = manager.getBotToken()
            assertNotNull(first)
            assertNotNull(second)
            assertEquals(first.toString(), second.toString())
            assertEquals(1, tokenCalls)
        }

    @Test
    fun testAppInvokeRoutingAndSocketModeEnvelopeDispatch() =
        runTest {
            val adapter = FastAPIAdapter()
            val app =
                App(
                    clientId = "app-1",
                    httpServerAdapter = adapter,
                    dangerouslyAllowUnauthenticatedRequests = true,
                )

            app.onDialogOpen("edit_profile") { _ ->
                InvokeResponse(status = 200, body = mapOf("task" to mapOf("type" to "message", "value" to "opened")))
            }

            app.initialize()

            val invokeActivity =
                mapOf(
                    "type" to "invoke",
                    "name" to "task/fetch",
                    "id" to "inv-1",
                    "channelId" to "msteams",
                    "serviceUrl" to "https://smba.trafficmanager.net/teams",
                    "from" to mapOf("id" to "user-1", "name" to "Alice"),
                    "recipient" to mapOf("id" to "bot-1", "name" to "TeamsBot"),
                    "conversation" to mapOf("id" to "conv-1", "conversationType" to "personal"),
                    "value" to mapOf("data" to mapOf("dialog_id" to "edit_profile")),
                )

            val httpResp =
                adapter.dispatch(
                    "POST",
                    "/api/messages",
                    mapOf("headers" to emptyMap<String, String>(), "body" to invokeActivity),
                )
            assertEquals(200, httpResp["status"])
            @Suppress("UNCHECKED_CAST")
            val bodyMap = httpResp["body"] as? Map<String, Any?>
            assertNotNull(bodyMap)
            assertTrue(bodyMap.containsKey("task"))

            // Also verify SocketModeAdapter dispatches the same invoke envelope cleanly
            val socketAdapter =
                SocketModeAdapter(
                    options = SocketModeOptions(geos = listOf("amer")),
                    processActivity = { event -> app.processActivityEvent(event) },
                    getAppToken = { null },
                    clientId = "app-1",
                )
            val replyFrame =
                socketAdapter.handleEnvelope(
                    SocketActivityEnvelope(
                        protocolVersion = 1,
                        envelopeId = "env-42",
                        type = "invoke",
                        payload = invokeActivity,
                    ),
                )
            assertNotNull(replyFrame)
            assertEquals(200, replyFrame.status)
            assertEquals("env-42", replyFrame.envelopeId)
        }
}
