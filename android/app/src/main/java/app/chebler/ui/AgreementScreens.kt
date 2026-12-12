package app.chebler.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import app.chebler.R
import app.chebler.Routes
import app.chebler.core.ActionKind
import app.chebler.core.Agreement
import app.chebler.core.AgreementState
import app.chebler.core.Pubkey
import app.chebler.core.Role
import app.chebler.core.Units
import app.chebler.core.shortAddress
import app.chebler.core.toHex
import app.chebler.data.EvidenceService
import app.chebler.data.EvidenceState
import app.chebler.data.MarketRepo
import app.chebler.data.objects
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

data class AgreementUi(
    val loading: Boolean = true,
    val agreement: Agreement? = null,
    val cachedAtMs: Long? = null,
    val error: String? = null,
    val notFound: Boolean = false,
    val projectMarket: MarketRepo.View? = null,
    val stableMarket: MarketRepo.View? = null,
    val evidence: EvidenceState = EvidenceState.Idle,
    val files: List<JSONObject> = emptyList(),
    val filesNote: String? = null,
    val policyNotice: String? = null,
)

class AgreementViewModel : ViewModel() {
    val state = MutableStateFlow(AgreementUi())
    var sign: SignController? = null

    fun load(app: AppViewModel, pda: String) = viewModelScope.launch {
        val g = app.graph
        val key = Pubkey.parseOrNull(pda) ?: run { state.update { it.copy(loading = false, error = "Not a valid address") }; return@launch }
        state.update { it.copy(loading = true, error = null) }
        try {
            val a = g.tx.readAgreement(key)
            if (a == null) state.update { it.copy(loading = false, notFound = true, agreement = null) }
            else state.update { it.copy(loading = false, agreement = a, cachedAtMs = null, notFound = false) }
        } catch (e: Exception) {
            val c = g.tx.cachedAgreement(pda)
            state.update { it.copy(loading = false, agreement = c?.first, cachedAtMs = c?.second, error = SignController.describe(e)) }
        }
        val a = state.value.agreement ?: return@launch
        state.update { it.copy(projectMarket = g.markets.load(a.projectMint.base58, a.projectAmount.toString())) }
        state.update { it.copy(stableMarket = g.markets.load(a.stableMint.base58, a.stableAmount.toString())) }
        loadFiles(app, pda)
    }

    fun loadFiles(app: AppViewModel, pda: String) = viewModelScope.launch {
        val s = app.state.value.session ?: return@launch
        runCatching { app.graph.api.listEvidence(s, pda) }
            .onSuccess { j -> state.update { it.copy(files = j.getJSONArray("items").objects(), filesNote = null) } }
            .onFailure { e -> state.update { it.copy(filesNote = "Private files are unavailable right now (${SignController.describe(e)}). The onchain digest still proves which bytes were submitted.") } }
        runCatching { app.graph.api.evidencePolicy(s, pda) }.onSuccess { j -> state.update { it.copy(policyNotice = j.optString("notice")) } }
    }

    fun setEvidence(e: EvidenceState) = state.update { it.copy(evidence = e) }
}

