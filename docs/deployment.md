# Deployment, authorities and retention

## Devnet program (deployed)

| Item | Value |
|---|---|
| Cluster | devnet |
| Program ID | `9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY` |
| ProgramData | `H2PCFaKb2ejVKtqSQUN345rS83WUrxXwT65t8UfeycBz` |
| Deploy signature | `3jWbDEG8uZMSLdcHgTd89SFRZYwwiKMUn94fe4XFpfBJTSS5d8RFZYaYgNNVM3vJn1baECL9be54hj2aHv4n2x1z` (slot 531007268) |
| Build | `chebler.so` sha256 `d0455a7a93cbb83c794e798fd6feac4fc96a7f0999983af5c48f90e4e6f8ae1b` (Anchor 1.2.2, Agave 4.4.2) |
| Upgrade authority | `7T6jtaKdY1UDeUvbkVZubJDuU8BPdwgqutcdqMz7GQKS` |
| Config admin | `7T6jtaKdY1UDeUvbkVZubJDuU8BPdwgqutcdqMz7GQKS` |
| Config account | `2aJ4ADAn42cAuAaXCrydHf8HW3BQB9BD8TjvxpiGajbw` |

### Test mint mappings (`config/devnet.json`)

| Role | Devnet test mint | Decimals | Mainnet reference (market data only) |
|---|---|---|---|
| stable | tUSDC `AU4ZhqVB8aLni4Z61VGB3nWW4aaZfphVG6MnFNrb1Atm` | 6 | USDC `EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v` |
| project | tJUP `D4owENzwbuCvPxPpEnqwDqZofV3Xq9B9NHB3rhgVSARZ` | 6 | JUP `JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN` |

Both are classic SPL mints with no freeze authority, allowlisted in the Config account. `npm --prefix scripts run verify:mappings` re-checks decimals, freeze authority and allowlist against decoded chain accounts.

## Upgrade authority

- The program is upgradeable on devnet so fixes can ship during the milestone. The upgrade authority is a single operator key kept outside the repository.
- The upgrade authority can replace program code, which means it could change settlement rules for open agreements. Users should treat devnet agreements accordingly.
- Before any mainnet use: move upgrade authority to a multisig with a published timelock, or make the program immutable (`solana program set-upgrade-authority --final`), and publish a verifiable build.
- The config admin can only add allowlisted mints. It cannot touch vaults, agreements or payouts; every instruction checks the agreement's stored mints and parties.

## Keys that exist and where they live

| Key | Purpose | Location |
|---|---|---|
| Deployer / upgrade authority / config admin | deploy, `init_config`, `add_mint` | operator machine, outside repo |
| Program keypair | fixes the program ID | operator machine, outside repo |
| Test mint authority | mints **test** tokens through the faucet | `CHEBLER_KEYS_DIR` on operator machine |
| Demo role wallets (sponsor, contributor, reviewer, anyone) | scripted scenarios only | `CHEBLER_KEYS_DIR`, generated per machine |

None of these ship in the APK or the Functions bundle; `node scripts/check-secrets.mjs <apk>` checks source and APK. No backend key can act as sponsor, contributor or reviewer: payouts need the party's own wallet signature, except the permissionless fallback/refund paths, which can only pay the agreed accounts.

## Firebase (awaiting developer credentials)

Functions, rules and Hosting are built and tested on the emulators; deployment needs a Firebase project on the Blaze plan. Steps:

1. `firebase use --add <project-id>`.
2. Create a least-privilege service account, e.g. `chebler-functions@<project>.iam.gserviceaccount.com`, with only: `roles/datastore.user`, `roles/storage.objectAdmin` on the evidence bucket, `roles/firebaseauth.admin` (custom tokens), `roles/iam.serviceAccountTokenCreator` on itself (token signing), `roles/cloudtasks.enqueuer`, `roles/secretmanager.secretAccessor` on the two secrets. Export its email as `CHEBLER_FUNCTIONS_SA` at deploy time. Do not download a key file for it.
3. Secrets: `firebase functions:secrets:set COINGECKO_API_KEY` and `firebase functions:secrets:set QUOTE_API_KEY` (leave the quote key empty for the keyless Jupiter endpoint).
4. `firebase deploy --config firebase.json --only functions,firestore,storage,hosting`.
5. Build the app with `-Pchebler.apiBaseUrl=https://<host>/api` and the public Firebase web config values (see `.env.example`).
6. App links: publish `firebase/hosting/.well-known/assetlinks.json` with the SHA-256 of your release signing certificate on the domain in `authDomain` (`chebler.app` by default; change `authDomain` and the manifest intent filters if you use another domain). Seeker Connect's `DappIdentity.uri` uses the same domain.

Without a deployed API the app still works for everything the chain decides: open by address, read state, verify, and sign claims, fallback, refunds, withdrawals, rulings and cancellation with the local IDL builder. Offers, counters, evidence upload, market data and push need the API.

## Evidence retention

- Files are staged privately under `evidence/<agreement>/<evidenceId>`; only agreement members can read them, nobody can list or write through the client SDK.
- Accepted types: PDF, ZIP, PNG, JPEG, plain text; at most 25 MiB. The checksum is verified server-side before the digest is offered for signing.
- Retention: 180 days after the agreement closes (`evidencePolicy.retentionDays`), then files are deleted. The terms hash commits to this policy, and the app shows it before upload.
- The SHA-256 digests stored on chain are permanent; deleting the file does not change them.
- Do not upload personal data you are not allowed to share with the other parties and the reviewer.
