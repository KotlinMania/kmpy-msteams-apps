package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.apps.files.FileAccessError
import io.github.kotlinmania.msteams.apps.files.FileCredentialError
import io.github.kotlinmania.msteams.apps.files.FileError
import io.github.kotlinmania.msteams.apps.files.FileScopeNotSupportedError
import io.github.kotlinmania.msteams.apps.files.FileUrlExpiredError
import io.github.kotlinmania.msteams.apps.files.InlineImageAccessError
import io.github.kotlinmania.msteams.apps.files.InlineImageTransformationError
import io.github.kotlinmania.msteams.apps.files.accessGuidance
import io.github.kotlinmania.msteams.apps.files.describeActor
import io.github.kotlinmania.msteams.apps.files.inlineAccessGuidance
import io.github.kotlinmania.msteams.apps.files.noCredentialGuidance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FileErrorsTest {
    @Test
    fun fileErrorCarriesMessageAndCause() {
        val rootCause = IllegalStateException("root")
        val error = FileError("download failed", cause = rootCause)
        val asException: Exception = error
        assertEquals("download failed", asException.message)
        assertEquals(rootCause, asException.cause)
    }

    @Test
    fun urlExpiredErrorFormatsReasonsAndSupportsOverride() {
        val firstFetch = FileUrlExpiredError("first_fetch")
        val asFileError: FileError = firstFetch
        assertEquals("first_fetch", firstFetch.reason)
        assertSame(firstFetch, asFileError)
        assertTrue(firstFetch.message.orEmpty().contains("before any bytes were fetched"))

        val repeatRead = FileUrlExpiredError("repeat_read")
        assertEquals("repeat_read", repeatRead.reason)
        assertTrue(repeatRead.message.orEmpty().contains("before a repeat read"))

        val custom = FileUrlExpiredError("first_fetch", message = "custom expiry")
        assertEquals("custom expiry", custom.message)
    }

    @Test
    fun scopeNotSupportedErrorFormatsScope() {
        val err = FileScopeNotSupportedError("channel")
        val asFileError: FileError = err
        assertEquals("channel", err.scope)
        assertSame(err, asFileError)
        assertTrue(err.message.orEmpty().contains("'channel' conversations"))

        val custom = FileScopeNotSupportedError("personal", message = "unsupported scope")
        assertEquals("unsupported scope", custom.message)
    }

    @Test
    fun credentialErrorAndDescribeActorWork() {
        assertEquals("the agentic user", describeActor("agentic_user"))
        assertEquals("the app", describeActor("app"))
        assertFailsWith<AssertionError> {
            describeActor("unknown_actor")
        }

        val err = FileCredentialError(actor = "agentic_user", cause = "missing token")
        assertEquals("agentic_user", err.actor)
        assertEquals("missing token", err.errorCause)
        assertTrue(err.message.orEmpty().contains("the agentic user"))
        assertTrue(err.message.orEmpty().contains("missing token"))

        assertTrue(noCredentialGuidance(null).contains("no identity had been selected"))
        assertTrue(noCredentialGuidance("app").contains("the app"))
    }

    @Test
    fun accessAndInlineImageErrorsPreserveFields() {
        val accessError = FileAccessError(status = 403, actor = "app", details = "forbidden")
        val accessAsBase: FileError = accessError
        assertEquals(403, accessError.status)
        assertEquals("app", accessError.actor)
        assertEquals("forbidden", accessError.details)
        assertSame(accessError, accessAsBase)
        assertTrue(accessError.message.orEmpty().contains("cannot fetch file bytes through Graph"))

        val transformError =
            InlineImageTransformationError(
                status = 422,
                actor = "agentic_user",
                details = "resize failed",
                code = "InvalidImage",
            )
        val transformAsBase: FileError = transformError
        assertEquals(422, transformError.status)
        assertEquals("agentic_user", transformError.actor)
        assertEquals("resize failed", transformError.details)
        assertEquals("InvalidImage", transformError.code)
        assertSame(transformError, transformAsBase)

        val inlineAccessError = InlineImageAccessError(status = 404, actor = "agentic_user", details = "missing")
        val inlineAsBase: FileError = inlineAccessError
        assertEquals(404, inlineAccessError.status)
        assertEquals("agentic_user", inlineAccessError.actor)
        assertEquals("missing", inlineAccessError.details)
        assertSame(inlineAccessError, inlineAsBase)
        assertTrue(inlineAccessError.message.orEmpty().contains("cannot download inline image"))

        assertTrue(accessGuidance(403, "app").isNotEmpty())
        assertTrue(accessGuidance(404, null).contains("the identity used"))
        assertNotEquals(accessGuidance(403, "app"), accessGuidance(404, "app"))
        assertTrue(inlineAccessGuidance(403, "agentic_user").isNotEmpty())
        assertTrue(inlineAccessGuidance(500, null).contains("the identity used"))
    }
}
