// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_oauth_state.py
// upstream-python-test: teams.py v2.2.1 packages/apps/tests/test_oauth_pending_local.py
package io.github.kotlinmania.msteams.apps

import io.github.kotlinmania.kmpy.lang.PyDatetime
import io.github.kotlinmania.kmpy.lang.PyTime
import io.github.kotlinmania.kmpy.lang.PyTimezone
import io.github.kotlinmania.msteams.apps.state.TurnState
import io.github.kotlinmania.msteams.apps.state.TurnStateContainer
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// Manual KMP parity suite covering test_oauth_state.py and test_oauth_pending_local.py.
// Note: ActivityContext.sign_in and OAuthFlowRegistry._pending_flows tests from test_oauth_pending_local.py
// remain deferred until ActivityContext and OAuthFlowRegistry are transliterated.
class OAuthStateAndPendingTest {
    private fun makeState(userData: Map<String, Any?>? = null): TurnStateContainer =
        TurnStateContainer(
            conversation = TurnState(),
            conversationId = "conv-1",
            user = TurnState(userData?.toMutableMap()),
            userId = "user-1",
        )

    private fun storedPendingKeys(state: TurnStateContainer): Set<String> {
        val user = state.user ?: return emptySet()
        return user
            .keys()
            .filter { it.startsWith("__oauth:pending:") }
            .toSet()
    }

    private fun completedKeys(state: TurnStateContainer): Set<String> =
        state.conversation
            .keys()
            .filter { it.startsWith("__oauth:exchange:") }
            .toSet()

    private fun isoUtc(epochSeconds: Double): String =
        PyDatetime.fromtimestamp(epochSeconds, tz = PyTimezone.UTC).isoformat()

    private fun seedCompleted(
        state: TurnStateContainer,
        exchangeIds: List<String>,
        ageSeconds: Double,
    ) {
        val stamp = isoUtc(PyTime.time() - ageSeconds)
        for (exchangeId in exchangeIds) {
            state.conversation[completedTokenExchangeStateKey(exchangeId)] = stamp
        }
    }

    @Test
    fun processLocalStoreScopingOrderingDeduplicationCapAndReplace() {
        clear("c", "u")
        clear("c1", "u")
        clear("c2", "u")

        // Another conversation / user sees nothing
        recordPendingOauthSignIn(null, "graph", ssoOffered = false, conversationId = "c1", userId = "u")
        assertEquals(emptyList(), getPendingOauthSignIns(null, "c2", "u"))
        assertEquals(emptyList(), getPendingOauthSignIns(null, "c1", "u2"))
        clear("c1", "u")

        // Missing identifiers record nothing
        recordPendingOauthSignIn(null, "graph", ssoOffered = false, conversationId = null, userId = "u")
        recordPendingOauthSignIn(null, "graph", ssoOffered = false, conversationId = "c", userId = null)
        assertEquals(emptyList(), getPendingOauthSignIns(null, "", "u"))

        // State wins over process-local fallback
        val realState = makeState()
        recordPendingOauthSignIn(realState, "graph", ssoOffered = false, conversationId = "c", userId = "u")
        assertEquals(emptyList(), getPendingOauthSignIns(null, "c", "u"))
        assertTrue(storedPendingKeys(realState).any { it.startsWith("__oauth:pending:") })

        // Re-signing in replaces earlier attempt case-insensitively and updates SSO flag
        recordPendingOauthSignIn(null, "graph", ssoOffered = true, conversationId = "c", userId = "u")
        recordPendingOauthSignIn(null, "GRAPH", ssoOffered = false, conversationId = "c", userId = "u")
        val deduped = getPendingOauthSignIns(null, "c", "u")
        assertEquals(1, deduped.size)
        assertEquals("GRAPH", deduped[0].connectionName)
        assertFalse(deduped[0].ssoOffered)

        // Newest first ordering (via replace with explicit timestamps)
        val baseTime = PyTime.time()
        replace(
            "c",
            "u",
            listOf(
                listOf("first", baseTime - 5.0, false),
                listOf("second", baseTime - 1.0, false),
            ),
        )
        assertEquals(listOf("second", "first"), getPendingOauthSignIns(null, "c", "u").map { it.connectionName })

        // Expired hints are dropped when read
        replace(
            "c",
            "u",
            listOf(
                listOf("expired", baseTime - 305.0, false),
                listOf("live", baseTime - 10.0, true),
            ),
        )
        val afterExpiry = getPendingOauthSignIns(null, "c", "u")
        assertEquals(listOf("live"), afterExpiry.map { it.connectionName })

        // Snapshot restore preserves exact timestamps and clearing one leaves others
        clearPendingOauthSignIn(null, null, "c", "u")
        assertEquals(emptyList(), getPendingOauthSignIns(null, "c", "u"))
        replace("c", "u", afterExpiry.map { listOf(it.connectionName, it.createdAt, it.ssoOffered) })
        assertEquals(afterExpiry, getPendingOauthSignIns(null, "c", "u"))

        recordPendingOauthSignIn(null, "mail", ssoOffered = false, conversationId = "c", userId = "u")
        clearPendingOauthSignIn(null, "LIVE", "c", "u")
        assertEquals(listOf("mail"), getPendingOauthSignIns(null, "c", "u").map { it.connectionName })
        clearPendingOauthSignIn(null, null, "c", "u")
        assertEquals(emptyList(), getPendingOauthSignIns(null, "c", "u"))

        // Blank connection names are ignored
        recordPendingOauthSignIn(null, "   ", ssoOffered = false, conversationId = "c", userId = "u")
        assertEquals(emptyList(), getPendingOauthSignIns(null, "c", "u"))

        // Store is capped at 1000 and evicts oldest first
        for (idx in 0 until 1050) {
            recordPendingOauthSignIn(null, "graph", ssoOffered = false, conversationId = "cap-$idx", userId = "u")
        }
        assertEquals(emptyList(), getPendingOauthSignIns(null, "cap-0", "u"))
        assertEquals(1, getPendingOauthSignIns(null, "cap-1049", "u").size)
        for (idx in 50 until 1050) {
            clear("cap-$idx", "u")
        }
    }

