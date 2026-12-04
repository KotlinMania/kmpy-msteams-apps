// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_apps_diagnostics.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyContextManager
import io.github.kotlinmania.kmpy.lang.PyHttpRequest
import io.github.kotlinmania.kmpy.lang.PyHttpResponse
import io.github.kotlinmania.kmpy.lang.PyHttpStatusError
import io.github.kotlinmania.kmpy.lang.PyHttpUrl
import io.github.kotlinmania.kmpy.lang.PyImportlibMetadata
import io.github.kotlinmania.kmpy.lang.PyOtelInMemoryMeterProvider
import io.github.kotlinmania.kmpy.lang.PyOtelInMemoryMetricReader
import io.github.kotlinmania.kmpy.lang.PyOtelMetricDataPoint
import io.github.kotlinmania.kmpy.lang.PyOtelMetrics
import io.github.kotlinmania.kmpy.lang.PyOtelNoopSpan
import io.github.kotlinmania.kmpy.lang.PyOtelRecordedMetric
import io.github.kotlinmania.kmpy.lang.PyOtelScopeMetrics
import io.github.kotlinmania.kmpy.lang.PyOtelSpan
import io.github.kotlinmania.kmpy.lang.PyOtelSpanKind
import io.github.kotlinmania.kmpy.lang.PyOtelStatus
import io.github.kotlinmania.kmpy.lang.PyOtelStatusCode
import io.github.kotlinmania.kmpy.lang.PyOtelTrace
import io.github.kotlinmania.kmpy.lang.PyOtelTracer
import io.github.kotlinmania.kmpy.lang.PyOtelTracerProvider
import io.github.kotlinmania.kmpy.lang.pyUse
import io.github.kotlinmania.msteams.apps.diagnostics.APP_ATTRIBUTE_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_HANDLER_DISPATCHES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_METRIC_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_ERROR_TYPES
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_OPERATIONS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_OAUTH_RESULTS
import io.github.kotlinmania.msteams.apps.diagnostics.APP_SPAN_NAMES
import io.github.kotlinmania.msteams.apps.diagnostics.OAuthOperationTelemetry
import io.github.kotlinmania.msteams.apps.diagnostics.TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION
import io.github.kotlinmania.msteams.apps.diagnostics.TEAMS_BOT_APPLICATION_METER_NAME
import io.github.kotlinmania.msteams.apps.diagnostics.TEAMS_BOT_APPLICATION_TRACER_NAME
import io.github.kotlinmania.msteams.apps.diagnostics.TeamsBotApplicationTelemetry
import io.github.kotlinmania.msteams.apps.diagnostics.getActivitiesReceivedCounter
import io.github.kotlinmania.msteams.apps.diagnostics.getHandlerDispatchedCounter
import io.github.kotlinmania.msteams.apps.diagnostics.getHandlerDurationHistogram
import io.github.kotlinmania.msteams.apps.diagnostics.getHandlerFailuresCounter
import io.github.kotlinmania.msteams.apps.diagnostics.getHandlerUnmatchedCounter
import io.github.kotlinmania.msteams.apps.diagnostics.getMeter
import io.github.kotlinmania.msteams.apps.diagnostics.getOauthErrorsCounter
import io.github.kotlinmania.msteams.apps.diagnostics.getOauthOperationDurationHistogram
import io.github.kotlinmania.msteams.apps.diagnostics.getOauthOperationsCounter
import io.github.kotlinmania.msteams.apps.diagnostics.getTracer
import io.github.kotlinmania.msteams.apps.diagnostics.getTurnDurationHistogram
import io.github.kotlinmania.msteams.apps.diagnostics.recordActivityReceived
import io.github.kotlinmania.msteams.apps.diagnostics.recordException
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerDispatched
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerDuration
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerFailure
import io.github.kotlinmania.msteams.apps.diagnostics.recordHandlerUnmatched
import io.github.kotlinmania.msteams.apps.diagnostics.recordOauthError
import io.github.kotlinmania.msteams.apps.diagnostics.recordOauthOperation
import io.github.kotlinmania.msteams.apps.diagnostics.recordTurnDuration
import io.github.kotlinmania.msteams.apps.diagnostics.traceOauthOperation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_apps_diagnostics.py diagnostics helpers/metrics (omits ast.parse .py scan & non-Phase-2 agent365_baggage).
class AppsDiagnosticsTest {
    private class RecordedSpan(
        val name: String,
    ) : PyOtelNoopSpan() {
        val attributes: MutableMap<String, Any?> = linkedMapOf()
        val exceptions: MutableList<Throwable> = mutableListOf()
        var lastStatus: PyOtelStatus? = null
        var ended: Boolean = false

        override fun setAttribute(
            key: String,
            value: Any?,
        ) {
            attributes[key] = value
        }

        override fun recordException(exception: Throwable) {
            exceptions += exception
        }

        override fun setStatus(status: PyOtelStatus) {
            this.lastStatus = status
        }

        override fun end() {
            ended = true
        }
    }

