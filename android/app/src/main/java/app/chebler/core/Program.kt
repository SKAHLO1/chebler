package app.chebler.core

import java.math.BigInteger

/** A token movement the signer should expect, shown in every signature preview. */
data class Transfer(val to: Pubkey, val mint: Pubkey, val amount: BigInteger, val decimals: Int, val label: String)

/**
 * Local, IDL-derived instruction builders. Used to (1) verify server-prepared
 * transactions byte-for-byte before the wallet sees them and (2) build claims,
 * fallback and refunds without Firestore or the API ("recovery builder").
 * Discriminators are checked against spec/golden/pda_v1.json in unit tests.
 */
class Program(val programId: Pubkey, val configAdmin: Pubkey) {
    private object D {
        val accept = "419646d885066b04".hexToBytes()
        val submit = "58a666b5a27faa30".hexToBytes()
        val approve = "454ad9247375614c".hexToBytes()
        val openDispute = "8919637717dfa12a".hexToBytes()
        val rule = "424ef54b6e5388ac".hexToBytes()
        val claim = "3ec6d6c1d59f6cd2".hexToBytes()
        val refundExpired = "7699a4f42880f2fa".hexToBytes()
        val fallback = "917daee0603cb8c7".hexToBytes()
        val withdraw = "671f486d863e309e".hexToBytes()
        val approveCancel = "3384985e492bfde8".hexToBytes()
        val revokeCancel = "f0b962ecb0b5c66e".hexToBytes()
        val consentReview = "1b2eeeb607a51b4d".hexToBytes()
        val createAndFund = "51f153b313cba740".hexToBytes()
    }

    val config: Pubkey get() = Pda.config(programId, configAdmin)

    private fun act(a: Agreement, actor: Pubkey, data: ByteArray) = Instruction(
        programId, listOf(AccountMeta(a.address, false, true), AccountMeta(actor, true, false)), data,
    )

    private fun settle(a: Agreement, actor: Pubkey, data: ByteArray) = Instruction(
        programId,
        listOf(
            AccountMeta(a.address, false, true),
            AccountMeta(actor, true, false), // authority
            AccountMeta(actor, true, true), // payer (fee and any ATA rent)
            AccountMeta(a.sponsor, false, true),
            AccountMeta(a.contributor, false, false),
            AccountMeta(a.projectMint, false, false),
            AccountMeta(a.stableMint, false, false),
            AccountMeta(Pda.ata(a.address, a.projectMint), false, true),
            AccountMeta(Pda.ata(a.address, a.stableMint), false, true),
            AccountMeta(Pda.ata(a.contributor, a.projectMint), false, true),
            AccountMeta(Pda.ata(a.contributor, a.stableMint), false, true),
            AccountMeta(Pda.ata(a.sponsor, a.projectMint), false, true),
            AccountMeta(Pda.ata(a.sponsor, a.stableMint), false, true),
            AccountMeta(Pubkey.TOKEN, false, false),
            AccountMeta(Pubkey.ASSOCIATED_TOKEN, false, false),
            AccountMeta(Pubkey.SYSTEM, false, false),
        ),
        data,
    )

    fun build(kind: ActionKind, a: Agreement, actor: Pubkey, evidenceDigest: ByteArray? = null, evidenceId: ByteArray? = null): Instruction = when (kind) {
        ActionKind.Accept -> act(a, actor, D.accept + a.termsHash)
        ActionKind.Submit -> act(a, actor, D.submit + req(evidenceDigest, 32) + req(evidenceId, 16))
        ActionKind.Approve -> act(a, actor, D.approve)
        ActionKind.Dispute -> act(a, actor, D.openDispute + req(evidenceDigest, 32))
        ActionKind.RevokeCancel -> act(a, actor, D.revokeCancel)
        ActionKind.RuleContributor -> settle(a, actor, D.rule + byteArrayOf(0))
        ActionKind.RuleSponsor -> settle(a, actor, D.rule + byteArrayOf(1))
        ActionKind.ClaimProject -> settle(a, actor, D.claim + byteArrayOf(0))
        ActionKind.ClaimStable -> settle(a, actor, D.claim + byteArrayOf(1))
        ActionKind.RefundExpired -> settle(a, actor, D.refundExpired)
        ActionKind.Fallback -> settle(a, actor, D.fallback)
        ActionKind.Withdraw -> settle(a, actor, D.withdraw)
        ActionKind.ApproveCancel -> settle(a, actor, D.approveCancel + LeWriter().u32(a.stateNonce).toByteArray())
    }

