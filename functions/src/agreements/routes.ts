import { Router } from "express";
import { randomBytes, createHash } from "node:crypto";
import { z } from "zod";
import { PublicKey } from "@solana/web3.js";
import type { Deps } from "../deps";
import { env, explorerAddress } from "../config";
import { ApiError, parse, requireWallet, walletOf, wrap, zHex } from "../http";
import { indexAgreement, readAgreement, withActions } from "../chain/indexer";
import {
  agreementPda,
  availableActions,
  buildInstruction,
  expectedTransfers,
  instructionAccountNames,
  prepare,
  readProgram,
  roleOf,
  type Action,
  type AgreementView,
} from "../chain/program";
import type { Terms } from "../domain/canonical";
import { parseBaseUnits } from "../domain/units";
import { evidencePaths } from "../storage";

const zAction = z.discriminatedUnion("kind", [
  z.object({ kind: z.literal("consent"), offerVersion: z.number().int().positive(), expiresInSec: z.number().int().min(300).max(env.limits.maxConsentSecs).default(86_400) }),
  z.object({ kind: z.literal("create_and_fund"), offerVersion: z.number().int().positive() }),
  z.object({ kind: z.literal("withdraw") }),
  z.object({ kind: z.literal("accept") }),
  z.object({ kind: z.literal("submit"), evidenceId: zHex(16) }),
  z.object({ kind: z.literal("approve") }),
  z.object({ kind: z.literal("dispute"), evidenceId: zHex(16) }),
  z.object({ kind: z.literal("rule"), award: z.enum(["contributor", "sponsor"]) }),
  z.object({ kind: z.literal("claim"), choice: z.enum(["project", "stable"]) }),
  z.object({ kind: z.literal("refund_expired") }),
  z.object({ kind: z.literal("fallback") }),
  z.object({ kind: z.literal("approve_cancel") }),
  z.object({ kind: z.literal("revoke_cancel") }),
]);

/** Instruction name in the IDL for each action (for account labelling). */
const IX_NAME: Record<Action["kind"], string> = {
  consent: "consent_review",
  create_and_fund: "create_and_fund",
  withdraw: "withdraw_before_accept",
  accept: "accept",
  submit: "submit",
  approve: "approve",
  dispute: "open_dispute",
  rule: "rule",
  claim: "claim",
  refund_expired: "refund_expired",
  fallback: "execute_fallback",
  approve_cancel: "approve_cancel",
  revoke_cancel: "revoke_cancel",
};

/** Which role may request each action. "anyone" actions accept any signed-in wallet. */
const ROLE_FOR: Record<Action["kind"], "sponsor" | "contributor" | "reviewer" | "party" | "anyone"> = {
  consent: "reviewer",
  create_and_fund: "sponsor",
  withdraw: "sponsor",
  accept: "contributor",
  submit: "contributor",
  approve: "sponsor",
  dispute: "sponsor",
  rule: "reviewer",
  claim: "contributor",
  refund_expired: "anyone",
  fallback: "anyone",
  approve_cancel: "party",
  revoke_cancel: "party",
};

async function membership(deps: Deps, pda: string): Promise<{ sponsor: string; contributor: string; reviewer: string; members: string[]; offerId: string } | null> {
  const s = await deps.db.collection("agreements").doc(pda).get();
  return s.exists ? (s.data() as never) : null;
}

async function offerTerms(deps: Deps, offerId: string, version: number): Promise<Terms> {
  const offer = await deps.db.collection("offers").doc(offerId).get();
  if (!offer.exists) throw new ApiError(404, "not_found", "Offer not found");
  if (offer.data()!.latestVersion !== version) throw new ApiError(409, "stale_version", "Sign the latest version only", { latestVersion: offer.data()!.latestVersion });
  const v = await deps.db.collection("offers").doc(offerId).collection("versions").doc(String(version)).get();
  if (!v.exists) throw new ApiError(404, "not_found", "Offer version not found");
  return v.data()!.terms as Terms;
}

