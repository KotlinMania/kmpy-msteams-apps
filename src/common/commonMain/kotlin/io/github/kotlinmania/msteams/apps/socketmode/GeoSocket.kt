// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/socket_mode/geo_socket.py
package io.github.kotlinmania.msteams.apps.socketmode

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyAsyncEvent
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.kmpy.lang.PyTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlin.math.max

/**
 * What a [GeoSocket] needs from the transport that owns it.
 */
interface GeoSocketOwner {
    val accepting: Boolean
    val stopEvent: PyAsyncEvent
    val startupTimeout: Double
    val tokenRefreshMargin: Double

    fun createConnection(negotiateUrl: String, handlers: SocketConnectionHandlers): SocketConnection

    fun backoffDelay(attempt: Int): Double

    fun retryAfterOf(error: Throwable?): Double?

    fun isTerminal(error: Throwable?): Boolean

    suspend fun sleep(delay: Double): Boolean

    suspend fun dispatch(
        geoSocket: GeoSocket,
        generation: Int,
        envelope: SocketActivityEnvelope,
    ): ReplyFrame?

    fun geoReady(geo: String, frame: SocketReadyFrame)

    fun geoDisconnected(geo: String, error: Throwable?, terminal: Boolean = false)

    fun geoReconnected(geo: String)
}

private data class CloseReason(
    val planned: Boolean,
    val error: Throwable? = null,
)

private class ActiveConnection(
    val generation: Int,
    val connection: SocketConnection,
    var retiredAt: Double? = null,
)

const val CONNECTION_HANDOFF_SECONDS: Double = 5.0

/**
 * One geography's connection and the supervision that keeps it alive.
 */
