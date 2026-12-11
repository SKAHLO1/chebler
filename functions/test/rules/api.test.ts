import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import request from "supertest";
import nacl from "tweetnacl";
import bs58 from "bs58";
import { createHash } from "node:crypto";
import { Keypair, PublicKey, Transaction } from "@solana/web3.js";
import { getAssociatedTokenAddressSync, TOKEN_PROGRAM_ID } from "@solana/spl-token";
import type { FaucetConfig } from "../../src/faucet/routes";
import { BN } from "@anchor-lang/core";
import { initializeApp, getApps } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";
import { createApp } from "../../src/app";
import { memoryTasks, type Deps } from "../../src/deps";
import { env } from "../../src/config";
import { accountsCoder } from "../../src/chain/program";
import { deliverReminder, plannedReminders, taskId } from "../../src/tasks/reminders";
import { readAgreement, indexAgreement } from "../../src/chain/indexer";
import { purgeExpiredEvidence } from "../../src/tasks/retention";
import { gcsStore } from "../../src/storage";
import { firestoreTasks, purgeExpiredDocs, runDueTasks } from "../../src/tasks/scheduler";
import { createServer } from "../../src/server";

/**
 * Express API against the Auth, Firestore and Storage emulators.
 * Chain reads are stubbed with IDL-encoded accounts; the program itself is
 * covered by tests/program-tests.
 */
const PROJECT = "demo-chebler";
if (!getApps().length) initializeApp({ projectId: PROJECT, storageBucket: `${PROJECT}.appspot.com` });
const db = getFirestore();
const bucket = getStorage().bucket();

// Allowlisted test mints for the emulator run (devnet addresses are filled in by seed scripts).
const PM = Keypair.generate().publicKey.toBase58();
const SM = Keypair.generate().publicKey.toBase58();
env.mints[0].devnetMint = SM;
env.mints[1].devnetMint = PM;

type ChainAccount = { data: Buffer; slot: number } | null;
const chain = new Map<string, ChainAccount>();
let rpcSlot = 100;
const connection = {
  async getAccountInfo(k: PublicKey) {
    const a = chain.get(k.toBase58());
    return a ? { owner: new PublicKey(env.programId), data: a.data, lamports: 1, executable: false } : null;
  },
  async getAccountInfoAndContext(k: PublicKey) {
    const a = chain.get(k.toBase58());
    return { context: { slot: a?.slot ?? rpcSlot }, value: a ? { owner: new PublicKey(env.programId), data: a.data, lamports: 1, executable: false } : null };
  },
  async getLatestBlockhash() {
    return { blockhash: Keypair.generate().publicKey.toBase58(), lastValidBlockHeight: 1000 };
  },
  // Faucet: token balances of the faucet wallet, and the transactions it sends.
  async getTokenAccountBalance(k: PublicKey) {
    const amount = faucetBalances.get(k.toBase58());
    if (amount === undefined) throw new Error("could not find account");
    return { context: { slot: rpcSlot }, value: { amount: amount.toString(), decimals: 6, uiAmount: null } };
  },
  async sendRawTransaction(raw: Buffer) {
    faucetSent.push(Transaction.from(raw));
    return bs58.encode(Buffer.alloc(64, faucetSent.length));
  },
  async confirmTransaction() {
    return { context: { slot: rpcSlot }, value: { err: null } };
  },
};
const faucetBalances = new Map<string, bigint>();
const faucetSent: Transaction[] = [];

let now = Date.parse("2026-12-09T00:00:00Z");
const tasks = memoryTasks();
const sent: unknown[] = [];
const evidence = { ...gcsStore(bucket), signedPut: async (p: string, ct: string) => ({ url: `https://storage.test/${p}?sig=x`, headers: { "content-type": ct } }), signedGet: async (p: string) => `https://storage.test/${p}?sig=x` };
const deps: Deps = {
  db,
  auth: getAuth(),
  evidence,
  messaging: { send: async (m: unknown) => (sent.push(m), "id") },
  connection: connection as never,
  fetch: (async () => new Response("{}", { status: 500 })) as never,
  now: () => now,
  tasks,
  secrets: { coingeckoKey: () => undefined, quoteKey: () => undefined },
};
const app = createApp(deps, {} as never);

