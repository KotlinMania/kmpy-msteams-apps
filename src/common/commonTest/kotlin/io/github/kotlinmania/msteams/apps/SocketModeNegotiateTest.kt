// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_socket_mode_negotiate.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyDatetime
import io.github.kotlinmania.kmpy.lang.PyHttpAsyncClient
import io.github.kotlinmania.kmpy.lang.PyHttpMockTransport
import io.github.kotlinmania.kmpy.lang.PyHttpRequest
import io.github.kotlinmania.kmpy.lang.PyHttpResponse
import io.github.kotlinmania.kmpy.lang.PyLogRecord
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyTimedelta
import io.github.kotlinmania.kmpy.lang.PyTimezone
import io.github.kotlinmania.kmpy.lang.PyUrl
import io.github.kotlinmania.msteams.apps.socketmode.NegotiateError
import io.github.kotlinmania.msteams.apps.socketmode.assertSecureUrl
import io.github.kotlinmania.msteams.apps.socketmode.negotiateService
import io.github.kotlinmania.msteams.apps.socketmode.negotiateSignalr
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocketModeNegotiateTest {
    private suspend inline fun <R> PyHttpAsyncClient.useClient(block: suspend (PyHttpAsyncClient) -> R): R =
        try {
            block(this)
        } finally {
            aclose()
        }

    private fun httpDatePlusSeconds(seconds: Double): String {
        val dt = PyDatetime.now(PyTimezone.UTC) + PyTimedelta(seconds = seconds)
        val iso = dt.isoformat()
        val datePart = iso.substringBefore('T')
        val timePart =
            iso
                .substringAfter('T')
                .substringBefore('.')
                .substringBefore('+')
                .substringBefore('Z')
        val (y, m, d) = datePart.split('-')
        val monthNames =
            listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val mon = monthNames[m.toInt() - 1]
        return "Tue, $d $mon $y $timePart GMT"
    }

    @Test
    fun serviceNegotiateAuthenticatesAndParsesResult() =
        runTest {
            var seenRequest: PyHttpRequest? = null
            val transport =
                PyHttpMockTransport { request ->
                    seenRequest = request
                    PyHttpResponse(
                        statusCode = 200,
                        json =
                            mapOf(
                                "url" to "https://signalr.example/hub",
                                "accessToken" to "signalr-token",
                                "expiresIn" to 120,
                            ),
                    )
                }
            val result =
                PyHttpAsyncClient(transport = transport).useClient { client ->
                    negotiateService(
                        "https://botapi.example/v3/websockets/connect",
                        suspend { "bot-token" },
                        httpClient = client,
                    )
                }
            assertEquals("https://signalr.example/hub", result.url)
            assertEquals("signalr-token", result.accessToken)
            assertEquals(120.0, result.expiresIn)
            assertEquals("Bearer bot-token", seenRequest?.headers?.get("authorization"))
        }

    @Test
    fun serviceNegotiateRejectsPlaintextBeforeSendingToken() =
        runTest {
            var calls = 0
            val transport =
                PyHttpMockTransport { _ ->
                    calls += 1
                    PyHttpResponse(statusCode = 200, json = emptyMap<String, Any?>())
                }
            PyHttpAsyncClient(transport = transport).useClient { client ->
                val error =
                    assertFailsWith<IllegalArgumentException> {
                        negotiateService(
                            "http://botapi.example/v3/websockets/connect",
                            suspend { "bot-token" },
                            httpClient = client,
                        )
                    }
                assertTrue("must use https" in error.message.orEmpty())
            }
            assertEquals(0, calls)
        }

    @Test
    fun urlValidationAllowsLoopbackPlaintextAndRejectsInsecure() {
        val allowed =
            listOf(
                "http://localhost:3978/v3/websockets/connect",
                "http://127.0.0.1:3978/v3/websockets/connect",
                "http://[::1]:3978/v3/websockets/connect",
                "ws://localhost:3978/hub",
            )
        for (url in allowed) {
            assertSecureUrl(url, purpose = "test", websocketAllowed = url.startsWith("ws"))
        }

        val rejected =
            listOf(
                "http://localhost.example/hub",
                "ws://10.0.0.4/hub",
                "ftp://signalr.example/hub",
                "https:///missing-host",
            )
        for (url in rejected) {
            val error =
                assertFailsWith<IllegalArgumentException> {
                    assertSecureUrl(url, purpose = "test", websocketAllowed = true)
                }
            assertTrue("must use" in error.message.orEmpty())
        }
    }

    @Test
    fun retryAfterHandlesNumericHttpDateAndUnparsable() =
        runTest {
            val numericClient =
                PyHttpAsyncClient(
                    transport =
                        PyHttpMockTransport { _ ->
                            PyHttpResponse(429, text = "slow down", headers = mapOf("Retry-After" to "2.5"))
                        },
                )
            numericClient.useClient { client ->
                val err =
                    assertFailsWith<NegotiateError> {
                        negotiateService(
                            "https://botapi.example/v3/websockets/connect",
                            suspend { "bot-token" },
                            httpClient = client,
                        )
                    }
                assertEquals(2.5, err.retryAfter)
            }

            val dateHeader = httpDatePlusSeconds(30.0)
            val dateClient =
                PyHttpAsyncClient(
                    transport =
                        PyHttpMockTransport { _ ->
                            PyHttpResponse(429, text = "slow down", headers = mapOf("Retry-After" to dateHeader))
                        },
                )
            dateClient.useClient { client ->
                val err =
                    assertFailsWith<NegotiateError> {
                        negotiateService(
                            "https://botapi.example/v3/websockets/connect",
                            suspend { "bot-token" },
                            httpClient = client,
                        )
                    }
                val retryAfter = err.retryAfter
                assertNotNull(retryAfter)
                assertTrue(retryAfter in 20.0..35.0)
            }

            val badClient =
                PyHttpAsyncClient(
                    transport =
                        PyHttpMockTransport { _ ->
                            PyHttpResponse(429, text = "slow down", headers = mapOf("Retry-After" to "whenever"))
                        },
                )
            badClient.useClient { client ->
                val err =
                    assertFailsWith<NegotiateError> {
                        negotiateService(
                            "https://botapi.example/v3/websockets/connect",
                            suspend { "bot-token" },
                            httpClient = client,
                        )
                    }
                assertNull(err.retryAfter)
            }
        }

    @Test
    fun serviceNegotiateRejectsEmptyTokenMissingFieldsAndInvalidExpiresIn() =
        runTest {
            var calls = 0
            PyHttpAsyncClient(
                transport =
                    PyHttpMockTransport { _ ->
                        calls += 1
                        PyHttpResponse(200, json = emptyMap<String, Any?>())
                    },
            ).useClient { client ->
                val err =
                    assertFailsWith<NegotiateError> {
                        negotiateService(
                            "https://botapi.example/v3/websockets/connect",
                            suspend { "" },
                            httpClient = client,
                        )
                    }
                assertTrue("no bot token" in err.message.orEmpty())
            }
            assertEquals(0, calls)

            val badPayloads: List<Map<String, Any?>> =
                listOf(
                    mapOf("accessToken" to "signalr-token"),
                    mapOf("url" to "https://signalr.example/hub"),
                    mapOf("url" to "", "accessToken" to "signalr-token"),
                    mapOf("url" to "https://signalr.example/hub", "accessToken" to ""),
                    mapOf("url" to 42, "accessToken" to "signalr-token"),
                )
            for (payload in badPayloads) {
                PyHttpAsyncClient(
                    transport = PyHttpMockTransport { _ -> PyHttpResponse(200, json = payload) },
                ).useClient { client ->
                    val err =
                        assertFailsWith<NegotiateError> {
                            negotiateService(
                                "https://botapi.example/v3/websockets/connect",
                                suspend { "bot-token" },
                                httpClient = client,
                            )
                        }
                    assertTrue("missing url/accessToken" in err.message.orEmpty())
                }
            }

            val badExpires: List<Any?> = listOf(null, "soon", true)
            for (expiresIn in badExpires) {
                val payload =
                    mutableMapOf<String, Any?>(
                        "url" to "https://signalr.example/hub",
                        "accessToken" to "signalr-token",
                    )
                if (expiresIn != null) {
                    payload["expiresIn"] = expiresIn
                }
                val result =
                    PyHttpAsyncClient(
                        transport = PyHttpMockTransport { _ -> PyHttpResponse(200, json = payload) },
                    ).useClient { client ->
                        negotiateService(
                            "https://botapi.example/v3/websockets/connect",
                            suspend { "bot-token" },
                            httpClient = client,
                        )
                    }
                assertEquals(0.0, result.expiresIn)
            }
        }

    @Test
    fun signalrNegotiateBuildsSecureWebsocketUrlAndRejectsInsecureRedirect() =
        runTest {
            val requests = mutableListOf<PyHttpRequest>()
            val endpoint =
                PyHttpAsyncClient(
                    transport =
                        PyHttpMockTransport { request ->
                            requests += request
                            PyHttpResponse(
                                200,
                                json =
                                    mapOf(
                                        "connectionToken" to "connection-token",
                                        "availableTransports" to
                                            listOf(
                                                mapOf(
                                                    "transport" to "WebSockets",
                                                    "transferFormats" to listOf("Text", "Binary"),
                                                ),
                                            ),
                                    ),
                            )
                        },
                ).useClient { client ->
                    negotiateSignalr(
                        "https://signalr.example/client/?hub=teams",
                        "signalr-token",
                        httpClient = client,
                    )
                }
            assertEquals(1, requests.size)
            assertEquals("/client/negotiate", PyUrl.urlsplit(requests[0].url.toString()).path)
            assertEquals(listOf("1"), requests[0].url.params.getList("negotiateVersion"))
            assertEquals("Bearer signalr-token", requests[0].headers["authorization"])
            val parsed = PyUrl.urlsplit(endpoint.url)
            assertEquals("wss", parsed.scheme)
            assertEquals(
                mapOf(
                    "hub" to listOf("teams"),
                    "id" to listOf("connection-token"),
                    "access_token" to listOf("signalr-token"),
                ),
                PyUrl.parseQsl(parsed.query).groupBy({ it.first }, { it.second }),
            )

            var redirectCalls = 0
            PyHttpAsyncClient(
                transport =
                    PyHttpMockTransport { _ ->
                        redirectCalls += 1
                        PyHttpResponse(
                            200,
                            json = mapOf("url" to "http://attacker.example/hub", "accessToken" to "secret"),
                        )
                    },
            ).useClient { client ->
                val err =
                    assertFailsWith<IllegalArgumentException> {
                        negotiateSignalr("https://signalr.example/hub", "token", httpClient = client)
                    }
                assertTrue("must use" in err.message.orEmpty())
            }
            assertEquals(1, redirectCalls)
        }

    @Test
    fun negotiateLogsNeverContainTokensDuringRedirects() =
        runTest {
            val botSecret = "bot-secret-do-not-log"
            val serviceSecret = "service-secret-do-not-log"
            val redirectSecret = "redirect-secret-do-not-log"
            var hops = 0
            val negLogger = PyLogging.getLogger("apps.socket_mode.negotiate")
            val prevHook = negLogger.onRecord
            val prevLevel = negLogger.level
            val records = mutableListOf<PyLogRecord>()
            negLogger.onRecord = { record -> records += record }
            negLogger.setLevel(PyLogging.DEBUG)
            try {
                val result =
                    PyHttpAsyncClient(
                        transport =
                            PyHttpMockTransport { _ ->
                                PyHttpResponse(
                                    200,
                                    json =
                                        mapOf(
                                            "url" to "https://signalr.example/hub?hub=teams",
                                            "accessToken" to serviceSecret,
                                            "expiresIn" to 120,
                                        ),
                                )
                            },
                    ).useClient { client ->
                        negotiateService(
                            "https://botapi.example/v3/websockets/connect",
                            suspend { botSecret },
                            httpClient = client,
                        )
                    }
                val endpoint =
                    PyHttpAsyncClient(
                        transport =
                            PyHttpMockTransport { _ ->
                                hops += 1
                                if (hops == 1) {
                                    PyHttpResponse(
                                        200,
                                        json =
                                            mapOf(
                                                "url" to "https://signalr-2.example/hub",
                                                "accessToken" to redirectSecret,
                                            ),
                                    )
                                } else {
                                    PyHttpResponse(
                                        200,
                                        json =
                                            mapOf(
                                                "connectionToken" to "connection-token-secret",
                                                "availableTransports" to
                                                    listOf(
                                                        mapOf(
                                                            "transport" to "WebSockets",
                                                            "transferFormats" to listOf("Text"),
                                                        ),
                                                    ),
                                            ),
                                    )
                                }
                            },
                    ).useClient { client ->
                        negotiateSignalr(result.url, result.accessToken, httpClient = client)
                    }
                assertTrue(redirectSecret in endpoint.url)
                assertTrue("access_token" in PyUrl.urlsplit(endpoint.url).query)
            } finally {
                negLogger.onRecord = prevHook
                negLogger.setLevel(prevLevel)
            }
            val logged =
                records.joinToString("\n") { record ->
                    (listOf(record.getMessage()) + (record.args as? List<*>).orEmpty().map { it.toString() }).joinToString(" ")
                }
            assertTrue(records.isNotEmpty())
            for (secret in listOf(botSecret, serviceSecret, redirectSecret, "connection-token-secret")) {
                assertFalse(secret in logged)
            }
            assertFalse("access_token" in logged)
            assertTrue("signalr-2.example" in logged)
        }

    @Test
    fun authRejectionsTransientFailuresAndErrorFields() =
        runTest {
            for (status in listOf(401, 403)) {
                PyHttpAsyncClient(
                    transport = PyHttpMockTransport { _ -> PyHttpResponse(status, text = "nope") },
                ).useClient { client ->
                    val serviceErr =
                        assertFailsWith<NegotiateError> {
                            negotiateService(
                                "https://botapi.example/v3/websockets/connect",
                                suspend { "bot-token" },
                                httpClient = client,
                            )
                        }
                    val signalrErr =
                        assertFailsWith<NegotiateError> {
                            negotiateSignalr("https://signalr.example/hub", "signalr-token", httpClient = client)
                        }
                    assertTrue(serviceErr.terminal)
                    assertEquals(status, serviceErr.statusCode)
                    val hint =
                        if (status == 401) {
                            "Check the bot credentials"
                        } else {
                            "Check the bot registration and Socket Mode access"
                        }
                    assertEquals("Socket Mode negotiate failed: HTTP $status. $hint", serviceErr.message)
                    assertFalse(signalrErr.terminal)
                    assertEquals(status, signalrErr.statusCode)
                }
            }

            for (status in listOf(429, 499, 500, 502, 503, 504)) {
                PyHttpAsyncClient(
                    transport = PyHttpMockTransport { _ -> PyHttpResponse(status, text = "later") },
                ).useClient { client ->
                    val err =
                        assertFailsWith<NegotiateError> {
                            negotiateService(
                                "https://botapi.example/v3/websockets/connect",
                                suspend { "bot-token" },
                                httpClient = client,
                            )
                        }
                    assertFalse(err.terminal)
                    assertEquals(status, err.statusCode)
                    assertEquals("Socket Mode negotiate failed: HTTP $status.", err.message)
                }
            }

            val err = NegotiateError("throttled", 2.5)
            assertEquals(2.5, err.retryAfter)
            assertNull(err.statusCode)
            assertFalse(err.terminal)
        }
}
