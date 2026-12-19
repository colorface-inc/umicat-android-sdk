package ai.umicat.sdk

/**
 * The reasons a call can fail. [status] is the HTTP status the service gave
 * (0 for a client-side problem); [message] is the sentence it returned. The
 * [code] groups them so game code can branch without matching strings.
 */
class UmicatException(
    val code: Code,
    val status: Int,
    message: String,
    /** The service's own reason when it gives one (`feature_not_enabled`,
     *  `memory_needs_player`, `memory_not_configured`, …); null otherwise. */
    val reason: String? = null,
) : Exception(message) {

    enum class Code {
        NOT_CONFIGURED,           // the project id was never set
        ATTESTATION_UNAVAILABLE,  // Play Integrity could not produce a token
        IDENTITY_UNAVAILABLE,     // PlayerIdentity.PlayGames opted in, but no proof could be made (no Activity, no library, or no auth code while signed in)
        BAD_REQUEST,              // 400
        UNAUTHORIZED,             // 401 — token/attestation refused; the SDK already retried once
        PAYMENT_REQUIRED,         // 402 — the developer's budget or credits are out
        FORBIDDEN,                // 403 — app access off, or the device failed integrity
        NOT_FOUND,                // 404 — no such service, or the playbook isn't in the release
        CONFLICT,                 // 409 — nothing released, or a nonce already used
        RATE_LIMITED,             // 429 — back off; handle it in-fiction
        UPSTREAM,                 // 502 — the developer's model key/provider was refused
        TRANSPORT,                // the request never reached the service
        SERVER,                   // any other non-2xx
    }

    companion object {
        fun fromStatus(status: Int, message: String, reason: String? = null): UmicatException {
            val code = when (status) {
                400 -> Code.BAD_REQUEST
                401 -> Code.UNAUTHORIZED
                402 -> Code.PAYMENT_REQUIRED
                403 -> Code.FORBIDDEN
                404 -> Code.NOT_FOUND
                409 -> Code.CONFLICT
                429 -> Code.RATE_LIMITED
                502 -> Code.UPSTREAM
                else -> Code.SERVER
            }
            return UmicatException(code, status, message, reason)
        }
    }
}
