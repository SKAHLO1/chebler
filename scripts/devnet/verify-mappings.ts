// Verifies config/devnet.json against chain: each devnet mint is a classic SPL
// mint with the configured decimals and no freeze authority, and is allowlisted
// in the program's Config account under the right role.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { PublicKey } from "@solana/web3.js";
import { getMint, TOKEN_PROGRAM_ID } from "@solana/spl-token";
import { BorshAccountsCoder, Idl } from "@anchor-lang/core";
import { cfg, connection, REPO } from "./common";

export async function verifyMappings(): Promise<void> {
  const c = cfg();
  const coder = new BorshAccountsCoder(JSON.parse(readFileSync(join(REPO, "idl/chebler.json"), "utf8")) as Idl);
  const configInfo = await connection.getAccountInfo(new PublicKey(c.configAddress));
  if (!configInfo || configInfo.owner.toBase58() !== c.programId) throw new Error("Config account missing or not owned by the program");
  const conf = coder.decode("Config", configInfo.data) as any;
  const problems: string[] = [];
  for (const m of c.mints) {
    const key = new PublicKey(m.devnetMint);
    const info = await connection.getAccountInfo(key);
    if (!info?.owner.equals(TOKEN_PROGRAM_ID)) { problems.push(`${m.symbol}: not a classic SPL token mint`); continue; }
    const mint = await getMint(connection, key);
    if (mint.decimals !== m.decimals) problems.push(`${m.symbol}: decimals ${mint.decimals} != configured ${m.decimals}`);
    if (m.mainnetReference.decimals !== m.decimals) problems.push(`${m.symbol}: reference decimals differ`);
    if (mint.freezeAuthority) problems.push(`${m.symbol}: has a freeze authority`);
    const list = m.role === "stable" ? (conf.stable_mints ?? conf.stableMints) : (conf.project_mints ?? conf.projectMints);
    if (!list.some((e: any) => e.mint.equals(key) && e.decimals === m.decimals)) problems.push(`${m.symbol}: not allowlisted as ${m.role}`);
    console.log(`✓ ${m.symbol} ${m.devnetMint} → ${m.mainnetReference.symbol} ${m.mainnetReference.mint} (decimals ${mint.decimals})`);
  }
  if (problems.length) throw new Error("Mapping check failed:\n" + problems.join("\n"));
  console.log("mappings verified against decoded mint and config accounts");
}

if (require.main === module) verifyMappings().catch((e) => { console.error(e.message); process.exit(1); });
