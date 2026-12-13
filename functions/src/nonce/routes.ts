import { createHash } from "node:crypto";
import { Router } from "express";
import { NONCE_ACCOUNT_LENGTH, NonceAccount, PublicKey, SystemProgram, Transaction, type Connection } from "@solana/web3.js";
import type { Deps } from "../deps";
import { ApiError, requireWallet, walletOf, wrap } from "../http";

/**
 * One durable-nonce account per wallet, so a slow wallet app cannot make a transaction expire.
 *
 * The faucet wallet pays the rent and nothing else: the user's wallet is the only nonce authority, so
 * this server can neither use nor advance it. The address is derived from the faucet wallet and the
 * user's address, which makes a repeated request find the existing account instead of paying again.
 */
export function nonceSeed(wallet: string): string {
  return "n1" + createHash("sha256").update(wallet).digest("hex").slice(0, 30);
}

export async function nonceAddress(payer: PublicKey, wallet: string): Promise<PublicKey> {
  return PublicKey.createWithSeed(payer, nonceSeed(wallet), SystemProgram.programId);
}

/** True when an initialized nonce account exists; throws if the address is held by anything else. */
async function exists(connection: Connection, address: PublicKey, authority: PublicKey): Promise<boolean> {
  const acc = await connection.getAccountInfo(address, "confirmed");
  if (!acc) return false;
  // The user is the authority, so they may have reassigned it; then it is no longer usable here.
  if (!acc.owner.equals(SystemProgram.programId) || acc.data.length !== NONCE_ACCOUNT_LENGTH || !NonceAccount.fromAccountData(acc.data).authorizedPubkey.equals(authority)) {
    throw new ApiError(409, "nonce_unusable", "This wallet's nonce account is not usable");
  }
  return true;
}

export function nonceRouter(deps: Deps) {
  const r = Router();
  r.use(requireWallet(deps));

  r.post("/", wrap(async (req, res) => {
    const f = deps.faucet;
    if (!f) throw new ApiError(503, "nonce_unavailable", "This server cannot set up nonce accounts");
    const who = walletOf(req);
    const authority = new PublicKey(who);
    const payer = f.signer.publicKey;
    const address = await nonceAddress(payer, who);
    if (await exists(deps.connection, address, authority)) {
      res.json({ address: address.toBase58(), created: false });
      return;
    }

    // Each account costs the faucet rent, so count creations against an hourly cap.
    const hour = Math.floor(deps.now() / 3_600_000);
    const hourRef = deps.db.collection("faucetStats").doc(`nonce-${hour}`);
    await deps.db.runTransaction(async (tx) => {
      const count = ((await tx.get(hourRef)).data()?.count as number | undefined) ?? 0;
      if (count >= f.hourlyCap) throw new ApiError(429, "nonce_busy", "Nonce accounts have reached their hourly limit. Try again later.");
      tx.set(hourRef, { count: count + 1, expiresAt: new Date((hour + 2) * 3_600_000) });
    });

    try {
      const lamports = await deps.connection.getMinimumBalanceForRentExemption(NONCE_ACCOUNT_LENGTH);
      const { blockhash, lastValidBlockHeight } = await deps.connection.getLatestBlockhash("confirmed");
      const tx = new Transaction({ feePayer: payer, blockhash, lastValidBlockHeight }).add(
        SystemProgram.createNonceAccount({ fromPubkey: payer, noncePubkey: address, basePubkey: payer, seed: nonceSeed(who), authorizedPubkey: authority, lamports }),
      );
      tx.sign(f.signer);
      const signature = await deps.connection.sendRawTransaction(tx.serialize(), { preflightCommitment: "confirmed" });
      const result = await deps.connection.confirmTransaction({ signature, blockhash, lastValidBlockHeight }, "confirmed");
      if (result.value.err) throw new Error("creation failed on chain");
      res.json({ address: address.toBase58(), created: true, signature });
    } catch (e) {
      // A parallel request may have created it first.
      if (await exists(deps.connection, address, authority).catch(() => false)) {
        res.json({ address: address.toBase58(), created: false });
        return;
      }
      console.warn("nonce account creation failed", e instanceof Error ? e.message : e);
      throw new ApiError(502, "nonce_failed", "The nonce account could not be created right now");
    }
  }));
  return r;
}
