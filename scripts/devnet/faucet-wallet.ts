// Creates and refills the API's self-service faucet wallet with devnet TEST tokens.
// Usage: npm run faucet:wallet -- [--project 10000000] [--stable 1000000] [--sol 1]
//
// The faucet wallet only holds a pre-minted supply: it is not a mint authority and
// never acts as a sponsor, contributor or reviewer. Its secret key is written to
// <CHEBLER_KEYS_DIR>/faucet.b58 for the API's FAUCET_SECRET_KEY setting, and is
// never printed. Safe to rerun: it tops balances up to the targets.
import { writeFileSync } from "node:fs";
import { join } from "node:path";
import bs58 from "bs58";
import { LAMPORTS_PER_SOL, PublicKey, SystemProgram } from "@solana/web3.js";
import { createAssociatedTokenAccountIdempotentInstruction, createMintToCheckedInstruction, getAssociatedTokenAddressSync } from "@solana/spl-token";
import { KEYS_DIR, arg, cfg, connection, explorerAddr, explorerTx, role, send } from "./common";

const MAX_TARGET = { project: 100_000_000n, stable: 10_000_000n }; // whole tokens

async function tokenBalance(ata: PublicKey): Promise<bigint> {
  const b = await connection.getTokenAccountBalance(ata).catch(() => null);
  return b ? BigInt(b.value.amount) : 0n;
}

async function main() {
  const c = cfg();
  const faucet = role("faucet");
  const auth = role("mint-authority");
  const target = { project: BigInt(arg("project", "10000000")!), stable: BigInt(arg("stable", "1000000")!) };
  for (const k of ["project", "stable"] as const) if (target[k] < 0n || target[k] > MAX_TARGET[k]) throw new Error(`--${k} must be 0 to ${MAX_TARGET[k]}`);
  const solTarget = Number(arg("sol", "1"));
  if (!(solTarget >= 0 && solTarget <= 5)) throw new Error("--sol must be 0 to 5");

  // Fee SOL: each claim pays a fee and, for new wallets, rent for two token accounts (about 0.0041 SOL).
  const lamports = await connection.getBalance(faucet.publicKey);
  const wanted = Math.round(solTarget * LAMPORTS_PER_SOL);
  if (lamports < wanted) {
    const funder = process.env.ADMIN_KEYPAIR ? (await import("./common")).admin() : null;
    if (funder) {
      const sig = await send([SystemProgram.transfer({ fromPubkey: funder.publicKey, toPubkey: faucet.publicKey, lamports: wanted - lamports })], funder);
      console.log(`topped up fee SOL: ${explorerTx(sig)}`);
    } else {
      console.log(`faucet has ${(lamports / LAMPORTS_PER_SOL).toFixed(3)} SOL; send it about ${solTarget} devnet SOL (https://faucet.solana.com), or set ADMIN_KEYPAIR and rerun`);
    }
  }

  // Test tokens: mint up to the target balance. The mint authority pays account rent.
  const ixs = [];
  for (const m of c.mints) {
    if (!m.devnetMint) continue;
    const mint = new PublicKey(m.devnetMint);
    const ata = getAssociatedTokenAddressSync(mint, faucet.publicKey);
    const want = target[m.role as "project" | "stable"] * 10n ** BigInt(m.decimals);
    const have = await tokenBalance(ata);
    console.log(`${m.symbol}: ${have / 10n ** BigInt(m.decimals)} of ${want / 10n ** BigInt(m.decimals)}`);
    if (have >= want) continue;
    ixs.push(createAssociatedTokenAccountIdempotentInstruction(auth.publicKey, ata, faucet.publicKey, mint));
    ixs.push(createMintToCheckedInstruction(mint, ata, auth.publicKey, want - have, m.decimals));
  }
  if (ixs.length) console.log(`minted test tokens to the faucet: ${explorerTx(await send(ixs, auth))}`);

  const keyFile = join(KEYS_DIR, "faucet.b58");
  writeFileSync(keyFile, bs58.encode(faucet.secretKey), { mode: 0o600 });
  console.log(`faucet wallet: ${explorerAddr(faucet.publicKey.toBase58())}`);
  console.log(`secret key for the API's FAUCET_SECRET_KEY setting: ${keyFile}`);
}

main().catch((e) => {
  console.error(e.message ?? e);
  process.exit(1);
});