    fun consent(reviewer: Pubkey, t: Terms, expiresAt: Long): Instruction {
        val sponsor = Pubkey.of(t.sponsor)
        val offerId = t.offerId.hexToBytes()
        val data = LeWriter().bytes(D.consentReview).bytes(sponsor.bytes).bytes(offerId)
            .bytes(Canonical.termsHash(t).hexToBytes()).i64(expiresAt).toByteArray()
        return Instruction(programId, listOf(
            AccountMeta(reviewer, true, true),
            AccountMeta(Pda.consent(programId, sponsor, offerId, reviewer), false, true),
            AccountMeta(Pubkey.SYSTEM, false, false),
        ), data)
    }

    fun createAndFund(t: Terms): Instruction {
        val sponsor = Pubkey.of(t.sponsor)
        val reviewer = Pubkey.of(t.reviewer)
        val pm = Pubkey.of(t.projectMint)
        val sm = Pubkey.of(t.stableMint)
        val offerId = t.offerId.hexToBytes()
        val agreement = Pda.agreement(programId, sponsor, offerId)
        val data = LeWriter().bytes(D.createAndFund).bytes(offerId)
            .bytes(Pubkey.of(t.contributor).bytes).bytes(reviewer.bytes).bytes(pm.bytes).bytes(sm.bytes)
            .u64(Units.parseBase(t.projectAmount)).u64(Units.parseBase(t.stableAmount)).u64(Units.parseBase(t.fallbackStableAmount))
            .i64(t.acceptDeadline.toLong()).i64(t.deliverDeadline.toLong()).i64(t.reviewDuration.toLong()).i64(t.disputeDuration.toLong())
            .bytes(t.evidencePolicyHash.hexToBytes()).toByteArray()
        return Instruction(programId, listOf(
            AccountMeta(sponsor, true, true),
            AccountMeta(config, false, false),
            AccountMeta(agreement, false, true),
            AccountMeta(Pda.consent(programId, sponsor, offerId, reviewer), false, true),
            AccountMeta(reviewer, false, true),
            AccountMeta(pm, false, false),
            AccountMeta(sm, false, false),
            AccountMeta(Pda.ata(agreement, pm), false, true),
            AccountMeta(Pda.ata(agreement, sm), false, true),
            AccountMeta(Pda.ata(sponsor, pm), false, true),
            AccountMeta(Pda.ata(sponsor, sm), false, true),
            AccountMeta(Pubkey.TOKEN, false, false),
            AccountMeta(Pubkey.ASSOCIATED_TOKEN, false, false),
            AccountMeta(Pubkey.SYSTEM, false, false),
        ), data)
    }

    private fun req(b: ByteArray?, n: Int): ByteArray = requireNotNull(b) { "missing argument" }.also { require(it.size == n) }

