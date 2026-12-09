# Chebler

Work paid in project tokens, with a funded stablecoin alternative. A sponsor funds **both** a project-token reserve and a stablecoin reserve into program-controlled vaults; the contributor delivers and then claims exactly one of them. A named reviewer resolves disputes, and every deadline is enforced by the Solana program clock.

**Devnet only. All assets are test tokens with no monetary value.**

| Piece | Path | Stack |
|---|---|---|
| Program | `programs/chebler` | Rust, Anchor 1.2.2 (`solana-v4`), Agave 4.4.2 |
| Program tests | `tests/program-tests` | LiteSVM 0.18.3 |
| API | `functions/` | TypeScript, Express (Node 22): standalone server on Render, or Firebase Functions v2 |
| Rules and indexes | `firebase/` | Firestore, Storage, Hosting |
| Android app | `android/` | Kotlin, Jetpack Compose, Material 3, Navigation Compose, Seeker Connect (MWA) |
| Devnet scripts | `scripts/` | `@solana/web3.js` 1.99.0, `@anchor-lang/core` 1.2.2, `@solana/spl-token` 0.4.15 |
| Canonical encoding | `spec/` | shared golden vectors for Rust, TS, Kotlin and Python |

## Devnet deployment

| | |
|---|---|
| Program ID | [`9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY`](https://explorer.solana.com/address/9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY?cluster=devnet) |
| Config account | `2aJ4ADAn42cAuAaXCrydHf8HW3BQB9BD8TjvxpiGajbw` |
| Upgrade authority | `7T6jtaKdY1UDeUvbkVZubJDuU8BPdwgqutcdqMz7GQKS` |
| tUSDC (stable, 6 dp) | `AU4ZhqVB8aLni4Z61VGB3nWW4aaZfphVG6MnFNrb1Atm` → references mainnet USDC |
| tJUP (project, 6 dp) | `D4owENzwbuCvPxPpEnqwDqZofV3Xq9B9NHB3rhgVSARZ` → references mainnet JUP |

Market data (CoinGecko, quotes) always uses the **mainnet reference** mint; settlement always uses the **devnet test** mint. See [docs/deployment.md](docs/deployment.md) for upgrade authority, key custody, Firebase deployment and evidence retention.

## Recorded devnet scenarios

Each was replayed with three independent wallets (sponsor, contributor, reviewer) plus a stranger for permissionless steps. Full records, including every signature and before/after balances, are in [`scenarios/runs/`](scenarios/runs).

| Scenario | Agreement | Outcome | Final signature |
|---|---|---|---|
| Approved claim | [`5nkxG7…nw4s`](https://explorer.solana.com/address/5nkxG7GAHNTk8cwD1QA32pYv5f6fWFjecufmT8gjnw4s?cluster=devnet) | Contributor claims 600 tUSDC; 10,000 tJUP returns to sponsor | [`45hzv6…yeqK`](https://explorer.solana.com/tx/45hzv6hxFAxN3i7q6gUWmGoMaAcBY7hR8f6s64hqTwQNJYoyTJ8NEzBnKcVMukCZ8TuEjsEUpQTSzCXAVXKPyeqK?cluster=devnet) |
| Silent sponsor | [`EWZefZ…16bY`](https://explorer.solana.com/address/EWZefZecUHo12ddQhgVwZpdRffrHJNJLcJMxRdMs16bY?cluster=devnet) | Review window lapses; contributor claims 10,000 tJUP | [`5a5HL6…XoSM`](https://explorer.solana.com/tx/5a5HL6GyEa7h6CKsX3GsNtZW3WwVuDoi5MxjQdD6BQD3mc28YLtAFSCJqxMmy9uvKcgxWjUj6jVSmygg9EWDXoSM?cluster=devnet) |
| Disputed job | [`GX6wyt…vhR`](https://explorer.solana.com/address/GX6wytTXms2YHGdBM96Gz6NPQ5nok2wrC68BKEhivAhR?cluster=devnet) | Sponsor disputes, reviewer rules for contributor, contributor claims tJUP | [`UBuWRJ…Y3h`](https://explorer.solana.com/tx/UBuWRJWpawNc9UHxhwWTwqCjhVeMpbvjoEEL1qnTEhESEzZbofrZwfQMvh77ZgVjvuQ7EPQHPGnxaDFK13iUY3h?cluster=devnet) |
| Reviewer timeout | [`NtYMpa…h4P`](https://explorer.solana.com/address/NtYMpajJDumZzwCfckR44Lr7L2KTwQC3EVX4oWHeh4P?cluster=devnet) | Reviewer silent; anyone executes fallback: 250 tUSDC to contributor, rest to sponsor | [`K7Huh…Qvq2`](https://explorer.solana.com/tx/K7HuhAZQhgGeHRWd11eqSqUeLLtRLfYCKcAu1kDmMiaqMaPefvJmqoZcuAmf6DWbX657A59Z7kn34iEGGY9Qvq2?cluster=devnet) |
| Mutual cancel | [`i8tCiy…H4i`](https://explorer.solana.com/address/i8tCiydrPKX2TWqPPU5kSaWg8n9LKnFbevk5mmZhH4i?cluster=devnet) | Both parties approve; both reserves return to sponsor | [`xKEMHL…6nf`](https://explorer.solana.com/tx/xKEMHLuRd76M7NtG43EtfZLwrTMjq2pbGAbX8STN8xKxmYw6VbCzGdyGKEzZ4ewjftXqGTcd3RHwJHpbTp6e6nf?cluster=devnet) |

Review and dispute windows were compressed to 60 seconds by agreeing short durations at creation. The program clock is never bypassed; the scripts wait for chain time.

## Quick start

Prerequisites: Node 22, JDK 17+, Android SDK (compileSdk 37), and for the program a Linux/WSL box with Rust 1.100+, Agave 4.4.2 and Anchor CLI 1.2.2. Copy `.env.example` to `.env` and fill in what you need; never commit it.

```bash
# scripts and golden vectors
npm --prefix scripts ci
npm --prefix functions ci
```

### Run the tests

| Suite | Command | Count |
|---|---|---|
| Program (LiteSVM) | `cargo build-sbf --manifest-path programs/chebler/Cargo.toml && cargo test --manifest-path tests/program-tests/Cargo.toml` | 35 |
| API unit | `npm --prefix functions test` | 27 |
| API + rules on emulators | `npm --prefix functions run test:rules` (needs Firebase CLI and Java) | 20 |
| Android JVM | `cd android && ./gradlew :app:testDebugUnitTest` | 31 |
| Android instrumented | `cd android && ./gradlew :app:connectedDebugAndroidTest` (emulator or device) | 4 |
| Mapping check | `npm --prefix scripts run verify:mappings` | live devnet |
| Secret scan | `node scripts/check-secrets.mjs android/app/build/outputs/apk/debug/app-debug.apk` | repo + APK |

What they cover:
- **Program:** every outcome's happy path; authority changes rejected; exact time boundaries; silent review; both rulings; missed reviewer; expired acceptance and delivery; two-party cancellation; wrong signer, mint or vault; duplicate claim; unsolicited vault deposits; dispute versus claim races; full balance conservation after every terminal outcome.
- **Emulators:** role isolation for drafts, files and evidence; upload failure and retry; stale index recovery; single-use login nonce; denied edits to signed terms; repeated tasks and notification dedupe; evidence retention purge.
- **Android:** wallet cancel and resume; process death with a pending signature; offline cached snapshot; stale or missing market data; denied notifications; uploaded-but-unsigned delivery; transaction verification against redirected payouts and extra instructions; accessibility labels and 48 dp targets; 200% font scale.

### Build and install the app

```bash
cd android
./gradlew :app:installDebug                       # chain-only mode, no API
./gradlew :app:installDebug -Pchebler.apiBaseUrl=https://<host>/api \
  -Pchebler.firebaseWebApiKey=... -Pchebler.firebaseProjectId=... \
  -Pchebler.firebaseAppId=... -Pchebler.firebaseSenderId=...
```

To sign transactions on an emulator, install a devnet-capable MWA wallet (for example the Solana Mobile fake wallet or a test build of a production wallet), then use **Connect wallet**.

### Devnet setup (operators only)

```bash
# deploy (from Linux/WSL, keys outside the repo)
solana program deploy target/deploy/chebler.so --program-id <program-keypair> --upgrade-authority <deployer> --url devnet
# config account, test mints, allowlist, mapping check — idempotent
ADMIN_KEYPAIR=<deployer.json> npm --prefix scripts run setup:devnet
# demo role wallets (kept in CHEBLER_KEYS_DIR) + test assets for the sponsor
ADMIN_KEYPAIR=<deployer.json> npm --prefix scripts run seed
# test tokens for any wallet (capped per request)
ADMIN_KEYPAIR=<deployer.json> npm --prefix scripts run faucet -- <wallet> --project 20000 --stable 1500
# replay a scenario with a fresh offer ID
ADMIN_KEYPAIR=<deployer.json> npm --prefix scripts run scenario -- approved-claim   # silent-sponsor | disputed-job | reviewer-timeout | cancel
```

**Fee SOL:** request devnet SOL at <https://faucet.solana.com> (GitHub sign-in raises the limit) or with `solana airdrop 1 <address> --url devnet`. The scripts top up demo wallets from the admin so the public faucet is only needed once. Devnet can be reset; rerun `setup:devnet -- --new-mints` and `seed` afterwards.

## Judge walkthrough (about 10 minutes)

1. **Install** the debug APK and open it. The bottom bar has **Offers** (inspection and terms), **Workroom** (funding through settlement) and **Scenarios** (recorded devnet agreements). Everything works without a wallet: *Open agreement by address* reads the program account directly from devnet.
2. **Inspect a settled agreement.** Open the **Scenarios** tab and pick *Reviewer timeout* (or open `NtYMpajJDumZzwCfckR44Lr7L2KTwQC3EVX4oWHeh4P` by address). The app decodes it from chain, shows the outcome *Fallback Paid*, the parties, digests, a timeline in local time and UTC, the two actual transfers, and a direct Explorer link with `cluster=devnet`.
3. **Try a live job as contributor.** Connect your wallet, copy its address, then ask an operator to run `npm --prefix scripts run scenario -- judge --contributor <your address>`. It prints an agreement funded with both reserves and awaiting your acceptance. Open it by address, verify both vault balances, and tap **Accept**. The signature preview names the network, program, action, fee payer and amounts before the wallet opens.
4. **Deliver and claim.** Submit a file (the digest goes on chain), then wait for the sponsor or let the review window lapse. Claim either tUSDC or tJUP. The receipt shows the confirmed signature and both transfers.
5. **Resilience checks.** Kill the app while the wallet is open, reopen it, and the pending signature is re-tracked rather than resent. Turn on airplane mode, and the last snapshot stays readable with an offline banner. Deny notifications, and the app keeps working with a note in Settings.

Screenshots: [`docs/screenshots/`](docs/screenshots).

## Security notes

- No real credentials, mint authorities, seed phrases, signing keys or service-account files are in source or the APK (`scripts/check-secrets.mjs`).
- The app verifies every server-prepared transaction against a locally built instruction (program, data, ordered accounts, signer set, writable set) before the wallet opens. Claims, fallback, refunds, withdrawal, rulings and cancellation can be built locally from the IDL when the API is unavailable.
- Firebase never decides entitlement: the projection is rebuildable from chain and never accepts a client-declared "paid" flag.
- API keys (CoinGecko, quote provider) live in Secret Manager.

## Versions

Scaffolded with `npx solana-mobile@latest create` (CLI 0.6.0, template `kotlin-compose-minimal`). Resolved: Seeker Connect 0.2.0, AGP 9.3.2, Kotlin 2.4.10, Gradle 9.7.1, compileSdk/targetSdk 37, minSdk 26, Compose BOM 2026.08.00. Lockfiles are committed for `functions/`, `scripts/` and Cargo.

## Awaiting developer credentials

- **Hosting accounts** for the API: a Firebase project on the free Spark plan (Auth, Firestore, FCM, Hosting), a Render web service and a Backblaze B2 bucket, all on free tiers, or a Firebase Blaze project instead. Everything is tested on the emulators; step-by-step setup for both is in [docs/deployment.md](docs/deployment.md).
- **CoinGecko Analyst API key** for live market data, stored with `firebase functions:secrets:set COINGECKO_API_KEY`.
- **Release signing key** and its SHA-256 in `firebase/hosting/.well-known/assetlinks.json` for verified app links.
- **Real-wallet signing on devnet:** the app is built for it; connect-and-sign with a wallet APK has not yet been run end to end.

Market figures in the prototype and mockups are illustrative; recorded scenario amounts above are real devnet test-token transfers.
