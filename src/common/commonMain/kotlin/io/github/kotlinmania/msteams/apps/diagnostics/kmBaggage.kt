// upstream-python: teams.py v2.2.1 packages/apps/src/microsoft_teams/apps/diagnostics/_baggage.py
package io.github.kotlinmania.msteams.apps.diagnostics

// Copyright (c) Microsoft Corporation. All rights reserved.
// Licensed under the MIT License.

import io.github.kotlinmania.kmpy.lang.PyContextManager
import io.github.kotlinmania.msteams.api.models.Activity
import io.github.kotlinmania.msteams.api.models.AgenticIdentity

typealias Agent365BaggageInclude = String

data class Agent365BaggageOptions(
    val include: List<Agent365BaggageInclude> = emptyList(),
    val operationSource: Any? = null,
    val channelLink: Any? = null,
    val additionalBaggage: Map<String, Any?> = emptyMap(),
)

data class Agent365ScopeOptions(
    val include: List<Agent365BaggageInclude> = emptyList(),
    val operationSource: Any? = null,
    val channelLink: Any? = null,
    val additionalBaggage: Map<String, Any?> = emptyMap(),
    val serviceUrl: Any? = null,
    val agentId: Any? = null,
    val channelName: Any? = null,
)

interface ActivityContextSource {
    val activity: Activity
}

fun interface Agent365ScopeOpener {
    fun open(
        agenticIdentity: AgenticIdentity?,
        conversationId: String?,
        userId: String?,
        senderName: String?,
        senderEmail: String?,
        agentName: String?,
        agentEmail: String?,
        agentDescription: String?,
        additionalBaggage: Map<String, Any?>?,
    ): Agent365Baggage
}

/**
 * Opt-in Agent365 OpenTelemetry baggage bridge for Teams activity context.
 */
class Agent365Baggage(
    values: Map<String, Any?>? = null,
) : PyContextManager<Agent365Baggage> {
    private val backingValues: MutableMap<String, String> = linkedMapOf()
    private var previousSnapshot: Map<String, String>? = null

    val values: Map<String, String>
        get() = backingValues.toMap()

    init {
        if (values != null) {
            for ((k, v) in values) {
                set(k, v)
            }
        }
    }

    fun set(
        key: String,
        value: Any?,
    ): Agent365Baggage {
        if (value == null) return this
        if (value is Double && !value.isFinite()) return this
        if (value is Float && !value.isFinite()) return this
        val normalizedKey = key.trim()
        val normalizedValue = value.toString().trim()
        if (normalizedKey.isEmpty() || normalizedValue.isEmpty()) return this
        backingValues[normalizedKey] = normalizedValue
        return this
    }

    fun operationSource(value: Any?): Agent365Baggage =
        set(AGENT365_BAGGAGE_KEYS.operationSource, value)

    override fun enter(): Agent365Baggage {
        if (backingValues.isEmpty()) return this
        previousSnapshot = currentBaggage.toMap()
        currentBaggage.putAll(backingValues)
        return this
    }

    override fun exit() {
        exit(null)
    }

    override fun exit(exception: Throwable?): Boolean {
        val snapshot = previousSnapshot
        if (snapshot != null) {
            currentBaggage.clear()
            currentBaggage.putAll(snapshot)
            previousSnapshot = null
        }
        return false
    }

    companion object {
        private val currentBaggage: MutableMap<String, String> = linkedMapOf()

        fun current(): Map<String, String> = currentBaggage.toMap()

        fun fromActivity(
            source: Any?,
            include: Iterable<Agent365BaggageInclude>? = null,
            operationSource: Any? = null,
            channelLink: Any? = null,
            additionalBaggage: Map<String, Any?>? = null,
        ): Agent365Baggage {
            val bridge = Agent365Baggage()
            val activity = activityFromSource(source)
            val included = include?.toSet().orEmpty()

            if (activity != null) {
                val tenant =
                    activity.recipient.tenantId
                        ?: activity.conversation.tenantId
                        ?: activity.channelData?.tenant?.id

                bridge.set(AGENT365_BAGGAGE_KEYS.tenantId, tenant)
                bridge.set(AGENT365_BAGGAGE_KEYS.conversationId, activity.conversation.id)
                bridge.set(AGENT365_BAGGAGE_KEYS.conversationItemLink, activity.serviceUrl)
                bridge.set(AGENT365_BAGGAGE_KEYS.channelName, activity.channelId)
                bridge.set(
                    AGENT365_BAGGAGE_KEYS.agentId,
                    activity.recipient.agenticAppId ?: activity.recipient.id,
                )
                bridge.set(AGENT365_BAGGAGE_KEYS.agenticUserId, activity.recipient.agenticUserId)
                bridge.set(AGENT365_BAGGAGE_KEYS.agentBlueprintId, activity.recipient.agenticAppBlueprintId)
                bridge.set(AGENT365_BAGGAGE_KEYS.userId, activity.from.aadObjectId ?: activity.from.id)

                if ("senderName" in included) {
                    bridge.set(AGENT365_BAGGAGE_KEYS.userName, activity.from.name)
                }
                if ("senderEmail" in included) {
                    bridge.set(AGENT365_BAGGAGE_KEYS.userEmail, activity.from.email)
                }
                if ("agentName" in included) {
                    bridge.set(AGENT365_BAGGAGE_KEYS.agentName, activity.recipient.name)
                }
                if ("agentEmail" in included) {
                    bridge.set(AGENT365_BAGGAGE_KEYS.agenticUserEmail, activity.recipient.email)
                }
                if ("agentDescription" in included) {
                    bridge.set(AGENT365_BAGGAGE_KEYS.agentDescription, activity.recipient.userRole)
                }
            }

            bridge.operationSource(operationSource)
            bridge.set(AGENT365_BAGGAGE_KEYS.channelLink, channelLink)
            if (additionalBaggage != null) {
                for ((k, v) in additionalBaggage) {
                    bridge.set(k, v)
                }
            }
            return bridge
        }
    }
}

