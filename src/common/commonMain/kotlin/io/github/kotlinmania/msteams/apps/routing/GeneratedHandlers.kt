// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/routing/generated_handlers.py
package io.github.kotlinmania.msteams.apps.routing

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.msteams.api.activities.InvokeActivity
import io.github.kotlinmania.msteams.api.activities.TypingActivity
import io.github.kotlinmania.msteams.api.activities.command.CommandResultActivity
import io.github.kotlinmania.msteams.api.activities.command.CommandSendActivity
import io.github.kotlinmania.msteams.api.activities.conversation.ConversationUpdateActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingEndEventActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingParticipantJoinEventActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingParticipantLeaveEventActivity
import io.github.kotlinmania.msteams.api.activities.event.MeetingStartEventActivity
import io.github.kotlinmania.msteams.api.activities.event.ReadReceiptEventActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgentLifecycleEventActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserDeletedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserDisabledActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserEnabledActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserIdentityCreatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserIdentityUpdatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserManagerUpdatedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserUndeletedActivity
import io.github.kotlinmania.msteams.api.activities.event.agentlifecycle.AgenticUserWorkloadOnboardingUpdatedActivity
import io.github.kotlinmania.msteams.api.activities.installupdate.InstalledActivity
import io.github.kotlinmania.msteams.api.activities.installupdate.UninstalledActivity
import io.github.kotlinmania.msteams.api.activities.invoke.ExecuteActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.FileConsentInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.HandoffActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.SearchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.SuggestedActionSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.adaptivecard.AdaptiveCardInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.config.ConfigFetchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.config.ConfigSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.htmlwidget.HtmlWidgetCallToolInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.message.MessageFetchTaskInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.message.MessageSubmitActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionAnonQueryLinkInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionCardButtonClickedInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionFetchTaskInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionQueryInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionQueryLinkInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionQuerySettingUrlInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionSelectItemInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionSettingInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.messageextension.MessageExtensionSubmitActionInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInFailureInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInTokenExchangeInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.signin.SignInVerifyStateInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.tab.TabFetchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.tab.TabSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageDeleteActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageReactionActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageUpdateActivity
import io.github.kotlinmania.msteams.api.models.Activity

/**
 * Mixin interface providing typed activity handler registration methods for all routes in
 * [ACTIVITY_ROUTES].
 */
@Suppress("TooManyFunctions", "UNCHECKED_CAST")
interface GeneratedActivityHandlerMixin {
    val router: ActivityRouter

    private fun <T : Activity> registerRoute(
        routeKey: String,
        handler: suspend (ActivityContext<T>) -> Any?,
    ): suspend (ActivityContext<T>) -> Any? {
        val config = ACTIVITY_ROUTES.getValue(routeKey)
        router.addHandler(config.selector) { ctx ->
            handler(ctx as ActivityContext<T>)
        }
        return handler
    }

    fun onMessage(handler: BasicHandler<MessageActivity>): BasicHandler<MessageActivity> =
        registerRoute("message", handler)

    fun onMessageDelete(handler: BasicHandler<MessageDeleteActivity>): BasicHandler<MessageDeleteActivity> =
        registerRoute("message_delete", handler)

    fun onSoftDeleteMessage(handler: BasicHandler<MessageDeleteActivity>): BasicHandler<MessageDeleteActivity> =
        registerRoute("soft_delete_message", handler)

    fun onMessageReaction(handler: BasicHandler<MessageReactionActivity>): BasicHandler<MessageReactionActivity> =
        registerRoute("message_reaction", handler)

    fun onMessageUpdate(handler: BasicHandler<MessageUpdateActivity>): BasicHandler<MessageUpdateActivity> =
        registerRoute("message_update", handler)

    fun onUndeleteMessage(handler: BasicHandler<MessageUpdateActivity>): BasicHandler<MessageUpdateActivity> =
        registerRoute("undelete_message", handler)

    fun onEditMessage(handler: BasicHandler<MessageUpdateActivity>): BasicHandler<MessageUpdateActivity> =
        registerRoute("edit_message", handler)

    fun onCommand(handler: BasicHandler<CommandSendActivity>): BasicHandler<CommandSendActivity> =
        registerRoute("command", handler)

    fun onCommandResult(handler: BasicHandler<CommandResultActivity>): BasicHandler<CommandResultActivity> =
        registerRoute("command_result", handler)

