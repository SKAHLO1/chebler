import type { Deps } from "../src/deps";
import { memoryTasks } from "../src/deps";

/** Tiny in-memory stand-in for the Firestore calls the market cache makes. */
export function fakeDb() {
  const docs = new Map<string, any>();
  const doc = (path: string) => ({
    async get() {
      return { exists: docs.has(path), data: () => docs.get(path) };
    },
    async set(v: any) {
      docs.set(path, v);
    },
    async create(v: any) {
      if (docs.has(path)) throw new Error("exists");
      docs.set(path, v);
    },
  });
  return { docs, collection: (c: string) => ({ doc: (id: string) => doc(`${c}/${id}`) }) };
}

export function fakeDeps(over: Partial<Deps> = {}): Deps {
  let t = Date.parse("2026-12-09T00:00:00Z");
  return {
    db: fakeDb() as never,
    auth: {} as never,
    evidence: {} as never,
    messaging: { send: async () => "ok" },
    connection: {} as never,
    fetch: (async () => new Response("{}", { status: 500 })) as never,
    now: () => t,
    tasks: memoryTasks(),
    secrets: { coingeckoKey: () => "test-key", quoteKey: () => undefined },
    ...over,
    // allow tests to move time
    ...(over.now ? {} : { now: () => t }),
  } as Deps & { advance?: (ms: number) => void };
}

export function clock(start = Date.parse("2026-12-09T00:00:00Z")) {
  let t = start;
  return { now: () => t, advance: (ms: number) => (t += ms) };
}
