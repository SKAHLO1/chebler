package app.chebler.ui

import android.Manifest
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.chebler.R
import app.chebler.Routes
import app.chebler.core.Agreement
import app.chebler.core.AgreementState
import app.chebler.core.Pubkey
import app.chebler.core.Role
import app.chebler.core.Units
import app.chebler.core.shortAddress
import app.chebler.data.str
import app.chebler.data.objects
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class InboxItem(val agreement: Agreement?, val address: String, val cachedAtMs: Long?, val role: Role?, val draftOfferId: String? = null, val draftLabel: String? = null)
data class InboxState(val loading: Boolean = false, val items: List<InboxItem> = emptyList(), val note: String? = null)

class InboxViewModel : ViewModel() {
    val state = MutableStateFlow(InboxState())

    fun load(app: AppViewModel) = viewModelScope.launch {
        val g = app.graph
        val wallet = app.state.value.wallet?.let(Pubkey::parseOrNull)
        state.value = state.value.copy(loading = true)
        val indexed = mutableListOf<Pair<String, org.json.JSONObject>>()
        var note: String? = null
        val session = app.state.value.session
        if (session != null && g.api.configured) {
            runCatching { g.api.myAgreements(session) }.onSuccess { j ->
                j.getJSONArray("items").objects().forEach { indexed += it.getString("address") to it }
            }.onFailure { note = "Index unavailable (${SignController.describe(it)}). Showing agreements read directly from chain." }
        }
        val addresses = (g.snapshots.known() + indexed.map { it.first }).distinct()
        val items = addresses.map { addr ->
            async {
                val idx = indexed.firstOrNull { it.first == addr }?.second
                val live = runCatching { g.tx.readAgreement(Pubkey.of(addr)) }
                val a = live.getOrNull() ?: g.tx.cachedAgreement(addr)?.first
                val cachedAt = if (live.isSuccess && live.getOrNull() != null) null else g.tx.cachedAgreement(addr)?.second
                if (a == null && idx == null) null
                else InboxItem(a, addr, cachedAt, a?.roleOf(wallet), draftOfferId = if (a == null) idx?.str("offerId") else null,
                    draftLabel = if (a == null) "Draft · not funded yet" else null)
            }
        }.awaitAll().filterNotNull()
        if (items.any { it.cachedAtMs != null }) note = (note ?: "") + " Some entries are offline copies."
        state.value = InboxState(false, items, note?.trim())
    }
}

enum class Tab { Offers, Workroom }

