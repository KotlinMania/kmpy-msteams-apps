// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_state.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyContextManager
import io.github.kotlinmania.kmpy.lang.PyJson
import io.github.kotlinmania.kmpy.lang.PyLogRecord
import io.github.kotlinmania.kmpy.lang.PyLogging
import io.github.kotlinmania.kmpy.lang.PyOtelNoopSpan
import io.github.kotlinmania.kmpy.lang.PyOtelSpan
import io.github.kotlinmania.kmpy.lang.PyOtelSpanKind
import io.github.kotlinmania.kmpy.lang.PyOtelStatus
import io.github.kotlinmania.kmpy.lang.PyOtelStatusCode
import io.github.kotlinmania.kmpy.lang.PyOtelTrace
import io.github.kotlinmania.kmpy.lang.PyOtelTracer
import io.github.kotlinmania.kmpy.lang.PyOtelTracerProvider
import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.msteams.apps.diagnostics.APP_SPAN_NAMES
import io.github.kotlinmania.msteams.apps.state.StateOptions
import io.github.kotlinmania.msteams.apps.state.TurnState
import io.github.kotlinmania.msteams.apps.state.TurnStateContainer
import io.github.kotlinmania.msteams.apps.state.TurnStateLoader
import io.github.kotlinmania.msteams.apps.state.TurnStateSealedError
import io.github.kotlinmania.msteams.apps.state.createStateLoader
import io.github.kotlinmania.msteams.common.storage.LocalStorage
import io.github.kotlinmania.msteams.common.storage.Storage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Manual KMP parity suite matching test_state.py (uses LocalStorage, PyLogger.onRecord, and PyOtelTrace hooks).
class StateTest {
    private class RecordedSpan(
        val name: String,
    ) : PyOtelNoopSpan() {
        var lastStatus: PyOtelStatus? = null
        val exceptions: MutableList<Throwable> = mutableListOf()
        var ended: Boolean = false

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
        val spans: MutableList<RecordedSpan> = mutableListOf()

        override fun getTracer(
            instrumentingModuleName: String,
            instrumentingLibraryVersion: String?,
        ): PyOtelTracer =
            object : PyOtelTracer {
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

    private class FailingStorage : Storage<String, Any?> {
        override fun get(key: String): Any? = throw IllegalStateException("storage read boom")

        override suspend fun asyncGet(key: String): Any? = get(key)

        override fun set(
            key: String,
            value: Any?,
        ) = throw IllegalStateException("storage write boom")

        override suspend fun asyncSet(
            key: String,
            value: Any?,
        ) {
            set(key, value)
        }

        override fun delete(key: String) = throw IllegalStateException("storage delete boom")

        override suspend fun asyncDelete(key: String) {
            delete(key)
        }
    }

    @Test
    fun turnStateTracksDirtyFlagNestedMutationsIterationAndCleanReset() {
        val nested = mutableListOf("a")
        val state = TurnState(mapOf("count" to 1, "items" to nested))
        assertFalse(state.isDirty)
        assertFalse(state.isEmpty)
        assertFalse(state.isSealed)
        assertEquals(2, state.size)
        assertEquals(1, state["count"])
        assertTrue("items" in state)

        nested.add("b")
        assertTrue(state.isDirty)

        state.markClean()
        assertFalse(state.isDirty)

        state["count"] = 2
        assertTrue(state.isDirty)
        assertEquals(mapOf("count" to 2, "items" to listOf("a", "b")), state.toDict())

        val keysDuringIteration = mutableListOf<String>()
        for (key in state) {
            keysDuringIteration += key
            if (key == "count") {
                state.delItem(key)
            }
        }
        assertEquals(2, keysDuringIteration.size)
        assertFalse("count" in state)
        assertEquals(1, state.size)
        assertTrue("dirty" in state.repr())

        state.clear()
        assertTrue(state.isEmpty)
    }

    @Test
    fun turnStateSealBlocksAllFurtherAccess() {
        val state = TurnState(mapOf("k" to "v"))
        state.seal()
        assertTrue(state.isSealed)
        assertTrue("sealed" in state.repr())

        assertFailsWith<TurnStateSealedError> { state["k"] }
        assertFailsWith<TurnStateSealedError> { state["other"] = 1 }
        assertFailsWith<TurnStateSealedError> { state.delItem("k") }
        assertFailsWith<TurnStateSealedError> { "k" in state }
        assertFailsWith<TurnStateSealedError> { state.iterator() }
    }

    @Test
    fun turnStateContainerEqualityReprSealAndDelete() =
        runTest {
            var deleted = false
            val first =
                TurnStateContainer(
                    conversation = TurnState(mapOf("step" to 1)),
                    conversationId = "conv-1",
                    user = TurnState(mapOf("name" to "Ada")),
                    userId = "user-1",
                    deleter = { deleted = true },
                    saver = {},
                )
            val second =
                TurnStateContainer(
                    conversation = TurnState(mapOf("step" to 1)),
                    conversationId = "conv-1",
                    user = TurnState(mapOf("name" to "Ada")),
                    userId = "user-1",
                )

            assertEquals(first, second)
            assertEquals("conv-1", first.conversationId)
            assertEquals("user-1", first.userId)
            assertFalse("Function" in first.repr())

            val noDeleterError =
                assertFailsWith<PyRuntimeError> {
                    second.delete()
                }
            assertTrue("UseState()" in checkNotNull(noDeleterError.message))

            first.delete()
            assertTrue(deleted)
            assertTrue(first.conversation.isEmpty)
            assertTrue(checkNotNull(first.user).isEmpty)

            first.seal()
            assertTrue(first.conversation.isSealed)
            assertTrue(checkNotNull(first.user).isSealed)
        }

    @Test
    fun turnStateLoaderRequiresStorageAndEncodesKeys() {
        assertFailsWith<IllegalArgumentException> {
            TurnStateLoader()
        }

        val storage = LocalStorage<Any?>()
        val loader = TurnStateLoader(storage = storage, options = StateOptions(keyPrefix = "bot"))
        assertEquals("bot:conv:a%3Ab%2Fc", loader.conversationKey("a:b/c"))
        assertEquals("bot:user:a%3Ab:u%3A1%2F2", loader.userKey("a:b", "u:1/2"))
    }

    @Test
    fun turnStateLoaderLoadSaveDeleteAndCorruptRecovery() =
        runTest {
            val storage = LocalStorage<Any?>()
            val loader = TurnStateLoader(storage = storage)
            val convId = "conv:1"
            val userId = "user:1"

            val emptyContainer = loader.load(convId, userId)
            assertTrue(emptyContainer.conversation.isEmpty)
            assertTrue(checkNotNull(emptyContainer.user).isEmpty)

            // Untouched clean scopes are not persisted
            loader.save(emptyContainer)
            assertEquals(0, storage.size)

            // Dirty scopes persist JSON blobs and clean themselves
            emptyContainer.conversation["turn"] = 1
            checkNotNull(emptyContainer.user)["pref"] = "dark"
            loader.save(emptyContainer)
            assertFalse(emptyContainer.conversation.isDirty)
            assertFalse(checkNotNull(emptyContainer.user).isDirty)
            assertEquals(2, storage.size)

            // Reload preserves data and leaves scopes clean
            val reloaded = loader.load(convId, userId)
            assertEquals(1L, reloaded.conversation["turn"])
            assertEquals("dark", checkNotNull(reloaded.user)["pref"])
            assertFalse(reloaded.conversation.isDirty)

            // Dirty-empty scope deletes key from storage
            reloaded.conversation.clear()
            loader.save(reloaded)
            assertNull(storage.get(loader.conversationKey(convId)))
            assertNotNull(storage.get(loader.userKey(convId, userId)))

            // container.delete() delegates back to loader storage deletion
            reloaded.delete()
            assertNull(storage.get(loader.userKey(convId, userId)))

            // Corrupt JSON blob is discarded cleanly and deleted on load
            storage.set(loader.conversationKey(convId), "{not-valid-json")
            val logger = PyLogging.getLogger("apps.state.loader")
            val prevHook = logger.onRecord
            val prevLevel = logger.level
            val records = mutableListOf<PyLogRecord>()
            logger.setLevel(PyLogging.DEBUG)
            logger.onRecord = { record -> records += record }
            try {
                val recovered = loader.load(convId)
                assertTrue(recovered.conversation.isEmpty)
                assertNull(storage.get(loader.conversationKey(convId)))
                assertTrue(records.any { "Discarding unreadable state blob" in it.getMessage() })
            } finally {
                logger.setLevel(prevLevel)
                logger.onRecord = prevHook
            }
        }

    @Test
    fun turnStateLoaderValidatesIdentityOnSaveAndEmitsSpans() =
        runTest {
            val storage = LocalStorage<Any?>()
            val loader = TurnStateLoader(storage = storage)

            assertFailsWith<IllegalArgumentException> {
                loader.save(TurnStateContainer(conversation = TurnState(), conversationId = ""))
            }
            assertFailsWith<IllegalArgumentException> {
                loader.save(
                    TurnStateContainer(
                        conversation = TurnState(),
                        conversationId = "c1",
                        user = TurnState(),
                        userId = "",
                    ),
                )
            }

            val provider = RecordingTracerProvider()
            PyOtelTrace.withTracerProviderSuspend(provider) {
                val loaded = loader.load("c-span", "u-span")
                loaded.conversation["x"] = 1
                loader.save(loaded)
                loader.delete("c-span", "u-span")
            }
            assertEquals(
                listOf(APP_SPAN_NAMES.stateLoad, APP_SPAN_NAMES.stateSave, APP_SPAN_NAMES.stateDelete),
                provider.spans.map { it.name },
            )
            assertTrue(provider.spans.all { it.ended })

            val failingLoader = TurnStateLoader(storage = FailingStorage())
            val failingProvider = RecordingTracerProvider()
            PyOtelTrace.withTracerProviderSuspend(failingProvider) {
                assertFailsWith<IllegalStateException> {
                    failingLoader.load("c-fail")
                }
            }
            val failSpan = failingProvider.spans.single()
            assertEquals(APP_SPAN_NAMES.stateLoad, failSpan.name)
            assertEquals(PyOtelStatusCode.ERROR, failSpan.lastStatus?.statusCode)
            assertEquals(1, failSpan.exceptions.size)
            assertTrue(failSpan.ended)
        }

    @Test
    fun createStateLoaderHandlesBooleanNullOptionsAndLocalStorageWarning() {
        val fallback = LocalStorage<Any?>()
        assertNull(createStateLoader(false, fallback))
        assertNull(createStateLoader(null, fallback))

        val logger = PyLogging.getLogger("apps.state.loader")
        val prevHook = logger.onRecord
        val warnings = mutableListOf<String>()
        logger.onRecord = { record ->
            if (record.levelName == "WARNING") {
                warnings += record.getMessage()
            }
        }
        try {
            val enabled = createStateLoader(true, fallback)
            assertNotNull(enabled)
            assertEquals("ts:conv:c1", enabled.conversationKey("c1"))
            assertTrue(warnings.any { "LocalStorage" in it })

            warnings.clear()
            val customStorage =
                object : Storage<String, Any?> {
                    private val data = linkedMapOf<String, Any?>()

                    override fun get(key: String): Any? = data[key]

                    override suspend fun asyncGet(key: String): Any? = get(key)

                    override fun set(
                        key: String,
                        value: Any?,
                    ) {
                        data[key] = value
                    }

                    override suspend fun asyncSet(
                        key: String,
                        value: Any?,
                    ) {
                        set(key, value)
                    }

                    override fun delete(key: String) {
                        data.remove(key)
                    }

                    override suspend fun asyncDelete(key: String) {
                        delete(key)
                    }
                }
            val customLoader =
                createStateLoader(
                    StateOptions(storage = customStorage, keyPrefix = "custom"),
                    fallback,
                )
            assertNotNull(customLoader)
            assertEquals("custom:conv:c1", customLoader.conversationKey("c1"))
            assertTrue(warnings.isEmpty())

            // Suppress unused PyJson import warning check if unused here; round-trip sanity check:
            assertNotEquals("{}", PyJson.dumps(mapOf("a" to 1)))
        } finally {
            logger.onRecord = prevHook
        }
    }
}
