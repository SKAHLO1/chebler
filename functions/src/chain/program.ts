import { AnchorProvider, BN, BorshAccountsCoder, Program } from "@anchor-lang/core";
import type { Idl } from "@anchor-lang/core";
import {
  ASSOCIATED_TOKEN_PROGRAM_ID,
  TOKEN_PROGRAM_ID,
  getAssociatedTokenAddressSync,
} from "@solana/spl-token";
import { Connection, Keypair, PublicKey, SystemProgram, Transaction, TransactionInstruction } from "@solana/web3.js";
import idlJson from "../idl/chebler.json";
import { PROGRAM_ID, env } from "../config";
import type { Terms } from "../domain/canonical";

export const idl = idlJson as Idl;
export const accountsCoder = new BorshAccountsCoder(idl);

export const SEEDS = {
  config: Buffer.from("chebler-config-v1"),
  agreement: Buffer.from("chebler-agreement-v1"),
  consent: Buffer.from("chebler-consent-v1"),
};

export const STATES = ["Funded", "Active", "InReview", "Disputed", "Claimable", "Closed"] as const;
export const OUTCOMES = [
  "None", "ClaimedProject", "ClaimedStable", "WithdrawnBeforeAccept", "RefundedAcceptExpired",
  "RefundedDeliveryExpired", "RefundedByRuling", "FallbackPaid", "MutuallyCancelled",
] as const;
export const CLAIM_BASIS = ["None", "Approved", "Ruling", "SilentReview"] as const;
export type AgreementStateName = (typeof STATES)[number];

export function configPda(admin = new PublicKey(env.configAdmin)): PublicKey {
  return PublicKey.findProgramAddressSync([SEEDS.config, admin.toBuffer()], PROGRAM_ID)[0];
}

export function agreementPda(sponsor: PublicKey, offerId: Buffer): PublicKey {
  return PublicKey.findProgramAddressSync([SEEDS.agreement, sponsor.toBuffer(), offerId], PROGRAM_ID)[0];
}

export function consentPda(sponsor: PublicKey, offerId: Buffer, reviewer: PublicKey): PublicKey {
  return PublicKey.findProgramAddressSync([SEEDS.consent, sponsor.toBuffer(), offerId, reviewer.toBuffer()], PROGRAM_ID)[0];
}

export const ata = (owner: PublicKey, mint: PublicKey) => getAssociatedTokenAddressSync(mint, owner, true);

/** Read-only Anchor program: no wallet, never signs. */
export function readProgram(connection: Connection): Program {
  const wallet = {
    publicKey: Keypair.generate().publicKey,
    signTransaction: async () => { throw new Error("server never signs"); },
    signAllTransactions: async () => { throw new Error("server never signs"); },
  };
  return new Program(idl, new AnchorProvider(connection, wallet as never, { commitment: "confirmed" }));
}

/** JSON view of an onchain agreement. Integers as strings; hashes as hex. */
export interface AgreementView {
  address: string;
  state: AgreementStateName;
  outcome: (typeof OUTCOMES)[number];
  claimBasis: (typeof CLAIM_BASIS)[number];
  stateNonce: number;
  config: string;
  offerId: string;
  termsHash: string;
  evidencePolicyHash: string;
  sponsor: string;
  contributor: string;
  reviewer: string;
  projectMint: string;
  stableMint: string;
  projectDecimals: number;
  stableDecimals: number;
  projectAmount: string;
  stableAmount: string;
  fallbackStableAmount: string;
  acceptDeadline: number;
  deliverDeadline: number;
  reviewDuration: number;
  disputeDuration: number;
  createdAt: number;
  acceptedAt: number;
  submittedAt: number;
  reviewDue: number;
  evidenceDigest: string;
  evidenceId: string;
  disputedAt: number;
  disputeDue: number;
  disputeDigest: string;
  approvedAt: number;
  ruledAt: number;
  cancelSponsorNonce: number;
  cancelContributorNonce: number;
  settledAt: number;
  settledSlot: string;
  paid: { projectToContributor: string; stableToContributor: string; projectToSponsor: string; stableToSponsor: string; surplusProjectToSponsor: string; surplusStableToSponsor: string };
}

