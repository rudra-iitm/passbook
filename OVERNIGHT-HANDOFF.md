# Groww holdings from statements (14 Nov, verified on the Pixel)

- Groww's monthly "Transaction and Holding Statement" PDFs are fetched, opened with your saved password and read by Gemini. Three were found and read; all add up to their printed totals.
- Each line is kept only if its ISIN, quantity, rate and value are printed in the statement and quantity × rate equals the value.
- Investments now opens with "Held, per Groww statement": 8 holdings as on 31 Oct. Seven are mutual funds valued at the latest AMFI NAV, matched by ISIN. The eighth is an unlisted share and keeps the statement's own rate.
- All 11 bank and card statements found are now read and add up, after you added the second Axis password and the HDFC one. The HDFC June PDF contained no transaction rows.
- Fixed along the way: an on-demand Axis statement overlapping the monthly ones no longer adds its rows twice, and "Adds up" can no longer be granted from a partial sum on statements that print running balances.
- 106 unit tests pass.

Still open: quantities are as on the statement date (purchases since are only in the email list below it); the demat statement rounds units to two decimals; Groww's weekly ledgers and contract notes are not read; HDFC monthly SmartStatement (a link) is not read.

---

# Statement import and reconciliation (14 Nov, built and verified on the Pixel)

Statements your banks email as PDF attachments are now fetched from Gmail, opened on the phone, read by Gemini cloud, checked, and reconciled against the alert ledger on every sync.

**How a statement is processed**

1. The PDF is downloaded from Gmail (read-only) and opened on the phone with the password you saved. The PDF and password stay on the device.
2. The text is extracted with each amount tagged by the column it is printed in (withdrawal, deposit or balance).
3. Gemini cloud turns the text into rows. Every row is kept only if its date and amount are printed in the statement; direction comes from the column or running balance, not from Gemini.
4. Opening balance plus all rows must equal the closing balance. Statements that pass show "Adds up"; ones that fail show "Check" with the reason.
5. Rows are matched to alert transactions (amount, date within 3 days, reference). Matches are confirmed; rows no alert announced are added; an alert inside a statement period with no row is flagged on its detail screen.
6. Each account's balance is the newest statement's closing balance plus alerts since.

**Result on real data**

| Statements found | Read | Add up | Locked |
|---|---|---|---|
| 9 | 7 | 7 | 2 |

- Axis account: Jul, Aug, Sep, Oct read. October: 123 of 125 rows matched alerts, 2 added, no alert left unexplained.
- Axis card: three statements read; owed amount now shown.
- Axis account balance now shown on Home (statement to 31 Oct plus alerts since).
- History now reaches back to July instead of 13 September.
- 102 unit tests pass.

**Still open**

- One Axis statement (an on-demand one covering Jun–Sep) and the HDFC June statement did not open with the saved passwords. Add the right one under Sources → Statements; several passwords per sender are kept.
- HDFC's monthly SmartStatement arrives as a link, not an attachment, so it is not read. HDFC transactions remain alert-only.
- Groww statements are not read yet.
- Statement text is sent to Gemini cloud; there is no on-device fallback for statements.
- Up to six statements are read per sync.

---

# Morning update — on-device walkthrough done (14 Nov, 7:20–7:35 am)

The phone was unlocked and every screen below was opened on the Pixel with real data. No crashes.

| Screen on the Pixel | Result |
|---|---|
| Home: graph, money in/out, spending card, accounts | Works |
| Transactions: All, Transfers, month headers, logos and bank badges | Works |
| Transaction detail: category picker, source record | Works |
| Investments: 4 of 4 funds priced, NAV dates shown | Works |
| Bills | Opens; correctly empty (see below) |
| Sources: status, counts, Sync now with progress and result | Works |

Fixed and reinstalled during the walkthrough (94 tests still pass):

1. **The fourth account was your HDFC debit card.** ATM withdrawals were filed under a separate "HDFC Bank Card" with "owed not known". They now belong to the HDFC bank account, named "Cash withdrawal". Home shows three accounts.
2. **A transaction left open went blank when a background sync ran.** Transactions now keep the same id across rebuilds. Checked with two syncs in a row.
3. **Payees the bank writes under a legal name now show the brand.** "Munchmart Technolog" shows as Swish, with the bank's wording kept underneath.

