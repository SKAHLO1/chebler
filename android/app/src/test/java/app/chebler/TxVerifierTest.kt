package app.chebler

import app.chebler.core.AccountMeta
import app.chebler.core.ActionKind
import app.chebler.core.Agreement
import app.chebler.core.Instruction
import app.chebler.core.LegacyTx
import app.chebler.core.Program
import app.chebler.core.Pubkey
import app.chebler.core.TxVerifier
import app.chebler.core.UnsafeTransaction
import app.chebler.core.hexToBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The device accepts server transactions only if they equal its own IDL build. */
class TxVerifierTest {
    private val v = resource("tx_v1.json")
    private val agr = v.getJSONObject("agreement").let { Agreement.decode(Pubkey.of(it.getString("address")), it.getString("dataHex").hexToBytes()) }
    private val program = Program(Pubkey.of("9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY"), Pubkey.of("7T6jtaKdY1UDeUvbkVZubJDuU8BPdwgqutcdqMz7GQKS"))
    private fun tx(name: String) = v.getJSONObject("transactions").getJSONObject(name)
    private fun wire(name: String) = tx(name).getString("wire").hexToBytes()
    private fun actor(name: String) = Pubkey.of(tx(name).getString("actor"))

    private val cases = mapOf(
        "claim_project" to ActionKind.ClaimProject, "claim_stable" to ActionKind.ClaimStable, "approve" to ActionKind.Approve,
        "approve_cancel" to ActionKind.ApproveCancel, "fallback" to ActionKind.Fallback, "rule_sponsor" to ActionKind.RuleSponsor,
    )

    @Test fun acceptsEveryServerBuiltTransaction() {
        for ((name, kind) in cases) {
            val d = TxVerifier.verify(wire(name), actor(name), program.build(kind, agr, actor(name)))
            assertEquals(name, actor(name).base58, d.feePayer.base58)
        }
    }

    @Test fun localRecoveryBuilderMatchesServerInstructions() {
        for ((name, kind) in cases) {
            val server = LegacyTx.decode(wire(name)).instructions.single()
            val local = program.build(kind, agr, actor(name))
            assertArrayEquals(name, server.data, local.data)
            assertEquals(name, server.accounts.map { it.pubkey.base58 }, local.accounts.map { it.pubkey.base58 })
            // A locally compiled transaction decodes to the same instruction
            val mine = LegacyTx.decode(LegacyTx.wire(LegacyTx.compile(actor(name), v.getString("blockhash"), listOf(local)), 1))
            TxVerifier.verify(LegacyTx.wire(mine.message, 1), actor(name), local)
        }
    }

    @Test fun refusesWrongSignerFeePayerOrAction() {
        val w = wire("claim_project")
        val me = actor("claim_project")
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(w, agr.sponsor, program.build(ActionKind.ClaimProject, agr, agr.sponsor)) }
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(w, me, program.build(ActionKind.ClaimStable, agr, me)) }
    }

    @Test fun refusesRedirectedPayout() {
        val me = actor("claim_project")
        val good = program.build(ActionKind.ClaimProject, agr, me)
        val attacker = Pubkey(app.chebler.core.sha256("attacker".toByteArray()))
        val evil = good.copy(accounts = good.accounts.mapIndexed { i, m -> if (i == 9) AccountMeta(attacker, false, true) else m })
        val w = LegacyTx.wire(LegacyTx.compile(me, v.getString("blockhash"), listOf(evil)), 1)
        val e = assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(w, me, good) }
        assertEquals(true, e.message!!.contains("Account #9"))
    }

    @Test fun refusesExtraInstructionsAndSigners() {
        val me = actor("claim_project")
        val good = program.build(ActionKind.ClaimProject, agr, me)
        val drain = Instruction(Pubkey.SYSTEM, listOf(AccountMeta(me, true, true), AccountMeta(agr.sponsor, false, true)), ByteArray(12))
        val two = LegacyTx.wire(LegacyTx.compile(me, v.getString("blockhash"), listOf(good, drain)), 1)
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(two, me, good) }
        val cosigned = good.copy(accounts = good.accounts + AccountMeta(agr.reviewer, true, false))
        val w = LegacyTx.wire(LegacyTx.compile(me, v.getString("blockhash"), listOf(cosigned)), 2)
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(w, me, good) }
    }

    @Test fun acceptsWalletComputeBudgetButNothingElse() {
        val me = actor("approve")
        val good = program.build(ActionKind.Approve, agr, me)
        val cb = app.chebler.core.TxVerifier.COMPUTE_BUDGET
        fun le(v: Long, n: Int) = ByteArray(n) { i -> (v ushr (8 * i)).toByte() }
        val limit = Instruction(cb, emptyList(), byteArrayOf(2) + le(200_000, 4))
        val price = Instruction(cb, emptyList(), byteArrayOf(3) + le(50_000, 8))
        fun signed(vararg ixs: Instruction) = LegacyTx.wire(LegacyTx.compile(me, v.getString("blockhash"), ixs.toList()), 1)
        TxVerifier.verify(signed(limit, price, good), me, good)
        TxVerifier.verify(signed(good, limit), me, good)
        // a huge priority fee, a duplicate, an unknown budget op, or budget with accounts are refused
        val greedy = Instruction(cb, emptyList(), byteArrayOf(3) + le(1_000_000_000_000, 8))
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(signed(limit, greedy, good), me, good) }
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(signed(limit, limit, good), me, good) }
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(signed(Instruction(cb, emptyList(), byteArrayOf(1) + le(32_768, 4)), good), me, good) }
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(signed(Instruction(cb, listOf(AccountMeta(agr.sponsor, false, true)), byteArrayOf(2) + le(1, 4)), good), me, good) }
        // budget instructions never stand in for the Chebler instruction
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(signed(limit, price), me, good) }
    }

    @Test fun refusesUnknownProgram() {
        val me = actor("approve")
        val good = program.build(ActionKind.Approve, agr, me)
        val other = good.copy(programId = Pubkey(app.chebler.core.sha256("other-program".toByteArray())))
        val w = LegacyTx.wire(LegacyTx.compile(me, v.getString("blockhash"), listOf(other)), 1)
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(w, me, good) }
    }

    @Test fun shortVecLengths() {
        for ((n, size) in listOf(0 to 1, 127 to 1, 128 to 2, 16383 to 2, 16384 to 3)) assertEquals(size, LegacyTx.shortVec(n).size)
    }

    @Test fun cancelArgumentIsBoundToStateNonce() {
        val d = program.build(ActionKind.ApproveCancel, agr, agr.contributor).data
        assertEquals(agr.stateNonce, java.nio.ByteBuffer.wrap(d, 8, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong())
    }
}
