package app.chebler.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chebler.R

enum class Dest(val route: String, val label: String, @DrawableRes val rest: Int, @DrawableRes val selected: Int) {
    Offers("inbox", "Offers", R.drawable.cb_nav_offers_rest, R.drawable.cb_nav_offers_selected),
    Workroom("workroom", "Workroom", R.drawable.cb_brand, R.drawable.cb_brand),
    Scenarios("scenarios", "Scenarios", R.drawable.cb_nav_scenarios_rest, R.drawable.cb_nav_scenarios_selected);

    companion object {
        /** Offers for inspection and terms, Workroom for funding through settlement, Scenarios for the examples. */
        fun of(route: String?): Dest? = when {
            route == null -> null
            route == "scenarios" -> Scenarios
            route == "workroom" || route.startsWith("agreement/") || route.startsWith("receipt/") || route == "open" -> Workroom
            else -> Offers
        }
    }
}

private val LensFill = Brush.radialGradient(
    0f to Color(0xFF8595B8), 0.29f to Color(0xFF526382), 0.64f to Color(0xFF323A4F), 1f to Color(0xFF22293C),
    center = Offset(17f * 2.75f, 8f * 2.75f), radius = 150f,
)

/**
 * Floating light dock. Offers and Scenarios are labelled side destinations; Workroom is a raised
 * slate lens carrying the white split-C. The opaque light fill is the fallback the brief allows
 * when backdrop blur is unavailable (Compose cannot blur content behind a sibling).
 */
@Composable
fun BottomBar(current: Dest?, onSelect: (Dest) -> Unit) {
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 13.dp, end = 13.dp, bottom = 11.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp).shadow(14.dp, RoundedCornerShape(32.dp), ambientColor = Color(0x33323A4F), spotColor = Color(0x40323A4F))
            .clip(RoundedCornerShape(32.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFFBFCFF), Cb.Dock)))
            .border(1.dp, Color(0xF0FFFFFF), RoundedCornerShape(32.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp).selectableGroup(),
            verticalAlignment = Alignment.Bottom) {
            Dest.entries.forEach { d ->
                val on = d == current
                Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp))
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(d) }).padding(bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    if (d != Dest.Workroom) {
                        Box(Modifier.size(width = 54.dp, height = 31.dp).clip(RoundedCornerShape(20.dp))
                            .background(if (on) Cb.DockGlyphOn else Color.Transparent), contentAlignment = Alignment.Center) {
                            Icon(painterResource(if (on) d.selected else d.rest), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(24.dp))
                        }
                    }
                    Text(d.label, color = if (on) Cb.DockInkOn else Cb.DockInk, fontSize = 11.sp, lineHeight = 16.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center)
                }
            }
        }
        // Raised lens over the centre destination (drawn above the capsule; the tap target is the centre column).
        Box(Modifier.align(Alignment.BottomCenter).offset(y = (-26).dp).size(if (current == Dest.Workroom) 62.dp else 54.dp)
            .then(if (current == Dest.Workroom) Modifier.border(2.dp, Color(0xFF7385A8), CircleShape).padding(2.dp).border(2.dp, Color.White, CircleShape) else Modifier),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(54.dp).shadow(8.dp, CircleShape, spotColor = Color(0x7025304D)).clip(CircleShape).background(LensFill)
                .border(1.dp, Color(0xFF52617F), CircleShape)
                .drawBehind {
                    // Upper-left highlight and beveled lower edge.
                    drawCircle(Color(0x33FFFFFF), radius = size.minDimension * 0.42f, center = Offset(size.width * 0.36f, size.height * 0.3f))
                    drawArc(Color(0x66161E34), 20f, 140f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                }, contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.cb_brand), contentDescription = null, tint = Color.White, modifier = Modifier.size(33.dp))
            }
        }
    }
}
