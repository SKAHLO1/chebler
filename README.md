# Chebler

Chebler is an escrow service for paid work on Solana. A sponsor offers a contributor payment in project tokens with a fully funded stablecoin alternative. Both amounts are locked in program-controlled vaults before work starts. When the work is accepted, the contributor claims exactly one of the two, and the other returns to the sponsor. A reviewer named in the terms settles disputes, and every deadline is enforced by the Solana program clock.

> Chebler currently runs on Solana **devnet**. All assets are test tokens with no monetary value.

<p align="center">
  <img src="docs/screenshots/home.png" alt="Chebler home screen: the animated background with the headline and the Google and email sign-in options" width="270">
  &nbsp;&nbsp;
  <img src="docs/screenshots/connect-wallet.png" alt="Chebler offer inbox after sign-in, with the Connect wallet button" width="270">
</p>
<p align="center"><sub>Home screen with sign-in &nbsp;·&nbsp; Offer inbox before a wallet is connected</sub></p>

## How it works

### Roles

| Role | Responsibilities |
|---|---|
| **Sponsor** | Writes the offer, funds both reserves, reviews the delivery, and approves or disputes it. |
| **Contributor** | Negotiates the terms, accepts on chain, delivers the work, and chooses the payout. |
| **Reviewer** | Consents to review before funding and decides any dispute within the dispute window. |

The three roles must be three different wallets. Each person sees and can sign only the actions available to their role.

### Agreement lifecycle

1. **Offer.** The sponsor drafts the terms:
   - the contributor and reviewer wallets;
   - the project-token amount and the stablecoin alternative;
   - a fallback stablecoin amount;
   - acceptance and delivery deadlines;
   - review and dispute windows.
2. **Negotiation.** The contributor can counter with a stablecoin floor and fallback. Every revision is saved as an immutable, hashed version, and nothing is on chain yet.
3. **Reviewer consent.** The reviewer signs consent bound to the exact terms hash. Funding is impossible without it.
4. **Funding.** In one transaction, the sponsor creates the agreement and deposits both reserves into vaults owned by the program. Until the contributor accepts, the sponsor can withdraw both.
5. **Acceptance.** The contributor accepts the pinned terms on chain before the acceptance deadline.
6. **Delivery.** The contributor uploads evidence and records its SHA-256 digest on chain before the delivery deadline. This starts the review window.
7. **Review.** Before the review window closes, the sponsor either approves the delivery or opens a dispute with a recorded reason. If the sponsor does neither, the delivery counts as approved: once the window closes, the contributor can claim.
8. **Dispute.** The reviewer rules for the contributor, who then claims as usual, or for the sponsor, who gets both reserves back. If the reviewer misses the dispute window, anyone can execute the pre-agreed fallback.
9. **Settlement.** Each payout moves tokens only to the agreed wallets and closes the agreement in the same transaction. A closed agreement cannot pay out again.

### Outcomes

| Outcome | Contributor receives | Sponsor receives |
|---|---|---|
| Claimed project tokens | The project-token reserve | The stablecoin reserve |
| Claimed stablecoin | The stablecoin reserve | The project-token reserve |
| Ruled for sponsor | Nothing | Both reserves |
| Reviewer timed out (fallback) | The fallback stablecoin amount | The rest of the stablecoin reserve and all project tokens |
| Withdrawn before acceptance | Nothing | Both reserves |
| Acceptance or delivery deadline expired | Nothing | Both reserves (anyone can trigger the refund) |
| Mutual cancellation | Nothing | Both reserves |

Mutual cancellation needs approval from both sponsor and contributor. It is available after acceptance, during review and during a dispute, until the relevant window closes. Each approval is tied to the agreement's current state, so a state change invalidates an earlier approval. Either party can revoke theirs.

### Rules the program enforces

- **Time:** every deadline is checked against the on-chain clock. Review and dispute windows are fixed when the agreement is created, from 1 minute up to 30 days.
- **Amounts:** they are stored in base units and use checked arithmetic. A payout depends on the agreed reserves, not on the vault's observed balance, so tokens sent to a vault by anyone else never block settlement. The surplus goes back to the sponsor.
- **Mints and accounts:** only allowlisted test mints are accepted, and the two reserves must use different mints. Recipient accounts are derived from the agreed wallets, so nobody can redirect a payout by passing in other accounts.
- **Earned claims never expire.** After approval, a ruling for the contributor, or a lapsed review window, the contributor can claim at any time.

