import { describe, expect, it } from "vitest";
import { BN } from "@anchor-lang/core";
import { Connection, Keypair, PublicKey } from "@solana/web3.js";
import {
  accountsCoder,
  agreementPda,
  availableActions,
  buildInstruction,
  decodeAgreement,
  expectedTransfers,
  readProgram,
  type AgreementView,
} from "../src/chain/program";
import { PROGRAM_ID } from "../src/config";
import { plannedReminders, stillRelevant } from "../src/tasks/reminders";

const k = () => Keypair.generate().publicKey;
const sponsor = k(), contributor = k(), reviewer = k(), pm = k(), sm = k();
const offer = Buffer.alloc(16, 7);
const pda = agreementPda(sponsor, offer);

function raw(state: string, extra: Record<string, unknown> = {}) {
  const z32 = Array(32).fill(0);
  return {
    version: 1, bump: 255, state: { [state]: {} }, outcome: { None: {} }, claim_basis: { None: {} }, state_nonce: 3,
    config: k(), offer_id: [...offer], terms_hash: Array(32).fill(1), evidence_policy_hash: z32,
    sponsor, contributor, reviewer, project_mint: pm, stable_mint: sm, project_decimals: 6, stable_decimals: 6,
    project_amount: new BN("10000000000"), stable_amount: new BN("600000000"), fallback_stable_amount: new BN("250000000"),
    accept_deadline: new BN(1000), deliver_deadline: new BN(5000), review_duration: new BN(600), dispute_duration: new BN(900),
    created_at: new BN(1), accepted_at: new BN(0), submitted_at: new BN(2000), review_due: new BN(2600),
    evidence_digest: z32, evidence_id: Array(16).fill(0), disputed_at: new BN(0), dispute_due: new BN(0), dispute_digest: z32,
    approved_at: new BN(0), ruled_at: new BN(0), cancel_sponsor_nonce: 0, cancel_contributor_nonce: 0,
    settled_at: new BN(0), settled_slot: new BN(0),
    paid_project_to_contributor: new BN(0), paid_stable_to_contributor: new BN(0), paid_project_to_sponsor: new BN(0),
    paid_stable_to_sponsor: new BN(0), surplus_project_to_sponsor: new BN(0), surplus_stable_to_sponsor: new BN(0),
    ...extra,
  };
}

async function view(state: string, extra: Record<string, unknown> = {}): Promise<AgreementView> {
  const data = await accountsCoder.encode("Agreement", raw(state, extra));
  return decodeAgreement(pda.toBase58(), data);
}

describe("IDL account decoding", () => {
  it("round-trips the Agreement layout with exact integer strings", async () => {
    const v = await view("InReview");
    expect(v.state).toBe("InReview");
    expect(v.projectAmount).toBe("10000000000");
    expect(v.reviewDue).toBe(2600);
    expect(v.sponsor).toBe(sponsor.toBase58());
    expect(v.termsHash).toBe("01".repeat(32));
  });
  it("rejects data with a foreign discriminator", async () => {
    const data = await accountsCoder.encode("Agreement", raw("Funded"));
    data[0] ^= 0xff;
    expect(() => decodeAgreement(pda.toBase58(), data)).toThrow();
  });
});

describe("transition table mirror", () => {
  it("silent review becomes claimable exactly at review due", async () => {
    const v = await view("InReview");
    expect(availableActions(v, 2599).contributor).not.toContain("claim");
    expect(availableActions(v, 2599).sponsor).toContain("approve");
    expect(availableActions(v, 2600).contributor).toContain("claim");
    expect(availableActions(v, 2600).sponsor).not.toContain("approve");
  });
  it("only fallback after dispute due", async () => {
    const v = await view("Disputed", { dispute_due: new BN(3000) });
    expect(availableActions(v, 2999).reviewer).toEqual(["rule"]);
    expect(availableActions(v, 3000).anyone).toEqual(["fallback"]);
    expect(availableActions(v, 3000).reviewer).toEqual([]);
  });
});

describe("transaction builder", () => {
  const program = readProgram(new Connection("http://127.0.0.1:1"));
  it("claim pins payout destinations to the stored parties' ATAs", async () => {
    const v = await view("Claimable");
    const ix = await buildInstruction(program, { kind: "claim", choice: "stable" }, contributor, v);
    expect(ix.programId.equals(PROGRAM_ID)).toBe(true);
    const keys = ix.keys.map((x) => x.pubkey.toBase58());
    expect(keys[0]).toBe(pda.toBase58());
    expect(keys[3]).toBe(sponsor.toBase58());
    expect(keys[4]).toBe(contributor.toBase58());
    expect(ix.keys[1].isSigner).toBe(true);
    const transfers = expectedTransfers({ kind: "claim", choice: "stable" }, v);
    expect(transfers).toEqual([
      expect.objectContaining({ to: contributor.toBase58(), amount: "600000000", mint: sm.toBase58() }),
      expect.objectContaining({ to: sponsor.toBase58(), amount: "10000000000", mint: pm.toBase58() }),
    ]);
  });
  it("fallback splits the stablecoin reserve exactly", async () => {
    const v = await view("Disputed");
    const t = expectedTransfers({ kind: "fallback" }, v);
    expect(t.map((x) => x.amount)).toEqual(["250000000", "350000000", "10000000000"]);
  });
  it("approve_cancel binds the current state nonce", async () => {
    const v = await view("Active");
    const ix = await buildInstruction(program, { kind: "approve_cancel" }, sponsor, v);
    expect(ix.data.readUInt32LE(8)).toBe(3);
  });
});

describe("reminders", () => {
  it("are deterministic and reconcile against fresh state", async () => {
    const v = await view("InReview");
    const a = plannedReminders(v), b = plannedReminders(v);
    expect(a.map((r) => r.name)).toEqual(b.map((r) => r.name));
    const claim = a.find((r) => r.event === "claim_ready")!;
    expect(stillRelevant(claim, v, 2600)).toBe(true);
    const settled = await view("Closed", { state_nonce: 4 });
    expect(stillRelevant(claim, settled, 2600)).toBe(false);
  });
});

it("derives the agreement PDA from the versioned seed, sponsor and offer ID", () => {
  const [expected] = PublicKey.findProgramAddressSync([Buffer.from("chebler-agreement-v1"), sponsor.toBuffer(), offer], PROGRAM_ID);
  expect(agreementPda(sponsor, offer).equals(expected)).toBe(true);
});
