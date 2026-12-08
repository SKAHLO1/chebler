mod harness;

use anchor_spl::associated_token::get_associated_token_address as ata;
use chebler::errors::CheblerError as E;
use chebler::instruction as ix;
use chebler::state::*;
use harness::*;
use solana_keypair::Keypair;
use solana_signer::Signer;

const SP: u64 = SPONSOR_PROJECT_START;
const SS: u64 = SPONSOR_STABLE_START;

fn to_review(env: &mut Env, offer: u8) -> Deal {
    let d = env.funded(offer);
    env.accept(&d).unwrap();
    env.set_time(T0 + 100);
    env.submit(&d).unwrap();
    d
}

// --------------------------------------------------------------- happy paths

#[test]
fn approved_claim_stablecoin() {
    let mut env = Env::new();
    let d = to_review(&mut env, 1);
    env.approve(&d).unwrap();
    env.claim(&d, PayoutChoice::Stablecoin).unwrap();
    env.assert_conserved(&d, (0, STABLE_AMT, SP, SS - STABLE_AMT));
    let a = env.agreement(&d.agreement);
    assert_eq!(a.outcome, Outcome::ClaimedStable);
    assert_eq!(a.claim_basis, ClaimBasis::Approved);
    assert_eq!(a.paid_project_to_sponsor, PROJECT_AMT);
}

#[test]
fn approved_claim_project_tokens() {
    let mut env = Env::new();
    let d = to_review(&mut env, 2);
    env.approve(&d).unwrap();
    env.claim(&d, PayoutChoice::ProjectTokens).unwrap();
    env.assert_conserved(&d, (PROJECT_AMT, 0, SP - PROJECT_AMT, SS));
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::ClaimedProject);
}

#[test]
fn funding_moves_both_full_reserves_atomically() {
    let mut env = Env::new();
    let d = env.funded(3);
    assert_eq!(env.balance(&ata(&d.agreement, &env.project_mint)), PROJECT_AMT);
    assert_eq!(env.balance(&ata(&d.agreement, &env.stable_mint)), STABLE_AMT);
    let a = env.agreement(&d.agreement);
    assert_eq!(a.state, AgreementState::Funded);
    assert_eq!(a.terms_hash, d.hash);
    // consent consumed and closed
    let c = env.consent_pda(&env.sponsor.pubkey(), &d.terms.offer_id, &env.reviewer.pubkey());
    assert!(!env.exists(&c));
}

#[test]
fn underfunded_sponsor_cannot_fund_only_one_reserve() {
    let mut env = Env::new();
    let mut t = env.terms([4; 16]);
    t.stable_amount = SS + 1; // more than the sponsor holds
    t.fallback_stable_amount = 0;
    let sponsor = env.sponsor.insecure_clone();
    let hash = chebler::terms::terms_hash(&chebler::ID, &sponsor.pubkey(), &t);
    let r = env.reviewer.insecure_clone();
    env.consent(&r, sponsor.pubkey(), t.offer_id, hash, T0 + 1000).unwrap();
    let i = env.create_ix(sponsor.pubkey(), &t);
    assert_fails(env.send(&[i], &[&sponsor]));
    // nothing moved, no agreement
    assert_eq!(env.balance(&ata(&sponsor.pubkey(), &env.project_mint)), SP);
    assert!(!env.exists(&env.agreement_pda(&sponsor.pubkey(), &t.offer_id)));
}

// ---------------------------------------------------- silent review boundary

#[test]
fn silent_review_claim_exact_boundary() {
    let mut env = Env::new();
    let d = to_review(&mut env, 5);
    let due = T0 + 100 + REVIEW;
    env.set_time(due - 1);
    assert_err(env.claim(&d, PayoutChoice::Stablecoin), E::NotYetEligible);
    env.set_time(due);
    // sponsor can no longer approve or dispute at review due
    assert_err(env.approve(&d), E::DeadlinePassed);
    assert_err(env.dispute(&d), E::DeadlinePassed);
    env.claim(&d, PayoutChoice::Stablecoin).unwrap();
    let a = env.agreement(&d.agreement);
    assert_eq!(a.claim_basis, ClaimBasis::SilentReview);
    env.assert_conserved(&d, (0, STABLE_AMT, SP, SS - STABLE_AMT));
}

