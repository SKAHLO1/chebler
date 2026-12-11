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

## API and Firebase

The API is one Express app (`functions/src/app.ts`) with two entry points:

| | Free hosting (default) | Firebase Blaze |
|---|---|---|
| Entry point | `functions/src/server.ts` on Render | `functions/src/index.ts` on Cloud Functions v2 |
| Firebase plan | Spark (free): Auth, Firestore, FCM, Hosting | Blaze: adds Functions, Storage, Cloud Tasks, Secret Manager |
| Evidence files | S3-compatible private bucket (Backblaze B2) | Firebase Storage |
| Reminders and reconciliation | Firestore `tasks` queue, run by `POST /internal/cron` every 10 min from GitHub Actions | Cloud Tasks and Cloud Scheduler |
| API secrets | Render environment variables | Secret Manager |

Both entry points use the same routes, rules and idempotency: reminders are deduplicated by task name and notification ID, and every send re-reads chain first. Without a deployed API, the app still covers everything the chain decides: opening agreements by address, reading state, verifying, and signing claims, fallback, refunds, withdrawals, rulings and cancellation through the local IDL builder. Offers, counter-offers, evidence upload, market data and push notifications need the API.

### Free hosting: Firebase Spark + Render + Backblaze B2

**1. Firebase project (console.firebase.google.com, stay on Spark)**
1. Create the project and note its project ID.
2. Build → Authentication → Get started. The API issues custom tokens after verifying the wallet signature. Also enable the Email/Password and Google providers for the app's home screen (see "App sign-in and demo video").
3. Build → Firestore Database → Create database, production mode.
4. Project settings → Add app → Android, package `app.chebler1.devnet`, with the SHA-1 and SHA-256 of your signing key(s). Download `google-services.json` (never commit it) and copy four values into Gradle properties: `client[0].api_key[0].current_key` → `chebler.firebaseWebApiKey`, `client[0].client_info.mobilesdk_app_id` → `chebler.firebaseAppId`, `project_info.project_number` → `chebler.firebaseSenderId`, `project_info.project_id` → `chebler.firebaseProjectId`.
5. From the repo: `firebase use --add`, then `firebase deploy --only firestore,hosting`. This deploys the Firestore rules and indexes, plus Hosting for `.well-known/assetlinks.json`.

**2. Service account for the API (Google Cloud console, same project)**
1. IAM & Admin → Service Accounts → Create `chebler-api`, with roles **Cloud Datastore User**, **Firebase Authentication Admin** and **Firebase Cloud Messaging API Admin**, and nothing else.
2. Open it → Keys → Add key → JSON. The file holds a private key: paste its contents into Render (below), then delete the local file. Never commit it or put it in the app.

**3. Evidence bucket (backblaze.com, free tier: 10 GB)**
1. Create a **private** bucket, e.g. `chebler-evidence-<suffix>`. Its page shows the S3 endpoint, e.g. `s3.us-west-004.backblazeb2.com`; the region is the middle part (`us-west-004`).
2. Lifecycle settings → **Keep only the last version of the file**, so deleted evidence does not linger as hidden versions.
3. Application Keys → Add a new key restricted to that bucket with read and write access. You get a keyID and an applicationKey; the applicationKey is shown only once.

Any S3-compatible store works (Cloudflare R2, Supabase Storage, MinIO): set the same five `EVIDENCE_S3_*` values.

**4. Render (render.com, free web service)**
1. New → Blueprint → connect the GitHub repository. Render reads `render.yaml` and creates `chebler-api`.
2. Fill in the secret variables it asks for:

