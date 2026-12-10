// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/auth/token_validator.py
package io.github.kotlinmania.msteams.apps.auth

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.pyjwt.InvalidTokenError
import io.github.kotlinmania.pyjwt.JWKSetCache
import io.github.kotlinmania.pyjwt.PyJWK
import io.github.kotlinmania.pyjwt.PyJWKSet
import io.github.kotlinmania.pyjwt.PyJWTError
import io.github.kotlinmania.pyjwt.decode
import io.github.kotlinmania.pyjwt.getUnverifiedHeader

const val JWT_LEEWAY_SECONDS: Int = 300
private const val MAX_ENTRA_VALIDATOR_CACHE_SIZE: Int = 100
const val ENTRA_V1_ISSUER_PREFIX: String = "https://sts.windows.net/"
const val AGENT_365_PLATFORM_APP_ID: String = "5a807f24-c9de-44ee-a3a7-329e88a00ffc"

private val tokenValidatorLogger: PyLogger = PyLogging.getLogger("apps.auth.token_validator")

/**
 * Configuration for JWT validation.
 */
data class JwtValidationOptions(
    val validIssuers: List<String>,
    val validAudiences: List<String>,
    val jwksUri: String,
    val serviceUrl: String? = null,
    val scope: String? = null,
    val clockTolerance: Int = JWT_LEEWAY_SECONDS,
)

/**
 * Async JWKS client backed by httpx2 + kmpy-pyjwt JWKSetCache.
 */
class AsyncJWKClient(
    val uri: String,
    private val lifespan: Double = 300.0,
    private val httpClient: AsyncClient? = null,
    private val staticJwkSet: PyJWKSet? = null,
) {
    private val cache: JWKSetCache = JWKSetCache(lifespan)

    suspend fun getJwkSet(refresh: Boolean = false): PyJWKSet {
        if (staticJwkSet != null) {
            return staticJwkSet
        }
        if (!refresh) {
            cache.get()?.let { return it }
        }
        val ownsClient = httpClient == null
        val client = httpClient ?: AsyncClient()
        try {
            val response = client.get(uri)
            response.raiseForStatus()
            val jwkSet = PyJWKSet.fromJson(response.text)
            cache.put(jwkSet)
            return jwkSet
        } finally {
            if (ownsClient) {
                client.aclose()
            }
        }
    }

    suspend fun getSigningKey(kid: String?): PyJWK {
        val keys = getJwkSet(refresh = false)
        val matched = matchKey(keys, kid)
        if (matched != null) {
            return matched
        }
        val refreshed = getJwkSet(refresh = true)
        return matchKey(refreshed, kid)
            ?: throw InvalidTokenError("Unable to find a signing key that matches: \"$kid\"")
    }

    suspend fun getSigningKeyFromJwt(token: String): PyJWK {
        val header = getUnverifiedHeader(token)
        val kid = header["kid"] as? String
        return getSigningKey(kid)
    }

    private fun matchKey(
        jwkSet: PyJWKSet,
        kid: String?,
    ): PyJWK? {
        if (kid != null) {
            return jwkSet.keys.firstOrNull { it.keyId == kid }
        }
        return jwkSet.keys.firstOrNull { it.publicKeyUse == null || it.publicKeyUse == "sig" }
            ?: jwkSet.keys.firstOrNull()
    }
}

/**
 * JWT token validator using kmpy-pyjwt and kmpy-httpx2.
 */
