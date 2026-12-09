package app.chebler.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import app.chebler.Routes
import app.chebler.core.Agreement
import app.chebler.core.Pubkey
import app.chebler.core.Units
import app.chebler.core.shortAddress
import app.chebler.data.objects
import org.json.JSONObject
import java.math.BigInteger

/**
 * Settlement receipt from chain: the signature's status from RPC, and the
 * amounts actually paid as recorded in the agreement account (plus token
 * deltas from the API's parsed transaction when available).
 */
@Composable
fun ReceiptScreen(app: AppViewModel, sig: String, pda: String, nav: NavHostController) {
    val cfg = app.graph.config
    var status by remember { mutableStateOf<String?>(null) }
    var agreement by remember { mutableStateOf<Agreement?>(null) }
    var parsed by remember { mutableStateOf<JSONObject?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(sig, tick) {
        status = runCatching { app.graph.rpc.getSignatureStatus(sig) }.getOrNull()?.let { s -> s.err?.let { "Failed: $it" } ?: s.confirmation ?: "pending" }
            ?: "not found yet"
        if (pda.isNotEmpty()) agreement = runCatching { app.graph.tx.readAgreement(Pubkey.of(pda)) }.getOrNull()
        if (app.graph.api.configured) parsed = runCatching { app.graph.api.receipt(sig) }.getOrNull()
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Screen {
            Eyebrow("Settlement receipt · devnet")
            Scene(Art.Payout, "Settlement", "Payment record")
            Heading(when (status) { "confirmed", "finalized" -> "Confirmed"; null -> "Checking…"; else -> status!!.replaceFirstChar { it.uppercase() } })
            Stat("Network", "Solana ${cfg.cluster} · test assets, no monetary value")
            Stat("Status (from RPC)", status ?: "checking…")
            Stat("Signature", shortAddress(sig))
            ExplorerLink("View transaction on Explorer (devnet)", cfg.explorerTx(sig))
            val a = agreement
            if (a != null) {
                val pSym = cfg.mapping(a.projectMint.base58)?.symbol ?: "project"
                val sSym = cfg.mapping(a.stableMint.base58)?.symbol ?: "stable"
                Section("Asset transfers")
                if (a.settledAt > 0) {
                    Payouts(a, pSym, sSym)
                    Stat("Outcome", a.outcome.name)
                    Stat("Settled at slot", a.settledSlot.toString())
                } else Muted("This action changed state without moving tokens. Current state: ${stateLabel(a, System.currentTimeMillis() / 1000)}.")
            }
            parsed?.optJSONArray("transfers")?.objects()?.filter { BigInteger(it.optString("delta", "0")).signum() > 0 }?.let { list ->
                if (list.isNotEmpty()) {
                    Section("Token balance changes (parsed transaction)")
                    list.forEach { t ->
                        val sym = cfg.mapping(t.optString("mint"))?.symbol ?: shortAddress(t.optString("mint"))
                        Stat("To ${shortAddress(t.optString("owner"))}", "+${Units.format(BigInteger(t.optString("delta")), t.optInt("decimals"))} $sym")
                    }
                }
            }
            Secondary("Refresh") { tick++ }
            if (pda.isNotEmpty()) Primary("Back to agreement") { nav.navigate(Routes.agreement(pda)) { popUpTo(Routes.INBOX) } }
        }
    }
}