export function agreementsRouter(deps: Deps): Router {
  const r = Router();

  /** Public chain view (it is public data); offchain extras only for members. */
  r.get("/:pda", wrap(async (req, res) => {
    const pda = String(req.params.pda);
    const fresh = await readAgreement(deps, pda, "confirmed");
    if (!fresh.view) {
      const proj = await deps.db.collection("agreements").doc(pda).get();
      res.status(404).json({ error: { code: "not_onchain", message: proj.exists ? "Agreement is not funded yet" : "No agreement at this address" }, observedSlot: fresh.slot });
      return;
    }
    await indexAgreement(deps, fresh);
    res.json({
      agreement: withActions(fresh.view, deps.now()),
      observedSlot: fresh.slot,
      commitment: fresh.commitment,
      chainTime: Math.floor(deps.now() / 1000),
      explorer: explorerAddress(pda),
      source: "chain",
    });
  }));

  r.use(requireWallet(deps));

  r.post("/:pda/transactions", wrap(async (req, res) => {
    const pda = String(req.params.pda);
    const wallet = walletOf(req);
    const actor = new PublicKey(wallet);
    const body = parse(zAction, req.body);
    const program = readProgram(deps.connection);
    const fresh = await readAgreement(deps, pda, "confirmed");
    let action: Action;
    let view: AgreementView | undefined = fresh.view ?? undefined;

    if (body.kind === "consent" || body.kind === "create_and_fund") {
      if (view) throw new ApiError(409, "already_funded", "Agreement already exists onchain");
      const m = await membership(deps, pda);
      if (!m || !m.members.includes(wallet)) throw new ApiError(404, "not_found", "Agreement not found");
      const terms = await offerTerms(deps, m.offerId, body.offerVersion);
      if (agreementPda(new PublicKey(terms.sponsor), Buffer.from(terms.offerId, "hex")).toBase58() !== pda) throw new ApiError(422, "pda_mismatch", "Terms do not derive this agreement address");
      if (body.kind === "consent") {
        if (wallet !== terms.reviewer) throw new ApiError(403, "forbidden", "Only the named reviewer can consent");
        action = { kind: "consent", terms, expiresAt: Math.floor(deps.now() / 1000) + body.expiresInSec };
      } else {
        if (wallet !== terms.sponsor) throw new ApiError(403, "forbidden", "Only the sponsor can fund");
        action = { kind: "create_and_fund", terms };
      }
    } else {
      if (!view) throw new ApiError(404, "not_onchain", "Agreement is not funded onchain");
      const role = roleOf(view, wallet);
      const need = ROLE_FOR[body.kind];
      if (need !== "anyone" && !(need === "party" ? role === "sponsor" || role === "contributor" : role === need)) {
        throw new ApiError(403, "forbidden", `Only the ${need} may ${body.kind.replace("_", " ")}`);
      }
      const nowSec = Math.floor(deps.now() / 1000);
      const acts = availableActions(view, nowSec);
      const allowed = [...(role ? acts[role] : []), ...acts.anyone];
      const actName = { withdraw: "withdraw", dispute: "dispute", rule: "rule", claim: "claim", fallback: "fallback", refund_expired: "refund_expired", approve_cancel: "approve_cancel", accept: "accept", submit: "submit", approve: "approve", revoke_cancel: "revoke_cancel" }[body.kind];
      if (body.kind !== "revoke_cancel" && !allowed.includes(actName)) {
        throw new ApiError(409, "not_allowed_now", "This action is not available in the agreement's current state", { state: view.state, actions: acts });
      }
      if (body.kind === "submit" || body.kind === "dispute") {
        const ev = await deps.db.collection("agreements").doc(pda).collection("evidence").doc(body.evidenceId).get();
        if (!ev.exists || ev.data()!.status !== "uploaded") throw new ApiError(409, "evidence_not_ready", "Upload and finalize the file before signing");
        if (ev.data()!.uploader !== wallet || ev.data()!.purpose !== (body.kind === "submit" ? "delivery" : "dispute")) throw new ApiError(403, "forbidden", "Evidence belongs to another role or purpose");
        action = body.kind === "submit"
          ? { kind: "submit", evidenceDigest: ev.data()!.sha256, evidenceId: body.evidenceId }
          : { kind: "dispute", disputeDigest: ev.data()!.sha256 };
      } else {
        action = body as Action;
      }
    }

    const ix = await buildInstruction(program, action, actor, view);
    const prepared = await prepare(deps.connection, ix, actor, IX_NAME[action.kind], expectedTransfers(action, view), instructionAccountNames(IX_NAME[action.kind]));
    res.json({ ...prepared, agreement: pda, stateNonce: view?.stateNonce ?? 0, observedSlot: fresh.slot });
  }));

  // ------------------------------------------------------------ evidence

  const zStage = z.object({
    purpose: z.enum(["delivery", "dispute"]),
    mimeType: z.string().max(100),
    sizeBytes: z.string().regex(/^[0-9]{1,12}$/),
    sha256: zHex(32),
    acknowledgedRetentionDays: z.number().int(),
  });

  r.get("/:pda/evidence-policy", wrap(async (_req, res) => {
    res.json({
      retentionDays: env.evidencePolicy.retentionDays,
      maxBytes: env.evidencePolicy.maxBytes,
      mimeTypes: env.evidencePolicy.mimeTypes,
      notice: `Files are stored privately for ${env.evidencePolicy.retentionDays} days after the agreement settles, readable only by this agreement's sponsor, contributor and reviewer, then deleted. Only the SHA-256 digest and an opaque ID go onchain. A service outage can make files temporarily unavailable; the digest still proves which bytes were submitted.`,
    });
  }));

  r.post("/:pda/evidence", wrap(async (req, res) => {
    const pda = String(req.params.pda);
    const wallet = walletOf(req);
    const body = parse(zStage, req.body);
    const m = await membership(deps, pda);
    if (!m || !m.members.includes(wallet)) throw new ApiError(404, "not_found", "Agreement not found");
    if (body.purpose === "delivery" && wallet !== m.contributor) throw new ApiError(403, "forbidden", "Only the contributor uploads delivery files");
    if (body.purpose === "dispute" && wallet !== m.sponsor) throw new ApiError(403, "forbidden", "Only the sponsor uploads a dispute statement");
    if (body.acknowledgedRetentionDays !== env.evidencePolicy.retentionDays) throw new ApiError(428, "policy_not_acknowledged", "Review the retention policy before uploading");
    if (!env.evidencePolicy.mimeTypes.includes(body.mimeType)) throw new ApiError(415, "file_type", "File type not allowed by the evidence policy", { allowed: env.evidencePolicy.mimeTypes });
    if (parseBaseUnits(body.sizeBytes) > parseBaseUnits(env.evidencePolicy.maxBytes) || body.sizeBytes === "0") throw new ApiError(413, "file_size", "File is empty or exceeds the policy limit");
    const evidenceId = randomBytes(16).toString("hex");
    // Opaque path: no filename or personal text anywhere in storage or chain.
    // The client may only write the staging key; the final key is server-written after verification.
    const { staging, final: path } = evidencePaths(pda, evidenceId);
    const expires = deps.now() + 15 * 60_000;
    const { url, headers } = await deps.evidence.signedPut(staging, body.mimeType, expires);
    await deps.db.collection("agreements").doc(pda).collection("evidence").doc(evidenceId).create({
      evidenceId, path, stagingPath: staging, purpose: body.purpose, uploader: wallet, mimeType: body.mimeType, sizeBytes: body.sizeBytes,
      declaredSha256: body.sha256, sha256: null, status: "staged", createdAt: new Date(deps.now()), retentionDays: env.evidencePolicy.retentionDays,
    });
    res.status(201).json({ evidenceId, uploadUrl: url, method: "PUT", headers, expiresAt: new Date(expires).toISOString() });
  }));

  r.post("/:pda/evidence/:eid/finalize", wrap(async (req, res) => {
    const pda = String(req.params.pda);
    const eid = String(req.params.eid);
    const wallet = walletOf(req);
    const ref = deps.db.collection("agreements").doc(pda).collection("evidence").doc(eid);
    const ev = await ref.get();
    if (!ev.exists || ev.data()!.uploader !== wallet) throw new ApiError(404, "not_found", "Evidence not found");
    const d = ev.data()!;
    if (d.status === "uploaded") {
      res.json({ evidenceId: eid, sha256: d.sha256, status: "uploaded", signed: false });
      return;
    }
    const staging = String(d.stagingPath);
    const meta = await deps.evidence.stat(staging);
    if (!meta) throw new ApiError(409, "upload_missing", "Upload did not complete; request a new upload and retry");
    if (meta.size !== d.sizeBytes || meta.contentType !== d.mimeType) {
      await deps.evidence.delete(staging).catch(() => undefined);
      await ref.update({ status: "rejected", rejectedReason: "size_or_type_mismatch" });
      throw new ApiError(422, "upload_mismatch", "Uploaded file does not match the declared size or type");
    }
    const buf = await deps.evidence.download(staging);
    const sha256 = createHash("sha256").update(buf).digest("hex");
    if (sha256 !== d.declaredSha256) {
      await deps.evidence.delete(staging).catch(() => undefined);
      await ref.update({ status: "rejected", rejectedReason: "checksum_mismatch" });
      throw new ApiError(422, "checksum_mismatch", "File checksum does not match; upload again");
    }
    // Write the verified bytes to the server-only key, so a later PUT to the
    // staging URL cannot change what the digest refers to.
    await deps.evidence.put(d.path, buf, d.mimeType);
    await deps.evidence.delete(staging).catch(() => undefined);
    await ref.update({ sha256, status: "uploaded", uploadedAt: new Date(deps.now()) });
    // "uploaded" is not "delivered": delivery happens only when the contributor signs `submit`.
    res.json({ evidenceId: eid, sha256, status: "uploaded", signed: false });
  }));

  // Members list this agreement's finalized evidence (metadata only, no URLs).
  // There is no cross-agreement listing.
  r.get("/:pda/evidence", wrap(async (req, res) => {
    const pda = String(req.params.pda);
    const wallet = walletOf(req);
    const m = await membership(deps, pda);
    if (!m || !m.members.includes(wallet)) throw new ApiError(404, "not_found", "Agreement not found");
    const q = await deps.db.collection("agreements").doc(pda).collection("evidence").where("status", "==", "uploaded").limit(50).get();
    res.json({
      items: q.docs.map((d) => {
        const e = d.data();
        return { evidenceId: e.evidenceId, sha256: e.sha256, purpose: e.purpose, uploader: e.uploader, mimeType: e.mimeType, sizeBytes: e.sizeBytes };
      }),
    });
  }));

  r.get("/:pda/evidence/:eid", wrap(async (req, res) => {
    const pda = String(req.params.pda);
    const wallet = walletOf(req);
    const m = await membership(deps, pda);
    if (!m || !m.members.includes(wallet)) throw new ApiError(404, "not_found", "Evidence not found");
    const ev = await deps.db.collection("agreements").doc(pda).collection("evidence").doc(String(req.params.eid)).get();
    if (!ev.exists || ev.data()!.status !== "uploaded") throw new ApiError(404, "not_found", "Evidence not found");
    const d = ev.data()!;
    const url = await deps.evidence.signedGet(d.path, deps.now() + 10 * 60_000);
    res.json({ evidenceId: d.evidenceId, sha256: d.sha256, mimeType: d.mimeType, sizeBytes: d.sizeBytes, purpose: d.purpose, readUrl: url, expiresInSec: 600 });
  }));

  return r;
}
