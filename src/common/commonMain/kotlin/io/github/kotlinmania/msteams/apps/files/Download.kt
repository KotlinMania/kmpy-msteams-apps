// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/files/download.py
package io.github.kotlinmania.msteams.apps.files

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.httpx2.Request
import io.github.kotlinmania.httpx2.Response
import io.github.kotlinmania.kmpy.lang.PyBase64
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.kmpy.lang.PyUrl
import io.github.kotlinmania.kmpy.lang.pyBytesDecode
import io.github.kotlinmania.msteams.api.models.ConversationType
import io.github.kotlinmania.msteams.common.http.resolveToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

private val downloadLogger: PyLogger = PyLogging.getLogger("apps.files.download")
private const val ERROR_BODY_LIMIT: Int = 2048

private val SINGLE_DOT_SEGMENTS: Set<String> = setOf(".", "%2e")
private val DOUBLE_DOT_SEGMENTS: Set<String> = setOf("..", ".%2e", "%2e.", "%2e%2e")
private val PERCENT_ESCAPE: Regex = Regex("%[0-9A-Fa-f]{2}")

/**
 * Minimal file description needed to open a byte stream.
 */
data class FileFetchTarget(
    val scope: ConversationType,
    val downloadUrl: String? = null,
    val contentUrl: String? = null,
    val contentType: String? = null,
    val attachmentStyle: AttachmentStyle = "file",
)

/**
 * Supplies a bearer token for Graph and names the identity it belongs to.
 */
data class GraphCredential(
    val actor: FileActor,
    val token: suspend () -> String?,
    val baseUrlRoot: String? = null,
)

/**
 * Supplies the Bot API token for reading inline images and names the identity it belongs to.
 */
data class BotApiCredential(
    val actor: FileActor,
    val token: Any?,
    val serviceUrl: String? = null,
)

/**
 * A freshly opened byte stream plus resolved metadata.
 */
data class OpenedFileStream(
    val chunks: Flow<ByteArray>,
    val sourceUrl: String,
    val contentType: String,
)

private fun resolveDotSegments(path: String): String {
    val resolved = mutableListOf<String>()
    for (segment in path.trimStart('/').split('/')) {
        val folded = segment.lowercase()
        when (folded) {
            in SINGLE_DOT_SEGMENTS -> continue
            in DOUBLE_DOT_SEGMENTS -> if (resolved.isNotEmpty()) resolved.removeAt(resolved.lastIndex)
            else -> resolved.add(segment)
        }
    }
    return "/" + resolved.joinToString("/")
}

private fun normalizePercentEscapes(path: String): String =
    PERCENT_ESCAPE.replace(path) { it.value.uppercase() }

/**
 * Whether `url` is under `serviceUrl`: both https, same origin, and a path starting with serviceUrl's path.
 */
fun isUnderServiceUrl(
    url: String,
    serviceUrl: String?,
): Boolean {
    if (serviceUrl.isNullOrEmpty()) return false
    val target =
        try {
            PyUrl.urlsplit(url)
        } catch (_: IllegalArgumentException) {
            return false
        }
    val base =
        try {
            PyUrl.urlsplit(serviceUrl)
        } catch (_: IllegalArgumentException) {
            return false
        }
    val originsMatch =
        target.scheme.lowercase() == base.scheme.lowercase() &&
            target.hostname == base.hostname &&
            target.port == base.port
    if (base.scheme.lowercase() != "https" || !originsMatch) return false
    val basePath = normalizePercentEscapes(resolveDotSegments(base.path).trimEnd('/') + "/")
    return normalizePercentEscapes(resolveDotSegments(target.path)).startsWith(basePath)
}

/**
 * Whether a file with only a `contentUrl` may be read through Graph in this scope, as this actor.
 */
fun isGraphRouteOpen(
    scope: ConversationType,
    actor: FileActor?,
): Boolean {
    if (scope == "personal") return true
    return actor == "agentic_user" && (scope == "groupChat" || scope == "channel")
}

/**
 * Execute [block] with an opened byte stream for an inbound file.
 */
suspend fun <R> withOpenedFileStream(
    target: FileFetchTarget,
    priorFetchSucceeded: Boolean = false,
    client: AsyncClient? = null,
    credential: GraphCredential? = null,
    botApiCredential: BotApiCredential? = null,
    block: suspend (OpenedFileStream) -> R,
): R {
    if (target.attachmentStyle == "inlineImage") {
        return withInlineImageStream(target, client, botApiCredential, block)
    }
    if (target.scope == "personal") {
        return withPersonalFileStream(target, priorFetchSucceeded, client, credential, block)
    }
    val actor = credential?.actor
    if (target.downloadUrl.isNullOrEmpty() && !target.contentUrl.isNullOrEmpty() && isGraphRouteOpen(target.scope, actor)) {
        return withGraphFileStream(target, target.contentUrl, client, credential, block)
    }
    throw FileScopeNotSupportedError(target.scope)
}

