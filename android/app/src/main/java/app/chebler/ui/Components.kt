package app.chebler.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
    Text(text.uppercase(), style = CbType.eyebrow, color = color, modifier = modifier)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) =
    Text(text, style = CbType.display, color = LocalCb.current.ink, modifier = modifier.padding(top = 4.dp, bottom = 10.dp).semantics { heading() })

@Composable
fun Section(text: String) =
    Text(text, style = CbType.title, color = LocalCb.current.ink, modifier = Modifier.padding(top = 22.dp, bottom = 8.dp).semantics { heading() })

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) = Text(text, style = CbType.body, color = LocalCb.current.muted, modifier = modifier.padding(vertical = 4.dp))

@Composable
fun CbIcon(@DrawableRes id: Int, label: String?, modifier: Modifier = Modifier, tint: Color = LocalCb.current.ink) =
    Icon(painterResource(id), contentDescription = label, tint = tint, modifier = modifier.size(20.dp))

/** Brand mark + chip. The full wordmark image is used on the inbox header. */
@Composable
fun BrandBar(cluster: String, onSettings: (() -> Unit)? = null) {
    val cb = LocalCb.current
    Row(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.cb_brand), contentDescription = "Chebler", modifier = Modifier.size(28.dp), colorFilter = ColorFilter.tint(cb.accent))
        Text(" Chebler", style = CbType.title, color = cb.ink)
        Spacer(Modifier.weight(1f))
        Chip("${cluster.uppercase()} · TEST ASSETS")
        if (onSettings != null) {
            Box(Modifier.size(48.dp).clickable(onClickLabel = "Open wallet and settings", onClick = onSettings), contentAlignment = Alignment.Center) {
                CbIcon(R.drawable.cb_wallet, "Wallet and settings")
            }
        }
    }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier) {
    val cb = LocalCb.current
    Text(text, style = CbType.eyebrow, color = cb.accent, modifier = modifier
        .border(1.dp, cb.border, RoundedCornerShape(20.dp)).background(cb.wash, RoundedCornerShape(20.dp)).padding(horizontal = 9.dp, vertical = 5.dp))
}

@Composable
fun Tag(text: String) {
    val cb = LocalCb.current
    Text(text, style = CbType.small, color = cb.accent, modifier = Modifier.background(cb.candy, RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 3.dp))
}

/** The engraved voucher: funded offer and payout surfaces. */
@Composable
fun Voucher(eyebrow: String, title: String, stubLeft: String, stubRight: String, modifier: Modifier = Modifier) {
    val paper = LocalCb.current.paper
    Box(modifier.fillMaxWidth().padding(vertical = 12.dp).clip(RoundedCornerShape(18.dp)).background(Cb.Cherry)
        .semantics(mergeDescendants = true) {}) {
        Image(painterResource(R.drawable.cb_seal), contentDescription = null, colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.9f)),
            modifier = Modifier.size(190.dp).align(Alignment.TopEnd).offset(x = 52.dp, y = (-44).dp))
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp)) {
            Eyebrow(eyebrow, color = Color.White)
            Text(title, style = CbType.title.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = Tabular), color = Color.White,
                modifier = Modifier.fillMaxWidth(0.72f).padding(top = 14.dp, bottom = 18.dp))
            Box(Modifier.fillMaxWidth()) {
                Canvas(Modifier.fillMaxWidth().height(1.dp)) {
                    drawLine(Color(0xFFF0B9CA), Offset.Zero, Offset(size.width, 0f), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                }
                Box(Modifier.size(14.dp).offset(x = (-23).dp, y = (-7).dp).background(paper, CircleShape))
                Box(Modifier.size(14.dp).align(Alignment.TopEnd).offset(x = 23.dp, y = (-7).dp).background(paper, CircleShape))
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stubLeft, style = CbType.mono, color = Color.White)
                Text(stubRight, style = CbType.mono, color = Color.White, textAlign = TextAlign.End)
            }
        }
    }
}

/** A label/value row with tabular digits; wraps at large font scales. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, emphasize: Boolean = false) {
    val cb = LocalCb.current
    FlowRow(modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = CbType.small, color = cb.muted, modifier = Modifier.padding(end = 12.dp))
        Text(value, style = CbType.number, color = if (emphasize) cb.accent else cb.ink, textAlign = TextAlign.End)
    }
    Divider()
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(LocalCb.current.border))

@Composable
fun NavRow(@DrawableRes icon: Int, title: String, sub: String?, trailing: String? = null, onClick: () -> Unit) {
    val cb = LocalCb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = "Open $title", onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(cb.candy, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { CbIcon(icon, null, tint = cb.accent) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = cb.ink)
            if (sub != null) Text(sub, style = CbType.small, color = cb.muted)
        }
        if (trailing != null) Text(trailing, style = CbType.mono, color = cb.accent)
        CbIcon(R.drawable.cb_next, null, tint = cb.muted)
    }
    Divider()
}

/** Selectable payout row: candy fill and cherry border when selected (150 ms handled by default ripple). */
@Composable
fun PickRow(selected: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    val cb = LocalCb.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(12.dp))
        .background(if (selected) cb.candy else Color.Transparent)
        .border(if (selected) 2.dp else 1.dp, if (selected) cb.accent else cb.border, RoundedCornerShape(12.dp))
        .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect).heightIn(min = 56.dp).padding(14.dp),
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
        shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = LocalCb.current.ink, contentColor = LocalCb.current.paper)) {
        if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalCb.current.paper); Spacer(Modifier.width(10.dp)) }
        Text(text, style = CbType.body.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.Center)
    }
}

@Composable
fun Secondary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 52.dp),
        shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, LocalCb.current.border)) {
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
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).background(cb.wash).padding(12.dp).semantics(mergeDescendants = true) {}) {
        Box(Modifier.width(3.dp).heightIn(min = 18.dp).background(color))
        Text("$label: $text", style = CbType.small, color = cb.ink, modifier = Modifier.padding(start = 10.dp))
    }
}

enum class NoteKind { Info, Warning, Error, Success }

@Composable
fun Field(label: String, value: String, onChange: (String) -> Unit, supporting: String? = null, error: String? = null, mono: Boolean = false) {
    OutlinedTextField(value, onChange, label = { Text(label) }, isError = error != null, singleLine = !mono || value.length < 60,
        textStyle = if (mono) CbType.mono else CbType.body,
        supportingText = (error ?: supporting)?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
}

@Composable
fun ExplorerLink(label: String, url: String) {
    val uri = LocalUriHandler.current
    Text("$label ↗", style = CbType.body.copy(fontWeight = FontWeight.SemiBold), color = LocalCb.current.accent,
        modifier = Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Open in Solana Explorer (devnet)") { uri.openUri(url) }
            .padding(vertical = 12.dp).semantics { contentDescription = "$label, opens Solana Explorer on devnet" })
}

@Composable
fun Screen(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(horizontal = Gutter), content = content)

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