const hex = (a: number[] | Uint8Array) => Buffer.from(a).toString("hex");
const enumName = (v: Record<string, unknown>) => {
  const k = Object.keys(v)[0];
  return k.charAt(0).toUpperCase() + k.slice(1);
};
const num = (b: BN) => Number(b.toString());

export function decodeAgreement(address: string, data: Buffer): AgreementView {
  const a = accountsCoder.decode("Agreement", data);
  return {
    address,
    state: enumName(a.state) as AgreementStateName,
    outcome: enumName(a.outcome) as AgreementView["outcome"],
    claimBasis: enumName(a.claim_basis ?? a.claimBasis) as AgreementView["claimBasis"],
    stateNonce: a.state_nonce ?? a.stateNonce,
    config: (a.config as PublicKey).toBase58(),
    offerId: hex(a.offer_id ?? a.offerId),
    termsHash: hex(a.terms_hash ?? a.termsHash),
    evidencePolicyHash: hex(a.evidence_policy_hash ?? a.evidencePolicyHash),
    sponsor: a.sponsor.toBase58(),
    contributor: a.contributor.toBase58(),
    reviewer: a.reviewer.toBase58(),
    projectMint: (a.project_mint ?? a.projectMint).toBase58(),
    stableMint: (a.stable_mint ?? a.stableMint).toBase58(),
    projectDecimals: a.project_decimals ?? a.projectDecimals,
    stableDecimals: a.stable_decimals ?? a.stableDecimals,
    projectAmount: (a.project_amount ?? a.projectAmount).toString(),
    stableAmount: (a.stable_amount ?? a.stableAmount).toString(),
    fallbackStableAmount: (a.fallback_stable_amount ?? a.fallbackStableAmount).toString(),
    acceptDeadline: num(a.accept_deadline ?? a.acceptDeadline),
    deliverDeadline: num(a.deliver_deadline ?? a.deliverDeadline),
    reviewDuration: num(a.review_duration ?? a.reviewDuration),
    disputeDuration: num(a.dispute_duration ?? a.disputeDuration),
    createdAt: num(a.created_at ?? a.createdAt),
    acceptedAt: num(a.accepted_at ?? a.acceptedAt),
    submittedAt: num(a.submitted_at ?? a.submittedAt),
    reviewDue: num(a.review_due ?? a.reviewDue),
    evidenceDigest: hex(a.evidence_digest ?? a.evidenceDigest),
    evidenceId: hex(a.evidence_id ?? a.evidenceId),
    disputedAt: num(a.disputed_at ?? a.disputedAt),
    disputeDue: num(a.dispute_due ?? a.disputeDue),
    disputeDigest: hex(a.dispute_digest ?? a.disputeDigest),
    approvedAt: num(a.approved_at ?? a.approvedAt),
    ruledAt: num(a.ruled_at ?? a.ruledAt),
    cancelSponsorNonce: a.cancel_sponsor_nonce ?? a.cancelSponsorNonce,
    cancelContributorNonce: a.cancel_contributor_nonce ?? a.cancelContributorNonce,
    settledAt: num(a.settled_at ?? a.settledAt),
    settledSlot: (a.settled_slot ?? a.settledSlot).toString(),
    paid: {
      projectToContributor: (a.paid_project_to_contributor ?? a.paidProjectToContributor).toString(),
      stableToContributor: (a.paid_stable_to_contributor ?? a.paidStableToContributor).toString(),
      projectToSponsor: (a.paid_project_to_sponsor ?? a.paidProjectToSponsor).toString(),
      stableToSponsor: (a.paid_stable_to_sponsor ?? a.paidStableToSponsor).toString(),
      surplusProjectToSponsor: (a.surplus_project_to_sponsor ?? a.surplusProjectToSponsor).toString(),
      surplusStableToSponsor: (a.surplus_stable_to_sponsor ?? a.surplusStableToSponsor).toString(),
    },
  };
}

