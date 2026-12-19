# Passbook privacy policy

Draft, 1 December 2026. Before publishing: host this page at a public web address, and fill in the two items marked **[to fill]**.
The consent and deletion behaviour it describes is now in the app (`STARTUP_TRANSFORMATION.md`, S1, S11, S12); check it against the build that ships before it goes live.

## The short version

Passbook builds your ledger on your phone. We, the developer, run no server and never receive your emails, transactions, balances, statements or documents. The only things that can reach us are ones you choose to send yourself: feedback in your own words, a counts-only coverage report, and the masked layout of a statement (see below). There is no Passbook account, no advertising and no analytics.

## What Passbook reads

- **Gmail (read-only).** After you connect a Google account, the app searches your mailbox for emails from banks, card issuers and brokers, and downloads those emails and their statement attachments to your phone. It cannot send, change or delete email.
- **What you type in.** Transactions, balances, bills, budgets, goals, notes, tags, passwords for statement PDFs, and documents you attach.

## Where it is kept

Everything is stored in the app's private storage on your phone. Statement passwords, your Gemini key (if you add one) and your backup password are encrypted with a key held in the Android Keystore. Android's own cloud backup is switched off for Passbook.

## What leaves your phone, and when

| What | Goes to | When |
|---|---|---|
| Requests for your bank emails and attachments | Google (Gmail) | When you connect Gmail and on each sync |
| The text of bank alert emails | Google (Gemini API), using **your own** API key | Only if you add a Gemini key (Settings → Gemini). Then on each sync, including in the background |
| The text of statements, with account, card, PAN and phone numbers taken out first, and every row | Google (Gemini API), using your own key | Only if you add a Gemini key |
| In Ask Passbook: your question, and the parts of your records needed to answer it (payees, amounts, dates, categories, tags, titles, notes, account names with only their last 4 digits, balances and holdings) | Google (Gemini API), using your own key | Only if you add a Gemini key. Then only when you ask a question, while the app is open |
| Your backup file | Your own Google Drive, in a folder only Passbook can see | Only if you turn on Drive backup. It is encrypted with your backup password |
| A request for the daily mutual fund price list | AMFI (portal.amfiindia.com) | After a sync, if you hold funds. Nothing about you is sent beyond the request itself |
| The link inside a statement email | Your bank's own website | When a bank sends a statement as a link instead of an attachment |
| The website names of merchants and banks shown on screen | Google's icon service | To show their logos |
| A request to withdraw the Gmail and Drive access you gave | Google | Only when you use "Delete all my data" |

Nothing is sent anywhere else. Removing the Gemini key (Settings → Gemini) stops everything that goes to Gemini at once.

Passbook contains no advertising or analytics code of its own. One Google library in the app, the one that runs on-device Gemini (ML Kit), comes with usage reporting to Google: left as it is, it would keep a record of events on the phone and upload them to firebaselogging.googleapis.com. Passbook takes out the three parts of that library that do this (the one that finds where to send reports, the upload job and its alarm receiver), so no report is stored or sent.

On-device Gemini itself is part of Android (its AICore system app), not of Passbook. Passbook hands it text on your phone and gets an answer back. Anything AICore reports to Google about its own use, and the download of its model, is done by Android under Google's terms for it, and is outside what Passbook can see or control.

## What you may choose to send to the developer

Passbook never sends the developer anything.

**About Gemini keys.** With a free-tier Gemini API key, Google's terms allow it to use what is sent to improve its products, and people at Google may read it. With a paid key they do not. Passbook says this under the key field. Without a key, emails are read and questions answered on the phone by fixed rules and, on phones that support it, by on-device Gemini Nano; nothing is sent to Gemini cloud.

**Ask Passbook with a key.** With a key saved, Gemini is told about your records so it can understand questions like "how much did I send Ravi" or "office travel this month": a short summary when you ask your first question (your accounts with their last 4 digits, categories, tags, titles, routines, your most-paid payees, bills, holdings and the last three months' totals), and then the results of the look-ups it asks Passbook to make for each question. Every figure is worked out by Passbook on your phone, and every figure in Gemini's answer is checked against those results before it is shown. Never sent: full account or card numbers, the text of statements or emails, your Gmail sign-in, your Gemini key, or statement passwords. The conversation is kept on your phone only while the app is open. The free-tier caveat above applies here too.

## Google user data: Limited Use

Passbook's use of information received from Google APIs adheres to the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements. In particular:

- Gmail data is used only to show you your own transactions, balances, holdings and bills inside the app.
- It is not transferred to anyone, except to Google's Gemini API at your explicit direction as described above, to provide that same feature (reading your emails and statements, and answering your own questions about them in Ask Passbook).
- **[to decide before launch]** A free-tier Gemini key lets Google use what is sent to improve its products, which is not compatible with the Limited Use rule below for Gmail-derived data. Before a public release, either require a paid-tier key for every feature that sends Gmail-derived data (email reading, statements, Ask full context), or remove this sentence's exception. See `docs/launch/PLAY_CONSOLE.md`.
- It is not used for advertising, is not sold, and is not used to train or improve any generalised AI or machine-learning model.
- No person other than you reads it. The developer has no access to it.

## Deleting your data

- **In the app:** Settings → Your data → Delete all my data removes every database, file, setting and stored key from the phone and asks Google to withdraw the access you gave. While sample data is open the row explains this and deletes nothing; leave sample data first.
- **Uninstalling** the app removes everything stored on the phone.
- **Drive backups** are files in your own Google Drive; delete them there, or from the Backup screen.
- **After a restore**, what the restore replaced is kept in the app's private storage on your phone for 30 days, so you can put it back from the Backup screen. It is never part of a backup or sent anywhere. It is removed after 30 days, by the next restore, or at once by Delete all my data.
- **Google access** can also be removed at any time at myaccount.google.com → Security → Third-party access.

Because we hold none of your data, there is nothing for us to delete on our side.

## Children

Passbook is for adults. It is not directed at anyone under 18.

## Changes

If this policy changes, the new version is posted at the same address with a new date, and the app points to it from Settings → About.

## Contact

**[to fill: developer name and a contact email address]**
**[to fill: the public web address of this policy]**
