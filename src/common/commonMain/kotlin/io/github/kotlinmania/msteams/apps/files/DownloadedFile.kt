// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/files/downloaded_file.py
package io.github.kotlinmania.msteams.apps.files

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.pyBytesDecode

/**
 * Buffered, point-in-time snapshot of a downloaded file's bytes.
 */
data class DownloadedFile(
    val bytes: ByteArray,
    val contentType: String,
    val filename: String,
    val sourceUrl: String,
) {
    /**
     * Decode bytes as UTF-8 (or a provided encoding) using lossy replacement.
     */
    fun text(encoding: String = "utf-8"): String =
        pyBytesDecode(bytes, encoding = encoding, errors = "replace")

    /**
     * Write the buffered bytes using the provided writer callback.
     */
    suspend fun saveAs(
        path: String,
        writer: suspend (String, ByteArray) -> Unit,
    ) {
        writer(path, bytes)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DownloadedFile) return false
        return bytes.contentEquals(other.bytes) &&
            contentType == other.contentType &&
            filename == other.filename &&
            sourceUrl == other.sourceUrl
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + filename.hashCode()
        result = 31 * result + sourceUrl.hashCode()
        return result
    }
}