| Variable | Value |
|---|---|
| `FIREBASE_SERVICE_ACCOUNT` | the service account JSON from step 2 (raw or base64) |
| `COINGECKO_API_KEY` | your CoinGecko key |
| `QUOTE_API_KEY` | leave empty for the keyless Jupiter endpoint |
| `EVIDENCE_S3_ENDPOINT` | `https://s3.us-west-004.backblazeb2.com` (your bucket's endpoint) |
| `EVIDENCE_S3_REGION` | `us-west-004` |
| `EVIDENCE_S3_BUCKET` | the bucket name |
| `EVIDENCE_S3_ACCESS_KEY_ID` | the B2 keyID |
| `EVIDENCE_S3_SECRET_ACCESS_KEY` | the B2 applicationKey |

`CRON_SECRET` is generated by Render. Check `https://<service>.onrender.com/health` once the deploy finishes.

The free instance sleeps after 15 minutes without traffic, and the first request after that takes up to a minute. The 10-minute cron usually keeps it awake, which uses about 744 of the 750 free instance hours each month.

**5. Cron (GitHub repository settings → Secrets and variables → Actions)**
1. Secret `CRON_SECRET`: copy the value from Render's Environment tab.
2. Variable `API_BASE_URL`: `https://<service>.onrender.com`.
3. Actions → api-cron → Run workflow once to check it; afterwards it runs every 10 minutes. Scheduled workflows are free on public repositories. On a private repository each run counts as at least a minute, which goes past the free allowance, so call the same endpoint from a free scheduler such as cron-job.org instead (POST, header `Authorization: Bearer <CRON_SECRET>`).

**6. App build**: set `chebler.apiBaseUrl=https://<service>.onrender.com` with the four Firebase values in `~/.gradle/gradle.properties`.

### Firebase Blaze

1. `firebase use --add <project-id>` and switch the project to Blaze.
2. Create a least-privilege service account, e.g. `chebler-functions@<project>.iam.gserviceaccount.com`, with only: `roles/datastore.user`, `roles/storage.objectAdmin` on the evidence bucket, `roles/firebaseauth.admin` (custom tokens), `roles/iam.serviceAccountTokenCreator` on itself (token signing), `roles/cloudtasks.enqueuer`, `roles/secretmanager.secretAccessor` on the two secrets. Export its email as `CHEBLER_FUNCTIONS_SA` at deploy time. Do not download a key file for it.
3. Secrets: `firebase functions:secrets:set COINGECKO_API_KEY` and `firebase functions:secrets:set QUOTE_API_KEY` (a single space for the keyless Jupiter endpoint).
4. `firebase deploy --only functions,firestore,storage,hosting`.
5. Build the app with `-Pchebler.apiBaseUrl=https://us-central1-<project>.cloudfunctions.net/api` and the Firebase values above.

### App sign-in and demo video

The app opens on a home screen with the demo video and sign-in, using Google or email and password. Behind the scenes it uses Firebase Authentication over its REST API. An account only opens the app: the API and Firestore rules still accept only wallet-bound sessions, and the wallet signs every agreement and payout. Signing out also disconnects the wallet on that device. No account token is stored on the phone.

1. Firebase console → Authentication → Sign-in method: enable **Email/Password** and **Google**. These are free on Spark.
2. Expand the Google provider and copy **Web client ID**. Set it as the Gradle property `chebler.googleWebClientId`. If it's empty, the Google button is hidden.
3. Add the SHA-1 of every key that signs the app (debug and release) under Project settings → Android app. Google sign-in fails on builds signed with a key that isn't listed.
4. Background video: `android/app/src/main/res/raw/cb_home_orbit.mp4` (1080×1920 H.264, 12-second silent loop, about 5 MB) fills the home screen behind the title and sign-in card. `drawable-nodpi/cb_home_orbit_poster.webp` is its first frame and shows until playback starts. The video loops while the screen is visible, pauses in the background, has a pause button, and stays on the still frame when animations are turned off. To replace it, keep the same file name and a portrait frame with the objects in the upper middle.

If `chebler.firebaseWebApiKey` is empty, the build skips the home screen.

### App links

Publish `firebase/hosting/.well-known/assetlinks.json` with the SHA-256 of your release signing certificate on the domain in `authDomain` (`chebler.app` by default; change `authDomain` and the manifest intent filters if you use another domain, such as `<project-id>.web.app`). Seeker Connect's `DappIdentity.uri` uses the same domain.

## Evidence retention

- The client uploads once, through a 15-minute signed URL, to a private staging key `agreements/<agreement>/staging/<evidenceId>`. After checking size, type and SHA-256, the API copies the bytes to `agreements/<agreement>/evidence/<evidenceId>`, which only the server writes, and deletes the staging copy. Only agreement members get 10-minute signed read URLs, and nobody can list files.
- Accepted types: PDF, ZIP, PNG, JPEG, plain text; at most 25 MiB. The checksum is verified server-side before the digest is offered for signing.
- Retention: 180 days after the agreement closes (`evidencePolicy.retentionDays`), then files are deleted. The terms hash commits to this policy, and the app shows it before upload.
- The SHA-256 digests stored on chain are permanent; deleting the file does not change them.
- Do not upload personal data you are not allowed to share with the other parties and the reviewer.
