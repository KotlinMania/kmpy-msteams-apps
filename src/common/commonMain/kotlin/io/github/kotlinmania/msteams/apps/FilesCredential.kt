// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/files_credential.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.msteams.api.auth.TokenProtocol
import io.github.kotlinmania.msteams.api.models.AgenticIdentity
import io.github.kotlinmania.msteams.apps.files.BotApiCredential
import io.github.kotlinmania.msteams.apps.files.GraphCredential
import io.github.kotlinmania.msteams.common.http.resolveToken

/**
 * Choose which identity reads a file's bytes for the current inbound activity.
 */
fun selectFilesCredential(
    agenticIdentity: AgenticIdentity?,
    graphBaseUrlRoot: String?,
    getAppGraphToken: suspend () -> TokenProtocol?,
    getAgenticGraphToken: suspend (AgenticIdentity) -> TokenProtocol?,
): GraphCredential {
    if (agenticIdentity != null) {
        return GraphCredential(
            actor = "agentic_user",
            token = { getAgenticGraphToken(agenticIdentity)?.toString()?.ifEmpty { null } },
            baseUrlRoot = graphBaseUrlRoot,
        )
    }
    return GraphCredential(
        actor = "app",
        token = { getAppGraphToken()?.toString()?.ifEmpty { null } },
        baseUrlRoot = graphBaseUrlRoot,
    )
}

/**
 * Build the credential that reads inline images for the current activity using the turn's Bot API token.
 */
fun selectInlineImageCredential(
    agenticIdentity: AgenticIdentity?,
    serviceUrl: String?,
    getToken: () -> Any?,
): BotApiCredential {
    val lazyToken: suspend () -> String? = {
        val resolved = resolveToken(getToken())
        resolved?.trim()?.ifEmpty { null }
    }
    return BotApiCredential(
        actor = if (agenticIdentity != null) "agentic_user" else "app",
        token = lazyToken,
        serviceUrl = serviceUrl,
    )
}