open class TokenValidator(
    val options: JwtValidationOptions,
    jwksClient: AsyncJWKClient? = null,
) {
    private val jwksClient: AsyncJWKClient = jwksClient ?: AsyncJWKClient(options.jwksUri)

    open suspend fun validateToken(
        rawToken: String,
        serviceUrl: String? = null,
        scope: String? = null,
    ): Map<String, Any?> {
        if (rawToken.isEmpty()) {
            tokenValidatorLogger.error("No token provided")
            throw InvalidTokenError("No token provided")
        }
        try {
            val signingKey = jwksClient.getSigningKeyFromJwt(rawToken)
            val keyMaterial = signingKey.key ?: throw InvalidTokenError("Signing key material is missing")
            val payload =
                decode(
                    jwt = rawToken,
                    key = keyMaterial,
                    algorithms = listOf("RS256"),
                    audience = options.validAudiences,
                    issuer = options.validIssuers.ifEmpty { null },
                    options =
                        mapOf(
                            "verify_signature" to true,
                            "verify_aud" to true,
                            "verify_iss" to options.validIssuers.isNotEmpty(),
                            "verify_exp" to true,
                            "verify_iat" to true,
                        ),
                    leeway = options.clockTolerance,
                )

            val effectiveServiceUrl = serviceUrl ?: options.serviceUrl
            if (!effectiveServiceUrl.isNullOrEmpty()) {
                validateServiceUrl(payload, effectiveServiceUrl)
            }

            val requiredScope = scope ?: options.scope
            if (!requiredScope.isNullOrEmpty()) {
                validateScope(payload, requiredScope)
            }

            tokenValidatorLogger.debug("Token validation successful")
            return payload
        } catch (e: InvalidTokenError) {
            tokenValidatorLogger.error("Token validation failed: $e")
            throw e
        } catch (e: PyJWTError) {
            tokenValidatorLogger.error("Token validation failed: $e")
            throw InvalidTokenError(e.message ?: "Token validation failed")
        }
    }

    private fun validateServiceUrl(
        payload: Map<String, Any?>,
        expectedServiceUrl: String,
    ) {
        val tokenServiceUrl = payload["serviceurl"] as? String
        if (tokenServiceUrl.isNullOrEmpty()) {
            tokenValidatorLogger.error("Token missing serviceurl claim")
            throw InvalidTokenError("Token missing serviceurl claim")
        }
        val normalizedTokenUrl = tokenServiceUrl.trimEnd('/')
        val normalizedExpectedUrl = expectedServiceUrl.trimEnd('/')
        if (normalizedTokenUrl != normalizedExpectedUrl) {
            val msg = "Service URL mismatch. Token: $normalizedTokenUrl, Expected: $normalizedExpectedUrl"
            tokenValidatorLogger.error(msg)
            throw InvalidTokenError(msg)
        }
    }

    private fun validateScope(
        payload: Map<String, Any?>,
        requiredScope: String,
    ) {
        val rawScopes = (payload["scp"] as? String).orEmpty()
        val scopeSet = rawScopes.split(' ').filter { it.isNotEmpty() }.toSet()
        if (requiredScope !in scopeSet) {
            val msg = "Token missing required scope: $requiredScope"
            tokenValidatorLogger.error(msg)
            throw InvalidTokenError(msg)
        }
    }

    companion object {
        fun defaultAudiences(appId: String): List<String> =
            listOf(appId, "api://$appId", "api://botid-$appId")

        fun forService(
            appId: String,
            serviceUrl: String? = null,
            cloud: CloudEnvironment? = null,
            httpClient: AsyncClient? = null,
        ): TokenValidator {
            val env = cloud ?: PUBLIC
            val jwksKeysUri = env.openidMetadataUrl.replace(Regex("/openidconfiguration$"), "/keys")
            val options =
                JwtValidationOptions(
                    validIssuers = listOf(env.tokenIssuer),
                    validAudiences = defaultAudiences(appId),
                    jwksUri = jwksKeysUri,
                    serviceUrl = serviceUrl,
                )
            return TokenValidator(options, jwksClient = AsyncJWKClient(jwksKeysUri, httpClient = httpClient))
        }

        fun forEntra(
            appId: String,
            tenantId: String?,
            scope: String? = null,
            applicationIdUri: String? = null,
            cloud: CloudEnvironment? = null,
            httpClient: AsyncClient? = null,
        ): TokenValidator {
            val env = cloud ?: PUBLIC
            val validIssuers = mutableListOf<String>()
            if (!tenantId.isNullOrEmpty()) {
                validIssuers.add("${env.loginEndpoint}/$tenantId/v2.0")
                validIssuers.add("$ENTRA_V1_ISSUER_PREFIX$tenantId/")
            } else {
                tokenValidatorLogger.warning(
                    "No tenant_id provided for Entra token validation. " +
                        "Issuer validation will be skipped, accepting tokens from any tenant.",
                )
            }
            val effectiveTenantId = if (tenantId.isNullOrEmpty()) "common" else tenantId
            val validAudiences = defaultAudiences(appId).toMutableList()
            if (!applicationIdUri.isNullOrEmpty()) {
                validAudiences.add(applicationIdUri)
            }
            val jwksUri = "${env.loginEndpoint}/$effectiveTenantId/discovery/v2.0/keys"
            val options =
                JwtValidationOptions(
                    validIssuers = validIssuers,
                    validAudiences = validAudiences,
                    jwksUri = jwksUri,
                    scope = scope,
                )
            return TokenValidator(options, jwksClient = AsyncJWKClient(jwksUri, httpClient = httpClient))
        }
    }
}

