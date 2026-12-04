// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_socket_mode_envelope.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.apps.socketmode.EnvelopeError
import io.github.kotlinmania.msteams.apps.socketmode.SOCKET_MODE_PROTOCOL_VERSION
import io.github.kotlinmania.msteams.apps.socketmode.SocketActivityEnvelope
import io.github.kotlinmania.msteams.apps.socketmode.SocketReadyFrame
import io.github.kotlinmania.msteams.apps.socketmode.buildReplyFrame
import io.github.kotlinmania.msteams.apps.socketmode.isInvokeEnvelope
import io.github.kotlinmania.msteams.apps.socketmode.parseEnvelope
import io.github.kotlinmania.msteams.apps.socketmode.parseReadyFrame
import io.github.kotlinmania.msteams.apps.socketmode.readEnvelopeActivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_socket_mode_envelope.py.
class SocketModeEnvelopeTest {
    @Test
    fun envelopeAcceptsPascalCaseAndValidatesActivityShape() {
        val raw =
            mapOf(
                "ProtocolVersion" to 1,
                "EnvelopeId" to "env-123",
                "Type" to "message",
                "AckRequired" to true,
                "BotKey" to "wire-bot",
                "Headers" to mapOf("x-test" to "1"),
                "Payload" to mapOf("type" to "message", "text" to "hello"),
                "FutureField" to "kept",
            )
        val envelope = parseEnvelope(raw)
        assertEquals(1, envelope.protocolVersion)
        assertEquals("env-123", envelope.envelopeId)
        assertEquals("message", envelope.type)
        assertEquals(true, envelope.ackRequired)
        assertEquals("wire-bot", envelope.botKey)
        assertEquals("kept", envelope.modelExtra["FutureField"])

        val activity = readEnvelopeActivity(envelope)
        assertEquals(mapOf("type" to "message", "text" to "hello"), activity)
        assertFalse(isInvokeEnvelope(envelope))
    }

    @Test
    fun malformedCorrelationFieldIsRejectedRatherThanSilentlyDropped() {
        assertFailsWith<EnvelopeError> {
            parseEnvelope(mapOf("envelope_id" to 123))
        }
        assertFailsWith<EnvelopeError> {
            parseEnvelope("not-a-map")
        }
    }

    @Test
    fun malformedPayloadDoesNotRejectTheEnvelopeAndFallsBackToActivity() {
        val raw =
            mapOf(
                "envelopeId" to "env-fallback",
                "payload" to mapOf("missingType" to 1),
                "activity" to mapOf("type" to "message", "id" to "a1"),
            )
        val envelope = parseEnvelope(raw)
        assertEquals(mapOf("type" to "message", "id" to "a1"), readEnvelopeActivity(envelope))
    }

    @Test
    fun invokeClassificationFallsBackToActivityTypeAndIgnoresAckRequired() {
        val fromActivity =
            parseEnvelope(
                mapOf(
                    "envelope_id" to "env-inv-1",
                    "ack_required" to true,
                    "payload" to mapOf("type" to "invoke", "name" to "adaptiveCard/action"),
                ),
            )
        assertTrue(isInvokeEnvelope(fromActivity))

        val explicitEnvelopeType =
            parseEnvelope(
                mapOf(
                    "envelope_id" to "env-inv-2",
                    "type" to "Invoke",
                    "ack_required" to true,
                    "payload" to mapOf("type" to "message"),
                ),
            )
        assertTrue(isInvokeEnvelope(explicitEnvelopeType))
    }

    @Test
    fun activityIsNullWhenNeitherFieldIsActivityShaped() {
        val envelope =
            parseEnvelope(
                mapOf(
                    "payload" to "not-an-object",
                    "activity" to listOf(1, 2, 3),
                ),
            )
        assertNull(readEnvelopeActivity(envelope))
    }

    @Test
    fun deliveryMetadataAndPascalCaseOrCamelCaseAreParsedFromTheWire() {
        for (pascal in listOf(false, true)) {
            val raw =
                if (pascal) {
                    mapOf(
                        "EnvelopeId" to "env-meta",
                        "DeadlineMs" to 4500,
                        "Cv" to "cv-1.2.3",
                    )
                } else {
                    mapOf(
                        "envelopeId" to "env-meta",
                        "deadlineMs" to 4500,
                        "cv" to "cv-1.2.3",
                    )
                }
            val envelope = parseEnvelope(raw)
            assertEquals("env-meta", envelope.envelopeId)
            assertEquals(4500, envelope.deadlineMs)
            assertEquals("cv-1.2.3", envelope.cv)
        }
    }

    @Test
    fun fractionalDeadlineIsRejected() {
        assertFailsWith<EnvelopeError> {
            parseEnvelope(mapOf("deadline_ms" to 12.5))
        }
    }

    @Test
    fun malformedDeliveryMetadataInUnusedFieldsDoesNotRejectEnvelope() {
        val envelope =
            parseEnvelope(
                mapOf(
                    "envelope_id" to "env-ok",
                    "headers" to listOf("unexpected-shape"),
                ),
            )
        assertEquals("env-ok", envelope.envelopeId)
    }

    @Test
    fun replyFrameIsVersionedDefaultsToBodyless200UsesConfiguredBotAndOmitsUnsetFields() {
        val envelope =
            SocketActivityEnvelope(
                envelopeId = "env-reply-1",
                botKey = "wire-bot",
            )
        val defaultReply = buildReplyFrame(envelope, botKey = "configured-bot")
        assertEquals(200, defaultReply.status)
        assertEquals(SOCKET_MODE_PROTOCOL_VERSION, defaultReply.protocolVersion)
        assertEquals("env-reply-1", defaultReply.envelopeId)
        assertEquals("configured-bot", defaultReply.botKey)
        assertNull(defaultReply.body)
        assertNotNull(defaultReply.ts)
        assertNotNull(defaultReply.recvAt)

        val omitted = defaultReply.modelDump(byAlias = true, excludeNone = true)
        assertFalse("body" in omitted)
        assertEquals("env-reply-1", omitted["envelopeId"])
        assertEquals("configured-bot", omitted["botKey"])
        assertEquals(SOCKET_MODE_PROTOCOL_VERSION, omitted["protocolVersion"])

        val explicitReply =
            buildReplyFrame(
                envelope,
                botKey = "configured-bot",
                status = 202,
                body = mapOf("ok" to true),
                receivedAt = 123456,
            )
        assertEquals(202, explicitReply.status)
        assertEquals(123456, explicitReply.recvAt)
        assertEquals(mapOf("ok" to true), explicitReply.body)
    }

    @Test
    fun parseReadyFrameAcceptsCamelPascalAndYieldsEmptyOnMalformed() {
        assertEquals(
            SocketReadyFrame(botKey = "bot-1", connectionId = "conn-1"),
            parseReadyFrame(mapOf("BotKey" to "bot-1", "ConnectionId" to "conn-1")),
        )
        assertEquals(
            SocketReadyFrame(),
            parseReadyFrame("malformed"),
        )
    }
}
