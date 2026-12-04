// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_inline_image.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.apps.files.AMS_IMAGE_ITEMTYPE
import io.github.kotlinmania.msteams.apps.files.InlineImageNaming
import io.github.kotlinmania.msteams.apps.files.formatFromContentType
import io.github.kotlinmania.msteams.apps.files.formatFromHint
import io.github.kotlinmania.msteams.apps.files.inlineImageId
import io.github.kotlinmania.msteams.apps.files.inlineImageNaming
import io.github.kotlinmania.msteams.apps.files.parseInlineImageHints
import io.github.kotlinmania.msteams.apps.files.sniffImageFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Manual KMP parity suite matching test_inline_image.py (uses Kotlin 10_000 literal unsupported by pinned Python lexer).
class InlineImageTest {
    @Test
    fun sniffRecognizesPngJpegGifAndWebp() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val gif87a = "GIF87a...".encodeToByteArray()
        val gif89a = "GIF89a...".encodeToByteArray()
        val webp = ("RIFF" + "\u0010\u0000\u0000\u0000" + "WEBPdata").encodeToByteArray()

        assertEquals("png", sniffImageFormat(png))
        assertEquals("jpeg", sniffImageFormat(jpeg))
        assertEquals("gif", sniffImageFormat(gif87a))
        assertEquals("gif", sniffImageFormat(gif89a))
        assertEquals("webp", sniffImageFormat(webp))
    }

    @Test
    fun sniffDoesNotTreatNonWebpRiffOrTruncatedBytesAsMatch() {
        val riffWave = ("RIFF" + "\u0010\u0000\u0000\u0000" + "WAVEfmt ").encodeToByteArray()
        val shortPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val unknown = "hello".encodeToByteArray()

        assertNull(sniffImageFormat(riffWave))
        assertNull(sniffImageFormat(shortPng))
        assertNull(sniffImageFormat(unknown))
        assertNull(sniffImageFormat(ByteArray(0)))
    }

    @Test
    fun formatFromHintAndContentTypeNormalizeSupportedFormats() {
        assertEquals("png", formatFromHint("png"))
        assertEquals("jpeg", formatFromHint(" JPG "))
        assertEquals("jpeg", formatFromHint("JPEG"))
        assertEquals("gif", formatFromHint("Gif"))
        assertEquals("webp", formatFromHint("webp"))
        assertNull(formatFromHint("bmp"))
        assertNull(formatFromHint(""))
        assertNull(formatFromHint(null))

        assertEquals("png", formatFromContentType("image/png"))
        assertEquals("jpeg", formatFromContentType("Image/JPG; charset=utf-8"))
        assertEquals("jpeg", formatFromContentType("image/jpeg"))
        assertEquals("gif", formatFromContentType("image/gif"))
        assertEquals("webp", formatFromContentType("image/webp"))
        assertNull(formatFromContentType("application/octet-stream"))
        assertNull(formatFromContentType(null))
    }

    @Test
    fun inlineImageNamingProducesExpectedNamesAndExtensions() {
        assertEquals(
            InlineImageNaming(name = "photo.png", extension = "png", contentType = "image/png"),
            inlineImageNaming("photo", "png"),
        )
        assertEquals(
            InlineImageNaming(name = "photo.jpg", extension = "jpg", contentType = "image/jpeg"),
            inlineImageNaming("photo", "jpeg"),
        )
        assertEquals(
            InlineImageNaming(name = "photo.gif", extension = "gif", contentType = "image/gif"),
            inlineImageNaming("photo", "gif"),
        )
        assertEquals(
            InlineImageNaming(name = "photo.webp", extension = "webp", contentType = "image/webp"),
            inlineImageNaming("photo", "webp"),
        )
        assertEquals(
            InlineImageNaming(name = "photo", extension = null, contentType = "application/octet-stream"),
            inlineImageNaming("photo", null),
        )
    }

    @Test
    fun inlineImageIdExtractsPathOnlyAndRejectsUnsafePaths() {
        assertEquals(
            "0-eus-d1-abc123",
            inlineImageId("https://smba.trafficmanager.net/amer/v3/attachments/0-eus-d1-abc123/views/original"),
        )
        assertEquals(
            "img_1.2-a",
            inlineImageId("https://smba.trafficmanager.net/amer/V3/Attachments/img_1.2-a/Views/Original?foo=bar#frag"),
        )
        assertNull(inlineImageId("https://smba.trafficmanager.net/amer/v3/attachments/../secret/views/original"))
        assertNull(inlineImageId("https://smba.trafficmanager.net/amer/v3/attachments/sub/id/views/original"))
        assertNull(inlineImageId("https://example.com/other?next=/v3/attachments/abc/views/original"))
        assertNull(inlineImageId("https://example.com/other#/v3/attachments/abc/views/original"))
    }

    @Test
    fun parseInlineImageHintsHandlesQuotesOrderingCaseAndEdgeCases() {
        val html =
            """
            <p>hello</p>
            <img itemtype="$AMS_IMAGE_ITEMTYPE" itemid="img-1" itemscope="png" alt="ignored itemscope='gif'">
            <IMG ITEMID='img-2' ITEMSCOPE='jpeg' ITEMTYPE='$AMS_IMAGE_ITEMTYPE' title="1 > 0">
            <img itemtype="$AMS_IMAGE_ITEMTYPE" itemid="img-3" itemscope="img&amp;1">
            <img itemtype="http://example.com/Other" itemid="ignored-1" itemscope="png">
            <img itemtype=$AMS_IMAGE_ITEMTYPE itemid=unquoted itemscope=png>
            """.trimIndent()
        val parsed = parseInlineImageHints(html)
        assertEquals(
            mapOf(
                "img-1" to "png",
                "img-2" to "jpeg",
                "img-3" to "img&amp;1",
            ),
            parsed,
        )

        val longTag = "<img itemtype=\"$AMS_IMAGE_ITEMTYPE\" " + "x".repeat(10_000) + " itemid=\"big\" itemscope=\"webp\">"
        assertEquals(mapOf("big" to "webp"), parseInlineImageHints(longTag))

        val unbalanced = "<".repeat(10_000) + "<img itemtype=\"$AMS_IMAGE_ITEMTYPE\" itemid=\"ok\" itemscope=\"gif\">"
        assertEquals(mapOf("ok" to "gif"), parseInlineImageHints(unbalanced))
    }
}
