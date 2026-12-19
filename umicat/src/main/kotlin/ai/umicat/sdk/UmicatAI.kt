package ai.umicat.sdk

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.lang.ref.WeakReference
import java.net.URL

/**
 * The umicat AI service client for Android (ADR-069 / ADR-071).
 *
 * A game built elsewhere calls a umicat AI service over HTTPS: sign in, get a
 * short-lived token, then [act] / [complete]. No model key ships in the app.
 * On Android the sign-in proves the caller is this app with **Play Integrity**
 * over a server-issued nonce; the SDK holds no secret.
 *
 * ```kotlin
 * val ai = UmicatAI(context, projectId = "svc-123")
 * val reply = ai.act(ActRequest(playbook = "suspect"))
 * println(reply.say)
 * ```
 */
class UmicatAI internal constructor(
    private val appContext: Context?,
    private val activityRef: WeakReference<Activity>?,
    var projectId: String,
    var baseUrl: String,
    transport: Transport?,
    integrity: IntegrityTokenSource?,
    identitySourceFor: ((PlayerIdentity.PlayGames) -> PlayerIdentitySource)?,
) {
    /**
     * @param context any Context. Pass an Activity if you use
     *   [PlayerIdentity.PlayGames] without its own `activity` provider — it is
     *   held weakly; only its application context is kept otherwise.
     */
    constructor(
        context: Context,
        projectId: String,
        baseUrl: String = "https://api.umicat.ai",
    ) : this(
        context.applicationContext,
        (context as? Activity)?.let { WeakReference(it) },
        projectId, baseUrl, null, null, null,
    )

    private val transport: Transport = transport ?: Transport { id, path, query, body, bearer ->
        httpPost(id, path, query, body, bearer)
    }
    private val integrity: IntegrityTokenSource = integrity ?: IntegrityTokenSource { nonce ->
        PlayIntegrityProvider.token(requireNotNull(appContext), nonce, cloudProjectNumber)
    }
    private val identitySourceFor: (PlayerIdentity.PlayGames) -> PlayerIdentitySource =
        identitySourceFor ?: { pg ->
            PlayGamesIdentitySource.create(pg.serverClientId, pg.activity ?: { activityRef?.get() })
        }

    /** A umicat personal access token for developing without Play Integrity (dev only). */
    var devToken: String? = null
    /** Dev session only: call the unreleased playbooks in the workspace. */
    var useDrafts: Boolean = false
    /** Dev session only: a made-up reply, no model call, never billed. */
    var fakeReplies: Boolean = false
    /** Optional Play Integrity cloud project number (usually inferred for Play apps). */
    var cloudProjectNumber: Long? = null

    /**
     * Prove who the player is at sign-in (opt-in; default [PlayerIdentity.None]
     * keeps sessions anonymous). Takes effect at the next sign-in. Not used by
     * developer sessions ([devToken]).
     */
    var playerIdentity: PlayerIdentity = PlayerIdentity.None
        set(value) {
            if (value !== field) { field = value; identitySource = null }
        }

    val isDevSession: Boolean get() = devToken != null

    /**
     * The player id of the current session, as the server counts usage:
     * `pgs:<playerId>` with Play Games identity, `anon:google:<random>` without,
     * `dev:<userId>` in a developer session. Null until the first sign-in.
     */
    var currentPlayerId: String? = null
        private set

    private var token: String? = null
    private var tokenExpiryMs: Long = 0
    private var identitySource: PlayerIdentitySource? = null

    fun configure(projectId: String, playerIdentity: PlayerIdentity = this.playerIdentity) {
        this.projectId = projectId
        this.playerIdentity = playerIdentity
    }

    // ── the calls ──────────────────────────────────────────────────────────

    suspend fun act(request: ActRequest): ActResponse {
        val query = buildList {
            if (isDevSession) {
                if (useDrafts) add("playbooks=draft")
                if (fakeReplies) add("fake=1")
            }
        }
        return parseAct(call("act", query, actJson(request)))
    }

    /**
     * Run a task: a prompt you wrote in the AI service project
     * (`public/tasks/<name>.md`), by name, with the values it declares. The app
     * never sends the prompt.
     *
     *     val out = ai.task("name_item", mapOf("rarity" to "rare", "level" to 12))
     *
     * Values are strings and numbers. A value that does not fit what the task
     * declares throws with status 400 and a message naming the variable; no model
     * is called. A task whose output is `one-of` answers with one of its choices,
     * or `ok == false` and no text when the model's answer was none of them.
     */
    suspend fun task(name: String, variables: Map<String, Any> = emptyMap()): CompleteResponse {
        val query = buildList {
            if (isDevSession && useDrafts) add("tasks=draft")
            if (isDevSession && fakeReplies) add("fake=1")
        }
        val vars = JSONObject()
        for ((k, v) in variables) {
            require(v is String || v is Number || v is Boolean) { "task variable \"$k\" must be a string or a number" }
            vars.put(k, v)
        }
        val json = call("task", query, JSONObject().put("task", name).put("variables", vars))
        // one-of with no matching choice: the server answers ok:false and no text.
        return CompleteResponse(json.optBoolean("ok", true), optStr(json, "text"), model(json), json.optBoolean("truncated"))
    }

    /**
     * A completion whose PROMPT the app supplies. A released app gets 403 from
     * this unless the project's owner turned on "Accept prompts written in the
     * game" — use [task] instead. It always works in a developer session.
     */
    suspend fun complete(request: CompleteRequest): CompleteResponse {
        val query = if (isDevSession && fakeReplies) listOf("fake=1") else emptyList()
        val body = JSONObject().put("prompt", request.prompt)
        request.system?.let { body.put("system", it) }
        request.maxTokens?.let { body.put("maxTokens", it) }
        request.depth?.let { body.put("depth", it) }
        val json = call("complete", query, body)
        return CompleteResponse(json.optBoolean("ok"), optStr(json, "text"), model(json), json.optBoolean("truncated"))
    }

    // ── memory (ADR-078, 0.5.0) ──────────────────────────────────────────────
    //  Put `memory = UmicatMemoryOption(...)` on an ActRequest to read and store a
    //  conversation; these four manage this player's memories directly.

    /** This player's memories. */
    suspend fun memoryList(): List<UmicatMemoryKey> {
        val arr = call("memory/list", emptyList(), JSONObject()).optJSONArray("memories")
        return buildList {
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(UmicatMemoryKey(o.getString("key"), o.optLong("chars"), o.optInt("entries"),
                    optStr(o, "expiresAt"), optStr(o, "updatedAt")))
            }
        }
    }

    /** What one memory holds, oldest first. */
    suspend fun memoryRead(key: String): List<UmicatMemoryEntry> {
        val arr = call("memory/read", emptyList(), JSONObject().put("key", key)).optJSONArray("entries")
        return buildList {
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(UmicatMemoryEntry(o.getString("kind"), o.optJSONObject("content")?.let(::jsonToMap) ?: emptyMap(), optStr(o, "at")))
            }
        }
    }

    /** Forget one memory of this player. */
    suspend fun memoryClear(key: String) {
        call("memory/clear", emptyList(), JSONObject().put("key", key))
    }

    /** Write a fact into a memory ("The player saved the cat."); the character hears it as
     *  the game speaking. [expiresInDays]: null keeps the memory's expiry, 0 = never. */
    suspend fun memoryWrite(key: String, fact: String, expiresInDays: Int? = null) {
        val body = JSONObject().put("key", key).put("fact", fact)
        expiresInDays?.let { body.put("expiresInDays", it) }
        call("memory/write", emptyList(), body)
    }

    /** Sign in now. Normally unnecessary — the first call signs in and a 401 renews. */
    suspend fun signIn() = ensureToken(force = true)

    // ── sign-in ──────────────────────────────────────────────────────────────

    private suspend fun call(path: String, query: List<String>, body: JSONObject): JSONObject {
        ensureToken(force = false)
        return try {
            postJson(path, query, body, token)
        } catch (e: UmicatException) {
            if (e.code == UmicatException.Code.UNAUTHORIZED) {
                // The token expired or was rejected: sign in again and retry once.
                ensureToken(force = true)
                postJson(path, query, body, token)
            } else throw e
        }
    }

    private suspend fun ensureToken(force: Boolean) {
        if (projectId.isBlank()) {
            throw UmicatException(UmicatException.Code.NOT_CONFIGURED, 0, "set projectId first")
        }
        if (!force && token != null && tokenExpiryMs - System.currentTimeMillis() > 30_000) return
        val session = if (isDevSession) devSignIn() else playSignIn()
        token = session.getString("token")
        tokenExpiryMs = session.getLong("expiresAt")
        currentPlayerId = optStr(session, "steamId")
    }

    private suspend fun devSignIn(): JSONObject =
        postJson("dev/session", emptyList(), JSONObject(), devToken)

    private suspend fun playSignIn(): JSONObject {
        // Identity first: a fresh single-use code every sign-in (including the
        // re-sign-in after a 401). A proof that fails throws here — it is never
        // dropped to an anonymous session.
        val proof = identityProof()
        val nonce = postJson("google/nonce", emptyList(), JSONObject(), null).getString("nonce")
        val integrityToken = integrity.token(nonce)
        val body = JSONObject().put("nonce", nonce).put("integrityToken", integrityToken)
        proof?.let { body.put("identity", JSONObject().put("type", it.type).put("authCode", it.authCode)) }
        return postJson("google/session", emptyList(), body, null)
    }

    private suspend fun identityProof(): IdentityProof? {
        val pg = playerIdentity as? PlayerIdentity.PlayGames ?: return null
        val source = identitySource ?: identitySourceFor(pg).also { identitySource = it }
        return source.proof()
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────

    private suspend fun postJson(path: String, query: List<String>, body: JSONObject, bearer: String?): JSONObject =
        transport.post(projectId, path, query, body, bearer)

    private suspend fun httpPost(id: String, path: String, query: List<String>, body: JSONObject, bearer: String?): JSONObject =
        withContext(Dispatchers.IO) {
            val qs = if (query.isEmpty()) "" else "?" + query.joinToString("&")
            val conn = URL("$baseUrl/ext/v1/ai-services/$id/$path$qs").openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                bearer?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val text = stream.bufferedReader().use { it.readText() }
                if (status !in 200..299) {
                    throw UmicatException.fromStatus(status, messageFrom(text) ?: "request failed", reasonFrom(text))
                }
                if (text.isBlank()) JSONObject() else JSONObject(text)
            } catch (e: UmicatException) {
                throw e
            } catch (e: Exception) {
                throw UmicatException(UmicatException.Code.TRANSPORT, 0, e.message ?: "request failed")
            } finally {
                conn.disconnect()
            }
        }

    private fun reasonFrom(text: String): String? = runCatching {
        JSONObject(text).optString("code").ifBlank { null }
    }.getOrNull()

    private fun messageFrom(text: String): String? = runCatching {
        val o = JSONObject(text)
        o.optString("message").ifBlank { o.optString("error") }.ifBlank { null }
    }.getOrNull()

    // ── JSON helpers ───────────────────────────────────────────────────────

    private fun actJson(r: ActRequest): JSONObject {
        val o = JSONObject().put("playbook", r.playbook)
        r.observation?.let { o.put("observation", JSONObject(it)) }
        r.history?.let { h ->
            o.put("history", JSONArray().apply {
                h.forEach { put(JSONObject().put("from", it.from).put("text", it.text)) }
            })
        }
        r.actions?.let { a ->
            o.put("actions", JSONArray().apply {
                a.forEach { d ->
                    put(JSONObject().put("name", d.name).apply {
                        d.description?.let { put("description", it) }
                        argsJson(d)?.let { put("args", it) }
                        if (d.required) put("required", true)
                    })
                }
            })
        }
        r.memory?.let { m ->
            o.put("memory", JSONObject().apply {
                put("key", m.key)
                m.readMaxChars?.let { put("read", JSONObject().put("maxChars", it)) }
                if (m.write) put("write", true)
                m.expiresInDays?.let { put("expiresInDays", it) }
            })
        }
        r.options?.let { op ->
            o.put("options", JSONObject().apply {
                op.model?.let { put("model", it) }
                op.maxTokens?.let { put("maxTokens", it) }
                op.temperature?.let { put("temperature", it) }
                op.depth?.let { put("depth", it) }
            })
        }
        return o
    }

    /** `args` and `argLimits` as the service reads them: a type name, or an object with limits. */
    private fun argsJson(d: UmicatActionDef): JSONObject? {
        if (d.args == null && d.argLimits == null) return null
        val o = JSONObject()
        d.args?.forEach { (k, v) -> o.put(k, v) }
        d.argLimits?.forEach { (k, spec) ->
            o.put(k, JSONObject().apply {
                (spec.type ?: d.args?.get(k))?.let { put("type", it) }
                spec.oneOf?.let { put("enum", JSONArray(it)) }
                spec.min?.let { put("min", it) }
                spec.max?.let { put("max", it) }
            })
        }
        return o
    }

    private fun parseAct(json: JSONObject): ActResponse {
        val doArr = json.optJSONArray("do")
        val actions = buildList {
            if (doArr != null) for (i in 0 until doArr.length()) {
                val a = doArr.getJSONObject(i)
                add(UmicatActionCall(a.getString("name"), a.optJSONObject("args")?.let(::jsonToMap)))
            }
        }
        val rejArr = json.optJSONArray("rejected")
        val rejected = buildList {
            if (rejArr != null) for (i in 0 until rejArr.length()) {
                val a = rejArr.getJSONObject(i)
                add(UmicatRejectedCall(a.getString("name"), a.optJSONObject("args")?.let(::jsonToMap), a.optString("reason")))
            }
        }
        val missArr = json.optJSONArray("missing")
        val missing = buildList { if (missArr != null) for (i in 0 until missArr.length()) add(missArr.getString(i)) }
        val memory = json.optJSONObject("memory")?.let { UmicatMemoryResult(it.optInt("attachedChars"), it.optBoolean("stored")) }
        return ActResponse(json.optBoolean("ok"), optStr(json, "say"), actions, model(json), json.optBoolean("truncated"), rejected, missing, memory)
    }

    private fun model(json: JSONObject): String? = json.optJSONObject("usage")?.let { optStr(it, "model") }

    private fun optStr(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.optString(key)

    private fun jsonToMap(o: JSONObject): Map<String, Any?> =
        o.keys().asSequence().associateWith { k -> o.get(k).let { if (it == JSONObject.NULL) null else it } }
}
