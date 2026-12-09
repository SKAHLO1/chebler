package app.chebler

import app.chebler.core.ActionKind
import app.chebler.core.Agreement
import app.chebler.core.AgreementState
import app.chebler.core.Pubkey
import app.chebler.core.Role
import app.chebler.core.Units
import app.chebler.core.hexToBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** UI action table mirrors the program's half-open deadlines and role gates. */
class ActionTableTest {
    private val base = resource("tx_v1.json").getJSONObject("agreement").let { Agreement.decode(Pubkey.of(it.getString("address")), it.getString("dataHex").hexToBytes()) }

    @Test fun silentReviewBecomesClaimableExactlyAtReviewDue() {
        val a = base.copy(state = AgreementState.InReview)
        assertEquals(listOf(ActionKind.Approve, ActionKind.Dispute, ActionKind.RevokeCancel), a.actions(Role.Sponsor, a.reviewDue - 1))
        assertTrue(a.actions(Role.Contributor, a.reviewDue - 1).none { it == ActionKind.ClaimProject })
        assertEquals(listOf(ActionKind.ClaimProject, ActionKind.ClaimStable), a.actions(Role.Contributor, a.reviewDue))
        assertTrue(a.actions(Role.Sponsor, a.reviewDue).isEmpty())
        assertEquals(AgreementState.Claimable, a.effectiveState(a.reviewDue))
    }

    @Test fun acceptanceAndDeliveryBoundaries() {
        val f = base.copy(state = AgreementState.Funded)
        assertTrue(ActionKind.Accept in f.actions(Role.Contributor, f.acceptDeadline - 1))
        assertFalse(ActionKind.Accept in f.actions(Role.Contributor, f.acceptDeadline))
        assertTrue(ActionKind.RefundExpired in f.actions(null, f.acceptDeadline))
        val act = base.copy(state = AgreementState.Active)
        assertTrue(ActionKind.Submit in act.actions(Role.Contributor, act.deliverDeadline - 1))
        assertTrue(ActionKind.RefundExpired in act.actions(Role.Reviewer, act.deliverDeadline))
    }

    @Test fun disputeRulingAndFallback() {
        val d = base.copy(state = AgreementState.Disputed, disputeDue = 2_000)
        assertEquals(listOf(ActionKind.RuleContributor, ActionKind.RuleSponsor), d.actions(Role.Reviewer, 1_999))
        assertTrue(d.actions(Role.Contributor, 1_999).none { it == ActionKind.Fallback })
        assertEquals(listOf(ActionKind.Fallback), d.actions(null, 2_000))
        assertEquals(listOf(ActionKind.Fallback), d.actions(Role.Reviewer, 2_000))
    }

    @Test fun rolesSeeOnlyTheirActions() {
        val a = base.copy(state = AgreementState.Claimable)
        assertTrue(a.actions(Role.Sponsor, 0).isEmpty())
        assertTrue(a.actions(Role.Reviewer, 0).isEmpty())
        assertTrue(a.actions(null, 0).isEmpty())
        assertTrue(a.copy(state = AgreementState.Closed).actions(Role.Contributor, 0).isEmpty())
        assertEquals(Role.Reviewer, a.roleOf(a.reviewer))
        assertEquals(null, a.roleOf(Pubkey.SYSTEM))
    }

    @Test fun cancellationShowsRevokeAfterOwnApproval() {
        val a = base.copy(state = AgreementState.Active, stateNonce = 9, cancelSponsorNonce = 9, cancelContributorNonce = 4)
        assertTrue(ActionKind.RevokeCancel in a.actions(Role.Sponsor, 0))
        assertTrue(ActionKind.ApproveCancel in a.actions(Role.Contributor, 0))
        assertTrue(a.actions(Role.Reviewer, 0).none { it == ActionKind.ApproveCancel })
        // Cancellation cannot override an earned payout or an expired dispute
        val expired = base.copy(state = AgreementState.Disputed, disputeDue = 10)
        assertTrue(expired.actions(Role.Sponsor, 10).none { it == ActionKind.ApproveCancel })
    }

    @Test fun unitsAreExactIntegers() {
        assertEquals(BigInteger("600500000"), Units.toBase("600.5", 6))
        assertEquals("10,000", Units.format(BigInteger("10000000000"), 6))
        assertEquals("0.000001", Units.format(BigInteger.ONE, 6))
        assertEquals("18,446,744,073,709.551615", Units.format(Units.U64_MAX, 6))
        assertThrows(IllegalArgumentException::class.java) { Units.toBase("1.0000001", 6) }
        assertThrows(IllegalArgumentException::class.java) { Units.toBase("1e9", 6) }
        assertThrows(IllegalArgumentException::class.java) { Units.toBase("18446744073709.551616", 6) }
        assertThrows(IllegalArgumentException::class.java) { Units.parseBase("01") }
        assertEquals("6000.00", Units.valueAt(BigInteger("10000000000"), 6, "0.6"))
    }
}
