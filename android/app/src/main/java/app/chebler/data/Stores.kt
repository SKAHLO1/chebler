package app.chebler.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Tiny key-value seam so stores are unit-testable without Android. */
interface KeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String?)
    fun keys(): Set<String>
}

class PrefsKeyValue(context: Context, name: String) : KeyValue {
    private val p = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun get(key: String): String? = p.getString(key, null)
    // commit() so a pending signature is on disk before the app can be killed
    override fun put(key: String, value: String?) { p.edit().apply { if (value == null) remove(key) else putString(key, value) }.commit() }
    override fun keys(): Set<String> = p.all.keys
}

class MemoryKeyValue : KeyValue {
    private val m = LinkedHashMap<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    override fun keys() = m.keys.toSet()
}

class SessionStore(private val kv: KeyValue) {
    fun load(wallet: String): Session? = kv.get("session:$wallet")?.let {
        val j = JSONObject(it)
        Session(j.getString("wallet"), j.getString("idToken"), j.getString("refreshToken"), j.getLong("expiresAtMs"))
    }
    fun save(s: Session) = kv.put("session:${s.wallet}", JSONObject().put("wallet", s.wallet).put("idToken", s.idToken)
        .put("refreshToken", s.refreshToken).put("expiresAtMs", s.expiresAtMs).toString())
    fun clearAll() = kv.keys().filter { it.startsWith("session:") }.forEach { kv.put(it, null) }
}

/**
 * A signed transaction we may or may not have broadcast. Saved before sending
 * so that after process death we query the signature instead of rebuilding.
 */
data class PendingTx(
    val signature: String,
    val agreement: String,
    val action: String,
    val wallet: String,
    val signedWireB64: String,
    val lastValidBlockHeight: Long,
    val createdAtMs: Long,
    val summary: String,
    /** Set when the transaction uses a durable nonce: it never expires, but dies once this account moves on. */
    val nonceAccount: String? = null,
) {
    fun toJson(): String = JSONObject().put("signature", signature).put("agreement", agreement).put("action", action).put("wallet", wallet)
        .put("signedWireB64", signedWireB64).put("lastValidBlockHeight", lastValidBlockHeight).put("createdAtMs", createdAtMs)
        .put("summary", summary).put("nonceAccount", nonceAccount).toString()

    companion object {
        fun fromJson(s: String) = JSONObject(s).let {
            PendingTx(it.getString("signature"), it.getString("agreement"), it.getString("action"), it.getString("wallet"),
                it.getString("signedWireB64"), it.getLong("lastValidBlockHeight"), it.getLong("createdAtMs"), it.optString("summary"),
                if (it.isNull("nonceAccount")) null else it.getString("nonceAccount"))
        }
    }
}

class PendingStore(private val kv: KeyValue) {
    fun save(p: PendingTx) = kv.put("pending:${p.signature}", p.toJson())
    fun remove(sig: String) = kv.put("pending:$sig", null)
    fun all(): List<PendingTx> = kv.keys().filter { it.startsWith("pending:") }.mapNotNull { k -> kv.get(k)?.let(PendingTx::fromJson) }
        .sortedBy { it.createdAtMs }
    fun forAgreement(pda: String) = all().filter { it.agreement == pda }
}

/** Last-seen chain snapshots and market views, shown (labelled as cached) when offline. */
class SnapshotCache(private val kv: KeyValue) {
    data class AgreementSnap(val address: String, val dataB64: String, val slot: Long, val observedAtMs: Long)

    fun putAgreement(s: AgreementSnap) {
        val old = getAgreement(s.address)
        if (old != null && old.slot > s.slot) return // never roll back to an older slot
        kv.put("agr:${s.address}", JSONObject().put("address", s.address).put("data", s.dataB64).put("slot", s.slot).put("observedAtMs", s.observedAtMs).toString())
        remember(s.address)
    }

    fun getAgreement(address: String): AgreementSnap? = kv.get("agr:$address")?.let {
        val j = JSONObject(it)
        AgreementSnap(j.getString("address"), j.getString("data"), j.getLong("slot"), j.getLong("observedAtMs"))
    }

    fun putMarket(mint: String, amount: String, json: JSONObject, observedAtMs: Long) =
        kv.put("mkt:$mint:$amount", JSONObject().put("view", json).put("observedAtMs", observedAtMs).toString())

    fun getMarket(mint: String, amount: String): Pair<JSONObject, Long>? = kv.get("mkt:$mint:$amount")?.let {
        val j = JSONObject(it); j.getJSONObject("view") to j.getLong("observedAtMs")
    }

    /** Agreements opened on this device, so the inbox works without the index. */
    fun known(): List<String> = kv.get("known")?.let { s -> JSONArray(s).let { a -> List(a.length()) { a.getString(it) } } } ?: emptyList()

    fun remember(address: String) {
        val list = (listOf(address) + known().filter { it != address }).take(50)
        kv.put("known", JSONArray(list).toString())
    }
}
