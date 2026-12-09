// Copies versioned environment config and the generated IDL into each consumer.
import { copyFileSync, mkdirSync } from "node:fs";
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
];
for (const [from, to] of copies) {
  mkdirSync(dirname(join(root, to)), { recursive: true });
  copyFileSync(join(root, from), join(root, to));
}
console.log(`synced ${copies.length} files`);
