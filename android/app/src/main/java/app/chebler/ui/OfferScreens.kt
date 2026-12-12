package app.chebler.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import app.chebler.Routes
import app.chebler.core.Canonical
import app.chebler.core.Pda
import app.chebler.core.Pubkey
import app.chebler.core.Terms
import app.chebler.core.Units
import app.chebler.core.hexToBytes
import app.chebler.core.shortAddress
import app.chebler.data.Api
import app.chebler.data.MarketRepo
import app.chebler.data.objects
import app.chebler.data.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.math.BigInteger

data class OfferVersion(val version: Int, val terms: Terms, val hash: String, val author: String?, val snapshotId: String?, val note: String?)

data class OfferState(
    val loading: Boolean = true,
    val error: String? = null,
    val versions: List<OfferVersion> = emptyList(),
    val agreement: String? = null,
    val funded: Boolean = false,
    val consentRecorded: Boolean = false,
    val sponsorBalances: Pair<BigInteger?, BigInteger?>? = null,
    val projectMarket: MarketRepo.View? = null,
    val stableMarket: MarketRepo.View? = null,
) {
    val latest get() = versions.lastOrNull()
}

class OfferViewModel : ViewModel() {
    val state = MutableStateFlow(OfferState())
    var sign: SignController? = null

    fun load(app: AppViewModel, host: ComponentActivity, offerId: String) = viewModelScope.launch {
        val g = app.graph
        state.update { it.copy(loading = true, error = null) }
        val s = app.ensureSession(host)
        if (s == null) { state.update { it.copy(loading = false, error = "Sign in with your wallet to read this private offer.") }; return@launch }
        try {
            val j = g.api.offer(s, offerId)
            val versions = j.getJSONArray("versions").objects().sortedBy { it.getInt("version") }.map {
                val t = Api.termsFrom(it.getJSONObject("terms"))
                val h = Canonical.termsHash(t)
                // Re-hash on device: a server bug or tampering cannot change what we sign.
                if (it.optString("termsHash").isNotEmpty() && it.optString("termsHash") != h) error("Terms hash mismatch for version ${it.getInt("version")}")
                OfferVersion(it.getInt("version"), t, h, it.str("author"), it.optJSONObject("marketSnapshot")?.str("id"), it.str("note"))
            }
            val t = versions.last().terms
            val pda = Pda.agreement(g.config.programId, Pubkey.of(t.sponsor), t.offerId.hexToBytes())
            val funded = runCatching { g.rpc.getAccount(pda) != null }.getOrDefault(false)
            val consent = runCatching { g.rpc.getAccount(Pda.consent(g.config.programId, Pubkey.of(t.sponsor), t.offerId.hexToBytes(), Pubkey.of(t.reviewer))) != null }.getOrDefault(false)
            val bal = if (app.state.value.wallet == t.sponsor) runCatching {
                g.rpc.getTokenBalance(Pda.ata(Pubkey.of(t.sponsor), Pubkey.of(t.projectMint))) to g.rpc.getTokenBalance(Pda.ata(Pubkey.of(t.sponsor), Pubkey.of(t.stableMint)))
            }.getOrNull() else null
            state.update { it.copy(loading = false, versions = versions, agreement = pda.base58, funded = funded, consentRecorded = consent, sponsorBalances = bal) }
            val pm = g.markets.load(t.projectMint, t.projectAmount)
            state.update { it.copy(projectMarket = pm) }
        } catch (e: Exception) {
            state.update { it.copy(loading = false, error = SignController.describe(e)) }
        }
    }
}

