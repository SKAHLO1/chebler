package app.chebler.data

import app.chebler.core.Terms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A Firebase session bound to one wallet. */
data class Session(val wallet: String, val idToken: String, val refreshToken: String, val expiresAtMs: Long)

/**
 * Client for the Chebler Express API. Everything here is optional for payment
 * rights: claims, fallback and refunds can be built locally from chain state.
 */
class Api(private val baseUrl: String, private val firebaseWebApiKey: String) {
    val configured: Boolean get() = baseUrl.isNotBlank()

    private fun u(path: String) = baseUrl.trimEnd('/') + path
    private fun auth(s: Session) = mapOf("authorization" to "Bearer ${s.idToken}")
    private fun need() { if (!configured) throw HttpException(0, "api_not_configured", "This build has no Chebler API; chain-only mode") }

    // -------------------------------------------------------------- auth
    data class Challenge(val nonce: String, val message: String, val expiresAt: String)

    /** An address-less Sign-In-With-Solana challenge: the wallet builds and signs the message while connecting. */
    suspend fun signInChallenge(): app.chebler.wallet.SignInRequest {
        need()
        val j = httpJson("POST", u("/auth/challenge"), JSONObject(), timeoutMs = 45_000, retryOnTimeout = true)
        val f = j.getJSONObject("siws")
        return app.chebler.wallet.SignInRequest(
            domain = f.getString("domain"), uri = f.getString("uri"), statement = f.getString("statement"),
            version = f.getString("version"), chainId = f.getString("chainId"), nonce = f.getString("nonce"),
            issuedAt = f.getString("issuedAt"), expirationTime = f.getString("expirationTime"),
        )
    }

    /** Wakes the API if its host has put it to sleep. Errors are ignored; the real call reports them. */
    suspend fun warmUp() {
        if (!configured) return
        runCatching { httpJson("GET", u("/health"), timeoutMs = 60_000, retryOnTimeout = false) }
    }

    suspend fun challenge(address: String): Challenge {
        need()
        // A challenge is a fresh nonce each time, so a slow first attempt is safe to repeat.
        val j = httpJson("POST", u("/auth/challenge"), JSONObject().put("address", address), timeoutMs = 45_000, retryOnTimeout = true)
        return Challenge(j.getString("nonce"), j.getString("message"), j.getString("expiresAt"))
    }

    /** Verify a signed challenge, then exchange the custom token for a Firebase ID token. */
    suspend fun verify(address: String, nonce: String, signatureB58: String, now: Long, signedMessage: ByteArray? = null): Session {
        // Not retried: the nonce is single-use, so a repeat after a lost reply would be refused.
        val body = JSONObject().put("address", address).put("nonce", nonce).put("signature", signatureB58)
        signedMessage?.let { body.put("signedMessage", java.util.Base64.getEncoder().encodeToString(it)) }
        val j = httpJson("POST", u("/auth/verify"), body, timeoutMs = 60_000)
        val t = httpJson("POST", "https://identitytoolkit.googleapis.com/v1/accounts:signInWithCustomToken?key=$firebaseWebApiKey",
            JSONObject().put("token", j.getString("token")).put("returnSecureToken", true))
        return Session(address, t.getString("idToken"), t.getString("refreshToken"), now + t.getString("expiresIn").toLong() * 1000)
    }

    suspend fun refresh(s: Session, now: Long): Session {
        val t = httpJson("POST", "https://securetoken.googleapis.com/v1/token?key=$firebaseWebApiKey",
            JSONObject().put("grant_type", "refresh_token").put("refresh_token", s.refreshToken))
        return s.copy(idToken = t.getString("id_token"), refreshToken = t.getString("refresh_token"), expiresAtMs = now + t.getString("expires_in").toLong() * 1000)
    }

    // ------------------------------------------------------------ markets
    suspend fun market(mint: String, amount: String): JSONObject {
        need()
        return httpJson("GET", u("/markets/solana/$mint?amount=${URLEncoder.encode(amount, "UTF-8")}"))
    }

    suspend fun snapshot(s: Session, mint: String, amount: String): JSONObject =
        httpJson("POST", u("/markets/snapshots"), JSONObject().put("mint", mint).put("amount", amount), auth(s))