## System architecture

![Chebler architecture: the Android app, the Express API, the shared canonical encoding, the Solana program, and the external services they use](docs/architecture.svg)

| Component | Location | Role |
|---|---|---|
| Solana program | `programs/chebler` | Rust/Anchor. Holds the reserves and enforces the lifecycle, deadlines and payouts above. It is the only source of truth for who is owed what. |
| API | `functions/` | TypeScript/Express. It handles: wallet sign-in; offer drafts and version history; evidence uploads; market data; unsigned transaction preparation; and an index of agreements read from the chain. |
| Firebase | `firebase/` | Firestore holds drafts, terms versions, evidence metadata and the agreement index. Firebase Authentication covers app accounts and wallet sessions. Cloud Messaging sends deadline reminders. |
| Android app | `android/` | Kotlin, Jetpack Compose and Material 3. Wallet connection and signing use Mobile Wallet Adapter through Seeker Connect. |
| Canonical encoding | `spec/` | Defines how terms are serialized and hashed, with shared test vectors for Rust, TypeScript and Kotlin. |

### Trust model

- **The chain decides entitlement.** The API and Firestore index are convenience layers, rebuilt from on-chain state, and a client-declared "paid" status is never accepted. The app reads agreements directly from devnet, and can build claim, fallback and refund transactions locally if the API is unavailable.
- **The wallet signs everything.** Before the wallet opens, the app checks every transaction the server prepares against one it builds itself: program, accounts, signers, amounts, fee payer and recipients. The preview names the network, action and amounts.
- **Two kinds of sign-in.** An app account (Google, or email and password) only opens the app. Any action on an agreement needs a separate wallet session: a one-time challenge signed by the wallet. Switching wallets requires a new signature.
- **Evidence stays private.** Files are uploaded to private storage readable only by the agreement's three parties. Only the file's digest is recorded on chain, and the retention policy is shown before upload.
- **No privileged signer.** No server or background job holds a key that can act as sponsor, contributor or reviewer. The test-token faucet sends from a separate wallet that holds only a pre-minted supply. It cannot mint, and it never takes part in an agreement.
- **Transactions that wait for you.** A devnet blockhash lasts about 35 seconds, which a slow wallet app can use up. After sign-in the API creates one durable-nonce account per wallet (`POST /nonce`, rent paid by the faucet wallet). The user's wallet is its only authority, so the server can never use it. The app checks the account on chain before each use and falls back to an ordinary blockhash without it, so payment rights never depend on it. A signed transaction stays valid until that nonce is spent; a retry reuses the same nonce, so only one of the two can land.

## Devnet reference

