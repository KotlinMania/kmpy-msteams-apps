// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/token_manager.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.kmpy.lang.PyAwaitable
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyOs
import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.kmpy.lang.PyUrl
import io.github.kotlinmania.kmpy.lang.pyAwait
import io.github.kotlinmania.kmpy.lang.pyIsAwaitable
import io.github.kotlinmania.msteams.api.auth.AgenticAppTokenProviderProtocol
import io.github.kotlinmania.msteams.api.auth.AgenticUserTokenProviderProtocol
import io.github.kotlinmania.msteams.api.auth.ClientCredentials
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.FederatedIdentityCredentials
import io.github.kotlinmania.msteams.api.auth.JsonWebToken
import io.github.kotlinmania.msteams.api.auth.ManagedIdentityCredentials
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.auth.TokenCredentials
import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.auth.TokenProviderProtocol

private val logger: PyLogger = PyLogging.getLogger("apps.token_manager")

const val DEFAULT_TENANT_FOR_GRAPH_TOKEN: String = "common"

private const val DEFAULT_IMDS_ENDPOINT: String = "http://169.254.169.254/metadata/identity/oauth2/token"
private const val DEFAULT_FIC_RESOURCE: String = "api://AzureADTokenExchange"
private const val JWT_BEARER_ASSERTION_TYPE: String = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer"
private const val TOKEN_EXPIRY_BUFFER_SECONDS: Double = 300.0

private data class CachedAccessToken(
    val token: JsonWebToken,
    val expiresAt: Double,
)

/**
 * Pure-KMP token manager implementing Entra ID OAuth2 client credentials, managed identity,
 * federated identity credential exchange, agentic app/user exchanges, and custom token
 * providers directly over kmpy-httpx2.
 */
