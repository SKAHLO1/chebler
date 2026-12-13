package app.chebler

import app.chebler.core.ActionKind
import app.chebler.core.Agreement
import app.chebler.core.LegacyTx
import app.chebler.core.Pubkey
import app.chebler.core.b58
import app.chebler.core.hexToBytes
import app.chebler.data.Api
import app.chebler.data.AppConfig
import app.chebler.data.Blockhash
import app.chebler.data.ChainAccount
import app.chebler.data.EvidenceService
import app.chebler.data.EvidenceState
import app.chebler.data.HttpException
import app.chebler.data.MarketRepo
import app.chebler.data.MemoryKeyValue
import app.chebler.data.OfflineException
import app.chebler.data.PendingStore
import app.chebler.data.Rpc
import app.chebler.data.Session
import app.chebler.data.SigStatus
import app.chebler.data.SnapshotCache
import app.chebler.data.TxEngine
import app.chebler.data.TxPhase
import app.chebler.wallet.WalletResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/** Fake chain: one agreement account, programmable signature statuses. */
class FakeRpc(var account: ChainAccount?) : Rpc("http://unused") {
    val statuses = HashMap<String, SigStatus?>()
    var height = 10L
    var sent = AtomicInteger()
    var offline = false
    var lamports = 1_000_000_000L
    override suspend fun getAccount(key: Pubkey, commitment: String) = if (offline) throw OfflineException(java.io.IOException("x")) else account
    var blockhash = Blockhash(b58(ByteArray(32) { 7 }), 100)
    override suspend fun getLatestBlockhash() = if (offline) throw OfflineException(java.io.IOException("x")) else blockhash
    override suspend fun getBlockHeight() = if (offline) throw OfflineException(java.io.IOException("x")) else height
    override suspend fun getBalance(key: Pubkey) = lamports
    override suspend fun sendTransaction(wire: ByteArray): String {
        if (offline) throw OfflineException(java.io.IOException("x"))
        sent.incrementAndGet()
        return b58(LegacyTx.firstSignature(wire))
    }
    override suspend fun getSignatureStatus(sig: String) = if (offline) throw OfflineException(java.io.IOException("x")) else statuses[sig]
}

class RecoveryTest {
    private val vec = resource("tx_v1.json").getJSONObject("agreement")
    private val addr = Pubkey.of(vec.getString("address"))
    private val data = vec.getString("dataHex").hexToBytes()
    private val config = AppConfig.parse(java.io.File("src/main/assets/devnet.json").readText())
    private val programOwner = config.programId
    private val agr = Agreement.decode(addr, data)
    private var server: HttpServer? = null

    @After fun stop() { server?.stop(0) }

    private fun engine(rpc: Rpc, kv: MemoryKeyValue = MemoryKeyValue(), api: Api = Api("", "")) =
        TxEngine(config, rpc, api, PendingStore(kv), SnapshotCache(MemoryKeyValue()), pollMs = 1)

    private fun signWire(wire: ByteArray): WalletResult<ByteArray> = WalletResult.Ok(wire.copyOf().also { it[1] = 9 })
    private val fakeSign: suspend (suspend () -> ByteArray) -> WalletResult<ByteArray> = { produce -> signWire(produce()) }

    @Test fun claimIsBuiltLocallyWithoutApiOrSession() = runBlocking {
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        val p = engine(rpc).prepareAction(agr.contributor, null, engine(rpc).readAgreement(addr)!!, ActionKind.ClaimStable)
        assertTrue(p.preview.builtBy.contains("on this device"))
        assertEquals(2, p.preview.transfers.size)
        assertEquals(agr.contributor.base58, p.preview.transfers[0].to.base58)
        assertEquals(agr.stableAmount, p.preview.transfers[0].amount)
    }