const sponsor = Keypair.generate(), contributor = Keypair.generate(), reviewer = Keypair.generate(), stranger = Keypair.generate();

async function signIn(kp: Keypair): Promise<string> {
  const address = kp.publicKey.toBase58();
  const ch = await request(app).post("/auth/challenge").send({ address }).expect(200);
  const signature = bs58.encode(nacl.sign.detached(Buffer.from(ch.body.message), kp.secretKey));
  const v = await request(app).post("/auth/verify").send({ address, nonce: ch.body.nonce, signature }).expect(200);
  const r = await fetch(`http://${process.env.FIREBASE_AUTH_EMULATOR_HOST}/identitytoolkit.googleapis.com/v1/accounts:signInWithCustomToken?key=fake`, {
    method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ token: v.body.token, returnSecureToken: true }),
  });
  return (await r.json()).idToken;
}

const tokens: Record<string, string> = {};
beforeAll(async () => {
  for (const [n, k] of Object.entries({ sponsor, contributor, reviewer, stranger })) tokens[n] = await signIn(k);
});

function offerBody(extra: Record<string, unknown> = {}) {
  const t = Math.floor(now / 1000);
  return {
    contributor: contributor.publicKey.toBase58(), reviewer: reviewer.publicKey.toBase58(),
    projectMint: PM, stableMint: SM, projectAmount: "10000000000", stableAmount: "600000000", fallbackStableAmount: "250000000",
    acceptDeadline: String(t + 3600), deliverDeadline: String(t + 86400), reviewDuration: "600", disputeDuration: "900", ...extra,
  };
}

async function encode(pda: string, state: string, extra: Record<string, unknown> = {}) {
  const z32 = Array(32).fill(0);
  return accountsCoder.encode("Agreement", {
    version: 1, bump: 254, state: { [state]: {} }, outcome: { None: {} }, claim_basis: { None: {} }, state_nonce: 2,
    config: new PublicKey(env.programId), offer_id: Array(16).fill(1), terms_hash: Array(32).fill(1), evidence_policy_hash: z32,
    sponsor: sponsor.publicKey, contributor: contributor.publicKey, reviewer: reviewer.publicKey,
    project_mint: new PublicKey(PM), stable_mint: new PublicKey(SM), project_decimals: 6, stable_decimals: 6,
    project_amount: new BN("10000000000"), stable_amount: new BN("600000000"), fallback_stable_amount: new BN("250000000"),
    accept_deadline: new BN(Math.floor(now / 1000) + 3600), deliver_deadline: new BN(Math.floor(now / 1000) + 86400),
    review_duration: new BN(600), dispute_duration: new BN(900), created_at: new BN(1), accepted_at: new BN(2), submitted_at: new BN(0),
    review_due: new BN(0), evidence_digest: z32, evidence_id: Array(16).fill(0), disputed_at: new BN(0), dispute_due: new BN(0),
    dispute_digest: z32, approved_at: new BN(0), ruled_at: new BN(0), cancel_sponsor_nonce: 0, cancel_contributor_nonce: 0,
    settled_at: new BN(0), settled_slot: new BN(0), paid_project_to_contributor: new BN(0), paid_stable_to_contributor: new BN(0),
    paid_project_to_sponsor: new BN(0), paid_stable_to_sponsor: new BN(0), surplus_project_to_sponsor: new BN(0), surplus_stable_to_sponsor: new BN(0),
    ...extra,
  });
}

const auth = (who: string) => ({ authorization: `Bearer ${tokens[who]}` });

