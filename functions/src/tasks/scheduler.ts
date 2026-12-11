import type { Firestore } from "firebase-admin/firestore";
import type { Deps, TaskQueue } from "../deps";
import { deliverReminder, type Reminder } from "./reminders";
import { purgeExpiredEvidence } from "./retention";
import { indexAgreement, readAgreement } from "../chain/indexer";

/**
 * Task queue kept in Firestore, for hosts without Cloud Tasks. Task names are
 * deterministic document IDs, so enqueueing the same reminder twice is a no-op.
 * An external cron calls `runCron`; delivery itself is idempotent
 * (`deliverReminder` dedupes on the notification ID and re-reads chain).
 */
export function firestoreTasks(db: Firestore): TaskQueue {
  return {
    async enqueue(name, payload, at) {
      try {
        await db.collection("tasks").doc(name).create({ payload, at, status: "pending", attempts: 0 });
        return "created";
      } catch (e: unknown) {
        if (Number((e as { code?: number })?.code) === 6 || /already exists/i.test(String(e))) return "exists";
        throw e;
      }
    },
  };
}

const MAX_ATTEMPTS = 5;
const LEASE_MS = 5 * 60_000;

/** Runs due reminders. A lease stops two overlapping cron runs sending the same task. */
export async function runDueTasks(deps: Deps, limit = 50): Promise<{ sent: number; skipped: number; failed: number }> {
  const out = { sent: 0, skipped: 0, failed: 0 };
  const now = new Date(deps.now());
  const due = await deps.db.collection("tasks").where("status", "==", "pending").where("at", "<=", now).orderBy("at").limit(limit).get();
  for (const doc of due.docs) {
    const claimed = await deps.db.runTransaction(async (tx) => {
      const cur = await tx.get(doc.ref);
      const d = cur.data();
      if (!d || d.status !== "pending" || (d.leaseUntil && d.leaseUntil.toMillis() > deps.now())) return null;
      tx.update(doc.ref, { leaseUntil: new Date(deps.now() + LEASE_MS) });
      return d;
    });
    if (!claimed) continue;
    try {
      const r = await deliverReminder(deps, claimed.payload as Reminder);
      await doc.ref.update({ status: "done", result: r, doneAt: new Date(deps.now()), leaseUntil: null });
      if (r === "sent") out.sent++;
      else out.skipped++;
    } catch (e) {
      const attempts = Number(claimed.attempts ?? 0) + 1;
      const backoff = 30_000 * 2 ** (attempts - 1);
      await doc.ref.update(
        attempts >= MAX_ATTEMPTS
          ? { status: "failed", attempts, lastError: String(e).slice(0, 300), leaseUntil: null }
          : { attempts, at: new Date(deps.now() + backoff), lastError: String(e).slice(0, 300), leaseUntil: null },
      );
      out.failed++;
    }
  }
  return out;
}

/** Re-reads non-final agreements at finalized commitment and refreshes the projection. */
export async function reconcileOpen(deps: Deps, limit = 200): Promise<number> {
  const open = await deps.db.collection("agreements").where("finalized", "==", false).limit(limit).get();
  let n = 0;
  for (const doc of open.docs) {
    const read = await readAgreement(deps, doc.id, "finalized").catch(() => null);
    if (read?.view) {
      await indexAgreement(deps, read);
      n++;
    }
  }
  return n;
}

/**
 * Deletes expired login nonces and market cache entries. Expiry is enforced in
 * code when they are read; this only keeps the collections small. It replaces
 * Firestore TTL policies, which need a billing-enabled project.
 */
export async function purgeExpiredDocs(deps: Deps, limit = 300): Promise<number> {
  let n = 0;
  for (const name of ["authNonces", "marketCache", "faucetStats"]) {
    const due = await deps.db.collection(name).where("expiresAt", "<=", new Date(deps.now())).limit(limit).get();
    if (due.empty) continue;
    const batch = deps.db.batch();
    due.docs.forEach((d) => batch.delete(d.ref));
    await batch.commit();
    n += due.size;
  }
  return n;
}

/** One cron tick: reminders, chain reconciliation, evidence retention and expired-document cleanup. */
export async function runCron(deps: Deps) {
  const tasks = await runDueTasks(deps);
  const reconciled = await reconcileOpen(deps);
  const purged = await purgeExpiredEvidence(deps);
  const expired = await purgeExpiredDocs(deps);
  return { tasks, reconciled, purged, expired };
}