@Composable
fun OfferScreen(app: AppViewModel, s: AppState, host: ComponentActivity, offerId: String, nav: NavHostController) {
    val vm: OfferViewModel = viewModel(key = "offer-$offerId")
    val sign = remember { vm.sign ?: SignController(app.graph.tx, app.graph.wallet).also { vm.sign = it } }
    val st by vm.state.collectAsStateWithLifecycle()
    val ss by sign.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(offerId, s.wallet) { vm.load(app, host, offerId) }
    val cfg = app.graph.config
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Overview("Terms and funding", "Agreement terms", Art.Payout, caption = "Two funded choices")
        Sheet {
            if (st.loading) { Note("Loading offer…"); return@Sheet }
            st.error?.let { Note(it, NoteKind.Error); if (s.wallet == null) Primary("Connect wallet") { app.connect(host) }; return@Sheet }
            val v = st.latest ?: return@Sheet
            val t = v.terms
            val pSym = cfg.mapping(t.projectMint)?.symbol ?: "project"
            val sSym = cfg.mapping(t.stableMint)?.symbol ?: "stable"
            val pDec = cfg.mapping(t.projectMint)?.decimals ?: 0
            val sDec = cfg.mapping(t.stableMint)?.decimals ?: 0
            val me = s.wallet
            if (st.funded) {
                Note("This offer is funded. Terms are locked; changes require a new agreement.", NoteKind.Success)
                Primary("Open workroom") { nav.navigate(Routes.agreement(st.agreement!!)) }
            }
            Voucher("Funded alternative · devnet", "${Units.format(Units.parseBase(t.projectAmount), pDec)} $pSym or ${Units.format(Units.parseBase(t.stableAmount), sDec)} $sSym",
                "v${v.version} · ${v.hash.take(8)}", "test assets")
            Section("Terms (version ${v.version} of ${st.versions.size})")
            Stat("Sponsor", label(t.sponsor, me))
            Stat("Contributor", label(t.contributor, me))
            Stat("Reviewer", label(t.reviewer, me))
            Stat("Project reserve", "${Units.format(Units.parseBase(t.projectAmount), pDec)} $pSym · ${shortAddress(t.projectMint)}")
            Stat("Stablecoin reserve", "${Units.format(Units.parseBase(t.stableAmount), sDec)} $sSym · ${shortAddress(t.stableMint)}")
            Stat("Fallback if reviewer times out", "${Units.format(Units.parseBase(t.fallbackStableAmount), sDec)} $sSym to contributor; " +
                "${Units.format(Units.parseBase(t.stableAmount) - Units.parseBase(t.fallbackStableAmount), sDec)} $sSym and all $pSym to sponsor")
            Stat("Accept by", whenText(t.acceptDeadline.toLong()))
            Stat("Deliver by", whenText(t.deliverDeadline.toLong()))
            Stat("Review window", duration(t.reviewDuration.toLong()))
            Stat("Dispute window", duration(t.disputeDuration.toLong()))
            Stat("Terms hash", v.hash.take(16) + "…")
            Stat("Reviewer consent", if (st.consentRecorded) "Recorded onchain" else "Waiting for reviewer")
            Muted("Each party reviews this exact version. Any change before funding creates a new version; refreshed prices never alter signed terms.")
            if (st.versions.size > 1) {
                Section("Version history")
                st.versions.forEach { ov -> Stat("v${ov.version}${ov.author?.let { " by ${shortAddress(it)}" } ?: ""}", "${Units.format(Units.parseBase(ov.terms.stableAmount), sDec)} $sSym · ${ov.hash.take(8)}") }
            }
            MarketPanel(st.projectMarket)
            if (st.funded) return@Sheet
            when (me) {
                t.reviewer -> {
                    Section("Consent to review")
                    Muted("Consent binds you to this terms hash. The sponsor cannot fund until you consent.")
                    if (!st.consentRecorded && ss.prepared == null) Primary("Review consent", busy = ss.preparing) {
                        scope.launch {
                            val sess = app.ensureSession(host) ?: return@launch
                            sign.prepare(host, null) { app.graph.tx.prepareConsent(Pubkey.of(me), sess, st.agreement!!, t, v.version, 7 * 86_400L) }
                        }
                    }
                }
                t.sponsor -> {
                    Section("Fund both choices")
                    st.sponsorBalances?.let { (p, sb) ->
                        Stat("Your $pSym", p?.let { Units.format(it, pDec) } ?: "no token account")
                        Stat("Your $sSym", sb?.let { Units.format(it, sDec) } ?: "no token account")
                        if ((p ?: BigInteger.ZERO) < Units.parseBase(t.projectAmount) || (sb ?: BigInteger.ZERO) < Units.parseBase(t.stableAmount)) {
                            Note("Not enough test tokens for both reserves.", NoteKind.Warning)
                            Secondary("Get test tokens") { nav.navigate(Routes.SETTINGS) }
                        }
                    }
                    Muted("Deposits the complete project quantity and the complete stablecoin alternative in one transaction.")
                    if (ss.prepared == null) Primary("Fund both choices", enabled = st.consentRecorded, busy = ss.preparing) {
                        scope.launch {
                            val sess = app.ensureSession(host) ?: return@launch
                            sign.prepare(host, app.graph.tx.program.createAndFund(t)) { app.graph.tx.prepareFunding(Pubkey.of(me), sess, st.agreement!!, t, v.version, pDec to sDec) }
                        }
                    }
                    if (!st.consentRecorded) Muted("Available after the reviewer consents.")
                }
                t.contributor -> CounterForm(app, host, offerId, v, sDec, sSym) { vm.load(app, host, offerId) }
                else -> Note("You are not a party to this offer.")
            }
            SignPanel(ss, cfg, onConfirm = { sign.confirm(host, Pubkey.of(me!!)) { vm.load(app, host, offerId); app.refreshBalances() } }, onCancel = sign::reset,
                onRetry = { sign.reset(); vm.load(app, host, offerId) })
        }
    }
}