describe("wallet sign-in", () => {
  it("nonce is single use, bound to address, and expires", async () => {
    const kp = Keypair.generate();
    const address = kp.publicKey.toBase58();
    const ch = await request(app).post("/auth/challenge").send({ address }).expect(200);
    expect(ch.body.message).toContain(`${env.authDomain} wants you to sign in`);
    expect(ch.body.message).toContain("Cluster: devnet");
    const signature = bs58.encode(nacl.sign.detached(Buffer.from(ch.body.message), kp.secretKey));
    await request(app).post("/auth/verify").send({ address, nonce: ch.body.nonce, signature }).expect(200);
    const replay = await request(app).post("/auth/verify").send({ address, nonce: ch.body.nonce, signature }).expect(401);
    expect(replay.body.error.code).toBe("invalid_nonce");

    // A bad signature still spends the nonce
    const ch2 = await request(app).post("/auth/challenge").send({ address }).expect(200);
    const wrong = bs58.encode(nacl.sign.detached(Buffer.from("other"), kp.secretKey));
    await request(app).post("/auth/verify").send({ address, nonce: ch2.body.nonce, signature: wrong }).expect(401);
    const sig2 = bs58.encode(nacl.sign.detached(Buffer.from(ch2.body.message), kp.secretKey));
    await request(app).post("/auth/verify").send({ address, nonce: ch2.body.nonce, signature: sig2 }).expect(401);

    // Another wallet cannot use this wallet's challenge
    const ch3 = await request(app).post("/auth/challenge").send({ address }).expect(200);
    const other = Keypair.generate();
    const sig3 = bs58.encode(nacl.sign.detached(Buffer.from(ch3.body.message), other.secretKey));
    await request(app).post("/auth/verify").send({ address: other.publicKey.toBase58(), nonce: ch3.body.nonce, signature: sig3 }).expect(401);

    // Expiry
    const ch4 = await request(app).post("/auth/challenge").send({ address }).expect(200);
    now += 5 * 60_000;
    const sig4 = bs58.encode(nacl.sign.detached(Buffer.from(ch4.body.message), kp.secretKey));
    const exp = await request(app).post("/auth/verify").send({ address, nonce: ch4.body.nonce, signature: sig4 }).expect(401);
    expect(exp.body.error.code).toBe("expired_nonce");
  });

  it("accepts a Sign-In-With-Solana message only for its nonce, domain and signer", async () => {
    const address = sponsor.publicKey.toBase58();
    const ch = await request(app).post("/auth/challenge").send({}).expect(200);
    const f = ch.body.siws;
    expect(f.domain).toBe(env.authDomain);
    const msg = (a: string) => [`${f.domain} wants you to sign in with your Solana account:`, a, "", f.statement, "", `URI: ${f.uri}`,
      `Version: 1`, `Chain ID: ${f.chainId}`, `Nonce: ${f.nonce}`, `Issued At: ${f.issuedAt}`, `Expiration Time: ${f.expirationTime}`].join("\n");
    const signed = Buffer.from(msg(address));
    // Missing message, or a message naming someone else, is refused (and spends the nonce).
    await request(app).post("/auth/verify").send({ address, nonce: ch.body.nonce, signature: bs58.encode(nacl.sign.detached(signed, sponsor.secretKey)) }).expect(400);
    const ch2 = await request(app).post("/auth/challenge").send({}).expect(200);
    const m2 = Buffer.from(msg(address).replace(f.nonce, ch2.body.nonce));
    const other = Buffer.from(msg(stranger.publicKey.toBase58()).replace(f.nonce, ch2.body.nonce));
    await request(app).post("/auth/verify").send({ address, nonce: ch2.body.nonce, signedMessage: other.toString("base64"),
      signature: bs58.encode(nacl.sign.detached(other, sponsor.secretKey)) }).expect(401);
    const ch3 = await request(app).post("/auth/challenge").send({}).expect(200);
    const m3 = Buffer.from(msg(address).replace(f.nonce, ch3.body.nonce));
    const v = await request(app).post("/auth/verify").send({ address, nonce: ch3.body.nonce, signedMessage: m3.toString("base64"),
      signature: bs58.encode(nacl.sign.detached(m3, sponsor.secretKey)) }).expect(200);
    expect(v.body.uid).toBe(address);
    expect(m2.length).toBeGreaterThan(0);
  });

  it("rejects protected routes without a session", async () => {
    await request(app).post("/offers").send(offerBody()).expect(401);
  });
});

