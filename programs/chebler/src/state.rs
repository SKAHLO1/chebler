use anchor_lang::prelude::*;

pub const CONFIG_SEED: &[u8] = b"chebler-config-v1";
pub const AGREEMENT_SEED: &[u8] = b"chebler-agreement-v1";
pub const CONSENT_SEED: &[u8] = b"chebler-consent-v1";

pub const ACCOUNT_VERSION: u8 = 1;
pub const TERMS_SCHEMA_VERSION: u16 = 1;

/// Review / dispute windows are positive and bounded. 60 s minimum keeps demo
/// time-compression possible without bypassing the program clock.
pub const MIN_WINDOW_SECS: i64 = 60;
pub const MAX_WINDOW_SECS: i64 = 30 * 24 * 60 * 60;
/// Absolute deadlines may not be further than this from creation time.
pub const MAX_HORIZON_SECS: i64 = 366 * 24 * 60 * 60;
/// Reviewer consent may be valid for at most this long.
pub const MAX_CONSENT_SECS: i64 = 30 * 24 * 60 * 60;

pub const MAX_STABLE_MINTS: usize = 4;
pub const MAX_PROJECT_MINTS: usize = 8;

#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, Default, InitSpace, PartialEq, Eq, Debug)]
pub struct MintEntry {
    pub mint: Pubkey,
    pub decimals: u8,
}

/// Allowlist of standard SPL test mints this deployment settles in.
/// Seeds: [CONFIG_SEED, admin]. Clients pin the expected config address in
/// versioned environment configuration.
#[account]
#[derive(InitSpace)]
pub struct Config {
    pub version: u8,
    pub bump: u8,
    pub admin: Pubkey,
    #[max_len(MAX_STABLE_MINTS)]
    pub stable_mints: Vec<MintEntry>,
    #[max_len(MAX_PROJECT_MINTS)]
    pub project_mints: Vec<MintEntry>,
}

impl Config {
    pub fn stable_decimals(&self, mint: &Pubkey) -> Option<u8> {
        self.stable_mints.iter().find(|e| e.mint == *mint).map(|e| e.decimals)
    }
    pub fn project_decimals(&self, mint: &Pubkey) -> Option<u8> {
        self.project_mints.iter().find(|e| e.mint == *mint).map(|e| e.decimals)
    }
}

/// Reviewer's explicit consent to a specific terms hash.
/// Seeds: [CONSENT_SEED, sponsor, offer_id]. Closed (rent to reviewer) when
/// consumed by `create_and_fund`, or by `revoke_consent`.
#[account]
#[derive(InitSpace)]
pub struct ReviewerConsent {
    pub version: u8,
    pub bump: u8,
    pub reviewer: Pubkey,
    pub sponsor: Pubkey,
    pub offer_id: [u8; 16],
    pub terms_hash: [u8; 32],
    pub expires_at: i64,
    pub created_at: i64,
}

#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, PartialEq, Eq, Debug, InitSpace)]
pub enum AgreementState {
    /// Both reserves deposited; waiting for contributor acceptance.
    Funded,
    /// Accepted; contributor may submit before the delivery deadline.
    Active,
    /// Delivery recorded; sponsor may approve or dispute before review due.
    InReview,
    /// Sponsor opened a dispute; reviewer may rule before dispute due.
    Disputed,
    /// Approved or contributor-favourable ruling: contributor may claim. Never expires.
    Claimable,
    /// Terminal tombstone. See `outcome`.
    Closed,
}

#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, PartialEq, Eq, Debug, InitSpace)]
pub enum Outcome {
    None,
    ClaimedProject,
    ClaimedStable,
    WithdrawnBeforeAccept,
    RefundedAcceptExpired,
    RefundedDeliveryExpired,
    RefundedByRuling,
    FallbackPaid,
    MutuallyCancelled,
}

#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, PartialEq, Eq, Debug, InitSpace)]
pub enum ClaimBasis {
    None,
    Approved,
    Ruling,
    SilentReview,
}

#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, PartialEq, Eq, Debug)]
pub enum PayoutChoice {
    ProjectTokens,
    Stablecoin,
}

#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, PartialEq, Eq, Debug)]
pub enum Award {
    Contributor,
    Sponsor,
}

/// All agreed terms, passed to `create_and_fund` and hashed canonically.
#[derive(AnchorSerialize, AnchorDeserialize, Clone, Copy, PartialEq, Eq, Debug)]
pub struct TermsInput {
    pub offer_id: [u8; 16],
    pub contributor: Pubkey,
    pub reviewer: Pubkey,
    pub project_mint: Pubkey,
    pub stable_mint: Pubkey,
    pub project_amount: u64,
    pub stable_amount: u64,
    pub fallback_stable_amount: u64,
    pub accept_deadline: i64,
    pub deliver_deadline: i64,
    pub review_duration: i64,
    pub dispute_duration: i64,
    pub evidence_policy_hash: [u8; 32],
}

/// One fixed-price milestone. Seeds: [AGREEMENT_SEED, sponsor, offer_id].
/// Never closed: the terminal record doubles as a tombstone preventing
/// re-initialisation of the same agreement ID.
#[account]
#[derive(InitSpace)]
pub struct Agreement {
    pub version: u8,
    pub bump: u8,
    pub state: AgreementState,
    pub outcome: Outcome,
    pub claim_basis: ClaimBasis,
    /// Incremented on every state transition; binds cancellation approvals.
    pub state_nonce: u32,

    pub config: Pubkey,
    pub offer_id: [u8; 16],
    pub terms_hash: [u8; 32],
    pub evidence_policy_hash: [u8; 32],

    pub sponsor: Pubkey,
    pub contributor: Pubkey,
    pub reviewer: Pubkey,

    pub project_mint: Pubkey,
    pub stable_mint: Pubkey,
    pub project_decimals: u8,
    pub stable_decimals: u8,
    pub project_amount: u64,
    pub stable_amount: u64,
    pub fallback_stable_amount: u64,

    pub accept_deadline: i64,
    pub deliver_deadline: i64,
    pub review_duration: i64,
    pub dispute_duration: i64,

    pub created_at: i64,
    pub accepted_at: i64,
    pub submitted_at: i64,
    pub review_due: i64,
    pub evidence_digest: [u8; 32],
    pub evidence_id: [u8; 16],
    pub disputed_at: i64,
    pub dispute_due: i64,
    pub dispute_digest: [u8; 32],
    pub approved_at: i64,
    pub ruled_at: i64,

    /// state_nonce at which each party approved mutual cancellation (0 = none).
    pub cancel_sponsor_nonce: u32,
    pub cancel_contributor_nonce: u32,

    pub settled_at: i64,
    pub settled_slot: u64,
    pub paid_project_to_contributor: u64,
    pub paid_stable_to_contributor: u64,
    pub paid_project_to_sponsor: u64,
    pub paid_stable_to_sponsor: u64,
    /// Unsolicited deposits returned to the sponsor at settlement.
    pub surplus_project_to_sponsor: u64,
    pub surplus_stable_to_sponsor: u64,
}

impl Agreement {
    pub fn transition(&mut self, next: AgreementState) {
        self.state = next;
        // Nonce starts at 1 so 0 can mean "no approval".
        self.state_nonce = self.state_nonce.saturating_add(1);
        self.cancel_sponsor_nonce = 0;
        self.cancel_contributor_nonce = 0;
    }
}
