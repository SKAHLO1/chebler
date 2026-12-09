package app.chebler.core

import java.math.BigInteger

/** Mirror of spec/canonical-encoding.md, checked against spec/golden in unit tests. */
data class Terms(
    val programId: String,
    val offerId: String,
    val sponsor: String,
    val contributor: String,
    val reviewer: String,
    val projectMint: String,
    val stableMint: String,
    val projectAmount: String,
    val stableAmount: String,
    val fallbackStableAmount: String,
    val acceptDeadline: String,
    val deliverDeadline: String,
    val reviewDuration: String,
    val disputeDuration: String,
    val evidencePolicyHash: String,
)

data class EvidencePolicy(val retentionDays: Long, val maxBytes: String, val mimeTypes: List<String>, val briefDigest: String)

object Canonical {
    private val TERMS_DOMAIN = "CHEBLER_TERMS_V1".toByteArray(Charsets.US_ASCII)
    private val POLICY_DOMAIN = "CHEBLER_EVIDENCE_POLICY_V1".toByteArray(Charsets.US_ASCII)

    private fun hex(h: String, n: Int): ByteArray = h.hexToBytes().also { require(it.size == n) { "expected $n bytes" } }
    private fun i64(s: String): Long {
        require(Regex("^-?[0-9]{1,19}$").matches(s)) { "not an integer" }
        return BigInteger(s).also { require(it.bitLength() < 64) { "i64 out of range" } }.toLong()
    }

    fun termsPreimage(t: Terms): ByteArray {
        val w = LeWriter()
            .bytes(TERMS_DOMAIN).u16(1)
            .bytes(Pubkey.of(t.programId).bytes)
            .bytes(hex(t.offerId, 16))
            .bytes(Pubkey.of(t.sponsor).bytes)
            .bytes(Pubkey.of(t.contributor).bytes)
            .bytes(Pubkey.of(t.reviewer).bytes)
            .bytes(Pubkey.of(t.projectMint).bytes)
            .bytes(Pubkey.of(t.stableMint).bytes)
            .u64(Units.parseBase(t.projectAmount))
            .u64(Units.parseBase(t.stableAmount))
            .u64(Units.parseBase(t.fallbackStableAmount))
            .i64(i64(t.acceptDeadline))
            .i64(i64(t.deliverDeadline))
            .i64(i64(t.reviewDuration))
            .i64(i64(t.disputeDuration))
            .bytes(hex(t.evidencePolicyHash, 32))
        return w.toByteArray().also { check(it.size == 314) }
    }

    fun termsHash(t: Terms): String = sha256(termsPreimage(t)).toHex()

    fun policyPreimage(p: EvidencePolicy): ByteArray {
        val w = LeWriter().bytes(POLICY_DOMAIN).u32(p.retentionDays).u64(Units.parseBase(p.maxBytes)).u16(p.mimeTypes.size)
        p.mimeTypes.forEach { m -> m.toByteArray(Charsets.UTF_8).let { w.u16(it.size).bytes(it) } }
        return w.bytes(hex(p.briefDigest, 32)).toByteArray()
    }

    fun policyHash(p: EvidencePolicy): String = sha256(policyPreimage(p)).toHex()
}