/** Offers: drafts and funded offers awaiting acceptance. Workroom: accepted agreements through settlement. */
@Composable
fun InboxScreen(app: AppViewModel, s: AppState, host: ComponentActivity, nav: NavHostController, tab: Tab = Tab.Offers) {
    val vm: InboxViewModel = viewModel()
    val st by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.wallet, s.session) { vm.load(app) }
    val nowSec = System.currentTimeMillis() / 1000
    val list = rememberLazyListState()
    val isOffer = { i: InboxItem -> i.agreement == null || i.agreement.effectiveState(nowSec) == AgreementState.Funded }
    val mine = st.items.filter { if (tab == Tab.Offers) isOffer(it) else !isOffer(it) }
    LazyColumn(Modifier.fillMaxSize(), state = list) {
        item { BrandBar(app.graph.config.cluster) { nav.navigate(Routes.SETTINGS) } }
        item {
            if (tab == Tab.Offers) {
                Overview(if (s.wallet == null) "Offer inbox" else "Contributor workspace", "Your offers", Art.Escrow,
                    caption = "Paid in tokens, with a funded stablecoin choice")
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = Gutter, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Shortcut(R.drawable.cb_file, "Inspect", Modifier.weight(1f)) { nav.navigate(Routes.import("")) }
                    Shortcut(R.drawable.cb_scales, "Terms", Modifier.weight(1f)) { nav.navigate(Routes.NEW_OFFER) }
                    Shortcut(R.drawable.cb_work, "Workroom", Modifier.weight(1f)) { nav.navigate(Routes.WORKROOM) { launchSingleTop = true } }
                }
            } else Overview("Onchain agreements", "Workroom", Art.Escrow, caption = "Milestones, review and settlement")
        }
        item {
            Screen(Modifier.sheetPart(top = true)) {
                Section(if (tab == Tab.Offers) "Agreement desk" else "Your agreements")
                if (s.wallet == null) {
                    Muted("Inspect offers and agreements without a wallet. Connect when you are ready to act.")
                    Primary("Connect wallet", busy = s.busy) { app.connect(host) }
                } else {
                    Muted("Connected as ${shortAddress(s.wallet)} on ${app.graph.config.cluster}.")
                    BalanceCard(app, s)
                }
                ConnectProgress(s.connectStep)
                if (s.connectStep == null) s.message?.let { Note(it, NoteKind.Warning) }
                s.pending.forEach { p ->
                    Note("Pending ${p.summary}: ${shortAddress(p.signature)}. Checking chain before anything is rebuilt.")
                }
                st.note?.let { Note(it) }
                if (tab == Tab.Offers) NavRow(R.drawable.cb_plus, "New offer", "Sponsor a job with both reserves") { nav.navigate(Routes.NEW_OFFER) }
                NavRow(R.drawable.cb_arrow, "Open agreement by address", "Works without the index") { nav.navigate(Routes.OPEN) }
                NavRow(R.drawable.cb_refresh, "Refresh", if (st.loading) "Reading chain…" else "Re-read chain state") { vm.load(app) }
            }
        }
        val groups = if (tab == Tab.Offers) listOf(
            "Needs you" to mine.filter { it.agreement != null && it.role != null && it.agreement.actions(it.role, nowSec).isNotEmpty() },
            "Drafts and funded offers" to mine.filter { it.agreement == null || it.role == null || it.agreement.actions(it.role, nowSec).isEmpty() },
        ) else listOf(
            "Needs you" to mine.filter { it.agreement != null && it.role != null && it.agreement.actions(it.role, nowSec).isNotEmpty() },
            "Reviewer desk" to mine.filter { it.role == Role.Reviewer && (it.agreement?.actions(it.role, nowSec)?.isEmpty() != false) },
            "Sponsoring" to mine.filter { it.role == Role.Sponsor && it.agreement?.actions(Role.Sponsor, nowSec)?.isEmpty() != false },
            "Contributing" to mine.filter { it.role == Role.Contributor && it.agreement?.actions(Role.Contributor, nowSec)?.isEmpty() != false },
            "Other agreements" to mine.filter { it.role == null },
        )
        groups.forEach { (title, rows) ->
            if (rows.isNotEmpty()) {
                item { Screen(Modifier.sheetPart()) { Section(title) } }
                items(rows, key = { title + it.address }) { r -> Screen(Modifier.sheetPart()) { InboxRow(app, r, nowSec, nav) } }
            }
        }
        if (mine.isEmpty() && !st.loading) item {
            Screen(Modifier.sheetPart()) {
                Muted(if (tab == Tab.Offers) "No offers yet. Accept a shared offer, create a new one, or open an agreement by address."
                else "No accepted agreements yet. Recorded devnet examples are under Scenarios.")
            }
        }
        item { SheetEnd() }
    }
}

data class RecordedScenario(val scenario: String, val agreement: String, val outcome: String, val steps: List<String>)

private val scenarioCopy = mapOf(
    "approved-claim" to ("Approved claim" to "Sponsor approves; contributor takes the stablecoin"),
    "silent-sponsor" to ("Silent sponsor" to "Review window lapses; contributor claims"),
    "disputed-job" to ("Disputed job" to "Reviewer rules for the contributor"),
    "reviewer-timeout" to ("Reviewer timeout" to "No ruling; anyone executes the fallback split"),
    "cancel" to ("Mutual cancellation" to "Both parties approve; reserves return"),
)

