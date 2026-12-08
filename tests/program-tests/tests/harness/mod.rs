//! LiteSVM harness for the Chebler program. Time is controlled only through the
//! Clock sysvar the program reads; nothing in the program is bypassed.
#![allow(dead_code)]

use anchor_lang::prelude::Pubkey;
use anchor_lang::solana_program::instruction::Instruction;
use anchor_lang::{AccountDeserialize, InstructionData, ToAccountMetas};
use anchor_spl::associated_token::get_associated_token_address as ata;
use anchor_spl::token::spl_token;
use chebler::state::*;
use litesvm::LiteSVM;
use solana_account::Account;
use solana_clock::Clock;
use solana_keypair::Keypair;
use solana_message::Message;
use solana_program_pack::Pack;
use solana_signer::Signer;
use solana_transaction::Transaction;

pub const T0: i64 = 1_800_000_000;
pub const PROJECT_DEC: u8 = 6;
pub const STABLE_DEC: u8 = 6;
pub const PROJECT_AMT: u64 = 10_000 * 1_000_000; // 10,000 test project tokens
pub const STABLE_AMT: u64 = 600 * 1_000_000; // 600 test USDC
pub const FALLBACK_AMT: u64 = 250 * 1_000_000;
pub const SPONSOR_PROJECT_START: u64 = 50_000 * 1_000_000;
pub const SPONSOR_STABLE_START: u64 = 5_000 * 1_000_000;
pub const ACCEPT_IN: i64 = 3_600;
pub const DELIVER_IN: i64 = 7 * 86_400;
pub const REVIEW: i64 = 600;
pub const DISPUTE: i64 = 900;

pub fn code(e: chebler::errors::CheblerError) -> u32 {
    6000 + e as u32
}

pub struct Env {
    pub svm: LiteSVM,
    pub admin: Keypair,
    pub sponsor: Keypair,
    pub contributor: Keypair,
    pub reviewer: Keypair,
    pub stranger: Keypair,
    pub config: Pubkey,
    pub project_mint: Pubkey,
    pub stable_mint: Pubkey,
}

pub struct Deal {
    pub terms: TermsInput,
    pub agreement: Pubkey,
    pub hash: [u8; 32],
}

impl Env {
    pub fn new() -> Self {
        let mut svm = LiteSVM::new();
        let so = concat!(env!("CARGO_MANIFEST_DIR"), "/../../target/deploy/chebler.so");
        svm.add_program_from_file(chebler::ID, so).expect("build the program first: cargo build-sbf");
        let mut env = Env {
            svm,
            admin: Keypair::new(),
            sponsor: Keypair::new(),
            contributor: Keypair::new(),
            reviewer: Keypair::new(),
            stranger: Keypair::new(),
            config: Pubkey::default(),
            project_mint: Pubkey::new_unique(),
            stable_mint: Pubkey::new_unique(),
        };
        for k in [&env.admin, &env.sponsor, &env.contributor, &env.reviewer, &env.stranger] {
            env.svm.airdrop(&k.pubkey(), 100_000_000_000).unwrap();
        }
        env.set_time(T0);
        let (pm, sm) = (env.project_mint, env.stable_mint);
        env.put_mint(pm, PROJECT_DEC, None);
        env.put_mint(sm, STABLE_DEC, None);
        let sp = env.sponsor.pubkey();
        env.put_token(ata(&sp, &pm), pm, sp, SPONSOR_PROJECT_START);
        env.put_token(ata(&sp, &sm), sm, sp, SPONSOR_STABLE_START);

        env.config = Pubkey::find_program_address(&[CONFIG_SEED, env.admin.pubkey().as_ref()], &chebler::ID).0;
        let admin = env.admin.insecure_clone();
        env.send(
            &[env.ix(
                chebler::accounts::InitConfig {
                    admin: admin.pubkey(),
                    config: env.config,
                    system_program: anchor_lang::system_program::ID,
                },
                chebler::instruction::InitConfig {},
            )],
            &[&admin],
        )
        .unwrap();
        env.add_mint(sm, true).unwrap();
        env.add_mint(pm, false).unwrap();
        env
    }

