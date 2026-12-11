import { Router } from "express";
import bs58 from "bs58";
import { Keypair, PublicKey, Transaction } from "@solana/web3.js";
import { createAssociatedTokenAccountIdempotentInstruction, createTransferCheckedInstruction, getAssociatedTokenAddressSync } from "@solana/spl-token";
import type { Deps } from "../deps";
import { env, explorerTx, type MintMapping } from "../config";
import { ApiError, requireWallet, walletOf, wrap } from "../http";

/**
 * Self-service distribution of devnet TEST tokens (no monetary value).
 *
 * Tokens come from a dedicated faucet wallet that holds a pre-minted supply. It is
 * not a mint authority and never acts as a sponsor, contributor or reviewer, so a
 * leaked key exposes only its remaining test-token balance.
 */
export interface FaucetConfig {
  signer: Keypair;
  /** Whole tokens per claim, by mint role. */
  amounts: { project: bigint; stable: bigint };
  cooldownMs: number;
  /** Claims allowed across all wallets per rolling hour. */
  hourlyCap: number;
}

export const SOL_FAUCET_URL = "https://faucet.solana.com";
const DAY_MS = 24 * 60 * 60 * 1000;

/** FAUCET_SECRET_KEY is a base58 secret key or a JSON byte array; unset disables the faucet. */
export function faucetFromEnv(e: NodeJS.ProcessEnv = process.env): FaucetConfig | undefined {
  const raw = e.FAUCET_SECRET_KEY?.trim();
  if (!raw) return undefined;
  let bytes: Uint8Array;
  try {
    bytes = raw.startsWith("[") ? Uint8Array.from(JSON.parse(raw) as number[]) : bs58.decode(raw);
  } catch {
    throw new Error("FAUCET_SECRET_KEY is not a base58 secret key or a JSON byte array");
  }
  if (bytes.length !== 64) throw new Error("FAUCET_SECRET_KEY must be a 64-byte secret key");
  const whole = (name: string, fallback: bigint, max: bigint) => {
    const v = e[name]?.trim();
    if (!v) return fallback;
    if (!/^[0-9]{1,12}$/.test(v) || BigInt(v) > max) throw new Error(`${name} must be a whole number up to ${max}`);
    return BigInt(v);
  };
  return {
    signer: Keypair.fromSecretKey(bytes),
    amounts: { project: whole("FAUCET_PROJECT_AMOUNT", 20_000n, 100_000n), stable: whole("FAUCET_STABLE_AMOUNT", 1_500n, 10_000n) },
    cooldownMs: DAY_MS,
    hourlyCap: Number(whole("FAUCET_HOURLY_CAP", 60n, 10_000n)),
  };
}

function mintsWithAmounts(f: FaucetConfig): { m: MintMapping; base: bigint }[] {
  return env.mints
    .filter((m) => m.devnetMint)
    .map((m) => ({ m, base: f.amounts[m.role] * 10n ** BigInt(m.decimals) }))
    .filter((x) => x.base > 0n);
}

function describe(f: FaucetConfig) {
  return mintsWithAmounts(f).map(({ m, base }) => ({ mint: m.devnetMint, symbol: m.symbol, decimals: m.decimals, amount: base.toString() }));
}