/**
 * Pure function of chain state and chain time: which actions each role may
 * take now. Mirrors the program's transition table (half-open deadlines).
 * Used for UI and reminders only; the program itself is authoritative.
 */
export function availableActions(a: AgreementView, now: number): Record<"sponsor" | "contributor" | "reviewer" | "anyone", string[]> {
  const r = { sponsor: [] as string[], contributor: [] as string[], reviewer: [] as string[], anyone: [] as string[] };
  switch (a.state) {
    case "Funded":
      r.sponsor.push("withdraw");
      if (now < a.acceptDeadline) r.contributor.push("accept");
      else r.anyone.push("refund_expired");
      break;
    case "Active":
      if (now < a.deliverDeadline) r.contributor.push("submit");
      else r.anyone.push("refund_expired");
      r.sponsor.push("approve_cancel");
      r.contributor.push("approve_cancel");
      break;
    case "InReview":
      if (now < a.reviewDue) {
        r.sponsor.push("approve", "dispute", "approve_cancel");
        r.contributor.push("approve_cancel");
      } else r.contributor.push("claim");
      break;
    case "Disputed":
      if (now < a.disputeDue) {
        r.reviewer.push("rule");
        r.sponsor.push("approve_cancel");
        r.contributor.push("approve_cancel");
      } else r.anyone.push("fallback");
      break;
    case "Claimable":
      r.contributor.push("claim");
      break;
    case "Closed":
      break;
  }
  return r;
}

export function roleOf(a: { sponsor: string; contributor: string; reviewer: string }, wallet: string): "sponsor" | "contributor" | "reviewer" | null {
  if (wallet === a.sponsor) return "sponsor";
  if (wallet === a.contributor) return "contributor";
  if (wallet === a.reviewer) return "reviewer";
  return null;
}

// ---------------------------------------------------------------- builders

export type Action =
  | { kind: "consent"; terms: Terms; expiresAt: number }
  | { kind: "create_and_fund"; terms: Terms }
  | { kind: "withdraw" }
  | { kind: "accept" }
  | { kind: "submit"; evidenceDigest: string; evidenceId: string }
  | { kind: "approve" }
  | { kind: "dispute"; disputeDigest: string }
  | { kind: "rule"; award: "contributor" | "sponsor" }
  | { kind: "claim"; choice: "project" | "stable" }
  | { kind: "refund_expired" }
  | { kind: "fallback" }
  | { kind: "approve_cancel" }
  | { kind: "revoke_cancel" };

export function termsArg(t: Terms) {
  return {
    offerId: [...Buffer.from(t.offerId, "hex")],
    contributor: new PublicKey(t.contributor),
    reviewer: new PublicKey(t.reviewer),
    projectMint: new PublicKey(t.projectMint),
    stableMint: new PublicKey(t.stableMint),
    projectAmount: new BN(t.projectAmount),
    stableAmount: new BN(t.stableAmount),
    fallbackStableAmount: new BN(t.fallbackStableAmount),
    acceptDeadline: new BN(t.acceptDeadline),
    deliverDeadline: new BN(t.deliverDeadline),
    reviewDuration: new BN(t.reviewDuration),
    disputeDuration: new BN(t.disputeDuration),
    evidencePolicyHash: [...Buffer.from(t.evidencePolicyHash, "hex")],
  };
}

function settleAccounts(a: AgreementView, authority: PublicKey, payer: PublicKey) {
  const agreement = new PublicKey(a.address);
  const pm = new PublicKey(a.projectMint);
  const sm = new PublicKey(a.stableMint);
  const s = new PublicKey(a.sponsor);
  const c = new PublicKey(a.contributor);
  return {
    agreement,
    authority,
    payer,
    sponsor: s,
    contributor: c,
    projectMint: pm,
    stableMint: sm,
    projectVault: ata(agreement, pm),
    stableVault: ata(agreement, sm),
    contributorProjectAta: ata(c, pm),
    contributorStableAta: ata(c, sm),
    sponsorProjectAta: ata(s, pm),
    sponsorStableAta: ata(s, sm),
    tokenProgram: TOKEN_PROGRAM_ID,
    associatedTokenProgram: ASSOCIATED_TOKEN_PROGRAM_ID,
    systemProgram: SystemProgram.programId,
  };
}