    // ----------------------------------------------------------- utilities

    pub fn set_time(&mut self, t: i64) {
        let mut c: Clock = self.svm.get_sysvar();
        c.unix_timestamp = t;
        c.slot += 1;
        self.svm.set_sysvar(&c);
    }

    pub fn ix(&self, accts: impl ToAccountMetas, data: impl InstructionData) -> Instruction {
        Instruction { program_id: chebler::ID, accounts: accts.to_account_metas(None), data: data.data() }
    }

    /// Send with the first signer as fee payer. Returns the custom error code on failure.
    pub fn send(&mut self, ixs: &[Instruction], signers: &[&Keypair]) -> Result<(), String> {
        self.svm.expire_blockhash();
        let msg = Message::new(ixs, Some(&signers[0].pubkey()));
        let tx = Transaction::new(signers, msg, self.svm.latest_blockhash());
        self.svm.send_transaction(tx).map(|_| ()).map_err(|e| format!("{:?}", e.err))
    }

    pub fn put_mint(&mut self, mint: Pubkey, decimals: u8, freeze: Option<Pubkey>) {
        let mut data = vec![0u8; spl_token::state::Mint::LEN];
        spl_token::state::Mint {
            mint_authority: None.into(),
            supply: u64::MAX / 4,
            decimals,
            is_initialized: true,
            freeze_authority: freeze.into(),
        }
        .pack_into_slice(&mut data);
        let lamports = self.svm.minimum_balance_for_rent_exemption(data.len());
        self.svm
            .set_account(mint, Account { lamports, data, owner: spl_token::ID, executable: false, rent_epoch: 0 })
            .unwrap();
    }

    pub fn put_token(&mut self, addr: Pubkey, mint: Pubkey, owner: Pubkey, amount: u64) {
        let mut data = vec![0u8; spl_token::state::Account::LEN];
        spl_token::state::Account {
            mint,
            owner,
            amount,
            delegate: None.into(),
            state: spl_token::state::AccountState::Initialized,
            is_native: None.into(),
            delegated_amount: 0,
            close_authority: None.into(),
        }
        .pack_into_slice(&mut data);
        let lamports = self.svm.minimum_balance_for_rent_exemption(data.len());
        self.svm
            .set_account(addr, Account { lamports, data, owner: spl_token::ID, executable: false, rent_epoch: 0 })
            .unwrap();
    }

    pub fn balance(&self, token_account: &Pubkey) -> u64 {
        match self.svm.get_account(token_account) {
            Some(a) if a.owner == spl_token::ID && a.data.len() == spl_token::state::Account::LEN => {
                spl_token::state::Account::unpack(&a.data).unwrap().amount
            }
            _ => 0,
        }
    }

    pub fn exists(&self, k: &Pubkey) -> bool {
        self.svm.get_account(k).map(|a| a.lamports > 0).unwrap_or(false)
    }

    pub fn agreement(&self, k: &Pubkey) -> Agreement {
        let a = self.svm.get_account(k).expect("agreement account");
        Agreement::try_deserialize(&mut a.data.as_slice()).unwrap()
    }

    pub fn add_mint(&mut self, mint: Pubkey, stable: bool) -> Result<(), String> {
        let admin = self.admin.insecure_clone();
        let ix = self.ix(
            chebler::accounts::EditMints { admin: admin.pubkey(), config: self.config, mint },
            chebler::instruction::AddMint { stable },
        );
        self.send(&[ix], &[&admin])
    }

    // ------------------------------------------------------- deal helpers

    pub fn terms(&self, offer_id: [u8; 16]) -> TermsInput {
        TermsInput {
            offer_id,
            contributor: self.contributor.pubkey(),
            reviewer: self.reviewer.pubkey(),
            project_mint: self.project_mint,
            stable_mint: self.stable_mint,
            project_amount: PROJECT_AMT,
            stable_amount: STABLE_AMT,
            fallback_stable_amount: FALLBACK_AMT,
            accept_deadline: T0 + ACCEPT_IN,
            deliver_deadline: T0 + DELIVER_IN,
            review_duration: REVIEW,
            dispute_duration: DISPUTE,
            evidence_policy_hash: [7u8; 32],
        }
    }

