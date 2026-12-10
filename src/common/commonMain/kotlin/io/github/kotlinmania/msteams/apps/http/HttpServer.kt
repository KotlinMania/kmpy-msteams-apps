// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/http/http_server.py
package io.github.kotlinmania.msteams.apps.http

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.pyGetAttr
import io.github.kotlinmania.msteams.api.auth.CallerType
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.JsonWebToken
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.models.InvokeResponse
import io.github.kotlinmania.msteams.apps.auth.InboundActivityTokenValidator
import io.github.kotlinmania.msteams.apps.events.ActivityEvent
import io.github.kotlinmania.msteams.apps.events.CoreActivity
import io.github.kotlinmania.pydantic.PyModelDumpable

private val serverLogger: PyLogger = PyLogging.getLogger("apps.http.http_server")

private val LOG_CONTROL_CHARS = Regex("[\\r\\n\\t\\u0000-\\u001f\\u007f]")

private fun safeLogField(value: Any?): String =
    LOG_CONTROL_CHARS.replace((value ?: "unknown").toString(), "").take(64)

private data class UnauthenticatedToken(
    override val appId: String = "",
    override val appDisplayName: String? = "",
    override val tenantId: String? = "",
    override val serviceUrl: String = "",
    override val from: CallerType = "azure",
    override val fromId: String = "",
    override val expiration: Long? = null,
) : TokenProtocol {
    override fun isExpired(bufferMs: Int): Boolean = false

    override fun toString(): String = ""
}

/**
 * Core Teams HTTP server. Not a plugin — owned directly by the App.
 *
 * Manages an [HttpServerAdapter] instance and handles JWT validation
 * and activity processing for the Teams protocol.
 */