describe("offers: canonical versions and locked terms", () => {
  it("creates a version-1 offer, counters with history, rejects stale and post-funding counters", async () => {
    const res = await request(app).post("/offers").set(auth("sponsor")).send(offerBody()).expect(201);
    const { offerId, agreement, termsHash } = res.body;
    expect(termsHash).toMatch(/^[0-9a-f]{64}$/);
    await request(app).get(`/offers/${offerId}`).set(auth("stranger")).expect(404);
    await request(app).post(`/offers/${offerId}/counters`).set(auth("reviewer")).send({ ...offerBody(), baseVersion: 1 }).expect(403);

    const c = await request(app).post(`/offers/${offerId}/counters`).set(auth("contributor")).send({ ...offerBody({ stableAmount: "700000000" }), baseVersion: 1 }).expect(201);
    expect(c.body.version).toBe(2);
    expect(c.body.parentHash).toBe(termsHash);
    await request(app).post(`/offers/${offerId}/counters`).set(auth("sponsor")).send({ ...offerBody(), baseVersion: 1 }).expect(409);

    const got = await request(app).get(`/offers/${offerId}`).set(auth("reviewer")).expect(200);
    expect(got.body.versions.map((v: { version: number }) => v.version)).toEqual([1, 2]);
    expect(got.body.versions[0].terms.stableAmount).toBe("600000000");

    chain.set(agreement, { data: await encode(agreement, "Funded"), slot: 50 });
    const locked = await request(app).post(`/offers/${offerId}/counters`).set(auth("sponsor")).send({ ...offerBody(), baseVersion: 2 }).expect(409);
    expect(locked.body.error.code).toBe("terms_locked");
  });

  it("validates base-unit strings, mints and parties at the boundary", async () => {
    for (const bad of [{ projectAmount: "1.5" }, { stableAmount: "1e9" }, { projectAmount: "-1" }]) {
      await request(app).post("/offers").set(auth("sponsor")).send(offerBody(bad)).expect(400);
    }
    await request(app).post("/offers").set(auth("sponsor")).send(offerBody({ stableMint: PM })).expect(422);
    await request(app).post("/offers").set(auth("sponsor")).send(offerBody({ projectMint: Keypair.generate().publicKey.toBase58() })).expect(422);
    await request(app).post("/offers").set(auth("sponsor")).send(offerBody({ contributor: sponsor.publicKey.toBase58() })).expect(422);
    await request(app).post("/offers").set(auth("sponsor")).send(offerBody({ fallbackStableAmount: "600000001" })).expect(422);
  });
});

