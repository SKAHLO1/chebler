/**
 * Standalone entry point for hosts outside Cloud Functions (Render, Fly, a VM).
 * Firebase stays on the free Spark plan for Auth, Firestore and FCM; evidence
 * goes to an S3-compatible bucket and reminders run from an external cron.
 *
 * Settings come from the environment (never from source):
 *   FIREBASE_SERVICE_ACCOUNT  service account JSON, raw or base64
 *   EVIDENCE_S3_*             see storage.ts
 *   CRON_SECRET               bearer token for POST /internal/cron
 *   COINGECKO_API_KEY, QUOTE_API_KEY, SOLANA_RPC_URL, MAINNET_RPC_URL, PORT
 */
import express from "express";
import { timingSafeEqual } from "node:crypto";
import { cert, getApps, initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { createApp } from "./app";
import { ApiError } from "./http";
import { defaultDeps, type Deps } from "./deps";
import { s3ConfigFromEnv, s3Store } from "./storage";
import { firestoreTasks, runCron } from "./tasks/scheduler";

export function serviceAccountFromEnv(raw = process.env.FIREBASE_SERVICE_ACCOUNT): Record<string, string> {
  if (!raw) throw new Error("FIREBASE_SERVICE_ACCOUNT is not set");
  const text = raw.trim().startsWith("{") ? raw : Buffer.from(raw, "base64").toString("utf8");
  const sa = JSON.parse(text);
  if (sa.type !== "service_account" || !sa.project_id || !sa.private_key || !sa.client_email) throw new Error("FIREBASE_SERVICE_ACCOUNT is not a service account key");
  return sa;
}

/** Wraps the API with a cron endpoint that only a caller holding CRON_SECRET can trigger. */
export function createServer(deps: Deps, cronSecret: string | undefined, api = createApp(deps)) {
  const app = express();
  app.disable("x-powered-by");
  app.post("/internal/cron", async (req, res) => {
    if (!cronSecret || !bearerMatches(req.header("authorization"), cronSecret)) {
      res.status(404).json({ error: { code: "not_found", message: "Not found" } });
      return;
    }
    try {
      res.json({ ok: true, ...(await runCron(deps)) });
    } catch (e) {
      console.error("cron failed", e);
      res.status(500).json({ error: { code: "cron_failed", message: "Cron run failed; it will retry on the next tick" } });
    }
  });
  app.use(api);
  return app;
}

function bearerMatches(header: string | undefined, secret: string): boolean {
  const got = Buffer.from(header ?? "");
  const want = Buffer.from(`Bearer ${secret}`);
  return got.length === want.length && timingSafeEqual(got, want);
}

function main() {
  const sa = serviceAccountFromEnv();
  if (!getApps().length) initializeApp({ credential: cert(sa), projectId: sa.project_id });
  const s3 = s3ConfigFromEnv();
  if (!s3) console.warn("EVIDENCE_S3_* not set: evidence upload is unavailable");
  const cronSecret = process.env.CRON_SECRET;
  if (!cronSecret || cronSecret.length < 32) console.warn("CRON_SECRET missing or shorter than 32 characters: reminders and reconciliation are off");
  const deps = defaultDeps({
    tasks: firestoreTasks(getFirestore()),
    evidence: s3 ? s3Store(s3) : unavailableStore(),
  });
  const port = Number(process.env.PORT || 8080);
  createServer(deps, cronSecret && cronSecret.length >= 32 ? cronSecret : undefined).listen(port, () => console.log(`chebler api listening on ${port}`));
}

function unavailableStore(): Deps["evidence"] {
  const fail = async (): Promise<never> => {
    throw new ApiError(503, "evidence_unavailable", "Evidence storage is not configured on this server");
  };
  return { signedPut: fail, signedGet: fail, stat: fail, download: fail, put: fail, delete: fail };
}

if (require.main === module) main();
