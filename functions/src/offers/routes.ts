import { Router } from "express";
import { randomBytes } from "node:crypto";
import { z } from "zod";
import { PublicKey } from "@solana/web3.js";
import type { Deps } from "../deps";
import { env, mappingByDevnetMint } from "../config";
import { evidencePolicyHash, termsHash, type EvidencePolicy, type Terms } from "../domain/canonical";
import { ApiError, parse, requireWallet, walletOf, wrap, zAddress, zBaseUnits, zHex, zUnix } from "../http";
import { agreementPda } from "../chain/program";
import { parseBaseUnits } from "../domain/units";

/** Fields a counter may change. Parties are fixed per offer; change them with a new offer. */
const zEconomic = z.object({
  projectMint: zAddress,
  stableMint: zAddress,
  projectAmount: zBaseUnits,
  stableAmount: zBaseUnits,
  fallbackStableAmount: zBaseUnits,
  acceptDeadline: zUnix,
  deliverDeadline: zUnix,
  reviewDuration: zUnix,
  disputeDuration: zUnix,
  briefDigest: zHex(32).default("0".repeat(64)),
  marketSnapshotId: z.string().regex(/^[A-Za-z0-9_-]{8,64}$/).optional(),
  note: z.string().max(500).optional(),
});

const zCreate = zEconomic.extend({
  contributor: zAddress,
  reviewer: zAddress,
  shared: z.boolean().default(true),
});

export function validateTerms(t: Terms, nowSec: number): void {
  const bad = (code: string, msg: string) => new ApiError(422, code, msg);
  if (new Set([t.sponsor, t.contributor, t.reviewer]).size !== 3) throw bad("duplicate_parties", "Sponsor, contributor and reviewer must be three distinct wallets");
  if (t.projectMint === t.stableMint) throw bad("same_mint", "Project and stablecoin reserves must use different mints");
  const pm = mappingByDevnetMint(t.projectMint);
  const sm = mappingByDevnetMint(t.stableMint);
  if (!pm || pm.role !== "project") throw bad("mint_not_allowed", "Project mint is not an allowlisted devnet test mint");
  if (!sm || sm.role !== "stable") throw bad("mint_not_allowed", "Stable mint is not an allowlisted devnet test mint");
  const pa = parseBaseUnits(t.projectAmount);
  const sa = parseBaseUnits(t.stableAmount);
  const fb = parseBaseUnits(t.fallbackStableAmount);
  if (pa === 0n || sa === 0n) throw bad("zero_amount", "Both reserves must be positive");
  if (fb > sa) throw bad("fallback_too_large", "Fallback cannot exceed the stablecoin reserve");
  const acc = Number(t.acceptDeadline);
  const del = Number(t.deliverDeadline);
  if (!(nowSec < acc && acc < del && del <= nowSec + env.limits.maxHorizonSecs)) throw bad("invalid_deadlines", "Deadlines must satisfy now < accept < deliver within the horizon");
  for (const d of [Number(t.reviewDuration), Number(t.disputeDuration)]) {
    if (d < env.limits.minWindowSecs || d > env.limits.maxWindowSecs) throw bad("invalid_duration", `Review and dispute windows must be ${env.limits.minWindowSecs}s–${env.limits.maxWindowSecs}s`);
  }
}

export function policyFor(briefDigest: string): EvidencePolicy {
  return { retentionDays: env.evidencePolicy.retentionDays, maxBytes: env.evidencePolicy.maxBytes, mimeTypes: env.evidencePolicy.mimeTypes, briefDigest };
}

