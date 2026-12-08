# Chebler • Product requirements
Full devnet edition | Android / Solana Seeker | Product and design baseline

## Outcome
A contributor who receives an offer in project tokens can inspect its market value, negotiate a stablecoin alternative, verify both reserves before working, and exercise exactly one payout. Sponsors cap their commitment up front. A named reviewer can resolve disputed delivery. Start with one fixed-price milestone per agreement. Repeat work creates a new agreement.

## Users and success measures
The contributor opens offers from messages, assesses liquid value and chooses how to get paid. The sponsor creates or counters terms, funds both options, and reviews delivery. The independent reviewer consents to the assignment, sees only assigned evidence, and rules within the agreed window. Users can hold different roles across jobs. Derive authority per agreement.
Measure completed funded agreements, acceptance-to-delivery rate, claims after silent review, disputes reaching fallback, and failures by wallet action. For release, require every settlement branch to pass, escrow conservation in every terminal branch, and a fresh-install wallet flow on a physical Android device or the supported emulator/wallet combination.

## Offer inspection and negotiation
1. Accept an Android share intent, verified app link, or manual mint and quantity. Treat imported pcandy as a draft and require explicit confirmation of mint, decimals, quantity, restrictions, parties and deadlines. A ticker is insufficient identity.
2. Show sponsor-stated value, timestamped CoinGecko market reference, and an indicative whole-quantity routing quote in separate rows. Mark locked or future delivery quotes hypothetical. Show network, fee basis, last update, missing history, stale data, and no route. Allow inspection before wallet connection. Display “Powered by CoinGecko” on market views.
3. Use the Analyst token-level OHLCV endpoint and top Solana pools for activity, liquidity and historical context. Let the worker enter a stablecoin floor based on actual costs. Save the observed valuation with a counteroffer; refreshed prices never alter signed terms.
4. A counteroffer replaces a draft version. Pin a canonical hash covering the parties, beneficiary accounts/mints, both quantities, deadlines, evidence policy and fallback amount. Everyone reviews the same version. Any change before funding creates a new version; any change after funding requires a new agreement.
5. Distinguish mainnet reference mint and quote from the mapped devnet settlement mints. All settlement amounts and receipts must say test assets / devnet. The prototype’s illustrative $740 / 510 USDC / 600 test USDC scenario demonstrates the decision. Live APK uses observed data and an explicit unavailable state.

## Agreement lifecycle and authority
All comparisons use onchain UTC time. Half-open boundaries apply: an action is timely when now < deadline; timeout becomes eligible at now >= deadline. Signers, mints, vaults, token program, beneficiary wallets and award amounts are checked by the program. Use standard, liquid SPL test mints with known decimals and no transfer restrictions in this edition.

| State or event | Required behavior |
|---|---|
| Draft | Review terms offchain. Named reviewer explicitly consents to the terms hash before the sponsor can activate funding. Require distinct sponsor, contributor and reviewer. |
| Funded, awaiting acceptance | Sponsor deposits the complete token quantity AND the complete stablecoin alternative atomically. Contributor can accept the pinned version before acceptance expiry. Sponsor may withdraw before acceptance; an expired unaccepted job refunds the sponsor. |
| Active | Only the contributor can submit the agreed file/version before the delivery deadline. If no submission, anyone can trigger a full refund to the fixed sponsor accounts after expiry. |
| In review | Chain records the evidence digest and submission time. Review due = submitted time + agreed review duration. Sponsor may approve or open a dispute before review due. |
| Eligible to claim | Explicit approval, contributor-favorable ruling, or silent review after review due enables the contributor to choose one payout. No expiry of an earned claim. Contributor signs, receives the chosen reserve and sponsor receives the entire other reserve atomically. |
| Disputed | Record dispute digest and opening time. Only named reviewer can rule before dispute due = opened time + agreed dispute duration. Contributor award unlocks payout choice; sponsor award refunds both assets. |
| Reviewer timed out | Anyone can execute the immutable fallback after dispute due. Contributor gets the negotiated fixed portion of the stablecoin reserve. Sponsor gets the remainder and all project tokens. Display the exact split before acceptance. |
| Mutual cancellation | Sponsor and contributor may both authorize a full refund while active, in timely review, or in timely dispute. Bind signatures to agreement, version and state. No unilateral cancellation of accepted work; do not allow cancellation to override an earned payout or expired dispute fallback. |
| Settled, refunded, fallback paid | Persist outcome, amounts, parties and signature. Reject repeat settlement and prevent reinitializing the same agreement ID. |