    private class RecordingTracerProvider : PyOtelTracerProvider {
        var lastModuleName: String? = null
        var lastVersion: String? = null
        val spans: MutableList<RecordedSpan> = mutableListOf()

        override fun getTracer(
            instrumentingModuleName: String,
            instrumentingLibraryVersion: String?,
        ): PyOtelTracer {
            lastModuleName = instrumentingModuleName
            lastVersion = instrumentingLibraryVersion
            return object : PyOtelTracer {
                override fun startAsCurrentSpan(
                    name: String,
                    attributes: Map<String, Any?>?,
                    kind: PyOtelSpanKind,
                    recordException: Boolean,
                    setStatusOnException: Boolean,
                ): PyContextManager<PyOtelSpan> {
                    val span = RecordedSpan(name)
                    spans += span
                    return object : PyContextManager<PyOtelSpan> {
                        override fun enter(): PyOtelSpan = span

                        override fun exit() {
                            span.end()
                        }

                        override fun exit(exception: Throwable?): Boolean {
                            span.end()
                            return false
                        }
                    }
                }
            }
        }
    }

    private fun readScope(reader: PyOtelInMemoryMetricReader): PyOtelScopeMetrics? {
        val data = reader.getMetricsData()
        val resourceMetrics = data?.resourceMetrics
        return resourceMetrics?.single()?.scopeMetrics?.single()
    }

    private fun readMetricsByName(reader: PyOtelInMemoryMetricReader): Map<String, PyOtelRecordedMetric> {
        val scope = readScope(reader)
        val metrics = scope?.metrics
        return metrics?.associateBy { it.name }.orEmpty()
    }

    private fun counterPoints(
        metricsByName: Map<String, PyOtelRecordedMetric>,
        name: String,
    ): List<PyOtelMetricDataPoint> = metricsByName.getValue(name).dataPoints

    @Test
    fun telemetryNamesAndInstrumentationMetadataAreCanonical() {
        assertEquals("Microsoft.Teams.Apps", TEAMS_BOT_APPLICATION_TRACER_NAME)
        assertEquals("Microsoft.Teams.Apps", TEAMS_BOT_APPLICATION_METER_NAME)
        assertEquals(
            PyImportlibMetadata.version("microsoft-teams-apps"),
            TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION,
        )
        assertEquals(TEAMS_BOT_APPLICATION_TRACER_NAME, TeamsBotApplicationTelemetry.tracerName)
        assertEquals(TEAMS_BOT_APPLICATION_METER_NAME, TeamsBotApplicationTelemetry.meterName)
        assertEquals(
            TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION,
            TeamsBotApplicationTelemetry.instrumentationVersion,
        )
    }