#[test]
fn approve_and_dispute_allowed_one_second_before_review_due() {
    let mut env = Env::new();
    let d = to_review(&mut env, 6);
    env.set_time(T0 + 100 + REVIEW - 1);
    env.dispute(&d).unwrap();
    assert_eq!(env.agreement(&d.agreement).state, AgreementState::Disputed);
}

#[test]
fn earned_claim_never_expires() {
    let mut env = Env::new();
    let d = to_review(&mut env, 7);
    env.approve(&d).unwrap();
    env.set_time(T0 + 300 * 86_400);
    env.claim(&d, PayoutChoice::ProjectTokens).unwrap();
}

// ----------------------------------------------------------------- disputes

#[test]
fn ruling_for_contributor_unlocks_choice() {
    let mut env = Env::new();
    let d = to_review(&mut env, 8);
    env.dispute(&d).unwrap();
    // claim is blocked during the dispute
    assert_err(env.claim(&d, PayoutChoice::Stablecoin), E::InvalidState);
    env.set_time(T0 + 100 + DISPUTE - 1);
    env.rule(&d, Award::Contributor).unwrap();
    assert_eq!(env.agreement(&d.agreement).state, AgreementState::Claimable);
    env.claim(&d, PayoutChoice::ProjectTokens).unwrap();
    assert_eq!(env.agreement(&d.agreement).claim_basis, ClaimBasis::Ruling);
    env.assert_conserved(&d, (PROJECT_AMT, 0, SP - PROJECT_AMT, SS));
}

#[test]
fn ruling_for_sponsor_refunds_both() {
    let mut env = Env::new();
    let d = to_review(&mut env, 9);
    env.dispute(&d).unwrap();
    env.rule(&d, Award::Sponsor).unwrap();
    env.assert_conserved(&d, (0, 0, SP, SS));
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::RefundedByRuling);
}

#[test]
fn missed_reviewer_fallback_exact_boundary() {
    let mut env = Env::new();
    let d = to_review(&mut env, 10);
    env.set_time(T0 + 200);
    env.dispute(&d).unwrap();
    let due = T0 + 200 + DISPUTE;
    let stranger = env.stranger.insecure_clone();
    env.set_time(due - 1);
    assert_err(env.settle(&d, &stranger, ix::ExecuteFallback {}), E::NotYetEligible);
    env.set_time(due);
    assert_err(env.rule(&d, Award::Contributor), E::DeadlinePassed);
    // anyone may trigger the immutable fallback
    env.settle(&d, &stranger, ix::ExecuteFallback {}).unwrap();
    env.assert_conserved(&d, (0, FALLBACK_AMT, SP, SS - FALLBACK_AMT));
    let a = env.agreement(&d.agreement);
    assert_eq!(a.outcome, Outcome::FallbackPaid);
    assert_eq!(a.paid_stable_to_sponsor, STABLE_AMT - FALLBACK_AMT);
    assert_eq!(a.paid_project_to_sponsor, PROJECT_AMT);
}

#[test]
fn dispute_vs_claim_conflict() {
    let mut env = Env::new();
    let d = to_review(&mut env, 11);
    env.set_time(T0 + 100 + REVIEW);
    // after review due the contributor's silent claim wins; dispute is too late
    assert_err(env.dispute(&d), E::DeadlinePassed);
    env.claim(&d, PayoutChoice::Stablecoin).unwrap();
    assert_err(env.dispute(&d), E::InvalidState);
    env.assert_conserved(&d, (0, STABLE_AMT, SP, SS - STABLE_AMT));
}

// ----------------------------------------------------------------- expiries