class TokenManager(
    val credentials: Any? = null,
    val cloud: CloudEnvironment = PUBLIC,
    private val httpClient: AsyncClient? = null,
) {
    private val cache: MutableMap<String, CachedAccessToken> = LinkedHashMap()

    private fun resolveTenantId(tenantId: String?): String {
        val credTenant: String? =
            when (credentials) {
                is ClientCredentials -> credentials.tenantId
                is TokenCredentials -> credentials.tenantId
                is ManagedIdentityCredentials -> credentials.tenantId
                is FederatedIdentityCredentials -> credentials.tenantId
                else -> null
            }
        return tenantId?.takeIf { it.isNotBlank() }
            ?: credTenant?.takeIf { it.isNotBlank() }
            ?: cloud.loginTenant
    }

    private fun isCacheValid(entry: CachedAccessToken?): Boolean {
        if (entry == null) {
            return false
        }
        return PyTime.time() + TOKEN_EXPIRY_BUFFER_SECONDS < entry.expiresAt && !entry.token.isExpired()
    }

    suspend fun getBotToken(): TokenProtocol? = getAppToken(cloud.botScope, null)

    suspend fun getGraphToken(tenantId: String? = null): TokenProtocol? =
        getAppToken(
            cloud.graphScope,
            tenantId ?: when (credentials) {
                is ClientCredentials -> credentials.tenantId
                is TokenCredentials -> credentials.tenantId
                is ManagedIdentityCredentials -> credentials.tenantId
                is FederatedIdentityCredentials -> credentials.tenantId
                else -> null
            } ?: DEFAULT_TENANT_FOR_GRAPH_TOKEN,
        )

    @Suppress("UNCHECKED_CAST")
    suspend fun getAppToken(scope: String? = null, tenantId: String? = null): TokenProtocol? {
        val creds = credentials ?: return null
        val targetScope = scope?.takeIf { it.isNotBlank() } ?: cloud.botScope

        if (creds is TokenCredentials) {
            val provider = creds.token
            val rawResult: Any? =
                when (provider) {
                    is TokenProviderProtocol -> provider.getAppToken(targetScope, tenantId)
                    is Function2<*, *, *> -> (provider as (Any, String?) -> Any?)(targetScope, tenantId)
                    else -> throw IllegalArgumentException("Unsupported TokenCredentials.token provider: $provider")
                }
            return resolveTokenResult(rawResult)
        }

        val resolvedTenant = resolveTenantId(tenantId)
        val cacheKey = "app:$resolvedTenant:$targetScope"
        val cached = cache[cacheKey]
        if (isCacheValid(cached)) {
            return cached?.token
        }

        val acquired: CachedAccessToken =
            when (creds) {
                is ClientCredentials -> acquireClientSecretToken(creds, targetScope, resolvedTenant)
                is ManagedIdentityCredentials -> acquireManagedIdentityToken(creds.clientId, targetScope)
                is FederatedIdentityCredentials -> acquireFederatedToken(creds, targetScope, resolvedTenant)
                else -> throw IllegalArgumentException("Unsupported credentials type: $creds")
            }
        cache[cacheKey] = acquired
        return acquired.token
    }

    suspend fun getAgenticInstanceToken(
        agenticAppId: String,
        scope: String? = null,
        tenantId: String? = null,
    ): TokenProtocol? {
        val creds = credentials ?: return null
        val targetScope = scope?.takeIf { it.isNotBlank() } ?: cloud.agentBotScope

        if (creds is TokenCredentials) {
            val provider = creds.token
            if (provider is AgenticAppTokenProviderProtocol) {
                return resolveTokenResult(provider.getAgenticAppToken(targetScope, agenticAppId, tenantId))
            }
            throw IllegalArgumentException(
                "TokenCredentials.token does not implement AgenticAppTokenProviderProtocol",
            )
        }

        val resolvedTenant = resolveTenantId(tenantId)
        val cacheKey = "agentic-app:$resolvedTenant:$agenticAppId:$targetScope"
        val cached = cache[cacheKey]
        if (isCacheValid(cached)) {
            return cached?.token
        }

        val blueprintAssertion =
            getAppToken("api://AzureADTokenExchange/.default", resolvedTenant)
                ?: throw PyRuntimeError("Failed to acquire blueprint assertion for agentic app '$agenticAppId'")
        val form =
            linkedMapOf(
                "grant_type" to "client_credentials",
                "client_id" to agenticAppId,
                "client_assertion_type" to JWT_BEARER_ASSERTION_TYPE,
                "client_assertion" to blueprintAssertion.toString(),
                "scope" to targetScope,
            )
        val acquired = postEntraTokenForm(resolvedTenant, form)
        cache[cacheKey] = acquired
        return acquired.token
    }

    suspend fun getAgenticUserToken(
        scope: String,
        agenticAppId: String,
        agenticUserId: String,
        tenantId: String? = null,
    ): TokenProtocol? {
        val creds = credentials ?: return null
        if (creds is TokenCredentials) {
            val provider = creds.token
            if (provider is AgenticUserTokenProviderProtocol) {
                return resolveTokenResult(
                    provider.getAgenticUserToken(scope, agenticAppId, agenticUserId, tenantId),
                )
            }
            throw IllegalArgumentException(
                "TokenCredentials.token does not implement AgenticUserTokenProviderProtocol",
            )
        }

        val resolvedTenant = resolveTenantId(tenantId)
        val cacheKey = "agentic-user:$resolvedTenant:$agenticAppId:$agenticUserId:$scope"
        val cached = cache[cacheKey]
        if (isCacheValid(cached)) {
            return cached?.token
        }

        val instanceToken =
            getAgenticInstanceToken(agenticAppId, "api://AzureADTokenExchange/.default", resolvedTenant)
                ?: throw PyRuntimeError("Failed to acquire agentic instance token for '$agenticAppId'")
        val form =
            linkedMapOf(
                "grant_type" to "client_credentials",
                "client_id" to agenticAppId,
                "client_assertion_type" to JWT_BEARER_ASSERTION_TYPE,
                "client_assertion" to instanceToken.toString(),
                "user_id" to agenticUserId,
                "scope" to scope,
            )
        val acquired = postEntraTokenForm(resolvedTenant, form)
        cache[cacheKey] = acquired
        return acquired.token
    }

    private suspend fun acquireClientSecretToken(
        creds: ClientCredentials,
        scope: String,
        tenantId: String,
    ): CachedAccessToken {
        val form =
            linkedMapOf(
                "grant_type" to "client_credentials",
                "client_id" to creds.clientId,
                "client_secret" to creds.clientSecret,
                "scope" to scope,
            )
        return postEntraTokenForm(tenantId, form)
    }

    private suspend fun acquireFederatedToken(
        creds: FederatedIdentityCredentials,
        scope: String,
        tenantId: String,
    ): CachedAccessToken {
        val miClientId = if (creds.managedIdentityType == "user") creds.managedIdentityClientId else null
        val assertion = acquireManagedIdentityToken(miClientId, DEFAULT_FIC_RESOURCE).token.toString()
        val form =
            linkedMapOf(
                "grant_type" to "client_credentials",
                "client_id" to creds.clientId,
                "client_assertion_type" to JWT_BEARER_ASSERTION_TYPE,
                "client_assertion" to assertion,
                "scope" to scope,
            )
        return postEntraTokenForm(tenantId, form)
    }

    private suspend fun acquireManagedIdentityToken(
        clientId: String?,
        resourceOrScope: String,
    ): CachedAccessToken {
        val resource = resourceOrScope.removeSuffix("/.default")
        val endpoint = PyOs.getenv("IDENTITY_ENDPOINT") ?: DEFAULT_IMDS_ENDPOINT
        val header = PyOs.getenv("IDENTITY_HEADER")
        val params = LinkedHashMap<String, String>()
        params["api-version"] = if (header != null) "2019-08-01" else "2018-02-01"
        params["resource"] = resource
        if (!clientId.isNullOrBlank()) {
            params["client_id"] = clientId
        }
        val query = PyUrl.urlencode(params)
        val separator = if ('?' in endpoint) "&" else "?"
        val url = "$endpoint$separator$query"
        val headers =
            if (header != null) {
                mapOf("X-IDENTITY-HEADER" to header)
            } else {
                mapOf("Metadata" to "true")
            }
        val ownsClient = httpClient == null
        val client = httpClient ?: AsyncClient()
        try {
            val response = client.get(url, headers = headers)
            response.raiseForStatus()
            return parseTokenResponse(response.json())
        } finally {
            if (ownsClient) {
                client.aclose()
            }
        }
    }

    private suspend fun postEntraTokenForm(
        tenantId: String,
        form: Map<String, String>,
    ): CachedAccessToken {
        val url = "${cloud.loginEndpoint.trimEnd('/')}/$tenantId/oauth2/v2.0/token"
        val body = PyUrl.urlencode(form).encodeToByteArray()
        val ownsClient = httpClient == null
        val client = httpClient ?: AsyncClient()
        try {
            val response =
                client.post(
                    url,
                    content = body,
                    headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                )
            response.raiseForStatus()
            return parseTokenResponse(response.json())
        } finally {
            if (ownsClient) {
                client.aclose()
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseTokenResponse(payload: Any?): CachedAccessToken {
        val map =
            payload as? Map<String, Any?>
                ?: throw PyRuntimeError("Token endpoint did not return a JSON object")
        val accessToken =
            map["access_token"] as? String
                ?: throw PyRuntimeError("Token endpoint response missing 'access_token': ${map["error_description"] ?: map["error"]}")
        val expiresInRaw = map["expires_in"]
        val expiresIn =
            when (expiresInRaw) {
                is Number -> expiresInRaw.toDouble()
                is String -> expiresInRaw.toDoubleOrNull() ?: 3600.0
                else -> 3600.0
            }
        val jwt = JsonWebToken(accessToken)
        val expiresAt = PyTime.time() + expiresIn
        logger.debug("Acquired Entra token expiring in ${expiresIn.toInt()}s")
        return CachedAccessToken(token = jwt, expiresAt = expiresAt)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun resolveTokenResult(raw: Any?): TokenProtocol? {
        val resolved = if (pyIsAwaitable(raw)) pyAwait(raw as PyAwaitable<Any?>) else raw
        return when (resolved) {
            null -> null
            is TokenProtocol -> resolved
            is String -> JsonWebToken(resolved)
            else -> JsonWebToken(resolved.toString())
        }
    }
}
