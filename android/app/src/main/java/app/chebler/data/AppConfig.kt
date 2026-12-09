package app.chebler.data

import app.chebler.core.Pubkey
import org.json.JSONObject

data class MintMapping(
    val role: String,
    val label: String,
    val symbol: String,
    val devnetMint: String,
    val decimals: Int,
    val referenceMint: String,
    val referenceSymbol: String,
)

/** Versioned environment configuration (config/devnet.json, bundled as an asset). */
data class AppConfig(
    val configVersion: String,
    val cluster: String,
    val rpcUrl: String,
    val programId: Pubkey,
    val configAdmin: Pubkey,
    val authDomain: String,
    val explorerBase: String,
    val mints: List<MintMapping>,
    val retentionDays: Long,
    val maxEvidenceBytes: String,
    val evidenceMimeTypes: List<String>,
) {
    val stable: MintMapping? get() = mints.firstOrNull { it.role == "stable" && it.devnetMint.isNotEmpty() }
    val project: MintMapping? get() = mints.firstOrNull { it.role == "project" && it.devnetMint.isNotEmpty() }

    fun mapping(devnetMint: String): MintMapping? = mints.firstOrNull { it.devnetMint == devnetMint && it.devnetMint.isNotEmpty() }

    fun explorerTx(sig: String) = "$explorerBase/tx/$sig?cluster=$cluster"
    fun explorerAddress(a: String) = "$explorerBase/address/$a?cluster=$cluster"

    companion object {
        fun parse(text: String, rpcOverride: String? = null): AppConfig {
            val j = JSONObject(text)
            val m = j.getJSONArray("mints")
            val ev = j.getJSONObject("evidencePolicy")
            return AppConfig(
                configVersion = j.getString("configVersion"),
                cluster = j.getString("cluster"),
                rpcUrl = rpcOverride?.takeIf { it.isNotBlank() } ?: j.getString("rpcUrl"),
                programId = Pubkey.of(j.getString("programId")),
                configAdmin = Pubkey.of(j.getString("configAdmin")),
                authDomain = j.getString("authDomain"),
                explorerBase = j.getString("explorerBase"),
                mints = List(m.length()) { i ->
                    val o = m.getJSONObject(i)
                    val ref = o.getJSONObject("mainnetReference")
                    MintMapping(o.getString("role"), o.getString("label"), o.getString("symbol"), o.optString("devnetMint"),
                        o.getInt("decimals"), ref.getString("mint"), ref.getString("symbol"))
                },
                retentionDays = ev.getLong("retentionDays"),
                maxEvidenceBytes = ev.get("maxBytes").toString(),
                evidenceMimeTypes = ev.getJSONArray("mimeTypes").let { a -> List(a.length()) { a.getString(it) } },
            )
        }
    }
}