#[test]
fn expired_acceptance_refund_boundary() {
    let mut env = Env::new();
    let d = env.funded(12);
    let stranger = env.stranger.insecure_clone();
    env.set_time(T0 + ACCEPT_IN - 1);
    assert_err(env.settle(&d, &stranger, ix::RefundExpired {}), E::NotYetEligible);
    env.set_time(T0 + ACCEPT_IN);
    assert_err(env.accept(&d), E::DeadlinePassed);
    env.settle(&d, &stranger, ix::RefundExpired {}).unwrap();
    env.assert_conserved(&d, (0, 0, SP, SS));
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::RefundedAcceptExpired);
}

#[test]
fn accept_one_second_before_deadline() {
    let mut env = Env::new();
    let d = env.funded(13);
    env.set_time(T0 + ACCEPT_IN - 1);
    env.accept(&d).unwrap();
}

#[test]
fn expired_delivery_refund_boundary() {
    let mut env = Env::new();
    let d = env.funded(14);
    env.accept(&d).unwrap();
    let stranger = env.stranger.insecure_clone();
    env.set_time(T0 + DELIVER_IN - 1);
    assert_err(env.settle(&d, &stranger, ix::RefundExpired {}), E::NotYetEligible);
    env.set_time(T0 + DELIVER_IN);
    assert_err(env.submit(&d), E::DeadlinePassed);
    env.settle(&d, &stranger, ix::RefundExpired {}).unwrap();
    env.assert_conserved(&d, (0, 0, SP, SS));
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::RefundedDeliveryExpired);
}

#[test]
fn acceptance_before_delivery_enforced() {
    let mut env = Env::new();
    let d = env.funded(15);
    assert_err(env.submit(&d), E::InvalidState);
}

#[test]
fn sponsor_withdraws_before_accept_only() {
    let mut env = Env::new();
    let s = env.sponsor.insecure_clone();
    let d = env.funded(16);
    let c = env.contributor.insecure_clone();
    assert_err(env.settle(&d, &c, ix::WithdrawBeforeAccept {}), E::Unauthorized);
    env.settle(&d, &s, ix::WithdrawBeforeAccept {}).unwrap();
    env.assert_conserved(&d, (0, 0, SP, SS));

    let d2 = env.funded(17);
    env.accept(&d2).unwrap();
    assert_err(env.settle(&d2, &s, ix::WithdrawBeforeAccept {}), E::InvalidState);
}

// ------------------------------------------------------------- cancellation

#[test]
fn two_party_cancellation_refunds() {
    let mut env = Env::new();
    let d = env.funded(18);
    env.accept(&d).unwrap();
    let (s, c) = (env.sponsor.insecure_clone(), env.contributor.insecure_clone());
    let nonce = env.agreement(&d.agreement).state_nonce;
    env.settle(&d, &s, ix::ApproveCancel { expected_state_nonce: nonce }).unwrap();
    assert_eq!(env.agreement(&d.agreement).state, AgreementState::Active, "one approval is not enough");
    env.settle(&d, &c, ix::ApproveCancel { expected_state_nonce: nonce }).unwrap();
    env.assert_conserved(&d, (0, 0, SP, SS));
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::MutuallyCancelled);
}

#[test]
fn cancellation_approval_is_revocable_and_bound_to_state() {
    let mut env = Env::new();
    let d = env.funded(19);
    env.accept(&d).unwrap();
    let (s, c) = (env.sponsor.insecure_clone(), env.contributor.insecure_clone());
    let n1 = env.agreement(&d.agreement).state_nonce;
    env.settle(&d, &s, ix::ApproveCancel { expected_state_nonce: n1 }).unwrap();
    env.act(&d, &s, ix::RevokeCancel {}).unwrap();
    env.settle(&d, &c, ix::ApproveCancel { expected_state_nonce: n1 }).unwrap();
    assert_eq!(env.agreement(&d.agreement).state, AgreementState::Active, "revoked approval does not count");

    // contributor withdraws; a sponsor approval made while Active becomes stale once the state changes
    env.act(&d, &c, ix::RevokeCancel {}).unwrap();
    env.settle(&d, &s, ix::ApproveCancel { expected_state_nonce: n1 }).unwrap();
    assert_eq!(env.agreement(&d.agreement).state, AgreementState::Active);
    env.set_time(T0 + 50);
    env.submit(&d).unwrap();
    assert_err(env.settle(&d, &c, ix::ApproveCancel { expected_state_nonce: n1 }), E::StaleApproval);
    let n2 = env.agreement(&d.agreement).state_nonce;
    env.settle(&d, &c, ix::ApproveCancel { expected_state_nonce: n2 }).unwrap();
    assert_eq!(env.agreement(&d.agreement).state, AgreementState::InReview);
}