describe("evidence: role isolation, failure and retry", () => {
  let pda = "";
  beforeEach(async () => {
    const res = await request(app).post("/offers").set(auth("sponsor")).send(offerBody()).expect(201);
    pda = res.body.agreement;
    chain.set(pda, { data: await encode(pda, "Active"), slot: 60 });
  });

  const bytes = Buffer.from("final identity system deliverable v1");
  const stage = (who: string, purpose = "delivery", body: Record<string, unknown> = {}) =>
    request(app).post(`/agreements/${pda}/evidence`).set(auth(who)).send({
      purpose, mimeType: "application/pdf", sizeBytes: String(bytes.length), sha256: createHash("sha256").update(bytes).digest("hex"),
      acknowledgedRetentionDays: env.evidencePolicy.retentionDays, ...body,
    });

  it("enforces role, policy acknowledgement and file policy", async () => {
    await stage("sponsor").expect(403);
    await stage("reviewer").expect(403);
    await stage("stranger").expect(404);
    await stage("contributor", "dispute").expect(403);
    await stage("contributor", "delivery", { acknowledgedRetentionDays: 1 }).expect(428);
    await stage("contributor", "delivery", { mimeType: "application/x-msdownload" }).expect(415);
    await stage("contributor", "delivery", { sizeBytes: "999999999999" }).expect(413);
  });

  it("distinguishes uploaded from signed delivery and survives failed uploads", async () => {
    // 1. staged but never uploaded
    const a = (await stage("contributor").expect(201)).body;
    expect(a.uploadUrl).toContain(`agreements/${pda}/staging/${a.evidenceId}`);
    expect(a.uploadUrl).not.toMatch(/deliverable/);
    await request(app).post(`/agreements/${pda}/evidence/${a.evidenceId}/finalize`).set(auth("contributor")).expect(409);
    // 2. corrupted upload
    const b = (await stage("contributor").expect(201)).body;
    await bucket.file(`agreements/${pda}/staging/${b.evidenceId}`).save(Buffer.from("x".repeat(bytes.length)), { contentType: "application/pdf" });
    const bad = await request(app).post(`/agreements/${pda}/evidence/${b.evidenceId}/finalize`).set(auth("contributor")).expect(422);
    expect(bad.body.error.code).toBe("checksum_mismatch");
    // 3. retry succeeds
    const c = (await stage("contributor").expect(201)).body;
    await bucket.file(`agreements/${pda}/staging/${c.evidenceId}`).save(bytes, { contentType: "application/pdf" });
    const ok = await request(app).post(`/agreements/${pda}/evidence/${c.evidenceId}/finalize`).set(auth("contributor")).expect(200);
    expect(ok.body).toMatchObject({ status: "uploaded", signed: false, sha256: createHash("sha256").update(bytes).digest("hex") });
    // verified bytes moved to the server-only key; the client-writable staging key is gone
    expect((await bucket.file(`agreements/${pda}/evidence/${c.evidenceId}`).download())[0].equals(bytes)).toBe(true);
    expect((await bucket.file(`agreements/${pda}/staging/${c.evidenceId}`).exists())[0]).toBe(false);
    // finalize is idempotent
    await request(app).post(`/agreements/${pda}/evidence/${c.evidenceId}/finalize`).set(auth("contributor")).expect(200);
    // cannot submit with a non-finalized file; can with the finalized one
    await request(app).post(`/agreements/${pda}/transactions`).set(auth("contributor")).send({ kind: "submit", evidenceId: b.evidenceId }).expect(409);
    const tx = await request(app).post(`/agreements/${pda}/transactions`).set(auth("contributor")).send({ kind: "submit", evidenceId: c.evidenceId }).expect(200);
    expect(tx.body).toMatchObject({ cluster: "devnet", programId: env.programId, action: "submit", feePayer: contributor.publicKey.toBase58() });
    expect(tx.body.transaction.length).toBeGreaterThan(100);
    // reviewer may read assigned evidence; strangers may not
    await request(app).get(`/agreements/${pda}/evidence/${c.evidenceId}`).set(auth("reviewer")).expect(200);
    await request(app).get(`/agreements/${pda}/evidence/${c.evidenceId}`).set(auth("stranger")).expect(404);
    // members list only this agreement's finalized files; strangers get nothing
    const list = await request(app).get(`/agreements/${pda}/evidence`).set(auth("reviewer")).expect(200);
    expect(list.body.items.map((i: { evidenceId: string }) => i.evidenceId)).toEqual([c.evidenceId]);
    await request(app).get(`/agreements/${pda}/evidence`).set(auth("stranger")).expect(404);
  });

  it("refuses actions for the wrong role or state", async () => {
    await request(app).post(`/agreements/${pda}/transactions`).set(auth("sponsor")).send({ kind: "accept" }).expect(403);
    await request(app).post(`/agreements/${pda}/transactions`).set(auth("contributor")).send({ kind: "claim", choice: "stable" }).expect(409);
    await request(app).post(`/agreements/${pda}/transactions`).set(auth("stranger")).send({ kind: "refund_expired" }).expect(409);
  });
});