    @Test
    fun helpersUseCanonicalTracerAndMeterScope() {
        val tracerProvider = RecordingTracerProvider()
        PyOtelTrace.withTracerProvider(tracerProvider) {
            getTracer()
        }
        assertEquals("Microsoft.Teams.Apps", tracerProvider.lastModuleName)
        assertEquals(TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION, tracerProvider.lastVersion)

        val reader = PyOtelInMemoryMetricReader()
        val meterProvider = PyOtelInMemoryMeterProvider(listOf(reader))
        PyOtelMetrics.withMeterProvider(meterProvider) {
            getMeter()
            getActivitiesReceivedCounter().add(1)
            getHandlerDispatchedCounter().add(1)
            getHandlerDurationHistogram().record(1.0)
            getHandlerFailuresCounter().add(1)
            getHandlerUnmatchedCounter().add(1)
            getOauthErrorsCounter().add(1)
            getOauthOperationDurationHistogram().record(1.0)
            getOauthOperationsCounter().add(1)
            getTurnDurationHistogram().record(1.0)
        }

        val scope = readScope(reader)
        assertNotNull(scope)
        assertEquals("Microsoft.Teams.Apps", scope.scopeName)
        assertEquals(TEAMS_BOT_APPLICATION_INSTRUMENTATION_VERSION, scope.scopeVersion)
    }

    @Test
    fun appMetricsAreRecordedWithAllowedAttributes() {
        val reader = PyOtelInMemoryMetricReader()
        val meterProvider = PyOtelInMemoryMeterProvider(listOf(reader))
        PyOtelMetrics.withMeterProvider(meterProvider) {
            recordActivityReceived("message")
            recordHandlerDispatched("message", APP_HANDLER_DISPATCHES.type)
            recordHandlerDuration(12.5, "message", APP_HANDLER_DISPATCHES.type)
            recordHandlerFailure("invoke", APP_HANDLER_DISPATCHES.invoke)
            recordHandlerUnmatched("invoke", invokeName = "signin/verifyState")
            recordHandlerUnmatched("event")
            recordOauthError("graph", APP_OAUTH_OPERATIONS.getToken, APP_OAUTH_ERROR_TYPES.httpError)
            recordOauthOperation("graph", APP_OAUTH_OPERATIONS.signin, APP_OAUTH_RESULTS.cached, 4.2)
            recordOauthOperation(null, APP_OAUTH_OPERATIONS.verifyState, APP_OAUTH_RESULTS.success, 1.5)
            recordTurnDuration(25.0, "message")
        }

        val metricsByName = readMetricsByName(reader)

        assertEquals(
            mapOf(APP_ATTRIBUTE_NAMES.activityType to "message"),
            counterPoints(metricsByName, APP_METRIC_NAMES.activitiesReceived).single().attributes,
        )
        assertEquals(
            mapOf(
                APP_ATTRIBUTE_NAMES.handlerType to "message",
                APP_ATTRIBUTE_NAMES.handlerDispatch to APP_HANDLER_DISPATCHES.type,
            ),
            counterPoints(metricsByName, APP_METRIC_NAMES.handlerDispatched).single().attributes,
        )
        assertEquals(
            12.5,
            metricsByName
                .getValue(APP_METRIC_NAMES.handlerDuration)
                .histogramDataPoints
                .single()
                .sum,
        )
        assertEquals(
            mapOf(
                APP_ATTRIBUTE_NAMES.handlerType to "invoke",
                APP_ATTRIBUTE_NAMES.handlerDispatch to APP_HANDLER_DISPATCHES.invoke,
            ),
            counterPoints(metricsByName, APP_METRIC_NAMES.handlerFailures).single().attributes,
        )

        val unmatchedPoints = counterPoints(metricsByName, APP_METRIC_NAMES.handlerUnmatched)
        assertEquals(2, unmatchedPoints.size)
        assertEquals("signin/verifyState", unmatchedPoints[0].attributes[APP_ATTRIBUTE_NAMES.invokeName])
        assertFalse(APP_ATTRIBUTE_NAMES.invokeName in unmatchedPoints[1].attributes)

        val oauthPoints = counterPoints(metricsByName, APP_METRIC_NAMES.oauthOperations)
        assertEquals(2, oauthPoints.size)
        assertEquals("graph", oauthPoints[0].attributes[APP_ATTRIBUTE_NAMES.oauthConnection])
        assertFalse(APP_ATTRIBUTE_NAMES.oauthConnection in oauthPoints[1].attributes)

        assertEquals(
            25.0,
            metricsByName
                .getValue(APP_METRIC_NAMES.turnDuration)
                .histogramDataPoints
                .single()
                .sum,
        )
    }