private suspend fun sendFollowingHttpsRedirects(
    http: AsyncClient,
    request: Request,
): Response {
    var response = http.send(request, stream = true, followRedirects = false)
    repeat(http.maxRedirects) {
        val nextRequest = response.nextRequest
        if (!response.isRedirect || nextRequest == null) {
            return response
        }
        if (nextRequest.url.scheme != "https") {
            response.aclose()
            throw PyRuntimeError(
                "cannot download file: a redirect destination must use https, got " +
                    "'${nextRequest.url.scheme}://${nextRequest.url.host}'. " +
                    "The file's bytes would cross that hop in the clear.",
            )
        }
        response.aclose()
        response = http.send(nextRequest, stream = true, followRedirects = false)
    }
    response.aclose()
    throw PyRuntimeError("cannot download file: too many redirects")
}

private fun responseBytesFlow(response: Response): Flow<ByteArray> =
    flow {
        val data = response.aread()
        if (data.isNotEmpty()) {
            emit(data)
        }
    }

private suspend fun <R> withPersonalFileStream(
    target: FileFetchTarget,
    priorFetchSucceeded: Boolean,
    client: AsyncClient?,
    credential: GraphCredential?,
    block: suspend (OpenedFileStream) -> R,
): R {
    val url = target.downloadUrl
    if (url.isNullOrEmpty()) {
        val contentUrl = target.contentUrl
        if (contentUrl.isNullOrEmpty()) {
            throw PyRuntimeError("cannot download file: no download URL is available")
        }
        return withGraphFileStream(target, contentUrl, client, credential, block)
    }
    if (credential != null && credential.actor == "agentic_user") {
        downloadLogger.warning(
            "an agentic turn received a file carrying a pre-authorized download URL; " +
                "using that URL directly.",
        )
    }
    if (!url.lowercase().startsWith("https://")) {
        throw PyRuntimeError("cannot download file: download URL must use https")
    }
    val ownsClient = client == null
    val http = client ?: AsyncClient()
    try {
        val request = http.buildRequest("GET", url)
        request.headers.remove("Authorization")
        val response = sendFollowingHttpsRedirects(http, request)
        try {
            if (response.statusCode == 401 || response.statusCode == 403) {
                throw FileUrlExpiredError(if (priorFetchSucceeded) "reread" else "first_fetch")
            }
            if (!response.isSuccess) {
                throw PyRuntimeError("failed to download file: ${response.statusCode} ${response.reasonPhrase}".trim())
            }
            val contentType = response.headers["content-type"] ?: target.contentType ?: "application/octet-stream"
            return block(OpenedFileStream(chunks = responseBytesFlow(response), sourceUrl = url, contentType = contentType))
        } finally {
            response.aclose()
        }
    } finally {
        if (ownsClient) {
            http.aclose()
        }
    }
}

private suspend fun <R> withGraphFileStream(
    target: FileFetchTarget,
    sharingUrl: String,
    client: AsyncClient?,
    credential: GraphCredential?,
    block: suspend (OpenedFileStream) -> R,
): R {
    val actor = credential?.actor
    val (token, tokenFailure) = tryResolveGraphToken(credential)
    if (token.isNullOrEmpty() || carriesNoGraphPermissions(token)) {
        throw FileCredentialError(actor, tokenFailure)
    }
    val baseUrlRoot = credential?.baseUrlRoot ?: "https://graph.microsoft.com"
    val url = buildDriveItemContentUrl(sharingUrl, baseUrlRoot)
    downloadLogger.debug("resolving bytes through Graph /shares as '$actor'")

    val ownsClient = client == null
    val http = client ?: AsyncClient()
    try {
        val request = http.buildRequest("GET", url, headers = mapOf("Authorization" to "Bearer $token"))
        val response = sendFollowingHttpsRedirects(http, request)
        try {
            if (response.statusCode == 401 || response.statusCode == 403) {
                throw FileAccessError(response.statusCode, actor, readServiceError(response))
            }
            if (!response.isSuccess) {
                val details = readServiceError(response)
                val message =
                    "failed to download file through Graph as '${actor ?: "app"}': " +
                        "${response.statusCode} ${response.reasonPhrase}".trim()
                throw PyRuntimeError(if (details != null) "$message ($details)" else message)
            }
            val contentType = response.headers["content-type"] ?: target.contentType ?: "application/octet-stream"
            return block(OpenedFileStream(chunks = responseBytesFlow(response), sourceUrl = url, contentType = contentType))
        } finally {
            response.aclose()
        }
    } finally {
        if (ownsClient) {
            http.aclose()
        }
    }
}