    pub fn agreement_pda(&self, sponsor: &Pubkey, offer_id: &[u8; 16]) -> Pubkey {
        Pubkey::find_program_address(&[AGREEMENT_SEED, sponsor.as_ref(), offer_id.as_ref()], &chebler::ID).0
    }

    pub fn consent_pda(&self, sponsor: &Pubkey, offer_id: &[u8; 16], reviewer: &Pubkey) -> Pubkey {
        Pubkey::find_program_address(
            &[CONSENT_SEED, sponsor.as_ref(), offer_id.as_ref(), reviewer.as_ref()],
            &chebler::ID,
        )
        .0
    }

    pub fn consent(&mut self, reviewer: &Keypair, sponsor: Pubkey, offer_id: [u8; 16], hash: [u8; 32], expires_at: i64) -> Result<(), String> {
        let consent = self.consent_pda(&sponsor, &offer_id, &reviewer.pubkey());
        let ix = self.ix(
            chebler::accounts::ConsentReview {
                reviewer: reviewer.pubkey(),
                consent,
                system_program: anchor_lang::system_program::ID,
            },
            chebler::instruction::ConsentReview { sponsor, offer_id, terms_hash: hash, expires_at },
        );
        self.send(&[ix], &[reviewer])
    }

    pub fn create_ix(&self, sponsor: Pubkey, t: &TermsInput) -> Instruction {
        let agreement = self.agreement_pda(&sponsor, &t.offer_id);
        self.ix(
            chebler::accounts::CreateAndFund {
                sponsor,
                config: self.config,
                agreement,
                consent: self.consent_pda(&sponsor, &t.offer_id, &t.reviewer),
                reviewer: t.reviewer,
                project_mint: t.project_mint,
                stable_mint: t.stable_mint,
                project_vault: ata(&agreement, &t.project_mint),
                stable_vault: ata(&agreement, &t.stable_mint),
                sponsor_project_source: ata(&sponsor, &t.project_mint),
                sponsor_stable_source: ata(&sponsor, &t.stable_mint),
                token_program: spl_token::ID,
                associated_token_program: anchor_spl::associated_token::ID,
                system_program: anchor_lang::system_program::ID,
            },
            chebler::instruction::CreateAndFund { terms: *t },
        )
    }

    /// Consent + create_and_fund with default terms.
    pub fn funded(&mut self, offer: u8) -> Deal {
        let t = self.terms([offer; 16]);
        self.funded_with(t)
    }

    pub fn funded_with(&mut self, t: TermsInput) -> Deal {
        let sponsor = self.sponsor.insecure_clone();
        let hash = chebler::terms::terms_hash(&chebler::ID, &sponsor.pubkey(), &t);
        let reviewer = self.reviewer.insecure_clone();
        let now: Clock = self.svm.get_sysvar();
        self.consent(&reviewer, sponsor.pubkey(), t.offer_id, hash, now.unix_timestamp + 86_400).unwrap();
        let ix = self.create_ix(sponsor.pubkey(), &t);
        self.send(&[ix], &[&sponsor]).unwrap();
        Deal { agreement: self.agreement_pda(&sponsor.pubkey(), &t.offer_id), terms: t, hash }
    }

    pub fn act(&mut self, d: &Deal, actor: &Keypair, data: impl InstructionData) -> Result<(), String> {
        let ix = self.ix(chebler::accounts::Act { agreement: d.agreement, actor: actor.pubkey() }, data);
        self.send(&[ix], &[actor])
    }

    pub fn settle_accounts(&self, d: &Deal, authority: Pubkey, payer: Pubkey) -> chebler::accounts::Settle {
        let a = d.agreement;
        let (pm, sm) = (d.terms.project_mint, d.terms.stable_mint);
        let (s, c) = (self.sponsor.pubkey(), d.terms.contributor);
        chebler::accounts::Settle {
            agreement: a,
            authority,
            payer,
            sponsor: s,
            contributor: c,
            project_mint: pm,
            stable_mint: sm,
            project_vault: ata(&a, &pm),
            stable_vault: ata(&a, &sm),
            contributor_project_ata: ata(&c, &pm),
            contributor_stable_ata: ata(&c, &sm),
            sponsor_project_ata: ata(&s, &pm),
            sponsor_stable_ata: ata(&s, &sm),
            token_program: spl_token::ID,
            associated_token_program: anchor_spl::associated_token::ID,
            system_program: anchor_lang::system_program::ID,
        }
    }