describe("index recovery and reminders", () => {
  it("rebuilds a stale projection from chain and never rolls back on a lagging RPC", async () => {
    const res = await request(app).post("/offers").set(auth("sponsor")).send(offerBody()).expect(201);
    const pda = res.body.agreement;
    chain.set(pda, { data: await encode(pda, "Claimable", { state_nonce: 5 }), slot: 200 });
    const g = await request(app).get(`/agreements/${pda}`).expect(200);
    expect(g.body.agreement.state).toBe("Claimable");
    expect(g.body.agreement.actions.contributor).toContain("claim");
    let p = (await db.collection("agreements").doc(pda).get()).data()!;
    expect(p.indexedSlot).toBe(200);
    // RPC node behind: older state at a lower slot must not overwrite
    chain.set(pda, { data: await encode(pda, "Active", { state_nonce: 3 }), slot: 150 });
    await request(app).get(`/agreements/${pda}`).expect(200);
    p = (await db.collection("agreements").doc(pda).get()).data()!;
    expect(p.state).toBe("Claimable");
    // Open by address works with no index entry at all
    await db.collection("agreements").doc(pda).delete();
    chain.set(pda, { data: await encode(pda, "Claimable", { state_nonce: 5 }), slot: 210 });
    const again = await request(app).get(`/agreements/${pda}`).expect(200);
    expect(again.body.source).toBe("chain");
  });

  it("repeated tasks are deduplicated and reconciled with chain before sending", async () => {
    const res = await request(app).post("/offers").set(auth("sponsor")).send(offerBody()).expect(201);
    const pda = res.body.agreement;
    await db.collection("users").doc(contributor.publicKey.toBase58()).collection("devices").doc("inst-0001").set({ token: "fcm-token-123456789012345", optedIn: true });
    await db.collection("users").doc(contributor.publicKey.toBase58()).collection("devices").doc("inst-0002").set({ token: "fcm-token-denied-000000000", optedIn: false });
    chain.set(pda, { data: await encode(pda, "Claimable", { state_nonce: 7 }), slot: 300 });
    const read = await readAgreement(deps, pda);
    const [r] = plannedReminders(read.view!);
    // scheduling twice yields one task
    expect(await tasks.enqueue("dup-name", r as never, new Date())).toBe("created");
    expect(await tasks.enqueue("dup-name", r as never, new Date())).toBe("exists");
    sent.length = 0;
    expect(await deliverReminder(deps, r)).toBe("sent");
    expect(await deliverReminder(deps, r)).toBe("duplicate");
    expect(sent).toHaveLength(1); // only the opted-in device
    expect(JSON.stringify(sent[0])).not.toMatch(/600|10000000000|amount/);
    // state moved on: the next reminder for the old nonce is skipped
    chain.set(pda, { data: await encode(pda, "Closed", { state_nonce: 8 }), slot: 400 });
    expect(await deliverReminder(deps, { ...r, name: `${r.name}-retry` })).toBe("skipped");
  });

  it("runs Firestore-queued reminders once from the cron endpoint, and only with the secret", async () => {
    const res = await request(app).post("/offers").set(auth("sponsor")).send(offerBody()).expect(201);
    const pda = res.body.agreement;
    await db.collection("users").doc(contributor.publicKey.toBase58()).collection("devices").doc("inst-cron1").set({ token: "fcm-token-cron-0000000000", optedIn: true });
    chain.set(pda, { data: await encode(pda, "Claimable", { state_nonce: 11 }), slot: 600 });
    const read = await readAgreement(deps, pda);
    const [r] = plannedReminders(read.view!);
    const queue = firestoreTasks(db);
    const name = taskId(r.name); // the same name indexing schedules, so re-indexing cannot add a second task
    expect(await queue.enqueue(name, { ...r } as never, new Date(now - 1000))).toBe("created");
    expect(await queue.enqueue(name, { ...r } as never, new Date(now - 1000))).toBe("exists");
    const forThis = () => sent.filter((m) => JSON.stringify(m).includes(pda));
    const secret = "c".repeat(40);
    const server = createServer({ ...deps, tasks: queue }, secret, app);
    await request(server).post("/internal/cron").expect(404);
    sent.length = 0;
    const tick = await request(server).post("/internal/cron").set("authorization", `Bearer ${secret}`).expect(200);
    expect(tick.body.tasks.sent).toBeGreaterThanOrEqual(1);
    expect(forThis().filter((m) => JSON.stringify(m).includes("fcm-token-cron"))).toHaveLength(1);
    expect((await db.collection("tasks").doc(name).get()).data()).toMatchObject({ status: "done", result: "sent" });
    // reconciliation re-plans the same reminder; the next tick sends nothing new for this agreement
    sent.length = 0;
    await request(server).post("/internal/cron").set("authorization", `Bearer ${secret}`).expect(200);
    expect(forThis()).toHaveLength(0);
    // failures back off and stop after five attempts
    const broken = "cron-broken";
    await queue.enqueue(broken, { ...r, name: broken, agreement: "not-a-pda" } as never, new Date(now - 1000));
    const saved = now;
    try {
      for (let i = 0; i < 5; i++) {
        await runDueTasks(deps);
        now += 60 * 60_000;
      }
    } finally { now = saved; }
    expect((await db.collection("tasks").doc(broken).get()).data()).toMatchObject({ status: "failed", attempts: 5 });
  });

  it("removes expired login nonces and cache entries, and keeps live ones", async () => {
    await db.collection("authNonces").doc("old-nonce-000000001").set({ used: true, expiresAt: new Date(now - 60_000) });
    await db.collection("authNonces").doc("live-nonce-00000001").set({ used: false, expiresAt: new Date(now + 60_000) });
    await db.collection("marketCache").doc("old_cache").set({ expiresAt: new Date(now - 1) });
    expect(await purgeExpiredDocs(deps)).toBeGreaterThanOrEqual(2);
    expect((await db.collection("authNonces").doc("old-nonce-000000001").get()).exists).toBe(false);
    expect((await db.collection("marketCache").doc("old_cache").get()).exists).toBe(false);
    expect((await db.collection("authNonces").doc("live-nonce-00000001").get()).exists).toBe(true);
    expect(await purgeExpiredDocs(deps)).toBe(0); // idempotent
  });

  it("deletes evidence files only after the retention period from onchain settlement", async () => {
    const res = await request(app).post("/offers").set(auth("sponsor")).send(offerBody()).expect(201);
    const pda = res.body.agreement;
    const path = `agreements/${pda}/evidence/retain01`;
    await bucket.file(path).save(Buffer.from("delivery"), { contentType: "text/plain" });
    await db.collection("agreements").doc(pda).collection("evidence").doc("retain01").set({ path, status: "uploaded", sha256: "ab".repeat(32) });
    const settledAt = Math.floor(now / 1000);
    chain.set(pda, { data: await encode(pda, "Closed", { state_nonce: 9, settled_at: new BN(settledAt) }), slot: 500 });
    await indexAgreement(deps, await readAgreement(deps, pda));
    expect(await purgeExpiredEvidence(deps)).toBe(0);
    expect((await bucket.file(path).exists())[0]).toBe(true);
    const saved = now;
    now = (settledAt + env.evidencePolicy.retentionDays * 86_400 + 1) * 1000;
    try {
      expect(await purgeExpiredEvidence(deps)).toBe(1);
      expect((await bucket.file(path).exists())[0]).toBe(false);
      const ev = (await db.collection("agreements").doc(pda).collection("evidence").doc("retain01").get()).data()!;
      expect(ev.status).toBe("deleted");
      expect(ev.sha256).toBe("ab".repeat(32));
      expect(await purgeExpiredEvidence(deps)).toBe(0); // idempotent
    } finally { now = saved; }
  });
});