/** Build the single program instruction for an action. `actor` signs and pays. */
export async function buildInstruction(program: Program, action: Action, actor: PublicKey, a?: AgreementView): Promise<TransactionInstruction> {
  const m = program.methods;
  const need = () => {
    if (!a) throw new Error("agreement required");
    return a;
  };
  const act = () => ({ agreement: new PublicKey(need().address), actor });
  switch (action.kind) {
    case "consent": {
      const sponsor = new PublicKey(action.terms.sponsor);
      const offer = Buffer.from(action.terms.offerId, "hex");
      const { termsHash } = await import("../domain/canonical");
      return m
        .consentReview(sponsor, [...offer], [...Buffer.from(termsHash(action.terms), "hex")], new BN(action.expiresAt))
        .accountsStrict({ reviewer: actor, consent: consentPda(sponsor, offer, actor), systemProgram: SystemProgram.programId })
        .instruction();
    }
    case "create_and_fund": {
      const t = action.terms;
      const sponsor = new PublicKey(t.sponsor);
      const offer = Buffer.from(t.offerId, "hex");
      const agreement = agreementPda(sponsor, offer);
      const pm = new PublicKey(t.projectMint);
      const sm = new PublicKey(t.stableMint);
      return m
        .createAndFund(termsArg(t))
        .accountsStrict({
          sponsor,
          config: configPda(),
          agreement,
          consent: consentPda(sponsor, offer, new PublicKey(t.reviewer)),
          reviewer: new PublicKey(t.reviewer),
          projectMint: pm,
          stableMint: sm,
          projectVault: ata(agreement, pm),
          stableVault: ata(agreement, sm),
          sponsorProjectSource: ata(sponsor, pm),
          sponsorStableSource: ata(sponsor, sm),
          tokenProgram: TOKEN_PROGRAM_ID,
          associatedTokenProgram: ASSOCIATED_TOKEN_PROGRAM_ID,
          systemProgram: SystemProgram.programId,
        })
        .instruction();
    }
    case "accept":
      return m.accept([...Buffer.from(need().termsHash, "hex")]).accountsStrict(act()).instruction();
    case "submit":
      return m
        .submit([...Buffer.from(action.evidenceDigest, "hex")], [...Buffer.from(action.evidenceId, "hex")])
        .accountsStrict(act())
        .instruction();
    case "approve":
      return m.approve().accountsStrict(act()).instruction();
    case "dispute":
      return m.openDispute([...Buffer.from(action.disputeDigest, "hex")]).accountsStrict(act()).instruction();
    case "revoke_cancel":
      return m.revokeCancel().accountsStrict(act()).instruction();
    case "withdraw":
      return m.withdrawBeforeAccept().accountsStrict(settleAccounts(need(), actor, actor)).instruction();
    case "refund_expired":
      return m.refundExpired().accountsStrict(settleAccounts(need(), actor, actor)).instruction();
    case "fallback":
      return m.executeFallback().accountsStrict(settleAccounts(need(), actor, actor)).instruction();
    case "rule":
      return m
        .rule(action.award === "contributor" ? { contributor: {} } : { sponsor: {} })
        .accountsStrict(settleAccounts(need(), actor, actor))
        .instruction();
    case "claim":
      return m
        .claim(action.choice === "project" ? { projectTokens: {} } : { stablecoin: {} })
        .accountsStrict(settleAccounts(need(), actor, actor))
        .instruction();
    case "approve_cancel":
      return m.approveCancel(need().stateNonce).accountsStrict(settleAccounts(need(), actor, actor)).instruction();
  }
}