    fun onConversationUpdate(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("conversation_update", handler)

    fun onChannelCreated(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("channel_created", handler)

    fun onChannelDeleted(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("channel_deleted", handler)

    fun onChannelRenamed(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("channel_renamed", handler)

    fun onChannelRestored(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("channel_restored", handler)

    fun onTeamArchived(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("team_archived", handler)

    fun onTeamDeleted(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("team_deleted", handler)

    fun onTeamHardDeleted(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("team_hard_deleted", handler)

    fun onTeamRenamed(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("team_renamed", handler)

    fun onTeamRestored(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("team_restored", handler)

    fun onTeamUnarchived(handler: BasicHandler<ConversationUpdateActivity>): BasicHandler<ConversationUpdateActivity> =
        registerRoute("team_unarchived", handler)

    fun onEvent(handler: BasicHandler<Activity>): BasicHandler<Activity> =
        registerRoute("event", handler)

    fun onReadReceipt(handler: BasicHandler<ReadReceiptEventActivity>): BasicHandler<ReadReceiptEventActivity> =
        registerRoute("read_receipt", handler)

    fun onMeetingStart(handler: BasicHandler<MeetingStartEventActivity>): BasicHandler<MeetingStartEventActivity> =
        registerRoute("meeting_start", handler)

    fun onMeetingEnd(handler: BasicHandler<MeetingEndEventActivity>): BasicHandler<MeetingEndEventActivity> =
        registerRoute("meeting_end", handler)

    fun onMeetingParticipantJoin(
        handler: BasicHandler<MeetingParticipantJoinEventActivity>,
    ): BasicHandler<MeetingParticipantJoinEventActivity> = registerRoute("meeting_participant_join", handler)

    fun onMeetingParticipantLeave(
        handler: BasicHandler<MeetingParticipantLeaveEventActivity>,
    ): BasicHandler<MeetingParticipantLeaveEventActivity> = registerRoute("meeting_participant_leave", handler)

    fun onAgentLifecycle(
        handler: BasicHandler<AgentLifecycleEventActivity>,
    ): BasicHandler<AgentLifecycleEventActivity> = registerRoute("agent_lifecycle", handler)

    fun onAgenticUserIdentityCreated(
        handler: BasicHandler<AgenticUserIdentityCreatedActivity>,
    ): BasicHandler<AgenticUserIdentityCreatedActivity> = registerRoute("agentic_user_identity_created", handler)

    fun onAgenticUserIdentityUpdated(
        handler: BasicHandler<AgenticUserIdentityUpdatedActivity>,
    ): BasicHandler<AgenticUserIdentityUpdatedActivity> = registerRoute("agentic_user_identity_updated", handler)

    fun onAgenticUserManagerUpdated(
        handler: BasicHandler<AgenticUserManagerUpdatedActivity>,
    ): BasicHandler<AgenticUserManagerUpdatedActivity> = registerRoute("agentic_user_manager_updated", handler)

    fun onAgenticUserEnabled(
        handler: BasicHandler<AgenticUserEnabledActivity>,
    ): BasicHandler<AgenticUserEnabledActivity> = registerRoute("agentic_user_enabled", handler)

    fun onAgenticUserDisabled(
        handler: BasicHandler<AgenticUserDisabledActivity>,
    ): BasicHandler<AgenticUserDisabledActivity> = registerRoute("agentic_user_disabled", handler)

    fun onAgenticUserDeleted(
        handler: BasicHandler<AgenticUserDeletedActivity>,
    ): BasicHandler<AgenticUserDeletedActivity> = registerRoute("agentic_user_deleted", handler)

    fun onAgenticUserUndeleted(
        handler: BasicHandler<AgenticUserUndeletedActivity>,
    ): BasicHandler<AgenticUserUndeletedActivity> = registerRoute("agentic_user_undeleted", handler)

    fun onAgenticUserWorkloadOnboardingUpdated(
        handler: BasicHandler<AgenticUserWorkloadOnboardingUpdatedActivity>,
    ): BasicHandler<AgenticUserWorkloadOnboardingUpdatedActivity> =
        registerRoute("agentic_user_workload_onboarding_updated", handler)

    fun onConfigOpen(handler: BasicHandler<ConfigFetchInvokeActivity>): BasicHandler<ConfigFetchInvokeActivity> =
        registerRoute("config.open", handler)

    fun onConfigSubmit(handler: BasicHandler<ConfigSubmitInvokeActivity>): BasicHandler<ConfigSubmitInvokeActivity> =
        registerRoute("config.submit", handler)

    fun onFileConsent(handler: BasicHandler<FileConsentInvokeActivity>): BasicHandler<FileConsentInvokeActivity> =
        registerRoute("file.consent", handler)

    fun onMessageExecute(handler: BasicHandler<ExecuteActionInvokeActivity>): BasicHandler<ExecuteActionInvokeActivity> =
        registerRoute("message.execute", handler)

    fun onMessageExtQueryLink(
        handler: BasicHandler<MessageExtensionQueryLinkInvokeActivity>,
    ): BasicHandler<MessageExtensionQueryLinkInvokeActivity> = registerRoute("message.ext.query-link", handler)

    fun onMessageExtAnonQueryLink(
        handler: BasicHandler<MessageExtensionAnonQueryLinkInvokeActivity>,
    ): BasicHandler<MessageExtensionAnonQueryLinkInvokeActivity> =
        registerRoute("message.ext.anon-query-link", handler)

    fun onMessageExtQuery(
        handler: BasicHandler<MessageExtensionQueryInvokeActivity>,
    ): BasicHandler<MessageExtensionQueryInvokeActivity> = registerRoute("message.ext.query", handler)

    fun onMessageExtSelectItem(
        handler: BasicHandler<MessageExtensionSelectItemInvokeActivity>,
    ): BasicHandler<MessageExtensionSelectItemInvokeActivity> = registerRoute("message.ext.select-item", handler)

    fun onMessageExtSubmit(
        handler: BasicHandler<MessageExtensionSubmitActionInvokeActivity>,
    ): BasicHandler<MessageExtensionSubmitActionInvokeActivity> = registerRoute("message.ext.submit", handler)

    fun onMessageExtOpen(
        handler: BasicHandler<MessageExtensionFetchTaskInvokeActivity>,
    ): BasicHandler<MessageExtensionFetchTaskInvokeActivity> = registerRoute("message.ext.open", handler)

    fun onMessageExtQuerySettingsUrl(
        handler: BasicHandler<MessageExtensionQuerySettingUrlInvokeActivity>,
    ): BasicHandler<MessageExtensionQuerySettingUrlInvokeActivity> =
        registerRoute("message.ext.query-settings-url", handler)

    fun onMessageExtSetting(
        handler: BasicHandler<MessageExtensionSettingInvokeActivity>,
    ): BasicHandler<MessageExtensionSettingInvokeActivity> = registerRoute("message.ext.setting", handler)

    fun onMessageExtCardButtonClicked(
        handler: BasicHandler<MessageExtensionCardButtonClickedInvokeActivity>,
    ): BasicHandler<MessageExtensionCardButtonClickedInvokeActivity> =
        registerRoute("message.ext.card-button-clicked", handler)

    fun onTabOpen(handler: BasicHandler<TabFetchInvokeActivity>): BasicHandler<TabFetchInvokeActivity> =
        registerRoute("tab.open", handler)

    fun onTabSubmit(handler: BasicHandler<TabSubmitInvokeActivity>): BasicHandler<TabSubmitInvokeActivity> =
        registerRoute("tab.submit", handler)

    fun onMessageFetchTask(
        handler: BasicHandler<MessageFetchTaskInvokeActivity>,
    ): BasicHandler<MessageFetchTaskInvokeActivity> = registerRoute("message.fetch-task", handler)

    fun onMessageSubmit(
        handler: BasicHandler<MessageSubmitActionInvokeActivity>,
    ): BasicHandler<MessageSubmitActionInvokeActivity> = registerRoute("message.submit", handler)

    fun onMessageSubmitFeedback(
        handler: BasicHandler<MessageSubmitActionInvokeActivity>,
    ): BasicHandler<MessageSubmitActionInvokeActivity> = registerRoute("message.submit.feedback", handler)

    fun onHandoffAction(
        handler: BasicHandler<HandoffActionInvokeActivity>,
    ): BasicHandler<HandoffActionInvokeActivity> = registerRoute("handoff.action", handler)

    fun onSuggestedActionSubmit(
        handler: BasicHandler<SuggestedActionSubmitInvokeActivity>,
    ): BasicHandler<SuggestedActionSubmitInvokeActivity> = registerRoute("suggested_action.submit", handler)

    fun onSigninTokenExchange(
        handler: BasicHandler<SignInTokenExchangeInvokeActivity>,
    ): BasicHandler<SignInTokenExchangeInvokeActivity> = registerRoute("signin.token-exchange", handler)

    fun onSigninVerifyState(
        handler: BasicHandler<SignInVerifyStateInvokeActivity>,
    ): BasicHandler<SignInVerifyStateInvokeActivity> = registerRoute("signin.verify-state", handler)

    fun onSigninFailure(
        handler: BasicHandler<SignInFailureInvokeActivity>,
    ): BasicHandler<SignInFailureInvokeActivity> = registerRoute("signin.failure", handler)

    fun onCardAction(handler: BasicHandler<AdaptiveCardInvokeActivity>): BasicHandler<AdaptiveCardInvokeActivity> =
        registerRoute("card.action", handler)

    fun onCardSearch(handler: BasicHandler<SearchInvokeActivity>): BasicHandler<SearchInvokeActivity> =
        registerRoute("card.search", handler)

    fun onWidgetCallTool(
        handler: BasicHandler<HtmlWidgetCallToolInvokeActivity>,
    ): BasicHandler<HtmlWidgetCallToolInvokeActivity> = registerRoute("widget.call_tool", handler)

    fun onInvoke(handler: BasicHandler<InvokeActivity>): BasicHandler<InvokeActivity> =
        registerRoute("invoke", handler)

    fun onInstallationUpdate(handler: BasicHandler<Activity>): BasicHandler<Activity> =
        registerRoute("installation_update", handler)

    fun onInstallAdd(handler: BasicHandler<InstalledActivity>): BasicHandler<InstalledActivity> =
        registerRoute("install.add", handler)

    fun onInstallRemove(handler: BasicHandler<UninstalledActivity>): BasicHandler<UninstalledActivity> =
        registerRoute("install.remove", handler)

    fun onTyping(handler: BasicHandler<TypingActivity>): BasicHandler<TypingActivity> =
        registerRoute("typing", handler)

    fun onActivity(handler: BasicHandler<Activity>): BasicHandler<Activity> =
        registerRoute("activity", handler)
}
