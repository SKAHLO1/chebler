import { Router } from "express";
import { randomBytes } from "node:crypto";
import { z } from "zod";
import bs58 from "bs58";
import nacl from "tweetnacl";
import { PublicKey } from "@solana/web3.js";
import type { Deps } from "../deps";
import { env } from "../config";
import { ApiError, parse, wrap, zAddress } from "../http";

export const NONCE_TTL_MS = 5 * 60 * 1000;

/** Message format is fixed in spec/canonical-encoding.md and mirrored by the app. */
export function challengeMessage(address: string, nonce: string, issuedAt: Date, expiresAt: Date): string {
  return [
    `${env.authDomain} wants you to sign in with your Solana account:`,
    address,
    "",
    `Cluster: ${env.cluster}`,
    `Nonce: ${nonce}`,
    `Issued At: ${issuedAt.toISOString()}`,
    `Expiration Time: ${expiresAt.toISOString()}`,
  ].join("\n");
}

function decodeSignature(s: string): Uint8Array {
  try {
    const b = bs58.decode(s);
    if (b.length === 64) return b;
  } catch {
    /* fall through to base64 */
  }
  const b = Buffer.from(s, "base64");
  if (b.length !== 64) throw new ApiError(400, "invalid_signature", "Signature must be 64 bytes (base58 or base64)");
  return b;
}

export function authRouter(deps: Deps): Router {
  const r = Router();

  r.post("/challenge", wrap(async (req, res) => {
    const { address } = parse(z.object({ address: zAddress }), req.body);
    const nonce = bs58.encode(randomBytes(16));
    const issuedAt = new Date(deps.now());
    const expiresAt = new Date(issuedAt.getTime() + NONCE_TTL_MS);
    const message = challengeMessage(address, nonce, issuedAt, expiresAt);
    await deps.db.collection("authNonces").doc(nonce).create({ address, message, expiresAt, used: false, createdAt: issuedAt });
    res.json({ nonce, message, domain: env.authDomain, cluster: env.cluster, expiresAt: expiresAt.toISOString() });
  }));

  r.post("/verify", wrap(async (req, res) => {
    const body = parse(z.object({ address: zAddress, nonce: z.string().min(16).max(32), signature: z.string().min(64).max(100) }), req.body);
    const sig = decodeSignature(body.signature);
    const ref = deps.db.collection("authNonces").doc(body.nonce);
    // Atomically consume the nonce. It is spent by the first verify attempt,
    // successful or not, so a captured nonce cannot be retried.
    // The callback never throws after the update, so the consume always commits.
    const d = await deps.db
      .runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        if (!snap.exists || snap.data()!.used) return null;
        tx.update(ref, { used: true, usedAt: new Date(deps.now()) });
        return snap.data()!;
      })
      .catch(() => {
        throw new ApiError(409, "nonce_conflict", "Challenge was consumed concurrently");
      });
    if (!d) throw new ApiError(401, "invalid_nonce", "Unknown or already used nonce");
    const exp = d.expiresAt.toDate ? d.expiresAt.toDate() : new Date(d.expiresAt);
    if (exp.getTime() <= deps.now()) throw new ApiError(401, "expired_nonce", "Challenge expired; request a new one");
    if (d.address !== body.address) throw new ApiError(401, "address_mismatch", "Challenge was issued for another address");
    const message = d.message as string;
    const ok = nacl.sign.detached.verify(Buffer.from(message, "utf8"), sig, new PublicKey(body.address).toBytes());
    if (!ok) throw new ApiError(401, "invalid_signature", "Signature does not match the challenge");
    const token = await deps.auth.createCustomToken(body.address, { wallet: body.address, cluster: env.cluster });
    res.json({ token, uid: body.address });
  }));

  return r;
}