#[test]
fn cancellation_cannot_override_earned_payout_or_fallback() {
    let mut env = Env::new();
    let (s, c) = (env.sponsor.insecure_clone(), env.contributor.insecure_clone());
    // approved → claimable: cancellation refused
    let d = to_review(&mut env, 20);
    env.approve(&d).unwrap();
    let n = env.agreement(&d.agreement).state_nonce;
    assert_err(env.settle(&d, &s, ix::ApproveCancel { expected_state_nonce: n }), E::InvalidState);
    // silent review elapsed: refused
    let d2 = to_review(&mut env, 21);
    env.set_time(T0 + 100 + REVIEW);
    let n = env.agreement(&d2.agreement).state_nonce;
    assert_err(env.settle(&d2, &c, ix::ApproveCancel { expected_state_nonce: n }), E::InvalidState);
    // expired dispute: refused
    env.set_time(T0 + 100);
    let d3 = to_review(&mut env, 22);
    env.dispute(&d3).unwrap();
    env.set_time(T0 + 100 + DISPUTE);
    let n = env.agreement(&d3.agreement).state_nonce;
    assert_err(env.settle(&d3, &s, ix::ApproveCancel { expected_state_nonce: n }), E::InvalidState);
}

#[test]
fn no_unilateral_cancellation_by_third_party() {
    let mut env = Env::new();
    let d = env.funded(23);
    env.accept(&d).unwrap();
    let r = env.reviewer.insecure_clone();
    let n = env.agreement(&d.agreement).state_nonce;
    assert_err(env.settle(&d, &r, ix::ApproveCancel { expected_state_nonce: n }), E::Unauthorized);
}

// ---------------------------------------------------------- wrong signers

#[test]
fn wrong_signers_rejected() {
    let mut env = Env::new();
    let d = env.funded(24);
    let (s, c, r, x) = (
        env.sponsor.insecure_clone(),
        env.contributor.insecure_clone(),
        env.reviewer.insecure_clone(),
        env.stranger.insecure_clone(),
    );
    assert_err(env.act(&d, &s, ix::Accept { terms_hash: d.hash }), E::Unauthorized);
    env.accept(&d).unwrap();
    assert_err(env.act(&d, &s, ix::Submit { evidence_digest: [1; 32], evidence_id: [0; 16] }), E::Unauthorized);
    env.submit(&d).unwrap();
    assert_err(env.act(&d, &c, ix::Approve {}), E::Unauthorized);
    assert_err(env.act(&d, &r, ix::Approve {}), E::Unauthorized);
    assert_err(env.act(&d, &c, ix::OpenDispute { dispute_digest: [1; 32] }), E::Unauthorized);
    env.dispute(&d).unwrap();
    assert_err(env.settle(&d, &s, ix::Rule { award: Award::Sponsor }), E::Unauthorized);
    assert_err(env.settle(&d, &x, ix::Rule { award: Award::Contributor }), E::Unauthorized);
    env.rule(&d, Award::Contributor).unwrap();
    assert_err(env.settle(&d, &s, ix::Claim { choice: PayoutChoice::Stablecoin }), E::Unauthorized);
    assert_err(env.settle(&d, &x, ix::Claim { choice: PayoutChoice::Stablecoin }), E::Unauthorized);
}

