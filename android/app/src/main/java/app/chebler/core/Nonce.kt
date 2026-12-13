package app.chebler.core

import java.math.BigInteger

/**
 * A wallet's durable-nonce account and its current value. A transaction that starts by advancing it uses
 * [value] in place of a recent blockhash and stays valid until the nonce is advanced, however long the
 * wallet takes. Two transactions built on the same value can never both land.
 */
data class DurableNonce(val account: Pubkey, val authority: Pubkey, val value: String) {
    /** SystemProgram.AdvanceNonceAccount; must be the first instruction of the transaction. */
    val advance: Instruction
        get() = Instruction(
            Pubkey.SYSTEM,
            listOf(AccountMeta(account, false, true), AccountMeta(RECENT_BLOCKHASHES, false, false), AccountMeta(authority, true, false)),
            byteArrayOf(4, 0, 0, 0),
        )

    /**
     * The instructions to sign for one program action. The compute budget is set here because a wallet that
     * adds its own puts it first, which would stop the network from recognising the nonce.
     */
    fun wrap(action: Instruction): List<Instruction> = listOf(
        advance,
        Instruction(TxVerifier.COMPUTE_BUDGET, emptyList(), LeWriter().u8(2).u32(UNIT_LIMIT).toByteArray()),
        Instruction(TxVerifier.COMPUTE_BUDGET, emptyList(), LeWriter().u8(3).u64(BigInteger.valueOf(UNIT_PRICE)).toByteArray()),
        action,
    )

    companion object {
        val RECENT_BLOCKHASHES = Pubkey.of("SysvarRecentB1ockHashes11111111111111111111")
        const val UNIT_LIMIT = 400_000L
        /** Micro-lamports per unit: under one lamport in total, just enough to count as set. */
        const val UNIT_PRICE = 1L

        /** Decode an initialized nonce account owned by the System program; null for anything else. */
        fun decode(account: Pubkey, owner: Pubkey, data: ByteArray): DurableNonce? {
            if (!owner.same(Pubkey.SYSTEM) || data.size != 80) return null
            val head = LeWriter().u32(1).u32(1).toByteArray() // current version, initialized
            if (!data.copyOfRange(0, 8).contentEquals(head)) return null
            return DurableNonce(account, Pubkey(data.copyOfRange(8, 40)), b58(data.copyOfRange(40, 72)))
        }
    }
}
