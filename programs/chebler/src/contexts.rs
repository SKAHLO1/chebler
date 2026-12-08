use anchor_lang::prelude::*;
use anchor_spl::associated_token::AssociatedToken;
use anchor_spl::token::{self, Mint, Token, TokenAccount, TransferChecked};

use crate::errors::CheblerError;
use crate::state::*;

// ------------------------------------------------------------------- config

#[derive(Accounts)]
pub struct InitConfig<'info> {
    #[account(mut)]
    pub admin: Signer<'info>,
    #[account(
        init,
        payer = admin,
        space = 8 + Config::INIT_SPACE,
        seeds = [CONFIG_SEED, admin.key().as_ref()],
        bump
    )]
    pub config: Account<'info, Config>,
    pub system_program: Program<'info, System>,
}

#[derive(Accounts)]
pub struct EditMints<'info> {
    pub admin: Signer<'info>,
    #[account(
        mut,
        seeds = [CONFIG_SEED, admin.key().as_ref()],
        bump = config.bump,
        has_one = admin @ CheblerError::Unauthorized
    )]
    pub config: Account<'info, Config>,
    pub mint: Account<'info, Mint>,
}

// ------------------------------------------------------------------ consent

#[derive(Accounts)]
#[instruction(sponsor: Pubkey, offer_id: [u8; 16])]
pub struct ConsentReview<'info> {
    #[account(mut)]
    pub reviewer: Signer<'info>,
    #[account(
        init,
        payer = reviewer,
        space = 8 + ReviewerConsent::INIT_SPACE,
        seeds = [CONSENT_SEED, sponsor.as_ref(), offer_id.as_ref(), reviewer.key().as_ref()],
        bump
    )]
    pub consent: Account<'info, ReviewerConsent>,
    pub system_program: Program<'info, System>,
}

#[derive(Accounts)]
pub struct RevokeConsent<'info> {
    #[account(mut)]
    pub reviewer: Signer<'info>,
    #[account(
        mut,
        close = reviewer,
        seeds = [CONSENT_SEED, consent.sponsor.as_ref(), consent.offer_id.as_ref(), reviewer.key().as_ref()],
        bump = consent.bump,
        has_one = reviewer @ CheblerError::Unauthorized
    )]
    pub consent: Account<'info, ReviewerConsent>,
}

// ------------------------------------------------------------ create & fund

#[derive(Accounts)]
#[instruction(terms: TermsInput)]
pub struct CreateAndFund<'info> {
    /// Sponsor signs, pays rent for the agreement and vaults, and funds both reserves.
    #[account(mut)]
    pub sponsor: Signer<'info>,
    #[account(seeds = [CONFIG_SEED, config.admin.as_ref()], bump = config.bump)]
    pub config: Box<Account<'info, Config>>,
    #[account(
        init,
        payer = sponsor,
        space = 8 + Agreement::INIT_SPACE,
        seeds = [AGREEMENT_SEED, sponsor.key().as_ref(), terms.offer_id.as_ref()],
        bump
    )]
    pub agreement: Box<Account<'info, Agreement>>,
    /// Consumed: closed with rent returned to the reviewer who paid for it.
    #[account(
        mut,
        close = reviewer,
        seeds = [CONSENT_SEED, sponsor.key().as_ref(), terms.offer_id.as_ref(), terms.reviewer.as_ref()],
        bump = consent.bump
    )]
    pub consent: Box<Account<'info, ReviewerConsent>>,
    /// CHECK: rent recipient for the consumed consent; pinned to the named reviewer.
    #[account(mut, address = terms.reviewer @ CheblerError::WrongAccount)]
    pub reviewer: UncheckedAccount<'info>,
    #[account(address = terms.project_mint @ CheblerError::WrongAccount)]
    pub project_mint: Box<Account<'info, Mint>>,
    #[account(address = terms.stable_mint @ CheblerError::WrongAccount)]
    pub stable_mint: Box<Account<'info, Mint>>,
    /// Program-PDA-owned associated vaults. `init_if_needed` so a third party
    /// pre-creating a vault cannot block funding; any pre-existing balance is
    /// surplus, returned to the sponsor at settlement.
    #[account(
        init_if_needed,
        payer = sponsor,
        associated_token::mint = project_mint,
        associated_token::authority = agreement,
        associated_token::token_program = token_program
    )]
    pub project_vault: Box<Account<'info, TokenAccount>>,
    #[account(
        init_if_needed,
        payer = sponsor,
        associated_token::mint = stable_mint,
        associated_token::authority = agreement,
        associated_token::token_program = token_program
    )]
    pub stable_vault: Box<Account<'info, TokenAccount>>,
    #[account(mut, token::mint = project_mint, token::authority = sponsor)]
    pub sponsor_project_source: Box<Account<'info, TokenAccount>>,
    #[account(mut, token::mint = stable_mint, token::authority = sponsor)]
    pub sponsor_stable_source: Box<Account<'info, TokenAccount>>,
    pub token_program: Program<'info, Token>,
    pub associated_token_program: Program<'info, AssociatedToken>,
    pub system_program: Program<'info, System>,
}

