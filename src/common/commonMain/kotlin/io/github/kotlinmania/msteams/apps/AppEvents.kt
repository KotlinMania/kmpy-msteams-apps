// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/app_events.py
package io.github.kotlinmania.msteams.apps

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.msteams.apps.events.ActivityEvent
import io.github.kotlinmania.msteams.apps.events.ActivityResponseEvent
import io.github.kotlinmania.msteams.apps.events.ActivitySentEvent
import io.github.kotlinmania.msteams.apps.events.ErrorEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginActivityResponseEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginActivitySentEvent
import io.github.kotlinmania.msteams.apps.plugins.PluginBase
import io.github.kotlinmania.msteams.apps.plugins.PluginErrorEvent
import io.github.kotlinmania.msteams.common.events.EventEmitter

class EventManager(
    val eventEmitter: EventEmitter<CharSequence>,
) {
    suspend fun onError(
        event: ErrorEvent,
        plugins: List<PluginBase>,
    ) {
        for (plugin in plugins) {
            plugin.onError(PluginErrorEvent(error = event.error, activity = event.activity))
        }
        eventEmitter.emit("error", event)
    }

    suspend fun onActivity(event: ActivityEvent) {
        eventEmitter.emit("activity", event)
    }

    suspend fun onActivitySent(
        event: ActivitySentEvent,
        plugins: List<PluginBase>,
    ) {
        for (plugin in plugins) {
            plugin.onActivitySent(
                PluginActivitySentEvent(
                    activity = event.activity,
                    conversationRef = event.conversationRef,
                ),
            )
        }
        eventEmitter.emit("activity_sent", event)
    }

    suspend fun onActivityResponse(
        event: ActivityResponseEvent,
        plugins: List<PluginBase>,
    ) {
        for (plugin in plugins) {
            plugin.onActivityResponse(
                PluginActivityResponseEvent(
                    activity = event.activity,
                    response = event.response,
                    conversationRef = event.conversationRef,
                ),
            )
        }
        eventEmitter.emit("activity_response", event)
    }
}
