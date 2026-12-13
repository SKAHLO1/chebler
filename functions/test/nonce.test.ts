import { describe, expect, it } from "vitest";
import express from "express";
import request from "supertest";
import { Keypair, SystemInstruction, SystemProgram, Transaction } from "@solana/web3.js";
import { errorHandler } from "../src/http";
import { nonceAddress, nonceRouter } from "../src/nonce/routes";
import { fakeDeps } from "./fakes";

const payer = Keypair.generate();
const user = Keypair.generate().publicKey;

function nonceData(authority = user) {
  const d = Buffer.alloc(80);
  d.writeUInt32LE(1, 0);
  d.writeUInt32LE(1, 4);
  authority.toBuffer().copy(d, 8);
  return d;
}

function setup(opts: { faucet?: boolean; cap?: number; existing?: Buffer } = {}) {
  let account = opts.existing;
  const sent: Transaction[] = [];
  const docs = new Map<string, unknown>();
  const deps = fakeDeps({
    auth: { verifyIdToken: async (t: string) => { if (t !== "good") throw new Error("bad"); return { uid: user.toBase58(), wallet: user.toBase58() }; } } as never,
    db: {
      collection: (c: string) => ({ doc: (d: string) => `${c}/${d}` }),
      runTransaction: async (f: (tx: unknown) => unknown) => f({ get: async (r: string) => ({ data: () => docs.get(r) }), set: (r: string, v: unknown) => docs.set(r, v) }),
    } as never,
    connection: {
      getAccountInfo: async () => (account ? { owner: SystemProgram.programId, data: account } : null),
      getMinimumBalanceForRentExemption: async () => 1_447_680,
      getLatestBlockhash: async () => ({ blockhash: Keypair.generate().publicKey.toBase58(), lastValidBlockHeight: 1 }),
      sendRawTransaction: async (b: Buffer) => { sent.push(Transaction.from(b)); account = nonceData(); return "sig"; },
      confirmTransaction: async () => ({ value: { err: null } }),
    } as never,
    faucet: opts.faucet === false ? undefined : { signer: payer, amounts: { project: 1n, stable: 1n }, cooldownMs: 1, hourlyCap: opts.cap ?? 5 },
  });
  const app = express().use("/nonce", nonceRouter(deps)).use(errorHandler);
  return { sent, post: (token = "good") => request(app).post("/nonce").set("authorization", `Bearer ${token}`) };
}

describe("nonce accounts", () => {
  it("creates one account whose only authority is the signed-in wallet, then reuses it", async () => {
    const { post, sent } = setup();
    const expected = (await nonceAddress(payer.publicKey, user.toBase58())).toBase58();
    expect((await post().expect(200)).body).toMatchObject({ address: expected, created: true });
    expect((await post().expect(200)).body).toEqual({ address: expected, created: false });
    expect(sent).toHaveLength(1);
    const [create, init] = sent[0].instructions;
    expect(SystemInstruction.decodeCreateWithSeed(create).newAccountPubkey.toBase58()).toBe(expected);
    expect(SystemInstruction.decodeNonceInitialize(init).authorizedPubkey.toBase58()).toBe(user.toBase58());
  });

  it("requires a wallet session and a funded server", async () => {
    await setup().post("bad").expect(401);
    await setup({ faucet: false }).post().expect(503);
  });

  it("enforces the hourly cap and refuses an account the wallet does not control", async () => {
    await setup({ cap: 0 }).post().expect(429);
    const other = setup({ existing: nonceData(Keypair.generate().publicKey) });
    await other.post().expect(409);
    expect(other.sent).toHaveLength(0);
  });
});
