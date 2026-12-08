#![allow(unexpected_cfgs)]
//! Chebler: one fixed-price milestone escrow with two funded payout options
//! (project tokens or a stablecoin alternative), a named reviewer, silent-review
//! claims, disputes, immutable fallback and mutual cancellation.
//!
//! Every instruction checks the PRD transition table against the onchain clock.
//! Half-open time boundaries: an action is timely when `now < deadline`; a
//! timeout is eligible when `now >= deadline`.

use anchor_lang::prelude::*;

pub mod contexts;
pub mod errors;
pub mod settle;
pub mod state;
pub mod terms;

use contexts::*;
use errors::CheblerError;
use state::*;

declare_id!("9hUrw1U3HuC4RsT41CpyL6uzTxx3BcJepwQtCEeX3RAY");

fn now() -> Result<i64> {
    Ok(Clock::get()?.unix_timestamp)
}

#[event]
pub struct AgreementEvent {
    pub agreement: Pubkey,
    pub kind: u8,
    pub state: u8,
    pub outcome: u8,
    pub state_nonce: u32,
    pub unix_timestamp: i64,
}

pub mod event_kind {
    pub const FUNDED: u8 = 1;
    pub const ACCEPTED: u8 = 2;
    pub const SUBMITTED: u8 = 3;
    pub const APPROVED: u8 = 4;
    pub const DISPUTED: u8 = 5;
    pub const RULED: u8 = 6;
    pub const CANCEL_APPROVED: u8 = 7;
    pub const CANCEL_REVOKED: u8 = 8;
    pub const SETTLED: u8 = 9;
}

pub(crate) fn emit_state(a: &Account<Agreement>, kind: u8, ts: i64) {
    emit!(AgreementEvent {
        agreement: a.key(),
        kind,
        state: a.state as u8,
        outcome: a.outcome as u8,
        state_nonce: a.state_nonce,
        unix_timestamp: ts,
    });
}

#[program]
pub mod chebler {
    use super::*;

    // ------------------------------------------------------------------ config

    pub fn init_config(ctx: Context<InitConfig>) -> Result<()> {
        let c = &mut ctx.accounts.config;
        c.version = ACCOUNT_VERSION;
        c.bump = ctx.bumps.config;
        c.admin = ctx.accounts.admin.key();
        c.stable_mints = vec![];
        c.project_mints = vec![];
        Ok(())
    }

    /// Allowlist a standard SPL test mint (classic Token program, no freeze authority).
    pub fn add_mint(ctx: Context<EditMints>, stable: bool) -> Result<()> {
        let mint = &ctx.accounts.mint;
        require!(mint.freeze_authority.is_none(), CheblerError::FreezableMint);
        let entry = MintEntry { mint: mint.key(), decimals: mint.decimals };
        let c = &mut ctx.accounts.config;
        let list = if stable { &mut c.stable_mints } else { &mut c.project_mints };
        let cap = if stable { MAX_STABLE_MINTS } else { MAX_PROJECT_MINTS };
        if let Some(e) = list.iter_mut().find(|e| e.mint == entry.mint) {
            *e = entry;
        } else {
            require!(list.len() < cap, CheblerError::ConfigFull);
            list.push(entry);
        }
        Ok(())
    }

    /// Remove a mint from the allowlist. Existing agreements are unaffected.
    pub fn remove_mint(ctx: Context<EditMints>, stable: bool) -> Result<()> {
        let key = ctx.accounts.mint.key();
        let c = &mut ctx.accounts.config;
        let list = if stable { &mut c.stable_mints } else { &mut c.project_mints };
        list.retain(|e| e.mint != key);
        Ok(())
    }

    // ------------------------------------------------------------- consent

    /// Named reviewer consents to an exact terms hash for (sponsor, offer_id).
    pub fn consent_review(
        ctx: Context<ConsentReview>,
        sponsor: Pubkey,
        offer_id: [u8; 16],
        terms_hash: [u8; 32],
        expires_at: i64,
    ) -> Result<()> {
        let t = now()?;
        require!(
            expires_at > t && expires_at <= t.checked_add(MAX_CONSENT_SECS).ok_or(CheblerError::Overflow)?,
            CheblerError::InvalidConsentExpiry
        );
        require!(terms_hash != [0u8; 32], CheblerError::EmptyDigest);
        let c = &mut ctx.accounts.consent;
        c.version = ACCOUNT_VERSION;
        c.bump = ctx.bumps.consent;
        c.reviewer = ctx.accounts.reviewer.key();
        c.sponsor = sponsor;
        c.offer_id = offer_id;
        c.terms_hash = terms_hash;
        c.expires_at = expires_at;
        c.created_at = t;
        Ok(())
    }