open class HttpServer(
    val adapter: HttpServerAdapter,
    messagingEndpoint: String = "/api/messages",
) {
    val messagingEndpoint: String

    init {
        val normalized = messagingEndpoint.trim()
        if (normalized.isEmpty() || !normalized.startsWith("/")) {
            throw IllegalArgumentException("messaging_endpoint must be a non-empty path starting with '/'.")
        }
        this.messagingEndpoint = normalized
    }

    var onRequest: (suspend (ActivityEvent) -> Any?)? = null
    private var tokenValidator: InboundActivityTokenValidator? = null
    private var dangerouslyAllowUnauthenticatedRequests: Boolean = false
    private var cloud: CloudEnvironment = PUBLIC
    private var initialized: Boolean = false

    fun initialize(
        credentials: Any? = null,
        cloud: CloudEnvironment? = null,
        dangerouslyAllowUnauthenticatedRequests: Boolean = false,
        skipAuth: Boolean? = null,
        tokenValidatorOverride: InboundActivityTokenValidator? = null,
    ) {
        if (initialized) {
            return
        }

        val allowUnauthenticated = skipAuth ?: dangerouslyAllowUnauthenticatedRequests
        this.dangerouslyAllowUnauthenticatedRequests = allowUnauthenticated
        this.cloud = cloud ?: PUBLIC

        val appId = if (credentials != null) pyGetAttr(credentials, "client_id", defaultValue = null) as? String else null
        if (tokenValidatorOverride != null && !allowUnauthenticated) {
            this.tokenValidator = tokenValidatorOverride
            serverLogger.debug("JWT validation enabled for $messagingEndpoint (custom validator)")
        } else if (!appId.isNullOrEmpty() && !allowUnauthenticated) {
            this.tokenValidator =
                InboundActivityTokenValidator(
                    appId = appId,
                    cloud = this.cloud,
                )
            serverLogger.debug("JWT validation enabled for $messagingEndpoint")
        } else if (appId.isNullOrEmpty() && !allowUnauthenticated) {
            serverLogger.warning(
                "No credentials configured and dangerously_allow_unauthenticated_requests is not enabled. " +
                    "All incoming requests will be rejected. Configure client authentication " +
                    "to securely receive messages, or set dangerously_allow_unauthenticated_requests=True " +
                    "for local development.",
            )
        } else if (appId.isNullOrEmpty() && allowUnauthenticated) {
            serverLogger.warning(
                "No credentials configured (CLIENT_ID / CLIENT_SECRET / TENANT_ID), " +
                    "but dangerously_allow_unauthenticated_requests is enabled. " +
                    "Bot will accept unauthenticated requests on $messagingEndpoint.",
            )
        }

        adapter.registerRoute(
            "POST",
            messagingEndpoint,
            object : HttpRouteHandler {
                override suspend fun invoke(request: HttpRequest): HttpResponse = handleRequest(request)
            },
        )
        initialized = true
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun handleRequest(request: HttpRequest): HttpResponse {
        try {
            val body = (request["body"] as? Map<String, Any?>).orEmpty()
            val headers = (request["headers"] as? Map<String, String>).orEmpty()

            val entryType = safeLogField(body["type"])
            val entryId = safeLogField(body["id"])

            val authorization =
                (
                    headers["authorization"]
                        ?: headers["Authorization"]
                        ?: headers.entries.firstOrNull { it.key.equals("authorization", ignoreCase = true) }?.value
                ).orEmpty()

            val token: TokenProtocol =
                if (dangerouslyAllowUnauthenticatedRequests) {
                    val serviceUrl = body["serviceUrl"] as? String
                    UnauthenticatedToken(serviceUrl = serviceUrl.orEmpty())
                } else {
                    val validator = tokenValidator
                    if (validator == null) {
                        return mapOf("status" to 401, "body" to mapOf("error" to "Authentication not configured"))
                    }
                    if (!authorization.startsWith("Bearer ")) {
                        serverLogger.warning(
                            "inbound activity rejected (type=$entryType, id=$entryId): missing or malformed " +
                                "Authorization header (responding 401)",
                        )
                        return mapOf("status" to 401, "body" to mapOf("error" to "Unauthorized"))
                    }
                    val rawToken = authorization.removePrefix("Bearer ")
                    val serviceUrl = body["serviceUrl"] as? String
                    try {
                        validator.validateToken(rawToken, serviceUrl)
                    } catch (e: Exception) {
                        serverLogger.warning("JWT token validation failed: $e")
                        return mapOf("status" to 401, "body" to mapOf("error" to "Unauthorized"))
                    }
                    JsonWebToken(value = rawToken)
                }

            val coreActivity = CoreActivity.modelValidate(body)
            val activityType = coreActivity.type ?: "unknown"
            val activityId = coreActivity.id ?: "unknown"
            serverLogger.debug("Received activity: $activityType (ID: $activityId)")

            val result = processActivity(coreActivity, token)
            return formatResponse(result)
        } catch (e: Exception) {
            serverLogger.error(e.toString())
            return mapOf("status" to 500, "body" to mapOf("error" to "Internal server error"))
        }
    }

    private suspend fun processActivity(coreActivity: CoreActivity, token: TokenProtocol): Any? {
        val event = ActivityEvent(body = coreActivity, token = token)
        val callback = onRequest
        if (callback != null) {
            return callback(event)
        }
        serverLogger.warning("No on_request handler registered")
        return InvokeResponse<Any?>(status = 500)
    }

    @Suppress("UNCHECKED_CAST")
    private fun formatResponse(result: Any?): HttpResponse {
        var statusCode = 200
        var body: Any? = null

        val respDict: Map<String, Any?>? =
            when (result) {
                is Map<*, *> -> result as Map<String, Any?>
                is PyModelDumpable -> result.modelDump(excludeNone = true)
                else -> null
            }

        if (respDict != null && "status" in respDict) {
            statusCode = (respDict["status"] as? Number)?.toInt() ?: 200
        }
        if (respDict != null && "body" in respDict) {
            body = respDict["body"]
        }

        return mapOf("status" to statusCode, "body" to body)
    }
}
