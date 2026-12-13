package app.chebler.data

import app.chebler.core.ActionKind
import app.chebler.core.Agreement
import app.chebler.core.DecodedTx
import app.chebler.core.DurableNonce
import app.chebler.core.Instruction
import app.chebler.core.LegacyTx
import app.chebler.core.Program
import app.chebler.core.Pubkey
import app.chebler.core.Terms
import app.chebler.core.Transfer
import app.chebler.core.TxVerifier
import app.chebler.core.UnsafeTransaction
import app.chebler.core.b58
import app.chebler.core.toHex
import app.chebler.wallet.WalletResult
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import org.json.JSONObject
import java.util.Base64

/** What the signer is shown before the wallet opens. */
data class SignaturePreview(
    val network: String,
    val programId: String,
    val action: String,
    val agreement: String,
    val feePayer: String,
    val transfers: List<Transfer>,
    val builtBy: String,
    val note: String? = null,
)

data class Prepared(val wire: ByteArray, val preview: SignaturePreview, val lastValidBlockHeight: Long, val actionKey: String, val builtAtMs: Long = System.currentTimeMillis(),
    /** Set when [wire] uses the wallet's durable nonce, so it cannot expire while the wallet is open. */
    val nonce: DurableNonce? = null)

sealed interface TxPhase {
    data object Signing : TxPhase
    data class Pending(val signature: String) : TxPhase
    data class Confirmed(val signature: String) : TxPhase
    data object Cancelled : TxPhase
    data class Failed(val message: String, val canRetry: Boolean, val signature: String? = null) : TxPhase
}

/** Smallest SOL balance we let a signer start with: fee plus up to four ATA rents. */
const val MIN_FEE_LAMPORTS = 4 * 2_039_280L + 10_000L

/** How long to wait for a fresh blockhash before opening the wallet with the transaction as prepared. */
const val FRESH_BLOCKHASH_MS = 4_000L
/** How long to keep re-sending a nonce transaction before letting the user try again. */
const val NONCE_PATIENCE_MS = 90_000L
/** A transaction built this recently goes to the wallet without another blockhash lookup. */
const val JUST_BUILT_MS = 3_000L

