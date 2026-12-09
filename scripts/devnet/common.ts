// Shared helpers for devnet setup, seeding and scenario replays.
// Keys live OUTSIDE the repository (CHEBLER_KEYS_DIR, default ~/.config/chebler-devnet).
// Nothing here is shipped in the APK or the Functions bundle.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { homedir } from "node:os";
import { join, resolve, sep } from "node:path";
import { createHash, randomBytes } from "node:crypto";
import {
  Connection, Keypair, LAMPORTS_PER_SOL, PublicKey, SystemProgram, Transaction, TransactionInstruction, sendAndConfirmTransaction,
} from "@solana/web3.js";

export const REPO = resolve(__dirname, "../..");
export const CONFIG_PATH = join(REPO, "config/devnet.json");
export const cfg = () => JSON.parse(readFileSync(CONFIG_PATH, "utf8"));
export const connection = new Connection(process.env.SOLANA_RPC_URL ?? cfg().rpcUrl, "confirmed");

export const KEYS_DIR = resolve(process.env.CHEBLER_KEYS_DIR ?? join(homedir(), ".config", "chebler-devnet"));
if ((KEYS_DIR + sep).startsWith(REPO + sep)) throw new Error("CHEBLER_KEYS_DIR must be outside the repository");

export function readKeypair(path: string): Keypair {
  return Keypair.fromSecretKey(Uint8Array.from(JSON.parse(readFileSync(path, "utf8"))));
}

/** Local demo key, created on first use with owner-only permissions. Never committed. */
export function role(name: string): Keypair {
  mkdirSync(KEYS_DIR, { recursive: true, mode: 0o700 });
  const p = join(KEYS_DIR, `${name}.json`);
  if (!existsSync(p)) writeFileSync(p, JSON.stringify([...Keypair.generate().secretKey]), { mode: 0o600 });
  return readKeypair(p);
}

export function admin(): Keypair {
  const p = process.env.ADMIN_KEYPAIR;
  if (!p) throw new Error("Set ADMIN_KEYPAIR to the config admin keypair path (see README: Devnet setup)");
  const k = readKeypair(p);
  if (k.publicKey.toBase58() !== cfg().configAdmin) throw new Error(`ADMIN_KEYPAIR is ${k.publicKey.toBase58()}, config expects ${cfg().configAdmin}`);
  return k;
}

export async function send(ixs: TransactionInstruction[], payer: Keypair, extra: Keypair[] = []): Promise<string> {
  const tx = new Transaction().add(...ixs);
  for (let attempt = 1; ; attempt++) {
    try {
      return await sendAndConfirmTransaction(connection, tx, [payer, ...extra], { commitment: "confirmed" });
    } catch (e: any) {
      const msg = String(e?.message ?? e);
      // Retry only transport-level expiry; program errors are final.
      if (attempt < 4 && /block height exceeded|blockhash not found|timed out|429/i.test(msg)) { await sleep(1500 * attempt); continue; }
      throw e;
    }
  }
}

/** Top up a demo wallet with devnet SOL from the admin (the public faucet is rate-limited). */
export async function ensureSol(from: Keypair, to: PublicKey, minSol = 0.05, topUpSol = 0.15) {
  const bal = await connection.getBalance(to, "confirmed");
  if (bal >= minSol * LAMPORTS_PER_SOL) return;
  await send([SystemProgram.transfer({ fromPubkey: from.publicKey, toPubkey: to, lamports: Math.round(topUpSol * LAMPORTS_PER_SOL) })], from);
}

export const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
export const explorerTx = (sig: string) => `${cfg().explorerBase}/tx/${sig}?cluster=devnet`;
export const explorerAddr = (a: string) => `${cfg().explorerBase}/address/${a}?cluster=devnet`;
export const randomOfferId = () => randomBytes(16).toString("hex");
export const sha256Hex = (b: Buffer | string) => createHash("sha256").update(b).digest("hex");

/** Chain time (UTC seconds) from the latest confirmed block; scenarios never trust the local clock. */
export async function chainTime(): Promise<number> {
  const slot = await connection.getSlot("confirmed");
  const t = await connection.getBlockTime(slot);
  if (t == null) throw new Error("block time unavailable");
  return t;
}

export async function waitForChainTime(target: number, label: string) {
  for (;;) {
    const now = await chainTime();
    if (now >= target) return now;
    process.stdout.write(`  waiting for ${label}: ${target - now}s of chain time\r`);
    await sleep(Math.min(10_000, Math.max(2_000, (target - now) * 500)));
  }
}

export function arg(name: string, fallback?: string): string | undefined {
  const i = process.argv.indexOf(`--${name}`);
  return i >= 0 ? process.argv[i + 1] : fallback;
}
