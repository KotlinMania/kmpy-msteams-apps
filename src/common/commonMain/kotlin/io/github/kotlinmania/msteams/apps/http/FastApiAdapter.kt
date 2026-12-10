// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/http/fastapi_adapter.py
package io.github.kotlinmania.msteams.apps.http

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import kotlinx.coroutines.CompletableDeferred

/**
 * Pure Kotlin Multiplatform default [HttpServerAdapter].
 *
 * Registers POST routes and static mounts in-memory, supports programmatic request
 * dispatch via [dispatch] (so HTTP frameworks on any target or tests can bridge into it
 * without JVM-only or Python-only dependencies), and coordinates managed [start]/[stop]
 * lifecycles via coroutines.
 */
open class FastAPIAdapter : HttpServerAdapter {
    private val routesBacking: MutableMap<Pair<String, String>, HttpRouteHandler> = LinkedHashMap()
    private val staticMountsBacking: MutableMap<String, String> = LinkedHashMap()
    private var runningSignal: CompletableDeferred<Unit>? = null
    private var boundPort: Int? = null

    val routes: Map<Pair<String, String>, HttpRouteHandler>
        get() = routesBacking.toMap()

    val staticMounts: Map<String, String>
        get() = staticMountsBacking.toMap()

    val port: Int?
        get() = boundPort

    val isRunning: Boolean
        get() = runningSignal?.isActive == true

    override fun registerRoute(method: HttpMethod, path: String, handler: HttpRouteHandler) {
        if (method != "POST") {
            throw IllegalArgumentException("Unsupported HTTP method: $method")
        }
        routesBacking[method to path] = handler
    }

    override fun serveStatic(path: String, directory: String) {
        staticMountsBacking[path] = directory
    }

    /**
     * Dispatch an inbound [HttpRequest] to the registered handler for [method] + [path].
     */
    suspend fun dispatch(method: HttpMethod, path: String, request: HttpRequest): HttpResponse {
        val handler =
            routesBacking[method to path]
                ?: return mapOf("status" to 404, "body" to mapOf("error" to "Not Found"))
        return handler(request)
    }

    override suspend fun start(port: Int) {
        boundPort = port
        val signal = CompletableDeferred<Unit>()
        runningSignal = signal
        signal.await()
    }

    override suspend fun stop() {
        runningSignal?.complete(Unit)
        runningSignal = null
    }
}
