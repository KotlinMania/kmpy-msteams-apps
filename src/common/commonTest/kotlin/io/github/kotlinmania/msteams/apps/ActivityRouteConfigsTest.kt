// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_activity_route_configs.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.api.activities.TypingActivity
import io.github.kotlinmania.msteams.api.activities.command.CommandSendActivity
import io.github.kotlinmania.msteams.api.activities.conversation.ConversationChannelData
import io.github.kotlinmania.msteams.api.activities.conversation.ConversationUpdateActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserIdentityCreatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserIdentityCreatedValue
import io.github.kotlinmania.msteams.api.activities.installupdate.InstalledActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInTokenExchangeInvokeActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivity
import io.github.kotlinmania.msteams.api.models.Account
import io.github.kotlinmania.msteams.api.models.ConversationAccount
import io.github.kotlinmania.msteams.api.models.signin.SignInExchangeToken
import io.github.kotlinmania.msteams.apps.routing.ACTIVITY_ROUTES
import io.github.kotlinmania.msteams.apps.routing.conversationUpdateHasEventType
import io.github.kotlinmania.msteams.apps.routing.isAgentLifecycle
import io.github.kotlinmania.msteams.apps.routing.isAgentLifecycleVariant
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_activity_route_configs.py plus route selector coverage.
class ActivityRouteConfigsTest {
    private val sender = Account(id = "user-1", name = "User")
    private val bot = Account(id = "bot-1", name = "Bot")
    private val conv = ConversationAccount(id = "conv-1")

    @Test
    fun conversationEventRoutesIgnoreMissingChannelData() {
        val activity =
            ConversationUpdateActivity(
                from = sender,
                conversation = conv,
                id = "conv-update-1",
                recipient = bot,
                channelData = null,
            )
        val channelCreated = checkNotNull(ACTIVITY_ROUTES["channel_created"])
        assertFalse(channelCreated.selector(activity))
        assertFalse(conversationUpdateHasEventType(activity, "channelCreated"))
    }

    @Test
    fun conversationEventRoutesMatchEventType() {
        val activity =
            ConversationUpdateActivity(
                from = sender,
                conversation = conv,
                id = "conv-update-2",
                recipient = bot,
                channelData = ConversationChannelData(eventType = "channelCreated"),
            )
        val channelCreated = checkNotNull(ACTIVITY_ROUTES["channel_created"])
        val teamRenamed = checkNotNull(ACTIVITY_ROUTES["team_renamed"])
        val conversationUpdate = checkNotNull(ACTIVITY_ROUTES["conversation_update"])

        assertTrue(conversationUpdateHasEventType(activity, "channelCreated"))
        assertTrue(channelCreated.selector(activity))
        assertFalse(teamRenamed.selector(activity))
        assertTrue(conversationUpdate.selector(activity))
    }

    @Test
    fun activityRoutesMatchCoreInvokeCommandInstallTypingAndAgentLifecycle() {
        val message = MessageActivity(from = sender, conversation = conv, id = "m1", recipient = bot, text = "hi")
        val typing = TypingActivity(from = sender, conversation = conv, id = "t1", recipient = bot)
        val command = CommandSendActivity(from = sender, conversation = conv, id = "c1", recipient = bot, name = "run")
        val installed = InstalledActivity(from = sender, conversation = conv, id = "i1", recipient = bot)
        val tokenExchange =
            SignInTokenExchangeInvokeActivity(
                from = sender,
                conversation = conv,
                id = "s1",
                recipient = bot,
                value = SignInExchangeToken(id = "ex-1", connectionName = "graph"),
            )
        val agentCreated =
            AgenticUserIdentityCreatedActivity(
                from = sender,
                conversation = conv,
                id = "a1",
                recipient = bot,
                value = AgenticUserIdentityCreatedValue(),
            )

        assertTrue(checkNotNull(ACTIVITY_ROUTES["message"]).selector(message))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["typing"]).selector(typing))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["command"]).selector(command))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["install.add"]).selector(installed))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["signin.token-exchange"]).selector(tokenExchange))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["signin.token-exchange"]).isInvoke)
        assertTrue(checkNotNull(ACTIVITY_ROUTES["invoke"]).selector(tokenExchange))
        assertTrue(isAgentLifecycle(agentCreated))
        assertTrue(isAgentLifecycleVariant(agentCreated, "AgenticUserIdentityCreated"))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["agentic_user_identity_created"]).selector(agentCreated))
        assertTrue(checkNotNull(ACTIVITY_ROUTES["activity"]).selector(message))
    }
}
