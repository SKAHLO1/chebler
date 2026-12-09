// Operator-run controlled distribution of devnet TEST tokens (no monetary value).
// Usage: npm run faucet -- <wallet> [--project 20000] [--stable 1500]
// The mint authority stays in CHEBLER_KEYS_DIR on the operator's machine.
import { PublicKey } from "@solana/web3.js";
import { createAssociatedTokenAccountIdempotentInstruction, createMintToCheckedInstruction, getAssociatedTokenAddressSync } from "@solana/spl-token";
import { arg, cfg, explorerTx, role, send } from "./common";

const MAX_PER_REQUEST = { project: 100_000, stable: 10_000 }; // whole tokens

export async function faucet(to: PublicKey, projectWhole: number, stableWhole: number): Promise<string> {
  const c = cfg();
  const auth = role("mint-authority");
  const ixs = [];
  for (const m of c.mints) {
    const whole = m.role === "project" ? projectWhole : stableWhole;
    if (!Number.isInteger(whole) || whole < 0 || whole > MAX_PER_REQUEST[m.role as "project" | "stable"]) throw new Error(`bad ${m.role} amount`);
    if (whole === 0) continue;
    const mint = new PublicKey(m.devnetMint);
    const ata = getAssociatedTokenAddressSync(mint, to, true);
    ixs.push(createAssociatedTokenAccountIdempotentInstruction(auth.publicKey, ata, to, mint));
    ixs.push(createMintToCheckedInstruction(mint, ata, auth.publicKey, BigInt(whole) * 10n ** BigInt(m.decimals), m.decimals));
  }
  return send(ixs, auth);
}

if (require.main === module) {
  (async () => {
    const to = new PublicKey(process.argv[2]);
    const { ensureSol, admin } = await import("./common");
    // The mint authority pays ATA rent; top it up from the admin when low.
    await ensureSol(admin(), role("mint-authority").publicKey, 0.05, 0.3);
    const sig = await faucet(to, Number(arg("project", "20000")), Number(arg("stable", "1500")));
    console.log("minted test assets:", explorerTx(sig));
  })().catch((e) => { console.error(e.message ?? e); process.exit(1); });
}
