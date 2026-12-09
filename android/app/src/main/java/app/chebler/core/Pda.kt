package app.chebler.core

import java.math.BigInteger

/**
 * Program-derived addresses. A PDA must NOT be a valid ed25519 point; this is
 * the standard point-decompression check used by the Solana runtime.
 */
object Ed25519 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val D: BigInteger = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val I: BigInteger = BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    fun isOnCurve(key: ByteArray): Boolean {
        require(key.size == 32)
        val le = key.copyOf()
        le[31] = (le[31].toInt() and 0x7f).toByte()
        val y = BigInteger(1, le.reversedArray())
        if (y >= P) return false
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        // x = u v^3 (u v^7)^((p-5)/8)
        val v3 = v.modPow(BigInteger.valueOf(3), P)
        val v7 = v.modPow(BigInteger.valueOf(7), P)
        var x = u.multiply(v3).multiply(u.multiply(v7).modPow(P.subtract(BigInteger.valueOf(5)).shiftRight(3), P)).mod(P)
        val vx2 = v.multiply(x).multiply(x).mod(P)
        if (vx2 != u) {
            if (vx2 != u.negate().mod(P)) return false
            x = x.multiply(I).mod(P)
        }
        val sign = (key[31].toInt() and 0x80) != 0
        return !(x.signum() == 0 && sign)
    }
}

object Pda {
    private val MARKER = "ProgramDerivedAddress".toByteArray(Charsets.US_ASCII)

    fun find(seeds: List<ByteArray>, program: Pubkey): Pair<Pubkey, Int> {
        for (bump in 255 downTo 0) {
            val h = sha256(*seeds.toTypedArray(), byteArrayOf(bump.toByte()), program.bytes, MARKER)
            if (!Ed25519.isOnCurve(h)) return Pubkey(h) to bump
        }
        error("no viable bump")
    }

    fun ata(owner: Pubkey, mint: Pubkey): Pubkey =
        find(listOf(owner.bytes, Pubkey.TOKEN.bytes, mint.bytes), Pubkey.ASSOCIATED_TOKEN).first

    fun agreement(program: Pubkey, sponsor: Pubkey, offerId: ByteArray): Pubkey =
        find(listOf("chebler-agreement-v1".toByteArray(), sponsor.bytes, offerId), program).first

    fun consent(program: Pubkey, sponsor: Pubkey, offerId: ByteArray, reviewer: Pubkey): Pubkey =
        find(listOf("chebler-consent-v1".toByteArray(), sponsor.bytes, offerId, reviewer.bytes), program).first

    fun config(program: Pubkey, admin: Pubkey): Pubkey =
        find(listOf("chebler-config-v1".toByteArray(), admin.bytes), program).first
}