    @Test
    fun stateStorageLayoutCasingAndSsoMarkers() {
        val state = makeState()
        recordPendingOauthSignIn(state, "Graph", ssoOffered = false)
        assertEquals(setOf("__oauth:pending:Graph"), storedPendingKeys(state))
        val stored = state.user?.getOrDefault("__oauth:pending:Graph")
        assertTrue(stored is String)
        assertNotNull(PyDatetime.fromisoformat(stored).tzinfo)

        val stateSso = makeState()
        recordPendingOauthSignIn(stateSso, "Graph", ssoOffered = true)
        assertEquals(
            setOf("__oauth:pending:Graph", "__oauth:pending:sso:Graph"),
            storedPendingKeys(stateSso),
        )
        assertEquals(
            stateSso.user?.getOrDefault("__oauth:pending:Graph"),
            stateSso.user?.getOrDefault("__oauth:pending:sso:Graph"),
        )

        clearPendingOauthSignIn(stateSso, "graph")
        assertEquals(emptySet(), storedPendingKeys(stateSso))
        assertEquals(emptyList(), getPendingOauthSignIns(stateSso))
    }

    @Test
    fun dotnetTimestampShapesRoundTripThroughReader() {
        val moment = PyDatetime.fromtimestamp(PyTime.time().toLong().toDouble() + 0.214, tz = PyTimezone.UTC)
        val iso = moment.isoformat()
        val shapes =
            listOf(
                iso.replace("+00:00", "0+00:00"),
                iso.replace("+00:00", "Z"),
                PyDatetime.fromtimestamp(PyTime.time().toLong().toDouble(), tz = PyTimezone.UTC).isoformat(),
                isoUtc(moment.timestamp() - 7 * 3600.0).replace("+00:00", "-07:00"),
                moment.replace(tzinfo = null).isoformat(),
            )
        for ((idx, raw) in shapes.withIndex()) {
            val state = makeState(mapOf("__oauth:pending:Graph" to raw))
            val pending = getPendingOauthSignIns(state)
            assertEquals(listOf("Graph"), pending.map { it.connectionName })
            if (idx == 2) {
                assertTrue(abs(pending[0].createdAt - PyTime.time().toLong().toDouble()) < 2.0)
            } else if (idx == 3) {
                val parsed = parseTimestamp(raw)
                assertNotNull(parsed)
            } else {
                assertTrue(abs(pending[0].createdAt - moment.timestamp()) < 1e-3)
            }
        }
    }

