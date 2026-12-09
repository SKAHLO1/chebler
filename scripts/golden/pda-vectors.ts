// Generates spec/golden/pda_v1.json: PDA/ATA derivations and Anchor discriminators,
// produced by @solana/web3.js + spl-token so the Kotlin implementation can be checked.
import { writeFileSync } from "node:fs";
import { join } from "node:path";
import { createHash } from "node:crypto";
import { Keypair, PublicKey } from "@solana/web3.js";
import { agreementPda, ata, consentPda, configPda } from "../../functions/src/chain/program";

const seeded = (s: string) => Keypair.fromSeed(createHash("sha256").update(s).digest()).publicKey;
const cases = [];
for (let i = 0; i < 6; i++) {
  const sponsor = seeded(`sponsor-${i}`), reviewer = seeded(`reviewer-${i}`), mint = seeded(`mint-${i}`);
  const offerId = createHash("sha256").update(`offer-${i}`).digest().subarray(0, 16);
  const agreement = agreementPda(sponsor, offerId);
  cases.push({
    sponsor: sponsor.toBase58(), reviewer: reviewer.toBase58(), mint: mint.toBase58(), offerId: offerId.toString("hex"),
    agreement: agreement.toBase58(), consent: consentPda(sponsor, offerId, reviewer).toBase58(),
    sponsorAta: ata(sponsor, mint).toBase58(), vaultAta: ata(agreement, mint).toBase58(),
  });
}
const disc = (ns: string, n: string) => createHash("sha256").update(`${ns}:${n}`).digest().subarray(0, 8).toString("hex");
const ixs = ["accept", "submit", "approve", "open_dispute", "rule", "claim", "refund_expired", "execute_fallback", "withdraw_before_accept", "approve_cancel", "revoke_cancel", "consent_review", "create_and_fund"];
const onCurve = [seeded("a"), seeded("b")].map((k) => ({ key: k.toBase58(), onCurve: PublicKey.isOnCurve(k.toBytes()) }))
  .concat(cases.map((c) => ({ key: c.agreement, onCurve: PublicKey.isOnCurve(new PublicKey(c.agreement).toBytes()) })));
writeFileSync(join(__dirname, "../../spec/golden/pda_v1.json"), JSON.stringify({
  programId: "9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY", config: configPda().toBase58(), cases,
  instructionDiscriminators: Object.fromEntries(ixs.map((n) => [n, disc("global", n)])),
  accountDiscriminators: { Agreement: disc("account", "Agreement"), Config: disc("account", "Config"), ReviewerConsent: disc("account", "ReviewerConsent") },
  onCurve,
}, null, 2) + "\n");
console.log("wrote pda_v1.json");
