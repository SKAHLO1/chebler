package app.chebler.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.chebler.Routes
import app.chebler.core.Pubkey
import app.chebler.core.Units
import app.chebler.core.shortAddress
import app.chebler.data.MarketRepo
import app.chebler.data.objects
import app.chebler.data.str
import org.json.JSONObject
import java.math.BigInteger
import java.time.Instant

/** Market reference, routing quote and history in separate rows. Never feeds settlement. */
@Composable
fun MarketPanel(v: MarketRepo.View?, sponsorStated: String? = null) {
    Section("Market observations")
    if (v == null) { Note("Loading market data…"); return }
    v.error?.let { Note(it, if (v.json == null) NoteKind.Warning else NoteKind.Info) }
    sponsorStated?.let { Stat("Sponsor-stated value", it) }
    val j = v.json ?: run { Muted("Market data is optional. Funding, claims and refunds never depend on it."); return }
    val id = j.optJSONObject("identity")
    id?.let {
        Stat("Reference asset", "${it.str("symbol") ?: "token"} · ${shortAddress(it.optString("referenceMint"))} (Solana mainnet)")
        if (it.has("decimals")) Stat("Decimals", "${it.optInt("decimals")} (${it.optString("decimalsSource")})")
        it.optJSONObject("settlement")?.let { s -> Stat("Settles as", "${s.optString("label")} on devnet · no monetary value") }
        if (!it.optBoolean("allowlisted")) Note("This mint is not on Chebler's allowlist. It can be inspected but not used for settlement.", NoteKind.Warning)
    }
    j.optJSONObject("error")?.let { Note(it.optString("message"), NoteKind.Warning) }
    j.optJSONObject("marketReference")?.let { m ->
        block(m, "Market reference (USD)") {
            Stat("Price (USD)", "$${m.optString("priceUsd")}")
            Stat("Value of this quantity (USD)", "$${m.optString("valueUsd")}", emphasize = true)
            m.str("volume24hUsd")?.let { Stat("24h volume (USD)", "$$it") }
            m.str("lastTradeAt")?.let { Stat("Last trade", it) }
            Muted(m.optString("source"))
        }
    }
    j.optJSONObject("history")?.let { h ->
        block(h, "30-day history (USD, daily)") {
            val c = h.optJSONArray("candles")
            val closes = if (c == null) emptyList() else List(c.length()) { c.getJSONArray(it).getDouble(4) }
            if (closes.size >= 2) Spark(closes)
            h.optJSONObject("range")?.let { r -> Stat("Range", "${r.optString("from").take(10)} → ${r.optString("to").take(10)}") }
            if (h.optBoolean("incomplete")) Note("Missing ${h.optInt("missingCandles")} of ${h.optInt("expectedCandles")} daily candles.", NoteKind.Warning)
        }
    }
    j.optJSONObject("pools")?.let { p ->
        block(p, "Largest pools") {
            p.optJSONArray("items")?.objects()?.take(3)?.forEach { pool ->
                Stat("${pool.optString("name")} (${pool.optString("dex")})", "$${pool.optString("reserveUsd")} reserve")
            }
        }
    }
    // Directly under the CoinGecko blocks; the routing quote below comes from another provider.
    Attribution(j.optString("attributionUrl").ifBlank { ATTRIBUTION_URL })
    j.optJSONObject("quote")?.let { q ->
        block(q, "Indicative route quote (USDC)") {
            Stat("Whole quantity → USDC", "${q.optString("outDisplay")} USDC", emphasize = true)
            Stat("Provider", q.optString("provider"))
            Stat("Fee basis", q.optString("feeBasis"))
            q.str("priceImpactPct")?.let { Stat("Price impact", "$it%") }
            val route = q.optJSONArray("route"); if (route != null && route.length() > 0) Stat("Route", List(route.length()) { route.getString(it) }.joinToString(" → "))
            Note("Hypothetical: ${q.optString("note")}")
        }
    }
}

