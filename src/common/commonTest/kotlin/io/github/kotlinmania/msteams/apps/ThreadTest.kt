package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.apps.utils.toThreadedConversationId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ThreadTest {
    @Test
    fun basicChannelAndMessageId() {
        assertEquals(
            "19:abc@thread.tacv2;messageid=1234567890",
            toThreadedConversationId("19:abc@thread.tacv2", "1234567890"),
        )
    }

    @Test
    fun replacesExistingMessageId() {
        assertEquals(
            "19:abc@thread.tacv2;messageid=222",
            toThreadedConversationId("19:abc@thread.tacv2;messageid=111", "222"),
        )
    }

    @Test
    fun stripsTrailingSemicolonParameters() {
        assertEquals(
            "19:thread@thread.tacv2;messageid=42",
            toThreadedConversationId("19:thread@thread.tacv2;messageid=100;extra=1", "42"),
        )
    }

    @Test
    fun preservesSingleDigitNonZeroMessageId() {
        assertEquals(
            "19:chan@thread.tacv2;messageid=1",
            toThreadedConversationId("19:chan@thread.tacv2", "1"),
        )
    }

    @Test
    fun emptyConversationIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            toThreadedConversationId("", "123")
        }
    }

    @Test
    fun emptyMessageIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            toThreadedConversationId("19:abc@thread.tacv2", "")
        }
    }

    @Test
    fun zeroMessageIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            toThreadedConversationId("19:abc@thread.tacv2", "0")
        }
    }

    @Test
    fun nonNumericMessageIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            toThreadedConversationId("19:abc@thread.tacv2", "abc123")
        }
    }

    @Test
    fun negativeOrWhitespaceMessageIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            toThreadedConversationId("19:abc@thread.tacv2", "-5")
        }
        assertFailsWith<IllegalArgumentException> {
            toThreadedConversationId("19:abc@thread.tacv2", " 123")
        }
    }
}