@Composable
private fun CounterForm(app: AppViewModel, host: ComponentActivity, offerId: String, v: OfferVersion, sDec: Int, sSym: String, onSaved: () -> Unit) {
    val t = v.terms
    var floor by rememberSaveable(v.hash) { mutableStateOf(Units.format(Units.parseBase(t.stableAmount), sDec).replace(",", "")) }
    var fallback by rememberSaveable(v.hash) { mutableStateOf(Units.format(Units.parseBase(t.fallbackStableAmount), sDec).replace(",", "")) }
    var note by rememberSaveable(v.hash) { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val floorBase = runCatching { Units.toBase(floor, sDec) }
    val fbBase = runCatching { Units.toBase(fallback, sDec) }
    Section("Counter terms")
    Muted("Set a stablecoin floor based on your actual costs. The current market observation is saved with your counteroffer.")
    Field("Stablecoin floor ($sSym)", floor, { floor = it }, error = floorBase.exceptionOrNull()?.message)
    Field("Fallback if reviewer times out ($sSym)", fallback, { fallback = it }, error = fbBase.exceptionOrNull()?.message)
    Field("Note to sponsor (optional)", note, { note = it.take(500) })
    msg?.let { Note(it) }
    Primary("Save counteroffer", enabled = floorBase.isSuccess && fbBase.isSuccess, busy = busy) {
        scope.launch {
            busy = true
            try {
                val s = app.ensureSession(host) ?: return@launch
                val snap = runCatching { app.graph.api.snapshot(s, t.projectMint, t.projectAmount).getString("id") }.getOrNull()
                val body = JSONObject().put("baseVersion", v.version).put("projectMint", t.projectMint).put("stableMint", t.stableMint)
                    .put("projectAmount", t.projectAmount).put("stableAmount", floorBase.getOrThrow().toString())
                    .put("fallbackStableAmount", fbBase.getOrThrow().toString()).put("acceptDeadline", t.acceptDeadline).put("deliverDeadline", t.deliverDeadline)
                    .put("reviewDuration", t.reviewDuration).put("disputeDuration", t.disputeDuration)
                if (snap != null) body.put("marketSnapshotId", snap)
                if (note.isNotBlank()) body.put("note", note)
                val r = app.graph.api.counter(s, offerId, body)
                msg = "Saved as version ${r.optInt("version")}${if (snap == null) " (market snapshot unavailable)" else " with market snapshot"}."
                onSaved()
            } catch (e: Exception) {
                msg = SignController.describe(e)
            } finally { busy = false }
        }
    }
    Section("Accept these terms")
    Muted("Acceptance happens onchain after the sponsor funds both reserves.")
}

private fun label(addr: String, me: String?) = shortAddress(addr) + if (addr == me) " (you)" else ""

fun duration(sec: Long): String = when {
    sec % 86_400 == 0L -> "${sec / 86_400} days"
    sec % 3_600 == 0L -> "${sec / 3_600} hours"
    sec % 60 == 0L -> "${sec / 60} minutes"
    else -> "$sec seconds"
}

@Composable
fun NewOfferScreen(app: AppViewModel, s: AppState, host: ComponentActivity, nav: NavHostController) {
    val cfg = app.graph.config
    val pm = cfg.project
    val sm = cfg.stable
    var contributor by rememberSaveable { mutableStateOf("") }
    var reviewer by rememberSaveable { mutableStateOf("") }
    var project by rememberSaveable { mutableStateOf("") }
    var stable by rememberSaveable { mutableStateOf("") }
    var fallback by rememberSaveable { mutableStateOf("") }
    var acceptH by rememberSaveable { mutableStateOf("24") }
    var deliverH by rememberSaveable { mutableStateOf("72") }
    var reviewM by rememberSaveable { mutableStateOf("1440") }
    var disputeM by rememberSaveable { mutableStateOf("1440") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        Overview("New offer · sponsor", "Agreement terms", Art.Payout, caption = "Offer tokens with a funded stablecoin alternative")
        Sheet {
            if (pm == null || sm == null) { Note("Test mints are not configured in this build. Run the devnet seed script.", NoteKind.Error); return@Sheet }
            if (s.wallet == null) { Primary("Connect wallet", busy = s.busy) { app.connect(host) }; return@Sheet }
            val pa = runCatching { Units.toBase(project, pm.decimals) }
            val sa = runCatching { Units.toBase(stable, sm.decimals) }
            val fa = runCatching { Units.toBase(fallback, sm.decimals) }
            Field("Contributor wallet", contributor, { contributor = it.trim() }, error = addrErr(contributor, s.wallet), mono = true)
            Field("Reviewer wallet", reviewer, { reviewer = it.trim() }, error = addrErr(reviewer, s.wallet) ?: if (reviewer.isNotEmpty() && reviewer == contributor) "Must differ from contributor" else null, mono = true)
            Field("Project tokens (${pm.symbol})", project, { project = it }, error = if (project.isEmpty()) null else pa.exceptionOrNull()?.message)
            Field("Stablecoin alternative (${sm.symbol})", stable, { stable = it }, error = if (stable.isEmpty()) null else sa.exceptionOrNull()?.message)
            Field("Fallback to contributor if reviewer times out (${sm.symbol})", fallback, { fallback = it }, error = if (fallback.isEmpty()) null else fa.exceptionOrNull()?.message)
            Field("Accept within (hours)", acceptH, { acceptH = it.filter(Char::isDigit) })
            Field("Deliver within (hours from now)", deliverH, { deliverH = it.filter(Char::isDigit) })
            Field("Review window (minutes)", reviewM, { reviewM = it.filter(Char::isDigit) }, supporting = "1 minute to 30 days. Short windows suit demos.")
            Field("Dispute window (minutes)", disputeM, { disputeM = it.filter(Char::isDigit) })
            msg?.let { Note(it, NoteKind.Error) }
            Primary("Create draft offer", busy = busy) {
                scope.launch {
                    busy = true
                    try {
                        val sess = app.ensureSession(host) ?: return@launch
                        val now = System.currentTimeMillis() / 1000
                        val body = JSONObject().put("contributor", contributor).put("reviewer", reviewer)
                            .put("projectMint", pm.devnetMint).put("stableMint", sm.devnetMint)
                            .put("projectAmount", pa.getOrThrow().toString()).put("stableAmount", sa.getOrThrow().toString())
                            .put("fallbackStableAmount", fa.getOrThrow().toString())
                            .put("acceptDeadline", (now + acceptH.toLong() * 3600).toString()).put("deliverDeadline", (now + deliverH.toLong() * 3600).toString())
                            .put("reviewDuration", (reviewM.toLong() * 60).toString()).put("disputeDuration", (disputeM.toLong() * 60).toString())
                        val r = app.graph.api.createOffer(sess, body)
                        app.graph.snapshots.remember(r.getString("agreement"))
                        nav.navigate(Routes.offer(r.getString("offerId"))) { popUpTo(Routes.INBOX) }
                    } catch (e: Exception) {
                        msg = SignController.describe(e)
                    } finally { busy = false }
                }
            }
        }
    }
}

private fun addrErr(a: String, me: String?): String? = when {
    a.isEmpty() -> null
    Pubkey.parseOrNull(a) == null -> "Not a valid Solana address"
    a == me -> "Must be a different wallet from yours"
    else -> null
}