@Composable
fun AgreementScreen(app: AppViewModel, s: AppState, host: ComponentActivity, pda: String, nav: NavHostController) {
    val vm: AgreementViewModel = viewModel(key = "agr-$pda")
    val sign = remember { vm.sign ?: SignController(app.graph.tx, app.graph.wallet).also { vm.sign = it } }
    val st by vm.state.collectAsStateWithLifecycle()
    val ss by sign.state.collectAsStateWithLifecycle()
    LaunchedEffect(pda, s.wallet, s.session) { vm.load(app, pda) }
    val scope = rememberCoroutineScope()
    val cfg = app.graph.config
    val nowSec = System.currentTimeMillis() / 1000
    Column(Modifier.verticalScroll(rememberScrollState())) {
        BackBar(nav)
        val head = st.agreement
        val headRole = head?.roleOf(s.wallet?.let(Pubkey::parseOrNull))
        Overview(
            eyebrow = when (headRole) { Role.Reviewer -> "Reviewer desk"; Role.Contributor -> "Contributor workroom"; Role.Sponsor -> "Sponsor workroom"; null -> "Agreement · devnet" },
            title = when { head != null -> stateLabel(head, nowSec); st.notFound -> "No agreement here"; else -> "Agreement" },
            art = if (head != null && (head.state == AgreementState.Closed || head.effectiveState(nowSec) == AgreementState.Claimable)) Art.Payout else Art.Escrow,
            value = head?.let { Units.format(it.stableAmount, it.stableDecimals) },
            unit = head?.let { cfg.mapping(it.stableMint.base58)?.symbol ?: "stable" },
            caption = head?.let { "or ${Units.format(it.projectAmount, it.projectDecimals)} ${cfg.mapping(it.projectMint.base58)?.symbol ?: "project"}" },
        )
        Sheet {
            if (st.loading && st.agreement == null) { Note("Reading the agreement from Solana ${cfg.cluster}…"); return@Sheet }
            if (st.notFound) {
                Muted("Nothing is funded at ${shortAddress(pda)} on ${cfg.cluster}. Drafts live offchain until the sponsor funds both reserves.")
                Secondary("Refresh") { vm.load(app, pda) }
                return@Sheet
            }
            val a = st.agreement ?: run { Note(st.error ?: "Unavailable", NoteKind.Error); Secondary("Retry") { vm.load(app, pda) }; return@Sheet }
            st.cachedAtMs?.let { Note("Offline copy, ${ageText(it, System.currentTimeMillis())}. Actions are disabled until chain is reachable.", NoteKind.Warning) }
            val me = s.wallet?.let(Pubkey::parseOrNull)
            val role = a.roleOf(me)
            val pSym = cfg.mapping(a.projectMint.base58)?.symbol ?: "project"
            val sSym = cfg.mapping(a.stableMint.base58)?.symbol ?: "stable"
            val pAmt = "${Units.format(a.projectAmount, a.projectDecimals)} $pSym"
            val sAmt = "${Units.format(a.stableAmount, a.stableDecimals)} $sSym"
            Voucher(if (a.state == AgreementState.Closed) "Settled · devnet" else "Funded alternative · devnet", "$pAmt or $sAmt",
                shortAddress(a.address.base58), "v${a.version} · nonce ${a.stateNonce}")
            LifecycleTrack(a)
            if (a.state != AgreementState.Closed) a.nextDeadline()?.let { (l, t) -> DeadlineRing(a, l, t) }
            ExplorerLink("View account on Explorer (devnet)", cfg.explorerAddress(a.address.base58))
            Stat("Your role", role?.name ?: if (me == null) "Connect a wallet to act" else "Not a party (view only)")
            Stat("Sponsor", shortAddress(a.sponsor.base58))
            Stat("Contributor", shortAddress(a.contributor.base58))
            Stat("Reviewer", shortAddress(a.reviewer.base58))
            Stat("Terms hash", a.termsHash.toHex().take(16) + "…")
            if (a.submittedAt > 0) Stat("Delivery digest (SHA-256)", a.evidenceDigest.toHex().take(16) + "…")
            if (a.disputedAt > 0) Stat("Dispute digest (SHA-256)", a.disputeDigest.toHex().take(16) + "…")
            Timeline(a)

            if (a.state == AgreementState.Closed) {
                Section("Outcome")
                Stat("Outcome", a.outcome.name)
                Payouts(a, pSym, sSym)
                ExplorerLink("Settlement account history", cfg.explorerAddress(a.address.base58))
                return@Sheet
            }
            if (me == null) { Primary("Connect wallet", busy = s.busy) { app.connect(host) }; return@Sheet }

            val actions = if (st.cachedAtMs != null) emptyList() else a.actions(role, nowSec)
            val hasClaim = ActionKind.ClaimProject in actions
            if (a.state == AgreementState.Disputed && nowSec >= a.disputeDue || ActionKind.Fallback in actions) {
                Section("Reviewer timed out")
                Stat("Contributor receives", "${Units.format(a.fallbackStableAmount, a.stableDecimals)} $sSym", emphasize = true)
                Stat("Sponsor receives", "${Units.format(a.stableRemainderAfterFallback, a.stableDecimals)} $sSym and $pAmt")
                Muted("This immutable fallback was agreed before acceptance. Anyone can execute it.")
            }
            if (hasClaim) ClaimPanel(app, a, st, pSym, sSym, sign, host, me)
            if (role == Role.Contributor && ActionKind.Submit in actions) EvidencePanel(app, vm, st, pda, "delivery", sign, host, me, a)
            if (role == Role.Sponsor && ActionKind.Dispute in actions) EvidencePanel(app, vm, st, pda, "dispute", sign, host, me, a)
            if (role == Role.Reviewer || st.files.isNotEmpty()) FilesPanel(app, st, pda)
            if (role == Role.Reviewer && a.state == AgreementState.Disputed) {
                Section("Reviewer decision")
                Stat("Rule for contributor", "Contributor then chooses $pAmt or $sAmt")
                Stat("Rule for sponsor", "Both reserves return to sponsor")
                Muted("Decide by ${whenText(a.disputeDue)}. After that, the fallback applies.")
            }
            Section("Actions")
            val simple = actions.filter { it != ActionKind.Submit && it != ActionKind.Dispute && it != ActionKind.ClaimProject && it != ActionKind.ClaimStable }
            if (simple.isEmpty() && !hasClaim && ActionKind.Submit !in actions && ActionKind.Dispute !in actions) Muted(waitingText(a, role, nowSec))
            if (ss.prepared == null && !ss.preparing) simple.forEach { k ->
                val isPrimary = k in setOf(ActionKind.Accept, ActionKind.Approve, ActionKind.Fallback, ActionKind.RefundExpired, ActionKind.RuleContributor)
                val run = {
                    scope.launch {
                        // Actions the device can build from chain state never wait on a Chebler sign-in
                        // (which would be an extra wallet visit); the API is used when a session exists.
                        val sess = app.state.value.session ?: if (app.graph.tx.buildsLocally(k)) null else (app.ensureSession(host) ?: return@launch)
                        sign.prepare(host, app.graph.tx.program.build(k, a, me)) { app.graph.tx.prepareAction(me, sess, a, k) }
                    }
                    Unit
                }
                if (isPrimary) Primary(k.label, onClick = run) else Secondary(k.label, onClick = run)
                if (k == ActionKind.ApproveCancel) Muted(cancelText(a, role))
            }
            SignPanel(ss, cfg, onConfirm = {
                sign.confirm(host, me) { sig -> vm.load(app, pda); app.refreshBalances(); nav.navigate(Routes.receipt(sig, pda)) }
            }, onCancel = sign::reset, onRetry = { sign.reset(); vm.load(app, pda) })
            Secondary("Refresh from chain") { vm.load(app, pda) }
        }
    }
}

