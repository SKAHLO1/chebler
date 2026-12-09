import { onRequest } from "firebase-functions/v2/https";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { onTaskDispatched } from "firebase-functions/v2/tasks";
import { defineSecret } from "firebase-functions/params";
import { getFunctions } from "firebase-admin/functions";
import { createApp } from "./app";
import { defaultDeps, type TaskQueue } from "./deps";
import { deliverReminder, type Reminder } from "./tasks/reminders";
import { indexAgreement, readAgreement } from "./chain/indexer";
import { purgeExpiredEvidence } from "./tasks/retention";

/** API credentials live in Secret Manager, never in source or the APK. */
const COINGECKO_API_KEY = defineSecret("COINGECKO_API_KEY");
const QUOTE_API_KEY = defineSecret("QUOTE_API_KEY");
const REGION = "us-central1";
const SERVICE_ACCOUNT = process.env.CHEBLER_FUNCTIONS_SA; // least-privilege SA, see docs/deployment.md

const cloudTasks: TaskQueue = {
  async enqueue(name, payload, scheduleAt) {
    const queue = getFunctions().taskQueue(`locations/${REGION}/functions/reminder`);
    try {
      await queue.enqueue(payload, { id: name, scheduleTime: scheduleAt, dispatchDeadlineSeconds: 120 });
      return "created";
    } catch (e: unknown) {
      if (String((e as { code?: string })?.code).includes("task-already-exists")) return "exists";
      throw e;
    }
  },
};

function deps() {
  return defaultDeps({
    tasks: cloudTasks,
    secrets: { coingeckoKey: () => COINGECKO_API_KEY.value() || undefined, quoteKey: () => QUOTE_API_KEY.value() || undefined },
  });
}

let app: ReturnType<typeof createApp> | undefined;

export const api = onRequest(
  { region: REGION, secrets: [COINGECKO_API_KEY, QUOTE_API_KEY], cors: false, maxInstances: 10, serviceAccount: SERVICE_ACCOUNT },
  (req, res) => {
    app ??= createApp(deps());
    app(req, res);
  },
);

/** Idempotent reminder delivery; retries re-read chain before every send. */
export const reminder = onTaskDispatched(
  { region: REGION, retryConfig: { maxAttempts: 5, minBackoffSeconds: 30 }, rateLimits: { maxConcurrentDispatches: 6 }, serviceAccount: SERVICE_ACCOUNT },
  async (req) => {
    await deliverReminder(deps(), req.data as Reminder);
  },
);

/** Reconcile non-terminal and recently settled agreements against finalized chain state. */
export const reconcile = onSchedule({ region: REGION, schedule: "every 5 minutes", serviceAccount: SERVICE_ACCOUNT }, async () => {
  const d = deps();
  const open = await d.db.collection("agreements").where("finalized", "==", false).limit(200).get();
  for (const doc of open.docs) {
    const read = await readAgreement(d, doc.id, "finalized").catch(() => null);
    if (read?.view) await indexAgreement(d, read);
  }
});

/** Evidence retention: delete files the retention policy no longer covers. */
export const purgeEvidence = onSchedule({ region: REGION, schedule: "every day 03:00", serviceAccount: SERVICE_ACCOUNT }, async () => {
  const n = await purgeExpiredEvidence(deps());
  console.log(`evidence retention: deleted ${n} files`);
});
