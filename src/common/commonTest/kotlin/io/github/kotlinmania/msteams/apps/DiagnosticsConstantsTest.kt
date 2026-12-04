package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.msteams.apps.diagnostics.AGENT365_BAGGAGE_KEYS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_ATTRIBUTE_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_HANDLER_DISPATCHES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_METRIC_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_ALL_CONNECTIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_ERROR_TYPES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_OPERATIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_RESULTS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_SPAN_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION
import io.github.kotlinmania.msteams.apps.diagnostics.TEAMS_BOT_APPLICATION_METER_NAME
import io.github.kotlinmania.msteams.apps.diagnostics.TEAMS_BOT_APPLICATION_TRACER_NAME
import io.github.kotlinmania.msteams.apps.diagnostics.TeamsBotApplicationTelemetry
import kotlin.test.Test
import kotlin.test.assertEquals

class DiagnosticsConstantsTest {
    @Test
    fun telemetryIdentityConstantsMatchUpstream() {
        assertEquals("Microsoft.Teams.Apps", TEAMS_BOT_APPLICATION_TRACER_NAME)
        assertEquals("Microsoft.Teams.Apps", TEAMS_BOT_APPLICATION_METER_NAME)
        assertEquals("2.2.1", TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION)
        assertEquals(TEAMS_BOT_APPLICATION_TRACER_NAME, TeamsBotApplicationTelemetry.tracerName)
        assertEquals(TEAMS_BOT_APPLICATION_METER_NAME, TeamsBotApplicationTelemetry.meterName)
        assertEquals(TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION, TeamsBotApplicationTelemetry.instrumentationVersion)
    }

    @Test
    fun agent365BaggageAndAppDiagnosticConstantsMatchUpstream() {
        assertEquals("microsoft.a365.agent.blueprint.id", AGENT365_BAGGAGE_KEYS.agentBlueprintId)
        assertEquals("gen_ai.agent.description", AGENT365_BAGGAGE_KEYS.agentDescription)
        assertEquals("gen_ai.agent.id", AGENT365_BAGGAGE_KEYS.agentId)
        assertEquals("gen_ai.agent.name", AGENT365_BAGGAGE_KEYS.agentName)
        assertEquals("microsoft.agent.user.email", AGENT365_BAGGAGE_KEYS.agenticUserEmail)
        assertEquals("microsoft.agent.user.id", AGENT365_BAGGAGE_KEYS.agenticUserId)
        assertEquals("gen_ai.conversation.id", AGENT365_BAGGAGE_KEYS.conversationId)
        assertEquals("microsoft.tenant.id", AGENT365_BAGGAGE_KEYS.tenantId)
        assertEquals("user.id", AGENT365_BAGGAGE_KEYS.userId)
        assertEquals("user.name", AGENT365_BAGGAGE_KEYS.userName)

        assertEquals("activity.id", APP_ATTRIBUTE_NAMES.activityId)
        assertEquals("conversation.id", APP_ATTRIBUTE_NAMES.conversationId)
        assertEquals("oauth.connection", APP_ATTRIBUTE_NAMES.oauthConnection)
        assertEquals("invoke", APP_HANDLER_DISPATCHES.invoke)
        assertEquals("type", APP_HANDLER_DISPATCHES.type)

        assertEquals("microsoft.teams.activities.received", APP_METRIC_NAMES.activitiesReceived)
        assertEquals("microsoft.teams.activity.process.duration", APP_METRIC_NAMES.turnDuration)
        assertEquals("exception", APP_OAUTH_ERROR_TYPES.exception)
        assertEquals("http_error", APP_OAUTH_ERROR_TYPES.httpError)
        assertEquals("get_token", APP_OAUTH_OPERATIONS.getToken)
        assertEquals("token_exchange", APP_OAUTH_OPERATIONS.tokenExchange)
        assertEquals("token_cached", APP_OAUTH_RESULTS.cached)
        assertEquals("operation_succeeded", APP_OAUTH_RESULTS.success)
        assertEquals("all", APP_OAUTH_ALL_CONNECTIONS)
        assertEquals("microsoft.teams.handler", APP_SPAN_NAMES.handler)
        assertEquals("microsoft.teams.activity.process", APP_SPAN_NAMES.turn)
    }
}