    /** Transfers this action will cause, for the signature preview and receipt checks. */
    fun transfers(kind: ActionKind, a: Agreement): List<Transfer> {
        val p = { to: Pubkey, amt: BigInteger, l: String -> Transfer(to, a.projectMint, amt, a.projectDecimals, l) }
        val s = { to: Pubkey, amt: BigInteger, l: String -> Transfer(to, a.stableMint, amt, a.stableDecimals, l) }
        val refund = listOf(p(a.sponsor, a.projectAmount, "Project tokens back to sponsor"), s(a.sponsor, a.stableAmount, "Stablecoin back to sponsor"))
        return when (kind) {
            ActionKind.ClaimProject -> listOf(p(a.contributor, a.projectAmount, "Project tokens to contributor"), s(a.sponsor, a.stableAmount, "Stablecoin reserve to sponsor"))
            ActionKind.ClaimStable -> listOf(s(a.contributor, a.stableAmount, "Stablecoin to contributor"), p(a.sponsor, a.projectAmount, "Project tokens to sponsor"))
            ActionKind.Fallback -> listOf(
                s(a.contributor, a.fallbackStableAmount, "Fallback stablecoin to contributor"),
                s(a.sponsor, a.stableRemainderAfterFallback, "Stablecoin remainder to sponsor"),
                p(a.sponsor, a.projectAmount, "Project tokens to sponsor"),
            )
            ActionKind.Withdraw, ActionKind.RefundExpired, ActionKind.RuleSponsor -> refund
            ActionKind.ApproveCancel -> {
                val otherApproved = a.cancelSponsorNonce == a.stateNonce || a.cancelContributorNonce == a.stateNonce
                if (otherApproved) refund else emptyList()
            }
            else -> emptyList()
        }
    }

    fun fundingTransfers(t: Terms, projectDecimals: Int, stableDecimals: Int): List<Transfer> {
        val agreement = Pda.agreement(programId, Pubkey.of(t.sponsor), t.offerId.hexToBytes())
        return listOf(
            Transfer(agreement, Pubkey.of(t.projectMint), Units.parseBase(t.projectAmount), projectDecimals, "Project tokens into agreement vault"),
            Transfer(agreement, Pubkey.of(t.stableMint), Units.parseBase(t.stableAmount), stableDecimals, "Stablecoin into agreement vault"),
        )
    }
}

/** Why a prepared transaction was refused before reaching the wallet. */
class UnsafeTransaction(message: String) : Exception(message)

object TxVerifier {
    /**
     * Accept a server-prepared wire transaction only if it contains exactly the
     * instruction we built locally, the wallet is the only signer and fee payer,
     * and nothing else is attached. When [nonce] is given, the transaction must also start by advancing
     * exactly that nonce account and carry its value; without it, no such instruction is allowed.
     */
    fun verify(wire: ByteArray, wallet: Pubkey, expected: Instruction, nonce: DurableNonce? = null): DecodedTx {
        val tx = try { LegacyTx.decode(wire) } catch (e: Exception) { throw UnsafeTransaction("Malformed transaction: ${e.message}") }
        if (!tx.feePayer.same(wallet)) throw UnsafeTransaction("Fee payer is not your wallet")
        if (tx.numRequiredSignatures != 1 || tx.signatureCount != 1) throw UnsafeTransaction("Unexpected additional signers")
        // Wallets (Phantom) may add Compute Budget instructions to set their own priority fee. Those are
        // accepted only in their plain form: no accounts, at most one unit limit and one unit price, and a
        // bounded total fee. Anything else besides our single instruction is refused.
        if (nonce != null) checkNonce(tx, wallet, nonce)
        val (budget, rest) = tx.instructions.drop(if (nonce != null) 1 else 0).partition { it.programId.same(COMPUTE_BUDGET) }
        checkComputeBudget(budget)
        if (rest.size != 1) throw UnsafeTransaction("Transaction contains ${rest.size} program instructions; expected 1")
        val ix = rest.single()
        if (!ix.programId.same(expected.programId)) throw UnsafeTransaction("Unknown program ${ix.programId}")
        if (!ix.data.contentEquals(expected.data)) throw UnsafeTransaction("Instruction data differs from the action you chose")
        if (ix.accounts.size != expected.accounts.size) throw UnsafeTransaction("Account list differs")
        val writable = HashSet<String>().apply { add(wallet.base58); expected.accounts.filter { it.isWritable }.forEach { add(it.pubkey.base58) } }
        ix.accounts.forEachIndexed { i, m ->
            val e = expected.accounts[i]
            if (!m.pubkey.same(e.pubkey)) throw UnsafeTransaction("Account #$i is ${shortAddress(m.pubkey.base58)}, expected ${shortAddress(e.pubkey.base58)}")
            if (m.isSigner != m.pubkey.same(wallet)) throw UnsafeTransaction("Unexpected signer ${shortAddress(m.pubkey.base58)}")
            if (m.isWritable != (m.pubkey.base58 in writable)) throw UnsafeTransaction("Unexpected write access for account #$i")
        }
        val referenced = (expected.accounts.map { it.pubkey.base58 } + expected.programId.base58 + wallet.base58 +
            (if (budget.isEmpty()) emptyList() else listOf(COMPUTE_BUDGET.base58)) +
            (nonce?.advance?.let { n -> n.accounts.map { it.pubkey.base58 } + n.programId.base58 } ?: emptyList())).toSet()
        if (tx.keys.map { it.base58 }.toSet() != referenced) throw UnsafeTransaction("Transaction references unexpected accounts")
        return tx
    }

