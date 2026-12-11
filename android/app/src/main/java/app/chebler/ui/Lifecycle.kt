package app.chebler.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.chebler.core.Agreement
import app.chebler.core.AgreementState
import app.chebler.core.Outcome
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** True while the screen is resumed and the system allows animation. */
@Composable
fun motionAllowed(): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val active by lifecycle.currentStateFlow.collectAsState()
    return !LocalReduceMotion.current && active.isAtLeast(Lifecycle.State.RESUMED)
}

/** Springy press feedback: the surface sinks slightly while held. */
fun Modifier.pressScale(source: MutableInteractionSource): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(if (pressed && !reduce) 0.97f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Content rises 12 dp and fades in once when it first appears. Skipped with reduced motion. */
fun Modifier.riseIn(): Modifier = composed {
    if (LocalReduceMotion.current) return@composed this
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
    graphicsLayer { alpha = p.value; translationY = (1f - p.value) * 12.dp.toPx() }
}

private data class Stage(val label: String, val done: Boolean)

private fun stages(a: Agreement): List<Stage> {
    val closed = a.state == AgreementState.Closed
    val reviewed = a.approvedAt > 0 || a.ruledAt > 0 || (a.submittedAt > 0 && (closed || a.state == AgreementState.Claimable))
    return listOf(
        Stage("Funded", true),
        Stage("Accepted", a.acceptedAt > 0),
        Stage("Delivered", a.submittedAt > 0),
        Stage(if (a.disputedAt > 0) "Disputed" else "Reviewed", reviewed || (a.disputedAt > 0 && closed)),
        Stage(if (closed) settledLabel(a.outcome) else "Settled", closed),
    )
}

private fun settledLabel(o: Outcome) = when (o) {
    Outcome.ClaimedProject, Outcome.ClaimedStable -> "Claimed"
    Outcome.FallbackPaid -> "Fallback"
    Outcome.MutuallyCancelled -> "Cancelled"
    Outcome.WithdrawnBeforeAccept -> "Withdrawn"
    Outcome.RefundedAcceptExpired, Outcome.RefundedDeliveryExpired, Outcome.RefundedByRuling -> "Refunded"
    Outcome.None -> "Settled"
}

/**
 * Five-stop progress track for the agreement lifecycle, read from chain timestamps.
 * Reached stops are filled; the next stop breathes softly while the screen is active.
 */
@Composable
fun LifecycleTrack(a: Agreement) {
    val cb = LocalCb.current
    val st = stages(a)
    val current = st.indexOfFirst { !it.done }
    val doneCount = st.count { it.done }
    val animate = motionAllowed()
    val pulse = if (animate && current >= 0) rememberInfiniteTransition(label = "stage").animateFloat(0f, 1f,
        infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "pulse").value else 0f
    val desc = if (current < 0) "Lifecycle complete: ${st.last().label}" else "Lifecycle stage ${current + 1} of ${st.size}: next is ${st[current].label}. $doneCount reached."
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).clip(RoundedCornerShape(20.dp)).background(cb.tile)
        .padding(horizontal = 10.dp, vertical = 16.dp).semantics { contentDescription = desc }) {
        Box(Modifier.fillMaxWidth().height(28.dp)) {
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                val n = st.size
                val step = size.width / n
                val y = size.height / 2
                for (i in 0 until n - 1) {
                    val x0 = step * (i + 0.5f) + 14.dp.toPx(); val x1 = step * (i + 1.5f) - 14.dp.toPx()
                    val reached = st[i + 1].done
                    drawLine(if (reached) cb.accent else cb.border, Offset(x0, y), Offset(x1, y), 3.dp.toPx(), StrokeCap.Round)
                }
                st.forEachIndexed { i, s ->
                    val c = Offset(step * (i + 0.5f), y)
                    when {
                        s.done -> {
                            drawCircle(cb.accent, 11.dp.toPx(), c)
                            // Check mark
                            val k = 4.5.dp.toPx()
                            drawLine(Color.White, Offset(c.x - k, c.y), Offset(c.x - k * 0.25f, c.y + k * 0.75f), 2.dp.toPx(), StrokeCap.Round)
                            drawLine(Color.White, Offset(c.x - k * 0.25f, c.y + k * 0.75f), Offset(c.x + k, c.y - k * 0.7f), 2.dp.toPx(), StrokeCap.Round)
                        }
                        i == current -> {
                            drawCircle(cb.accent.copy(alpha = 0.28f * (1f - pulse)), (11 + 6 * pulse).dp.toPx(), c)
                            drawCircle(cb.sheet, 11.dp.toPx(), c)
                            drawCircle(cb.accent, 11.dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
                            drawCircle(cb.accent, 3.5.dp.toPx(), c)
                        }
                        else -> drawCircle(cb.border, 7.dp.toPx(), c)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            st.forEachIndexed { i, s ->
                Text(s.label, style = CbType.small.copy(fontSize = 11.sp, fontWeight = if (s.done || i == current) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (s.done || i == current) cb.ink else cb.muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f), maxLines = 1)
            }
        }
    }
}

/** Start of the window that the current deadline closes. */
private fun windowStart(a: Agreement): Long = when (a.state) {
    AgreementState.Funded -> a.createdAt
    AgreementState.Active -> a.acceptedAt
    AgreementState.InReview -> a.submittedAt
    AgreementState.Disputed -> a.disputedAt
    else -> a.createdAt
}

private fun countdown(sec: Long): String {
    if (sec <= 0) return "Passed"
    val d = sec / 86400; val h = (sec % 86400) / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return when {
        d > 0 -> "${d}d ${h}h"
        h > 0 -> "${h}h ${m}m"
        else -> "${m}m ${"%02d".format(s)}s"
    }
}

/**
 * Live ring for the next deadline. The arc shows how much of the window is left; the figure ticks each second
 * while the screen is resumed. It is a display of device time only: the program clock decides every transition.
 */
@Composable
fun DeadlineRing(a: Agreement, label: String, due: Long) {
    val cb = LocalCb.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    val active = LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(active, due) { while (active) { now = System.currentTimeMillis() / 1000; delay(1000) } }
    val start = windowStart(a)
    val total = (due - start).coerceAtLeast(1)
    val left = (due - now).coerceAtLeast(0)
    val frac = (left.toFloat() / total).coerceIn(0f, 1f)
    val shown by animateFloatAsState(frac, tween(if (LocalReduceMotion.current) 0 else 600), label = "ring")
    val urgent = left in 1 until (total / 5).coerceAtLeast(60)
    val ring = if (left == 0L || urgent) cb.error else cb.accent
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(20.dp)).background(cb.tile).padding(14.dp)
        .semantics(mergeDescendants = true) { contentDescription = "$label ${relative(due, now)}, at ${whenText(due)}" },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(64.dp)) {
                val w = 6.dp.toPx()
                val inset = w / 2
                val arcSize = Size(size.width - w, size.height - w)
                drawArc(cb.border, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
                drawArc(Brush.sweepGradient(listOf(ring.copy(alpha = 0.55f), ring, ring.copy(alpha = 0.55f))), -90f, 360f * shown, false,
                    Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
            }
            Text("${(frac * 100).toInt()}%", style = CbType.small.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = Tabular), color = cb.ink)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(label, style = CbType.small, color = cb.muted)
            Text(countdown(left), style = CbType.hero, color = if (left == 0L) cb.error else cb.ink)
            Text(shortWhen(due), style = CbType.small, color = cb.muted)
        }
    }
}