open class GeoSocket(
    private val owner: GeoSocketOwner,
    val geo: String,
    private val negotiateUrl: String,
    private val logger: PyLogger,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var generation: Int = 0
    private var active: ActiveConnection? = null
    private val retiring: MutableMap<Int, SocketConnection> = LinkedHashMap()
    private val retireJobs: MutableSet<Job> = LinkedHashSet()
    private var closed: CompletableDeferred<CloseReason>? = null
    private var supervisorJob: Job? = null
    private var refreshJob: Job? = null
    private var stopping: Boolean = false
    private var statusBacking: SocketModeStatus = SocketModeStatus.IDLE

    val status: SocketModeStatus
        get() = statusBacking

    fun canDispatch(generation: Int): Boolean {
        if (!owner.accepting || stopping) {
            return false
        }
        val current = active
        return (current != null && current.generation == generation) || generation in retiring
    }

    suspend fun startInitial() {
        statusBacking = SocketModeStatus.CONNECTING
        val deadline = PyTime.monotonic() + owner.startupTimeout
        val bounded = owner.startupTimeout > 0.0
        var attempt = 0
        var lastError: Throwable? = null

        while (owner.accepting) {
            val gen = nextGeneration()
            val remaining = if (bounded) deadline - PyTime.monotonic() else null
            if (remaining != null && remaining <= 0.0) {
                break
            }
            try {
                closed =
                    if (remaining != null) {
                        withTimeout(max(1L, (remaining * 1000.0).toLong())) {
                            connectCycle(gen)
                        }
                    } else {
                        connectCycle(gen)
                    }
                statusBacking = SocketModeStatus.READY
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (lastError == null || PyTime.monotonic() < deadline) {
                    lastError = error
                }
                if (!owner.accepting) {
                    break
                }
                if (owner.isTerminal(error)) {
                    throw error
                }
                val delaySeconds = owner.retryAfterOf(error) ?: owner.backoffDelay(attempt)
                attempt += 1
                if (owner.startupTimeout <= 0.0 || PyTime.monotonic() + delaySeconds >= deadline) {
                    break
                }
                logger.warning("socket-mode[$geo]: initial connection failed; retrying in ${delaySeconds}s: $error")
                if (!owner.sleep(delaySeconds)) {
                    break
                }
            }
        }

        if (lastError != null) {
            throw lastError
        }
        throw PyRuntimeError("Socket Mode failed to establish the initial connection for geo '$geo'")
    }

    fun superviseInBackground() {
        val current = supervisorJob
        if (current == null || !current.isActive) {
            supervisorJob = scope.launch { supervise() }
        }
    }

    fun detachActivity(job: Job): Boolean {
        val connections =
            buildList {
                active?.let { add(it.connection) }
                addAll(retiring.values)
            }
        return connections.any { it is SignalRSocketConnection && it.detachActivity(job) }
    }

    suspend fun stop() {
        stopping = true
        cancelRefresh()
        for (job in retireJobs.toList()) {
            job.cancel()
        }
        retireJobs.clear()

        val connections =
            buildList {
                active?.let { add(it.connection) }
                addAll(retiring.values)
            }
        for (connection in connections) {
            try {
                connection.stop()
            } catch (error: Exception) {
                logger.debug("socket-mode[$geo]: connection stop failed: $error")
            }
        }
        active = null
        retiring.clear()

        val sup = supervisorJob
        supervisorJob = null
        sup?.cancel()
        statusBacking = SocketModeStatus.STOPPED
    }

    private fun nextGeneration(): Int {
        generation += 1
        return generation
    }

    private suspend fun connectCycle(
        gen: Int,
        keepServing: Boolean = false,
    ): CompletableDeferred<CloseReason> {
        val closedDeferred = CompletableDeferred<CloseReason>()
        val previous = if (keepServing) active else null
        var connectionRef: SocketConnection? = null

        val getConnectionIdToReplace: (suspend () -> String?)? =
            if (previous != null) {
                {
                    if (
                        owner.accepting &&
                        active === previous &&
                        previous.connection.isOpen &&
                        !previous.connection.isTokenExpired
                    ) {
                        previous.connection.connectionId
                    } else {
                        null
                    }
                }
            } else {
                null
            }

        val handlers =
            SocketConnectionHandlers(
                onActivity = { envelope -> owner.dispatch(this, gen, envelope) },
                onReady = { frame ->
                    if (gen == generation && owner.accepting) {
                        val current = active
                        if (current != null && current.generation != gen) {
                            current.retiredAt = PyTime.monotonic()
                            retiring[current.generation] = current.connection
                            scheduleRetire(current)
                        }
                        val conn = connectionRef
                        if (conn != null) {
                            active = ActiveConnection(generation = gen, connection = conn)
                        }
                        statusBacking = SocketModeStatus.READY
                        owner.geoReady(geo, frame)
                    }
                },
                onClosed = { error ->
                    val current = active
                    if (current != null && current.generation == gen) {
                        cancelRefresh()
                        if (closedDeferred.isCompleted && owner.accepting) {
                            active = null
                            reportDisconnected(error)
                        }
                    }
                    retiring.remove(gen)
                    if (!closedDeferred.isCompleted) {
                        closedDeferred.complete(CloseReason(planned = false, error = error))
                    }
                },
                getConnectionIdToReplace = getConnectionIdToReplace,
            )

        val connection = owner.createConnection(negotiateUrl, handlers)
        connectionRef = connection
        try {
            connection.start(owner.stopEvent)
        } catch (error: Throwable) {
            try {
                connection.stop()
            } catch (stopError: Exception) {
                logger.debug("socket-mode[$geo]: failed connection cleanup: $stopError")
            }
            throw error
        }

        val current = active
        if (stopping || current == null || current.generation != gen) {
            connection.stop()
            throw PyRuntimeError("Socket Mode connection started without satisfying SocketReady")
        }
        scheduleRefresh(
            gen = gen,
            expiresInSeconds = connection.expiresInSeconds,
            closedDeferred = closedDeferred,
            tokenExpiresAt = connection.tokenExpiresAt,
        )
        return closedDeferred
    }

    private suspend fun supervise() {
        var currentClosed = closed ?: return
        while (owner.accepting) {
            val reason = waitForClose(currentClosed)
            if (reason == null || !owner.accepting) {
                return
            }

            cancelRefresh()
            val previous = if (reason.planned) active else null
            if (!reason.planned) {
                reportDisconnected(reason.error)
                val dropped = active
                active = null
                if (dropped != null) {
                    try {
                        dropped.connection.stop()
                    } catch (error: Exception) {
                        logger.debug("socket-mode[$geo]: dropped connection cleanup failed: $error")
                    }
                }
            }

            val nextClosed = reconnect(reason.error, keepServing = reason.planned) ?: return
            currentClosed = nextClosed
            statusBacking = SocketModeStatus.READY
            if (reason.planned && previous != null && previous.retiredAt != null) {
                logger.info("socket-mode[$geo]: token rotated; inbound delivery continues for this geo")
            } else {
                logger.info("socket-mode[$geo]: reconnected; inbound delivery resumed for this geo")
                owner.geoReconnected(geo)
            }
        }
    }

    private fun reportDisconnected(error: Throwable?, terminal: Boolean = false) {
        statusBacking = SocketModeStatus.DISCONNECTED
        if (!terminal) {
            logger.warning("socket-mode[$geo]: disconnected; inbound delivery paused for this geo: $error")
        }
        owner.geoDisconnected(geo, error, terminal)
    }

    private fun scheduleRetire(previous: ActiveConnection) {
        val job = scope.launch { retire(previous) }
        retireJobs.add(job)
        job.invokeOnCompletion { retireJobs.remove(job) }
    }

    private suspend fun retire(previous: ActiveConnection) {
        val retiredAt = previous.retiredAt ?: return
        previous.connection.waitForDrain(retiredAt + CONNECTION_HANDOFF_SECONDS)
        if (retiring[previous.generation] !== previous.connection || !previous.connection.isOpen) {
            return
        }
        try {
            previous.connection.stop()
        } catch (error: Exception) {
            logger.debug("socket-mode[$geo]: retired connection cleanup failed: $error")
        } finally {
            retiring.remove(previous.generation)
        }
    }

    private suspend fun waitForClose(closedDeferred: CompletableDeferred<CloseReason>): CloseReason? {
        val stopWait = scope.launch { owner.stopEvent.wait() }
        return try {
            select {
                closedDeferred.onAwait { reason -> reason }
                stopWait.onJoin { null }
            }
        } finally {
            stopWait.cancel()
        }
    }

    private suspend fun reconnect(
        previousError: Throwable?,
        keepServing: Boolean = false,
    ): CompletableDeferred<CloseReason>? {
        var attempt = 0
        var retryAfter = owner.retryAfterOf(previousError)
        while (owner.accepting) {
            val delaySeconds = retryAfter ?: owner.backoffDelay(attempt)
            attempt += 1
            if (!owner.sleep(delaySeconds) || !owner.accepting) {
                return null
            }

            if (!keepServing) {
                statusBacking = SocketModeStatus.CONNECTING
            }
            val gen = nextGeneration()
            try {
                return connectCycle(gen, keepServing = keepServing)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (!owner.accepting) {
                    return null
                }
                if (owner.isTerminal(error)) {
                    logger.error(
                        "socket-mode[$geo]: reconnect rejected; inbound delivery for this geo " +
                            "has stopped until the app is restarted: $error",
                    )
                    stop()
                    if (!owner.accepting) {
                        return null
                    }
                    reportDisconnected(error, terminal = true)
                    return null
                }
                retryAfter = owner.retryAfterOf(error)
                logger.warning("socket-mode[$geo]: reconnect attempt $attempt failed: $error")
            }
        }
        return null
    }

    private fun scheduleRefresh(
        gen: Int,
        expiresInSeconds: Double?,
        closedDeferred: CompletableDeferred<CloseReason>,
        tokenExpiresAt: Double? = null,
    ) {
        cancelRefresh()
        val remaining: Double =
            when {
                tokenExpiresAt != null -> tokenExpiresAt - PyTime.monotonic()
                expiresInSeconds != null && expiresInSeconds > 0.0 -> expiresInSeconds
                else -> return
            }
        val delaySeconds = max(remaining - owner.tokenRefreshMargin, 1.0)
        refreshJob =
            scope.launch {
                delay((delaySeconds * 1000.0).toLong())
                val current = active
                if (
                    owner.accepting &&
                    current != null &&
                    current.generation == gen &&
                    !closedDeferred.isCompleted
                ) {
                    closedDeferred.complete(CloseReason(planned = true))
                }
            }
    }

    private fun cancelRefresh() {
        val current = refreshJob
        refreshJob = null
        current?.cancel()
    }
}