fun agent365Baggage(
    source: Any? = null,
    include: Iterable<Agent365BaggageInclude>? = null,
    operationSource: Any? = null,
    channelLink: Any? = null,
    additionalBaggage: Map<String, Any?>? = null,
): Agent365Baggage =
    Agent365Baggage.fromActivity(
        source = source,
        include = include,
        operationSource = operationSource,
        channelLink = channelLink,
        additionalBaggage = additionalBaggage,
    )

fun createAgent365Scope(options: Agent365ScopeOptions? = null): Agent365ScopeOpener {
    val bound = options ?: Agent365ScopeOptions()
    val included = bound.include.toSet()
    return Agent365ScopeOpener {
        agenticIdentity,
        conversationId,
        userId,
        senderName,
        senderEmail,
        agentName,
        agentEmail,
        agentDescription,
        additionalBaggage,
        ->
        val values =
            linkedMapOf<String, Any?>(
                AGENT365_BAGGAGE_KEYS.tenantId to agenticIdentity?.tenantId,
                AGENT365_BAGGAGE_KEYS.conversationId to conversationId,
                AGENT365_BAGGAGE_KEYS.conversationItemLink to bound.serviceUrl,
                AGENT365_BAGGAGE_KEYS.channelName to bound.channelName,
                AGENT365_BAGGAGE_KEYS.channelLink to bound.channelLink,
                AGENT365_BAGGAGE_KEYS.agentId to (agenticIdentity?.agenticAppId ?: bound.agentId),
                AGENT365_BAGGAGE_KEYS.agenticUserId to agenticIdentity?.agenticUserId,
                AGENT365_BAGGAGE_KEYS.agentBlueprintId to agenticIdentity?.agenticAppBlueprintId,
                AGENT365_BAGGAGE_KEYS.userId to userId,
                AGENT365_BAGGAGE_KEYS.operationSource to bound.operationSource,
            )
        if ("senderName" in included) values[AGENT365_BAGGAGE_KEYS.userName] = senderName
        if ("senderEmail" in included) values[AGENT365_BAGGAGE_KEYS.userEmail] = senderEmail
        if ("agentName" in included) values[AGENT365_BAGGAGE_KEYS.agentName] = agentName
        if ("agentEmail" in included) values[AGENT365_BAGGAGE_KEYS.agenticUserEmail] = agentEmail
        if ("agentDescription" in included) values[AGENT365_BAGGAGE_KEYS.agentDescription] = agentDescription
        values.putAll(bound.additionalBaggage)
        if (additionalBaggage != null) {
            values.putAll(additionalBaggage)
        }
        Agent365Baggage(values)
    }
}

private fun activityFromSource(source: Any?): Activity? =
    when (source) {
        null -> null
        is Activity -> source
        is ActivityContextSource -> source.activity
        else -> null
    }
