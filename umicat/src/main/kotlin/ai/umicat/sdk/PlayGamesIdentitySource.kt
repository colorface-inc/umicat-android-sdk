package ai.umicat.sdk

import android.app.Activity
import com.google.android.gms.games.PlayGames
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The only file that touches Play Games Services v2. The dependency is
 * `compileOnly`, so this class must not be loaded unless the game opted in with
 * [PlayerIdentity.PlayGames] — [create] checks the classes are really there and
 * fails with a sentence instead of a NoClassDefFoundError.
 */
internal class PlayGamesIdentitySource private constructor(
    private val serverClientId: String,
    private val activity: () -> Activity?,
) : PlayerIdentitySource {

    override suspend fun proof(): IdentityProof? {
        val act = activity() ?: throw unavailable(
            "PlayerIdentity.PlayGames needs an Activity: pass one to UmicatAI or to PlayGames(activity = ...)"
        )
        val client = PlayGames.getGamesSignInClient(act)
        val authenticated = suspendCancellableCoroutine { cont ->
            client.isAuthenticated()
                .addOnSuccessListener { cont.resume(it.isAuthenticated) }
                .addOnFailureListener { e -> cont.resumeWithException(unavailable("Play Games could not report sign-in state: ${e.message}")) }
        }
        if (!authenticated) return null
        // A code is single-use: request a NEW one for every umicat sign-in.
        val code = suspendCancellableCoroutine<String> { cont ->
            client.requestServerSideAccess(serverClientId, /* forceRefreshToken = */ false)
                .addOnSuccessListener { cont.resume(it) }
                .addOnFailureListener { e ->
                    cont.resumeWithException(unavailable("Play Games is signed in but gave no server auth code: ${e.message}"))
                }
        }
        if (code.isBlank()) throw unavailable("Play Games is signed in but gave an empty server auth code")
        return IdentityProof("playgames", code)
    }

    companion object {
        fun create(serverClientId: String, activity: () -> Activity?): PlayerIdentitySource {
            val present = runCatching {
                Class.forName("com.google.android.gms.games.PlayGames")
            }.isSuccess
            if (!present) throw unavailable(
                "PlayerIdentity.PlayGames needs com.google.android.gms:play-services-games-v2 in your app's dependencies"
            )
            return PlayGamesIdentitySource(serverClientId, activity)
        }

        private fun unavailable(msg: String) =
            UmicatException(UmicatException.Code.IDENTITY_UNAVAILABLE, 0, msg)
    }
}