    /// Run a settlement-capable instruction with `actor` as authority and fee payer.
    pub fn settle(&mut self, d: &Deal, actor: &Keypair, data: impl InstructionData) -> Result<(), String> {
        let accts = self.settle_accounts(d, actor.pubkey(), actor.pubkey());
        let ix = self.ix(accts, data);
        self.send(&[ix], &[actor])
    }

    pub fn accept(&mut self, d: &Deal) -> Result<(), String> {
        let c = self.contributor.insecure_clone();
        self.act(d, &c, chebler::instruction::Accept { terms_hash: d.hash })
    }

    pub fn submit(&mut self, d: &Deal) -> Result<(), String> {
        let c = self.contributor.insecure_clone();
        self.act(d, &c, chebler::instruction::Submit { evidence_digest: [9u8; 32], evidence_id: [3u8; 16] })
    }

    pub fn approve(&mut self, d: &Deal) -> Result<(), String> {
        let s = self.sponsor.insecure_clone();
        self.act(d, &s, chebler::instruction::Approve {})
    }

    pub fn dispute(&mut self, d: &Deal) -> Result<(), String> {
        let s = self.sponsor.insecure_clone();
        self.act(d, &s, chebler::instruction::OpenDispute { dispute_digest: [5u8; 32] })
    }

    pub fn claim(&mut self, d: &Deal, choice: PayoutChoice) -> Result<(), String> {
        let c = self.contributor.insecure_clone();
        self.settle(d, &c, chebler::instruction::Claim { choice })
    }

    pub fn rule(&mut self, d: &Deal, award: Award) -> Result<(), String> {
        let r = self.reviewer.insecure_clone();
        self.settle(d, &r, chebler::instruction::Rule { award })
    }

    /// Balances (contributor_project, contributor_stable, sponsor_project, sponsor_stable).
    pub fn balances(&self, d: &Deal) -> (u64, u64, u64, u64) {
        let (pm, sm) = (d.terms.project_mint, d.terms.stable_mint);
        let (s, c) = (self.sponsor.pubkey(), d.terms.contributor);
        (self.balance(&ata(&c, &pm)), self.balance(&ata(&c, &sm)), self.balance(&ata(&s, &pm)), self.balance(&ata(&s, &sm)))
    }

    /// Escrow conservation: after a terminal outcome, both vaults are closed and
    /// every agreed base unit is in a party's account.
    pub fn assert_conserved(&self, d: &Deal, expect: (u64, u64, u64, u64)) {
        let a = self.agreement(&d.agreement);
        assert_eq!(a.state, AgreementState::Closed);
        assert!(!self.exists(&ata(&d.agreement, &d.terms.project_mint)), "project vault closed");
        assert!(!self.exists(&ata(&d.agreement, &d.terms.stable_mint)), "stable vault closed");
        let got = self.balances(d);
        assert_eq!(got, expect, "balances (c_proj, c_stable, s_proj, s_stable)");
        assert_eq!(got.0 + got.2, SPONSOR_PROJECT_START, "project conserved");
        assert_eq!(got.1 + got.3, SPONSOR_STABLE_START, "stable conserved");
        assert_eq!(a.paid_project_to_contributor, got.0);
        assert_eq!(a.paid_stable_to_contributor, got.1);
    }
}

pub fn assert_err(r: Result<(), String>, e: chebler::errors::CheblerError) {
    let want = format!("Custom({})", code(e));
    match r {
        Ok(()) => panic!("expected error {want}, got success"),
        Err(s) => assert!(s.contains(&want), "expected {want}, got {s}"),
    }
}

pub fn assert_fails(r: Result<(), String>) {
    assert!(r.is_err(), "expected failure");
}