@Composable
private fun ClaimPanel(app: AppViewModel, a: Agreement, st: AgreementUi, pSym: String, sSym: String, sign: SignController, host: ComponentActivity, me: Pubkey) {
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ss by sign.state.collectAsStateWithLifecycle()
    Section("Choose your payout")
    Muted("Basis: ${if (a.state == AgreementState.InReview) "silent review (review window passed)" else a.claimBasis.name}. An earned claim never expires.")
    val pVal = st.projectMarket?.json?.optJSONObject("marketReference")?.takeIf { it.optString("status") == "ok" }?.optString("valueUsd")
    PickRow(choice == "project", "${Units.format(a.projectAmount, a.projectDecimals)} $pSym",
        "Guaranteed quantity · to ${shortAddress(app.graph.config.let { app.state.value.wallet ?: "" })}${pVal?.let { " · market reference ≈ $$it USD (mainnet)" } ?: " · market reference unavailable"}") { choice = "project" }
    PickRow(choice == "stable", "${Units.format(a.stableAmount, a.stableDecimals)} $sSym",
        "Guaranteed quantity · test stablecoin, no monetary value") { choice = "stable" }
    Muted("The sponsor receives the entire other reserve in the same transaction.")
    if (ss.prepared == null && !ss.preparing) Primary("Review claim", enabled = choice != null) {
        val k = if (choice == "project") ActionKind.ClaimProject else ActionKind.ClaimStable
        scope.launch {
            val sess = app.state.value.session
            // Claims never require the API: the device builds them from chain state if needed.
            sign.prepare(host, app.graph.tx.program.build(k, a, me)) { app.graph.tx.prepareAction(me, sess, a, k) }
        }
    }
    MarketPanel(st.projectMarket)
}

