package ai.umicat.sdk

import android.content.Context
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.IntegrityTokenRequest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Wraps Play Integrity's classic request: an integrity token over the
 * server-issued nonce. The token is the encrypted+signed verdict the server
 * decrypts with the project's own response keys (ADR-071) — this side holds no
 * secret. `cloudProjectNumber` is optional for apps distributed on Play.
 */
internal object PlayIntegrityProvider {

    suspend fun token(context: Context, nonce: String, cloudProjectNumber: Long?): String =
        suspendCancellableCoroutine { cont ->
            val manager = IntegrityManagerFactory.create(context.applicationContext)
            val builder = IntegrityTokenRequest.builder().setNonce(nonce)
            if (cloudProjectNumber != null) builder.setCloudProjectNumber(cloudProjectNumber)
            manager.requestIntegrityToken(builder.build())
                .addOnSuccessListener { response -> cont.resume(response.token()) }
                .addOnFailureListener { e ->
                    cont.resumeWithException(
                        UmicatException(
                            UmicatException.Code.ATTESTATION_UNAVAILABLE, 0,
                            "Play Integrity could not produce a token: ${e.message}"
                        )
                    )
                }
        }
}
