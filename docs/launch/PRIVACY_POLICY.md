# Passbook privacy policy

Draft, 1 December 2026. Before publishing: host this page at a public web address, and fill in the two items marked **[to fill]**.
It describes the app as it will behave once the consent and deletion changes listed in `STARTUP_TRANSFORMATION.md` (S1, S11, S12) are merged; check it against the app before it goes live.

## The short version

Passbook builds your ledger on your phone. We, the developer, run no server and never receive your emails, transactions, balances, statements or documents. There is no Passbook account, no advertising and no analytics.

## What Passbook reads

- **Gmail (read-only).** After you connect a Google account, the app searches your mailbox for emails from banks, card issuers and brokers, and downloads those emails and their statement attachments to your phone. It cannot send, change or delete email.
- **What you type in.** Transactions, balances, bills, budgets, goals, notes, tags, passwords for statement PDFs, and documents you attach.

## Where it is kept

Everything is stored in the app's private storage on your phone. Statement passwords, your Gemini key (if you add one) and your backup password are encrypted with a key held in the Android Keystore. Android's own cloud backup is switched off for Passbook.

## What leaves your phone, and when

| What | Goes to | When |
|---|---|---|
| Requests for your bank emails and attachments | Google (Gmail) | When you connect Gmail and on each sync |
| The text of bank alert emails | Google (Gemini API), using **your own** API key | Only if you add a Gemini key and agree on the screen that explains this. Then on each sync, including in the background |
| The text of statements, including account numbers and every row | Google (Gemini API), using your own key | Only if you also switch on "Send statements to Gemini cloud" |
| Your backup file | Your own Google Drive, in a folder only Passbook can see | Only if you turn on Drive backup. It is encrypted with your backup password |
| A request for the daily mutual fund price list | AMFI (portal.amfiindia.com) | After a sync, if you hold funds. Nothing about you is sent beyond the request itself |
| The link inside a statement email | Your bank's own website | When a bank sends a statement as a link instead of an attachment |
| The website names of merchants and banks shown on screen | Google's icon service | Only if you turn on "Logos from the web" |

Nothing is sent anywhere else. Passbook contains no advertising or analytics code.

**About Gemini keys.** With a free-tier Gemini API key, Google's terms allow it to use what is sent to improve its products, and people at Google may read it. With a paid key they do not. Passbook says this before you save a key. Without a key, emails are read on the phone by fixed rules and, on phones that support it, by on-device Gemini Nano; nothing is sent to Gemini cloud.

## Google user data: Limited Use

Passbook's use of information received from Google APIs adheres to the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements. In particular:

- Gmail data is used only to show you your own transactions, balances, holdings and bills inside the app.
- It is not transferred to anyone, except to Google's Gemini API at your explicit direction as described above, to provide that same feature.
- It is not used for advertising, is not sold, and is not used to train or improve any generalised AI or machine-learning model.
- No person other than you reads it. The developer has no access to it.

## Deleting your data

- **In the app:** Profile → Delete all my data removes every database, file, setting and stored key from the phone and disconnects Google.
- **Uninstalling** the app removes everything stored on the phone.
- **Drive backups** are files in your own Google Drive; delete them there, or from the Backup screen.
- **Google access** can also be removed at any time at myaccount.google.com → Security → Third-party access.

Because we hold none of your data, there is nothing for us to delete on our side.

## Children

Passbook is for adults. It is not directed at anyone under 18.

## Changes

If this policy changes, the new version is posted at the same address with a new date, and the app points to it from Profile.

## Contact

**[to fill: developer name and a contact email address]**
**[to fill: the public web address of this policy]**