@Composable
private fun EvidencePanel(app: AppViewModel, vm: AgreementViewModel, st: AgreementUi, pda: String, purpose: String, sign: SignController, host: ComponentActivity, me: Pubkey, a: Agreement) {
    val ctx = host
    val scope = rememberCoroutineScope()
    var ack by rememberSaveable { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }
    val svc = remember { EvidenceService(app.graph.api, app.graph.config) }
    val ss by sign.state.collectAsStateWithLifecycle()
    val cfg = app.graph.config
    fun upload(bytes: ByteArray, mime: String) = scope.launch {
        val sess = app.ensureSession(host) ?: return@launch
        svc.upload(sess, pda, purpose, bytes, mime, cfg.retentionDays) { vm.setEvidence(it) }
        vm.loadFiles(app, pda)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        val size = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1 } ?: -1
        svc.check(mime, size)?.let { vm.setEvidence(EvidenceState.Failed(it, false)); return@rememberLauncherForActivityResult }
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@rememberLauncherForActivityResult
        upload(bytes, mime)
    }
    Section(if (purpose == "delivery") "Submit delivery" else "Open a dispute")
    Muted(st.policyNotice ?: "Files are private to this agreement's three parties and retained for ${cfg.retentionDays} days after settlement, then deleted. Only the SHA-256 digest and an opaque ID go onchain.")
    Confirm("I've read the retention and access policy", ack) { ack = it }
    if (purpose == "dispute") Field("Dispute reason", reason, { reason = it.take(4000) }, supporting = "Saved as a private text file; only its digest goes onchain.")
    when (val e = st.evidence) {
        EvidenceState.Idle -> Unit
        is EvidenceState.Uploading -> {
            Note("Uploading… ${(e.progress * 100).toInt()}%")
            LinearProgressIndicator(progress = { e.progress }, modifier = Modifier.semantics { contentDescription = "Upload ${(e.progress * 100).toInt()} percent" })
        }
        is EvidenceState.Uploaded -> {
            Note("Uploaded, not yet signed. Digest ${e.sha256.take(16)}… The ${if (purpose == "delivery") "delivery" else "dispute"} counts only after you sign.", NoteKind.Info)
            if (ss.prepared == null && !ss.preparing) Primary(if (purpose == "delivery") "Sign submission" else "Sign dispute") {
                val k = if (purpose == "delivery") ActionKind.Submit else ActionKind.Dispute
                scope.launch {
                    val sess = app.ensureSession(host) ?: return@launch
                    sign.prepare(host, app.graph.tx.program.build(k, a, me, e.digest, e.id)) { app.graph.tx.prepareAction(me, sess, a, k, e.digest, e.id) }
                }
            }
        }
        is EvidenceState.Failed -> Note(e.message, NoteKind.Error)
    }
    if (st.evidence !is EvidenceState.Uploading) {
        if (purpose == "delivery") Secondary(if (st.evidence is EvidenceState.Failed) "Retry: choose file" else "Choose file", enabled = ack) {
            picker.launch(cfg.evidenceMimeTypes.toTypedArray())
        } else Secondary("Upload reason", enabled = ack && reason.isNotBlank()) { upload(reason.toByteArray(Charsets.UTF_8), "text/plain") }
    }
}