    // ------------------------------------------------------------- offers
    suspend fun createOffer(s: Session, body: JSONObject): JSONObject = httpJson("POST", u("/offers"), body, auth(s))
    suspend fun shareOffer(s: Session, offerId: String): JSONObject = httpJson("POST", u("/offers/$offerId/share"), JSONObject(), auth(s))
    suspend fun counter(s: Session, offerId: String, body: JSONObject): JSONObject = httpJson("POST", u("/offers/$offerId/counters"), body, auth(s))
    suspend fun offer(s: Session, offerId: String): JSONObject = httpJson("GET", u("/offers/$offerId"), null, auth(s))

    // --------------------------------------------------------- agreements
    suspend fun agreement(pda: String): JSONObject { need(); return httpJson("GET", u("/agreements/$pda")) }
    suspend fun myAgreements(s: Session): JSONObject = httpJson("GET", u("/me/agreements"), null, auth(s))
    suspend fun prepare(s: Session, pda: String, body: JSONObject): JSONObject = httpJson("POST", u("/agreements/$pda/transactions"), body, auth(s))
    suspend fun evidencePolicy(s: Session, pda: String): JSONObject = httpJson("GET", u("/agreements/$pda/evidence-policy"), null, auth(s))
    suspend fun stageEvidence(s: Session, pda: String, body: JSONObject): JSONObject = httpJson("POST", u("/agreements/$pda/evidence"), body, auth(s))
    suspend fun finalizeEvidence(s: Session, pda: String, eid: String): JSONObject =
        httpJson("POST", u("/agreements/$pda/evidence/$eid/finalize"), JSONObject(), auth(s))
    suspend fun evidence(s: Session, pda: String, eid: String): JSONObject = httpJson("GET", u("/agreements/$pda/evidence/$eid"), null, auth(s))
    suspend fun listEvidence(s: Session, pda: String): JSONObject = httpJson("GET", u("/agreements/$pda/evidence"), null, auth(s))
    suspend fun receipt(sig: String): JSONObject { need(); return httpJson("GET", u("/receipts/$sig")) }

    /** Create (or find) this wallet's durable-nonce account and return its address. */
    suspend fun createNonce(s: Session): String { need(); return httpJson("POST", u("/nonce"), JSONObject(), auth(s), timeoutMs = 60_000).getString("address") }

    /** Devnet test-token faucet: what a claim gives and when this wallet can next claim. */
    suspend fun faucetStatus(s: Session): JSONObject { need(); return httpJson("GET", u("/faucet"), null, auth(s)) }

    /** Sends the fixed test-token amounts to the signed-in wallet; at most once a day. */
    suspend fun claimFaucet(s: Session): JSONObject { need(); return httpJson("POST", u("/faucet"), JSONObject(), auth(s), timeoutMs = 60_000) }

    suspend fun registerDevice(s: Session, installationId: String, token: String, optedIn: Boolean): JSONObject =
        httpJson("POST", u("/me/devices"), JSONObject().put("installationId", installationId).put("token", token).put("optedIn", optedIn), auth(s))

    /** PUT bytes to the short-lived signed URL; the server then checks size, type and checksum. */
    suspend fun upload(url: String, headers: Map<String, String>, bytes: ByteArray, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val c = (URL(url).openConnection() as HttpURLConnection)
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes.size)
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { out ->
                var off = 0
                while (off < bytes.size) {
                    val n = minOf(64 * 1024, bytes.size - off)
                    out.write(bytes, off, n)
                    off += n
                    onProgress(off.toFloat() / bytes.size)
                }
            }
            val code = c.responseCode
            if (code !in 200..299) throw HttpException(code, "upload_failed", "Upload failed ($code); you can retry")
        } catch (e: HttpException) {
            throw e
        } catch (e: IOException) {
            throw OfflineException(e)
        } finally {
            c.disconnect()
        }
    }

    companion object {
        fun termsFrom(j: JSONObject) = Terms(
            programId = j.getString("programId"), offerId = j.getString("offerId"), sponsor = j.getString("sponsor"),
            contributor = j.getString("contributor"), reviewer = j.getString("reviewer"), projectMint = j.getString("projectMint"),
            stableMint = j.getString("stableMint"), projectAmount = j.getString("projectAmount"), stableAmount = j.getString("stableAmount"),
            fallbackStableAmount = j.getString("fallbackStableAmount"), acceptDeadline = j.get("acceptDeadline").toString(),
            deliverDeadline = j.get("deliverDeadline").toString(), reviewDuration = j.get("reviewDuration").toString(),
            disputeDuration = j.get("disputeDuration").toString(), evidencePolicyHash = j.getString("evidencePolicyHash"),
        )
    }
}
