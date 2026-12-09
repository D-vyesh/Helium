-- V38: Account pre-hijack and TOTP replay protection.
--
-- Re-registering an unverified e-mail address used to overwrite the account's password at once, so
-- anyone who knew the address could replace the password before the owner verified it. The new
-- password hash now waits on the verification token it was issued with and is applied only when that
-- token is consumed.
alter table auth_email_verification_tokens add column pending_password_hash varchar(255);
alter table auth_email_verification_tokens
    add constraint ck_auth_email_verification_tokens_pending_password check (
        pending_password_hash is null
        or pending_password_hash like '$2a$%'
        or pending_password_hash like '$2b$%'
        or pending_password_hash like '$2y$%'
        or pending_password_hash like '$argon2id$%'
    );

-- A TOTP code stays valid for its whole 30 second step (plus the +/-1 step window), so a code seen
-- once could be replayed. Remember the last accepted time-step counter per MFA method and refuse any
-- code at or below it.
alter table auth_mfa_methods add column last_used_counter bigint;
