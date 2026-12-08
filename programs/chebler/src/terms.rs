use anchor_lang::prelude::*;
use solana_sha256_hasher::hashv;

use crate::state::{TermsInput, TERMS_SCHEMA_VERSION};

pub const TERMS_DOMAIN: &[u8; 16] = b"CHEBLER_TERMS_V1";

/// Canonical pre-image, see spec/canonical-encoding.md. Shared golden vectors
/// in spec/golden/terms_v1.json are checked by Rust, TypeScript and Kotlin.
pub fn terms_preimage(program_id: &Pubkey, sponsor: &Pubkey, t: &TermsInput) -> Vec<u8> {
    let mut v = Vec::with_capacity(314);
    v.extend_from_slice(TERMS_DOMAIN);
    v.extend_from_slice(&TERMS_SCHEMA_VERSION.to_le_bytes());
    v.extend_from_slice(program_id.as_ref());
    v.extend_from_slice(&t.offer_id);
    v.extend_from_slice(sponsor.as_ref());
    v.extend_from_slice(t.contributor.as_ref());
    v.extend_from_slice(t.reviewer.as_ref());
    v.extend_from_slice(t.project_mint.as_ref());
    v.extend_from_slice(t.stable_mint.as_ref());
    v.extend_from_slice(&t.project_amount.to_le_bytes());
    v.extend_from_slice(&t.stable_amount.to_le_bytes());
    v.extend_from_slice(&t.fallback_stable_amount.to_le_bytes());
    v.extend_from_slice(&t.accept_deadline.to_le_bytes());
    v.extend_from_slice(&t.deliver_deadline.to_le_bytes());
    v.extend_from_slice(&t.review_duration.to_le_bytes());
    v.extend_from_slice(&t.dispute_duration.to_le_bytes());
    v.extend_from_slice(&t.evidence_policy_hash);
    v
}

pub fn terms_hash(program_id: &Pubkey, sponsor: &Pubkey, t: &TermsInput) -> [u8; 32] {
    hashv(&[&terms_preimage(program_id, sponsor, t)]).to_bytes()
}
