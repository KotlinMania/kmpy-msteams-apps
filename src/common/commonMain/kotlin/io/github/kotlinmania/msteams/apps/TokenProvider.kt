// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/token_provider.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.pyAsync
import io.github.kotlinmania.msteams.api.auth.AgenticAppTokenProviderProtocol
import io.github.kotlinmania.msteams.api.auth.AgenticUserTokenProviderProtocol
import io.github.kotlinmania.msteams.api.auth.CloudEnvironment
import io.github.kotlinmania.msteams.api.auth.PUBLIC
import io.github.kotlinmania.msteams.api.auth.TokenProtocol

/**
 * Token source for resources the SDK does not call automatically.
 *
 * Implements [AgenticUserTokenProviderProtocol] and [AgenticAppTokenProviderProtocol] so it can
 * be passed directly to [io.github.kotlinmania.msteams.api.clients.ApiClient].
 */
class AppTokenProvider(
    private val tokenManager: TokenManager,
    private val cloud: CloudEnvironment = PUBLIC,
) : AgenticUserTokenProviderProtocol,
    AgenticAppTokenProviderProtocol {
    suspend fun getAppTokenAsync(scope: String? = null, tenantId: String? = null): TokenProtocol? =
        tokenManager.getAppToken(scope ?: cloud.botScope, tenantId)

    suspend fun getAgenticAppTokenAsync(
        scope: String? = null,
        agenticAppId: String,
        tenantId: String? = null,
    ): TokenProtocol? = tokenManager.getAgenticInstanceToken(agenticAppId, scope ?: cloud.agentBotScope, tenantId)

    suspend fun getAgenticUserTokenAsync(
        scope: String,
        agenticAppId: String,
        agenticUserId: String,
        tenantId: String? = null,
    ): TokenProtocol? = tokenManager.getAgenticUserToken(scope, agenticAppId, agenticUserId, tenantId)

    override fun getAppToken(scope: String, tenantId: String?): Any =
        pyAsync { tokenManager.getAppToken(scope, tenantId) }

    override fun getAgenticAppToken(scope: String, agenticAppId: String, tenantId: String?): Any =
        pyAsync { tokenManager.getAgenticInstanceToken(agenticAppId, scope, tenantId) }

    override fun getAgenticUserToken(
        scope: String,
        agenticAppId: String,
        agenticUserId: String,
        tenantId: String?,
    ): Any = pyAsync { tokenManager.getAgenticUserToken(scope, agenticAppId, agenticUserId, tenantId) }
}