#[test]
fn accept_requires_pinned_terms_hash() {
    let mut env = Env::new();
    let d = env.funded(25);
    let c = env.contributor.insecure_clone();
    assert_err(env.act(&d, &c, ix::Accept { terms_hash: [1; 32] }), E::TermsHashMismatch);
}

// ------------------------------------------------- creation validation

fn try_create(env: &mut Env, t: chebler::state::TermsInput) -> Result<(), String> {
    let sponsor = env.sponsor.insecure_clone();
    let hash = chebler::terms::terms_hash(&chebler::ID, &sponsor.pubkey(), &t);
    let r = Keypair::try_from(&env.reviewer.to_bytes()[..]).unwrap();
    if t.reviewer == r.pubkey() {
        env.consent(&r, sponsor.pubkey(), t.offer_id, hash, T0 + 1000).ok();
    }
    let i = env.create_ix(sponsor.pubkey(), &t);
    env.send(&[i], &[&sponsor])
}

#[test]
fn rejects_same_mint_and_duplicate_parties() {
    let mut env = Env::new();
    let mut t = env.terms([30; 16]);
    t.stable_mint = t.project_mint;
    assert_fails(try_create(&mut env, t)); // vault ATA collision or SameMint
    let mut t = env.terms([31; 16]);
    t.contributor = env.sponsor.pubkey();
    assert_err(try_create(&mut env, t), E::DuplicateParties);
}

#[test]
fn rejects_unlisted_or_freezable_mint() {
    let mut env = Env::new();
    let rogue = anchor_lang::prelude::Pubkey::new_unique();
    env.put_mint(rogue, 6, None);
    let sp = env.sponsor.pubkey();
    env.put_token(ata(&sp, &rogue), rogue, sp, SP);
    let mut t = env.terms([32; 16]);
    t.project_mint = rogue;
    assert_err(try_create(&mut env, t), E::MintNotAllowed);
    // admin cannot allowlist a freezable mint
    let frozen = anchor_lang::prelude::Pubkey::new_unique();
    env.put_mint(frozen, 6, Some(sp));
    assert_err(env.add_mint(frozen, false), E::FreezableMint);
}

#[test]
fn rejects_bad_amounts_deadlines_durations() {
    let mut env = Env::new();
    let mut t = env.terms([33; 16]);
    t.fallback_stable_amount = STABLE_AMT + 1;
    assert_err(try_create(&mut env, t), E::FallbackTooLarge);
    let mut t = env.terms([34; 16]);
    t.accept_deadline = T0;
    assert_err(try_create(&mut env, t), E::InvalidDeadlines);
    let mut t = env.terms([35; 16]);
    t.deliver_deadline = t.accept_deadline;
    assert_err(try_create(&mut env, t), E::InvalidDeadlines);
    let mut t = env.terms([36; 16]);
    t.review_duration = 59;
    assert_err(try_create(&mut env, t), E::InvalidDuration);
    let mut t = env.terms([37; 16]);
    t.dispute_duration = 0;
    assert_err(try_create(&mut env, t), E::InvalidDuration);
    let mut t = env.terms([38; 16]);
    t.project_amount = 0;
    assert_err(try_create(&mut env, t), E::ZeroAmount);
}

#[test]
fn consent_is_bound_to_exact_terms_and_reviewer() {
    let mut env = Env::new();
    let sponsor = env.sponsor.insecure_clone();
    let r = env.reviewer.insecure_clone();
    let t = env.terms([40; 16]);
    let hash = chebler::terms::terms_hash(&chebler::ID, &sponsor.pubkey(), &t);
    env.consent(&r, sponsor.pubkey(), t.offer_id, hash, T0 + 1000).unwrap();
    // sponsor changes the fallback after consent: refused
    let mut changed = t;
    changed.fallback_stable_amount = 0;
    let i = env.create_ix(sponsor.pubkey(), &changed);
    assert_err(env.send(&[i], &[&sponsor]), E::ConsentMismatch);
    // consent expiry is enforced at the exact boundary
    env.set_time(T0 + 1000);
    let i = env.create_ix(sponsor.pubkey(), &t);
    assert_err(env.send(&[i], &[&sponsor]), E::ConsentExpired);
}

