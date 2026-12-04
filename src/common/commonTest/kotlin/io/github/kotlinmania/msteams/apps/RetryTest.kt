// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_retry.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyLogRecord
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.msteams.apps.utils.RetryOptions
import io.github.kotlinmania.msteams.apps.utils.applyJitter
import io.github.kotlinmania.msteams.apps.utils.retry
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_retry.py (replaces unittest.mock.patch / caplog with PyLogger.onRecord).
class RetryTest {
    @Test
    fun retryOptionsDefaults() {
        val options = RetryOptions()
        assertEquals(5, options.maxAttempts)
        assertEquals(0.5, options.delay)
        assertEquals(30.0, options.maxDelay)
        assertEquals("full", options.jitterType)
        assertNull(options.previousDelay)
        assertEquals(1, options.attemptNumber)
    }

    @Test
    fun retryOptionsCustomValues() {
        val options =
            RetryOptions(
                maxAttempts = 3,
                delay = 1.0,
                maxDelay = 10.0,
                jitterType = "none",
                previousDelay = 2.0,
                attemptNumber = 2,
            )
        assertEquals(3, options.maxAttempts)
        assertEquals(1.0, options.delay)
        assertEquals(10.0, options.maxDelay)
        assertEquals("none", options.jitterType)
        assertEquals(2.0, options.previousDelay)
        assertEquals(2, options.attemptNumber)
    }

    @Test
    fun applyJitterModesAndBounds() {
        assertEquals(2.5, applyJitter(2.5, "none"))
        assertEquals(2.5, applyJitter(2.5, "unknown-mode"))

        repeat(25) {
            val full = applyJitter(4.0, "full")
            assertTrue(full in 0.0..4.0)

            val equal = applyJitter(4.0, "equal")
            assertTrue(equal in 2.0..4.0)

            val decorrelatedInitial = applyJitter(8.0, "decorrelated", previousDelay = null)
            assertTrue(decorrelatedInitial in 2.0..6.0)

            val decorrelatedCapped = applyJitter(8.0, "decorrelated", previousDelay = 5.0)
            assertTrue(decorrelatedCapped in 2.0..8.0)
        }
    }

    @Test
    fun retrySucceedsOnFirstAttempt() =
        runTest {
            var calls = 0
            val result =
                retry(
                    factory = {
                        calls += 1
                        "ok"
                    },
                    options = RetryOptions(maxAttempts = 3, delay = 0.0, jitterType = "none"),
                )
            assertEquals("ok", result)
            assertEquals(1, calls)
        }

    @Test
    fun retryRecoversAfterTransientFailuresAndLogsFormattedDelay() =
        runTest {
            val logger = PyLogging.getLogger("apps.utils.retry")
            val previousHook = logger.onRecord
            val previousLevel = logger.level
            val records = mutableListOf<PyLogRecord>()
            logger.setLevel(PyLogging.DEBUG)
            logger.onRecord = { record -> records += record }
            try {
                var attempts = 0
                val result =
                    retry(
                        factory = {
                            attempts += 1
                            if (attempts < 3) {
                                throw RuntimeException("transient failure #$attempts")
                            }
                            "recovered"
                        },
                        options = RetryOptions(maxAttempts = 4, delay = 1.0, maxDelay = 2.5, jitterType = "none"),
                    )
                assertEquals("recovered", result)
                assertEquals(3, attempts)
                val debugMessages = records.filter { it.levelName == "DEBUG" }.map { it.getMessage() }
                assertTrue("Delaying 1.00s before retry (attempt 1)..." in debugMessages)
                assertTrue("Delaying 2.00s before retry (attempt 2)..." in debugMessages)
                assertEquals(2, debugMessages.count { it == "Retrying..." })
            } finally {
                logger.setLevel(previousLevel)
                logger.onRecord = previousHook
            }
        }

    @Test
    fun retryCapsExponentialDelayAtMaxDelayAndLogsFinalFailure() =
        runTest {
            val logger = PyLogging.getLogger("apps.utils.retry")
            val previousHook = logger.onRecord
            val previousLevel = logger.level
            val records = mutableListOf<PyLogRecord>()
            logger.setLevel(PyLogging.DEBUG)
            logger.onRecord = { record -> records += record }
            try {
                var attempts = 0
                val error =
                    assertFailsWith<IllegalStateException> {
                        retry(
                            factory = {
                                attempts += 1
                                throw IllegalStateException("always fails")
                            },
                            options = RetryOptions(maxAttempts = 4, delay = 1.0, maxDelay = 2.5, jitterType = "none"),
                        )
                    }
                assertEquals("always fails", error.message)
                assertEquals(4, attempts)
                val delayLogs = records.filter { it.getMessage().startsWith("Delaying ") }.map { it.getMessage() }
                assertEquals(
                    listOf(
                        "Delaying 1.00s before retry (attempt 1)...",
                        "Delaying 2.00s before retry (attempt 2)...",
                        "Delaying 2.50s before retry (attempt 3)...",
                    ),
                    delayLogs,
                )
                val errorRecord = records.single { it.levelName == "ERROR" }
                assertEquals("Final attempt failed.", errorRecord.getMessage())
                assertNotNull(errorRecord.excInfo)
            } finally {
                logger.setLevel(previousLevel)
                logger.onRecord = previousHook
            }
        }

    @Test
    fun retryDoesNotRetryNonRetryableOrCancellationOrFatalError() =
        runTest {
            var nonRetryableCalls = 0
            assertFailsWith<IllegalArgumentException> {
                retry(
                    factory = {
                        nonRetryableCalls += 1
                        throw IllegalArgumentException("bad input")
                    },
                    options = RetryOptions(maxAttempts = 3, delay = 0.0, jitterType = "none"),
                    nonRetryable = listOf(IllegalArgumentException::class),
                )
            }
            assertEquals(1, nonRetryableCalls)

            var cancelledCalls = 0
            assertFailsWith<CancellationException> {
                retry(
                    factory = {
                        cancelledCalls += 1
                        throw CancellationException("cancelled")
                    },
                    options = RetryOptions(maxAttempts = 3, delay = 0.0, jitterType = "none"),
                )
            }
            assertEquals(1, cancelledCalls)

            var fatalCalls = 0
            assertFailsWith<AssertionError> {
                retry(
                    factory = {
                        fatalCalls += 1
                        throw AssertionError("fatal interrupt equivalent")
                    },
                    options = RetryOptions(maxAttempts = 3, delay = 0.0, jitterType = "none"),
                )
            }
            assertEquals(1, fatalCalls)
        }
}
