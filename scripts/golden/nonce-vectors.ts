// Generates spec/golden/nonce_v1.json: a nonce transaction built by @solana/web3.js that the Android verifier must accept.
//   npx tsx golden/nonce-vectors.ts
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { ComputeBudgetProgram, NONCE_ACCOUNT_LENGTH, PublicKey, SystemProgram, Transaction } from "@solana/web3.js";

const dir = join(__dirname, "../../spec/golden");
const vec = JSON.parse(readFileSync(join(dir, "tx_v1.json"), "utf8")).transactions.claim_stable;
const actor = new PublicKey(vec.actor);
const ix = Transaction.from(Buffer.from(vec.wire, "hex")).instructions[0];
const account = new PublicKey(Buffer.alloc(32, 21));
const nonce = new PublicKey(Buffer.alloc(32, 22)).toBase58();
const tx = new Transaction({ feePayer: actor, nonceInfo: { nonce, nonceInstruction: SystemProgram.nonceAdvance({ noncePubkey: account, authorizedPubkey: actor }) } } as never)
  .add(ComputeBudgetProgram.setComputeUnitLimit({ units: 400_000 }), ComputeBudgetProgram.setComputeUnitPrice({ microLamports: 1 }), ix);
const data = Buffer.alloc(NONCE_ACCOUNT_LENGTH);
data.writeUInt32LE(1, 0);
data.writeUInt32LE(1, 4);
actor.toBuffer().copy(data, 8);
new PublicKey(nonce).toBuffer().copy(data, 40);
data.writeBigUInt64LE(5000n, 72);
writeFileSync(join(dir, "nonce_v1.json"), JSON.stringify({
  action: "claim_stable", actor: vec.actor, account: account.toBase58(), nonce, accountData: data.toString("hex"),
  wire: tx.serialize({ requireAllSignatures: false, verifySignatures: false }).toString("hex"),
}, null, 2) + "\n");
