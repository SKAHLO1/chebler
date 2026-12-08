# Chebler canonical encoding (schema v1)

One binary encoding is shared by the Rust program, the TypeScript API/scripts and the
Kotlin app. All three implementations are checked against `spec/golden/terms_v1.json`.

All integers are little-endian. Public keys are their raw 32 bytes. Hashes are SHA-256.

## Terms hash (`terms_hash`)

```
"CHEBLER_TERMS_V1"            16 bytes ASCII domain tag
schema_version          u16   = 1
program_id              32    deployed program ID (domain separation across deployments)
offer_id                16    random per offer, also a PDA seed
sponsor                 32
contributor             32
reviewer                32
project_mint            32    devnet settlement mint for the project-token reserve
stable_mint             32    devnet settlement mint for the stablecoin reserve
project_amount          u64   base units
stable_amount           u64   base units
fallback_stable_amount  u64   base units, <= stable_amount
accept_deadline         i64   unix seconds, UTC
deliver_deadline        i64   unix seconds, UTC
review_duration         i64   seconds
dispute_duration        i64   seconds
evidence_policy_hash    32    see below
```

Total pre-image: 16 + 2 + 32 + 16 + 5×32 + 3×8 + 4×8 + 32 = 314 bytes.

The program recomputes this hash from the instruction arguments in `create_and_fund`, so the
reviewer's consent (which names a `terms_hash`) is bound to every economic term, party and
deadline. `accept` takes the hash as an argument, so the contributor signs the exact version.

## Evidence policy hash (`evidence_policy_hash`)

```
"CHEBLER_EVIDENCE_POLICY_V1"  26 bytes ASCII
retention_days          u32
max_bytes               u64
mime_count              u16
  repeated: len u16, utf-8 bytes   (MIME types, in the order agreed)
brief_digest            32    SHA-256 of the private brief bytes (all zero if none)
```

## Offer versions (offchain)

Each offer version stored in Firestore contains the decoded fields above as strings
(base-unit integers as decimal strings, keys as base58) plus `termsHash` (hex). A version is
immutable; counters create version N+1 with `parentHash` set to the previous `termsHash`.
Market observations shown when a counter was made are stored alongside, outside the hash:
refreshed prices never change signed terms.

## Delivery and dispute digests

* `evidence_digest` = SHA-256 of the exact uploaded file bytes.
* `evidence_id` = 16 random bytes issued by the API (opaque; no filename or personal text).
* `dispute_digest` = SHA-256 of the UTF-8 dispute statement stored privately.

## Wallet sign-in message

```
chebler.app wants you to sign in with your Solana account:
<base58 address>

Cluster: devnet
Nonce: <base58 nonce>
Issued At: <ISO-8601 UTC>
Expiration Time: <ISO-8601 UTC>
```
The nonce is single use and expires after 5 minutes.
