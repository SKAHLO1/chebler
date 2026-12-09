// Creates (or reuses) the independent demo role wallets in CHEBLER_KEYS_DIR,
// tops them up with a little devnet SOL from the admin and mints test assets
// to the sponsor. Prints public addresses only.
// Usage: ADMIN_KEYPAIR=<path> npm run seed
import { admin, connection, ensureSol, explorerAddr, role } from "./common";
import { faucet } from "./faucet";

(async () => {
  const op = admin();
  await ensureSol(op, role("mint-authority").publicKey, 0.05, 0.3);
  for (const name of ["sponsor", "contributor", "reviewer", "anyone"]) {
    const k = role(name);
    await ensureSol(op, k.publicKey);
    if (name === "sponsor") await faucet(k.publicKey, 20_000, 1_500);
    const sol = (await connection.getBalance(k.publicKey)) / 1e9;
    console.log(`${name.padEnd(12)} ${k.publicKey.toBase58()}  ${sol.toFixed(3)} SOL  ${explorerAddr(k.publicKey.toBase58())}`);
  }
})().catch((e) => { console.error(e.message ?? e); process.exit(1); });
