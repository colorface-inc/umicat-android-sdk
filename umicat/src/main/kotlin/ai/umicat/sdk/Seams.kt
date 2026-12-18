package ai.umicat.sdk

import org.json.JSONObject

/** POST a JSON body to `/ext/v1/ai-services/{projectId}/{path}`; non-2xx throws [UmicatException]. */
internal fun interface Transport {
    suspend fun post(projectId: String, path: String, query: List<String>, body: JSONObject, bearer: String?): JSONObject
}

/** A Play Integrity token over the server nonce. */
internal fun interface IntegrityTokenSource {
    suspend fun token(nonce: String): String
}
