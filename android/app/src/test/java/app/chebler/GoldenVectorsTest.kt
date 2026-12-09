package app.chebler

import app.chebler.core.Agreement
import app.chebler.core.AgreementState
import app.chebler.core.Canonical
import app.chebler.core.Ed25519
import app.chebler.core.EvidencePolicy
import app.chebler.core.Pda
import app.chebler.core.Pubkey
import app.chebler.core.Terms
import app.chebler.core.hexToBytes
import app.chebler.core.toHex
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

fun resource(name: String): JSONObject = JSONObject(GoldenVectorsTest::class.java.classLoader!!.getResource(name)!!.readText())

/** Shared golden vectors: Kotlin must agree byte-for-byte with Rust, TS and the Python reference. */
class GoldenVectorsTest {
    @Test fun termsHashMatchesAllLanguages() {
        val cases = resource("terms_v1.json").getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val j = c.getJSONObject("input")
            val t = Terms(j.getString("programId"), j.getString("offerId"), j.getString("sponsor"), j.getString("contributor"), j.getString("reviewer"),
                j.getString("projectMint"), j.getString("stableMint"), j.getString("projectAmount"), j.getString("stableAmount"),
                j.getString("fallbackStableAmount"), j.getString("acceptDeadline"), j.getString("deliverDeadline"), j.getString("reviewDuration"),
                j.getString("disputeDuration"), j.getString("evidencePolicyHash"))
            assertEquals(c.getString("name"), c.getString("preimageHex"), Canonical.termsPreimage(t).toHex())
            assertEquals(c.getString("name"), c.getString("termsHash"), Canonical.termsHash(t))
        }
    }

    @Test fun evidencePolicyHashMatches() {
        val cases = resource("evidence_policy_v1.json").getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val j = c.getJSONObject("input")
            val m = j.getJSONArray("mimeTypes")
            val p = EvidencePolicy(j.getLong("retentionDays"), j.getString("maxBytes"), List(m.length()) { m.getString(it) }, j.getString("briefDigest"))
            assertEquals(c.getString("preimageHex"), Canonical.policyPreimage(p).toHex())
            assertEquals(c.getString("hash"), Canonical.policyHash(p))
        }
    }

    @Test fun pdasAtasAndCurveCheckMatchWeb3js() {
        val v = resource("pda_v1.json")
        val program = Pubkey.of(v.getString("programId"))
        val cases = v.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val sponsor = Pubkey.of(c.getString("sponsor"))
            val offer = c.getString("offerId").hexToBytes()
            val agreement = Pda.agreement(program, sponsor, offer)
            assertEquals(c.getString("agreement"), agreement.base58)
            assertEquals(c.getString("consent"), Pda.consent(program, sponsor, offer, Pubkey.of(c.getString("reviewer"))).base58)
            assertEquals(c.getString("sponsorAta"), Pda.ata(sponsor, Pubkey.of(c.getString("mint"))).base58)
            assertEquals(c.getString("vaultAta"), Pda.ata(agreement, Pubkey.of(c.getString("mint"))).base58)
        }
        val oc = v.getJSONArray("onCurve")
        for (i in 0 until oc.length()) {
            val o = oc.getJSONObject(i)
            assertEquals(o.getString("key"), o.getBoolean("onCurve"), Ed25519.isOnCurve(Pubkey.of(o.getString("key")).bytes))
        }
        assertEquals(v.getJSONObject("accountDiscriminators").getString("Agreement"), Agreement.DISCRIMINATOR.toHex())
    }

    @Test fun decodesIdlEncodedAgreement() {
        val v = resource("tx_v1.json").getJSONObject("agreement")
        val a = Agreement.decode(Pubkey.of(v.getString("address")), v.getString("dataHex").hexToBytes())
        val view = v.getJSONObject("view")
        assertEquals(AgreementState.InReview, a.state)
        assertEquals(view.getString("sponsor"), a.sponsor.base58)
        assertEquals(view.getString("contributor"), a.contributor.base58)
        assertEquals(view.getString("stableMint"), a.stableMint.base58)
        assertEquals(BigInteger(view.getString("projectAmount")), a.projectAmount)
        assertEquals(BigInteger(view.getString("fallbackStableAmount")), a.fallbackStableAmount)
        assertEquals(view.getLong("reviewDue"), a.reviewDue)
        assertEquals(view.getString("evidenceDigest"), a.evidenceDigest.toHex())
        assertEquals(view.getString("evidenceId"), a.evidenceId.toHex())
        assertEquals(view.getInt("stateNonce").toLong(), a.stateNonce)
        assertEquals(view.getInt("cancelSponsorNonce").toLong(), a.cancelSponsorNonce)
        assertEquals(BigInteger("18446744073709551615"), a.settledSlot) // u64 max survives
        assertEquals(BigInteger.valueOf(7), a.surplusProjectToSponsor)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongDiscriminator() {
        val v = resource("tx_v1.json").getJSONObject("agreement")
        val data = v.getString("dataHex").hexToBytes().also { it[0] = (it[0] + 1).toByte() }
        Agreement.decode(Pubkey.of(v.getString("address")), data)
    }

    @Test fun ed25519KnownPoints() {
        assertTrue(Ed25519.isOnCurve(Pubkey.SYSTEM.bytes)) // all-zero y=0 is on curve
    }
}