    private fun checkNonce(tx: DecodedTx, wallet: Pubkey, nonce: DurableNonce) {
        val want = nonce.advance
        val got = tx.instructions.firstOrNull() ?: throw UnsafeTransaction("Transaction is empty")
        if (!nonce.authority.same(wallet)) throw UnsafeTransaction("Nonce is not controlled by your wallet")
        if (!got.programId.same(want.programId) || !got.data.contentEquals(want.data)) throw UnsafeTransaction("Transaction does not start with its nonce")
        if (got.accounts.map { it.pubkey.base58 } != want.accounts.map { it.pubkey.base58 }) throw UnsafeTransaction("Transaction uses another nonce account")
        if (tx.recentBlockhash != nonce.value) throw UnsafeTransaction("Transaction does not carry its nonce")
    }

    val COMPUTE_BUDGET: Pubkey = Pubkey.of("ComputeBudget111111111111111111111111111111")

    /** Highest priority fee a wallet may attach: 0.01 SOL. */
    const val MAX_PRIORITY_FEE_LAMPORTS = 10_000_000L

    private fun checkComputeBudget(ixs: List<Instruction>) {
        var limit: Long? = null
        var microLamportsPerCu: Long? = null
        for (ix in ixs) {
            if (ix.accounts.isNotEmpty()) throw UnsafeTransaction("Compute Budget instruction names accounts")
            val d = ix.data
            fun le(from: Int, n: Int): Long { var v = 0L; for (i in n - 1 downTo 0) v = (v shl 8) or (d[from + i].toLong() and 0xff); return v }
            when {
                d.size == 5 && d[0] == 2.toByte() && limit == null -> limit = le(1, 4)
                d.size == 9 && d[0] == 3.toByte() && microLamportsPerCu == null -> {
                    microLamportsPerCu = le(1, 8).also { if (it < 0) throw UnsafeTransaction("Priority fee too high") }
                }
                else -> throw UnsafeTransaction("Unexpected Compute Budget instruction")
            }
        }
        val price = microLamportsPerCu ?: return
        val units = (limit ?: 1_400_000L).coerceAtMost(1_400_000L)
        val fee = java.math.BigInteger.valueOf(price).multiply(java.math.BigInteger.valueOf(units)).divide(java.math.BigInteger.valueOf(1_000_000L))
        if (fee > java.math.BigInteger.valueOf(MAX_PRIORITY_FEE_LAMPORTS)) throw UnsafeTransaction("Wallet priority fee is above ${MAX_PRIORITY_FEE_LAMPORTS / 1_000_000_000.0} SOL")
    }
}