    /// Reviewer withdraws consent before it is used. Rent returns to the reviewer.
    pub fn revoke_consent(_ctx: Context<RevokeConsent>) -> Result<()> {
        Ok(())
    }

    // ------------------------------------------------------- create & fund

    /// Atomically create the agreement and deposit BOTH full reserves.
    pub fn create_and_fund(ctx: Context<CreateAndFund>, terms: TermsInput) -> Result<()> {
        let t = now()?;
        let sponsor = ctx.accounts.sponsor.key();
        let cfg = &ctx.accounts.config;

        require!(
            sponsor != terms.contributor && sponsor != terms.reviewer && terms.contributor != terms.reviewer,
            CheblerError::DuplicateParties
        );
        require!(terms.project_mint != terms.stable_mint, CheblerError::SameMint);
        let pd = cfg.project_decimals(&terms.project_mint).ok_or(CheblerError::MintNotAllowed)?;
        let sd = cfg.stable_decimals(&terms.stable_mint).ok_or(CheblerError::MintNotAllowed)?;
        require!(ctx.accounts.project_mint.decimals == pd, CheblerError::DecimalsMismatch);
        require!(ctx.accounts.stable_mint.decimals == sd, CheblerError::DecimalsMismatch);
        require!(ctx.accounts.project_mint.freeze_authority.is_none(), CheblerError::FreezableMint);
        require!(ctx.accounts.stable_mint.freeze_authority.is_none(), CheblerError::FreezableMint);
        require!(terms.project_amount > 0 && terms.stable_amount > 0, CheblerError::ZeroAmount);
        require!(terms.fallback_stable_amount <= terms.stable_amount, CheblerError::FallbackTooLarge);
        let horizon = t.checked_add(MAX_HORIZON_SECS).ok_or(CheblerError::Overflow)?;
        require!(
            t < terms.accept_deadline && terms.accept_deadline < terms.deliver_deadline && terms.deliver_deadline <= horizon,
            CheblerError::InvalidDeadlines
        );
        for d in [terms.review_duration, terms.dispute_duration] {
            require!((MIN_WINDOW_SECS..=MAX_WINDOW_SECS).contains(&d), CheblerError::InvalidDuration);
        }

        let hash = terms::terms_hash(&crate::ID, &sponsor, &terms);
        let consent = &ctx.accounts.consent;
        require!(
            consent.reviewer == terms.reviewer
                && consent.sponsor == sponsor
                && consent.offer_id == terms.offer_id
                && consent.terms_hash == hash,
            CheblerError::ConsentMismatch
        );
        require!(t < consent.expires_at, CheblerError::ConsentExpired);

        let a = &mut ctx.accounts.agreement;
        a.version = ACCOUNT_VERSION;
        a.bump = ctx.bumps.agreement;
        a.state = AgreementState::Funded;
        a.outcome = Outcome::None;
        a.claim_basis = ClaimBasis::None;
        a.state_nonce = 1;
        a.config = cfg.key();
        a.offer_id = terms.offer_id;
        a.terms_hash = hash;
        a.evidence_policy_hash = terms.evidence_policy_hash;
        a.sponsor = sponsor;
        a.contributor = terms.contributor;
        a.reviewer = terms.reviewer;
        a.project_mint = terms.project_mint;
        a.stable_mint = terms.stable_mint;
        a.project_decimals = pd;
        a.stable_decimals = sd;
        a.project_amount = terms.project_amount;
        a.stable_amount = terms.stable_amount;
        a.fallback_stable_amount = terms.fallback_stable_amount;
        a.accept_deadline = terms.accept_deadline;
        a.deliver_deadline = terms.deliver_deadline;
        a.review_duration = terms.review_duration;
        a.dispute_duration = terms.dispute_duration;
        a.created_at = t;

        ctx.accounts.deposit(terms.project_amount, terms.stable_amount, pd, sd)?;
        emit_state(&ctx.accounts.agreement, event_kind::FUNDED, t);
        Ok(())
    }

    // ------------------------------------------------- lifecycle (no payout)

