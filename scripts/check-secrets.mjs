// Fails if tracked files (or a built APK, when given) contain private keys,
// keypair arrays, seed phrases, service-account JSON or env files.
// Usage: node scripts/check-secrets.mjs [path/to/app.apk]
import { execFileSync } from "node:child_process";
import { readFileSync, existsSync } from "node:fs";
import { join, resolve } from "node:path";

const repo = resolve(import.meta.dirname, "..");
const files = execFileSync("git", ["ls-files", "-z"], { cwd: repo }).toString().split("\0").filter(Boolean);

const rules = [
  ["solana keypair array", /\[\s*(\d{1,3}\s*,\s*){63}\d{1,3}\s*\]/],
  ["PEM private key", /-----BEGIN [A-Z ]*PRIVATE KEY-----/],
  ["service account JSON", /"type"\s*:\s*"service_account"/],
  ["private_key field", /"private_key(_id)?"\s*:/],
  ["CoinGecko key value", /CG-[A-Za-z0-9]{20,}/],
  ["Google API key", /AIza[0-9A-Za-z_-]{35}/],
  ["mnemonic-like phrase", /\b(?:[a-z]{3,8}\s){11}[a-z]{3,8}\b(?=\s*["'\n])/],
];
const badNames = [/(^|\/)\.env$/, /(^|\/)\.env\.(?!example)/, /google-services\.json$/, /\.(jks|keystore|p12|pem)$/, /keypair.*\.json$/i, /id\.json$/];

const problems = [];
for (const f of files) {
  if (badNames.some((r) => r.test(f))) problems.push(`${f}: forbidden file name`);
  const p = join(repo, f);
  if (!existsSync(p) || /\.(png|jpg|webp|jar|so|lock)$/.test(f)) continue;
  const text = readFileSync(p, "latin1");
  for (const [name, re] of rules) if (re.test(text)) problems.push(`${f}: ${name}`);
}

// Optional APK scan using `unzip` (reads every entry, including dex and assets).
const apk = process.argv[2];
if (apk) {
  const names = execFileSync("unzip", ["-Z1", apk], { maxBuffer: 1 << 26 }).toString().split(/\r?\n/).filter(Boolean);
  for (const name of names) {
    if (badNames.some((r) => r.test(name))) problems.push(`APK ${name}: forbidden file name`);
    if (/\.(png|webp|so|arsc)$/.test(name)) continue;
    const text = execFileSync("unzip", ["-p", apk, name], { maxBuffer: 1 << 28 }).toString("latin1");
    for (const [rn, re] of rules) if (re.test(text)) problems.push(`APK ${name}: ${rn}`);
  }
  console.log(`scanned ${names.length} APK entries`);
}

if (problems.length) { console.error("Secret scan FAILED:\n" + problems.join("\n")); process.exit(1); }
console.log(`secret scan passed: ${files.length} tracked files${apk ? " + APK" : ""}`);