    @Test fun walletCancellationSavesNothing() = runBlocking {
        val kv = MemoryKeyValue()
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        val e = engine(rpc, kv)
        val p = e.prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject)
        val phases = e.signAndSend({ WalletResult.Cancelled }, agr.contributor, p, null).toList()
        assertEquals(listOf(TxPhase.Signing, TxPhase.Cancelled), phases)
        assertTrue(PendingStore(kv).all().isEmpty())
        assertEquals(0, rpc.sent.get())
    }

    @Test fun pendingSignatureSurvivesProcessDeathAndIsQueriedBeforeRebuild() = runBlocking {
        val kv = MemoryKeyValue()
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        rpc.offline = false
        val e1 = engine(rpc, kv)
        val p = e1.prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject)
        // Send while the network drops: the record stays, and the app "dies" after Pending.
        val phases = mutableListOf<TxPhase>()
        rpc.offline = true
        kotlinx.coroutines.withTimeoutOrNull(200) { e1.signAndSend(fakeSign, agr.contributor, p, null).collect { phases += it } }
        assertTrue(phases[1] is TxPhase.Pending)
        val saved = PendingStore(kv).all().single()
        // New process: a fresh engine finds the record and asks chain for its status.
        rpc.offline = false
        rpc.statuses[saved.signature] = SigStatus("confirmed", null, 99)
        val after = engine(rpc, kv).track(saved).toList()
        assertEquals(TxPhase.Confirmed(saved.signature), after.last())
        assertTrue(PendingStore(kv).all().isEmpty())
    }

    @Test fun expiredBlockhashIsReportedOnlyAfterStatusCheck() = runBlocking {
        val kv = MemoryKeyValue()
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        val e = engine(rpc, kv)
        val p = e.prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject)
        rpc.height = 1_000 // past lastValidBlockHeight
        val out = e.signAndSend(fakeSign, agr.contributor, p, null).toList()
        val last = out.last() as TxPhase.Failed
        assertTrue(last.message.contains("expired"))
        assertTrue(PendingStore(kv).all().isEmpty())
    }

    @Test fun chainErrorSurfacesConcurrentAction() = runBlocking {
        val kv = MemoryKeyValue()
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        val e = engine(rpc, kv)
        val p = e.prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject)
        val sig = b58(LegacyTx.firstSignature(signWire(p.wire).let { (it as WalletResult.Ok).value }))
        rpc.statuses[sig] = SigStatus(null, "{\"InstructionError\":[0,{\"Custom\":6013}]}", 5)
        val last = e.signAndSend(fakeSign, agr.contributor, p, null).toList().last() as TxPhase.Failed
        assertTrue(last.message.contains("changed state"))
    }

    @Test fun restampingTheBlockhashChangesNothingElse() {
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        val p = runBlocking { engine(rpc).prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject) }
        val fresh = b58(ByteArray(32) { 3 })
        val out = LegacyTx.withBlockhash(p.wire, fresh)
        val a = LegacyTx.decode(p.wire); val b = LegacyTx.decode(out)
        assertEquals(fresh, b.recentBlockhash)
        assertEquals(a.keys.map { it.base58 }, b.keys.map { it.base58 })
        assertEquals(a.instructions.map { it.data.toList() }, b.instructions.map { it.data.toList() })
        assertEquals(p.wire.size, out.size)
        assertTrue(runCatching { LegacyTx.withBlockhash(signWire(p.wire).let { (it as WalletResult.Ok).value }, fresh) }.isFailure)
    }

    @Test fun onlyAnOlderTransactionIsRestampedBeforeTheWalletOpens() = runBlocking {
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50))
        val e = engine(rpc)
        val p = e.prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject)
        rpc.blockhash = Blockhash(b58(ByteArray(32) { 3 }), 200)
        suspend fun handedToWallet(p: app.chebler.data.Prepared): String {
            var seen = ""
            e.signAndSend({ produce -> seen = LegacyTx.decode(produce()).recentBlockhash; WalletResult.Cancelled }, agr.contributor, p, null).toList()
            return seen
        }
        assertEquals(b58(ByteArray(32) { 7 }), handedToWallet(p))
        val old = p.copy(builtAtMs = System.currentTimeMillis() - 10_000)
        assertEquals(b58(ByteArray(32) { 3 }), handedToWallet(old))
        // With no network the wallet still opens, with the transaction as prepared.
        rpc.offline = true
        assertEquals(b58(ByteArray(32) { 7 }), handedToWallet(old))
    }

    @Test fun wrongOwnerAccountIsRejected() = runBlocking {
        val rpc = FakeRpc(ChainAccount(Pubkey.SYSTEM, data, 1, 50))
        val r = runCatching { engine(rpc).readAgreement(addr) }
        assertTrue(r.exceptionOrNull() is app.chebler.core.UnsafeTransaction)
    }

    @Test fun offlineShowsCachedSnapshotAndNeverRollsBack() = runBlocking {
        val cacheKv = MemoryKeyValue()
        val cache = SnapshotCache(cacheKv)
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 500))
        val e = TxEngine(config, rpc, Api("", ""), PendingStore(MemoryKeyValue()), cache, now = { 1_000 }, pollMs = 1)
        e.readAgreement(addr)
        rpc.offline = true
        assertTrue(runCatching { e.readAgreement(addr) }.exceptionOrNull() is OfflineException)
        val (cached, at) = e.cachedAgreement(addr.base58)!!
        assertEquals(agr.stateNonce, cached.stateNonce)
        assertEquals(1_000L, at)
        cache.putAgreement(SnapshotCache.AgreementSnap(addr.base58, "AAAA", 100, 2_000)) // older slot
        assertEquals(500L, cache.getAgreement(addr.base58)!!.slot)
        assertTrue(addr.base58 in cache.known())
    }

    @Test fun insufficientSolIsCaughtBeforeTheWallet() = runBlocking {
        val rpc = FakeRpc(ChainAccount(programOwner, data, 1, 50)).apply { lamports = 5_000 }
        val r = runCatching { engine(rpc).prepareAction(agr.contributor, null, agr, ActionKind.ClaimProject) }
        assertTrue(r.exceptionOrNull() is app.chebler.data.InsufficientFunds)
    }

    // --------------------------------------------------- HTTP-level behaviour

    private fun serve(handler: (String, String, String) -> Triple<Int, String, Map<String, String>>): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val (code, out, headers) = handler(ex.requestMethod, ex.requestURI.toString(), body)
            headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
            val b = out.toByteArray()
            ex.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong())
            if (b.isNotEmpty()) ex.responseBody.use { it.write(b) }
            ex.close()
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}"
    }

    @Test fun staleOrMissingMarketDataFallsBackToDeviceCacheWithReason() = runBlocking {
        var mode = "ok"
        val base = serve { _, _, _ ->
            when (mode) {
                "ok" -> Triple(200, """{"marketReference":{"status":"ok","priceUsd":"0.5","stale":false}}""", emptyMap())
                else -> Triple(429, """{"error":{"code":"rate_limited","message":"slow down"}}""", mapOf("retry-after" to "30"))
            }
        }
        val cache = SnapshotCache(MemoryKeyValue())
        var now = 10_000L
        val repo = MarketRepo(Api(base, "k"), cache) { now }
        assertNull(repo.load("M", "1").error)
        mode = "429"; now = 20_000L
        val v = repo.load("M", "1")
        assertTrue(v.fromDeviceCache)
        assertEquals(10_000L, v.observedAtMs)
        assertTrue(v.error!!.contains("rate-limited"))
        val missing = repo.load("OTHER", "1")
        assertNull(missing.json)
        assertNotNull(missing.error)
        // no API configured: explicit unavailable, nothing thrown
        assertNotNull(MarketRepo(Api("", ""), cache).load("M", "1").error)
    }

    @Test fun uploadedButUnsignedAndRetryAfterCorruption() = runBlocking {
        val bytes = "deliverable".toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        var attempt = 0
        var base = ""
        base = serve { method, uri, body ->
            when {
                method == "POST" && uri.endsWith("/evidence") -> { attempt++; Triple(201, JSONObject().put("evidenceId", "%032x".format(attempt)).put("uploadUrl", "$base/put/$attempt").put("headers", JSONObject().put("content-type", "text/plain")).toString(), emptyMap()) }
                method == "PUT" -> Triple(200, "", emptyMap())
                uri.contains("/finalize") && attempt == 1 -> Triple(422, """{"error":{"code":"checksum_mismatch","message":"bad"}}""", emptyMap())
                uri.contains("/finalize") -> Triple(200, JSONObject().put("evidenceId", "%032x".format(attempt)).put("sha256", digest).put("status", "uploaded").put("signed", false).toString(), emptyMap())
                else -> Triple(404, "{}", emptyMap())
            }
        }
        val svc = EvidenceService(Api(base, "k"), config)
        val s = Session("w", "t", "r", Long.MAX_VALUE)
        val states = mutableListOf<EvidenceState>()
        val first = svc.upload(s, "pda", "delivery", bytes, "text/plain", config.retentionDays) { states += it }
        assertTrue(first is EvidenceState.Failed && first.retryable)
        val second = svc.upload(s, "pda", "delivery", bytes, "text/plain", config.retentionDays) { states += it }
        second as EvidenceState.Uploaded
        assertEquals(digest, second.sha256)
        assertTrue(states.any { it is EvidenceState.Uploading })
        // Policy checks happen before any network call
        assertTrue(svc.upload(s, "pda", "delivery", bytes, "application/x-msdownload", 180) {} is EvidenceState.Failed)
        assertEquals(2, attempt)
    }

    @Test fun offlineApiIsDistinguishedFromServerErrors() = runBlocking {
        val r = runCatching { Api("http://127.0.0.1:9", "k").market("M", "1") }
        assertTrue(r.exceptionOrNull() is OfflineException)
        val base = serve { _, _, _ -> Triple(503, """{"error":{"code":"chain_unavailable","message":"RPC lagging"}}""", emptyMap()) }
        val e = runCatching { Api(base, "k").agreement("x") }.exceptionOrNull() as HttpException
        assertEquals("chain_unavailable", e.code)
    }
}
