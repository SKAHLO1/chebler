import type { Deps } from "../deps";
import type { AgreementView } from "../chain/program";
import { availableActions } from "../chain/program";

/**
 * Reminders are scheduled with deterministic task names so re-indexing the same
 * state never duplicates them. Every send re-reads chain first.
 */
export interface Reminder {
  name: string;
  agreement: string;
  event: "accept_due" | "deliver_due" | "review_due" | "dispute_due" | "claim_ready" | "fallback_ready";
  at: number; // unix seconds
  roles: ("sponsor" | "contributor" | "reviewer")[];
  stateNonce: number;
}

const LEAD = 30 * 60; // remind 30 minutes before a deadline when possible

export function plannedReminders(a: AgreementView): Reminder[] {
  const mk = (event: Reminder["event"], deadline: number, roles: Reminder["roles"], lead = true): Reminder => {
    const at = lead ? Math.max(deadline - LEAD, deadline - Math.floor((deadline - nowFloor(a)) / 2)) : deadline;
    return { name: `${a.address}-${event}-${deadline}-n${a.stateNonce}`, agreement: a.address, event, at, roles, stateNonce: a.stateNonce };
  };
  switch (a.state) {
    case "Funded":
      return [mk("accept_due", a.acceptDeadline, ["contributor"])];
    case "Active":
      return [mk("deliver_due", a.deliverDeadline, ["contributor"])];
    case "InReview":
      return [mk("review_due", a.reviewDue, ["sponsor"]), mk("claim_ready", a.reviewDue, ["contributor"], false)];
    case "Disputed":
      return [mk("dispute_due", a.disputeDue, ["reviewer"]), mk("fallback_ready", a.disputeDue, ["contributor", "sponsor"], false)];
    case "Claimable":
      return [{ name: `${a.address}-claim_ready-n${a.stateNonce}`, agreement: a.address, event: "claim_ready", at: 0, roles: ["contributor"], stateNonce: a.stateNonce }];
    default:
      return [];
  }
}

function nowFloor(a: AgreementView): number {
  return Math.max(a.createdAt, a.acceptedAt, a.submittedAt, a.disputedAt);
}

/** Cloud Tasks names allow [A-Za-z0-9_-]; base58 and digits fit. */
export function taskId(name: string): string {
  return name.replace(/[^A-Za-z0-9_-]/g, "_").slice(0, 500);
}

export async function scheduleReminders(deps: Deps, a: AgreementView): Promise<void> {
  for (const r of plannedReminders(a)) {
    const at = new Date(Math.max(r.at * 1000, deps.now()));
    await deps.tasks.enqueue(taskId(r.name), { ...r }, at);
  }
}

/** Whether a reminder still applies given fresh chain state and chain time. */
export function stillRelevant(r: Reminder, fresh: AgreementView, nowSec: number): boolean {
  if (fresh.stateNonce !== r.stateNonce) return false;
  const acts = availableActions(fresh, nowSec);
  switch (r.event) {
    case "accept_due":
      return acts.contributor.includes("accept");
    case "deliver_due":
      return acts.contributor.includes("submit");
    case "review_due":
      return acts.sponsor.includes("approve");
    case "dispute_due":
      return acts.reviewer.includes("rule");
    case "claim_ready":
      return acts.contributor.includes("claim");
    case "fallback_ready":
      return acts.anyone.includes("fallback");
  }
}

/** Handle one reminder: reconcile with chain, dedupe, then minimal FCM payloads. */
export async function deliverReminder(deps: Deps, r: Reminder): Promise<"sent" | "skipped" | "duplicate"> {
  const { readAgreement, indexAgreement } = await import("../chain/indexer");
  const read = await readAgreement(deps, r.agreement, "confirmed");
  if (!read.view) return "skipped";
  await indexAgreement(deps, read);
  if (!stillRelevant(r, read.view, Math.floor(deps.now() / 1000))) return "skipped";
  // Dedupe: create() fails if this reminder was already sent (repeated task delivery).
  try {
    await deps.db.collection("notifications").doc(taskId(r.name)).create({ ...r, sentAt: new Date(deps.now()) });
  } catch {
    return "duplicate";
  }
  const wallets = r.roles.map((role) => read.view![role]);
  for (const w of wallets) {
    const devices = await deps.db.collection("users").doc(w).collection("devices").where("optedIn", "==", true).get();
    for (const d of devices.docs) {
      // Minimal payload: no amounts, names or file details; the app re-reads chain.
      await deps.messaging
        .send({ token: d.data().token, data: { kind: "agreement_update", agreement: r.agreement, event: r.event } })
        .catch(async (e) => {
          if (String(e?.code).includes("registration-token-not-registered")) await d.ref.delete();
        });
    }
  }
  return "sent";
}
