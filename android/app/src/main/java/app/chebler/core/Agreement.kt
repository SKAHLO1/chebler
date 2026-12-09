package app.chebler.core

import java.math.BigInteger

enum class AgreementState { Funded, Active, InReview, Disputed, Claimable, Closed }
enum class Outcome { None, ClaimedProject, ClaimedStable, WithdrawnBeforeAccept, RefundedAcceptExpired, RefundedDeliveryExpired, RefundedByRuling, FallbackPaid, MutuallyCancelled }
enum class ClaimBasis { None, Approved, Ruling, SilentReview }
enum class Role { Sponsor, Contributor, Reviewer }

/** Actions a wallet may take; mirrors the program's transition table (PRD). */
enum class ActionKind(val label: String) {
    Withdraw("Withdraw before acceptance"),
    Accept("Accept agreement"),
    Submit("Submit delivery"),
    Approve("Approve delivery"),
    Dispute("Open dispute"),
    RuleContributor("Rule for contributor"),
    RuleSponsor("Rule for sponsor"),
    ClaimProject("Claim project tokens"),
    ClaimStable("Claim stablecoin"),
    RefundExpired("Refund expired agreement"),
    Fallback("Execute fallback"),
    ApproveCancel("Approve mutual cancellation"),
    RevokeCancel("Revoke cancellation approval"),
}