private suspend fun <R> withInlineImageStream(
    target: FileFetchTarget,
    client: AsyncClient?,
    credential: BotApiCredential?,
    block: suspend (OpenedFileStream) -> R,
): R {
    val url = target.contentUrl
    if (url.isNullOrEmpty()) {
        throw PyRuntimeError("cannot download inline image: no content URL is available")
    }
    if (!url.lowercase().startsWith("https://")) {
        throw PyRuntimeError("cannot download inline image: content URL must use https")
    }
    if (credential == null) {
        throw PyRuntimeError("cannot download inline image: no Bot API token is available")
    }
    if (!isUnderServiceUrl(url, credential.serviceUrl)) {
        throw PyRuntimeError("cannot download inline image: content URL is not under the activity's service URL")
    }
    val actor = credential.actor
    val token = resolveToken(credential.token).orEmpty()
    if (token.isBlank()) {
        throw PyRuntimeError("cannot download inline image: no Bot API token is available")
    }
    downloadLogger.debug("reading inline image bytes from the Bot API as '$actor'")

    val ownsClient = client == null
    val http = client ?: AsyncClient()
    try {
        val request = http.buildRequest("GET", url, headers = mapOf("Authorization" to "Bearer $token"))
        val response = sendFollowingHttpsRedirects(http, request)
        try {
            if (response.statusCode == 415) {
                val body = readErrorBody(response)
                throw InlineImageTransformationError(
                    status = response.statusCode,
                    actor = actor,
                    details = extractServiceError(body),
                    code = extractServiceErrorCode(body),
                )
            }
            if (response.statusCode == 401 || response.statusCode == 403) {
                throw InlineImageAccessError(response.statusCode, actor, readServiceError(response))
            }
            if (!response.isSuccess) {
                val details = readServiceError(response)
                val message =
                    "failed to download inline image as '$actor': " +
                        "${response.statusCode} ${response.reasonPhrase}".trim()
                throw PyRuntimeError(if (details != null) "$message ($details)" else message)
            }
            val contentType = response.headers["content-type"] ?: target.contentType ?: "application/octet-stream"
            return block(OpenedFileStream(chunks = responseBytesFlow(response), sourceUrl = url, contentType = contentType))
        } finally {
            response.aclose()
        }
    } finally {
        if (ownsClient) {
            http.aclose()
        }
    }
}

private suspend fun readServiceError(response: Response): String? = extractServiceError(readErrorBody(response))

private suspend fun readErrorBody(response: Response): String? =
    try {
        val bytes = response.aread()
        val capped = if (bytes.size > ERROR_BODY_LIMIT) bytes.copyOf(ERROR_BODY_LIMIT) else bytes
        pyBytesDecode(capped, encoding = "utf-8", errors = "replace")
    } catch (_: Exception) {
        null
    }

internal fun extractServiceError(raw: String?): String? {
    if (raw.isNullOrEmpty()) return null
    try {
        val envelope = PyJson.loads(raw)
        if (envelope is Map<*, *>) {
            val error = envelope["error"]
            if (error is Map<*, *>) {
                val parts = listOfNotNull(error["code"], error["message"]).map { it.toString() }.filter { it.isNotEmpty() }
                if (parts.isNotEmpty()) {
                    return truncateError(parts.joinToString(": "))
                }
            }
        }
    } catch (_: Exception) {
        // Fallback to raw text.
    }
    return truncateError(raw)
}

internal fun extractServiceErrorCode(raw: String?): String? {
    if (raw.isNullOrEmpty()) return null
    return try {
        val envelope = PyJson.loads(raw) as? Map<*, *> ?: return null
        val error = envelope["error"] as? Map<*, *> ?: return null
        val code = error["code"] as? String ?: return null
        code.trim().ifEmpty { null }
    } catch (_: Exception) {
        null
    }
}

private fun truncateError(text: String): String? {
    val collapsed =
        text
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    if (collapsed.isEmpty()) return null
    return if (collapsed.length > ERROR_BODY_LIMIT) collapsed.take(ERROR_BODY_LIMIT) + "..." else collapsed
}

private suspend fun tryResolveGraphToken(credential: GraphCredential?): Pair<String?, String?> {
    if (credential == null) return null to null
    return try {
        credential.token() to null
    } catch (err: Exception) {
        val failure = err.message ?: err.toString()
        downloadLogger.debug("could not acquire a Graph token: $failure")
        null to failure
    }
}

internal fun permissionsOf(token: String): List<String>? =
    try {
        val parts = token.split('.')
        if (parts.size < 2) {
            null
        } else {
            val payload = parts[1]
            val padding = "=".repeat((4 - payload.length % 4) % 4)
            val decoded = PyBase64.urlsafeB64Decode(payload + padding)
            val parsed = PyJson.loads(decoded)
            if (parsed !is Map<*, *>) {
                null
            } else {
                val roles = (parsed["roles"] as? List<*>)?.filterIsInstance<String>().orEmpty()
                val scopes = (parsed["scp"] as? String)?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
                roles + scopes
            }
        }
    } catch (_: Exception) {
        null
    }

internal fun carriesNoGraphPermissions(token: String): Boolean {
    val perms = permissionsOf(token) ?: return false
    return perms.none { p ->
        val low = p.lowercase()
        low.startsWith("files.") || low.startsWith("sites.")
    }
}

/**
 * Collect a byte stream into a single ByteArray.
 */
suspend fun collectStream(chunks: Flow<ByteArray>): ByteArray {
    val parts = mutableListOf<ByteArray>()
    var total = 0
    chunks.collect { chunk ->
        parts.add(chunk)
        total += chunk.size
    }
    val out = ByteArray(total)
    var offset = 0
    for (part in parts) {
        part.copyInto(out, destinationOffset = offset)
        offset += part.size
    }
    return out
}
