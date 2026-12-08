use anchor_lang::prelude::*;

#[error_code]
pub enum CheblerError {
    #[msg("Sponsor, contributor and reviewer must be three distinct wallets")]
    DuplicateParties,
    #[msg("Project and stablecoin reserves must use different mints")]
    SameMint,
    #[msg("Mint is not an allowlisted test mint for this role")]
    MintNotAllowed,
    #[msg("Mint decimals do not match configuration")]
    DecimalsMismatch,
    #[msg("Mint must not have a freeze authority")]
    FreezableMint,
    #[msg("Amounts must be positive")]
    ZeroAmount,
    #[msg("Fallback amount exceeds the stablecoin reserve")]
    FallbackTooLarge,
    #[msg("Deadlines must satisfy now < accept < deliver <= horizon")]
    InvalidDeadlines,
    #[msg("Review and dispute durations must be within bounds")]
    InvalidDuration,
    #[msg("Arithmetic overflow")]
    Overflow,
    #[msg("Reviewer consent does not match these terms")]
    ConsentMismatch,
    #[msg("Reviewer consent has expired")]
    ConsentExpired,
    #[msg("Consent expiry is invalid")]
    InvalidConsentExpiry,
    #[msg("Action is not permitted in the agreement's current state")]
    InvalidState,
    #[msg("Deadline for this action has passed")]
    DeadlinePassed,
    #[msg("This timeout is not yet eligible")]
    NotYetEligible,
    #[msg("Signer is not authorised for this action")]
    Unauthorized,
    #[msg("Terms hash does not match the pinned version")]
    TermsHashMismatch,
    #[msg("Vault holds less than the agreed reserve")]
    InsufficientReserve,
    #[msg("Cancellation approval is stale for the current state")]
    StaleApproval,
    #[msg("Digest must not be empty")]
    EmptyDigest,
    #[msg("Configuration list is full")]
    ConfigFull,
    #[msg("Account does not belong to this agreement")]
    WrongAccount,
}
