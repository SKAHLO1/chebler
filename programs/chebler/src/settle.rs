use anchor_lang::prelude::*;
use anchor_spl::associated_token::{self, get_associated_token_address, Create};
use anchor_spl::token::{self, CloseAccount, TransferChecked};

use crate::contexts::Settle;
use crate::errors::CheblerError;
use crate::state::*;
use crate::{emit_state, event_kind};

impl<'info> Settle<'info> {
    /// Verify `dest` is ATA(wallet, mint); create it with `payer` if missing.
    /// Ownership of an existing ATA is deliberately not re-checked: payouts go
    /// to the derived address, so neither party can block the other by
    /// reassigning or closing their own account.
    fn ensure_ata(
        &self,
        dest: &UncheckedAccount<'info>,
        wallet: &UncheckedAccount<'info>,
        mint: AccountInfo<'info>,
    ) -> Result<()> {
        let expected = get_associated_token_address(&wallet.key(), &mint.key());
        require_keys_eq!(dest.key(), expected, CheblerError::WrongAccount);
        if dest.data_is_empty() {
            associated_token::create(CpiContext::new(
                self.associated_token_program.key(),
                Create {
                    payer: self.payer.to_account_info(),
                    associated_token: dest.to_account_info(),
                    authority: wallet.to_account_info(),
                    mint,
                    system_program: self.system_program.to_account_info(),
                    token_program: self.token_program.to_account_info(),
                },
            ))?;
        }
        Ok(())
    }

    fn pay(
        &self,
        vault: AccountInfo<'info>,
        mint: AccountInfo<'info>,
        to: AccountInfo<'info>,
        amount: u64,
        decimals: u8,
        seeds: &[&[&[u8]]],
    ) -> Result<()> {
        if amount == 0 {
            return Ok(());
        }
        token::transfer_checked(
            CpiContext::new_with_signer(
                self.token_program.key(),
                TransferChecked { from: vault, mint, to, authority: self.agreement.to_account_info() },
                seeds,
            ),
            amount,
            decimals,
        )
    }

    /// Pay out the agreed reserves and mark the agreement terminal in the same
    /// instruction. `to_c_*` go to the contributor; the remainder of each
    /// agreed reserve, plus any unsolicited surplus, goes to the sponsor. Vaults
    /// are then closed with rent to the sponsor (who paid it).
    pub fn settle(&mut self, to_c_project: u64, to_c_stable: u64, outcome: Outcome) -> Result<()> {
        let a = &self.agreement;
        require!(a.state != AgreementState::Closed, CheblerError::InvalidState);

        let pv = self.project_vault.amount;
        let sv = self.stable_vault.amount;
        // Settlement depends on available agreed reserves, never on exact equality.
        require!(pv >= a.project_amount && sv >= a.stable_amount, CheblerError::InsufficientReserve);
        let to_s_project = a.project_amount.checked_sub(to_c_project).ok_or(CheblerError::Overflow)?;
        let to_s_stable = a.stable_amount.checked_sub(to_c_stable).ok_or(CheblerError::Overflow)?;
        let surplus_p = pv - a.project_amount;
        let surplus_s = sv - a.stable_amount;
        let sponsor_p = to_s_project.checked_add(surplus_p).ok_or(CheblerError::Overflow)?;
        let sponsor_s = to_s_stable.checked_add(surplus_s).ok_or(CheblerError::Overflow)?;

        let (pd, sd) = (a.project_decimals, a.stable_decimals);
        let sponsor_key = a.sponsor;
        let offer_id = a.offer_id;
        let bump = [a.bump];
        let seeds: &[&[u8]] = &[AGREEMENT_SEED, sponsor_key.as_ref(), offer_id.as_ref(), &bump];
        let signer = &[seeds];

        let pm = self.project_mint.to_account_info();
        let sm = self.stable_mint.to_account_info();

        if to_c_project > 0 {
            self.ensure_ata(&self.contributor_project_ata, &self.contributor, pm.clone())?;
        }
        if to_c_stable > 0 {
            self.ensure_ata(&self.contributor_stable_ata, &self.contributor, sm.clone())?;
        }
        if sponsor_p > 0 {
            self.ensure_ata(&self.sponsor_project_ata, &self.sponsor, pm.clone())?;
        }
        if sponsor_s > 0 {
            self.ensure_ata(&self.sponsor_stable_ata, &self.sponsor, sm.clone())?;
        }

        let pvi = self.project_vault.to_account_info();
        let svi = self.stable_vault.to_account_info();
        self.pay(pvi.clone(), pm.clone(), self.contributor_project_ata.to_account_info(), to_c_project, pd, signer)?;
        self.pay(svi.clone(), sm.clone(), self.contributor_stable_ata.to_account_info(), to_c_stable, sd, signer)?;
        self.pay(pvi.clone(), pm, self.sponsor_project_ata.to_account_info(), sponsor_p, pd, signer)?;
        self.pay(svi.clone(), sm, self.sponsor_stable_ata.to_account_info(), sponsor_s, sd, signer)?;

        for vault in [pvi, svi] {
            token::close_account(CpiContext::new_with_signer(
                self.token_program.key(),
                CloseAccount {
                    account: vault,
                    destination: self.sponsor.to_account_info(),
                    authority: self.agreement.to_account_info(),
                },
                signer,
            ))?;
        }

        let clock = Clock::get()?;
        let a = &mut self.agreement;
        a.paid_project_to_contributor = to_c_project;
        a.paid_stable_to_contributor = to_c_stable;
        a.paid_project_to_sponsor = to_s_project;
        a.paid_stable_to_sponsor = to_s_stable;
        a.surplus_project_to_sponsor = surplus_p;
        a.surplus_stable_to_sponsor = surplus_s;
        a.outcome = outcome;
        a.settled_at = clock.unix_timestamp;
        a.settled_slot = clock.slot;
        a.transition(AgreementState::Closed);
        emit_state(a, event_kind::SETTLED, clock.unix_timestamp);
        Ok(())
    }
}
