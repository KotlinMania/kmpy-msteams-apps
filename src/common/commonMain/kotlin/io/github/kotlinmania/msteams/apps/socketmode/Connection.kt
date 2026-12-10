// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/socket_mode/connection.py
package io.github.kotlinmania.msteams.apps.socketmode

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.kmpy.lang.PyAsyncEvent
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.kmpy.lang.PyTimeoutError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.math.max

private val connLogger: PyLogger = PyLogging.getLogger("apps.socket_mode.connection")

const val DEFAULT_WEBSOCKET_OPEN_TIMEOUT: Double = 15.0
const val DEFAULT_WEBSOCKET_CLOSE_TIMEOUT: Double = 5.0
const val MAX_FRAME_BYTES: Int = 100 * 1024 * 1024

/**
 * Raised when a stop was requested before the connection finished coming up.
 */
open class SocketConnectionAborted(
    message: String = "Socket Mode connect aborted",
) : PyRuntimeError(message)

/**
 * Everything a [SocketConnection] needs to negotiate and open one socket.
 */
data class SocketConnectionContext(
    val negotiateUrl: String,
    val getBotToken: suspend () -> String,
    val readinessTimeout: Double = 30.0,
    val keepAliveInterval: Double = 15.0,
    val serverTimeout: Double = 30.0,
    val negotiateTimeout: Double = DEFAULT_NEGOTIATE_TIMEOUT,
    val websocketOpenTimeout: Double = DEFAULT_WEBSOCKET_OPEN_TIMEOUT,
)

private suspend fun defaultOpenWebSocket(url: String): WebSocket =
    throw UnsupportedOperationException(
        "No WebSocketFactory was provided to SignalRSocketConnection for $url. " +
            "Provide a platform WebSocketFactory implementation.",
    )

/**
 * A single negotiated SignalR session over one WebSocket.
 */