@Composable
private fun block(b: JSONObject, title: String, ok: @Composable () -> Unit) {
    Text(title, style = CbType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), modifier = Modifier.padding(top = 14.dp))
    if (b.optString("status") != "ok") {
        val reason = b.optString("reason")
        val text = when (reason) {
            "rate_limited" -> "Rate limited by the provider. Try again shortly."
            "not_indexed" -> "Not indexed by the provider."
            "no_route" -> "No route for the whole quantity."
            "plan_or_key" -> "Not available with the configured market plan."
            else -> b.optString("message", "Unavailable")
        }
        Note("Unavailable: $text", NoteKind.Warning)
        return
    }
    val observed = b.optString("observedAt")
    Muted("Observed $observed${if (b.optBoolean("stale")) " · STALE" else ""}")
    if (b.optBoolean("stale")) Note("This observation is older than its freshness window.", NoteKind.Warning)
    ok()
}

@Composable
private fun Spark(values: List<Double>) {
    val cb = LocalCb.current
    val lo = values.min(); val hi = values.max()
    Canvas(Modifier.fillMaxWidth().height(64.dp).padding(vertical = 6.dp).semantics {
        contentDescription = "Daily closing prices from ${"%.4f".format(values.first())} to ${"%.4f".format(values.last())} USD, low ${"%.4f".format(lo)}, high ${"%.4f".format(hi)}"
    }) {
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val step = size.width / (values.size - 1)
        for (i in 1 until values.size) {
            val y0 = size.height - ((values[i - 1] - lo) / span * size.height).toFloat()
            val y1 = size.height - ((values[i] - lo) / span * size.height).toFloat()
            drawLine(cb.accent, Offset(step * (i - 1), y0), Offset(step * i, y1), 3f)
        }
    }
}

const val ATTRIBUTION_URL = "https://www.coingecko.com/en/api/?utm_source=chebler&utm_medium=referral"

/** CoinGecko's attribution: "Powered by CoinGecko API", linked as its attribution guide asks. */
@Composable
fun Attribution(url: String = ATTRIBUTION_URL) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val cb = LocalCb.current
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append("Powered by ")
            withStyle(androidx.compose.ui.text.SpanStyle(color = cb.accent, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)) { append("CoinGecko API") }
        },
        style = CbType.eyebrow, color = cb.muted,
        modifier = Modifier.padding(vertical = 10.dp).heightIn(min = 48.dp)
            .semantics { role = Role.Button; contentDescription = "Powered by CoinGecko API. Opens coingecko.com" }
            .clickable { runCatching { uri.openUri(url) } },
    )
}

@Composable
fun InspectScreen(app: AppViewModel, mint: String, amount: String, nav: NavHostController) {
    var view by remember { mutableStateOf<MarketRepo.View?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(mint, amount, tick) { view = null; view = app.graph.markets.load(mint, amount) }
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    val m = app.graph.config.mapping(mint)
    val decimals = m?.decimals ?: view?.json?.optJSONObject("identity")?.optInt("decimals", -1)?.takeIf { it >= 0 }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Overview("Offer inspection", "Inspect an offer", Art.Market,
            value = if (decimals != null) Units.format(BigInteger(amount), decimals) else amount,
            unit = if (decimals != null) m?.symbol ?: "tokens" else "base units", caption = "Project-token offer")
        Sheet {
            Stat("Mint", shortAddress(mint))
            Stat("Quantity (base units)", amount)
            Secondary("Copy mint address") { clip.setText(AnnotatedString(mint)) }
            Secondary("Share") {
                val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, "Token offer: $amount base units of mint $mint (Solana). Inspect in Chebler.")
                ctx.startActivity(android.content.Intent.createChooser(i, "Share offer"))
            }
            Secondary("Refresh market data") { tick++ }
            MarketPanel(view)
        }
    }
}