export interface PreparedTx {
  cluster: "devnet";
  programId: string;
  action: string;
  feePayer: string;
  recentBlockhash: string;
  lastValidBlockHeight: number;
  expiresAt: number; // unix seconds, conservative estimate
  transaction: string; // base64, unsigned
  accounts: { name: string; pubkey: string; isSigner: boolean; isWritable: boolean }[];
  transfers: { from: string; to: string; mint: string; amount: string; decimals: number; label: string }[];
}

/** Assemble an unsigned, short-lived legacy transaction for wallet signing. */
export async function prepare(connection: Connection, ix: TransactionInstruction, actor: PublicKey, action: string, transfers: PreparedTx["transfers"], accountNames: string[]): Promise<PreparedTx> {
  const { blockhash, lastValidBlockHeight } = await connection.getLatestBlockhash("confirmed");
  const tx = new Transaction({ feePayer: actor, blockhash, lastValidBlockHeight }).add(ix);
  return {
    cluster: "devnet",
    programId: PROGRAM_ID.toBase58(),
    action,
    feePayer: actor.toBase58(),
    recentBlockhash: blockhash,
    lastValidBlockHeight,
    expiresAt: Math.floor(Date.now() / 1000) + 60,
    transaction: tx.serialize({ requireAllSignatures: false, verifySignatures: false }).toString("base64"),
    accounts: ix.keys.map((k, i) => ({ name: accountNames[i] ?? `account${i}`, pubkey: k.pubkey.toBase58(), isSigner: k.isSigner, isWritable: k.isWritable })),
    transfers,
  };
}

export function instructionAccountNames(name: string): string[] {
  const ix = idl.instructions.find((i) => i.name === name);
  return (ix?.accounts ?? []).map((a) => a.name);
}

/** The asset movements an action will cause, for the signature preview. */
export function expectedTransfers(action: Action, a?: AgreementView): PreparedTx["transfers"] {
  if (action.kind === "create_and_fund") {
    const t = action.terms;
    const pm = mappingDecimals(t.projectMint);
    const sm = mappingDecimals(t.stableMint);
    return [
      { from: t.sponsor, to: "project vault", mint: t.projectMint, amount: t.projectAmount, decimals: pm, label: "fund project-token reserve" },
      { from: t.sponsor, to: "stable vault", mint: t.stableMint, amount: t.stableAmount, decimals: sm, label: "fund stablecoin reserve" },
    ];
  }
  if (!a) return [];
  const P = (to: string, amount: string, label: string) => ({ from: "project vault", to, mint: a.projectMint, amount, decimals: a.projectDecimals, label });
  const S = (to: string, amount: string, label: string) => ({ from: "stable vault", to, mint: a.stableMint, amount, decimals: a.stableDecimals, label });
  const refund = [P(a.sponsor, a.projectAmount, "refund project tokens"), S(a.sponsor, a.stableAmount, "refund stablecoin")];
  switch (action.kind) {
    case "claim":
      return action.choice === "project"
        ? [P(a.contributor, a.projectAmount, "payout to contributor"), S(a.sponsor, a.stableAmount, "unused reserve to sponsor")]
        : [S(a.contributor, a.stableAmount, "payout to contributor"), P(a.sponsor, a.projectAmount, "unused reserve to sponsor")];
    case "fallback": {
      const rest = (BigInt(a.stableAmount) - BigInt(a.fallbackStableAmount)).toString();
      return [S(a.contributor, a.fallbackStableAmount, "fallback to contributor"), S(a.sponsor, rest, "stable remainder to sponsor"), P(a.sponsor, a.projectAmount, "project tokens to sponsor")];
    }
    case "withdraw":
    case "refund_expired":
      return refund;
    case "rule":
      return action.award === "sponsor" ? refund : [];
    case "approve_cancel":
      return a.cancelSponsorNonce === a.stateNonce || a.cancelContributorNonce === a.stateNonce ? refund : [];
    default:
      return [];
  }
}

function mappingDecimals(mint: string): number {
  const m = env.mints.find((x) => x.devnetMint === mint);
  if (!m) throw new Error(`mint ${mint} is not an allowlisted settlement mint`);
  return m.decimals;
}