#[test]
fn consent_can_be_revoked() {
    let mut env = Env::new();
    let sponsor = env.sponsor.insecure_clone();
    let r = env.reviewer.insecure_clone();
    let t = env.terms([41; 16]);
    let hash = chebler::terms::terms_hash(&chebler::ID, &sponsor.pubkey(), &t);
    env.consent(&r, sponsor.pubkey(), t.offer_id, hash, T0 + 1000).unwrap();
    let consent = env.consent_pda(&sponsor.pubkey(), &t.offer_id, &r.pubkey());
    let i = env.ix(chebler::accounts::RevokeConsent { reviewer: r.pubkey(), consent }, ix::RevokeConsent {});
    env.send(&[i], &[&r]).unwrap();
    let i = env.create_ix(sponsor.pubkey(), &t);
    assert_fails(env.send(&[i], &[&sponsor]));
}

#[test]
fn non_admin_cannot_edit_mint_allowlist() {
    let mut env = Env::new();
    let x = env.stranger.insecure_clone();
    let i = env.ix(
        chebler::accounts::EditMints { admin: x.pubkey(), config: env.config, mint: env.project_mint },
        ix::RemoveMint { stable: false },
    );
    assert_fails(env.send(&[i], &[&x]));
}

// ------------------------------------------- terminal record / duplicates

#[test]
fn duplicate_claim_and_reinit_rejected() {
    let mut env = Env::new();
    let d = to_review(&mut env, 50);
    env.approve(&d).unwrap();
    env.claim(&d, PayoutChoice::Stablecoin).unwrap();
    // duplicate claims fail (vaults are gone and the record is terminal)
    assert_fails(env.claim(&d, PayoutChoice::ProjectTokens));
    assert_fails(env.claim(&d, PayoutChoice::Stablecoin));
    env.assert_conserved(&d, (0, STABLE_AMT, SP, SS - STABLE_AMT));
    // same agreement ID cannot be re-initialised (tombstone persists)
    let sponsor = env.sponsor.insecure_clone();
    let r = env.reviewer.insecure_clone();
    env.consent(&r, sponsor.pubkey(), d.terms.offer_id, d.hash, T0 + 5000).unwrap();
    let i = env.create_ix(sponsor.pubkey(), &d.terms);
    assert_fails(env.send(&[i], &[&sponsor]));
    // vaults are closed after settlement, so any further payout attempt fails
    // account validation before reaching the handler
    let s = env.stranger.insecure_clone();
    env.set_time(T0 + DELIVER_IN);
    assert_fails(env.settle(&d, &s, ix::RefundExpired {}));
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::ClaimedStable);
}

// ------------------------------------------------ vaults and destinations

#[test]
fn unsolicited_vault_deposits_return_to_sponsor_without_blocking() {
    let mut env = Env::new();
    let t = env.terms([60; 16]);
    let agreement = env.agreement_pda(&env.sponsor.pubkey(), &t.offer_id);
    // attacker pre-creates the stable vault with a stray balance before funding
    let sv = ata(&agreement, &env.stable_mint);
    env.put_token(sv, env.stable_mint, agreement, 7);
    let d = env.funded_with(t);
    // and drops more project tokens in later
    let pv = ata(&agreement, &env.project_mint);
    let cur = env.balance(&pv);
    env.put_token(pv, env.project_mint, agreement, cur + 11);
    env.accept(&d).unwrap();
    env.submit(&d).unwrap();
    env.approve(&d).unwrap();
    env.claim(&d, PayoutChoice::Stablecoin).unwrap();
    let a = env.agreement(&d.agreement);
    assert_eq!(a.surplus_stable_to_sponsor, 7);
    assert_eq!(a.surplus_project_to_sponsor, 11);
    let b = env.balances(&d);
    assert_eq!(b, (0, STABLE_AMT, SP + 11, SS - STABLE_AMT + 7));
    // contributor receives exactly the agreed amount; surplus never goes to them
    assert_eq!(a.paid_stable_to_contributor, STABLE_AMT);
}