What the real data showed, replacing items 2–4 and 7 in the list further down:

- Gmail fetch finished: 400 emails (the current cap), 304 transactions from 13 Sep to 13 Nov, 63 without a category.
- Bills is empty because nothing in those two months repeats as a bill. The nearest is the credit card payment, which has two payments of different amounts and needs a third.
- Stay-awake is back at 2 (read from the phone).

Fold after-comparison (Home and Transactions opened side by side with ours):

- Fold's Home leads with net worth over 180 days; ours leads with cash flow for the chosen period. We cannot show net worth until balances come from statements (only HDFC states a balance in its alerts).
- Fold's transaction rows are text only; ours add merchant logos and the bank badge. Fold has search and manual add on that screen; we have neither yet.

Still open: no search, no manual transaction or bill entry, balances for Axis accounts need statement import, 63 transactions need a category.

---

# Overnight handoff — 14 Nov 2026

## The one thing to know first

Your Pixel locked at 12:52 am, about twenty minutes into the session, and stayed locked. It has a secure lock, so I did not try to get past it. From then on:

- **Screens were tested on the Android emulator on this Mac**, with generated demo data. Layout, navigation, transitions and the live price fetch were checked there.
- **Real data was checked on the Pixel through its database over USB** (counts and results only), while the app's background sync kept running behind the lock screen.
- **Nothing new has been looked at on the Pixel's own screen** except Home and Sources, which I saw with your real data before it locked.

The final build is installed on the Pixel. When you unlock it, open Passbook and it is the new version.

## What shipped

| Area | What changed |
|---|---|
| Home | Period selector (This month / Last month / 3 months) that drives everything below it. A cash-flow graph (money in minus money out, added up day by day) with its date range. Money in and money out side by side with counts. Spending card for the same period. Accounts show a bank logo, the bank name, and "Bank account ··1234" or "Card ··1234" on its own line. |
| Transactions | Merchant logo tile leading each card, with a small bank badge on its corner and the paying account under the name. Filters for All / Needs attention / Transfers. Own transfers show both ends and an "Own transfer" pill; refunds get a "Refund" pill. Sticky month headers. Scroll position is kept when you come back from a transaction. |
| Portfolio | Fund prices are fetched automatically from AMFI's official daily NAV file (free) after each sync and on "Refresh". Value = units × latest NAV per fund, with invested, gain and percentage. Shows the NAV date and when prices were checked. Keeps the last good price if a fetch fails, and marks stale or missing prices and leaves them out of the total. |
| Bills | New screens. Recurring payments are detected from your history and offered as suggestions, each with the reason ("₹999 to X on 12 Sep, 12 Oct, 12 Nov — about monthly") and Add / Ignore. Added bills show as Upcoming, Overdue or Paid, with a detail screen (expected amount, cadence, next due, last payment, adjust controls). Reached from the "Bills" row on Home. |
| Sources | Status line at the top. Gmail card with the Gmail logo, connection state, last checked, newest email, emails stored and background-sync state. Sync button responds at once, shows a progress bar, and ends with a result or a Retry. Reader settings are tucked behind "Show". Senders list with bank logos. |
| Sync | The ledger rebuild is now a single transaction, so screens no longer flash through a half-empty state during a sync. Gmail's "slow down" response is retried with pauses instead of ending the sync. A second tap on Sync while one is running does nothing. |
| Demo mode | Launching with a demo flag opens a separate database of generated data and leaves your real data alone. Used for all screenshots here. |

## What was verified, and where