@Composable
private fun FilesPanel(app: AppViewModel, st: AgreementUi, pda: String) {
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    Section("Evidence (immutable versions)")
    st.filesNote?.let { Note(it, NoteKind.Warning) }
    if (st.files.isEmpty() && st.filesNote == null) Muted(if (app.state.value.session == null) "Sign in to view private files." else "No finalized files yet.")
    st.files.forEach { f ->
        val id = f.optString("evidenceId")
        val onchain = st.agreement?.let { it.evidenceId.toHex() == id || it.disputeDigest.toHex() == f.optString("sha256") } == true
        NavRow(R.drawable.cb_file, "${f.optString("purpose")} · ${f.optString("mimeType")}",
            "sha256 ${f.optString("sha256").take(12)}… · ${if (onchain) "signed onchain" else "uploaded, not signed"}") {
            scope.launch {
                val s = app.state.value.session ?: return@launch
                runCatching { app.graph.api.evidence(s, pda, id) }.onSuccess { uri.openUri(it.getString("readUrl")) }
            }
        }
    }
}

@Composable
private fun Timeline(a: Agreement) {
    Section("Activity")
    val rows = listOfNotNull(
        "Funded" to a.createdAt,
        if (a.acceptedAt > 0) "Accepted" to a.acceptedAt else null,
        if (a.submittedAt > 0) "Delivery submitted" to a.submittedAt else null,
        if (a.approvedAt > 0) "Approved" to a.approvedAt else null,
        if (a.disputedAt > 0) "Dispute opened" to a.disputedAt else null,
        if (a.ruledAt > 0) "Ruled" to a.ruledAt else null,
        if (a.settledAt > 0) "Settled (slot ${a.settledSlot})" to a.settledAt else null,
    )
    ActivityRail(rows)
}

@Composable
fun Payouts(a: Agreement, pSym: String, sSym: String) {
    val z = java.math.BigInteger.ZERO
    if (a.paidProjectToContributor > z) Stat("Contributor received", "${Units.format(a.paidProjectToContributor, a.projectDecimals)} $pSym", emphasize = true)
    if (a.paidStableToContributor > z) Stat("Contributor received", "${Units.format(a.paidStableToContributor, a.stableDecimals)} $sSym", emphasize = true)
    if (a.paidProjectToSponsor > z) Stat("Sponsor received", "${Units.format(a.paidProjectToSponsor, a.projectDecimals)} $pSym")
    if (a.paidStableToSponsor > z) Stat("Sponsor received", "${Units.format(a.paidStableToSponsor, a.stableDecimals)} $sSym")
    if (a.surplusProjectToSponsor > z || a.surplusStableToSponsor > z)
        Stat("Unsolicited deposits returned to sponsor", "${Units.format(a.surplusProjectToSponsor, a.projectDecimals)} $pSym · ${Units.format(a.surplusStableToSponsor, a.stableDecimals)} $sSym")
}

private fun waitingText(a: Agreement, role: Role?, nowSec: Long): String = when (a.effectiveState(nowSec)) {
    AgreementState.Funded -> if (role == Role.Sponsor) "Waiting for the contributor to accept." else "Waiting for acceptance."
    AgreementState.Active -> "Waiting for the contributor's delivery."
    AgreementState.InReview -> "Waiting for the sponsor's review until ${whenText(a.reviewDue)}. Silence makes the claim available."
    AgreementState.Disputed -> "Waiting for the reviewer's ruling until ${whenText(a.disputeDue)}."
    AgreementState.Claimable -> "Waiting for the contributor to choose a payout."
    AgreementState.Closed -> "Closed."
}

private fun cancelText(a: Agreement, role: Role?): String {
    val other = if (role == Role.Sponsor) a.cancelContributorNonce else a.cancelSponsorNonce
    return if (other == a.stateNonce) "The other party already approved. Your approval refunds both reserves to the sponsor now."
    else "Records your approval for this exact state. Both parties must approve; any state change voids it."
}