#[test]
fn payout_cannot_be_redirected_to_attacker_accounts() {
    let mut env = Env::new();
    let d = to_review(&mut env, 61);
    env.approve(&d).unwrap();
    let attacker = Keypair::new();
    let c = env.contributor.insecure_clone();
    // attacker-owned ATA as contributor destination
    let mut accts = env.settle_accounts(&d, c.pubkey(), c.pubkey());
    accts.contributor_stable_ata = ata(&attacker.pubkey(), &env.stable_mint);
    let i = env.ix(accts, ix::Claim { choice: PayoutChoice::Stablecoin });
    assert_err(env.send(&[i], &[&c]), E::WrongAccount);
    // attacker as "sponsor" rent/remainder recipient
    let mut accts = env.settle_accounts(&d, c.pubkey(), c.pubkey());
    accts.sponsor = attacker.pubkey();
    let i = env.ix(accts, ix::Claim { choice: PayoutChoice::Stablecoin });
    assert_err(env.send(&[i], &[&c]), E::WrongAccount);
    // sponsor destination swapped for an attacker ATA
    let mut accts = env.settle_accounts(&d, c.pubkey(), c.pubkey());
    accts.sponsor_project_ata = ata(&attacker.pubkey(), &env.project_mint);
    let i = env.ix(accts, ix::Claim { choice: PayoutChoice::Stablecoin });
    assert_err(env.send(&[i], &[&c]), E::WrongAccount);
    // the real claim still works
    env.claim(&d, PayoutChoice::Stablecoin).unwrap();
}

#[test]
fn wrong_vault_or_mint_rejected() {
    let mut env = Env::new();
    let d = to_review(&mut env, 62);
    let other = env.funded(63);
    env.approve(&d).unwrap();
    let c = env.contributor.insecure_clone();
    let mut accts = env.settle_accounts(&d, c.pubkey(), c.pubkey());
    accts.stable_vault = ata(&other.agreement, &env.stable_mint);
    let i = env.ix(accts, ix::Claim { choice: PayoutChoice::Stablecoin });
    assert_fails(env.send(&[i], &[&c]));
    let mut accts = env.settle_accounts(&d, c.pubkey(), c.pubkey());
    accts.stable_mint = env.project_mint;
    let i = env.ix(accts, ix::Claim { choice: PayoutChoice::Stablecoin });
    assert_fails(env.send(&[i], &[&c]));
}

#[test]
fn contributor_closing_own_account_cannot_block_fallback() {
    let mut env = Env::new();
    let d = to_review(&mut env, 64);
    env.dispute(&d).unwrap();
    // contributor's stable ATA exists but is owned by someone else (reassigned)
    let c_ata = ata(&env.contributor.pubkey(), &env.stable_mint);
    env.put_token(c_ata, env.stable_mint, Keypair::new().pubkey(), 0);
    env.set_time(T0 + 100 + DISPUTE);
    let x = env.stranger.insecure_clone();
    env.settle(&d, &x, ix::ExecuteFallback {}).unwrap();
    assert_eq!(env.agreement(&d.agreement).outcome, Outcome::FallbackPaid);
}

#[test]
fn third_party_payer_pays_for_missing_destination_accounts() {
    let mut env = Env::new();
    let d = to_review(&mut env, 65);
    env.approve(&d).unwrap();
    let c = env.contributor.insecure_clone();
    let payer = env.stranger.insecure_clone();
    let accts = env.settle_accounts(&d, c.pubkey(), payer.pubkey());
    let i = env.ix(accts, ix::Claim { choice: PayoutChoice::ProjectTokens });
    env.send(&[i], &[&payer, &c]).unwrap();
    env.assert_conserved(&d, (PROJECT_AMT, 0, SP - PROJECT_AMT, SS));
}
