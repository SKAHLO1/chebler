package app.chebler.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import app.chebler.core.Units
import app.chebler.core.shortAddress
import app.chebler.data.HttpException
import app.chebler.data.objects
import app.chebler.data.str
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant

const val SOL_FAUCET_URL = "https://faucet.solana.com"

/**
 * Self-service devnet test tokens for the connected wallet, plus the public SOL faucet
 * for fees. Tokens come from the API's faucet wallet, at most once a day per wallet.
 */
@Composable
fun FaucetPanel(app: AppViewModel, s: AppState, host: ComponentActivity) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val clip = LocalClipboardManager.current
    var status by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val sess = app.state.value.session ?: return
        status = runCatching { app.graph.api.faucetStatus(sess) }.getOrNull()
    }
    LaunchedEffect(s.wallet, s.session) { if (s.session != null) refresh() }

    Section("Test tokens")
    Muted("Agreements on devnet use tUSDC and tJUP test tokens with no monetary value. Fees are paid in devnet SOL.")
    val wallet = s.wallet
    if (wallet == null) {
        Muted("Connect a wallet to receive test tokens.")
        Primary("Connect wallet", busy = s.busy) { app.connect(host) }
        ConnectProgress(s.connectStep)
        if (s.connectStep == null) s.message?.let { Note(it, NoteKind.Warning) }
        Secondary("Get devnet SOL for fees") { uri.openUri(SOL_FAUCET_URL) }
        return
    }
    if (!app.graph.api.configured) {
        Note("This build has no Chebler API, so the test-token faucet is unavailable.", NoteKind.Warning)
    } else {
        val st = status
        st?.optJSONArray("amounts")?.objects()?.takeIf { it.isNotEmpty() }?.let { amounts ->
            Stat("Each claim", amounts.joinToString(" and ") { a -> "${Units.format(Units.parseBase(a.getString("amount")), a.getInt("decimals"))} ${a.getString("symbol")}" })
        }
        val nextAt = st?.str("nextAt")?.let { Instant.parse(it).epochSecond }
        if (st != null && st.str("reason") == "not_configured") {
            Note("The test-token faucet is not set up on this server yet.", NoteKind.Warning)
        } else if (nextAt != null) {
            Muted("This wallet can claim again ${whenText(nextAt)}.")
        } else {
            if (s.session == null) Muted("Your wallet will ask you to sign a one-time sign-in message first.")
            Primary("Get test tokens", busy = busy) {
                scope.launch {
                    busy = true; error = null; result = null
                    try {
                        val sess = app.ensureSession(host)
                        if (sess == null) {
                            // Cancelled sign-ins stay quiet; real failures carry the wallet's reason.
                            error = app.state.value.message
                            return@launch
                        }
                        result = app.graph.api.claimFaucet(sess)
                        // The transfer confirms a few seconds later; read balances again then.
                        launch { kotlinx.coroutines.delay(6_000); app.refreshBalances() }
                    } catch (e: HttpException) {
                        error = e.message
                    } catch (e: Exception) {
                        error = SignController.describe(e)
                    } finally {
                        busy = false
                        refresh()
                    }
                }
            }
        }
        result?.let { r ->
            Note("Sent to ${shortAddress(wallet)}. Balances update once the transfer confirms.", NoteKind.Success)
            ExplorerLink("View the transfer", r.getString("explorer"))
        }
        ConnectProgress(s.connectStep)
        if (s.connectStep == null) error?.let { Note(it, NoteKind.Error) }
    }
    Secondary("Get devnet SOL for fees") { uri.openUri(SOL_FAUCET_URL) }
    Secondary(if (copied) "Wallet address copied" else "Copy wallet address") { clip.setText(AnnotatedString(wallet)); copied = true }
    Muted("The SOL faucet opens in your browser. Paste your wallet address there and choose devnet.")
}
