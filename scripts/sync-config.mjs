// Copies versioned environment config and the generated IDL into each consumer.
import { copyFileSync, existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const copies = [
  ["config/devnet.json", "functions/src/env/devnet.json"],
  ["idl/chebler.json", "functions/src/idl/chebler.json"],
  ["config/devnet.json", "android/app/src/main/assets/devnet.json"],
  ["idl/chebler.json", "android/app/src/main/assets/chebler_idl.json"],
  ["spec/golden/terms_v1.json", "android/app/src/test/resources/terms_v1.json"],
  ["spec/golden/evidence_policy_v1.json", "android/app/src/test/resources/evidence_policy_v1.json"],
  ["spec/golden/pda_v1.json", "android/app/src/test/resources/pda_v1.json"],
  ["spec/golden/tx_v1.json", "android/app/src/test/resources/tx_v1.json"],
  ["spec/golden/nonce_v1.json", "android/app/src/test/resources/nonce_v1.json"],
];
for (const [from, to] of copies) {
  mkdirSync(dirname(join(root, to)), { recursive: true });
  copyFileSync(join(root, from), join(root, to));
}
// Recorded devnet scenarios -> the app's Scenarios tab (addresses only; the app reads state live from chain).
const runs = join(root, "scenarios/runs");
const order = ["approved-claim", "silent-sponsor", "disputed-job", "reviewer-timeout", "cancel"];
const recorded = existsSync(runs)
  ? readdirSync(runs).filter((f) => f.endsWith(".json")).map((f) => JSON.parse(readFileSync(join(runs, f), "utf8")))
      .filter((r) => order.includes(r.scenario)).sort((a, b) => order.indexOf(a.scenario) - order.indexOf(b.scenario))
      .map((r) => ({ scenario: r.scenario, agreement: r.agreement, outcome: r.outcome, steps: r.steps.map((s) => s.step), finalSignature: r.steps.at(-1)?.signature }))
  : [];
writeFileSync(join(root, "android/app/src/main/assets/scenarios.json"), JSON.stringify(recorded, null, 2) + String.fromCharCode(10));
console.log(`synced ${copies.length} files and ${recorded.length} scenarios`);