    /// Contributor accepts the pinned terms version before acceptance expiry.
    pub fn accept(ctx: Context<Act>, terms_hash: [u8; 32]) -> Result<()> {
        let t = now()?;
        let a = &mut ctx.accounts.agreement;
        require!(a.state == AgreementState::Funded, CheblerError::InvalidState);
        require_keys_eq!(ctx.accounts.actor.key(), a.contributor, CheblerError::Unauthorized);
        require!(t < a.accept_deadline, CheblerError::DeadlinePassed);
        require!(terms_hash == a.terms_hash, CheblerError::TermsHashMismatch);
        a.accepted_at = t;
        a.transition(AgreementState::Active);
        emit_state(a, event_kind::ACCEPTED, t);
        Ok(())
    }

    /// Contributor records the delivery digest before the delivery deadline.
    pub fn submit(ctx: Context<Act>, evidence_digest: [u8; 32], evidence_id: [u8; 16]) -> Result<()> {
        let t = now()?;
        let a = &mut ctx.accounts.agreement;
        require!(a.state == AgreementState::Active, CheblerError::InvalidState);
        require_keys_eq!(ctx.accounts.actor.key(), a.contributor, CheblerError::Unauthorized);
        require!(t < a.deliver_deadline, CheblerError::DeadlinePassed);
        require!(evidence_digest != [0u8; 32], CheblerError::EmptyDigest);
        a.submitted_at = t;
        a.review_due = t.checked_add(a.review_duration).ok_or(CheblerError::Overflow)?;
        a.evidence_digest = evidence_digest;
        a.evidence_id = evidence_id;
        a.transition(AgreementState::InReview);
        emit_state(a, event_kind::SUBMITTED, t);
        Ok(())
    }

    /// Sponsor approves delivery before review due.
    pub fn approve(ctx: Context<Act>) -> Result<()> {
        let t = now()?;
        let a = &mut ctx.accounts.agreement;
        require!(a.state == AgreementState::InReview, CheblerError::InvalidState);
        require_keys_eq!(ctx.accounts.actor.key(), a.sponsor, CheblerError::Unauthorized);
        require!(t < a.review_due, CheblerError::DeadlinePassed);
        a.approved_at = t;
        a.claim_basis = ClaimBasis::Approved;
        a.transition(AgreementState::Claimable);
        emit_state(a, event_kind::APPROVED, t);
        Ok(())
    }

    /// Sponsor opens a dispute before review due.
    pub fn open_dispute(ctx: Context<Act>, dispute_digest: [u8; 32]) -> Result<()> {
        let t = now()?;
        let a = &mut ctx.accounts.agreement;
        require!(a.state == AgreementState::InReview, CheblerError::InvalidState);
        require_keys_eq!(ctx.accounts.actor.key(), a.sponsor, CheblerError::Unauthorized);
        require!(t < a.review_due, CheblerError::DeadlinePassed);
        require!(dispute_digest != [0u8; 32], CheblerError::EmptyDigest);
        a.disputed_at = t;
        a.dispute_due = t.checked_add(a.dispute_duration).ok_or(CheblerError::Overflow)?;
        a.dispute_digest = dispute_digest;
        a.transition(AgreementState::Disputed);
        emit_state(a, event_kind::DISPUTED, t);
        Ok(())
    }

    /// Party withdraws its own pending cancellation approval.
    pub fn revoke_cancel(ctx: Context<Act>) -> Result<()> {
        let t = now()?;
        let a = &mut ctx.accounts.agreement;
        let k = ctx.accounts.actor.key();
        if k == a.sponsor {
            a.cancel_sponsor_nonce = 0;
        } else if k == a.contributor {
            a.cancel_contributor_nonce = 0;
        } else {
            return err!(CheblerError::Unauthorized);
        }
        emit_state(a, event_kind::CANCEL_REVOKED, t);
        Ok(())
    }

    // ------------------------------------------------------------ payouts

    /// Sponsor withdraws both reserves before the contributor accepts.
    pub fn withdraw_before_accept(ctx: Context<Settle>) -> Result<()> {
        let a = &ctx.accounts.agreement;
        require!(a.state == AgreementState::Funded, CheblerError::InvalidState);
        require_keys_eq!(ctx.accounts.authority.key(), a.sponsor, CheblerError::Unauthorized);
        ctx.accounts.settle(0, 0, Outcome::WithdrawnBeforeAccept)
    }