/** Recorded devnet agreements. Opening one reads its current state live from chain; nothing here is illustrative. */
@Composable
fun ScenariosScreen(app: AppViewModel, nav: NavHostController) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val recorded = remember {
        runCatching {
            org.json.JSONArray(ctx.assets.open("scenarios.json").bufferedReader().readText()).objects().map {
                RecordedScenario(it.getString("scenario"), it.getString("agreement"), it.getString("outcome"),
                    it.getJSONArray("steps").let { a -> List(a.length()) { i -> a.getString(i) } })
            }
        }.getOrDefault(emptyList())
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item { BrandBar(app.graph.config.cluster) { nav.navigate(Routes.SETTINGS) } }
        item { Overview("Devnet examples", "Explore an agreement", Art.Escrow, caption = "Real agreements, read live from chain") }
        item {
            Screen(Modifier.sheetPart(top = true)) {
                Muted("Each example was run end to end with separate sponsor, contributor and reviewer wallets on test assets. Open one to see its state, timeline and transfers.")
                NavRow(R.drawable.cb_arrow, "Open agreement by address", "Paste any agreement account") { nav.navigate(Routes.OPEN) }
                Section("Scenarios")
            }
        }
        items(recorded, key = { it.agreement }) { r ->
            val (title, sub) = scenarioCopy[r.scenario] ?: (r.scenario to r.outcome)
            Screen(Modifier.sheetPart()) {
                NavRow(iconForScenario(r.scenario), title, "$sub · ${r.steps.size} signed steps", shortAddress(r.agreement)) {
                    nav.navigate(Routes.agreement(r.agreement))
                }
            }
        }
        if (recorded.isEmpty()) item { Screen(Modifier.sheetPart()) { Muted("No recorded scenarios are bundled with this build.") } }
        item { SheetEnd() }
    }
}

private fun iconForScenario(name: String) = when (name) {
    "disputed-job" -> R.drawable.cb_scales
    "reviewer-timeout" -> R.drawable.cb_clock
    "cancel" -> R.drawable.cb_back
    else -> R.drawable.cb_check
}

@Composable
private fun InboxRow(app: AppViewModel, r: InboxItem, nowSec: Long, nav: NavHostController) {
    val a = r.agreement
    if (a == null) {
        NavRow(R.drawable.cb_file, r.draftLabel ?: "Draft", shortAddress(r.address)) { r.draftOfferId?.let { nav.navigate(Routes.offer(it)) } }
        return
    }
    val cfg = app.graph.config
    val sym = cfg.mapping(a.stableMint.base58)?.symbol ?: "stable"
    val next = a.actions(r.role, nowSec).firstOrNull()?.label
    val deadline = a.nextDeadline()?.let { (l, t) -> "$l ${relative(t, nowSec)}" }
    val status = stateLabel(a, nowSec)
    val sub = listOfNotNull(r.role?.name, status, next?.let { "Next: $it" }, deadline, "devnet", r.cachedAtMs?.let { "offline copy, ${ageText(it, System.currentTimeMillis())}" }).joinToString(" · ")
    NavRow(iconFor(a, nowSec), "${Units.format(a.stableAmount, a.stableDecimals)} $sym alternative", sub, shortAddress(a.address.base58)) {
        nav.navigate(Routes.agreement(a.address.base58))
    }
}

fun stateLabel(a: Agreement, nowSec: Long): String = when (a.effectiveState(nowSec)) {
    AgreementState.Funded -> if (nowSec < a.acceptDeadline) "Funded, awaiting acceptance" else "Acceptance expired"
    AgreementState.Active -> if (nowSec < a.deliverDeadline) "Active" else "Delivery expired"
    AgreementState.InReview -> "In review"
    AgreementState.Disputed -> if (nowSec < a.disputeDue) "Disputed" else "Reviewer timed out"
    AgreementState.Claimable -> if (a.state == AgreementState.InReview) "Eligible (silent review)" else "Eligible to claim"
    AgreementState.Closed -> "Closed · ${a.outcome.name.replace(Regex("([a-z])([A-Z])"), "$1 $2")}"
}

fun iconFor(a: Agreement, nowSec: Long) = when (a.effectiveState(nowSec)) {
    AgreementState.Disputed -> R.drawable.cb_scales
    AgreementState.Claimable -> R.drawable.cb_seal
    AgreementState.Closed -> R.drawable.cb_check
    AgreementState.InReview -> R.drawable.cb_clock
    else -> R.drawable.cb_work
}