/**
 * Validator for inbound Teams activities (Bot Framework connector tokens and Entra Agent ID tokens).
 */
open class InboundActivityTokenValidator(
    private val appId: String,
    cloud: CloudEnvironment? = null,
    private val httpClient: AsyncClient? = null,
) {
    private val cloud: CloudEnvironment = cloud ?: PUBLIC
    private val serviceValidator: TokenValidator =
        TokenValidator.forService(appId, cloud = this.cloud, httpClient = httpClient)
    private val entraValidatorsByTenant: LinkedHashMap<String, TokenValidator> = linkedMapOf()

    open suspend fun validateToken(
        rawToken: String,
        serviceUrl: String? = null,
    ): Map<String, Any?> {
        if (rawToken.isEmpty()) {
            tokenValidatorLogger.error("No token provided")
            throw InvalidTokenError("No token provided")
        }
        val unverifiedPayload =
            decode(
                jwt = rawToken,
                algorithms = listOf("RS256"),
                options = mapOf("verify_signature" to false),
            )
        val issuer = unverifiedPayload["iss"]
        if (isEntraIssuer(issuer)) {
            return validateEntraToken(rawToken, unverifiedPayload)
        }
        return serviceValidator.validateToken(rawToken, serviceUrl)
    }

    private fun isEntraIssuer(issuer: Any?): Boolean {
        if (issuer !is String) return false
        return issuer.startsWith(cloud.loginEndpoint) || issuer.startsWith(ENTRA_V1_ISSUER_PREFIX)
    }

    private suspend fun validateEntraToken(
        rawToken: String,
        unverifiedPayload: Map<String, Any?>,
    ): Map<String, Any?> {
        val tenantId = unverifiedPayload["tid"] as? String
        if (tenantId.isNullOrEmpty()) {
            throw InvalidTokenError("Entra inbound token is missing tid")
        }
        val validator = getEntraValidator(tenantId)
        val payload = validator.validateToken(rawToken)
        validateEntraCallerApp(payload)
        return payload
    }

    private fun validateEntraCallerApp(payload: Map<String, Any?>) {
        val callerAppId = if ("azp" in payload) payload["azp"] else payload["appid"]
        if (callerAppId !is String || callerAppId.lowercase() != AGENT_365_PLATFORM_APP_ID) {
            tokenValidatorLogger.warning("Entra inbound token caller app is not allowed: %s", callerAppId)
            throw InvalidTokenError("Entra inbound token caller app is not allowed")
        }
    }

    private fun getEntraValidator(tenantId: String): TokenValidator {
        entraValidatorsByTenant[tenantId]?.let { return it }
        val validator = TokenValidator.forEntra(appId, tenantId, cloud = cloud, httpClient = httpClient)
        entraValidatorsByTenant[tenantId] = validator
        if (entraValidatorsByTenant.size > MAX_ENTRA_VALIDATOR_CACHE_SIZE) {
            val oldest = entraValidatorsByTenant.keys.first()
            entraValidatorsByTenant.remove(oldest)
        }
        return validator
    }
}
