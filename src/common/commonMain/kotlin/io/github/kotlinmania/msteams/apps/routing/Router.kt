// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/routing/router.py
package io.github.kotlinmania.msteams.apps.routing

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.msteams.api.models.Activity

typealias ActivityHandler = suspend (ActivityContext<Activity>) -> Any?

/**
 * Routes incoming activities to registered handlers using selector functions.
 */
class ActivityRouter {
    private val routes: MutableList<Pair<RouteSelector, ActivityHandler>> = mutableListOf()

    fun addHandler(selector: RouteSelector, handler: ActivityHandler) {
        routes.add(selector to handler)
    }

    fun selectHandlers(activity: Activity): List<ActivityHandler> {
        val matchingHandlers = mutableListOf<ActivityHandler>()
        for ((selector, handler) in routes) {
            if (selector(activity)) {
                matchingHandlers.add(handler)
            }
        }
        return matchingHandlers
    }
}
