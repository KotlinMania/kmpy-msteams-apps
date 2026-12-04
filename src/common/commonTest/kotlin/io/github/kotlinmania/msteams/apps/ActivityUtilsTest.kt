// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_activity_utils.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.ConversationAccount
import io.github.kotlinmania.msteams.api.models.channeldata.ChannelData
import io.github.kotlinmania.msteams.api.models.channeldata.TenantInfo
import io.github.kotlinmania.msteams.apps.utils.extractTenantId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Manual KMP parity suite matching test_activity_utils.py (conftest fixtures / mock object syntax do not lower verbatim).
class ActivityUtilsTest {
    private fun makeActivity(
        conversationTenantId: String? = null,
        channelDataTenantId: String? = null,
    ): Activity =
        Activity(
            from = Account(id = "user-1", name = "User"),
            conversation = ConversationAccount(id = "conv-1", tenantId = conversationTenantId),
            id = "act-1",
            recipient = Account(id = "bot-1", name = "Bot"),
            type = "message",
            channelData =
                channelDataTenantId?.let { tid ->
                    ChannelData(tenant = TenantInfo(id = tid))
                },
        )

    @Test
    fun extractsTenantIdFromConversation() {
        val activity = makeActivity(conversationTenantId = "tenant-from-conversation")
        assertEquals("tenant-from-conversation", extractTenantId(activity))
    }

    @Test
    fun fallsBackToChannelDataTenantId() {
        val activity = makeActivity(conversationTenantId = null, channelDataTenantId = "tenant-from-channel-data")
        assertEquals("tenant-from-channel-data", extractTenantId(activity))
    }

    @Test
    fun fallsBackWhenConversationTenantIdIsEmpty() {
        val activity = makeActivity(conversationTenantId = "", channelDataTenantId = "tenant-fallback")
        assertEquals("tenant-fallback", extractTenantId(activity))
    }

    @Test
    fun prefersConversationTenantIdOverChannelDataTenantId() {
        val activity =
            makeActivity(
                conversationTenantId = "tenant-conv",
                channelDataTenantId = "tenant-channel-data",
            )
        assertEquals("tenant-conv", extractTenantId(activity))
    }

    @Test
    fun returnsNullWhenTenantIdIsAbsent() {
        val activity = makeActivity(conversationTenantId = null, channelDataTenantId = null)
        assertNull(extractTenantId(activity))
    }
}
