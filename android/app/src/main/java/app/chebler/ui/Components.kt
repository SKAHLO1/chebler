package app.chebler.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.chebler.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

val Gutter = 20.dp

@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, color: Color = LocalCb.current.accent) =
    Text(text, style = CbType.eyebrow, color = color, modifier = modifier)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) =
    Text(text, style = CbType.display, color = LocalCb.current.accent, modifier = modifier.padding(top = 4.dp, bottom = 10.dp).semantics { heading() })

@Composable
fun Section(text: String) =
    Text(text, style = CbType.title, color = LocalCb.current.ink, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp).semantics { heading() })

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, style = CbType.body, color = LocalCb.current.muted, modifier = modifier.padding(vertical = 4.dp))

@Composable
fun CbIcon(@DrawableRes id: Int, label: String?, modifier: Modifier = Modifier, tint: Color = LocalCb.current.ink) =
    Icon(painterResource(id), contentDescription = label, tint = tint, modifier = modifier.size(20.dp))

/** White top bar: split-C mark, wordmark text, network chip and wallet entry. */
@Composable
fun BrandBar(cluster: String, onSettings: (() -> Unit)? = null) {
    val cb = LocalCb.current
    Column(Modifier.fillMaxWidth().background(cb.sheet)) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            // Two-tone mark keeps its built-in colours.
            Image(painterResource(R.drawable.cb_brand), contentDescription = null, modifier = Modifier.size(24.dp))
            Text(" Chebler", style = CbType.title.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp), color = cb.accent,
                modifier = Modifier.semantics { heading() })
            Spacer(Modifier.weight(1f))
            Chip("${cluster.replaceFirstChar { it.uppercase() }} · test assets")
            if (onSettings != null) {
                // A filled slate disc so the wallet/settings entry reads as a button, not a faint glyph.
                Box(Modifier.size(48.dp).clickable(onClickLabel = "Open wallet and settings", onClick = onSettings), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(38.dp).shadow(3.dp, CircleShape).background(Color(0xFF323A4F), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.cb_wallet), contentDescription = "Wallet and settings", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier) {
    val cb = LocalCb.current
    Text(text, style = CbType.small.copy(fontWeight = FontWeight.SemiBold), color = cb.accent, modifier = modifier
        .background(cb.mint, CircleShape).padding(horizontal = 11.dp, vertical = 6.dp))
}

@Composable
fun Tag(text: String) {
    val cb = LocalCb.current
    Text(text, style = CbType.small, color = cb.accent, modifier = Modifier.background(cb.mint, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp))
}

/** Transparent floating objects. The vault marks escrow, the gecko market inspection, the paired tokens the payout choice. */
enum class Art(@DrawableRes val res: Int) { Escrow(R.drawable.cb_escrow), Market(R.drawable.cb_market), Payout(R.drawable.cb_payout) }

/**
 * Decorative object beside the summary: floats 7 dp with a slight tilt on a four-second loop.
 * Motion stops with reduced motion or when the screen is not resumed; controls and numerals never move.
 */
@Composable
fun FloatingArt(art: Art, modifier: Modifier = Modifier, size: Dp = 108.dp) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val active by lifecycle.currentStateFlow.collectAsState()
    val animate = !LocalReduceMotion.current && active.isAtLeast(Lifecycle.State.RESUMED)
    val phase = if (animate) {
        rememberInfiniteTransition(label = "float").animateFloat(0f, 1f,
            infiniteRepeatable(tween(2000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "phase").value
    } else 0f
    Image(painterResource(art.res), contentDescription = null, contentScale = ContentScale.Fit,
        modifier = modifier.size(size).graphicsLayer {
            translationY = -7.dp.toPx() * phase
            rotationZ = -1.5f + 3f * phase
        })
}

/** Screen summary on the page gradient: eyebrow, title, optional figure and caption, with the floating object to the right. */
@Composable
fun Overview(eyebrow: String, title: String, art: Art, value: String? = null, unit: String? = null, caption: String? = null) {
    val cb = LocalCb.current
    Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 12.dp, top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(eyebrow, style = CbType.small.copy(fontWeight = FontWeight.Medium), color = cb.muted)
            Text(title, style = CbType.display, color = cb.accent, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
            if (value != null) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
                Text(value, style = CbType.hero, color = cb.ink)
                if (unit != null) Text(" $unit", style = CbType.small.copy(fontWeight = FontWeight.Medium), color = cb.ink, modifier = Modifier.padding(bottom = 3.dp))
            }
            if (caption != null) Text(caption, style = CbType.small, color = cb.muted, modifier = Modifier.padding(top = 2.dp))
        }
        FloatingArt(art)
    }
}

