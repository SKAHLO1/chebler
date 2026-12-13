package app.chebler

import app.chebler.core.ActionKind
import app.chebler.core.Agreement
import app.chebler.core.DurableNonce
import app.chebler.core.LegacyTx
import app.chebler.core.Pubkey
import app.chebler.core.TxVerifier
import app.chebler.core.UnsafeTransaction
import app.chebler.core.b58
import app.chebler.core.hexToBytes
import app.chebler.data.Api
import app.chebler.data.AppConfig
import app.chebler.data.ChainAccount
import app.chebler.data.HttpException
import app.chebler.data.MemoryKeyValue
import app.chebler.data.Nonces
import app.chebler.data.PendingStore
import app.chebler.data.Rpc
import app.chebler.data.SigStatus
import app.chebler.data.Blockhash
import app.chebler.data.SnapshotCache
import app.chebler.data.TxEngine
import app.chebler.data.TxPhase
import app.chebler.wallet.WalletResult
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Transactions on a durable nonce: never expire, and never double up. */
class NonceTest {
    private val v = resource("nonce_v1.json")
    private val agr = resource("tx_v1.json").getJSONObject("agreement").let { Agreement.decode(Pubkey.of(it.getString("address")), it.getString("dataHex").hexToBytes()) }
    private val config = AppConfig.parse(java.io.File("src/main/assets/devnet.json").readText())
    private val account = Pubkey.of(v.getString("account"))
    private val actor = Pubkey.of(v.getString("actor"))
    private val data = v.getString("accountData").hexToBytes()
    private val nonce = DurableNonce.decode(account, Pubkey.SYSTEM, data)!!
    private val expected = app.chebler.core.Program(config.programId, config.configAdmin).build(ActionKind.ClaimStable, agr, actor)

    /** One nonce account; sending a transaction lands it after [landAfter] sends. */
    private inner class Chain(var landAfter: Int = 1, var limited: Int = 0) : Rpc("http://unused") {
        var nonceData = data
        var sent = 0
        var status: SigStatus? = null
        var clock = 0L
        override suspend fun getAccount(key: Pubkey, commitment: String) = if (key.same(account)) ChainAccount(Pubkey.SYSTEM, nonceData, 1, 1) else null
        override suspend fun getBalance(key: Pubkey) = 1_000_000_000L
        override suspend fun getLatestBlockhash() = Blockhash(b58(ByteArray(32) { 7 }), 100)
        override suspend fun getBlockHeight() = 1_000_000L // far past any blockhash
        override suspend fun getSignatureStatus(sig: String): SigStatus? { clock += 1_000; return status }
        override suspend fun sendTransaction(wire: ByteArray): String {
            if (limited-- > 0) throw HttpException(429, "http_429", "Too many requests")
            if (++sent >= landAfter) { status = SigStatus("confirmed", null, 1); advance() }
            return b58(LegacyTx.firstSignature(wire))
        }
        fun advance() { nonceData = nonceData.copyOf().also { it[45] = (it[45] + 1).toByte() } }
    }

    private fun setup(chain: Chain): Triple<TxEngine, Nonces, MemoryKeyValue> {
        val kv = MemoryKeyValue().apply { put("nonce:${actor.base58}", account.base58) }
        val nonces = Nonces(chain, Api("", ""), kv)
        val pending = MemoryKeyValue()
        return Triple(TxEngine(config, chain, Api("", ""), PendingStore(pending), SnapshotCache(MemoryKeyValue()), now = { chain.clock }, pollMs = 1, nonces = nonces), nonces, pending)
    }

    private val sign: suspend (suspend () -> ByteArray) -> WalletResult<ByteArray> = { b -> WalletResult.Ok(b().copyOf().also { it[1] = 9 }) }