    /// Anyone: refund the sponsor after acceptance or delivery expiry.
    pub fn refund_expired(ctx: Context<Settle>) -> Result<()> {
        let t = now()?;
        let a = &ctx.accounts.agreement;
        let outcome = match a.state {
            AgreementState::Funded => {
                require!(t >= a.accept_deadline, CheblerError::NotYetEligible);
                Outcome::RefundedAcceptExpired
            }
            AgreementState::Active => {
                require!(t >= a.deliver_deadline, CheblerError::NotYetEligible);
                Outcome::RefundedDeliveryExpired
            }
            _ => return err!(CheblerError::InvalidState),
        };
        ctx.accounts.settle(0, 0, outcome)
    }

    /// Named reviewer rules before dispute due.
    /// Contributor award unlocks the payout choice; sponsor award refunds both reserves.
    pub fn rule(ctx: Context<Settle>, award: Award) -> Result<()> {
        let t = now()?;
        {
            let a = &ctx.accounts.agreement;
            require!(a.state == AgreementState::Disputed, CheblerError::InvalidState);
            require_keys_eq!(ctx.accounts.authority.key(), a.reviewer, CheblerError::Unauthorized);
            require!(t < a.dispute_due, CheblerError::DeadlinePassed);
        }
        ctx.accounts.agreement.ruled_at = t;
        match award {
            Award::Contributor => {
                let a = &mut ctx.accounts.agreement;
                a.claim_basis = ClaimBasis::Ruling;
                a.transition(AgreementState::Claimable);
                emit_state(a, event_kind::RULED, t);
                Ok(())
            }
            Award::Sponsor => ctx.accounts.settle(0, 0, Outcome::RefundedByRuling),
        }
    }

    /// Contributor exercises exactly one payout. Allowed after approval, a
    /// contributor ruling, or silently once `now >= review_due` (derived from
    /// chain time, no separate transition required). Earned claims never expire.
    pub fn claim(ctx: Context<Settle>, choice: PayoutChoice) -> Result<()> {
        let t = now()?;
        let (pa, sa) = {
            let a = &ctx.accounts.agreement;
            require_keys_eq!(ctx.accounts.authority.key(), a.contributor, CheblerError::Unauthorized);
            match a.state {
                AgreementState::Claimable => {}
                AgreementState::InReview => require!(t >= a.review_due, CheblerError::NotYetEligible),
                _ => return err!(CheblerError::InvalidState),
            }
            (a.project_amount, a.stable_amount)
        };
        if ctx.accounts.agreement.state == AgreementState::InReview {
            ctx.accounts.agreement.claim_basis = ClaimBasis::SilentReview;
        }
        match choice {
            PayoutChoice::ProjectTokens => ctx.accounts.settle(pa, 0, Outcome::ClaimedProject),
            PayoutChoice::Stablecoin => ctx.accounts.settle(0, sa, Outcome::ClaimedStable),
        }
    }

    /// Anyone: execute the immutable fallback after the reviewer missed dispute due.
    pub fn execute_fallback(ctx: Context<Settle>) -> Result<()> {
        let t = now()?;
        let fb = {
            let a = &ctx.accounts.agreement;
            require!(a.state == AgreementState::Disputed, CheblerError::InvalidState);
            require!(t >= a.dispute_due, CheblerError::NotYetEligible);
            a.fallback_stable_amount
        };
        ctx.accounts.settle(0, fb, Outcome::FallbackPaid)
    }

    /// Sponsor or contributor records a revocable approval bound to the current
    /// state nonce. When both approvals match the current nonce in a cancellable
    /// state, both reserves are refunded in the same transaction.
    pub fn approve_cancel(ctx: Context<Settle>, expected_state_nonce: u32) -> Result<()> {
        let t = now()?;
        {
            let a = &mut ctx.accounts.agreement;
            require!(expected_state_nonce == a.state_nonce, CheblerError::StaleApproval);
            let cancellable = match a.state {
                AgreementState::Active => true,
                AgreementState::InReview => t < a.review_due,
                AgreementState::Disputed => t < a.dispute_due,
                _ => false,
            };
            require!(cancellable, CheblerError::InvalidState);
            let k = ctx.accounts.authority.key();
            if k == a.sponsor {
                a.cancel_sponsor_nonce = a.state_nonce;
            } else if k == a.contributor {
                a.cancel_contributor_nonce = a.state_nonce;
            } else {
                return err!(CheblerError::Unauthorized);
            }
            if !(a.cancel_sponsor_nonce == a.state_nonce && a.cancel_contributor_nonce == a.state_nonce) {
                emit_state(a, event_kind::CANCEL_APPROVED, t);
                return Ok(());
            }
        }
        ctx.accounts.settle(0, 0, Outcome::MutuallyCancelled)
    }
}
