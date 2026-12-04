// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_socket_mode_signalr.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.apps.socketmode.RECORD_SEPARATOR
import io.github.kotlinmania.msteams.apps.socketmode.SignalRInvocation
import io.github.kotlinmania.msteams.apps.socketmode.SignalRProtocolError
import io.github.kotlinmania.msteams.apps.socketmode.encodeHubMessage
import io.github.kotlinmania.msteams.apps.socketmode.parseHubMessages
import io.github.kotlinmania.msteams.apps.socketmode.parseInvocation
import io.github.kotlinmania.msteams.apps.socketmode.serializeCompletion
import io.github.kotlinmania.msteams.apps.socketmode.serializeCompletionError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_socket_mode_signalr.py (skipping Python ast.parse check on .py source).
class SocketModeSignalRTest {
    @Test
    fun incompleteChunkFailsClosed() {
        assertFailsWith<SignalRProtocolError> {
            parseHubMessages("{\"type\":6}")
        }
    }

    @Test
    fun multipleFramesInOneChunkAreAllParsed() {
        val chunk =
            encodeHubMessage(mapOf("type" to 6)) +
                encodeHubMessage(mapOf("type" to 1, "target" to "Activity", "arguments" to listOf("x")))
        val frames = parseHubMessages(chunk)
        assertEquals(2, frames.size)
        val first = frames[0] as Map<*, *>
        val second = frames[1] as Map<*, *>
        assertEquals(6L, first["type"])
        assertEquals("Activity", second["target"])
        val parsed = parseInvocation(second)
        assertEquals(
            SignalRInvocation(target = "Activity", arguments = listOf("x"), invocationId = null),
            parsed,
        )
    }

    @Test
    fun invalidHubJsonFailsClosed() {
        assertFailsWith<SignalRProtocolError> {
            parseHubMessages("{not json$RECORD_SEPARATOR")
        }
    }

    @Test
    fun malformedInvocationFailsClosed() {
        assertFailsWith<SignalRProtocolError> {
            parseInvocation(mapOf("type" to 1, "target" to 123, "arguments" to listOf<Any?>()))
        }
        assertFailsWith<SignalRProtocolError> {
            parseInvocation(mapOf("type" to 1, "target" to "Activity", "arguments" to "not-a-list"))
        }
    }

    @Test
    fun invocationIdIsOptional() {
        val withoutId =
            parseInvocation(
                mapOf(
                    "type" to 1,
                    "target" to "SocketReady",
                    "arguments" to listOf(mapOf("connectionId" to "c1")),
                ),
            )
        assertEquals(
            SignalRInvocation(
                target = "SocketReady",
                arguments = listOf(mapOf("connectionId" to "c1")),
                invocationId = null,
            ),
            withoutId,
        )

        val withId =
            parseInvocation(
                mapOf(
                    "type" to 1,
                    "target" to "Activity",
                    "arguments" to listOf(mapOf("id" to "e1")),
                    "invocationId" to "inv-1",
                ),
            )
        assertEquals("inv-1", withId?.invocationId)
    }

    @Test
    fun nonStringInvocationIdFailsClosed() {
        assertFailsWith<SignalRProtocolError> {
            parseInvocation(
                mapOf(
                    "type" to 1,
                    "target" to "Activity",
                    "arguments" to listOf<Any?>(),
                    "invocationId" to 42,
                ),
            )
        }
    }

    @Test
    fun completionWrapsResultAndTerminatesTheFrame() {
        val wire = serializeCompletion("inv-7", mapOf("status" to 200))
        assertTrue(wire.endsWith(RECORD_SEPARATOR))
        val decoded = parseHubMessages(wire).single() as Map<*, *>
        assertEquals(3L, decoded["type"])
        assertEquals("inv-7", decoded["invocationId"])
        assertEquals(mapOf("status" to 200L), decoded["result"])
    }

    @Test
    fun completionWithoutResultOmitsTheKeyAndCompletionErrorEncodesError() {
        val wire = serializeCompletion("inv-8", null)
        assertTrue(wire.endsWith(RECORD_SEPARATOR))
        assertFalse("\"result\"" in wire)
        val decoded = parseHubMessages(wire).single() as Map<*, *>
        assertEquals(3L, decoded["type"])
        assertEquals("inv-8", decoded["invocationId"])
        assertFalse("result" in decoded)

        val errWire = serializeCompletionError("inv-9", "boom")
        assertTrue(errWire.endsWith(RECORD_SEPARATOR))
        val errDecoded = parseHubMessages(errWire).single() as Map<*, *>
        assertEquals(3L, errDecoded["type"])
        assertEquals("inv-9", errDecoded["invocationId"])
        assertEquals("boom", errDecoded["error"])
    }

    @Test
    fun unusedFrameTypesAreIgnoredRatherThanFatal() {
        assertNull(parseInvocation(mapOf("type" to 6)))
        assertNull(parseInvocation(mapOf("type" to 7, "error" to "close")))
        assertNull(parseInvocation("not-a-map"))
    }
}
