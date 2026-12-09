package app.chebler.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    Workroom("workroom", "Workroom", R.drawable.cb_nav_workroom_rest, R.drawable.cb_nav_workroom_selected),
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

/** Deep pine bar; artwork keeps its own colours (tint Unspecified); 29 dp art inside a 54 dp target with a persistent label. */
@Composable
fun BottomBar(current: Dest?, onSelect: (Dest) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Cb.NavBar).navigationBarsPadding().padding(horizontal = 9.dp, vertical = 6.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Dest.entries.forEach { d ->
            val on = d == current
            Column(Modifier.weight(1f).heightIn(min = 54.dp).clip(RoundedCornerShape(14.dp))
                .background(if (on) Cb.NavSelected else Color.Transparent)
                .selectable(selected = on, role = Role.Tab, onClick = { onSelect(d) }).padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(painterResource(if (on) d.selected else d.rest), contentDescription = null, tint = Color.Unspecified, modifier = Modifier.size(29.dp))
                Text(d.label, color = if (on) Cb.NavSelectedInk else Cb.NavInk, fontSize = 11.sp, lineHeight = 14.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
