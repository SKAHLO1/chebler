package app.chebler.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.chebler.core.Units
import java.math.BigInteger
import java.text.DateFormat
import java.util.Date

/** Below 0.01 SOL a new token account (~0.002 SOL rent) plus fees may not fit. */
private const val LOW_SOL_LAMPORTS = 10_000_000L

/**
 * The connected wallet's devnet SOL (for fees) and test-token balances, read live from chain.
 * Re-read whenever the screen opens, after a confirmed transaction, or on request.
 */
@Composable
fun BalanceCard(app: AppViewModel, s: AppState) {
    val owner = s.wallet ?: return
    LaunchedEffect(owner) { app.refreshBalances() }
    val b = s.balances?.takeIf { it.owner == owner }
    Section("Wallet balance")
    if (b == null || (b.atMs == 0L && b.error == null)) {
        Muted("Reading balances from devnet…")
        return
    }
    if (b.atMs != 0L) {
        Stat("SOL (fees)", b.lamports?.let { Units.format(BigInteger.valueOf(it), 9, maxFraction = 4) } ?: "—", emphasize = true)
        b.tokens.forEach { (m, amount) ->
            Stat("${m.symbol} (${m.label})", Units.format(amount ?: BigInteger.ZERO, m.decimals, maxFraction = 4), emphasize = true)
        }
        if (b.lamports != null && b.lamports < LOW_SOL_LAMPORTS) {
            Note("Low on devnet SOL. Fees and new token accounts need a little SOL; get some from the devnet faucet in Wallet and settings.", NoteKind.Warning)
        }
    }
    b.error?.let { Note("Couldn't read balances: $it", NoteKind.Warning) }
    if (b.loading) Muted("Refreshing…") else if (b.atMs != 0L) Muted("Updated ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(b.atMs))} · devnet test assets, no monetary value")
    Secondary("Refresh balances", enabled = !b.loading) { app.refreshBalances() }
}