private val localFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm")
private val utcFmt = DateTimeFormatter.ofPattern("HH:mm 'UTC'").withZone(ZoneId.of("UTC"))

/** Compact local time with UTC alongside, for timelines and rings. */
fun shortWhen(unix: Long): String {
    val i = Instant.ofEpochSecond(unix)
    return "${localFmt.format(i.atZone(ZoneId.systemDefault()))} · ${utcFmt.format(i)}"
}

/** Vertical activity rail: a dot per chain event joined by a soft line; the latest event is highlighted. */
@Composable
fun ActivityRail(rows: List<Pair<String, Long>>) {
    val cb = LocalCb.current
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(20.dp)).background(cb.tile).padding(horizontal = 14.dp, vertical = 10.dp)) {
        rows.forEachIndexed { i, (label, t) ->
            val last = i == rows.lastIndex
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 52.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
                Box(Modifier.width(22.dp).fillMaxHeight()) {
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width / 2
                        val cy = 13.dp.toPx()
                        if (i > 0) drawLine(cb.accent.copy(alpha = 0.35f), Offset(cx, 0f), Offset(cx, cy), 2.dp.toPx())
                        if (!last) drawLine(cb.accent.copy(alpha = 0.35f), Offset(cx, cy), Offset(cx, size.height), 2.dp.toPx())
                        if (last) {
                            drawCircle(cb.accent.copy(alpha = 0.18f), 9.dp.toPx(), Offset(cx, cy))
                            drawCircle(cb.accent, 5.dp.toPx(), Offset(cx, cy))
                        } else {
                            drawCircle(cb.sheet, 5.dp.toPx(), Offset(cx, cy))
                            drawCircle(cb.accent, 5.dp.toPx(), Offset(cx, cy), style = Stroke(2.dp.toPx()))
                        }
                    }
                }
                Column(Modifier.weight(1f).padding(start = 10.dp, top = 3.dp, bottom = 10.dp)) {
                    Text(label, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = cb.ink)
                    Text(shortWhen(t), style = CbType.small.copy(fontFeatureSettings = Tabular), color = cb.muted)
                }
            }
        }
    }
}