/** Decoded `Agreement` account, read straight from chain bytes (no index needed). */
data class Agreement(
    val address: Pubkey,
    val version: Int,
    val state: AgreementState,
    val outcome: Outcome,
    val claimBasis: ClaimBasis,
    val stateNonce: Long,
    val config: Pubkey,
    val offerId: ByteArray,
    val termsHash: ByteArray,
    val evidencePolicyHash: ByteArray,
    val sponsor: Pubkey,
    val contributor: Pubkey,
    val reviewer: Pubkey,
    val projectMint: Pubkey,
    val stableMint: Pubkey,
    val projectDecimals: Int,
    val stableDecimals: Int,
    val projectAmount: BigInteger,
    val stableAmount: BigInteger,
    val fallbackStableAmount: BigInteger,
    val acceptDeadline: Long,
    val deliverDeadline: Long,
    val reviewDuration: Long,
    val disputeDuration: Long,
    val createdAt: Long,
    val acceptedAt: Long,
    val submittedAt: Long,
    val reviewDue: Long,
    val evidenceDigest: ByteArray,
    val evidenceId: ByteArray,
    val disputedAt: Long,
    val disputeDue: Long,
    val disputeDigest: ByteArray,
    val approvedAt: Long,
    val ruledAt: Long,
    val cancelSponsorNonce: Long,
    val cancelContributorNonce: Long,
    val settledAt: Long,
    val settledSlot: BigInteger,
    val paidProjectToContributor: BigInteger,
    val paidStableToContributor: BigInteger,
    val paidProjectToSponsor: BigInteger,
    val paidStableToSponsor: BigInteger,
    val surplusProjectToSponsor: BigInteger,
    val surplusStableToSponsor: BigInteger,
) {
    val stableRemainderAfterFallback: BigInteger get() = stableAmount - fallbackStableAmount

    fun roleOf(wallet: Pubkey?): Role? = when {
        wallet == null -> null
        wallet.same(sponsor) -> Role.Sponsor
        wallet.same(contributor) -> Role.Contributor
        wallet.same(reviewer) -> Role.Reviewer
        else -> null
    }

    /** Effective state: a silent review past its due date is claimable from chain time alone. */
    fun effectiveState(now: Long): AgreementState =
        if (state == AgreementState.InReview && now >= reviewDue) AgreementState.Claimable else state

    /** Half-open deadlines: timely when now < deadline; timeout when now >= deadline. */
    fun actions(role: Role?, now: Long): List<ActionKind> {
        val out = mutableListOf<ActionKind>()
        val party = role == Role.Sponsor || role == Role.Contributor
        val myCancel = when (role) { Role.Sponsor -> cancelSponsorNonce; Role.Contributor -> cancelContributorNonce; else -> -1 }
        fun cancelControls() {
            if (!party) return
            out += if (myCancel == stateNonce) ActionKind.RevokeCancel else ActionKind.ApproveCancel
        }
        when (state) {
            AgreementState.Funded -> {
                if (role == Role.Sponsor) out += ActionKind.Withdraw
                if (now < acceptDeadline) { if (role == Role.Contributor) out += ActionKind.Accept } else out += ActionKind.RefundExpired
            }
            AgreementState.Active -> {
                if (now < deliverDeadline) { if (role == Role.Contributor) out += ActionKind.Submit } else out += ActionKind.RefundExpired
                cancelControls() // program allows cancellation in Active regardless of the delivery deadline
            }
            AgreementState.InReview -> if (now < reviewDue) {
                if (role == Role.Sponsor) out += listOf(ActionKind.Approve, ActionKind.Dispute)
                cancelControls()
            } else if (role == Role.Contributor) out += listOf(ActionKind.ClaimProject, ActionKind.ClaimStable)
            AgreementState.Disputed -> if (now < disputeDue) {
                if (role == Role.Reviewer) out += listOf(ActionKind.RuleContributor, ActionKind.RuleSponsor)
                cancelControls()
            } else out += ActionKind.Fallback
            AgreementState.Claimable -> if (role == Role.Contributor) out += listOf(ActionKind.ClaimProject, ActionKind.ClaimStable)
            AgreementState.Closed -> Unit
        }
        return out
    }

    /** The next deadline that matters in this state, or null. */
    fun nextDeadline(): Pair<String, Long>? = when (state) {
        AgreementState.Funded -> "Acceptance closes" to acceptDeadline
        AgreementState.Active -> "Delivery due" to deliverDeadline
        AgreementState.InReview -> "Review due" to reviewDue
        AgreementState.Disputed -> "Ruling due" to disputeDue
        else -> null
    }

    companion object {
        val DISCRIMINATOR = "53d4056ee1f9c554".hexToBytes()

        fun decode(address: Pubkey, data: ByteArray): Agreement {
            require(data.size >= 8 && data.copyOfRange(0, 8).contentEquals(DISCRIMINATOR)) { "not a Chebler agreement account" }
            val r = LeReader(data, 8)
            fun <E : Enum<E>> e(values: Array<E>): E = values.getOrNull(r.u8()) ?: error("unknown enum variant")
            val version = r.u8()
            r.u8() // bump
            val st = e(AgreementState.values()); val oc = e(Outcome.values()); val cb = e(ClaimBasis.values())
            // Field order follows the IDL exactly.
            return Agreement(
                address = address, version = version, state = st, outcome = oc, claimBasis = cb,
                stateNonce = r.u32(), config = r.pubkey(), offerId = r.bytes(16), termsHash = r.bytes(32), evidencePolicyHash = r.bytes(32),
                sponsor = r.pubkey(), contributor = r.pubkey(), reviewer = r.pubkey(), projectMint = r.pubkey(), stableMint = r.pubkey(),
                projectDecimals = r.u8(), stableDecimals = r.u8(), projectAmount = r.u64(), stableAmount = r.u64(), fallbackStableAmount = r.u64(),
                acceptDeadline = r.i64(), deliverDeadline = r.i64(), reviewDuration = r.i64(), disputeDuration = r.i64(),
                createdAt = r.i64(), acceptedAt = r.i64(), submittedAt = r.i64(), reviewDue = r.i64(), evidenceDigest = r.bytes(32),
                evidenceId = r.bytes(16), disputedAt = r.i64(), disputeDue = r.i64(), disputeDigest = r.bytes(32), approvedAt = r.i64(),
                ruledAt = r.i64(), cancelSponsorNonce = r.u32(), cancelContributorNonce = r.u32(), settledAt = r.i64(), settledSlot = r.u64(),
                paidProjectToContributor = r.u64(), paidStableToContributor = r.u64(), paidProjectToSponsor = r.u64(),
                paidStableToSponsor = r.u64(), surplusProjectToSponsor = r.u64(), surplusStableToSponsor = r.u64(),
            )
        }
    }
}
