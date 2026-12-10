// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/files/files_accessor.py
package io.github.kotlinmania.msteams.apps.files

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.httpx2.AsyncClient
import io.github.kotlinmania.kmpy.lang.PyLogger
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.msteams.api.activities.message.MessageActivity
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.ConversationType
import io.github.kotlinmania.msteams.api.models.attachment.Attachment
import io.github.kotlinmania.msteams.api.models.file.FILE_DOWNLOAD_INFO_CONTENT_TYPE
import io.github.kotlinmania.msteams.api.models.file.FileDownloadInfo
import io.github.kotlinmania.pydantic.PyValidationException

private val filesAccessorLogger: PyLogger = PyLogging.getLogger("apps.files.files_accessor")

/**
 * Accessor for uploaded files and inline images on the current inbound activity (`ctx.files`).
 */
class FilesAccessor(
    private val activity: Activity,
    private val client: AsyncClient? = null,
    private val credential: GraphCredential? = null,
    private val botApiCredential: BotApiCredential? = null,
) {
    suspend fun list(attachmentStyle: AttachmentStyle? = null): List<IncomingFile> {
        if (activity !is MessageActivity) return emptyList()
        val attachments = activity.attachments.orEmpty()
        val scope = detectScope()
        val hints = if (attachmentStyle != "file") inlineImageHints(attachments) else emptyMap()

        val files = mutableListOf<IncomingFile>()
        attachments.forEachIndexed { index, attachment ->
            val imageId = detectInlineImageId(attachment)
            if (attachmentStyle != null && attachmentStyle != (if (imageId == null) "file" else "inlineImage")) {
                return@forEachIndexed
            }
            val file =
                if (imageId == null) {
                    toIncomingFile(attachment, index, scope)
                } else {
                    toInlineImage(attachment, imageId, index, scope, hints)
                }
            if (file != null) {
                files.add(file)
            }
        }
        return files
    }

    suspend fun first(attachmentStyle: AttachmentStyle? = null): IncomingFile? =
        list(attachmentStyle = attachmentStyle).firstOrNull()

    private fun detectScope(): ConversationType = activity.conversation.conversationType ?: "personal"

    private fun inlineImageHints(attachments: List<Attachment>): Map<String, String> {
        val hints = linkedMapOf<String, String>()
        for (attachment in attachments) {
            if (attachment.contentType == "text/html" && attachment.content is String) {
                hints.putAll(parseInlineImageHints(attachment.content as String))
            }
        }
        return hints
    }

    private fun detectInlineImageId(attachment: Attachment): String? {
        val contentType = attachment.contentType ?: return null
        val contentUrl = attachment.contentUrl
        if (!contentType.lowercase().startsWith("image/")) return null
        if (contentUrl == null) return null
        return inlineImageId(contentUrl)
    }

    private fun toInlineImage(
        attachment: Attachment,
        id: String,
        index: Int,
        scope: ConversationType,
        hints: Map<String, String>,
    ): IncomingFile? {
        val contentUrl = attachment.contentUrl ?: return null
        if (!isUnderServiceUrl(contentUrl, activity.serviceUrl)) {
            filesAccessorLogger.warning(
                "skipping inline image attachment at index $index; its location is not on the activity's service URL",
            )
            return null
        }
        val hint = hints[id]
        val format = if (hint != null) formatFromHint(hint) else formatFromContentType(attachment.contentType)
        val baseName = "image-$id"
        val naming = inlineImageNaming(baseName, format)
        return IncomingFile(
            name = naming.name,
            contentType = naming.contentType,
            extension = naming.extension,
            scope = scope,
            source = "botActivity",
            attachmentStyle = "inlineImage",
            contentUrl = contentUrl,
            raw = attachment,
            inlineImageBaseName = baseName,
            client = client,
            botApiCredential = botApiCredential,
        )
    }

    private fun toIncomingFile(
        attachment: Attachment,
        index: Int,
        scope: ConversationType,
    ): IncomingFile? {
        if (attachment.contentType != FILE_DOWNLOAD_INFO_CONTENT_TYPE) return null
        val content = coerceContent(attachment.content, index)
        val downloadUrl = content?.downloadUrl
        val contentUrl = attachment.contentUrl
        val name = attachment.name

        val rawContent = attachment.content
        val declaresDownloadUrl = rawContent is Map<*, *> && "downloadUrl" in rawContent
        val isAgenticShape = content != null && !declaresDownloadUrl

        val actor = credential?.actor
        val hasLocator = !downloadUrl.isNullOrEmpty() || !contentUrl.isNullOrEmpty()
        val canFetch =
            !downloadUrl.isNullOrEmpty() ||
                (isGraphRouteOpen(scope, actor) && isAgenticShape && !contentUrl.isNullOrEmpty())

        if (!canFetch || name.isNullOrEmpty()) {
            if (name.isNullOrEmpty() || !hasLocator) {
                val missing = if (name.isNullOrEmpty()) "name" else "a download or content URL"
                filesAccessorLogger.warning("skipping file.download.info attachment at index $index; missing $missing")
            } else {
                filesAccessorLogger.debug(
                    "skipping file.download.info attachment at index $index; '$scope' scope files are not fetchable yet",
                )
            }
            return null
        }

        return IncomingFile(
            name = name,
            scope = scope,
            source = "botActivity",
            attachmentStyle = "file",
            uniqueId = content.uniqueId,
            extension = content.fileType,
            contentUrl = contentUrl,
            raw = attachment,
            downloadUrl = downloadUrl,
            client = client,
            credential = credential,
        )
    }

    private fun coerceContent(
        content: Any?,
        index: Int,
    ): FileDownloadInfo? {
        if (content is FileDownloadInfo) return content
        if (content is Map<*, *>) {
            val narrowed = linkedMapOf<String, Any?>()
            for ((k, v) in content) {
                if (k is String && (v == null || v is String)) {
                    narrowed[k] = v
                }
            }
            return try {
                FileDownloadInfo.modelValidate(narrowed)
            } catch (_: PyValidationException) {
                filesAccessorLogger.debug("skipping file.download.info attachment at index $index; content failed validation")
                null
            } catch (_: IllegalArgumentException) {
                filesAccessorLogger.debug("skipping file.download.info attachment at index $index; content failed validation")
                null
            }
        }
        return null
    }
}