    @Test
    fun lookupOrderingDuplicatesAndSsoPrefixSemantics() {
        // Replacement overwrites differing case cleanly
        val replaceState = makeState()
        recordPendingOauthSignIn(replaceState, "GitHub", ssoOffered = true)
        recordPendingOauthSignIn(replaceState, "github", ssoOffered = false)
        assertEquals(setOf("__oauth:pending:github"), storedPendingKeys(replaceState))
        val after = getPendingOauthSignIns(replaceState)
        assertEquals(listOf(PendingOAuthSignIn("github", after[0].createdAt, false)), after)

        // Duplicate casing keeps newer attempt and drops loser
        val now = PyTime.time()
        val dupState =
            makeState(
                mapOf(
                    "__oauth:pending:GitHub" to isoUtc(now - 30.0),
                    "__oauth:pending:github" to isoUtc(now),
                ),
            )
        assertEquals(listOf("github"), getPendingOauthSignIns(dupState).map { it.connectionName })
        assertEquals(setOf("__oauth:pending:github"), storedPendingKeys(dupState))

        // Newest first & deterministic tie break
        val orderState =
            makeState(
                mapOf(
                    "__oauth:pending:older" to isoUtc(now - 30.0),
                    "__oauth:pending:newest" to isoUtc(now),
                    "__oauth:pending:middle" to isoUtc(now - 10.0),
                ),
            )
        assertEquals(listOf("newest", "middle", "older"), getPendingOauthSignIns(orderState).map { it.connectionName })

        val stamp = isoUtc(now)
        val tieState = makeState(mapOf("__oauth:pending:beta" to stamp, "__oauth:pending:alpha" to stamp))
        assertEquals(listOf("alpha", "beta"), getPendingOauthSignIns(tieState).map { it.connectionName })

        // Literal "sso:graph" without base marker vs orphaned sso marker
        val literalSso = makeState(mapOf("__oauth:pending:sso:graph" to stamp))
        assertEquals(listOf("sso:graph"), getPendingOauthSignIns(literalSso).map { it.connectionName })
        clearPendingOauthSignIn(literalSso, "sso:graph")
        assertEquals(emptySet(), storedPendingKeys(literalSso))

        val orphanedSso =
            makeState(
                mapOf(
                    "__oauth:pending:graph" to isoUtc(now - 301.0),
                    "__oauth:pending:sso:graph" to stamp,
                ),
            )
        assertEquals(emptyList(), getPendingOauthSignIns(orphanedSso))
        assertEquals(emptySet(), storedPendingKeys(orphanedSso))
    }

    @Test
    fun pruningReplacingAndMissingUserState() {
        val now = PyTime.time()
        val badValues: List<Any?> = listOf(listOf("not-a-string"), 12345, null, "not-a-timestamp", "")
        for (bad in badValues) {
            val s =
                makeState(
                    mapOf(
                        "__oauth:pending:broken" to bad,
                        "__oauth:pending:healthy" to isoUtc(now),
                    ),
                )
            assertEquals(listOf("healthy"), getPendingOauthSignIns(s).map { it.connectionName })
            assertEquals(setOf("__oauth:pending:healthy"), storedPendingKeys(s))
        }

        // Legacy layout ignored without disturbance
        val legacy = mapOf("version" to 1)
        val legacyState = makeState(mapOf("__oauth:pending" to legacy, "__oauth:pending:healthy" to isoUtc(now)))
        assertEquals(listOf("healthy"), getPendingOauthSignIns(legacyState).map { it.connectionName })
        assertEquals(legacy, legacyState.user?.getOrDefault("__oauth:pending"))

        // Expired + future markers pruned
        val expiryState =
            makeState(
                mapOf(
                    "__oauth:pending:stale" to isoUtc(now - 301.0),
                    "__oauth:pending:future" to isoUtc(now + 61.0),
                    "__oauth:pending:live" to isoUtc(now - 30.0),
                ),
            )
        assertEquals(listOf("live"), getPendingOauthSignIns(expiryState).map { it.connectionName })
        assertEquals(setOf("__oauth:pending:live"), storedPendingKeys(expiryState))

        // Replace round-trips and empty replace clears
        val replState = makeState()
        recordPendingOauthSignIn(replState, "Graph", ssoOffered = true)
        replacePendingOauthSignIns(replState, listOf(PendingOAuthSignIn("GitHub", now, true)))
        assertEquals(setOf("__oauth:pending:GitHub", "__oauth:pending:sso:GitHub"), storedPendingKeys(replState))
        val restored = getPendingOauthSignIns(replState)
        assertEquals(1, restored.size)
        assertEquals("GitHub", restored[0].connectionName)
        assertTrue(restored[0].ssoOffered)
        assertTrue(abs(restored[0].createdAt - now) < 1e-3)
        replacePendingOauthSignIns(replState, emptyList())
        assertEquals(emptySet(), storedPendingKeys(replState))

        // No user scope: falls back without failing
        val noUser =
            TurnStateContainer(
                conversation = TurnState(),
                conversationId = "conv-1",
                user = null,
                userId = null,
            )
        assertEquals(emptyList(), getPendingOauthSignIns(noUser))
        recordPendingOauthSignIn(noUser, "Graph", ssoOffered = true)
        clearPendingOauthSignIn(noUser, "Graph")
        replacePendingOauthSignIns(noUser, emptyList())
    }