export function faucetRouter(deps: Deps) {
  const r = Router();
  r.use(requireWallet(deps));

  /** What a claim gives and when this wallet can next claim. */
  r.get("/", wrap(async (req, res) => {
    const f = deps.faucet;
    if (!f) {
      res.json({ available: false, reason: "not_configured", amounts: [], nextAt: null, solFaucetUrl: SOL_FAUCET_URL });
      return;
    }
    const last = (await deps.db.collection("faucetClaims").doc(walletOf(req)).get()).data()?.lastAt as { toMillis(): number } | undefined;
    const next = last ? last.toMillis() + f.cooldownMs : 0;
    res.json({ available: next <= deps.now(), amounts: describe(f), nextAt: next > deps.now() ? new Date(next).toISOString() : null, solFaucetUrl: SOL_FAUCET_URL });
  }));

  /** Send the fixed test-token amounts to the signed-in wallet, at most once per cooldown. */
  r.post("/", wrap(async (req, res) => {
    const f = deps.faucet;
    if (!f) throw new ApiError(503, "faucet_unavailable", "The test-token faucet is not configured on this server");
    const who = walletOf(req);
    const to = new PublicKey(who);
    const now = deps.now();
    const claimRef = deps.db.collection("faucetClaims").doc(who);
    const hourRef = deps.db.collection("faucetStats").doc(`hour-${Math.floor(now / 3_600_000)}`);

    // Reserve the claim first, so parallel requests from one wallet cannot both send.
    const previous = await deps.db.runTransaction(async (tx) => {
      const [claim, hour] = await Promise.all([tx.get(claimRef), tx.get(hourRef)]);
      const last = claim.data()?.lastAt as { toMillis(): number } | undefined;
      if (last && now - last.toMillis() < f.cooldownMs) {
        const nextAt = new Date(last.toMillis() + f.cooldownMs).toISOString();
        throw new ApiError(429, "faucet_cooldown", `This wallet already received test tokens. Try again after ${nextAt}.`, { nextAt });
      }
      const count = (hour.data()?.count as number | undefined) ?? 0;
      if (count >= f.hourlyCap) throw new ApiError(429, "faucet_busy", "The faucet has reached its hourly limit. Try again later.");
      tx.set(hourRef, { count: count + 1, expiresAt: new Date(now + 2 * 3_600_000) });
      tx.set(claimRef, { lastAt: new Date(now), status: "sending" });
      return claim.exists ? claim.data() : null;
    });
    const release = async () => {
      if (previous) await claimRef.set(previous);
      else await claimRef.delete();
    };

    try {
      const from = f.signer.publicKey;
      const items = mintsWithAmounts(f);
      const ixs = [];
      for (const { m, base } of items) {
        const mint = new PublicKey(m.devnetMint);
        const source = getAssociatedTokenAddressSync(mint, from);
        const balance = await deps.connection.getTokenAccountBalance(source).catch(() => null);
        if (!balance || BigInt(balance.value.amount) < base) {
          throw new ApiError(503, "faucet_empty", `The faucet is out of ${m.symbol}. Please tell the maintainers.`);
        }
        const dest = getAssociatedTokenAddressSync(mint, to, true);
        ixs.push(createAssociatedTokenAccountIdempotentInstruction(from, dest, to, mint));
        ixs.push(createTransferCheckedInstruction(source, mint, dest, from, base, m.decimals));
      }
      const { blockhash, lastValidBlockHeight } = await deps.connection.getLatestBlockhash("confirmed");
      const tx = new Transaction({ feePayer: from, blockhash, lastValidBlockHeight }).add(...ixs);
      tx.sign(f.signer);
      const signature = await deps.connection.sendRawTransaction(tx.serialize(), { preflightCommitment: "confirmed" });
      const result = await deps.connection.confirmTransaction({ signature, blockhash, lastValidBlockHeight }, "confirmed");
      if (result.value.err) throw new ApiError(502, "faucet_failed", "The faucet transfer failed on chain. Try again.");
      await claimRef.set({ lastAt: new Date(now), status: "sent", signature });
      res.json({
        signature,
        explorer: explorerTx(signature),
        amounts: items.map(({ m, base }) => ({ mint: m.devnetMint, symbol: m.symbol, decimals: m.decimals, amount: base.toString() })),
        nextAt: new Date(now + f.cooldownMs).toISOString(),
      });
    } catch (e) {
      await release().catch(() => undefined);
      if (e instanceof ApiError) throw e;
      throw new ApiError(502, "faucet_failed", "The faucet could not send test tokens right now. Try again in a minute.");
    }
  }));
  return r;
}