## Screens and interactions
- Inbox: actionable agreements grouped by role, with next action, deadline and cluster. Resume by agreement address even if the local index lags.
- Inspect: exact mint, offer units, comparison rows, history and pool activity. Share, copy mint, inspect quote freshness, enter counter terms.
- Terms and funding: identities, deadlines with time zones, data age, reviewer acceptance, fallback, both reserves and wallet fee preview. “Fund both choices” leads to wallet approval. Re-read chain after wallet return or app restart.
- Workroom: authority-specific action, evidence upload progress and digest, activity timeline, submission receipt, dispute reason and evidence access. Distinguish uploaded file from signed delivery.
- Claim: two selectable payout rows, current market observations, guaranteed quantity, and destination. Confirmation names both transfers. Receipt shows actual confirmed amounts and an Explorer devnet link.
- Reviewer desk: assigned cases, immutable evidence versions, deadlines, two decisions, preview and signature. Timeout shows exact fallback amounts.
- Every transaction screen handles cancellation, expiry during signature, insufficient tokens/SOL, stale blockhash, offline, concurrent action, pending confirmation and confirmed result. Keep context on return, query chain before retry, and offer refresh after data errors.

## Visual system and motion
Use the prototype as the visual reference. Paper #FFFAFB, ink #201619, muted #625459, cherry #CF003C, pressed cherry #94002B, candy #FFD6E3, border #E4CAD2, error #800823. Use cherry on the funded voucher and key figures, ink on primary controls, and candy on selected rows. Use the split-C mark at small sizes and Chebler-logo.png for the full wordmark. Disable dynamic wallpaper colors. Use a serif display face for product headings and amounts, system sans for controls, and tabular digits for numerical comparisons. Native type alternatives are Android serif, sans-serif and monospace. Use the supplied engraved voucher motif for the offer and payout surfaces. Keep evidence and review screens quiet.
Use 16–24 dp gutters, 48 dp minimum targets, 16 sp body, wrapping layouts at 200% type, spoken labels for every icon, and textual status alongside color. Leave room for system insets and IME. Use a 200–240 ms fade/short slide between destinations and about 150 ms for selection. Preserve scroll position, restore focus after sheets, support predictive back, and honor disabled/reduced animation. Never animate a financial amount while it is being confirmed. The native app shows one destination at a time; desktop prototype panels are independent example journeys.

## Privacy, recovery and boundaries
Private evidence and briefs stay in role-restricted storage. Put hashes and opaque IDs onchain, with no personal text or filenames. Preserve access to the immutable evidence version across reviewer assignment and settlement according to a disclosed retention period. Firebase may cache chain state; its writes cannot confer eligibility. Onchain state, IDL and known devnet addresses must permit inspection and claim independently of Firestore. A service outage can affect access to private files; show this and do not claim independent evidence availability. A digest proves which bytes were submitted. The reviewer determines quality.
The program's upgrade authority remains a trust assumption. Document who controls it for the devnet deployment. No real funds, fiat redemption, swaps, arbitration service, multichain settlement or price oracle are required. All device-facing test assets have no monetary value.

## Release gates
Two-install or multi-wallet tests cover each signer; independent test accounts exercise all timeout and dispute branches. Review screens at compact width and large type, with TalkBack, dark system theme, back gestures, daylight contrast, and motion disabled. A first-time judge can install the signed APK, acquire test assets, join a funded scenario and verify settlement without any private keys embedded in the build. Deliver public repository, installable APK, setup instructions, screenshots, accessible three-minute video and required attribution.

## References
- [Seeker track and submission rules](https://superteam.fun/earn/listing/long-tail-seeker-mobile-apps-with-coingecko-data)
- [CoinGecko token-level and pool OHLCV](https://www.coingecko.com/en/api/ohlc-data) and [top pools by mint](https://docs.coingecko.com/reference/top-pools-contract-address)
- [Mobile Wallet Adapter](https://github.com/solana-mobile/mobile-wallet-adapter) and [Solana devnet](https://solana.com/developers/docs/references/clusters)
- [Android predictive back in Compose](https://developer.android.com/develop/ui/compose/system/predictive-back-setup)

