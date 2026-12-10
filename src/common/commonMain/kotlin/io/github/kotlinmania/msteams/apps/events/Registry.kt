// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/events/registry.py
package io.github.kotlinmania.msteams.apps.events

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import kotlin.reflect.KClass

typealias CoreEventType = String
typealias EventType = String

/**
 * Registry mapping event names to their corresponding event classes.
 */
val EVENT_TYPE_REGISTRY: Map<String, KClass<*>> =
    mapOf(
        "activity" to ActivityEvent::class,
        "error" to ErrorEvent::class,
        "start" to StartEvent::class,
        "stop" to StopEvent::class,
        "sign_in" to SignInEvent::class,
        "sign_in_failure" to SignInFailureEvent::class,
        "activity_response" to ActivityResponseEvent::class,
        "activity_sent" to ActivitySentEvent::class,
    )

/**
 * Reverse lookup: event class to event name.
 */
val EVENT_CLASS_REGISTRY: Map<KClass<*>, String> =
    EVENT_TYPE_REGISTRY.entries.associate { (k, v) -> v to k }

/**
 * Get event name from event class type.
 */
fun getEventNameFromType(eventClass: KClass<*>): EventType =
    EVENT_CLASS_REGISTRY[eventClass]
        ?: throw IllegalArgumentException(
            "Event class ${eventClass.simpleName} is not registered in EVENT_CLASS_REGISTRY",
        )

/**
 * Check if an event name is registered.
 */
fun isRegisteredEvent(eventName: String): Boolean = eventName in EVENT_TYPE_REGISTRY

/**
 * Resolve event type from a string name or class reference.
 */
fun resolveEventType(eventTypeOrClass: Any): EventType? =
    when (eventTypeOrClass) {
        is String -> {
            if (eventTypeOrClass in EVENT_TYPE_REGISTRY) {
                eventTypeOrClass
            } else {
                EVENT_CLASS_REGISTRY.entries
                    .firstOrNull { it.key.simpleName == eventTypeOrClass }
                    ?.value
            }
        }
        is KClass<*> -> EVENT_CLASS_REGISTRY[eventTypeOrClass]
        else -> EVENT_CLASS_REGISTRY[eventTypeOrClass::class]
    }
