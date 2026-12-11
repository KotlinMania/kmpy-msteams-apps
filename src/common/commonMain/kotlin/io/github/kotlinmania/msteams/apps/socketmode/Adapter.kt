// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/socket_mode/adapter.py
package io.github.kotlinmania.msteams.apps.socketmode

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.msteams.api.auth.CallerType
import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.apps.events.ActivityEvent
import io.github.kotlinmania.msteams.apps.events.CoreActivity
import io.github.kotlinmania.msteams.apps.http.HttpMethod
import io.github.kotlinmania.msteams.apps.http.HttpRouteHandler
import io.github.kotlinmania.msteams.apps.http.HttpServerAdapter
import io.github.kotlinmania.msteams.common.events.EventEmitter
import kotlinx.coroutines.CancellationException

private val adapterLogger: PyLogger = PyLogging.getLogger("apps.socket_mode.adapter")

typealias SocketModeEventType = String

data class SocketModeReadyEvent(
    val geo: String,
    val frame: SocketReadyFrame,
)

data class SocketModeDisconnectedEvent(
    val geo: String,
    val error: Throwable? = null,
    val terminal: Boolean = false,
)

data class SocketModeReconnectedEvent(
    val geo: String,
)

/**
 * Preview configuration for Socket Mode geographies.
 */
data class SocketModeOptions(
    val geos: List<String> = DEFAULT_GEOS,
) {
    fun toTransportOptions(): SocketModeTransportOptions =
        SocketModeTransportOptions(geos = geos.toList())
}

private data class SocketModeToken(
    override val appId: String,
    override val serviceUrl: String,
    override val appDisplayName: String? = null,
    override val tenantId: String? = null,
    override val from: CallerType = "azure",
    override val fromId: String = "",
    override val expiration: Long? = null,
) : TokenProtocol {
    override fun isExpired(bufferMs: Int): Boolean = false

    override fun toString(): String = ""
}

/**
 * Receives activities over an outbound WebSocket instead of an inbound HTTPS endpoint.
 */
open class SocketModeAdapter(
    val options: SocketModeOptions = SocketModeOptions(),
    private val processActivity: suspend (ActivityEvent) -> InvokeResponse<*>,
    private val getAppToken: suspend () -> TokenProtocol?,
    private val messagingEndpoint: String = "/api/messages",
    private val clientId: String? = null,
    private val onError: (suspend (Throwable) -> Unit)? = null,
    connectionFactory: ConnectionFactory? = null,
) : HttpServerAdapter {
    val events: EventEmitter<SocketModeEventType> = EventEmitter()

    private val transport: SocketModeTransport =
        SocketModeTransport(
            options = options.toTransportOptions(),
            getBotToken = ::acquireBotToken,
            onActivity = ::handleEnvelope,
            callbacks =
                SocketModeCallbacks(
                    onReady = { geo, frame ->
                        events.emit("ready", SocketModeReadyEvent(geo = geo, frame = frame))
                    },
                    onDisconnected = { geo, error, terminal ->
                        events.emit(
                            "disconnected",
                            SocketModeDisconnectedEvent(geo = geo, error = error, terminal = terminal),
                        )
                    },
                    onReconnected = { geo ->
                        events.emit("reconnected", SocketModeReconnectedEvent(geo = geo))
                    },
                ),
            connectionFactory = connectionFactory,
            logger = adapterLogger,
        )

    val status: SocketModeStatus
        get() = transport.status

    val geoStatuses: List<Pair<String, SocketModeStatus>>
        get() = transport.geoStatuses

    val geoList: List<String>
        get() = resolveGeos(options.geos)

    override fun registerRoute(method: HttpMethod, path: String, handler: HttpRouteHandler) {
        if (method == "POST" && path == messagingEndpoint) {
            return
        }
        adapterLogger.warning(
            "socket-mode: ignoring $method $path - Socket Mode serves only the messaging endpoint, " +
                "so HTTP-only features (app.function(), OAuth redirect routes) are unavailable.",
        )
    }

    override fun serveStatic(path: String, directory: String) {
        adapterLogger.warning(
            "socket-mode: ignoring serve_static($path) - Socket Mode has no HTTP listener to serve files from.",
        )
    }

    override suspend fun start(port: Int) {
        try {
            transport.start()
            transport.stopEvent.wait()
            transport.waitForShutdown()
        } catch (error: CancellationException) {
            stop()
            throw error
        }
    }

    override suspend fun stop() {
        transport.stop()
    }

    private suspend fun acquireBotToken(): String {
        val token =
            getAppToken()
                ?: throw PyRuntimeError(
                    "Socket Mode could not acquire a Bot Framework app token. " +
                        "Check that the app credentials (client_id / client_secret / tenant_id) are configured.",
                )
        return token.toString()
    }

    suspend fun handleEnvelope(envelope: SocketActivityEnvelope): ReplyFrame? {
        val receivedAt = (PyTime.time() * 1000.0).toLong()

        val declared = (envelope.protocolVersion as? Number)?.toInt()
        if (declared != null && declared > SOCKET_MODE_PROTOCOL_VERSION) {
            adapterLogger.warning(
                "socket-mode: rejecting envelope ${envelope.envelopeId} with unsupported protocol version " +
                    "$declared (supported $SOCKET_MODE_PROTOCOL_VERSION)",
            )
            return buildReplyFrame(
                envelope = envelope,
                botKey = clientId,
                status = 400,
                body = mapOf("error" to "unsupported protocolVersion $declared"),
                receivedAt = receivedAt,
            )
        }

        val activity = readEnvelopeActivity(envelope)
        if (activity == null) {
            adapterLogger.warning("socket-mode: inbound envelope ${envelope.envelopeId} carried no activity; dropping")
            return null
        }

        val invoke = isInvokeEnvelope(envelope)
        adapterLogger.debug(
            "socket-mode: recv kind=${if (invoke) "invoke" else "activity"} " +
                "type=${activity["type"]} envelope=${envelope.envelopeId}",
        )

        val response: InvokeResponse<*> =
            try {
                val coreActivity = CoreActivity.modelValidate(activity)
                processActivity(
                    ActivityEvent(
                        body = coreActivity,
                        token =
                            SocketModeToken(
                                appId = clientId.orEmpty(),
                                serviceUrl = (activity["serviceUrl"] ?: "").toString(),
                            ),
                    ),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                adapterLogger.error(
                    "socket-mode: failed to process inbound activity ${activity["type"]} " +
                        "on envelope ${envelope.envelopeId}: $error",
                )
                reportError(error)
                return buildReplyFrame(
                    envelope = envelope,
                    botKey = clientId,
                    status = 500,
                    body = if (invoke) mapOf("error" to "bot handler error") else null,
                    receivedAt = receivedAt,
                )
            }

        val reply =
            buildReplyFrame(
                envelope = envelope,
                botKey = clientId,
                status = response.status,
                body = if (invoke) response.body else null,
                receivedAt = receivedAt,
            )
        adapterLogger.debug(
            "socket-mode: reply sent kind=${if (invoke) "invoke" else "ack"} " +
                "status=${reply.status} envelope=${envelope.envelopeId}",
        )
        return reply
    }

    private suspend fun reportError(error: Throwable) {
        val hook = onError ?: return
        try {
            hook(error)
        } catch (_: Exception) {
            adapterLogger.warning("socket-mode: on_error hook raised; ignoring")
        }
    }
}
