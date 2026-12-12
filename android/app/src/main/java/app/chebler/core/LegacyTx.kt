package app.chebler.core

import java.io.ByteArrayOutputStream

data class AccountMeta(val pubkey: Pubkey, val isSigner: Boolean, val isWritable: Boolean)
data class Instruction(val programId: Pubkey, val accounts: List<AccountMeta>, val data: ByteArray)

/** Decoded legacy transaction: enough to verify every byte the wallet will sign. */
data class DecodedTx(
    val signatureCount: Int,
    val numRequiredSignatures: Int,
    val numReadonlySigned: Int,
    val numReadonlyUnsigned: Int,
    val keys: List<Pubkey>,
    val recentBlockhash: String,
    val instructions: List<Instruction>,
    val message: ByteArray,
) {
    val feePayer: Pubkey get() = keys.first()
}

/** Legacy (non-versioned) Solana transaction encoding with shortvec lengths. */
object LegacyTx {
    fun shortVec(n: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var v = n
        while (true) {
            var b = v and 0x7f
            v = v ushr 7
            if (v == 0) { out.write(b); break }
            b = b or 0x80
            out.write(b)
        }
        return out.toByteArray()
    }

    private fun readShortVec(r: LeReader): Int {
        var len = 0
        var shift = 0
        while (true) {
            val b = r.u8()
            len = len or ((b and 0x7f) shl shift)
            if (b and 0x80 == 0) return len
            shift += 7
            require(shift <= 14) { "shortvec too long" }
        }
    }

    /** Compile a message the same way @solana/web3.js does for a single fee payer. */
    fun compile(feePayer: Pubkey, recentBlockhash: String, ixs: List<Instruction>): ByteArray {
        data class K(val key: Pubkey, var signer: Boolean, var writable: Boolean)
        val metas = LinkedHashMap<String, K>()
        fun add(k: Pubkey, s: Boolean, w: Boolean) {
            val e = metas.getOrPut(k.base58) { K(k, s, w) }
            e.signer = e.signer || s
            e.writable = e.writable || w
        }
        add(feePayer, true, true)
        ixs.forEach { ix -> ix.accounts.forEach { add(it.pubkey, it.isSigner, it.isWritable) }; add(ix.programId, false, false) }
        val payer = metas.remove(feePayer.base58)!!
        val rest = metas.values.sortedWith(compareBy<K>({ !it.signer }, { !it.writable }))
        val ordered = listOf(payer) + rest
        val keys = ordered.map { it.key }
        val w = LeWriter()
            .u8(ordered.count { it.signer })
            .u8(ordered.count { it.signer && !it.writable })
            .u8(ordered.count { !it.signer && !it.writable })
            .bytes(shortVec(keys.size))
        keys.forEach { w.bytes(it.bytes) }
        w.bytes(unb58(recentBlockhash)).bytes(shortVec(ixs.size))
        ixs.forEach { ix ->
            w.u8(keys.indexOfFirst { it.same(ix.programId) })
            w.bytes(shortVec(ix.accounts.size))
            ix.accounts.forEach { a -> w.u8(keys.indexOfFirst { it.same(a.pubkey) }) }
            w.bytes(shortVec(ix.data.size)).bytes(ix.data)
        }
        return w.toByteArray()
    }

    /** Unsigned wire transaction: n zeroed signatures followed by the message. */
    fun wire(message: ByteArray, signers: Int): ByteArray =
        LeWriter().bytes(shortVec(signers)).bytes(ByteArray(64 * signers)).bytes(message).toByteArray()

    fun decode(wire: ByteArray): DecodedTx {
        val r = LeReader(wire)
        val sigs = readShortVec(r)
        r.bytes(64 * sigs)
        val msgStart = r.pos
        val first = r.u8()
        require(first and 0x80 == 0) { "versioned transactions are not accepted here" }
        val nReq = first
        val nRoS = r.u8()
        val nRoU = r.u8()
        val keys = List(readShortVec(r)) { r.pubkey() }
        val blockhash = b58(r.bytes(32))
        val ixs = List(readShortVec(r)) {
            val prog = keys[r.u8()]
            val idx = List(readShortVec(r)) { r.u8() }
            val data = r.bytes(readShortVec(r))
            Instruction(prog, idx.map { i -> AccountMeta(keys[i], i < nReq, isWritable(i, keys.size, nReq, nRoS, nRoU)) }, data)
        }
        require(r.pos == wire.size) { "trailing bytes" }
        return DecodedTx(sigs, nReq, nRoS, nRoU, keys, blockhash, ixs, wire.copyOfRange(msgStart, wire.size))
    }

    private fun isWritable(i: Int, n: Int, nReq: Int, nRoS: Int, nRoU: Int): Boolean =
        if (i < nReq) i < nReq - nRoS else i < n - nRoU

    /** The same unsigned transaction with [blockhash] as its recent blockhash. Refuses signed input. */
    fun withBlockhash(wire: ByteArray, blockhash: String): ByteArray {
        val r = LeReader(wire)
        val sigs = readShortVec(r)
        require(r.bytes(64 * sigs).all { it == 0.toByte() }) { "transaction is already signed" }
        r.bytes(3)
        val n = readShortVec(r)
        r.bytes(32 * n)
        val at = r.pos
        val hash = unb58(blockhash)
        require(hash.size == 32) { "bad blockhash" }
        return wire.copyOf().also { hash.copyInto(it, at) }
    }

    /** First signature bytes of a signed wire transaction (the transaction ID). */
    fun firstSignature(wire: ByteArray): ByteArray {
        val r = LeReader(wire)
        val n = readShortVec(r)
        require(n >= 1)
        return r.bytes(64)
    }
}