| | |
|---|---|
| Program | [`9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY`](https://explorer.solana.com/address/9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY?cluster=devnet) |
| tUSDC (stablecoin, 6 decimals) | `AU4ZhqVB8aLni4Z61VGB3nWW4aaZfphVG6MnFNrb1Atm` |
| tJUP (project token, 6 decimals) | `D4owENzwbuCvPxPpEnqwDqZofV3Xq9B9NHB3rhgVSARZ` |

Market data in the app refers to the mainnet assets these test mints stand in for (USDC and JUP). Settlement always uses the devnet test mints.

## Using the app

### What you need

- An Android phone or emulator running Android 8.0 or later.
- A Solana wallet app that supports Mobile Wallet Adapter on devnet.
- Devnet SOL for transaction fees, from <https://faucet.solana.com>.
- tUSDC and tJUP test tokens for the sponsor, from the in-app faucet (see below).

Testing a complete agreement needs three wallets, one for each role. They can be three accounts in the same wallet app; switch accounts in the wallet between steps.

### Install and sign in

1. Download the latest APK from [Releases](https://github.com/SKAHLO1/chebler/releases/latest) and install it. Android asks you once to allow installs from your browser.
2. Open Chebler and sign in with **Continue with Google**, or **Continue with email** to sign in or create an account.
3. Open **Settings** (the wallet icon at the top right) and tap **Connect wallet**. The app asks the wallet only when you connect or sign.

The bottom bar has three destinations:
- **Offers:** your offers and their terms.
- **Workroom:** your funded agreements, from acceptance to settlement.
- **Scenarios:** completed devnet agreements you can open.

### Get test tokens

In **Settings**, under **Test tokens**:
- **Get test tokens** sends 20,000 tJUP and 1,500 tUSDC to the connected wallet. Each wallet can claim once every 24 hours. The first claim asks the wallet to sign in.
- **Get devnet SOL for fees** opens the public Solana faucet. **Copy wallet address** copies the address to paste there.

The sponsor needs both tokens to fund an agreement. The contributor and reviewer only need devnet SOL. If a sponsor's balance is too low, the funding screen links straight to the faucet.

### Explore without a wallet

- **Scenarios** lists real devnet agreements that reached each outcome: approved claim, silent sponsor, disputed job, reviewer timeout and mutual cancellation. Each one shows its state, timeline, both token transfers and a link to Solana Explorer.
- **Open agreement by address** reads any Chebler agreement straight from devnet, without the API.

### Run an agreement end to end

**As the sponsor**
1. In **Offers**, tap **New offer**. Enter the contributor and reviewer wallet addresses, both amounts, the fallback amount, the deadlines and the windows. Short windows, such as 2 minutes, make testing quick.
2. Tap **Create draft offer**. The offer appears in the contributor's and reviewer's inboxes once they sign in with their wallets.

**As the contributor**

3. Open the offer from **Offers**. Check the terms and market data. Optionally, save a counteroffer.

**As the reviewer**

4. Open the offer and tap **Review consent**. Check the signing preview, then sign in the wallet.

**As the sponsor**

5. Open the offer and tap **Fund both choices**. Both reserves move into the program vaults in one transaction.

**As the contributor**

6. Open the agreement from **Workroom** and tap **Accept agreement**.
7. Under **Submit delivery**, confirm the retention and access policy, upload the delivery file, and sign the submission. The file's digest goes on chain and the review window starts.

**As the sponsor**

8. Open the agreement and tap **Approve delivery**, or use **Open a dispute** with a written reason.

**As the contributor**

9. Once the agreement is claimable, choose tUSDC or tJUP under **Choose your payout**, tap **Review claim** and sign. The receipt shows the confirmed signature and both asset transfers.

### Other outcomes to try

- **Silent review:** after the contributor submits, the sponsor does nothing. Once the review window closes, the contributor can claim.
- **Dispute:** the sponsor disputes, and the reviewer opens the agreement and taps **Rule for contributor** or **Rule for sponsor**.
- **Reviewer timeout:** the sponsor disputes and the reviewer does nothing. After the dispute window closes, anyone can tap **Execute fallback**.
- **Cancellation:** the sponsor and the contributor each tap **Approve mutual cancellation**, and both reserves return to the sponsor.
- **Expiry:** let the acceptance or delivery deadline pass, then tap **Refund expired agreement**. Anyone can do this, and the funds go to the sponsor.

### Reliability

- **Transaction status:** every transaction shows as pending, confirmed or failed. If the app closes while the wallet is open, it picks up the pending signature when reopened instead of signing again.
- **Offline:** without a connection, the last loaded agreement stays readable and is marked as cached.
- **Reminders:** deadline reminders are off by default; turn them on in **Settings**. They never contain names or amounts, and the app works fully without them.
- **Large text and screen readers:** the app supports large font sizes and TalkBack, and respects the system setting that turns off animations.

## Market data from CoinGecko

Every offer and agreement shows a **Market observations** panel for the project token. The API calls the CoinGecko Analyst API (paid plan, onchain endpoints) by the token's mainnet address:

| Endpoint | Shown in the app |
|---|---|
| `/onchain/simple/networks/solana/token_price/{address}` | USD price, USD value of the agreed quantity, 24h volume, last trade time |
| `/onchain/networks/solana/tokens/{address}/ohlcv/day` | 30-day price chart and its date range; missing days are flagged |
| `/onchain/networks/solana/tokens/{address}/pools` | The largest pools, their exchange and reserves |

The panel appears on offer inspection, on the agreement view and on the Inspect screen for a shared mint address. A copy of the data is saved with each offer version, so both sides can see what was shown when the terms were agreed. Each block shows when it was observed and is marked stale when old. Results are cached by chain, mint and amount, and a rate limit serves the last good value, marked stale. Every panel carries the linked credit **Powered by CoinGecko API**, as CoinGecko's attribution guide asks.

Market data informs the decision only. Payouts are decided by the Solana program, so a CoinGecko outage never blocks a claim or a refund. The separate USDC route quote comes from Jupiter and is labelled with its provider.

## Running the tests

| Suite | Command | Covers |
|---|---|---|
| Program | `cargo test -p chebler-tests` (from the repo root) | Every outcome, exact time boundaries, wrong signer, mint or vault, duplicate claims, unsolicited vault deposits, balances after each terminal state. Runs on LiteSVM; no validator needed. |
| API unit tests | `cd functions && npm ci && npm test` | Sign-in challenge and single-use nonce, canonical encoding vectors, market data and its failure modes, transaction preparation, faucet, durable nonces, evidence storage. |
| Firestore and Storage rules | `cd functions && npm run test:rules` | Role isolation for drafts, files and evidence, denied edits to signed terms, repeated tasks and notification dedupe. Needs Java and runs the Firebase emulators. |
| Android unit tests | `cd android && ./gradlew :app:testDebugUnitTest` | Transaction verification before signing, golden vectors shared with Rust and TypeScript, durable nonces, recovery builders, action table. |
| Android device tests | `cd android && ./gradlew :app:connectedDebugAndroidTest` | Accessibility labels and large text, home screen. Needs a connected device or emulator. |
| Secrets scan | `node scripts/check-secrets.mjs` | No keys, seed phrases or service account files in the source. |

### Replay the devnet scenarios

From `scripts/` after `npm ci` and setting the values in `.env.example`:

```
npm run scenario -- approved-claim
npm run scenario -- silent-sponsor
npm run scenario -- disputed-job
npm run scenario -- reviewer-timeout
npm run scenario -- cancel
npm run scenario -- judge --contributor <your wallet>
```

Each run uses three separate role wallets and a fresh offer ID. Windows are shortened by agreeing short durations when the offer is created; the program clock is never bypassed. The `judge` scenario funds an offer that you accept and complete in the app.

## Platforms and technologies

| Area | Technology |
|---|---|
| Blockchain | Solana devnet; standard SPL Token and Associated Token Account programs; durable nonce accounts |
| Smart contract | Rust, Anchor 1.2.2; tests with LiteSVM 0.18.3 |
| Android app | Kotlin 2.4.10, Jetpack Compose (BOM 2026.08.00), Material 3, Navigation Compose 2.10.2, ViewModel and StateFlow; minSdk 26, targetSdk 37 |
| Wallet | Mobile Wallet Adapter through Solana Mobile Seeker Connect 0.2.0; Sign-In-With-Solana; tested with Phantom |
| API | Node.js 22, TypeScript 5.9, Express 5, Zod 4, @solana/web3.js 1.99, @solana/spl-token 0.4.15, @anchor-lang/core 1.2.2; tests with Vitest |
| Market data | CoinGecko Analyst API (onchain price, OHLCV and pools); Jupiter for the indicative USDC route quote |
| Accounts and data | Firebase Authentication (custom tokens after a wallet signature), Cloud Firestore, Firebase Cloud Messaging, Firebase emulators for rules tests |
| File storage | Private S3-compatible bucket (Backblaze B2) for evidence files |
| Hosting | Render (API web service); Firebase Functions v2 supported as an alternative |
| Scheduling | Reminder tasks in Firestore, run by an authenticated cron endpoint (cron-job.org and a GitHub Actions workflow) |
| Tooling | Gradle 9.7.1 with the Android Gradle Plugin 9.3.2, npm, Cargo, GitHub Actions |
