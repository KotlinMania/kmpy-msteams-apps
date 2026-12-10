// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/routing/activity_handlers.py
package io.github.kotlinmania.msteams.apps.routing

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.msteams.api.activities.invoke.adaptivecard.AdaptiveCardInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.task.TaskFetchInvokeActivity
import io.github.kotlinmania.msteams.api.activities.invoke.task.TaskSubmitInvokeActivity
import io.github.kotlinmania.msteams.api.activities.message.MessageActivity
import io.github.kotlinmania.msteams.api.models.Activity

/**
 * Mixin interface providing typed activity handler registration methods including pattern matching
 * and dialog/card action routing.
 */
@Suppress("UNCHECKED_CAST")
interface ActivityHandlerMixin : GeneratedActivityHandlerMixin {
    fun onMessagePattern(
        pattern: String,
        handler: suspend (ActivityContext<MessageActivity>) -> Any?,
    ): suspend (ActivityContext<MessageActivity>) -> Any? {
        router.addHandler(
            selector = { activity: Activity -> activity is MessageActivity && activity.text == pattern },
            handler = { ctx -> handler(ctx as ActivityContext<MessageActivity>) },
        )
        return handler
    }

    fun onMessagePattern(
        pattern: Regex,
        handler: suspend (ActivityContext<MessageActivity>) -> Any?,
    ): suspend (ActivityContext<MessageActivity>) -> Any? {
        router.addHandler(
            selector = { activity: Activity ->
                activity is MessageActivity && pattern.find(activity.text)?.range?.first == 0
            },
            handler = { ctx -> handler(ctx as ActivityContext<MessageActivity>) },
        )
        return handler
    }

    fun onDialogOpen(
        dialogId: String? = null,
        handler: suspend (ActivityContext<TaskFetchInvokeActivity>) -> Any?,
    ): suspend (ActivityContext<TaskFetchInvokeActivity>) -> Any? {
        router.addHandler(
            selector = { activity: Activity ->
                if (activity !is TaskFetchInvokeActivity) {
                    false
                } else if (dialogId == null) {
                    true
                } else {
                    val data = activity.value.data as? Map<*, *>
                    val candidate = data?.get("dialog_id")
                    candidate is String && candidate == dialogId
                }
            },
            handler = { ctx -> handler(ctx as ActivityContext<TaskFetchInvokeActivity>) },
        )
        return handler
    }

    fun onDialogSubmit(
        action: String? = null,
        handler: suspend (ActivityContext<TaskSubmitInvokeActivity>) -> Any?,
    ): suspend (ActivityContext<TaskSubmitInvokeActivity>) -> Any? {
        router.addHandler(
            selector = { activity: Activity ->
                if (activity !is TaskSubmitInvokeActivity) {
                    false
                } else if (action == null) {
                    true
                } else {
                    val data = activity.value.data as? Map<*, *>
                    val candidate = data?.get("action")
                    candidate is String && candidate == action
                }
            },
            handler = { ctx -> handler(ctx as ActivityContext<TaskSubmitInvokeActivity>) },
        )
        return handler
    }

    fun onCardActionExecute(
        action: String? = null,
        handler: suspend (ActivityContext<AdaptiveCardInvokeActivity>) -> Any?,
    ): suspend (ActivityContext<AdaptiveCardInvokeActivity>) -> Any? {
        router.addHandler(
            selector = { activity: Activity ->
                if (activity !is AdaptiveCardInvokeActivity) {
                    false
                } else {
                    val cardAction = activity.value.action
                    if (cardAction.type != "Action.Execute") {
                        false
                    } else if (action == null) {
                        true
                    } else {
                        val candidate = cardAction.data["action"]
                        candidate is String && candidate == action
                    }
                }
            },
            handler = { ctx -> handler(ctx as ActivityContext<AdaptiveCardInvokeActivity>) },
        )
        return handler
    }
}