/** Shared text becomes a draft. Mint, decimals, quantity and restrictions must be confirmed explicitly. */
@Composable
fun ImportScreen(app: AppViewModel, text: String, nav: NavHostController) {
    val link = Regex("https://chebler\\.app/(o|a)/([A-Za-z0-9]+)").find(text)
    LaunchedEffect(link) {
        if (link != null) nav.navigate(if (link.groupValues[1] == "o") Routes.offer(link.groupValues[2]) else Routes.agreement(link.groupValues[2])) {
            popUpTo(Routes.INBOX)
        }
    }
    val candidates = remember(text) { Regex("[1-9A-HJ-NP-Za-km-z]{32,44}").findAll(text).map { it.value }.filter { Pubkey.parseOrNull(it) != null }.distinct().toList() }
    val numbers = remember(text) { Regex("(?<![A-Za-z0-9])[0-9][0-9,]*(\\.[0-9]+)?(?![A-Za-z0-9])").findAll(text).map { it.value }.toList() }
    var mint by rememberSaveable { mutableStateOf(candidates.firstOrNull() ?: "") }
    var qty by rememberSaveable { mutableStateOf(numbers.firstOrNull()?.replace(",", "") ?: "") }
    var decimals by remember { mutableStateOf<Int?>(null) }
    var restrictions by remember { mutableStateOf<String?>(null) }
    var confirmMint by rememberSaveable { mutableStateOf(false) }
    var confirmQty by rememberSaveable { mutableStateOf(false) }
    var confirmRestr by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(mint) {
        decimals = null; restrictions = null; confirmMint = false
        val k = Pubkey.parseOrNull(mint) ?: return@LaunchedEffect
        val mapped = app.graph.config.mapping(mint) ?: app.graph.config.mints.firstOrNull { it.referenceMint == mint }
        val acc = runCatching { app.graph.rpc.getAccount(k) }.getOrNull()
        if (acc != null && acc.owner.same(Pubkey.TOKEN) && acc.data.size >= 82) {
            decimals = acc.data[44].toInt() and 0xff
            val freeze = (acc.data[46].toInt() or acc.data[47].toInt() or acc.data[48].toInt() or acc.data[49].toInt()) != 0
            restrictions = if (freeze) "Has a freeze authority: not allowed for settlement" else "Standard SPL mint, no freeze authority (devnet account)"
        } else if (mapped != null) {
            decimals = mapped.decimals
            restrictions = "Allowlisted reference; settlement uses ${mapped.symbol} on devnet"
        } else {
            val v = app.graph.markets.load(mint, "0")
            decimals = v.json?.optJSONObject("identity")?.optInt("decimals", -1)?.takeIf { it >= 0 }
            restrictions = "Unknown mint: inspection only"
        }
    }
    val base = runCatching { decimals?.let { Units.toBase(qty, it) } }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Overview("Imported draft", "Confirm what was shared", Art.Market, caption = "Check the exact mint before inspecting")
        Sheet {
            Note("Shared text is untrusted. A ticker is not an identity; confirm the exact mint address and quantity.", NoteKind.Warning)
            Text(text.take(500), style = CbType.mono, color = LocalCb.current.muted, modifier = Modifier.padding(vertical = 8.dp))
            Field("Mint address", mint, { mint = it.trim() }, supporting = if (candidates.size > 1) "${candidates.size} addresses found in the text" else null, mono = true)
            Field("Quantity", qty, { qty = it; confirmQty = false }, error = base.exceptionOrNull()?.message)
            Stat("Decimals (from mint account)", decimals?.toString() ?: "resolving…")
            Stat("Restrictions", restrictions ?: "checking…")
            base.getOrNull()?.let { Stat("Base units", it.toString()) }
            Confirm("I checked the full mint address ${shortAddress(mint)}", confirmMint) { confirmMint = it }
            Confirm("The quantity and decimals are right", confirmQty) { confirmQty = it }
            Confirm("I understand the restrictions above", confirmRestr) { confirmRestr = it }
            Muted("Parties and deadlines are confirmed on the terms screen before anything is signed.")
            Primary("Inspect", enabled = confirmMint && confirmQty && confirmRestr && base.getOrNull() != null) {
                nav.navigate(Routes.inspect(mint, base.getOrThrow().toString()))
            }
        }
    }
}

@Composable
fun Confirm(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Text(label, style = CbType.body, modifier = Modifier.padding(start = 8.dp))
    }
}

fun isoAge(iso: String?): String = runCatching { relative(Instant.parse(iso).epochSecond, System.currentTimeMillis() / 1000) }.getOrDefault("unknown")