| Flow | Emulator (demo data) | Pixel |
|---|---|---|
| Home: period switch, graph, cash flow, accounts | Yes | Seen with real data before the lock |
| Home → breakdown → category → transaction | Yes | Not seen |
| Transactions: filters, transfers, detail, category picker | Yes | Not seen |
| Portfolio: live price fetch and valuation | Yes: both demo funds priced; 174.642 units × ₹94.8149 = ₹16,558.66 shown | Database shows 3 of 3 of your funds priced by the background sync |
| Bills: suggestion → Add → Paid state → detail → back, scroll kept | Yes | Not seen. Your real history yields no suggestions yet (see below) |
| Sources: tap twice, progress, result | Not connected state only | Yes: two quick taps started one sync; progress bar and instant response seen |
| Background sync behind the lock screen | — | Yes: 225 emails stored, 213 read by Gemini cloud, 175 transactions, 140 categorised |

94 unit tests pass, including new ones for merchant matching, bill detection and states, fund matching and valuation, cash flow and the duplicate-sync rule.

## Fold comparison

Fold was opened for Home, Transactions, Investments and Bills before the feature work began; notes are in `docs/overnight/fold-reference.md`. The after-comparison on the Pixel could not be done once it locked. Fold's upcoming, overdue and paid bill states were never observable, because no bill is set up in your Fold account.

## Needs your attention

1. **Unlock the phone and look through the app with your real data.** Anything marked "Not seen" above is unverified on the device itself.
2. **Bills will look empty for you at first.** Your ledger covers about four weeks, and detection needs two or three repeats. Suggestions will appear as more history accumulates or once older statements are imported.
3. **Gmail is rate-limiting the fetch.** 225 emails are stored; Gmail reported more. The remainder should arrive over the next background syncs now that the app retries. If the count in Sources stops rising, tell me.
4. **A fourth account appeared** in the last rebuild (there were three). I have not looked at which one; check Home for a duplicate or a mislabelled account.
5. **Merchant logos come from Google's favicon service** by merchant domain, and bank logos the same way. The phone therefore tells Google which merchant domains it is showing. Say if you would rather bundle a fixed set of icons.
6. **Money out on Home was large on your real data** (it included a mandate debit that is probably an investment). Categorise that payee as "Investment" on its detail screen and it drops out of spending.
7. **Stay-awake setting:** your original value was 2. During the session it was set to 1 and then 3. The device agent was told to restore 2 at the end; confirm with the line at the bottom of this file.

## Known limits

- Portfolio only knows units bought in the Groww emails read so far. Earlier holdings and sales need a statement.
- A fund name must state Direct/Regular and Growth/IDCW to be priced; otherwise it shows "No price source matched".
- Bills come only from suggestions; there is no manual "add a bill" form yet.
- A merchant must lead the payee text to get its logo, so "Ravi Zomato" gets the monogram fallback by design.
- The cash-flow graph has no touch scrubbing.
- Dark theme only.

## Where things are

- **Build:** `app/build/outputs/apk/debug/app-debug.apk` (already installed on the Pixel).
- **Screenshots:** `docs/overnight/before/` and `docs/overnight/after/`. All are generated demo data, so no real financial details appear.
- **Source backup from before the session:** `build/backup/src-before-overnight/`.
- **Demo mode:** `adb shell am force-stop app.passbook`, then `adb shell am start -n app.passbook/.MainActivity --ez demo true` (debug builds only). The choice is written down, so sample data stays on through a force-stop or a restart. To return to your data, tap "Leave" on Home's banner, or launch with `--ez demo false`. Force-stop first so the launch is a fresh one and the flag is read; if the other kind of data is already open, the app restarts itself on the files asked for and says so in logcat (tag `Passbook`).

## Before and after

| | Before | After |
|---|---|---|
| Home | ![](docs/overnight/before/home.png) | ![](docs/overnight/after/01-home.png) |
| Transactions | ![](docs/overnight/before/transactions.png) | ![](docs/overnight/after/07-transactions.png) |
| Transaction | ![](docs/overnight/before/transaction.png) | ![](docs/overnight/after/06-transaction.png) |
| Sources | ![](docs/overnight/before/sources.png) | ![](docs/overnight/after/14-sources.png) |
| Portfolio | (placeholder screen) | ![](docs/overnight/after/09-investments.png) |
| Bills | (did not exist) | ![](docs/overnight/after/11-bills-added.png) |

---
Stay-awake setting restored to its original value (2) at the end of the session; read back from the phone as: 2.
