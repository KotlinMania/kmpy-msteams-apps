// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_graph_share.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyBase64
import io.github.kotlinmania.msteams.apps.files.buildDriveItemContentUrl
import io.github.kotlinmania.msteams.apps.files.encodeSharingUrl
import io.github.kotlinmania.msteams.apps.files.isSafeGraphRoot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_graph_share.py.
class GraphShareTest {
    private fun decodeSharingToken(encoded: String): String {
        assertTrue(encoded.startsWith("u!"))
        val token = encoded.removePrefix("u!")
        assertFalse(token.endsWith("="))
        assertFalse('+' in token)
        assertFalse('/' in token)
        val remainder = token.length % 4
        val padded = if (remainder == 0) token else token + "=".repeat(4 - remainder)
        return PyBase64.urlsafeB64Decode(padded.encodeToByteArray()).decodeToString()
    }

    @Test
    fun encodeSharingUrlMatchesOneDriveSpecAndRoundTrips() {
        val urls =
            listOf(
                "https://contoso.sharepoint.com/personal/alex_contoso_com/Documents/spec.pdf",
                "https://contoso.sharepoint.com/a",
                "https://contoso.sharepoint.com/ab",
                "https://contoso.sharepoint.com/abc",
                "https://contoso.sharepoint.com/sites/eng/Shared%20Documents/Q1?web=1&e=xyz",
                "https://contoso.sharepoint.com/sites/café/résumé.docx",
            )
        for (url in urls) {
            val encoded = encodeSharingUrl(url)
            assertEquals(url, decodeSharingToken(encoded))
        }
    }

    @Test
    fun buildDriveItemContentUrlUsesDefaultOrSafeCustomRoot() {
        val sharingUrl = "https://contoso.sharepoint.com/:b:/r/sites/eng/Shared/doc.pdf"
        val encoded = encodeSharingUrl(sharingUrl)

        assertEquals(
            "https://graph.microsoft.com/v1.0/shares/$encoded/driveItem/content",
            buildDriveItemContentUrl(sharingUrl),
        )
        assertEquals(
            "https://graph.microsoft.us/v1.0/shares/$encoded/driveItem/content",
            buildDriveItemContentUrl(sharingUrl, baseUrlRoot = "https://graph.microsoft.us///"),
        )
        assertEquals(
            "http://localhost:8080/v1.0/shares/$encoded/driveItem/content",
            buildDriveItemContentUrl(sharingUrl, baseUrlRoot = "http://localhost:8080/"),
        )
    }

    @Test
    fun buildDriveItemContentUrlRejectsCleartextRemoteRoot() {
        val error =
            assertFailsWith<IllegalArgumentException> {
                buildDriveItemContentUrl(
                    "https://contoso.sharepoint.com/doc.pdf",
                    baseUrlRoot = "http://graph.microsoft.com",
                )
            }
        assertTrue("https" in checkNotNull(error.message))
    }

    @Test
    fun isSafeGraphRootAcceptsHttpsAndLoopbackHttpOnly() {
        assertTrue(isSafeGraphRoot("https://graph.microsoft.com"))
        assertTrue(isSafeGraphRoot("HTTPS://GRAPH.MICROSOFT.US:443"))
        assertTrue(isSafeGraphRoot("http://localhost"))
        assertTrue(isSafeGraphRoot("http://localhost:5000"))
        assertTrue(isSafeGraphRoot("http://127.0.0.1:9000"))
        assertTrue(isSafeGraphRoot("http://[::1]:8080"))

        assertFalse(isSafeGraphRoot("http://graph.microsoft.com"))
        assertFalse(isSafeGraphRoot("http://example.com/v1.0"))
        assertFalse(isSafeGraphRoot("ftp://graph.microsoft.com"))
        assertFalse(isSafeGraphRoot("not-a-url"))
        assertFalse(isSafeGraphRoot(""))
    }
}