    @Test fun matchesTheTransactionWeb3Builds() {
        val web3 = v.getString("wire").hexToBytes()
        TxVerifier.verify(web3, actor, expected, nonce)
        val local = LegacyTx.wire(LegacyTx.compile(actor, nonce.value, nonce.wrap(expected)), 1)
        TxVerifier.verify(local, actor, expected, nonce)
        val a = LegacyTx.decode(web3); val b = LegacyTx.decode(local)
        assertEquals(a.recentBlockhash, b.recentBlockhash)
        assertEquals(a.instructions.map { it.programId.base58 to it.accounts.map { m -> Triple(m.pubkey.base58, m.isSigner, m.isWritable) } },
            b.instructions.map { it.programId.base58 to it.accounts.map { m -> Triple(m.pubkey.base58, m.isSigner, m.isWritable) } })
        a.instructions.zip(b.instructions).forEach { (x, y) -> assertArrayEquals(x.data, y.data) }
    }

    @Test fun refusesAnyOtherNonceOrAnUnexpectedOne() {
        val wire = v.getString("wire").hexToBytes()
        fun refused(n: DurableNonce?) = assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(wire, actor, expected, n) }
        refused(null) // a server may not slip in a nonce instruction
        refused(nonce.copy(account = agr.sponsor))
        refused(nonce.copy(value = b58(ByteArray(32) { 1 })))
        refused(nonce.copy(authority = agr.sponsor))
        // A compute budget placed first would stop the network treating it as a nonce transaction.
        val ixs = nonce.wrap(expected)
        val moved = LegacyTx.wire(LegacyTx.compile(actor, nonce.value, listOf(ixs[1], ixs[0], ixs[2], ixs[3])), 1)
        assertThrows(UnsafeTransaction::class.java) { TxVerifier.verify(moved, actor, expected, nonce) }
    }

    @Test fun decodesOnlyInitializedSystemNonceAccounts() {
        assertNull(DurableNonce.decode(account, Pubkey.TOKEN, data))
        assertNull(DurableNonce.decode(account, Pubkey.SYSTEM, data.copyOf(79)))
        assertNull(DurableNonce.decode(account, Pubkey.SYSTEM, data.copyOf().also { it[4] = 0 }))
    }

    @Test fun landsLongAfterABlockhashWouldHaveExpired() = runBlocking {
        val chain = Chain(landAfter = 4, limited = 2)
        val (engine, nonces, pending) = setup(chain)
        val p = engine.prepareAction(actor, null, agr, ActionKind.ClaimStable)
        assertEquals(nonce.value, p.nonce?.value)
        // An old preview still goes to the wallet unchanged, and being rate-limited is not a failure.
        val out = engine.signAndSend(sign, actor, p.copy(builtAtMs = -600_000), expected).toList()
        assertTrue(out.last() is TxPhase.Confirmed)
        assertTrue(PendingStore(pending).all().isEmpty())
        // The next action uses the new value, and a lagging node showing the old one is not trusted.
        assertTrue(nonces.current(actor)!!.value != nonce.value)
        chain.nonceData = data
        assertNull(nonces.current(actor))
    }

    @Test fun reportsWhenAnotherTransactionSpentTheNonce() = runBlocking {
        val chain = Chain(landAfter = 99)
        val (engine, _, _) = setup(chain)
        val p = engine.prepareAction(actor, null, agr, ActionKind.ClaimStable)
        chain.advance()
        val last = engine.signAndSend(sign, actor, p, expected).toList().last() as TxPhase.Failed
        assertTrue(last.message.contains("went through first"))
    }

    @Test fun givesUpWaitingWithoutClaimingFailure() = runBlocking {
        val (engine, _, _) = setup(Chain(landAfter = Int.MAX_VALUE))
        val p = engine.prepareAction(actor, null, agr, ActionKind.ClaimStable)
        val last = engine.signAndSend(sign, actor, p, expected).toList().last() as TxPhase.Failed
        assertTrue(last.message.contains("only one of the two"))
    }

    @Test fun fallsBackToABlockhashWithoutAUsableNonce() = runBlocking {
        val chain = Chain()
        val (engine, _, _) = setup(chain)
        chain.nonceData = data.copyOf().also { it[10] = (it[10] + 1).toByte() } // reassigned to someone else
        val p = engine.prepareAction(actor, null, agr, ActionKind.ClaimStable)
        assertNull(p.nonce)
        assertEquals(b58(ByteArray(32) { 7 }), LegacyTx.decode(p.wire).recentBlockhash)
    }
}
