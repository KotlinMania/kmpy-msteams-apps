// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/files/incoming_file.py
package io.github.kotlinmania.msteams.apps.files

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.msteams.api.models.ConversationType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A lazy handle to a file attached to the current inbound activity.
 */
class IncomingFile(
    val name: String,
    val scope: ConversationType,
    val source: FileSource,
    val uniqueId: String? = null,
    val contentType: String? = null,
    val extension: String? = null,
    val attachmentStyle: AttachmentStyle = "file",
    val contentUrl: String? = null,
    val raw: Any? = null,
    private val inlineImageBaseName: String? = null,
    private val downloadUrl: String? = null,
    private val client: AsyncClient? = null,
    private val credential: GraphCredential? = null,
    private val botApiCredential: BotApiCredential? = null,
) {
    private var priorFetchSucceeded: Boolean = false

    fun stream(): Flow<ByteArray> =
        flow {
            withOpen { opened ->
                opened.chunks.collect { chunk -> emit(chunk) }
            }
        }

    suspend fun download(): DownloadedFile =
        withOpen { opened ->
            val data = collectStream(opened.chunks)
            val (filename, resolvedContentType) = resolveDownloadedType(data, opened.contentType)
            DownloadedFile(
                bytes = data,
                contentType = resolvedContentType,
                filename = filename,
                sourceUrl = opened.sourceUrl,
            )
        }

    suspend fun text(encoding: String = "utf-8"): String = download().text(encoding)

    suspend fun saveAs(
        path: String,
        writer: suspend (String, ByteArray) -> Unit,
    ) {
        val downloaded = download()
        writer(path, downloaded.bytes)
    }

    private fun resolveDownloadedType(
        data: ByteArray,
        responseContentType: String,
    ): Pair<String, String> {
        if (attachmentStyle != "inlineImage") {
            return name to responseContentType
        }
        val sniffed = sniffImageFormat(data)
        if (sniffed != null && !inlineImageBaseName.isNullOrEmpty()) {
            val naming = inlineImageNaming(inlineImageBaseName, sniffed)
            return naming.name to naming.contentType
        }
        return name to (contentType ?: "application/octet-stream")
    }

    private suspend fun <R> withOpen(block: suspend (OpenedFileStream) -> R): R =
        withOpenedFileStream(
            target = target(),
            priorFetchSucceeded = priorFetchSucceeded,
            client = client,
            credential = credential,
            botApiCredential = botApiCredential,
        ) { opened ->
            priorFetchSucceeded = true
            block(opened)
        }

    private fun target(): FileFetchTarget =
        FileFetchTarget(
            scope = scope,
            downloadUrl = downloadUrl,
            contentUrl = contentUrl,
            contentType = contentType,
            attachmentStyle = attachmentStyle,
        )
}