class TxEngine(
    private val config: AppConfig,
    private val rpc: Rpc,
    private val api: Api,
    private val pending: PendingStore,
    private val snapshots: SnapshotCache,
    private val now: () -> Long = System::currentTimeMillis,
    private val pollMs: Long = 1_500,
    private val nonces: Nonces? = null,
) {
    val program = Program(config.programId, config.configAdmin)

    suspend fun readAgreement(address: Pubkey): Agreement? {
        val acc = rpc.getAccount(address) ?: return null
        if (!acc.owner.same(config.programId)) throw UnsafeTransaction("Account is not owned by the Chebler program")
        val a = Agreement.decode(address, acc.data)
        snapshots.putAgreement(SnapshotCache.AgreementSnap(address.base58, Base64.getEncoder().encodeToString(acc.data), acc.slot, now()))
        return a
    }

    fun cachedAgreement(address: String): Pair<Agreement, Long>? = snapshots.getAgreement(address)?.let {
        Agreement.decode(Pubkey.of(it.address), Base64.getDecoder().decode(it.dataB64)) to it.observedAtMs
    }

    private suspend fun checkFeeBalance(wallet: Pubkey) {
        val bal = rpc.getBalance(wallet)
        if (bal < MIN_FEE_LAMPORTS) throw InsufficientFunds("Your wallet needs about 0.01 devnet SOL for fees and token-account rent (it has ${bal / 1_000_000_000.0} SOL). See the README to get devnet SOL.")
    }

    /**
     * Prepare an agreement action. Anything the device can build from chain state is built here, so the
     * wallet opens after one chain read and never waits for the API. Deliveries and disputes go through
     * the API, which checks the uploaded file, and its transaction is verified against a local build.
     */
    suspend fun prepareAction(wallet: Pubkey, session: Session?, a: Agreement, kind: ActionKind, digest: ByteArray? = null, evidenceId: ByteArray? = null): Prepared = coroutineScope {
        // The fee check and the build run side by side; the result is used only if the check passes.
        val fee = async { checkFeeBalance(wallet) }
        val p = buildAction(wallet, session, a, kind, digest, evidenceId)
        fee.await()
        p
    }

    /** True when the device can build [kind] from chain state alone, so no Chebler sign-in is needed. */
    fun buildsLocally(kind: ActionKind) = isRecoverable(kind) || kind == ActionKind.Accept || kind == ActionKind.Approve

    private suspend fun buildAction(wallet: Pubkey, session: Session?, a: Agreement, kind: ActionKind, digest: ByteArray?, evidenceId: ByteArray?): Prepared {
        val expected = program.build(kind, a, wallet, digest, evidenceId)
        val preview = { by: String -> SignaturePreview(config.cluster, config.programId.base58, kind.label, a.address.base58, wallet.base58, program.transfers(kind, a), by) }
        if (buildsLocally(kind)) return local(wallet, expected, preview("on this device from chain state (no server)"), kind.name)
        val body = apiBody(kind, digest, evidenceId)
        if (session == null || !api.configured || body == null) throw HttpException(0, "session_required", "Sign in to the Chebler service for this action")
        val j = api.prepare(session, a.address.base58, body)
        val wire = Base64.getDecoder().decode(j.getString("transaction"))
        verify(wire, wallet, expected, j)
        return durable(wallet, expected, Prepared(wire, preview("Chebler API, verified on device"), j.getLong("lastValidBlockHeight"), kind.name))
    }

    suspend fun prepareFunding(wallet: Pubkey, session: Session, pda: String, terms: Terms, offerVersion: Int, decimals: Pair<Int, Int>): Prepared {
        checkFeeBalance(wallet)
        val expected = program.createAndFund(terms)
        val j = api.prepare(session, pda, JSONObject().put("kind", "create_and_fund").put("offerVersion", offerVersion))
        val wire = Base64.getDecoder().decode(j.getString("transaction"))
        verify(wire, wallet, expected, j)
        val p = SignaturePreview(config.cluster, config.programId.base58, "Fund both choices", pda, wallet.base58,
            program.fundingTransfers(terms, decimals.first, decimals.second), "Chebler API, verified on device",
            "Terms hash ${app.chebler.core.Canonical.termsHash(terms).take(16)}…")
        return durable(wallet, expected, Prepared(wire, p, j.getLong("lastValidBlockHeight"), "create_and_fund"))
    }

    suspend fun prepareConsent(wallet: Pubkey, session: Session, pda: String, terms: Terms, offerVersion: Int, expiresInSec: Long): Prepared {
        checkFeeBalance(wallet)
        val j = api.prepare(session, pda, JSONObject().put("kind", "consent").put("offerVersion", offerVersion).put("expiresInSec", expiresInSec))
        val wire = Base64.getDecoder().decode(j.getString("transaction"))
        val tx = LegacyTx.decode(wire)
        val data = tx.instructions.singleOrNull()?.data ?: throw UnsafeTransaction("Expected one instruction")
        val expiresAt = java.nio.ByteBuffer.wrap(data, data.size - 8, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
        val nowSec = now() / 1000
        if (expiresAt <= nowSec || expiresAt > nowSec + 30L * 86_400 + 120) throw UnsafeTransaction("Consent expiry is out of range")
        val expected = program.consent(wallet, terms, expiresAt)
        verify(wire, wallet, expected, j)
        val p = SignaturePreview(config.cluster, config.programId.base58, "Consent to review these terms", pda, wallet.base58, emptyList(),
            "Chebler API, verified on device", "Binds you to terms hash ${app.chebler.core.Canonical.termsHash(terms).take(16)}… until ${java.time.Instant.ofEpochSecond(expiresAt)}")
        return durable(wallet, expected, Prepared(wire, p, j.getLong("lastValidBlockHeight"), "consent"))
    }

    private fun verify(wire: ByteArray, wallet: Pubkey, expected: Instruction, j: JSONObject): DecodedTx {
        if (j.optString("cluster") != config.cluster) throw UnsafeTransaction("Server prepared a transaction for ${j.optString("cluster")}")
        if (j.optString("programId") != config.programId.base58) throw UnsafeTransaction("Server named an unknown program")
        return TxVerifier.verify(wire, wallet, expected)
    }

    private suspend fun local(wallet: Pubkey, ix: Instruction, preview: SignaturePreview, key: String): Prepared {
        nonces?.current(wallet)?.let { return nonceTx(wallet, ix, it, preview, key) }
        val bh = rpc.getLatestBlockhash()
        val msg = LegacyTx.compile(wallet, bh.blockhash, listOf(ix))
        return Prepared(LegacyTx.wire(msg, 1), preview, bh.lastValidBlockHeight, key)
    }

    private fun nonceTx(wallet: Pubkey, ix: Instruction, n: DurableNonce, preview: SignaturePreview, key: String) =
        Prepared(LegacyTx.wire(LegacyTx.compile(wallet, n.value, n.wrap(ix)), 1), preview, Long.MAX_VALUE, key, nonce = n)

    /** The same verified instruction on the wallet's durable nonce when it has one, else [p] unchanged. */
    private suspend fun durable(wallet: Pubkey, ix: Instruction, p: Prepared): Prepared =
        nonces?.current(wallet)?.let { nonceTx(wallet, ix, it, p.preview, p.actionKey) } ?: p

    private fun isRecoverable(kind: ActionKind) = kind in setOf(
        ActionKind.ClaimProject, ActionKind.ClaimStable, ActionKind.Fallback, ActionKind.RefundExpired, ActionKind.Withdraw,
        ActionKind.RuleContributor, ActionKind.RuleSponsor, ActionKind.RevokeCancel, ActionKind.ApproveCancel,
    )

    private fun apiBody(kind: ActionKind, digest: ByteArray?, eid: ByteArray?): JSONObject? = when (kind) {
        ActionKind.Withdraw -> JSONObject().put("kind", "withdraw")
        ActionKind.Accept -> JSONObject().put("kind", "accept")
        ActionKind.Submit -> eid?.let { JSONObject().put("kind", "submit").put("evidenceId", it.toHex()) }
        ActionKind.Approve -> JSONObject().put("kind", "approve")
        ActionKind.Dispute -> eid?.let { JSONObject().put("kind", "dispute").put("evidenceId", it.toHex()) }
        ActionKind.RuleContributor -> JSONObject().put("kind", "rule").put("award", "contributor")
        ActionKind.RuleSponsor -> JSONObject().put("kind", "rule").put("award", "sponsor")
        ActionKind.ClaimProject -> JSONObject().put("kind", "claim").put("choice", "project")
        ActionKind.ClaimStable -> JSONObject().put("kind", "claim").put("choice", "stable")
        ActionKind.RefundExpired -> JSONObject().put("kind", "refund_expired")
        ActionKind.Fallback -> JSONObject().put("kind", "fallback")
        ActionKind.ApproveCancel -> JSONObject().put("kind", "approve_cancel")
        ActionKind.RevokeCancel -> JSONObject().put("kind", "revoke_cancel")
    }

    /**
     * Sign with the wallet, persist, broadcast and confirm. A wallet that alters
     * the transaction is re-verified; the pending record is written before send.
     */
    fun signAndSend(signWith: suspend (suspend () -> ByteArray) -> WalletResult<ByteArray>, signer: Pubkey, p: Prepared, expected: Instruction?): Flow<TxPhase> = flow {
        emit(TxPhase.Signing)
        // A devnet blockhash can expire in ~35 s and a wallet app can take 10 s to start, so the wallet asks
        // for the bytes before it opens and again right before the sign request. Each time, anything older
        // than a moment gets a new blockhash. Nothing else changes; if the lookup fails the last one stands.
        var wire = p.wire
        var lastValid = p.lastValidBlockHeight
        var stampedAt = p.builtAtMs
        val produce: suspend () -> ByteArray = {
            val bh = if (p.nonce != null || now() - stampedAt < JUST_BUILT_MS) null else withTimeoutOrNull(FRESH_BLOCKHASH_MS) {
                try { rpc.getLatestBlockhash() } catch (e: java.io.IOException) { android.util.Log.w("CheblerTx", "blockhash refresh failed: ${e.message}"); null }
            }
            if (bh != null && bh.lastValidBlockHeight > lastValid) {
                wire = LegacyTx.withBlockhash(p.wire, bh.blockhash)
                lastValid = bh.lastValidBlockHeight
                stampedAt = now()
            }
            wire
        }
        val signed = when (val r = signWith(produce)) {
            is WalletResult.Ok -> r.value
            WalletResult.Cancelled -> { emit(TxPhase.Cancelled); return@flow }
            is WalletResult.Declined -> { emit(TxPhase.Failed(r.message, canRetry = true)); return@flow }
            is WalletResult.Failed -> { emit(TxPhase.Failed(r.message, canRetry = true)); return@flow }
        }
        var walletBlockhash = false
        try {
            val d = LegacyTx.decode(signed)
            val original = LegacyTx.decode(wire)
            walletBlockhash = d.recentBlockhash != original.recentBlockhash
            if (walletBlockhash) android.util.Log.w("CheblerTx", "wallet replaced blockhash ${original.recentBlockhash} with ${d.recentBlockhash}")
            if (!d.message.contentEquals(original.message)) {
                // Some wallets add a priority fee; anything else is refused.
                if (expected == null) throw UnsafeTransaction("The wallet changed the transaction")
                TxVerifier.verify(signed, signer, expected, p.nonce)
            }
        } catch (e: Exception) {
            emit(TxPhase.Failed("Signed transaction failed verification: ${e.message}", canRetry = true)); return@flow
        }
        val sig = b58(LegacyTx.firstSignature(signed))
        val rec = PendingTx(sig, p.preview.agreement, p.actionKey, signer.base58, Base64.getEncoder().encodeToString(signed),
            lastValid, now(), p.preview.action, p.nonce?.account?.base58)
        pending.save(rec)
        emit(TxPhase.Pending(sig))
        try {
            rpc.sendTransaction(signed)
        } catch (e: HttpException) {
            // Rate-limited or a server fault: it may not have been taken yet. Tracking sends it again.
            if (e.status == 429 || e.status >= 500) { emitAll(track(rec)); return@flow }
            // Preflight rejection: the chain refused it, nothing landed.
            pending.remove(sig)
            android.util.Log.w("CheblerTx", "send rejected: ${e.message}")
            val msg = if (walletBlockhash && e.message.contains("Blockhash not found", true))
                "Your wallet signed for a different Solana network, so devnet does not recognise it. In Phantom, open Settings → Developer Settings and set the testnet network to Solana Devnet, then try again."
            else explain(e.message)
            emit(TxPhase.Failed(msg, canRetry = true, signature = sig)); return@flow
        } catch (e: OfflineException) {
            // Unknown whether it reached a leader: keep the record and poll.
        }
        emitAll(track(rec))
    }

    /** Follow a saved signature to a final answer. Used after send and on app restart. */
    fun track(rec: PendingTx): Flow<TxPhase> = flow {
        emit(TxPhase.Pending(rec.signature))
        val signed = Base64.getDecoder().decode(rec.signedWireB64)
        var resent = 0
        val firstSeenMs = now()
        while (true) {
            val st = try { rpc.getSignatureStatus(rec.signature) } catch (e: java.io.IOException) { null }
            if (st?.err != null) {
                pending.remove(rec.signature)
                spent(rec, signed)
                emit(TxPhase.Failed(explain(st.err), canRetry = true, signature = rec.signature)); return@flow
            }
            if (st?.confirmation == "confirmed" || st?.confirmation == "finalized") {
                pending.remove(rec.signature)
                spent(rec, signed)
                runCatching { readAgreement(Pubkey.of(rec.agreement)) }
                runCatching { if (api.configured) api.receipt(rec.signature) }
                emit(TxPhase.Confirmed(rec.signature)); return@flow
            }
            if (rec.nonceAccount != null && nonces != null) {
                val failure = if (st == null) trackNonce(rec, signed, firstSeenMs) else null
                if (failure != null) {
                    pending.remove(rec.signature)
                    emit(TxPhase.Failed(failure, canRetry = true, signature = rec.signature)); return@flow
                }
                delay(pollMs)
                continue
            }
            val height = try { rpc.getBlockHeight() } catch (e: java.io.IOException) { null }
            if (height != null && height > rec.lastValidBlockHeight) {
                // Expired: check once more, then let the user rebuild from fresh chain state.
                val last = try { rpc.getSignatureStatus(rec.signature) } catch (e: java.io.IOException) { delay(pollMs); continue }
                if (last?.confirmation == null) {
                    pending.remove(rec.signature)
                    emit(TxPhase.Failed("The transaction expired before it landed. Nothing was transferred; refresh and try again.", canRetry = true, signature = rec.signature))
                    return@flow
                }
            } else if (st == null && height != null && resent < 3) {
                resent++
                runCatching { rpc.sendTransaction(signed) }
            }
            delay(pollMs)
        }
    }

    /**
     * A nonce transaction with no status yet: send it again while its nonce is unspent. Returns a message
     * once it is finished without landing. Retrying is safe: the next attempt is built on the same nonce
     * value, so at most one of the two can ever land.
     */
    private suspend fun trackNonce(rec: PendingTx, signed: ByteArray, sinceMs: Long): String? {
        val value = LegacyTx.decode(signed).recentBlockhash
        val current = nonces!!.valueOf(Pubkey.of(rec.nonceAccount!!))
        if (current != null && current != value) {
            // Spent: by this transaction (its status may lag) or by another one.
            repeat(5) {
                delay(pollMs)
                val st = try { rpc.getSignatureStatus(rec.signature) } catch (e: java.io.IOException) { return null }
                if (st != null) return null
            }
            return "Another transaction from your wallet went through first. Nothing was transferred by this one; refresh and try again."
        }
        try { rpc.sendTransaction(signed) } catch (e: java.io.IOException) { android.util.Log.w("CheblerTx", "re-send failed: ${e.message}") }
        return if (now() - sinceMs > NONCE_PATIENCE_MS) "Devnet has not taken the transaction yet. It is safe to try again: only one of the two can go through." else null
    }

    private fun spent(rec: PendingTx, signed: ByteArray) {
        val account = rec.nonceAccount?.let(Pubkey::of) ?: return
        nonces?.markSpent(account, LegacyTx.decode(signed).recentBlockhash)
    }

    private fun explain(raw: String): String = when {
        raw.contains("0x1") && raw.contains("insufficient", true) -> "Insufficient token balance for this transfer"
        raw.contains("Blockhash not found", true) -> "The transaction's blockhash is stale. Refresh and try again."
        raw.contains("6013") || raw.contains("InvalidState") -> "The agreement changed state before this landed (someone else acted). Refresh to see the latest state."
        raw.contains("6014") || raw.contains("DeadlinePassed") -> "The deadline passed before this landed."
        raw.contains("6015") || raw.contains("NotYetEligible") -> "Not yet eligible by chain time. Try again after the deadline."
        raw.contains("6019") || raw.contains("StaleApproval") -> "Your approval refers to an older state. Refresh and approve again."
        raw.contains("insufficient lamports", true) || raw.contains("InsufficientFundsForFee") -> "Not enough devnet SOL for fees."
        else -> "Transaction failed: $raw"
    }
}

class InsufficientFunds(message: String) : Exception(message)

