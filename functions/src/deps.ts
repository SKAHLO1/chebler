import { initializeApp, getApps } from "firebase-admin/app";
import { getAuth, type Auth } from "firebase-admin/auth";
import { getFirestore, type Firestore } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";
import { getMessaging, type Messaging } from "firebase-admin/messaging";
import { Connection } from "@solana/web3.js";
import { rpcUrl } from "./config";
import { gcsStore, type EvidenceStore } from "./storage";
import { faucetFromEnv, type FaucetConfig } from "./faucet/routes";

export interface TaskQueue {
  /** Enqueue with a deterministic name; duplicates are ignored (idempotent). */
  enqueue(name: string, payload: Record<string, unknown>, scheduleAt: Date): Promise<"created" | "exists">;
}

export interface Deps {
  db: Firestore;
  auth: Auth;
  evidence: EvidenceStore;
  messaging: Pick<Messaging, "send">;
  connection: Connection;
  fetch: typeof fetch;
  now: () => number; // ms
  tasks: TaskQueue;
  secrets: { coingeckoKey: () => string | undefined; quoteKey: () => string | undefined };
  /** Devnet test-token faucet; undefined when FAUCET_SECRET_KEY is not set. */
  faucet?: FaucetConfig;
}

let cached: Deps | undefined;

export function defaultDeps(overrides: Partial<Deps> = {}): Deps {
  if (cached && Object.keys(overrides).length === 0) return cached;
  if (!getApps().length) initializeApp();
  const d: Deps = {
    db: getFirestore(),
    auth: getAuth(),
    evidence: overrides.evidence ?? gcsStore(getStorage().bucket()),
    messaging: getMessaging(),
    connection: new Connection(rpcUrl(), "confirmed"),
    fetch: globalThis.fetch.bind(globalThis),
    now: () => Date.now(),
    tasks: noopTasks,
    secrets: { coingeckoKey: () => process.env.COINGECKO_API_KEY, quoteKey: () => process.env.QUOTE_API_KEY },
    faucet: faucetFromEnv(),
    ...overrides,
  };
  if (Object.keys(overrides).length === 0) cached = d;
  return d;
}

/** In-memory queue used by tests and the emulator. Same idempotency contract. */
export function memoryTasks(): TaskQueue & { items: Map<string, { payload: Record<string, unknown>; at: Date }> } {
  const items = new Map<string, { payload: Record<string, unknown>; at: Date }>();
  return {
    items,
    async enqueue(name, payload, at) {
      if (items.has(name)) return "exists";
      items.set(name, { payload, at });
      return "created";
    },
  };
}

const noopTasks: TaskQueue = memoryTasks();
