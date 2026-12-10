// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/utils/graph.py
package io.github.kotlinmania.msteams.apps.utils

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.Response
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.common.http.Client
import io.github.kotlinmania.msteams.common.http.ClientOptions

private val graphLogger: PyLogger = PyLogging.getLogger("apps.utils.graph")
private val GRAPH_BASE_URL_RE: Regex = Regex("^(https?://[^/]+)", RegexOption.IGNORE_CASE)
const val DEFAULT_GRAPH_BASE_URL: String = "https://graph.microsoft.com"

/**
 * Derive the Graph API base URL from a cloud's graphScope, or null if unavailable.
 */
fun deriveGraphBaseUrl(cloud: CloudEnvironment?): String? {
    if (cloud == null) return null
    val scope = cloud.graphScope.trim()
    if (scope.isEmpty()) return null
    val match = GRAPH_BASE_URL_RE.find(scope)
    if (match == null) {
        graphLogger.warning(
            "graph_scope '%s' is not a URL; Graph calls will route to the public cloud.",
            scope,
        )
        return null
    }
    return match.groupValues[1]
}

/**
 * Lightweight Microsoft Graph HTTP client backed by [Client].
 */
open class GraphServiceClient(
    val baseUrl: String,
    val http: Client,
) {
    suspend fun get(
        path: String,
        headers: Map<String, String>? = null,
        params: Map<String, Any?>? = null,
    ): Response = http.get(path, headers = headers, params = params)

    suspend fun post(
        path: String,
        json: Any? = null,
        content: ByteArray? = null,
        headers: Map<String, String>? = null,
        params: Map<String, Any?>? = null,
    ): Response = http.post(path, json = json, content = content, headers = headers, params = params)

    suspend fun patch(
        path: String,
        json: Any? = null,
        content: ByteArray? = null,
        headers: Map<String, String>? = null,
        params: Map<String, Any?>? = null,
    ): Response = http.patch(path, json = json, content = content, headers = headers, params = params)

    suspend fun put(
        path: String,
        json: Any? = null,
        content: ByteArray? = null,
        headers: Map<String, String>? = null,
        params: Map<String, Any?>? = null,
    ): Response = http.put(path, json = json, content = content, headers = headers, params = params)

    suspend fun delete(
        path: String,
        headers: Map<String, String>? = null,
        params: Map<String, Any?>? = null,
    ): Response = http.delete(path, headers = headers, params = params)
}

/**
 * Create a [GraphServiceClient] authenticated with [token] and routed to [cloud]'s Graph endpoint.
 */
fun createGraphClient(
    token: Any?,
    cloud: CloudEnvironment? = null,
): GraphServiceClient {
    val root = (deriveGraphBaseUrl(cloud) ?: DEFAULT_GRAPH_BASE_URL).trimEnd('/')
    val apiBase = "$root/v1.0"
    val http = Client(ClientOptions(baseUrl = apiBase, token = token))
    return GraphServiceClient(baseUrl = apiBase, http = http)
}