    @Test
    fun recordExceptionAndTraceOauthOperationRecordSuccessHttpErrorAndExceptions() {
        val directSpan = RecordedSpan("manual")
        val boom = IllegalStateException("failure detail")
        recordException(directSpan, boom)
        assertEquals(listOf<Throwable>(boom), directSpan.exceptions)
        assertEquals(PyOtelStatus(PyOtelStatusCode.ERROR, "failure detail"), directSpan.lastStatus)

        val tracerProvider = RecordingTracerProvider()
        val reader = PyOtelInMemoryMetricReader()
        val meterProvider = PyOtelInMemoryMeterProvider(listOf(reader))

        PyOtelTrace.withTracerProvider(tracerProvider) {
            PyOtelMetrics.withMeterProvider(meterProvider) {
                traceOauthOperation("graph", APP_OAUTH_OPERATIONS.getToken).pyUse { pair ->
                    val telemetry = pair[1] as OAuthOperationTelemetry
                    telemetry.result = APP_OAUTH_RESULTS.hit
                }

                assertFailsWith<PyHttpStatusError> {
                    traceOauthOperation("graph", APP_OAUTH_OPERATIONS.tokenExchange).pyUse<List<Any?>, Unit> {
                        val req = PyHttpRequest(method = "POST", url = PyHttpUrl("https://login.example.com/token"))
                        val resp = PyHttpResponse(statusCode = 400, request = req)
                        throw PyHttpStatusError("HTTP 400", request = req, response = resp)
                    }
                }

                assertFailsWith<RuntimeException> {
                    traceOauthOperation("graph", APP_OAUTH_OPERATIONS.signout).pyUse<List<Any?>, Unit> {
                        throw RuntimeException("unexpected boom")
                    }
                }
            }
        }

        assertEquals(3, tracerProvider.spans.size)
        assertEquals(APP_SPAN_NAMES.oauth, tracerProvider.spans[0].name)
        assertEquals(APP_OAUTH_RESULTS.hit, tracerProvider.spans[0].attributes[APP_ATTRIBUTE_NAMES.oauthResult])
        assertTrue(tracerProvider.spans[0].ended)

        assertEquals(APP_OAUTH_ERROR_TYPES.httpError, tracerProvider.spans[1].attributes[APP_ATTRIBUTE_NAMES.oauthErrorType])
        assertEquals(APP_OAUTH_RESULTS.failure, tracerProvider.spans[1].attributes[APP_ATTRIBUTE_NAMES.oauthResult])
        assertEquals(PyOtelStatusCode.ERROR, tracerProvider.spans[1].lastStatus?.statusCode)
        assertTrue(tracerProvider.spans[1].ended)

        assertEquals(APP_OAUTH_ERROR_TYPES.exception, tracerProvider.spans[2].attributes[APP_ATTRIBUTE_NAMES.oauthErrorType])
        assertEquals(PyOtelStatusCode.ERROR, tracerProvider.spans[2].lastStatus?.statusCode)

        val metrics = readMetricsByName(reader)
        assertEquals(2, counterPoints(metrics, APP_METRIC_NAMES.oauthErrors).size)
        assertEquals(3, counterPoints(metrics, APP_METRIC_NAMES.oauthOperations).size)
    }
}
