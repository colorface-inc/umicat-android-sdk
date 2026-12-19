package ai.umicat.sdk

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlayerIdentityTest {

    /** Records every POST; answers like the service. `act` 401s [actUnauthorizedTimes] times. */
    private class FakeServer(
        var actUnauthorizedTimes: Int = 0,
        var sessionStatus: Int = 200,
        var actTruncated: Boolean = false,
        var actExtra: JSONObject? = null,
        val steamIdFor: (JSONObject) -> String = { b ->
            b.optJSONObject("identity")?.let { "pgs:player-1" } ?: "anon:google:xyz"
        },
    ) : Transport {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        private var n = 0

        override suspend fun post(
            projectId: String, path: String, query: List<String>, body: JSONObject, bearer: String?,
        ): JSONObject {
            calls += path to JSONObject(body.toString())
            return when (path) {
                "google/nonce" -> JSONObject().put("nonce", "nonce-${++n}")
                "google/session" -> {
                    if (sessionStatus != 200) {
                        throw UmicatException.fromStatus(sessionStatus, "Sign in to Play Games to talk to this character.")
                    }
                    JSONObject().put("token", "tok-$n")
                        .put("expiresAt", System.currentTimeMillis() + 900_000)
                        .put("steamId", steamIdFor(body))
                }
                "act" -> {
                    if (actUnauthorizedTimes > 0) {
                        actUnauthorizedTimes--
                        throw UmicatException.fromStatus(401, "token expired")
                    }
                    JSONObject().put("ok", true).put("say", "hi").apply {
                        if (actTruncated) put("truncated", true)
                        actExtra?.let { e -> e.keys().forEach { k -> put(k, e.get(k)) } }
                    }
                }
                "memory/list" -> JSONObject("""{"memories":[{"key":"npc:mira","chars":153,"entries":2,"expiresAt":null,"updatedAt":"2026-12-18T20:05:00Z"}]}""")
                "memory/read" -> JSONObject("""{"key":"npc:mira","entries":[{"kind":"fact","content":{"fact":"The player saved the cat."},"at":"2026-12-18T20:05:00Z"}]}""")
                "memory/clear" -> JSONObject().put("cleared", true).put("entries", 2)
                "memory/write" -> JSONObject().put("written", true)
                else -> error("unexpected path $path")
            }
        }

        fun sessionBodies() = calls.filter { it.first == "google/session" }.map { it.second }
    }

    /** Hands out a new code each call, like requestServerSideAccess. */
    private class FakeIdentity(var authenticated: Boolean = true, var failCode: Boolean = false) : PlayerIdentitySource {
        var requests = 0
        override suspend fun proof(): IdentityProof? {
            if (!authenticated) return null
            requests++
            if (failCode) throw UmicatException(UmicatException.Code.IDENTITY_UNAVAILABLE, 0, "no code")
            return IdentityProof("playgames", "code-$requests")
        }
    }

    private fun client(server: FakeServer, identity: FakeIdentity, opt: PlayerIdentity): UmicatAI {
        val ai = UmicatAI(
            appContext = null, activityRef = null, projectId = "svc-1", baseUrl = "http://test",
            transport = server,
            integrity = { nonce -> "integrity-over-$nonce" },
            identitySourceFor = { identity },
        )
        ai.playerIdentity = opt
        return ai
    }

    private val playGames = PlayerIdentity.PlayGames("web-client.apps.googleusercontent.com")

    @Test
    fun optedInAndAuthenticated_sessionCarriesIdentity() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(), playGames)

        ai.signIn()

        val body = server.sessionBodies().single()
        assertEquals("nonce-1", body.getString("nonce"))
        assertEquals("integrity-over-nonce-1", body.getString("integrityToken"))
        val identity = body.getJSONObject("identity")
        assertEquals("playgames", identity.getString("type"))
        assertEquals("code-1", identity.getString("authCode"))
        assertEquals(setOf("type", "authCode"), identity.keySet())
        assertEquals("pgs:player-1", ai.currentPlayerId)
    }

    @Test
    fun none_noIdentityKey_andIdentitySourceNeverTouched() = runTest {
        val server = FakeServer()
        val identity = FakeIdentity()
        val ai = client(server, identity, PlayerIdentity.None)

        ai.signIn()

        assertFalse(server.sessionBodies().single().has("identity"))
        assertEquals(0, identity.requests)
        assertEquals("anon:google:xyz", ai.currentPlayerId)
    }

    @Test
    fun optedInButNotAuthenticated_noIdentityKey() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(authenticated = false), playGames)

        ai.signIn()

        assertFalse(server.sessionBodies().single().has("identity"))
        assertEquals("anon:google:xyz", ai.currentPlayerId)
    }

    @Test
    fun reSignInAfter401_requestsANewCode() = runTest {
        val server = FakeServer(actUnauthorizedTimes = 1)
        val identity = FakeIdentity()
        val ai = client(server, identity, playGames)

        val reply = ai.act(ActRequest(playbook = "suspect"))

        assertEquals("hi", reply.say)
        val codes = server.sessionBodies().map { it.getJSONObject("identity").getString("authCode") }
        assertEquals(listOf("code-1", "code-2"), codes)
        assertEquals(2, identity.requests)
        // and a fresh nonce for each sign-in
        assertEquals(listOf("nonce-1", "nonce-2"), server.sessionBodies().map { it.getString("nonce") })
    }

    @Test
    fun codeFailureWhileAuthenticated_failsSignIn_neverDowngrades() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(failCode = true), playGames)

        try {
            ai.signIn()
            fail("expected IDENTITY_UNAVAILABLE")
        } catch (e: UmicatException) {
            assertEquals(UmicatException.Code.IDENTITY_UNAVAILABLE, e.code)
        }
        assertTrue("no anonymous session was attempted", server.sessionBodies().isEmpty())
        assertNull(ai.currentPlayerId)
    }

    @Test
    fun serverRefusesUnidentified_surfaces403WithServerMessage() = runTest {
        val server = FakeServer(sessionStatus = 403)
        val ai = client(server, FakeIdentity(authenticated = false), playGames)

        try {
            ai.signIn()
            fail("expected FORBIDDEN")
        } catch (e: UmicatException) {
            assertEquals(UmicatException.Code.FORBIDDEN, e.code)
            assertEquals(403, e.status)
            assertEquals("Sign in to Play Games to talk to this character.", e.message)
        }
    }

    @Test
    fun configure_setsIdentity() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(), PlayerIdentity.None)
        ai.configure("svc-2", playerIdentity = playGames)

        ai.signIn()

        assertEquals("svc-2", ai.projectId)
        assertTrue(server.sessionBodies().single().has("identity"))
    }

    // ── request options and reply flags ──

    @Test
    fun depthAndCapGoOutInOptions_truncatedComesBack() = runTest {
        val server = FakeServer(actTruncated = true)
        val ai = client(server, FakeIdentity(authenticated = false), PlayerIdentity.None)
        val r = ai.act(ActRequest(playbook = "p", options = UmicatOptions(maxTokens = 50, depth = "complex")))
        val opts = server.calls.last { it.first == "act" }.second.getJSONObject("options")
        assertEquals("complex", opts.getString("depth"))
        assertEquals(50, opts.getInt("maxTokens"))
        assertTrue(r.truncated)
    }

    @Test
    fun noDepthNoCap_sendsNeither_andAWholeReplyIsNotTruncated() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(authenticated = false), PlayerIdentity.None)
        val r = ai.act(ActRequest(playbook = "p", options = UmicatOptions(temperature = 0.5)))
        val opts = server.calls.last { it.first == "act" }.second.getJSONObject("options")
        assertFalse(opts.has("depth"))
        assertFalse(opts.has("maxTokens"))
        assertFalse(r.truncated)
    }

    // ── arg limits and required actions ──

    @Test
    fun limitsAndRequiredGoOut_rejectedAndMissingComeBack() = runTest {
        val server = FakeServer(actExtra = JSONObject("""
            {"rejected":[{"name":"set_mood","args":{"trust":140},"reason":"trust must be at most 100"}],
             "missing":["set_mood"]}
        """))
        val ai = client(server, FakeIdentity(authenticated = false), PlayerIdentity.None)
        val r = ai.act(ActRequest(playbook = "p", actions = listOf(
            UmicatActionDef("wave", args = mapOf("at" to "string")),
            UmicatActionDef("set_mood", required = true,
                args = mapOf("trust" to "integer", "note" to "string"),
                argLimits = mapOf(
                    "trust" to UmicatArgSpec(min = 0.0, max = 100.0),
                    "emotion" to UmicatArgSpec(oneOf = listOf("CALM", "ANGRY")),
                )),
        )))
        val sent = server.calls.last { it.first == "act" }.second.getJSONArray("actions")
        assertFalse(sent.getJSONObject(0).has("required"))
        assertEquals("string", sent.getJSONObject(0).getJSONObject("args").getString("at"))
        val mood = sent.getJSONObject(1)
        assertTrue(mood.getBoolean("required"))
        val args = mood.getJSONObject("args")
        assertEquals("integer", args.getJSONObject("trust").getString("type"))
        assertEquals(100.0, args.getJSONObject("trust").getDouble("max"), 0.0)
        assertEquals("ANGRY", args.getJSONObject("emotion").getJSONArray("enum").getString(1))
        assertFalse(args.getJSONObject("emotion").has("type"))
        assertEquals("string", args.getString("note"))

        assertEquals("set_mood", r.rejected.single().name)
        assertEquals(140, r.rejected.single().args?.get("trust"))
        assertEquals("trust must be at most 100", r.rejected.single().reason)
        assertEquals(listOf("set_mood"), r.missing)
    }

    @Test
    fun aPlainReplyHasNoRejectedOrMissing() = runTest {
        val ai = client(FakeServer(), FakeIdentity(authenticated = false), PlayerIdentity.None)
        val r = ai.act(ActRequest(playbook = "p"))
        assertTrue(r.rejected.isEmpty())
        assertTrue(r.missing.isEmpty())
    }

    // ── memory (0.5.0) ──

    @Test
    fun theMemoryOptionGoesOut_andItsResultComesBack() = runTest {
        val server = FakeServer(actExtra = JSONObject("""{"memory":{"attachedChars":120,"stored":true}}"""))
        val ai = client(server, FakeIdentity(authenticated = false), PlayerIdentity.None)
        val r = ai.act(ActRequest(playbook = "p", memory = UmicatMemoryOption("npc:mira", readMaxChars = 4000, write = true)))
        val m = server.calls.last { it.first == "act" }.second.getJSONObject("memory")
        assertEquals("npc:mira", m.getString("key"))
        assertEquals(4000, m.getJSONObject("read").getInt("maxChars"))
        assertTrue(m.getBoolean("write"))
        assertFalse(m.has("expiresInDays"))
        assertEquals(120, r.memory?.attachedChars)
        assertEquals(true, r.memory?.stored)
    }

    @Test
    fun aCallWithoutMemorySendsNone() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(authenticated = false), PlayerIdentity.None)
        val r = ai.act(ActRequest(playbook = "p"))
        assertFalse(server.calls.last { it.first == "act" }.second.has("memory"))
        assertNull(r.memory)
    }

    @Test
    fun theFourMemoryCalls() = runTest {
        val server = FakeServer()
        val ai = client(server, FakeIdentity(authenticated = false), PlayerIdentity.None)
        val keys = ai.memoryList()
        assertEquals("npc:mira", keys.single().key)
        assertEquals(2, keys.single().entries)
        assertNull(keys.single().expiresAt)
        val entries = ai.memoryRead("npc:mira")
        assertEquals("fact", entries.single().kind)
        assertEquals("The player saved the cat.", entries.single().content["fact"])
        assertEquals("npc:mira", server.calls.last { it.first == "memory/read" }.second.getString("key"))
        ai.memoryClear("npc:mira")
        ai.memoryWrite("npc:mira", "x", expiresInDays = 0)
        val w = server.calls.last { it.first == "memory/write" }.second
        assertEquals("x", w.getString("fact"))
        assertEquals(0, w.getInt("expiresInDays"))
    }

    @Test
    fun theServicesReasonRidesOnTheException() {
        val e = UmicatException.fromStatus(403, "memory needs a signed-in player", "memory_needs_player")
        assertEquals(UmicatException.Code.FORBIDDEN, e.code)
        assertEquals("memory_needs_player", e.reason)
        assertNull(UmicatException.fromStatus(403, "no").reason)
    }
}
