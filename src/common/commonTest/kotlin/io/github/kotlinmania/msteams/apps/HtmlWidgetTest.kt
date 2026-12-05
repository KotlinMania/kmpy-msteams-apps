// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_html_widget.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyDynamicAttrs
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyWarnings
import io.github.kotlinmania.msteams.api.models.htmlwidget.HtmlWidgetPayload
import io.github.kotlinmania.msteams.api.models.htmlwidget.HtmlWidgetPermissions
import io.github.kotlinmania.msteams.api.models.htmlwidget.HtmlWidgetSecurityPolicy
import io.github.kotlinmania.msteams.api.models.htmlwidget.McpUiTextContent
import io.github.kotlinmania.msteams.apps.utils.DEFAULT_SECURITY_POLICY
import io.github.kotlinmania.msteams.apps.utils.HtmlWidgetMarkdownOptions
import io.github.kotlinmania.msteams.apps.utils.buildHtmlWidgetMarkdown
import io.github.kotlinmania.msteams.apps.utils.buildHtmlWidgetMessage
import io.github.kotlinmania.msteams.apps.utils.extractOrigin
import io.github.kotlinmania.msteams.apps.utils.findTags
import io.github.kotlinmania.msteams.apps.utils.isOriginAllowed
import io.github.kotlinmania.msteams.apps.utils.tryGetWidgetModelContext
import io.github.kotlinmania.msteams.apps.utils.validateHtmlWidgetPayload
import io.github.kotlinmania.msteams.apps.utils.validateSecurityPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeWidgetActivity(
    private val value: Any?,
) : PyDynamicAttrs {
    override fun pyGetAttrOrNull(name: String): Any? =
        if (name == "value") {
            value
        } else {
            null
        }
}

class HtmlWidgetTest {
    private val minimalPayload =
        HtmlWidgetPayload(
            name = "Test Widget",
            html = "<div>Hello</div>",
            domain = "https://example.com",
        )

    private val emptyPolicy =
        HtmlWidgetSecurityPolicy(
            connectDomains = emptyList(),
            resourceDomains = emptyList(),
            frameDomains = emptyList(),
            baseUriDomains = emptyList(),
        )

    private fun parseWidgetJson(markdown: String): Map<String, Any?> {
        val lines = markdown.split("\n")
        val start = lines.indexOf("```html-widget") + 1
        val end = lines.lastIndexOf("```")
        val jsonStr = lines.subList(start, end).joinToString("\n")
        @Suppress("UNCHECKED_CAST")
        return PyJson.loads(jsonStr) as Map<String, Any?>
    }