@Composable
fun OpenByAddressScreen(app: AppViewModel, nav: NavHostController) {
    var text by rememberSaveable { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Overview("Recovery", "Open agreement by address", Art.Escrow, caption = "Read straight from devnet")
        Sheet {
            Muted("Reads the agreement account directly from Solana ${app.graph.config.cluster} using the program's IDL layout. No index or sign-in needed.")
            Field("Agreement address", text, { text = it.trim(); err = null }, error = err, mono = true)
            Primary("Open") {
                val k = Pubkey.parseOrNull(text)
                if (k == null) err = "Not a valid Solana address" else nav.navigate(Routes.agreement(k.base58))
            }
        }
    }
}

@Composable
fun BackBar(nav: NavHostController, label: String = "Back") {
    androidx.compose.foundation.layout.Row(
        Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp).clickable(onClickLabel = label) { nav.popBackStack() }.padding(horizontal = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        CbIcon(R.drawable.cb_back, null, tint = LocalCb.current.muted)
        Text(label, style = CbType.small, color = LocalCb.current.muted, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
fun SettingsScreen(app: AppViewModel, s: AppState, host: ComponentActivity, nav: NavHostController) {
    val cfg = app.graph.config
    val scope = rememberCoroutineScope()
    var denied by remember { mutableStateOf(false) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        app.setNotifications(granted, host)
        denied = !granted
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Overview("Wallet and settings", "Account", Art.Escrow, caption = "You sign every action yourself")
        Sheet {
            s.account?.let { a ->
                Stat("Account", a.label)
                Stat("Signed in with", a.providerLabel)
            }
            Stat("Wallet", s.wallet?.let(::shortAddress) ?: "Not connected")
            BalanceCard(app, s)
            Stat("Chebler sign-in", when {
                !app.graph.api.configured -> "Chain-only build"
                s.session != null -> "Signed in"
                s.wallet != null -> "Asks your wallet when needed"
                else -> "After you connect"
            })
            Stat("Network", "Solana ${cfg.cluster}")
            Stat("Program", shortAddress(cfg.programId.base58))
            Stat("Config version", cfg.configVersion)
            if (s.wallet == null) Primary("Connect wallet", busy = s.busy) { app.connect(host) }
            else {
                // After a failed or cancelled sign-in, one clear way to try again.
                if (app.graph.api.configured && s.session == null && s.connectStep == null && s.message != null)
                    Primary("Try signing in again") { scope.launch { app.ensureSession(host) } }
                Secondary("Disconnect") { app.disconnect() }
            }
            ConnectProgress(s.connectStep)
            // Wallet and sign-in failures land here; without this, a failed connect looked like a dead button.
            if (s.connectStep == null) s.message?.let { Note(it, NoteKind.Warning) }
            if (s.account != null) {
                Secondary("Sign out") { app.signOut(host) }
                Muted("Signing out also disconnects your wallet on this device. Your agreements stay on chain.")
            }
            Section("Deadline reminders")
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Notify me before deadlines", style = CbType.body, modifier = Modifier.weight(1f))
                Switch(s.notificationsOptIn, { on ->
                    if (on && Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else app.setNotifications(on, host)
                }, modifier = Modifier.semantics { contentDescription = "Deadline reminders" })
            }
            if (denied) Note("Notifications are off for Chebler. Deadlines still appear in the inbox; you can enable notifications in system settings.", NoteKind.Warning)
            Muted("Off by default. Reminders carry no amounts or names, and are checked against chain before sending.")
            FaucetPanel(app, s, host)
            Section("Test mints")
            cfg.mints.forEach { m ->
                Stat("${m.symbol} → ${m.referenceSymbol} reference", if (m.devnetMint.isEmpty()) "not seeded" else shortAddress(m.devnetMint))
            }
            Muted("All settlement uses devnet test assets with no monetary value. Market data refers to the mainnet reference mints.")
        }
    }
}