    @Test
    fun completedExchangeCapDeduplicationAndDeterminism() {
        // Writing up to cap (1000) evicts nothing
        val atCap = makeState()
        seedCompleted(atCap, (0 until 999).map { "old-$it" }, ageSeconds = 10.0)
        recordCompletedTokenExchange(atCap, "newest")
        assertEquals(1000, completedKeys(atCap).size)
        assertTrue(hasCompletedTokenExchange(atCap, "newest"))
        assertTrue(hasCompletedTokenExchange(atCap, "old-0"))

        // Overflow evicts oldest first (with lexicographic padding so timestamps determine order)
        val overflow = makeState()
        val now = PyTime.time()
        for (idx in 0 until 1000) {
            val id = "old-${idx.toString().padStart(4, '0')}"
            overflow.conversation[completedTokenExchangeStateKey(id)] = isoUtc(now - 250.0 + idx * 0.01)
        }
        recordCompletedTokenExchange(overflow, "newest")
        assertEquals(1000, completedKeys(overflow).size)
        assertFalse(hasCompletedTokenExchange(overflow, "old-0000"))
        assertTrue(hasCompletedTokenExchange(overflow, "old-0001"))
        assertTrue(hasCompletedTokenExchange(overflow, "newest"))

        // Expired markers are pruned before the cap applies
        val expiredFirst = makeState()
        seedCompleted(
            expiredFirst,
            (0 until 1000).map { "stale-$it" },
            ageSeconds = TOKEN_EXCHANGE_DEDUP_TTL_SECONDS + 60.0,
        )
        seedCompleted(expiredFirst, listOf("live"), ageSeconds = 1.0)
        recordCompletedTokenExchange(expiredFirst, "newest")
        assertEquals(
            setOf(
                completedTokenExchangeStateKey("live"),
                completedTokenExchangeStateKey("newest"),
            ),
            completedKeys(expiredFirst),
        )

        // Ties are broken deterministically regardless of insertion order
        val firstTie = makeState()
        val secondTie = makeState()
        val ids = (0 until 1000).map { "tie-${it.toString().padStart(4, '0')}" }
        val tieStamp = isoUtc(now - 5.0)
        for (id in ids) {
            firstTie.conversation[completedTokenExchangeStateKey(id)] = tieStamp
        }
        for (id in ids.reversed()) {
            secondTie.conversation[completedTokenExchangeStateKey(id)] = tieStamp
        }
        recordCompletedTokenExchange(firstTie, "newest")
        recordCompletedTokenExchange(secondTie, "newest")
        assertEquals(completedKeys(firstTie), completedKeys(secondTie))
        assertFalse(hasCompletedTokenExchange(firstTie, "tie-0000"))

        // Keep marker is never evicted even when it sorts first
        val keepState = makeState()
        val keepKey = completedTokenExchangeStateKey("aaa-current")
        keepState.conversation[keepKey] = tieStamp
        for (idx in 0 until 1025) {
            val id = "tie-${idx.toString().padStart(4, '0')}"
            keepState.conversation[completedTokenExchangeStateKey(id)] = tieStamp
        }
        enforceCompletedTokenExchangeCap(keepState, keepKey)
        assertTrue(keepKey in completedKeys(keepState))
        assertEquals(1000, completedKeys(keepState).size)

        // Malformed / far-future markers are dropped; unrelated state stays intact
        val mixed = makeState()
        mixed.conversation["app:counter"] = 7
        mixed.conversation[completedTokenExchangeStateKey("bad-str")] = "not-a-timestamp"
        mixed.conversation[completedTokenExchangeStateKey("bad-int")] = 12345
        mixed.conversation[completedTokenExchangeStateKey("far-future")] = isoUtc(now + 3600.0)
        recordCompletedTokenExchange(mixed, "newest")
        assertEquals(setOf(completedTokenExchangeStateKey("newest")), completedKeys(mixed))
        assertEquals(7, mixed.conversation.getOrDefault("app:counter"))

        // Reload round-trip preserves marker
        val reloaded =
            TurnStateContainer(
                conversation = TurnState(overflow.conversation.toMap().toMutableMap()),
                conversationId = "conv-1",
                user = TurnState(),
                userId = "user-1",
            )
        assertTrue(hasCompletedTokenExchange(reloaded, "newest"))
    }
}