    @Test
    fun buildHtmlWidgetMarkdownAppliesDefaultAndCustomPolicies() {
        PyWarnings.catchWarnings(record = false) {
            val defaultMd = buildHtmlWidgetMarkdown(minimalPayload)
            assertTrue(defaultMd.startsWith("```html-widget\n"))
            assertTrue(defaultMd.endsWith("\n```"))
            val parsedDefault = parseWidgetJson(defaultMd)
            assertEquals("<div>Hello</div>", parsedDefault["html"])
            @Suppress("UNCHECKED_CAST")
            val defaultPolicy = parsedDefault["securityPolicy"] as Map<String, Any?>
            assertEquals(DEFAULT_SECURITY_POLICY.resourceDomains, defaultPolicy["resourceDomains"])

            val withOptions =
                buildHtmlWidgetMarkdown(
                    minimalPayload,
                    HtmlWidgetMarkdownOptions(before = "Before", after = "After"),
                )
            assertTrue(withOptions.startsWith("Before\n\n```html-widget\n"))
            assertTrue(withOptions.endsWith("\n```\n\nAfter"))

            val emptyOptions =
                buildHtmlWidgetMarkdown(
                    minimalPayload,
                    HtmlWidgetMarkdownOptions(before = "", after = ""),
                )
            assertTrue(emptyOptions.startsWith("```html-widget\n"))
            assertTrue(emptyOptions.endsWith("\n```"))

            val fullPayload =
                HtmlWidgetPayload(
                    name = "Weather Widget",
                    description = "Current weather conditions",
                    html = "<div class=\"weather\">72F</div>",
                    domain = "https://weather.example.com",
                    securityPolicy =
                        HtmlWidgetSecurityPolicy(
                            connectDomains = listOf("https://api.example.com"),
                            resourceDomains = listOf("'self'", "data:"),
                            frameDomains = listOf("https://embed.example.com"),
                            baseUriDomains = emptyList(),
                        ),
                    toolInput = mapOf("location" to "Seattle, WA"),
                    permissions = HtmlWidgetPermissions(clipboardWrite = emptyMap()),
                    mcpUrl = "mcp.example.com",
                    correlationId = "abc.1",
                )
            val parsedFull = parseWidgetJson(buildHtmlWidgetMarkdown(fullPayload))
            assertEquals("widget/mcp-ui", parsedFull["type"])
            assertEquals("Weather Widget", parsedFull["name"])
            assertEquals("mcp.example.com", parsedFull["mcpUrl"])
            assertEquals("abc.1", parsedFull["correlationId"])
            @Suppress("UNCHECKED_CAST")
            val customPolicy = parsedFull["securityPolicy"] as Map<String, Any?>
            assertEquals(listOf("https://api.example.com"), customPolicy["connectDomains"])
            assertEquals(listOf("https://embed.example.com"), customPolicy["frameDomains"])
        }
    }

    @Test
    fun buildHtmlWidgetMarkdownPreservesBackticksAndNewlines() {
        PyWarnings.catchWarnings(record = false) {
            val payload =
                HtmlWidgetPayload(
                    name = "Code Widget",
                    html = "<div>\n  <code>```some code```</code>\n</div>",
                    domain = "https://example.com",
                )
            val result = buildHtmlWidgetMarkdown(payload)
            val jsonLine = result.split("\n")[1]

            @Suppress("UNCHECKED_CAST")
            val parsed = PyJson.loads(jsonLine) as Map<String, Any?>
            assertEquals("<div>\n  <code>```some code```</code>\n</div>", parsed["html"])
        }
    }

    @Test
    fun buildHtmlWidgetMessageProducesExtendedMarkdown() {
        PyWarnings.catchWarnings(record = false) {
            val opts = HtmlWidgetMarkdownOptions(before = "Header:")
            val msg = buildHtmlWidgetMessage(minimalPayload, opts)
            assertEquals("message", msg.type)
            assertEquals("extendedmarkdown", msg.textFormat)
            assertEquals(buildHtmlWidgetMarkdown(minimalPayload, opts), msg.text)
        }
    }

    @Test
    fun validateHtmlWidgetPayloadRejectsInvalidInputs() {
        validateHtmlWidgetPayload(minimalPayload)

        val emptyName = HtmlWidgetPayload(name = "", html = "<div>Hello</div>", domain = "https://example.com")
        assertFailsWith<IllegalArgumentException> { validateHtmlWidgetPayload(emptyName) }

        val blankName = HtmlWidgetPayload(name = "   ", html = "<div>Hello</div>", domain = "https://example.com")
        assertFailsWith<IllegalArgumentException> { validateHtmlWidgetPayload(blankName) }

        val emptyHtml = HtmlWidgetPayload(name = "Widget", html = "", domain = "https://example.com")
        assertFailsWith<IllegalArgumentException> { validateHtmlWidgetPayload(emptyHtml) }

        val httpDomain = HtmlWidgetPayload(name = "Widget", html = "<p>x</p>", domain = "http://example.com")
        assertFailsWith<IllegalArgumentException> { validateHtmlWidgetPayload(httpDomain) }

        val spacedDomain = HtmlWidgetPayload(name = "Widget", html = "<p>x</p>", domain = "https://ex ample.com")
        assertFailsWith<IllegalArgumentException> { validateHtmlWidgetPayload(spacedDomain) }
    }

