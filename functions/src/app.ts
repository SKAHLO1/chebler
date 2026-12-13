import express, { Router } from "express";
import { randomBytes } from "node:crypto";
import { z } from "zod";
import { Connection } from "@solana/web3.js";
import type { Deps } from "./deps";
import { env } from "./config";
import { ApiError, errorHandler, parse, requireWallet, walletOf, wrap, zAddress, zBaseUnits } from "./http";
import { authRouter } from "./auth/routes";
import { faucetRouter } from "./faucet/routes";
import { nonceRouter } from "./nonce/routes";
import { offersRouter } from "./offers/routes";
import { agreementsRouter } from "./agreements/routes";
import { marketView } from "./market/service";
import { readReceipt } from "./chain/receipts";
import { indexAgreement, readAgreement } from "./chain/indexer";

export function createApp(deps: Deps, mainnet = new Connection(process.env.MAINNET_RPC_URL || "https://api.mainnet-beta.solana.com", "confirmed")) {
  const app = express();
  app.disable("x-powered-by");
  app.use(express.json({ limit: "64kb" }));

  app.get("/health", (_req, res) => {
    res.json({ ok: true, cluster: env.cluster, programId: env.programId, configVersion: env.configVersion });
  });
  // Digital Asset Links for authDomain. Wallets (Phantom) check this before trusting Chebler's MWA
  // identity, and decline every reauthorization from an unverified app. Fingerprints are public.
  // The Solana Mobile verifier wallets use requires Content-Type to be exactly "application/json"
  // (res.json would add "; charset=utf-8" and fail it) and gives up after one second, so the body is
  // built once and sent as is.
  const assetLinks = JSON.stringify([{
    relation: ["delegate_permission/common.handle_all_urls", "delegate_permission/common.get_login_creds"],
    target: { namespace: "android_app", package_name: env.androidApp.packageName, sha256_cert_fingerprints: env.androidApp.sha256CertFingerprints },
  }]);
  app.get("/.well-known/assetlinks.json", (_req, res) => {
    res.setHeader("Content-Type", "application/json");
    res.setHeader("Cache-Control", "public, max-age=300");
    res.end(assetLinks);
  });
  app.get("/config", (_req, res) => {
    res.json(env);
  });

  app.use("/auth", authRouter(deps));
  app.use("/offers", offersRouter(deps));
  app.use("/agreements", agreementsRouter(deps));
  app.use("/faucet", faucetRouter(deps));
  app.use("/nonce", nonceRouter(deps));

  // ------------------------------------------------------------- markets
  const markets = Router();
  markets.get("/solana/:mint", wrap(async (req, res) => {
    const { mint, amount } = parse(z.object({ mint: zAddress, amount: zBaseUnits }), { mint: req.params.mint, amount: req.query.amount });
    res.json(await marketView(deps, { mint, amount }, mainnet));
  }));
  /** Server-observed, immutable snapshot of what was presented (for counters/acceptance). */
  markets.post("/snapshots", requireWallet(deps), wrap(async (req, res) => {
    const who = walletOf(req);
    const { mint, amount } = parse(z.object({ mint: zAddress, amount: zBaseUnits }), req.body);
    const view = await marketView(deps, { mint, amount }, mainnet);
    const id = randomBytes(12).toString("base64url");
    await deps.db.collection("marketSnapshots").doc(id).create({ id, mint, amount, view, requestedBy: who, createdAt: new Date(deps.now()) });
    res.status(201).json({ id, view });
  }));
  app.use("/markets", markets);

  // ------------------------------------------------------------ receipts
  app.get("/receipts/:signature", wrap(async (req, res) => {
    const receipt = await readReceipt(deps, String(req.params.signature));
    if (receipt.agreement && (receipt.status === "confirmed" || receipt.status === "finalized")) {
      // Reconcile the projection from chain (never from the client).
      const read = await readAgreement(deps, receipt.agreement, "confirmed").catch(() => null);
      if (read?.view) await indexAgreement(deps, read, receipt.signature);
      await deps.db.collection("receipts").doc(receipt.signature).set({ ...receipt, indexedAt: new Date(deps.now()) });
    }
    res.json(receipt);
  }));

  // ------------------------------------------------------- me / devices
  const me = Router();
  me.use(requireWallet(deps));
  me.post("/devices", wrap(async (req, res) => {
    const who = walletOf(req);
    const body = parse(z.object({ installationId: z.string().regex(/^[A-Za-z0-9_-]{8,64}$/), token: z.string().min(20).max(4096), optedIn: z.boolean() }), req.body);
    await deps.db.collection("users").doc(who).collection("devices").doc(body.installationId).set({ token: body.token, optedIn: body.optedIn, updatedAt: new Date(deps.now()) });
    res.json({ ok: true });
  }));
  me.delete("/devices/:installationId", wrap(async (req, res) => {
    await deps.db.collection("users").doc(walletOf(req)).collection("devices").doc(String(req.params.installationId)).delete();
    res.json({ ok: true });
  }));
  me.get("/agreements", wrap(async (req, res) => {
    const who = walletOf(req);
    const q = await deps.db.collection("agreements").where("members", "array-contains", who).limit(100).get();
    res.json({ items: q.docs.map((d) => ({ address: d.id, ...d.data() })), source: "index", note: "Index may lag chain; open by address to read chain directly" });
  }));
  app.use("/me", me);

  app.use((_req, _res, next) => next(new ApiError(404, "not_found", "No such route")));
  app.use(errorHandler);
  return app;
}