impl<'info> CreateAndFund<'info> {
    pub fn deposit(&self, project_amount: u64, stable_amount: u64, pd: u8, sd: u8) -> Result<()> {
        let tp = self.token_program.key();
        token::transfer_checked(
            CpiContext::new(
                tp,
                TransferChecked {
                    from: self.sponsor_project_source.to_account_info(),
                    mint: self.project_mint.to_account_info(),
                    to: self.project_vault.to_account_info(),
                    authority: self.sponsor.to_account_info(),
                },
            ),
            project_amount,
            pd,
        )?;
        token::transfer_checked(
            CpiContext::new(
                tp,
                TransferChecked {
                    from: self.sponsor_stable_source.to_account_info(),
                    mint: self.stable_mint.to_account_info(),
                    to: self.stable_vault.to_account_info(),
                    authority: self.sponsor.to_account_info(),
                },
            ),
            stable_amount,
            sd,
        )
    }
}

// --------------------------------------------------- non-payout transitions

#[derive(Accounts)]
pub struct Act<'info> {
    #[account(
        mut,
        seeds = [AGREEMENT_SEED, agreement.sponsor.as_ref(), agreement.offer_id.as_ref()],
        bump = agreement.bump
    )]
    pub agreement: Account<'info, Agreement>,
    pub actor: Signer<'info>,
}

// ------------------------------------------------------------------ payouts

/// Shared by every instruction that can reach a terminal outcome. Payout
/// destinations are the associated token accounts of the parties stored in
/// the agreement, never caller-chosen, and are created on demand by `payer`.
#[derive(Accounts)]
pub struct Settle<'info> {
    #[account(
        mut,
        seeds = [AGREEMENT_SEED, agreement.sponsor.as_ref(), agreement.offer_id.as_ref()],
        bump = agreement.bump
    )]
    pub agreement: Box<Account<'info, Agreement>>,
    /// Acting party (checked per instruction); any signer for permissionless timeouts.
    pub authority: Signer<'info>,
    /// Explicit fee/rent payer for any destination account that must be created.
    #[account(mut)]
    pub payer: Signer<'info>,
    /// CHECK: pinned to the stored sponsor; receives closed-vault rent.
    #[account(mut, address = agreement.sponsor @ CheblerError::WrongAccount)]
    pub sponsor: UncheckedAccount<'info>,
    /// CHECK: pinned to the stored contributor.
    #[account(address = agreement.contributor @ CheblerError::WrongAccount)]
    pub contributor: UncheckedAccount<'info>,
    #[account(address = agreement.project_mint @ CheblerError::WrongAccount)]
    pub project_mint: Box<Account<'info, Mint>>,
    #[account(address = agreement.stable_mint @ CheblerError::WrongAccount)]
    pub stable_mint: Box<Account<'info, Mint>>,
    #[account(
        mut,
        associated_token::mint = project_mint,
        associated_token::authority = agreement,
        associated_token::token_program = token_program
    )]
    pub project_vault: Box<Account<'info, TokenAccount>>,
    #[account(
        mut,
        associated_token::mint = stable_mint,
        associated_token::authority = agreement,
        associated_token::token_program = token_program
    )]
    pub stable_vault: Box<Account<'info, TokenAccount>>,
    /// CHECK: verified against ATA(contributor, project_mint) in `settle`.
    #[account(mut)]
    pub contributor_project_ata: UncheckedAccount<'info>,
    /// CHECK: verified against ATA(contributor, stable_mint) in `settle`.
    #[account(mut)]
    pub contributor_stable_ata: UncheckedAccount<'info>,
    /// CHECK: verified against ATA(sponsor, project_mint) in `settle`.
    #[account(mut)]
    pub sponsor_project_ata: UncheckedAccount<'info>,
    /// CHECK: verified against ATA(sponsor, stable_mint) in `settle`.
    #[account(mut)]
    pub sponsor_stable_ata: UncheckedAccount<'info>,
    pub token_program: Program<'info, Token>,
    pub associated_token_program: Program<'info, AssociatedToken>,
    pub system_program: Program<'info, System>,
}
