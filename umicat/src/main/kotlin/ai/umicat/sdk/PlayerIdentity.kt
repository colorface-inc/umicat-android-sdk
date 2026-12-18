package ai.umicat.sdk

import android.app.Activity

/**
 * Who the player is, proven to the server at sign-in so usage can be counted
 * and limited per player. Opt-in: the default [None] signs in anonymously
 * (`steamId = anon:google:<random>`), exactly as before.
 *
 * The SDK never shows sign-in UI. The game owns the Play Games flow
 * (`PlayGamesSdk.initialize`, the automatic sign-in, the "Sign in" button);
 * at each umicat sign-in the SDK only asks whether the player is already
 * authenticated and, if so, requests a fresh one-time server auth code.
 */
sealed class PlayerIdentity {

    /** No player identity: the session is anonymous. */
    object None : PlayerIdentity()

    /**
     * Play Games Services v2. When the player is signed in to Play Games, the
     * session carries a one-time server auth code and the player id becomes
     * `pgs:<playerId>`. When they are not, the SDK signs in without identity and
     * the server applies your "unidentified players" setting (it may refuse with
     * 403 — a [UmicatException] with code `FORBIDDEN` and the server's sentence).
     *
     * Requires `com.google.android.gms:play-services-games-v2` in your app; the
     * SDK does not bring it in.
     *
     * @param serverClientId your OAuth **Web application** client id — the same
     *   one entered in umicat's Client access → Player sign-in.
     * @param activity the Activity Play Games should use. When omitted, the
     *   Activity passed to [UmicatAI]'s constructor is used (held weakly); if
     *   neither is available sign-in fails with `IDENTITY_UNAVAILABLE`.
     */
    class PlayGames(
        val serverClientId: String,
        val activity: (() -> Activity?)? = null,
    ) : PlayerIdentity()
}

/** The identity proof attached to the session body, or null for none. */
internal data class IdentityProof(val type: String, val authCode: String)

/**
 * Seam over Play Games so tests can fake it. [proof] returns null when the
 * player is not authenticated, and THROWS when they are but no code could be
 * obtained — a failing proof is refused, never silently downgraded.
 */
internal interface PlayerIdentitySource {
    suspend fun proof(): IdentityProof?
}
