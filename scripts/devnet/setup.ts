// Idempotent devnet setup: config account, standard SPL test mints, allowlist.
// Usage: ADMIN_KEYPAIR=<path> npm run setup:devnet [-- --new-mints]
import { readFileSync, writeFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { join } from "node:path";
import { Keypair, PublicKey } from "@solana/web3.js";
import { createMint } from "@solana/spl-token";
import { BorshAccountsCoder, Idl, Program } from "@anchor-lang/core";
import { admin, cfg, CONFIG_PATH, connection, explorerTx, REPO, role, send } from "./common";
import { verifyMappings } from "./verify-mappings";

const idl = JSON.parse(readFileSync(join(REPO, "idl/chebler.json"), "utf8")) as Idl;

(async () => {
  const a = admin();
  const c = cfg();
  const programId = new PublicKey(c.programId);
  const program = new Program(idl, { connection } as any);
  const [config] = PublicKey.findProgramAddressSync([Buffer.from("chebler-config-v1"), a.publicKey.toBuffer()], programId);

  if (!(await connection.getAccountInfo(config))) {
    const ix = await program.methods.initConfig().accountsStrict({ admin: a.publicKey, config, systemProgram: new PublicKey("11111111111111111111111111111111") }).instruction();
    console.log("init_config", explorerTx(await send([ix], a)));
  } else console.log("config exists", config.toBase58());

  // The mint authority is a local operator key in CHEBLER_KEYS_DIR. It is never
  // shipped; it only feeds the operator faucet (npm run faucet).
  const mintAuthority = role("mint-authority");
  const fresh = process.argv.includes("--new-mints");
  for (const m of c.mints) {
    if (m.devnetMint && !fresh) continue;
    const mint = await createMint(connection, a, mintAuthority.publicKey, null, m.decimals, Keypair.generate(), { commitment: "confirmed" });
    m.devnetMint = mint.toBase58();
    console.log(`created ${m.symbol} mint ${m.devnetMint} (decimals ${m.decimals}, no freeze authority)`);
  }

  const coder = new BorshAccountsCoder(idl);
  const decoded = coder.decode("Config", (await connection.getAccountInfo(config))!.data) as any;
  const listed = new Set([...(decoded.stable_mints ?? decoded.stableMints), ...(decoded.project_mints ?? decoded.projectMints)].map((e: any) => e.mint.toBase58()));
  for (const m of c.mints) {
    if (listed.has(m.devnetMint)) continue;
    const ix = await program.methods.addMint(m.role === "stable").accountsStrict({ admin: a.publicKey, config, mint: new PublicKey(m.devnetMint) }).instruction();
    console.log(`add_mint ${m.symbol}`, explorerTx(await send([ix], a)));
  }

  c.configAddress = config.toBase58();
  c.configVersion = new Date().toISOString().slice(0, 10) + ".1";
  writeFileSync(CONFIG_PATH, JSON.stringify(c, null, 2) + "\n");
  execFileSync(process.execPath, [join(REPO, "scripts/sync-config.mjs")], { stdio: "inherit" });
  await verifyMappings();
})().catch((e) => { console.error(e); process.exit(1); });
