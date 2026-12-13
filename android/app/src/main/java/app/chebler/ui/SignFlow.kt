package app.chebler.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import app.chebler.core.Instruction
import app.chebler.core.Pubkey
import app.chebler.core.UnsafeTransaction
import app.chebler.core.Units
import app.chebler.core.shortAddress
import app.chebler.data.AppConfig
import app.chebler.data.HttpException
import app.chebler.data.InsufficientFunds
import app.chebler.data.OfflineException
import app.chebler.data.ServerSlowException
import app.chebler.data.Prepared
import app.chebler.data.TxEngine
import app.chebler.data.TxPhase
import app.chebler.wallet.WalletPort
import app.chebler.wallet.WalletVisitService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SignState(
    val preparing: Boolean = false,
    val prepared: Prepared? = null,
    val expected: Instruction? = null,
    val phase: TxPhase? = null,
    val error: String? = null,
    val preparedAtMs: Long = 0,
    /**
     * Set when the user's tap on an action button is itself the request to sign: once the transaction
     * is built and verified on the device the wallet opens straight away, with the preview on screen.
     * Cleared as soon as signing starts, so a re-shown preview (changed chain state) needs a tap.
     */
    val autoSign: Boolean = false,
)

/** One controller per screen: prepare → preview → wallet → pending → confirmed / failed. */
class SignController(private val engine: TxEngine, private val wallet: WalletPort) {
    val state = MutableStateFlow(SignState())

    private var build: (suspend () -> Prepared)? = null

    fun prepare(host: ComponentActivity, expected: Instruction?, autoSign: Boolean = true, block: suspend () -> Prepared) = host.lifecycleScope.launch {
        build = block
        state.value = SignState(preparing = true, expected = expected, autoSign = autoSign)
        try {
            val p = block()
            state.update { it.copy(preparing = false, prepared = p, preparedAtMs = System.currentTimeMillis()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.update { it.copy(preparing = false, error = describe(e)) }
        }
    }

    fun confirm(host: ComponentActivity, signer: Pubkey, onConfirmed: (String) -> Unit) {
        val shown = state.value.prepared ?: return
        if (state.value.phase != null && state.value.phase !is TxPhase.Failed && state.value.phase != TxPhase.Cancelled) return
        state.update { it.copy(autoSign = false, phase = TxPhase.Signing) }
        host.lifecycleScope.launch {
            // The blockhash is restamped inside the wallet session, so a preview only needs rebuilding when it
            // has sat on screen long enough for chain state to have moved. If the rebuilt transaction says
            // anything different, show it again instead of signing.
            var p = shown
            val rebuild = build
            if (rebuild != null && System.currentTimeMillis() - state.value.preparedAtMs > FRESH_MS) {
                val fresh = try { rebuild() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    state.update { it.copy(phase = null, prepared = null, error = describe(e)) }; return@launch
                }
                if (summary(fresh) != summary(shown)) {
                    state.update { it.copy(phase = null, prepared = fresh, preparedAtMs = System.currentTimeMillis()) }
                    return@launch
                }
                p = fresh
                state.update { it.copy(prepared = fresh, preparedAtMs = System.currentTimeMillis()) }
            }
            // Send the moment the wallet answers; the service keeps the network up until Chebler is in front.
            try {
                WalletVisitService.during(host) {
                    engine.signAndSend({ produce -> wallet.signTransaction(host, produce) }, signer, p, state.value.expected).collect { ph ->
                        state.update { it.copy(phase = ph) }
                        if (ph is TxPhase.Confirmed) { host.lifecycle.withResumed { }; onConfirmed(ph.signature) }
                        if (ph is TxPhase.Cancelled) state.update { it.copy(phase = null) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never let a network answer close the app. A sent transaction stays saved and is re-checked.
                android.util.Log.w("CheblerTx", "sign flow failed", e)
                val sig = (state.value.phase as? TxPhase.Pending)?.signature
                state.update { it.copy(phase = TxPhase.Failed("Couldn't finish checking the transaction: ${describe(e)}" +
                    (if (sig != null) " It may still land; refresh from chain to see." else ""), canRetry = true, signature = sig)) }
            }
        }
    }

    private fun summary(p: Prepared) = with(p.preview) {
        listOf(network, programId, action, agreement, feePayer) + transfers.map { "${it.label}|${it.mint.base58}|${it.to.base58}|${it.amount}|${it.decimals}" }
    }

    fun reset() { state.value = SignState() }

    companion object {
        private const val FRESH_MS = 30_000L

        fun describe(e: Throwable): String = when (e) {
            is UnsafeTransaction -> "Refused before signing: ${e.message}"
            is InsufficientFunds -> e.message ?: "Insufficient funds"
            is ServerSlowException -> "The Chebler server is waking up. Nothing was signed; try again in a moment."
            is OfflineException -> "You're offline. Nothing was signed; try again when connected."
            is HttpException -> when (e.code) {
                "terms_locked" -> "Terms are locked: this agreement is already funded."
                "evidence_not_ready" -> "Finish uploading the file before signing."
                else -> e.message
            }
            else -> e.message ?: e.toString()
        }
    }
}

/** Preview naming network, program action and every amount, then the phase readout. */
@Composable
fun SignPanel(s: SignState, config: AppConfig, onConfirm: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit) {
    if (s.preparing) { Note("Reading chain and preparing the transaction…"); return }
    s.error?.let { Note(it, NoteKind.Error); Secondary("Refresh and try again", onClick = onRetry); return }
    val p = s.prepared ?: return
    // The action button was the request to sign: open the wallet now that the device has verified it.
    LaunchedEffect(p, s.autoSign) { if (s.autoSign && s.phase == null) onConfirm() }
    Column(Modifier.padding(top = 8.dp)) {
        Section("Signature preview")
        Stat("Network", "Solana ${p.preview.network} (test assets)")
        Stat("Program", shortAddress(p.preview.programId))
        Stat("Action", p.preview.action, emphasize = true)
        Stat("Agreement", shortAddress(p.preview.agreement))
        Stat("Fee payer", "${shortAddress(p.preview.feePayer)} (you)")
        if (p.preview.transfers.isEmpty()) Stat("Token transfers", "None")
        p.preview.transfers.forEach { t ->
            val sym = config.mapping(t.mint.base58)?.symbol ?: shortAddress(t.mint.base58)
            Stat("${t.label} → ${shortAddress(t.to.base58)}", "${Units.format(t.amount, t.decimals)} $sym")
        }
        Stat("Built", p.preview.builtBy)
        p.preview.note?.let { Muted(it) }
        val phase = s.phase
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            when (phase) {
                null -> { Primary("Open wallet to sign", onClick = onConfirm); Secondary("Cancel", onClick = onCancel) }
                TxPhase.Signing -> Note("Waiting for your wallet…")
                is TxPhase.Pending -> Note("Pending: sent, waiting for devnet confirmation. Signature ${shortAddress(phase.signature)}. You can leave; it is saved on this device.")
                is TxPhase.Confirmed -> Note("Confirmed on devnet.", NoteKind.Success)
                TxPhase.Cancelled -> Note("Cancelled in the wallet. Nothing was signed.")
                is TxPhase.Failed -> { Note("Failed: ${phase.message}", NoteKind.Error); Secondary("Refresh and try again", onClick = onRetry) }
            }
        }
        if (phase == null) Text("Fees are paid in devnet SOL. Amounts are fixed by the program; the wallet shows the same transaction.", style = CbType.small, color = LocalCb.current.muted)
    }
}
