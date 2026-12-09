import { PublicKey, type Commitment } from "@solana/web3.js";
import type { Deps } from "../deps";
import { PROGRAM_ID, env } from "../config";
import { ApiError } from "../http";
import { availableActions, decodeAgreement, type AgreementView } from "./program";
import { scheduleReminders } from "../tasks/reminders";

export interface ChainRead {
  view: AgreementView | null;
  slot: number;
  commitment: Commitment;
}

/** Read and verify an agreement straight from chain: owner, discriminator, layout. */
export async function readAgreement(deps: Deps, pda: string, commitment: Commitment = "confirmed"): Promise<ChainRead> {
  let key: PublicKey;
  try {
    key = new PublicKey(pda);
  } catch {
    throw new ApiError(400, "invalid_address", "Not a valid agreement address");
  }
  let res;
  try {
    res = await deps.connection.getAccountInfoAndContext(key, commitment);
  } catch {
    throw new ApiError(503, "rpc_unavailable", "Solana RPC unavailable; retry shortly");
  }
  const info = res.value;
  if (!info) return { view: null, slot: res.context.slot, commitment };
  if (!info.owner.equals(PROGRAM_ID)) throw new ApiError(422, "wrong_owner", "Account is not owned by the Chebler program");
  let view: AgreementView;
  try {
    view = decodeAgreement(pda, Buffer.from(info.data));
  } catch {
    throw new ApiError(422, "not_an_agreement", "Account is not a Chebler agreement");
  }
  return { view, slot: res.context.slot, commitment };
}

/**
 * Write the rebuildable projection. Monotonic by slot so a lagging RPC node can
 * never roll the index back; the projection never confers eligibility.
 */
export async function indexAgreement(deps: Deps, read: ChainRead, signature?: string): Promise<void> {
  const v = read.view;
  if (!v) return;
  const ref = deps.db.collection("agreements").doc(v.address);
  await deps.db.runTransaction(async (tx) => {
    const cur = await tx.get(ref);
    const prevSlot = cur.exists ? (cur.data()!.indexedSlot as number) ?? 0 : 0;
    const prevNonce = cur.exists ? (cur.data()!.chain?.stateNonce as number) ?? 0 : 0;
    if (read.slot < prevSlot || v.stateNonce < prevNonce) return;
    tx.set(ref, {
      sponsor: v.sponsor,
      contributor: v.contributor,
      reviewer: v.reviewer,
      offerId: v.offerId,
      // Membership on an indexed agreement comes from chain, not from the offer.
      members: [v.sponsor, v.contributor, v.reviewer],
      chain: v,
      state: v.state,
      indexedSlot: read.slot,
      indexedCommitment: read.commitment,
      finalized: read.commitment === "finalized",
      lastSignature: signature ?? (cur.exists ? cur.data()!.lastSignature ?? null : null),
      indexedAt: new Date(deps.now()),
      // Evidence retention clock starts at onchain settlement time.
      purgeAfter: v.state === "Closed" && v.settledAt > 0 ? new Date((v.settledAt + env.evidencePolicy.retentionDays * 86_400) * 1000) : null,
      evidencePurged: cur.exists ? cur.data()!.evidencePurged ?? false : false,
    }, { merge: true });
  });
  const offerRef = deps.db.collection("offers").doc(v.offerId);
  await offerRef.get().then((o) => (o.exists && o.data()!.status === "draft" ? offerRef.update({ status: "funded" }) : undefined)).catch(() => undefined);
  await scheduleReminders(deps, v).catch((e) => console.warn("reminder scheduling failed", e?.message));
}

export function withActions(v: AgreementView, nowMs: number) {
  return { ...v, actions: availableActions(v, Math.floor(nowMs / 1000)) };
}
