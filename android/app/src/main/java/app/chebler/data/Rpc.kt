package app.chebler.data

import app.chebler.core.Pubkey
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

data class ChainAccount(val owner: Pubkey, val data: ByteArray, val lamports: Long, val slot: Long)
data class Blockhash(val blockhash: String, val lastValidBlockHeight: Long)
data class SigStatus(val confirmation: String?, val err: String?, val slot: Long?)

/** Minimal Solana JSON-RPC client. Reads never need a session or the Chebler API. */
open class Rpc(private val url: String) {
    private val ids = AtomicLong()

    private suspend fun call(method: String, params: JSONArray, fast: Boolean = false, timeoutMs: Int = 30_000): JSONObject {
        val req = JSONObject().put("jsonrpc", "2.0").put("id", ids.incrementAndGet()).put("method", method).put("params", params)
        // The public devnet endpoint rate-limits bursts (HTTP 429). Every call here is safe to repeat (reads,
        // or re-sending the same signed transaction), so back off and try again before giving up.
        var wait = if (fast) 300L else 1_000L
        repeat(3) {
            try { return once(req, timeoutMs) } catch (e: HttpException) {
                if (!isRateLimit(e)) throw e
                kotlinx.coroutines.delay((e.retryAfterSec?.times(1_000L) ?: wait).coerceAtMost(8_000L))
                wait *= 2
            }
        }
        return once(req, timeoutMs)
    }

    private suspend fun once(req: JSONObject, timeoutMs: Int): JSONObject {
        val res = httpJson("POST", url, req, timeoutMs = timeoutMs)
        res.optJSONObject("error")?.let { throw HttpException(200, "rpc_${it.optInt("code")}", it.optString("message")) }
        return res
    }

    private fun isRateLimit(e: HttpException) =
        e.status == 429 || e.message.contains("Too many requests", ignoreCase = true)

    open suspend fun getAccount(key: Pubkey, commitment: String = "confirmed"): ChainAccount? {
        val r = call("getAccountInfo", JSONArray().put(key.base58).put(JSONObject().put("encoding", "base64").put("commitment", commitment)))
            .getJSONObject("result")
        val v = r.optJSONObject("value") ?: return null
        val data = Base64.getDecoder().decode(v.getJSONArray("data").getString(0))
        return ChainAccount(Pubkey.of(v.getString("owner")), data, v.getLong("lamports"), r.getJSONObject("context").getLong("slot"))
    }

    /** Several accounts in one request, in order; null where an account does not exist. */
    open suspend fun getAccounts(keys: List<Pubkey>): List<ChainAccount?> {
        val r = call("getMultipleAccounts", JSONArray().put(JSONArray(keys.map { it.base58 }))
            .put(JSONObject().put("encoding", "base64").put("commitment", "confirmed"))).getJSONObject("result")
        val slot = r.getJSONObject("context").getLong("slot")
        val v = r.getJSONArray("value")
        return List(v.length()) { i ->
            v.optJSONObject(i)?.let { ChainAccount(Pubkey.of(it.getString("owner")), Base64.getDecoder().decode(it.getJSONArray("data").getString(0)), it.getLong("lamports"), slot) }
        }
    }

    open suspend fun getLatestBlockhash(): Blockhash {
        val v = call("getLatestBlockhash", JSONArray().put(JSONObject().put("commitment", "confirmed")), fast = true, timeoutMs = 4_000).getJSONObject("result").getJSONObject("value")
        return Blockhash(v.getString("blockhash"), v.getLong("lastValidBlockHeight"))
    }

    open suspend fun getBlockHeight(): Long =
        call("getBlockHeight", JSONArray().put(JSONObject().put("commitment", "confirmed"))).getLong("result")

    open suspend fun getBalance(key: Pubkey): Long =
        call("getBalance", JSONArray().put(key.base58).put(JSONObject().put("commitment", "confirmed"))).getJSONObject("result").getLong("value")

    /** SPL token balance in base units, or null when the token account does not exist. */
    open suspend fun getTokenBalance(ata: Pubkey): BigInteger? {
        val r = runCatching {
            call("getTokenAccountBalance", JSONArray().put(ata.base58).put(JSONObject().put("commitment", "confirmed")))
        }.getOrElse { e -> if (e is HttpException && e.code.startsWith("rpc_")) return null else throw e }
        return BigInteger(r.getJSONObject("result").getJSONObject("value").getString("amount"))
    }

    open suspend fun sendTransaction(wire: ByteArray): String =
        // No preflight: the transaction is checked on the device before and after the wallet signs, and a
        // signed transaction is only valid for about a minute. The public devnet endpoint's simulation often
        // runs on a lagging node and reports a still-valid blockhash as missing; the real outcome comes from
        // getSignatureStatuses while tracking.
        call("sendTransaction", JSONArray().put(Base64.getEncoder().encodeToString(wire))
            .put(JSONObject().put("encoding", "base64").put("skipPreflight", true).put("maxRetries", 5)), fast = true).getString("result")

    open suspend fun getSignatureStatus(sig: String): SigStatus? {
        val v = call("getSignatureStatuses", JSONArray().put(JSONArray().put(sig)).put(JSONObject().put("searchTransactionHistory", true)))
            .getJSONObject("result").getJSONArray("value")
        val s = v.optJSONObject(0) ?: return null
        return SigStatus(s.str("confirmationStatus"), if (s.isNull("err")) null else s.get("err").toString(), s.optLong("slot"))
    }
}
