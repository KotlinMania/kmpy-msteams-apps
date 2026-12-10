// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/socket_mode/transport.py
package io.github.kotlinmania.msteams.apps.socketmode

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.kmpy.lang.PyAsyncEvent
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

const val SOCKET_MODE_NEGOTIATE_HOST: String = "botapi.skype.com"
const val SOCKET_MODE_NEGOTIATE_PATH: String = "/v3/websockets/connect"
val DEFAULT_GEOS: List<String> = listOf("amer", "emea", "apac")
const val TOKEN_REFRESH_MARGIN: Double = 60.0
const val RECONNECT_INITIAL_DELAY: Double = 1.0
const val RECONNECT_MAX_DELAY: Double = 15.0
private const val MAX_BACKOFF_SHIFT: Int = 32

/**
 * Tuning for [SocketModeTransport]. All durations are in seconds.
 */
data class SocketModeTransportOptions(
    val geos: List<String> = DEFAULT_GEOS,
    val readinessTimeout: Double = 30.0,
    val startupTimeout: Double = 30.0,
    val reconnectDelays: List<Double>? = null,
    val keepAliveInterval: Double = 15.0,
    val serverTimeout: Double = 30.0,
)

/**
 * Owns one socket per geography and the policy that keeps them connected.
 */
open class SocketModeTransport(
    private val options: SocketModeTransportOptions,
    private val getBotToken: suspend () -> String,
    private val onActivity: suspend (SocketActivityEnvelope) -> ReplyFrame?,
    private val callbacks: SocketModeCallbacks = SocketModeCallbacks(),
    private val connectionFactory: ConnectionFactory? = null,
    private val httpClient: AsyncClient? = null,
    private val websocketFactory: WebSocketFactory? = null,
    private val logger: PyLogger = PyLogging.getLogger("apps.socket_mode.transport"),
) : GeoSocketOwner {
    private var lifecycle: SocketModeStatus = SocketModeStatus.IDLE
    private var stopEventBacking: PyAsyncEvent = PyAsyncEvent().apply { set() }
    private val geosBacking: MutableList<GeoSocket> = mutableListOf()
    private val lifecycleLock = Mutex()

    val status: SocketModeStatus
        get() {
            if (lifecycle == SocketModeStatus.IDLE || lifecycle == SocketModeStatus.STOPPED) {
                return lifecycle
            }
            val states = geosBacking.map { it.status }
            if (states.isNotEmpty() && states.all { it == SocketModeStatus.READY }) {
                return SocketModeStatus.READY
            }
            if (states.any { it == SocketModeStatus.DISCONNECTED }) {
                return SocketModeStatus.DISCONNECTED
            }
            return SocketModeStatus.CONNECTING
        }

    val geoStatuses: List<Pair<String, SocketModeStatus>>
        get() = geosBacking.map { it.geo to it.status }

    override val accepting: Boolean
        get() =
            (lifecycle == SocketModeStatus.CONNECTING || lifecycle == SocketModeStatus.READY) &&
                !stopEventBacking.isSet()

    override val stopEvent: PyAsyncEvent
        get() = stopEventBacking

    override val startupTimeout: Double
        get() = options.startupTimeout

    override val tokenRefreshMargin: Double
        get() = TOKEN_REFRESH_MARGIN

    suspend fun start() {
        lifecycleLock.withLock {
            if (lifecycle == SocketModeStatus.READY) {
                return
            }
            if (options.startupTimeout < 0.0) {
                throw IllegalArgumentException("Socket Mode startup_timeout must be non-negative")
            }
            val geos = resolveGeos(options.geos)
            val negotiateUrls = geos.map { geo -> geo to buildNegotiateUrl(geo) }

            stopEventBacking = PyAsyncEvent()
            lifecycle = SocketModeStatus.CONNECTING
            geosBacking.clear()
            for ((geo, url) in negotiateUrls) {
                geosBacking.add(GeoSocket(this, geo, url, logger))
            }

            try {
                coroutineScope {
                    geosBacking
                        .map { geoSocket ->
                            async { geoSocket.startInitial() }
                        }.awaitAll()
                }
            } catch (error: CancellationException) {
                stopEventBacking.set()
                for (geoSocket in geosBacking) {
                    try {
                        geoSocket.stop()
                    } catch (_: Exception) {
                        // best effort
                    }
                }
                lifecycle = SocketModeStatus.STOPPED
                throw error
            } catch (error: Throwable) {
                stopEventBacking.set()
                for (geoSocket in geosBacking) {
                    try {
                        geoSocket.stop()
                    } catch (_: Exception) {
                        // best effort
                    }
                }
                lifecycle = SocketModeStatus.STOPPED
                throw error
            }

            lifecycle = SocketModeStatus.READY
            for (geoSocket in geosBacking) {
                geoSocket.superviseInBackground()
            }
        }
    }

    suspend fun stop() {
        stopEventBacking.set()
        lifecycleLock.withLock {
            if (lifecycle == SocketModeStatus.STOPPED) {
                return
            }
            stopEventBacking.set()
            for (geoSocket in geosBacking) {
                try {
                    geoSocket.stop()
                } catch (_: Exception) {
                    // best effort
                }
            }
            lifecycle = SocketModeStatus.STOPPED
        }
    }

    suspend fun waitForShutdown() {
        stop()
    }

    override fun createConnection(
        negotiateUrl: String,
        handlers: SocketConnectionHandlers,
    ): SocketConnection {
        val factory = connectionFactory
        if (factory != null) {
            return factory(negotiateUrl, handlers)
        }
        return SignalRSocketConnection(
            context =
                SocketConnectionContext(
                    negotiateUrl = negotiateUrl,
                    getBotToken = getBotToken,
                    readinessTimeout = options.readinessTimeout,
                    keepAliveInterval = options.keepAliveInterval,
                    serverTimeout = options.serverTimeout,
                ),
            handlers = handlers,
            httpClient = httpClient,
            websocketFactory = websocketFactory,
        )
    }

    override fun backoffDelay(attempt: Int): Double {
        val schedule = options.reconnectDelays
        if (!schedule.isNullOrEmpty()) {
            return max(0.0, schedule[min(attempt, schedule.size - 1)])
        }
        val shift = min(attempt, MAX_BACKOFF_SHIFT)
        val factor = (1L shl min(shift, 30)).toDouble()
        val cap = min(RECONNECT_INITIAL_DELAY * factor, RECONNECT_MAX_DELAY)
        return Random.nextDouble(0.0, cap)
    }

    override fun retryAfterOf(error: Throwable?): Double? =
        (error as? NegotiateError)?.retryAfter

    override fun isTerminal(error: Throwable?): Boolean =
        (error as? NegotiateError)?.terminal == true

    override suspend fun sleep(delay: Double): Boolean {
        if (delay <= 0.0) {
            yield()
            return !stopEventBacking.isSet()
        }
        return try {
            withTimeout(max(1L, (delay * 1000.0).toLong())) {
                stopEventBacking.wait()
            }
            false
        } catch (_: TimeoutCancellationException) {
            true
        }
    }

    override suspend fun dispatch(
        geoSocket: GeoSocket,
        generation: Int,
        envelope: SocketActivityEnvelope,
    ): ReplyFrame? {
        if (!geoSocket.canDispatch(generation)) {
            return null
        }
        return onActivity(envelope)
    }

    override fun geoReady(geo: String, frame: SocketReadyFrame) {
        val callback = callbacks.onReady ?: return
        try {
            callback(geo, frame)
        } catch (error: Exception) {
            logger.warning("Socket Mode lifecycle callback failed: $error")
        }
    }

    override fun geoDisconnected(geo: String, error: Throwable?, terminal: Boolean) {
        val callback = callbacks.onDisconnected ?: return
        try {
            callback(geo, error, terminal)
        } catch (cbError: Exception) {
            logger.warning("Socket Mode lifecycle callback failed: $cbError")
        }
    }

    override fun geoReconnected(geo: String) {
        val callback = callbacks.onReconnected ?: return
        try {
            callback(geo)
        } catch (error: Exception) {
            logger.warning("Socket Mode lifecycle callback failed: $error")
        }
    }
}

fun resolveGeos(geos: List<String>): List<String> {
    if (geos.isEmpty()) {
        return DEFAULT_GEOS
    }
    if ("" in geos) {
        throw IllegalArgumentException("Socket Mode geos must not contain an empty string")
    }
    if (geos.map { it.lowercase() }.toSet().size != geos.size) {
        throw IllegalArgumentException("Socket Mode geos must not contain duplicates")
    }
    return geos.toList()
}

fun buildNegotiateUrl(geo: String): String {
    if (geo.isEmpty()) {
        throw IllegalArgumentException("Socket Mode geo must not be an empty string")
    }
    return "https://$geo.$SOCKET_MODE_NEGOTIATE_HOST$SOCKET_MODE_NEGOTIATE_PATH"
}