export function offersRouter(deps: Deps): Router {
  const r = Router();
  r.use(requireWallet(deps));

  async function writeVersion(offerId: string, base: { sponsor: string; contributor: string; reviewer: string }, e: z.infer<typeof zEconomic>, author: string, parentHash: string | null, version: number) {
    const policy = policyFor(e.briefDigest);
    const terms: Terms = {
      programId: env.programId,
      offerId,
      sponsor: base.sponsor,
      contributor: base.contributor,
      reviewer: base.reviewer,
      projectMint: e.projectMint,
      stableMint: e.stableMint,
      projectAmount: e.projectAmount,
      stableAmount: e.stableAmount,
      fallbackStableAmount: e.fallbackStableAmount,
      acceptDeadline: e.acceptDeadline,
      deliverDeadline: e.deliverDeadline,
      reviewDuration: e.reviewDuration,
      disputeDuration: e.disputeDuration,
      evidencePolicyHash: evidencePolicyHash(policy),
    };
    validateTerms(terms, Math.floor(deps.now() / 1000));
    let snapshot: unknown = null;
    if (e.marketSnapshotId) {
      const s = await deps.db.collection("marketSnapshots").doc(e.marketSnapshotId).get();
      if (!s.exists) throw new ApiError(422, "unknown_snapshot", "Market snapshot not found");
      snapshot = { id: e.marketSnapshotId, observedAt: s.data()!.createdAt };
    }
    const hash = termsHash(terms);
    const doc = {
      version,
      terms,
      termsHash: hash,
      parentHash,
      evidencePolicy: policy,
      domain: "CHEBLER_TERMS_V1",
      schemaVersion: 1,
      marketSnapshot: snapshot,
      note: e.note ?? null,
      author,
      createdAt: new Date(deps.now()),
    };
    return { doc, hash, terms };
  }

  r.post("/", wrap(async (req, res) => {
    const sponsor = walletOf(req);
    const body = parse(zCreate, req.body);
    const offerId = randomBytes(16).toString("hex");
    const parties = { sponsor, contributor: body.contributor, reviewer: body.reviewer };
    const { doc, hash } = await writeVersion(offerId, parties, body, sponsor, null, 1);
    const pda = agreementPda(new PublicKey(sponsor), Buffer.from(offerId, "hex")).toBase58();
    const members = body.shared ? [sponsor, body.contributor, body.reviewer] : [sponsor];
    const batch = deps.db.batch();
    batch.create(deps.db.collection("offers").doc(offerId), { offerId, ...parties, members, shared: body.shared, latestVersion: 1, latestHash: hash, agreement: pda, status: "draft", createdAt: doc.createdAt });
    batch.create(deps.db.collection("offers").doc(offerId).collection("versions").doc("1"), doc);
    batch.create(deps.db.collection("agreements").doc(pda), { offerId, ...parties, members, chain: null, indexedSlot: 0, createdAt: doc.createdAt });
    await batch.commit();
    res.status(201).json({ offerId, agreement: pda, version: 1, termsHash: hash, terms: doc.terms });
  }));

  r.post("/:id/share", wrap(async (req, res) => {
    const who = walletOf(req);
    const ref = deps.db.collection("offers").doc(String(req.params.id));
    await deps.db.runTransaction(async (tx) => {
      const o = await tx.get(ref);
      if (!o.exists || o.data()!.sponsor !== who) throw new ApiError(404, "not_found", "Offer not found");
      const d = o.data()!;
      const members = [d.sponsor, d.contributor, d.reviewer];
      tx.update(ref, { shared: true, members });
      tx.update(deps.db.collection("agreements").doc(d.agreement), { members });
    });
    res.json({ shared: true });
  }));

  r.post("/:id/counters", wrap(async (req, res) => {
    const who = walletOf(req);
    const body = parse(zEconomic.extend({ baseVersion: z.number().int().positive() }), req.body);
    const ref = deps.db.collection("offers").doc(String(req.params.id));
    // Chain first: a funded agreement can never be countered, even if the index lags.
    const pre = await ref.get();
    if (pre.exists && (pre.data()!.members as string[]).includes(who)) {
      const info = await deps.connection.getAccountInfo(new PublicKey(pre.data()!.agreement)).catch(() => undefined);
      if (info === undefined) throw new ApiError(503, "chain_unavailable", "Could not confirm funding status; try again");
      if (info) {
        await ref.update({ status: "funded" });
        throw new ApiError(409, "terms_locked", "Agreement is already funded onchain; create a new agreement to change terms");
      }
    }
    const out = await deps.db.runTransaction(async (tx) => {
      const o = await tx.get(ref);
      if (!o.exists || !(o.data()!.members as string[]).includes(who)) throw new ApiError(404, "not_found", "Offer not found");
      const d = o.data()!;
      if (who !== d.sponsor && who !== d.contributor) throw new ApiError(403, "forbidden", "Only the sponsor or contributor may counter");
      if (d.status !== "draft") throw new ApiError(409, "terms_locked", "Terms are locked once funded; create a new agreement to change them");
      if (body.baseVersion !== d.latestVersion) throw new ApiError(409, "stale_version", "A newer version exists; review it before countering", { latestVersion: d.latestVersion });
      const next = d.latestVersion + 1;
      const v = await writeVersion(d.offerId, d as never, body, who, d.latestHash, next);
      tx.create(ref.collection("versions").doc(String(next)), v.doc);
      tx.update(ref, { latestVersion: next, latestHash: v.hash, updatedAt: v.doc.createdAt });
      return { version: next, termsHash: v.hash, parentHash: d.latestHash, terms: v.terms };
    });
    res.status(201).json(out);
  }));

  r.get("/:id", wrap(async (req, res) => {
    const who = walletOf(req);
    const ref = deps.db.collection("offers").doc(String(req.params.id));
    const o = await ref.get();
    if (!o.exists || !(o.data()!.members as string[]).includes(who)) throw new ApiError(404, "not_found", "Offer not found");
    const versions = await ref.collection("versions").orderBy("version").get();
    res.json({ offer: o.data(), versions: versions.docs.map((v) => v.data()) });
  }));

  return r;
}
