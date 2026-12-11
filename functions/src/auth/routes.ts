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

/** Fields a wallet puts into a Sign-In-With-Solana message for an address-less challenge. */
export function siwsFields(nonce: string, issuedAt: Date, expiresAt: Date) {
  return {
    domain: env.authDomain,
    uri: `https://${env.authDomain}`,
    statement: "Sign in to Chebler. This proves you own this wallet and moves no funds.",
    version: "1",
    chainId: `solana:${env.cluster}`,
    nonce,
    issuedAt: issuedAt.toISOString(),
    expirationTime: expiresAt.toISOString(),
  };
}

/**
 * Checks a wallet-built Sign-In-With-Solana message: it must be for our domain, name the
 * signing address and carry our nonce (and our cluster when the wallet states one). The
 * signature over these exact bytes is checked separately.
 */
export function siwsMessageOk(text: string, address: string, nonce: string): boolean {
  const lines = text.split("\n");
  if (lines[0] !== `${env.authDomain} wants you to sign in with your Solana account:`) return false;
  if (lines[1] !== address) return false;
  const field = (k: string) => lines.filter((l) => l.startsWith(`${k}: `)).map((l) => l.slice(k.length + 2));
  const nonces = field("Nonce");
  if (nonces.length !== 1 || nonces[0] !== nonce) return false;
  const chains = field("Chain ID");
  if (chains.length > 1 || (chains.length === 1 && chains[0] !== `solana:${env.cluster}` && chains[0] !== env.cluster)) return false;
  return true;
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
    const { address } = parse(z.object({ address: zAddress.optional() }), req.body ?? {});
    const nonce = bs58.encode(randomBytes(16));
    const issuedAt = new Date(deps.now());
    const expiresAt = new Date(issuedAt.getTime() + NONCE_TTL_MS);
    if (!address) {
      // Sign-In-With-Solana: the wallet signs while approving the connection, so the app does not
      // know the address yet. The wallet builds the message; /verify checks it names this nonce.
      await deps.db.collection("authNonces").doc(nonce).create({ address: null, siws: true, message: null, expiresAt, used: false, createdAt: issuedAt });
      res.json({ nonce, siws: siwsFields(nonce, issuedAt, expiresAt), cluster: env.cluster, expiresAt: expiresAt.toISOString() });
      return;
    }
    const message = challengeMessage(address, nonce, issuedAt, expiresAt);
    await deps.db.collection("authNonces").doc(nonce).create({ address, message, expiresAt, used: false, createdAt: issuedAt });
    res.json({ nonce, message, domain: env.authDomain, cluster: env.cluster, expiresAt: expiresAt.toISOString() });
  }));

  r.post("/verify", wrap(async (req, res) => {
    const body = parse(z.object({
      address: zAddress,
      nonce: z.string().min(16).max(32),
      signature: z.string().min(64).max(100),
      // Base64 of the exact bytes the wallet signed, for Sign-In-With-Solana challenges only.
      signedMessage: z.string().min(1).max(4096).optional(),
    }), req.body);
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
    let signed: Uint8Array;
    if (d.siws) {
      if (!body.signedMessage) throw new ApiError(400, "signed_message_required", "Send the message the wallet signed");
      signed = Buffer.from(body.signedMessage, "base64");
      if (!siwsMessageOk(Buffer.from(signed).toString("utf8"), body.address, body.nonce)) {
        throw new ApiError(401, "invalid_message", "Signed message is not this sign-in request");
      }
    } else {
      if (body.signedMessage) throw new ApiError(400, "unexpected_signed_message", "This challenge has a fixed message");
      if (d.address !== body.address) throw new ApiError(401, "address_mismatch", "Challenge was issued for another address");
      signed = Buffer.from(d.message as string, "utf8");
    }
    const ok = nacl.sign.detached.verify(signed, sig, new PublicKey(body.address).toBytes());
    if (!ok) throw new ApiError(401, "invalid_signature", "Signature does not match the challenge");
    const token = await deps.auth.createCustomToken(body.address, { wallet: body.address, cluster: env.cluster });
    res.json({ token, uid: body.address });
  }));

  return r;
}