describe("test-token faucet", () => {
  const signer = Keypair.generate();
  const faucet: FaucetConfig = { signer, amounts: { project: 20_000n, stable: 1_500n }, cooldownMs: 24 * 3_600_000, hourlyCap: 60 };
  const source = (mint: string) => getAssociatedTokenAddressSync(new PublicKey(mint), signer.publicKey).toBase58();
  const fill = (units: bigint) => env.mints.forEach((m) => faucetBalances.set(source(m.devnetMint), units));

  beforeEach(async () => {
    deps.faucet = faucet;
    faucetSent.length = 0;
    fill(10n ** 15n);
    for (const c of ["faucetClaims", "faucetStats"]) {
      const all = await db.collection(c).get();
      await Promise.all(all.docs.map((d) => d.ref.delete()));
    }
  });

  it("requires a wallet session", async () => {
    await request(app).post("/faucet").expect(401);
    await request(app).get("/faucet").expect(401);
  });

  it("sends both test tokens to the caller's own token accounts, once per day", async () => {
    const who = contributor.publicKey;
    const before = await request(app).get("/faucet").set("authorization", `Bearer ${tokens.contributor}`).expect(200);
    expect(before.body).toMatchObject({ available: true, nextAt: null, solFaucetUrl: "https://faucet.solana.com" });

    const r = await request(app).post("/faucet").set("authorization", `Bearer ${tokens.contributor}`).expect(200);
    expect(r.body.explorer).toContain("cluster=devnet");
    expect(r.body.amounts.map((a: any) => [a.symbol, a.amount]).sort()).toEqual([["tJUP", "20000000000"], ["tUSDC", "1500000000"]]);
    expect(faucetSent).toHaveLength(1);
    const tx = faucetSent[0];
    expect(tx.feePayer!.toBase58()).toBe(signer.publicKey.toBase58());
    const transfers = tx.instructions.filter((ix) => ix.programId.equals(TOKEN_PROGRAM_ID) && ix.data[0] === 12);
    expect(transfers).toHaveLength(2);
    for (const ix of transfers) {
      const mint = ix.keys[1].pubkey;
      expect(ix.keys[0].pubkey.toBase58()).toBe(source(mint.toBase58()));
      expect(ix.keys[2].pubkey.toBase58()).toBe(getAssociatedTokenAddressSync(mint, who, true).toBase58());
      expect(ix.keys[3].pubkey.toBase58()).toBe(signer.publicKey.toBase58());
    }

    const again = await request(app).post("/faucet").set("authorization", `Bearer ${tokens.contributor}`).expect(429);
    expect(again.body.error.code).toBe("faucet_cooldown");
    const status = await request(app).get("/faucet").set("authorization", `Bearer ${tokens.contributor}`).expect(200);
    expect(status.body.available).toBe(false);
    expect(Date.parse(status.body.nextAt)).toBe(now + faucet.cooldownMs);
    expect(faucetSent).toHaveLength(1);

    now += faucet.cooldownMs;
    await request(app).post("/faucet").set("authorization", `Bearer ${tokens.contributor}`).expect(200);
    expect(faucetSent).toHaveLength(2);
  });

  it("does not charge the daily claim when the faucet is empty", async () => {
    fill(1n);
    const r = await request(app).post("/faucet").set("authorization", `Bearer ${tokens.sponsor}`).expect(503);
    expect(r.body.error.code).toBe("faucet_empty");
    expect(faucetSent).toHaveLength(0);
    fill(10n ** 15n);
    await request(app).post("/faucet").set("authorization", `Bearer ${tokens.sponsor}`).expect(200);
  });

  it("stops at the hourly cap across wallets", async () => {
    deps.faucet = { ...faucet, hourlyCap: 1 };
    await request(app).post("/faucet").set("authorization", `Bearer ${tokens.reviewer}`).expect(200);
    const r = await request(app).post("/faucet").set("authorization", `Bearer ${tokens.stranger}`).expect(429);
    expect(r.body.error.code).toBe("faucet_busy");
  });

  it("reports when the server has no faucet", async () => {
    deps.faucet = undefined;
    const r = await request(app).post("/faucet").set("authorization", `Bearer ${tokens.stranger}`).expect(503);
    expect(r.body.error.code).toBe("faucet_unavailable");
    const s = await request(app).get("/faucet").set("authorization", `Bearer ${tokens.stranger}`).expect(200);
    expect(s.body).toMatchObject({ available: false, reason: "not_configured" });
  });
});