/** Space the floating dock and the system navigation inset need below scrolling content. */
@Composable
fun DockClearance() = Spacer(Modifier.height(104.dp).windowInsetsBottomHeight(WindowInsets.navigationBars))

/** White content sheet with rounded top; extends to the bottom of the viewport and reserves dock clearance. */
@Composable
fun Sheet(content: @Composable ColumnScope.() -> Unit) {
    val cb = LocalCb.current
    val minH = (LocalConfiguration.current.screenHeightDp * 0.55f).dp
    Column(Modifier.fillMaxWidth().heightIn(min = minH)
        .background(cb.sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
        .padding(start = Gutter, end = Gutter, top = 22.dp)) {
        content()
        Spacer(Modifier.height(104.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

/** Sheet segment for lazy lists: the first carries the rounded top, all share the white surface. */
fun Modifier.sheetPart(top: Boolean = false): Modifier = composed {
    val cb = LocalCb.current
    if (top) this.fillMaxWidth().background(cb.sheet, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).padding(top = 22.dp)
    else this.fillMaxWidth().background(cb.sheet)
}

/** Slate pill shortcut with white icon and label. */
@Composable
fun Shortcut(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Row(modifier.heightIn(min = 48.dp).pressScale(press).clip(RoundedCornerShape(24.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF3D465D), Cb.Slate)))
        .clickable(interactionSource = press, indication = LocalIndication.current, onClickLabel = "Open $label", role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(label, style = CbType.small.copy(fontWeight = FontWeight.SemiBold), color = Color.White, modifier = Modifier.padding(start = 5.dp), maxLines = 1)
    }
}

/** Agreement card: both funded amounts and the account stub on a quiet mist surface. Text is live and merged for screen readers. */
@Composable
fun Voucher(eyebrow: String, title: String, stubLeft: String, stubRight: String, modifier: Modifier = Modifier) {
    val cb = LocalCb.current
    val shape = RoundedCornerShape(24.dp)
    Column(modifier.fillMaxWidth().padding(vertical = 10.dp).clip(shape)
        .background(Brush.linearGradient(listOf(Color(0xFF3B4560), Cb.Slate, Color(0xFF262D40)), start = Offset.Zero, end = Offset.Infinite))
        .drawBehind {
            // Soft light bloom in the upper right, like light catching a card.
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), center = Offset(size.width * 0.92f, 0f), radius = size.width * 0.55f),
                radius = size.width * 0.55f, center = Offset(size.width * 0.92f, 0f))
        }
        .semantics(mergeDescendants = true) {}.padding(8.dp)) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 14.dp)) {
            Text(eyebrow, style = CbType.small.copy(fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = 0.72f))
            Text(title, style = CbType.hero, color = Color.White, modifier = Modifier.padding(top = 4.dp))
        }
        FlowRow(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stubLeft, style = CbType.mono, color = Color.White.copy(alpha = 0.92f), modifier = Modifier.padding(end = 12.dp))
            Text(stubRight, style = CbType.mono, color = Color.White.copy(alpha = 0.92f), textAlign = TextAlign.End)
        }
    }
}

/** A label/value row with tabular digits; wraps at large font scales. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, emphasize: Boolean = false) {
    val cb = LocalCb.current
    // Consecutive stats read as one grouped card: soft segments with small gaps instead of hairlines.
    FlowRow(modifier.fillMaxWidth().padding(vertical = 1.5.dp).clip(RoundedCornerShape(12.dp))
        .background(if (emphasize) cb.mint else cb.tile).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp)
        .semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.Center) {
        Text(label, style = CbType.small, color = cb.muted, modifier = Modifier.padding(end = 12.dp, top = 1.dp))
        Text(value, style = CbType.number, color = if (emphasize) cb.accent else cb.ink, textAlign = TextAlign.End)
    }
}

@Composable
fun NavRow(@DrawableRes icon: Int, title: String, sub: String?, trailing: String? = null, onClick: () -> Unit) {
    val cb = LocalCb.current
    val shape = RoundedCornerShape(18.dp)
    val press = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().riseIn().padding(vertical = 4.dp).pressScale(press).clip(shape).background(cb.tile)
        .clickable(interactionSource = press, indication = LocalIndication.current, onClickLabel = "Open $title", onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).background(cb.tileIcon, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) { CbIcon(icon, null, tint = cb.accent) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = cb.ink)
            if (sub != null) Text(sub, style = CbType.small, color = cb.muted)
        }
        if (trailing != null) Text(trailing, style = CbType.mono, color = cb.accent, modifier = Modifier.padding(end = 6.dp))
        Box(Modifier.size(28.dp).background(cb.tileIcon, CircleShape), contentAlignment = Alignment.Center) {
            CbIcon(R.drawable.cb_next, null, tint = cb.muted, modifier = Modifier.size(16.dp))
        }
    }
}

/** Selectable payout row: mint fill and pine border when selected (150 ms handled by default ripple). */
@Composable
fun PickRow(selected: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    val cb = LocalCb.current
    val press = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).pressScale(press).clip(RoundedCornerShape(18.dp))
        .background(if (selected) cb.mint else cb.tile)
        .border(2.dp, if (selected) cb.accent else Color.Transparent, RoundedCornerShape(18.dp))
        .selectable(selected = selected, interactionSource = press, indication = LocalIndication.current, role = Role.RadioButton, onClick = onSelect).heightIn(min = 56.dp).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(18.dp).border(1.5.dp, if (selected) cb.accent else cb.muted, CircleShape).padding(4.dp)
            .background(if (selected) cb.accent else Color.Transparent, CircleShape))
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = CbType.number, color = cb.ink)
            Text(detail, style = CbType.small, color = cb.muted)
        }
    }
}

