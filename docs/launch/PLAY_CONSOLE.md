# Play Console and Google verification: what to enter, and what blocks launch

Prepared 1 December 2026 from the policy research in `STARTUP_TRANSFORMATION.md`. Nothing here has been submitted.

## Blockers, in the order to clear them

| # | Blocker | Who | State |
|---|---|---|---|
| 1 | Target API 36 (required for new apps since 31 Aug 2026) | Code | Done: the app compiles against and targets 36 |
| 2 | Release signing key | You | Not created (`RELEASE.md` has the steps). Its SHA-1 must be added to the Google Cloud OAuth client |
| 3 | Google OAuth verification for the restricted Gmail scope | You, with the material below | Not started. Until it passes, sign-in shows a warning and stops at 100 users |
| 4 | Privacy policy at a public address | You | Draft in `PRIVACY_POLICY.md` |
| 5 | Closed test: 12 testers for 14 days (personal developer accounts created after Nov 2023) | You | Not started; this is the longest wait, so start it first |
| 6 | Developer identity verification and package registration (worldwide from Jan 2027) | You | Not started |

## Google OAuth verification (Gmail read-only)

- **Scope requested:** `https://www.googleapis.com/auth/gmail.readonly` (restricted) and `https://www.googleapis.com/auth/drive.file` (not sensitive).
- **Why the scope is needed (justification text):** "Passbook builds a personal ledger from the transaction alerts and account statements the user's own banks email them. It searches the mailbox for messages from banks, card issuers and brokers and reads their text and PDF attachments on the device. No narrower scope gives access to message bodies and attachments. The app never sends, modifies or deletes mail."
- **Permitted use category:** reporting or monitoring for the user's own benefit (Google names expense tracking as an example).
- **Where data goes:** processed and stored on the device only. No developer server exists. The single optional transfer is to Google's Gemini API with the user's own key, after an explicit consent screen.
- **Security assessment (CASA):** required when restricted-scope data is sent to or through a server. With no server, it may not be required; Google decides during review. If asked, the usual tier costs about US$500–600 a year from an approved assessor. This is unconfirmed until Google replies.
- **Demo video must show:** the consent screen with the app name, the sign-in, the Gmail data appearing as transactions, the Gemini consent screen, and Delete all my data.
- **Risk to settle before submitting:** email text sent to Gemini on a free-tier key can be used by Google to improve its models, which sits badly with Limited Use. The app now defaults to on-device reading, keeps cloud reading of statements off until switched on, and asks for consent before a key is saved; the consent text recommends a paid key. Consider removing cloud reading of emails from the public build entirely if Google objects.

## Data safety form

Processing that stays on the phone is not "collected". Anything sent off the phone is.

| Data type | Collected | Shared | Purpose | Optional | Notes |
|---|---|---|---|---|---|
| Messages → Emails | Yes | No | App functionality | Yes | Only when the user adds a Gemini key (sent to Gemini API at the user's direction) |
| Financial info → Purchase history | Yes | No | App functionality | Yes | Same condition; also inside Drive backups |
| Financial info → Other financial info | Yes | No | App functionality | Yes | Balances, holdings in statements and backups |
| Files and docs | Yes | No | App functionality | Yes | Drive backup only |

- Data is encrypted in transit: **Yes**.
- Users can request deletion: **Yes** (in-app "Delete all my data"; Drive files are in the user's own Drive).
- A transfer the user starts, or one made after a prominent disclosure and consent, does not count as "sharing".

## Other declarations

- **Financial features declaration** (required of every app): personal finance / budgeting tool. No loans, no credit, no investment advice, no payments.
- **Content rating:** answer the questionnaire; set the target audience to 18 and over (the on-device Gemini terms require adult users).
- **Permissions:** `INTERNET`, `POST_NOTIFICATIONS`. No SMS, call log, contacts, location or accessibility use, so none of the restricted-permission declarations apply.
- **Account deletion link:** Passbook has no account of its own. Provide the privacy policy's "Deleting your data" section as the deletion page.
- **Ads:** none.

## Things that are not ready and should be said plainly in the listing

- Coverage depends on the bank emailing each transaction. UPI payments from banks that only send SMS are not seen.
- Android only. No web or iOS app.
- On-device Gemini works only on recent flagship phones; other phones use fixed rules.
