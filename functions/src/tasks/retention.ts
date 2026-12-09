import type { Deps } from "../deps";

/**
 * Deletes evidence files once an agreement has been closed for the retention
 * period the terms committed to. Onchain digests are untouched; metadata keeps
 * the digest and is marked deleted so the app can explain why a file is gone.
 * Idempotent: a re-run skips agreements already purged and files already gone.
 */
export async function purgeExpiredEvidence(deps: Deps, limit = 100): Promise<number> {
  const due = await deps.db.collection("agreements")
    .where("evidencePurged", "==", false)
    .where("purgeAfter", "<=", new Date(deps.now()))
    .limit(limit).get();
  let files = 0;
  for (const a of due.docs) {
    const evidence = await a.ref.collection("evidence").get();
    for (const e of evidence.docs) {
      const d = e.data();
      if (d.status === "deleted") continue;
      await deps.evidence.delete(d.path);
      if (d.stagingPath) await deps.evidence.delete(d.stagingPath);
      await e.ref.update({ status: "deleted", deletedAt: new Date(deps.now()) });
      files++;
    }
    await a.ref.update({ evidencePurged: true, evidencePurgedAt: new Date(deps.now()) });
  }
  return files;
}