@Composable
fun Primary(text: String, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    Button(onClick, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp),
        shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = LocalCb.current.action, contentColor = LocalCb.current.onAction)) {
        if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalCb.current.onAction); Spacer(Modifier.width(10.dp)) }
        Text(text, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center)
    }
}

@Composable
fun Secondary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 52.dp),
        shape = CircleShape, colors = ButtonDefaults.filledTonalButtonColors(containerColor = LocalCb.current.mint)) {
        Text(text, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = LocalCb.current.accent, textAlign = TextAlign.Center)
    }
}

/** Notes always pair colour with text so status never relies on colour alone. */
@Composable
fun Note(text: String, kind: NoteKind = NoteKind.Info) {
    val cb = LocalCb.current
    val (label, color) = when (kind) {
        NoteKind.Info -> "Note" to cb.accent
        NoteKind.Warning -> "Check" to cb.error
        NoteKind.Error -> "Error" to cb.error
        NoteKind.Success -> "Done" to cb.accent
    }
    val fill = if (kind == NoteKind.Warning || kind == NoteKind.Error) cb.error.copy(alpha = 0.08f) else cb.tile
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(16.dp)).background(fill)
        .padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).background(color, CircleShape))
        Text("$label: $text", style = CbType.small, color = cb.ink, modifier = Modifier.padding(start = 10.dp))
    }
}

enum class NoteKind { Info, Warning, Error, Success }

/** Live progress of a wallet connection or sign-in, announced to screen readers as it changes. */
@Composable
fun ConnectProgress(step: String?) {
    if (step == null) return
    val cb = LocalCb.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(16.dp)).background(cb.mint)
        .padding(horizontal = 14.dp, vertical = 12.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cb.accent)
        Text(step, style = CbType.small.copy(fontWeight = FontWeight.Medium), color = cb.ink, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, supporting: String? = null, error: String? = null, mono: Boolean = false) {
    OutlinedTextField(value, onChange, label = { Text(label) }, isError = error != null, singleLine = !mono || value.length < 60,
        textStyle = if (mono) CbType.mono else CbType.body,
        supportingText = (error ?: supporting)?.let { { Text(it) } }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
}

@Composable
fun ExplorerLink(label: String, url: String) {
    val uri = LocalUriHandler.current
    Text("$label ↗", style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = LocalCb.current.accent,
        modifier = Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Open in Solana Explorer (devnet)") { uri.openUri(url) }
            .padding(vertical = 12.dp).semantics { contentDescription = "$label, opens Solana Explorer on devnet" })
}

@Composable
fun Screen(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.padding(horizontal = Gutter), content = content)

/** Closes a lazy sheet: white fill to the viewport bottom plus dock clearance. */
@Composable
fun SheetEnd() {
    Column(Modifier.sheetPart().heightIn(min = (LocalConfiguration.current.screenHeightDp * 0.3f).dp)) { DockClearance() }
}

private val dateFmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/** Absolute time in the device zone plus UTC, since deadlines are chain UTC. */
fun whenText(unix: Long): String {
    val i = Instant.ofEpochSecond(unix)
    val local = i.atZone(ZoneId.systemDefault())
    return "${dateFmt.format(local)} ${local.zone.id} (${DateTimeFormatter.ofPattern("HH:mm 'UTC' d MMM").withZone(ZoneId.of("UTC")).format(i)})"
}

fun relative(unix: Long, nowSec: Long): String {
    val d = unix - nowSec
    val a = kotlin.math.abs(d)
    val span = when {
        a < 120 -> "${a}s"
        a < 7200 -> "${a / 60} min"
        a < 172800 -> "${a / 3600} h"
        else -> "${a / 86400} days"
    }
    return if (d >= 0) "in $span" else "$span ago"
}

fun ageText(observedAtMs: Long, nowMs: Long): String = "observed ${relative(observedAtMs / 1000, nowMs / 1000)}"
