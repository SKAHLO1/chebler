package app.chebler.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.chebler.core.Units
import app.chebler.core.shortAddress
import java.math.BigInteger
import java.text.DateFormat
import java.util.Date

/** Below 0.01 SOL a new token account (~0.002 SOL rent) plus fees may not fit. */
private const val LOW_SOL_LAMPORTS = 10_000_000L

/**
 * Chebler's own slates: the button fill, the dock glyph and the icon tint (and their night steps).
 * They differ in lightness rather than hue, so they stay apart for colour-blind readers; the palest one
 * is low-contrast on the sheet, so every segment is also named in text beside it.
 */
private val SeriesLight = listOf(Color(0xFF323A4F), Color(0xFF7385A8), Color(0xFFC1CAE0))
private val SeriesDark = listOf(Color(0xFFDCE2EF), Color(0xFF8595B8), Color(0xFF526382))

private data class Slice(val name: String, val amount: String, val color: Color)

/**
 * The connected wallet's devnet SOL (for fees) and test-token balances, read live from chain, as a
 * ring with one colour per token and the token's name and amount beside its segment. The tokens have
 * no common unit, so segments are equal: the ring identifies each balance, it does not compare them.
 * Re-read whenever the screen opens, after a confirmed transaction, or on request.
 */
@Composable
fun BalanceCard(app: AppViewModel, s: AppState) {
    val owner = s.wallet ?: return
    // On resume, not merely on wallet change: some systems cut the network while a wallet app is in front.
    LifecycleResumeEffect(owner) { app.refreshBalances(); onPauseOrDispose { } }
    val b = s.balances?.takeIf { it.owner == owner }
    Section("Wallet balance")
    if (b == null || (b.atMs == 0L && b.error == null)) {
        Muted("Reading balances from devnet…")
        return
    }
    if (b.atMs != 0L) {
        val palette = if (isSystemInDarkTheme()) SeriesDark else SeriesLight
        val slices = buildList {
            add(Slice("SOL", b.lamports?.let { Units.format(BigInteger.valueOf(it), 9, maxFraction = 4) } ?: "—", palette[0]))
            b.tokens.take(palette.size - 1).forEachIndexed { i, (m, amount) ->
                add(Slice(m.symbol, Units.format(amount ?: BigInteger.ZERO, m.decimals, maxFraction = 4), palette[i + 1]))
            }
        }
        BalanceRing(slices, shortAddress(owner))
        if (b.lamports != null && b.lamports < LOW_SOL_LAMPORTS) {
            Note("Low on devnet SOL. Fees and new token accounts need a little SOL; get some from the devnet faucet in Wallet and settings.", NoteKind.Warning)
        }
    }
    b.error?.let { Note("Couldn't read balances: $it", NoteKind.Warning) }
    if (b.loading) Muted("Refreshing…") else if (b.atMs != 0L) Muted("Updated ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(b.atMs))} · devnet test assets, no monetary value")
    Secondary("Refresh balances", enabled = !b.loading) { app.refreshBalances() }
}

/**
 * Equal segments clockwise from 12 o'clock: slice 0 spans the upper right, slice 1 the bottom and
 * slice 2 the upper left. Labels sit outside the ring beside their segment, in a layout that grows with
 * font scale instead of overlapping: the two upper labels in a row above, the bottom one below.
 */
@Composable
private fun BalanceRing(slices: List<Slice>, center: String) {
    val cb = LocalCb.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clearAndSetSemantics {
            contentDescription = "Wallet balance: " + slices.joinToString(", ") { "${it.amount} ${it.name}" }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (slices.size == 3) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                RingLabel(slices[2], Alignment.Start)
                RingLabel(slices[0], Alignment.End)
            }
            Spacer(Modifier.size(4.dp))
        }
        Box(Modifier.size(156.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(156.dp)) {
                val stroke = 22.dp.toPx()
                val radius = (size.width - stroke) / 2
                val sweep = 360f / slices.size
                // A 2 dp surface gap between neighbouring segments, measured on the ring's centre line.
                val gapDeg = Math.toDegrees(2.dp.toPx() / radius.toDouble()).toFloat()
                slices.forEachIndexed { i, sl ->
                    drawArc(sl.color, startAngle = -90f + i * sweep + gapDeg / 2, sweepAngle = sweep - gapDeg, useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2), size = Size(radius * 2, radius * 2), style = Stroke(stroke, cap = StrokeCap.Butt))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Devnet", style = CbType.small, color = cb.muted)
                Text(center, style = CbType.mono, color = cb.ink)
            }
        }
        if (slices.size == 3) {
            Spacer(Modifier.size(4.dp))
            RingLabel(slices[1], Alignment.CenterHorizontally)
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                slices.forEach { RingLabel(it, Alignment.CenterHorizontally) }
            }
        }
    }
}

/** Colour key dot plus the token name, with the amount underneath; text stays in the text inks. */
@Composable
private fun RingLabel(s: Slice, align: Alignment.Horizontal) {
    val cb = LocalCb.current
    val textAlign = when (align) { Alignment.Start -> TextAlign.Start; Alignment.End -> TextAlign.End; else -> TextAlign.Center }
    Column(horizontalAlignment = align) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(s.color, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(s.name, style = CbType.small.copy(fontWeight = FontWeight.Medium), color = cb.muted)
        }
        Text(s.amount, style = CbType.number, color = cb.ink, textAlign = textAlign)
    }
}