open class SignalRSocketConnection(
    private val context: SocketConnectionContext,
    private val handlers: SocketConnectionHandlers,
    private val httpClient: AsyncClient? = null,
    private val websocketFactory: WebSocketFactory? = null,
) : SocketConnection {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val effectiveWebsocketFactory: WebSocketFactory = websocketFactory ?: ::defaultOpenWebSocket
    private var websocket: WebSocket? = null
    private var listenerJob: Job? = null
    private var heartbeatJob: Job? = null
    private val sendMutex = Mutex()
    private val inflightBacking: MutableMap<Job, Double> = LinkedHashMap()
    private val inflightChanged = PyAsyncEvent()
    private var stopEvent = PyAsyncEvent().apply { set() }
    private var handshake: CompletableDeferred<Unit>? = null
    private var ready: CompletableDeferred<Unit>? = null
    private var closing: Boolean = false
    private var closedNotified: Boolean = false
    private var idBacking: String? = null
    private var expiresInSecondsBacking: Double? = null
    private var tokenExpiresAtBacking: Double? = null

    override val isOpen: Boolean
        get() = websocket != null && !stopEvent.isSet() && !closing

    override val isTokenExpired: Boolean
        get() = tokenExpiresAtBacking != null && PyTime.monotonic() >= checkNotNull(tokenExpiresAtBacking)

    override val tokenExpiresAt: Double?
        get() = tokenExpiresAtBacking

    override val connectionId: String?
        get() = idBacking

    override val expiresInSeconds: Double?
        get() = expiresInSecondsBacking

    override suspend fun waitForDrain(notBefore: Double) {
        while (isOpen) {
            inflightChanged.clear()
            val now = PyTime.monotonic()
            val deadline: Double =
                if (now < notBefore) {
                    notBefore
                } else if (inflightBacking.isEmpty()) {
                    return
                } else {
                    val maxDeadline = inflightBacking.values.maxOrNull() ?: return
                    if (now >= maxDeadline) {
                        connLogger.warning(
                            "Socket Mode drain deadline reached with ${inflightBacking.size} activities in flight",
                        )
                        return
                    }
                    maxDeadline
                }
            val waitMs = max(1L, ((deadline - now) * 1000.0).toLong())
            try {
                withTimeout(waitMs) {
                    inflightChanged.wait()
                }
            } catch (_: TimeoutCancellationException) {
                // re-evaluate loop
            }
        }
    }

    override suspend fun start(stopEvent: PyAsyncEvent?) {
        if (!this.stopEvent.isSet()) {
            throw PyRuntimeError("Socket Mode connection is already started")
        }
        if (stopEvent != null && stopEvent.isSet()) {
            throw SocketConnectionAborted("Socket Mode connect aborted")
        }

        closing = false
        closedNotified = false
        idBacking = null
        tokenExpiresAtBacking = null
        this.stopEvent = PyAsyncEvent()
        val handshakeDeferred = CompletableDeferred<Unit>()
        val readyDeferred = CompletableDeferred<Unit>()
        handshake = handshakeDeferred
        ready = readyDeferred

        try {
            val result =
                waitInterruptibly(stopEvent) {
                    negotiateService(
                        negotiateUrl = context.negotiateUrl,
                        getBotToken = context.getBotToken,
                        httpClient = httpClient,
                        timeout = context.negotiateTimeout,
                        getConnectionIdToReplace = handlers.getConnectionIdToReplace,
                    )
                }
            expiresInSecondsBacking = if (result.expiresIn > 0.0) result.expiresIn else null
            tokenExpiresAtBacking = expiresInSecondsBacking?.let { PyTime.monotonic() + it }

            val endpoint =
                waitInterruptibly(stopEvent) {
                    negotiateSignalr(
                        hubUrl = result.url,
                        accessToken = result.accessToken,
                        httpClient = httpClient,
                        timeout = context.negotiateTimeout,
                    )
                }

            val ws =
                waitInterruptibly(stopEvent, timeout = context.websocketOpenTimeout) {
                    effectiveWebsocketFactory(endpoint.url)
                }
            websocket = ws
            connLogger.debug("Socket Mode WebSocket open; sending SignalR handshake")

            waitInterruptibly(stopEvent) {
                ws.send(encodeHubMessage(mapOf("protocol" to "json", "version" to 1)))
            }

            listenerJob = scope.launch { listen() }

            waitInterruptibly(stopEvent, timeout = context.websocketOpenTimeout) {
                handshakeDeferred.await()
            }
            connLogger.debug("Socket Mode SignalR handshake accepted; awaiting SocketReady")

            heartbeatJob = scope.launch { sendHeartbeats() }

            waitInterruptibly(stopEvent, timeout = context.readinessTimeout) {
                readyDeferred.await()
            }
            connLogger.debug("Socket Mode connection ready")
        } catch (error: TimeoutCancellationException) {
            connLogger.warning("Socket Mode connection timed out")
            stop()
            throw PyTimeoutError("Socket Mode connection timed out")
        } catch (error: CancellationException) {
            stop()
            throw error
        } catch (error: Exception) {
            stop()
            throw error
        }
    }

    fun detachActivity(job: Job): Boolean {
        if (inflightBacking.remove(job) == null) {
            return false
        }
        inflightChanged.set()
        return true
    }

    override suspend fun stop() {
        if (stopEvent.isSet() && websocket == null) {
            return
        }
        stopEvent.set()
        inflightChanged.set()

        val ws = websocket
        websocket = null
        val hb = heartbeatJob
        heartbeatJob = null
        val listener = listenerJob
        listenerJob = null

        hb?.cancel()
        listener?.cancel()
        for (job in inflightBacking.keys.toList()) {
            job.cancel()
        }
        inflightBacking.clear()

        if (ws != null) {
            try {
                ws.close()
            } catch (error: Exception) {
                connLogger.debug("Failed to close Socket Mode WebSocket: $error")
            }
        }
        handshake?.cancel()
        ready?.cancel()
    }

    private suspend fun listen() {
        var handshakeComplete = false
        var terminalError: Throwable? = null
        try {
            while (!stopEvent.isSet()) {
                val ws = websocket ?: return
                val raw =
                    withTimeout(max(1L, (context.serverTimeout * 1000.0).toLong())) {
                        ws.recv()
                    }
                val receivedAt = PyTime.monotonic()
                val text =
                    when (raw) {
                        is ByteArray -> raw.decodeToString()
                        else -> raw.toString()
                    }
                for (message in parseHubMessages(text)) {
                    if (!handshakeComplete) {
                        completeHandshake(message)
                        handshakeComplete = true
                    } else {
                        handleHubMessage(message, receivedAt = receivedAt)
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            terminalError = error
            connLogger.debug("Socket Mode listener stopped: $error")
            failPendingGates(error)
        } finally {
            if (!stopEvent.isSet()) {
                stop()
                notifyClosed(terminalError)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun completeHandshake(message: Any?) {
        if (message !is Map<*, *>) {
            throw SignalRProtocolError("SignalR handshake response must be an object")
        }
        val fields = message as Map<String, Any?>
        val error = fields["error"]
        if (error is String && error.isNotEmpty()) {
            throw SignalRProtocolError("SignalR handshake failed: $error")
        }
        handshake?.complete(Unit)
    }

    @Suppress("UNCHECKED_CAST")
    private fun handleHubMessage(message: Any?, receivedAt: Double? = null) {
        val fields = (message as? Map<String, Any?>).orEmpty()
        val msgType = (fields["type"] as? Number)?.toInt()
        if (msgType == 7) {
            val error = fields["error"]
            connLogger.debug("SignalR server closed the connection (error=${error ?: "none"})")
            throw SignalRProtocolError((error ?: "SignalR server closed the connection").toString())
        }

        val invocation = parseInvocation(message) ?: return
        val target = invocation.target.lowercase()
        val argument: Any? = invocation.arguments.firstOrNull() ?: emptyMap<String, Any?>()

        if (target == "socketready") {
            val readyGate = ready
            if (readyGate == null || readyGate.isCompleted || stopEvent.isSet()) {
                return
            }
            val frame = parseReadyFrame(argument)
            idBacking = frame.connectionId
            readyGate.complete(Unit)
            try {
                handlers.onReady(frame)
            } catch (error: Exception) {
                connLogger.warning("Socket Mode on_ready callback failed: $error")
            }
            return
        }

        if (target == "activity") {
            if (stopEvent.isSet()) {
                return
            }
            val arrivedAt = receivedAt ?: PyTime.monotonic()
            val envelope = parseEnvelope(argument)
            val job =
                scope.launch {
                    handleActivity(invocation.invocationId, envelope)
                }
            inflightBacking[job] = arrivedAt + max(envelope.deadlineMs ?: 0, 0).toDouble() / 1000.0
            inflightChanged.set()
            job.invokeOnCompletion {
                inflightBacking.remove(job)
                inflightChanged.set()
            }
        }
    }

    private suspend fun handleActivity(
        signalrInvocationId: String?,
        envelope: SocketActivityEnvelope,
    ) {
        try {
            val result = handlers.onActivity(envelope)
            if (signalrInvocationId != null && !stopEvent.isSet()) {
                val payload = result?.modelDump(byAlias = true, excludeNone = true)
                send(serializeCompletion(signalrInvocationId, payload))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            connLogger.warning("Socket Mode activity handler raised: $error")
            if (signalrInvocationId != null && !stopEvent.isSet()) {
                send(serializeCompletionError(signalrInvocationId, "Socket Mode activity handler failed"))
            }
        }
    }

    private suspend fun sendHeartbeats() {
        try {
            while (!stopEvent.isSet()) {
                delay(max(1L, (context.keepAliveInterval * 1000.0).toLong()))
                if (!stopEvent.isSet()) {
                    send(encodeHubMessage(mapOf("type" to 6)))
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val ws = websocket
            closing = true
            inflightChanged.set()
            try {
                ws?.close()
            } catch (_: Exception) {
                // best effort
            }
            connLogger.debug("Socket Mode heartbeat failed: $error")
        }
    }

    private suspend fun send(message: String) {
        sendMutex.withLock {
            val ws = websocket ?: throw PyRuntimeError("Socket Mode WebSocket is closed")
            ws.send(message)
        }
    }

    private fun failPendingGates(error: Throwable) {
        val handshakePending = handshake != null && handshake?.isCompleted == false
        if (handshakePending) {
            handshake?.completeExceptionally(error)
        }
        val readyGate = ready
        if (readyGate != null && !readyGate.isCompleted) {
            if (handshakePending) {
                readyGate.cancel()
            } else {
                readyGate.completeExceptionally(error)
            }
        }
    }

    private fun notifyClosed(error: Throwable?) {
        if (closedNotified) {
            return
        }
        closedNotified = true
        try {
            handlers.onClosed(error)
        } catch (callbackError: Exception) {
            connLogger.warning("Socket Mode on_closed callback failed: $callbackError")
        }
    }

    private suspend fun <T> waitInterruptibly(
        externalStop: PyAsyncEvent?,
        timeout: Double? = null,
        block: suspend () -> T,
    ): T {
        val resultDeferred = CompletableDeferred<T>()
        val opJob =
            scope.launch {
                try {
                    resultDeferred.complete(block())
                } catch (e: Throwable) {
                    resultDeferred.completeExceptionally(e)
                }
            }
        val internalStopJob = scope.launch { stopEvent.wait() }
        val externalStopJob = externalStop?.let { evt -> scope.launch { evt.wait() } }
        val timeoutJob =
            timeout?.let { secs ->
                scope.launch { delay(max(1L, (secs * 1000.0).toLong())) }
            }

        try {
            return select {
                resultDeferred.onAwait { value -> value }
                internalStopJob.onJoin {
                    throw SocketConnectionAborted("Socket Mode connect aborted")
                }
                if (externalStopJob != null) {
                    externalStopJob.onJoin {
                        throw SocketConnectionAborted("Socket Mode connect aborted")
                    }
                }
                if (timeoutJob != null) {
                    timeoutJob.onJoin {
                        throw PyTimeoutError("Socket Mode connection timed out")
                    }
                }
            }
        } finally {
            if (!opJob.isCompleted) {
                opJob.cancel()
            }
            internalStopJob.cancel()
            externalStopJob?.cancel()
            timeoutJob?.cancel()
        }
    }
}
