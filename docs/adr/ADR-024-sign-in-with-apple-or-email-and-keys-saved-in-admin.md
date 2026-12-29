# ADR-024: Sign in with Apple or an email address, and sign-in and payment keys saved in Admin

- **Status:** Proposed (owner asked for it, 29 Dec 2026). Amends ADR-004 (Google only) and ADR-011 (PayHere details in `.env` only).
- **Deciders:** Product owner (client), development lead

## Context

Students could sign in with Google only. The owner wants Apple and ordinary registration too, and wants to enter the
Google, Apple and PayHere keys in the administration area instead of on the server.

## Decision

**Apple.** Authorization code flow, like Google. Apple answers with a form POST from its own site, so the state cookie for
this flow is `SameSite=None`; it is random, single-use, `HttpOnly`, and must equal the returned state. The client secret is
signed with the `.p8` key for each request and lasts five minutes.

**Email and password.**

1. No account exists until the person opens a link sent to the address, and the password is chosen there. Nobody can hold an
   address they don't control, or know the password of an account someone else confirms.
2. The link's code is 256 random bits, stored as a SHA-256 hash, works once (24 hours to register, 1 hour for a password) and
   sits after `#`, so it isn't sent to servers or written to logs.
3. Passwords: at least 10 characters, at most 72 bytes, common ones refused, bcrypt. A new password ends every other session.
4. Answers don't tell whether an address has an account. Ten wrong passwords in 15 minutes for one address, or four messages
   in an hour, have to wait. The gateway also limits each internet address.
5. Administrators and reviewers can't use a password: there is no second factor, and they can change what students see.
6. The person says they are 16 or over; the time is kept. Google and Apple accounts are not asked (see Consequences).

**One person, one account.** Someone who signs in another way with the same address joins their existing account, because every
address was proven when its account was opened and Google and Apple verify theirs. Staff accounts are never joined this way.

**Keys saved in Admin** follow ADR-023: AES-256-GCM, the setting's name bound to each ciphertext, the encryption key from
`SETTINGS_SECRET_KEY` or a file in the service's own volume, at most the last four characters ever shown (none of the mail
password or Apple's key), every change in the
audit log without the secret. Each service keeps its own: identity-service has Google, Apple and email, subscription-service
has PayHere. Saved settings come before the environment. In addition:

- A new mail server, port or user name needs the password again, so a stolen admin session can't send it elsewhere.
- A change that would leave the administrator making it without a way to sign in is refused.
- The Apple Team ID can't change once students use Apple: Apple gives each team different identities.
- Sandbox PayHere details are refused, and ignored if found, on a server with the `prod` profile.
- Results of payments begun before PayHere details changed are accepted with the old ones for 48 hours, never across
  sandbox and live.
- `IDENTITY_IGNORE_SAVED_SETTINGS=true` and `PAYMENTS_IGNORE_SAVED_SETTINGS=true` go back to the environment.

## Consequences

- Apple needs a paid Apple Developer account and an https site. Email needs a mail server and a sender domain with SPF and
  DKIM. To reach students who hide their address, that domain is also registered with Apple's email relay service.
- An administrator can replace a key but not read it. Someone who takes over an admin session could replace the PayHere
  details with their own and receive payments; the audit log shows it. A second approval for payment changes is a sensible
  next step.
- Backups that hold both a database and its key volume can reveal the secrets; keep them private.
- Sri Lanka's Personal Data Protection Act treats a person under 16 as a child, whose parent must consent. Only the email
  form asks about age. The owner has to decide how consent works before accounts are opened to younger students.