    @Test
    fun securityPolicyValidationAndOriginHelpersMatchUpstream() {
        PyWarnings.catchWarnings(record = false) {
            assertEquals("https://cdn.example.com", extractOrigin("https://CDN.Example.COM/app.js"))
            assertNull(extractOrigin("/local/app.js"))
            assertNull(extractOrigin("data:image/png;base64,abc"))
            assertEquals("https://cdn.example.com", extractOrigin("//cdn.example.com/lib.js"))

            assertTrue(isOriginAllowed("https://api.example.com", listOf("https://example.com")))
            assertFalse(isOriginAllowed("https://notexample.com", listOf("https://example.com")))
            assertTrue(isOriginAllowed("https://anything.test", listOf("*")))

            val tags = findTags("<script src=\"a.js\"></script><scripting></scripting><SCRIPT defer>", "script")
            assertEquals(listOf("<script src=\"a.js\">", "<SCRIPT defer>"), tags)

            val html =
                """
                <script src="//cdn.example.com/lib.js"></script>
                <iframe src="https://embed.example.com/frame"></iframe>
                <form action="https://submit.example.com/post"></form>
                <base href="https://base.example.com/">
                <script>fetch("https://api.example.com/data");</script>
                """.trimIndent()
            val warnings = validateSecurityPolicy(html, emptyPolicy)
            assertEquals(5, warnings.size)
            assertEquals(
                listOf("resourceDomains", "connectDomains", "frameDomains", "connectDomains", "baseUriDomains"),
                warnings.map { warning -> warning.policyField },
            )

            val allowedWarnings =
                validateSecurityPolicy(
                    html,
                    HtmlWidgetSecurityPolicy(
                        resourceDomains = listOf("https://cdn.example.com"),
                        connectDomains = listOf("https://example.com"),
                        frameDomains = listOf("https://embed.example.com"),
                        baseUriDomains = listOf("https://base.example.com"),
                    ),
                )
            assertEquals(emptyList(), allowedWarnings)
        }
    }

    @Test
    fun tryGetWidgetModelContextParsesRawAndWrappedPayloads() {
        PyWarnings.catchWarnings(record = false) {
            val raw =
                FakeWidgetActivity(
                    mapOf(
                        "method" to "ui/update-model-context",
                        "params" to mapOf("content" to listOf(mapOf("type" to "text", "text" to "hello"))),
                    ),
                )
            val rawParsed = tryGetWidgetModelContext(raw)
            assertNotNull(rawParsed)
            assertEquals("ui/update-model-context", rawParsed.method)
            val first = rawParsed.params.content?.firstOrNull()
            assertTrue(first is McpUiTextContent)
            assertEquals("hello", first.text)

            val wrapped =
                FakeWidgetActivity(
                    mapOf(
                        "type" to "widgetModelContext",
                        "data" to
                            mapOf(
                                "method" to "ui/update-model-context",
                                "params" to mapOf("structuredContent" to mapOf("count" to 5)),
                            ),
                    ),
                )
            val wrappedParsed = tryGetWidgetModelContext(wrapped)
            assertNotNull(wrappedParsed)
            assertEquals(mapOf<String, Any?>("count" to 5), wrappedParsed.params.structuredContent)

            assertNull(tryGetWidgetModelContext(FakeWidgetActivity(null)))
            assertNull(tryGetWidgetModelContext(FakeWidgetActivity("hello")))
            assertNull(tryGetWidgetModelContext(FakeWidgetActivity(42)))
            assertNull(tryGetWidgetModelContext(FakeWidgetActivity(mapOf("method" to "other", "params" to emptyMap<String, Any?>()))))
            assertNull(tryGetWidgetModelContext(FakeWidgetActivity(mapOf("method" to "ui/update-model-context"))))
        }
    }
}
