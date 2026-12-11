// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/auth/remote_function_jwt_middleware.py
package io.github.kotlinmania.msteams.apps.auth

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.msteams.apps.contexts.ClientContext
import io.github.kotlinmania.pyjwt.PyJWTError

private val remoteFunctionLogger: PyLogger = PyLogging.getLogger("apps.auth.remote_function_jwt_middleware")

private fun requireFields(
    fields: Map<String, String?>,
    context: String,
): String? {
    val missing = fields.entries.filter { it.value.isNullOrEmpty() }.map { it.key }
    if (missing.isNotEmpty()) {
        val message = "Missing or invalid fields in $context: ${missing.joinToString(", ")}"
        remoteFunctionLogger.warning(message)
        return message
    }
    return null
}

/**
 * Validate JWT and extract client context from request headers for remote function calls.
 */
suspend fun validateRemoteFunctionRequest(
    headers: Map<String, String>,
    entraTokenValidator: TokenValidator?,
): Pair<ClientContext?, String?> {
    fun headerValue(name: String): String =
        (
            headers[name]
                ?: headers[name.lowercase()]
                ?: headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        ).orEmpty()

    val authorization = headerValue("Authorization")
    val parts = authorization.split(' ')
    val authToken = if (parts.size == 2 && parts[0].lowercase() == "bearer") parts[1] else ""

    val headerError =
        requireFields(
            mapOf(
                "X-Teams-App-Session-Id" to headerValue("X-Teams-App-Session-Id").ifEmpty { null },
                "X-Teams-Page-Id" to headerValue("X-Teams-Page-Id").ifEmpty { null },
                "Authorization (Bearer token)" to authToken.ifEmpty { null },
            ),
            "header",
        )
    if (headerError != null) {
        return null to headerError
    }

    if (entraTokenValidator == null) {
        return null to "Token validator not configured"
    }

    val tokenPayload =
        try {
            entraTokenValidator.validateToken(authToken)
        } catch (e: PyJWTError) {
            remoteFunctionLogger.warning("Remote function JWT validation failed: ${e.message}")
            return null to (e.message ?: "Invalid token")
        } catch (e: IllegalArgumentException) {
            remoteFunctionLogger.warning("Remote function JWT validation failed: ${e.message}")
            return null to (e.message ?: "Invalid token")
        }
    val oid = tokenPayload["oid"] as? String
    val tid = tokenPayload["tid"] as? String
    val name = tokenPayload["name"] as? String

    val payloadError =
        requireFields(
            mapOf("oid" to oid, "tid" to tid, "name" to name),
            "token payload",
        )
    if (payloadError != null) {
        return null to payloadError
    }

    val context =
        ClientContext(
            appSessionId = headerValue("X-Teams-App-Session-Id"),
            tenantId = checkNotNull(tid),
            userId = checkNotNull(oid),
            userName = checkNotNull(name),
            pageId = headerValue("X-Teams-Page-Id"),
            authToken = authToken,
            appId = tokenPayload["appId"] as? String,
            channelId = headerValue("X-Teams-Channel-Id").ifEmpty { null },
            chatId = headerValue("X-Teams-Chat-Id").ifEmpty { null },
            meetingId = headerValue("X-Teams-Meeting-Id").ifEmpty { null },
            messageId = headerValue("X-Teams-Message-Id").ifEmpty { null },
            subPageId = headerValue("X-Teams-Sub-Page-Id").ifEmpty { null },
            teamId = headerValue("X-Teams-Team-Id").ifEmpty { null },
        )
    return context to null
}
