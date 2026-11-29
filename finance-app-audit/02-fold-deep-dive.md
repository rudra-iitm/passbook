# 02 · Fold deep dive

Fold v1.11.80 (build 1345), Android, "Fold Lite" plan, audited 2026-11-13. Ledger IDs (F1…F42) refer to `01-coverage-ledger.md`.

Labels used throughout: **[UI]** observed on this Pixel · **[Doc]** official Fold material · **[Bin]** implementation evidence from the APK · **[Hyp]** my hypothesis.

**State of this account, which shapes everything below.** One bank account is linked. Its last transaction is about a year old; a refresh attempt today failed. Mutual funds were fetched today. So the audit saw Fold's stale and failure states naturally, but could not see widgets that need current-month transactions.

---

## 1. Feature inventory

| Feature | Inputs | User actions | Output | How the user verifies or corrects |
|---|---|---|---|---|
| Net worth (F2, F3) | Bank balance, mutual funds, optional cards, loans, stocks, FDs, NPS, EPF, PPF, custom entries | Change range; long-press an instrument to exclude; add custom entry; "Edit" which bank accounts count | Total, % change, line chart, component list | The component list sits directly under the total and sums to it; exclusion is one gesture |
| Bank account (F4, F5, F38) | AA data: balance, transactions, account profile | Range switch; hide balance; track actively or passively; track from a date; balance alert threshold; download statement | Balance, dated balance chart, account details | The detail screen prints "Balance on <date>"; refresh panel shows data age |
| Transactions feed (F17) | Bank transactions; manual cash entries | Scroll, search, filter, bulk-select, add cash | Month-grouped cards with count per month | Each card has an inline TAG button when untagged and "Paid to?" when the payee is unknown |
| Search (F20) | Query text | Type; pick a scoped retry | Summary row (period, count, signed total) + matching rows | Summary row total equals the rows listed (checked) |
| Filters (F19) | — | Type, tags, date range or preset, seven boolean toggles | Filtered feed | RESET button; filter icon changes state when active |
| Transaction detail (F21–F28) | One record | Tag, set merchant, bookmark, split, move to another month, link refunds, add to group, note, receipt, exclude from cash flow | Same record, enriched | "More Details" shows the bank's raw narration, mode, timestamp and reference next to Fold's interpretation |
| Tags (F25) | Fold's tag taxonomy (about 40 top-level tags with sub-tags) | Search, pick from "Most used", pick a family then a sub-tag | Tag chip on the card | Re-open the sheet and choose another; **[Doc]** merchant-level rules; **[Bin]** a "tag all similar transactions" action |
| Merchants (F26, F27) | Fold's merchant directory, generic merchants, user contacts | Search or pick; open merchant page | Merchant name on card; merchant page with total and history | Pencil icon on the detail screen |
| Refund center (F24) | An expense and one or more incoming transactions | Link refunds to an expense | Leftover = outgoing − refunds; cash flow adjusts | Refund Groups tab lists Settled / Active / Surplus |
| Groups (F18) | Any transactions | Create, add, archive | Named collection | **[Doc]** pin, archive, CSV export |
| Split (F28) | One transaction | Divide into parts with different tags | Several child records | **[Doc/MCP]** a merge-split operation exists |
| "Account in" (F23) | One transaction | Choose previous, same or next month | Transaction counts in that month's cash flow | Row shows the chosen month |
| Spending summary, Cash flow widgets (F9) | Tagged outgoing transactions; in / out / invested | — | **[Doc]** spend today / this week / this month by category and merchant; cash flow of in, out, invested | Not rendered here (no current-month data) |
| Recurring and bills (F34, F35) | Transaction history | ADD or IGNORE a suggestion; create manually from an existing transaction or from scratch | Recurring list, upcoming dues on Home | IGNORE removes a wrong suggestion; details editable later |
| Bill pay (F35) | Biller + customer ID | Pay through Bharat Connect webview | Payment; History | Outside audit scope (payments) |
| Portfolio (F31–F33) | MF Central holdings; nightly NAV | Refresh (cooldown); open fund analysis | Value, invested, returns, absolute %, XIRR; benchmark comparison | Refresh panel states NAV time and when manual refresh is next allowed |
| Updates (F10) | Server events | Read, clear | Refresh failures, fetch successes, product news | — |
| Refresh panel (F11–F13) | Refresh job history | Refresh now; open schedule; read known issues | Last and next refresh, per-bank data age, reliability | This is the correction path for stale data |
| Customise home (F9) | — | Reorder, toggle widgets | Home layout | Save or close without saving |
| Plus (F42) | — | Purchase | **[Doc]** more cards and Gmail accounts, other phone numbers, faster refresh cadence, CIBIL, web app with CSV export, MCP (yearly) | — |
| Privacy controls (F40) | — | Biometric lock, "Show fake data", hide balance (eye), active sessions, log out, delete account | — | "Show fake data" swaps real values for random ones, useful for screenshots |
| Export | — | Bank statement PDF (F5); **[Doc]** transaction CSV on Plus via web app; group CSV | File | Not triggered |
| MCP (F36) | Fold account | Enable in app, connect an AI client | **[Doc]** remote server with read tools (transactions, spending summary, recurring, holdings, net-worth history) and some write tools | Terms: beta, personal use, not for building products |

---

## 2. Account connection lifecycle

### 2.1 Entry points and source types

| Source | Entry points [UI] | Mechanism | Evidence |
|---|---|---|---|
| Bank accounts | Profile → Bank Accounts → + ; onboarding | Account Aggregator. Fold acts as the Financial Information User. Finvu is the AA; CAMS Finserv is named for one large public bank | **[UI]** phone-number discovery prompt (F37). **[Doc]** help article "How are you connecting to my bank account". **[Bin]** Finvu SDK wrapped in an aggregator class; a CAMS consent path string also exists |
| Mutual funds | Portfolio → Mutual Funds; Profile → Investments | MF Central (CAMS + KFintech) with OTP | **[UI]** "Mutual Funds portfolio fetched" notice; refresh panel. **[Doc]** FAQ. **[Bin]** MF Central OTP flow |
| Stocks & ETFs | Portfolio → TAP TO CONNECT; Net worth → CONNECT | Demat holdings through AA (depositories), any broker; quantities only | **[Doc]** FAQ. **[Bin]** FI types include equities and ETF |
| Credit cards | Cards tab; Profile → Credit Cards → START TRACKING | Reads issuer alert and statement emails from a connected Gmail account, or forwarded emails. Not AA | **[Doc]** FAQ and help. **[Bin]** read-only Gmail scope requested; Beta toggle "Retrieve credit card transactions and rewards from your statement" **[UI]** |
| Credit report | Cards → Credit report; Profile → Credit Reports | Bureau pull after accepting terms (Equifax free; CIBIL on Plus) | **[UI]** terms line. **[Doc]** FAQ. **[Bin]** bureau endpoints |
| EPF, NPS | Portfolio → TAP TO CONNECT | EPFO passbook via UAN; NPS via the record keepers | **[Doc]** FAQ |
| FD, PPF, custom | Portfolio → TAP TO ADD; Net worth → Custom entries | Manual | **[UI]** |
| Insurance | Insurance tab | Forward policy email or upload PDF | **[Doc]** FAQ |
| Cash | Transactions → + ; Others widget | Manual "Cash on hand" balance and entries | **[UI]** F29 |

There is **no SMS reading, notification listener or accessibility service** in the app **[Bin: manifest]**.

### 2.2 Bank onboarding (reconstructed; the account was already linked)

| Step | What happens | Source |
|---|---|---|
| 1 | Choose the mobile number to discover accounts for: "Fetch Bank Accounts connected to <number>?" → use this number or a different one | **[UI]** F37 — audit stopped here |
| 2 | OTP to that number, sent by the AA | **[Doc]** "verify an OTP and approve a consent request" |
| 3 | Bank discovery; pick accounts. Only individual savings and sole-proprietor accounts; about 26 banks | **[Doc]** FAQ |
| 4 | Consent screen from the AA, then first import | **[Doc]**; wording not published |
| 5 | Choose where tracking starts ("Track from the beginning" or a date) | **[UI]** F38 |

**Consent terms are not published by Fold** (data types, history window, expiry, fetch frequency). The only way to record them is to read the consent screen during a real re-consent, which needs your go-ahead. Framework ceilings exist (Sahamati fair-use templates) but I could not extract the values for the personal-finance template.

Prerequisites: the bank must be live on AA, the mobile number must be the one registered with the bank, and for a second number Plus is required **[Doc]**.

### 2.3 After linking

| Aspect | Behaviour | Source |
|---|---|---|
| Scheduled refresh | Once a day in a slot; this account: "Everyday before bed, 9–11 PM"; changing the slot is Plus | **[UI]** F12; **[Doc]** |
| Manual refresh | "REFRESH NOW" with a dot row; 5 a month on Lite, 15 on Plus | **[UI]** F11; **[Doc]** |
| Where scheduling runs | Server-side windows; the app only schedules a one-time job for the next server-announced refresh time and listens for push | **[Bin]** data-pull window enum, one-time worker, FCM |
| Timestamps | Home pill and panel: "Last refresh <relative>", "Next refresh today at <time>"; per bank: Balance age and Transactions age separately; bank screen: "Balance on <date>" | **[UI]** F11, F5 |
| Partial results | Transactions age is worded "Could be <age> old", i.e. Fold does not claim to know whether the bank had newer records | **[UI]** |
| Failures | Updates entry "refresh failed", per-bank star rating and caveat ("Data refresh failures are very common"), refresh-history strip with success % | **[UI]** F10, F12, F13 |
| Known bank quirks | Late transactions, weekend gaps, time-of-day discovery limits, missing transaction times, duplicates | **[Doc]** Known Issues (Banks) |

### 2.4 Controls and consequences

| Control | Where | Consequence | Source |
|---|---|---|---|
| Refresh now | Refresh panel | Uses one of the monthly manual refreshes | **[UI]**, **[Doc]** |
| Re-establish connection | Bank settings | "Give a fresh data fetch consent for this account. Re-establishing connection may fix refresh failures." | **[UI]** wording; flow not run |
| Track passively | Bank settings → Track | Account leaves cash flow and the main feed; shown in the "Other accounts" widget | **[UI]** |
| Track from | Bank settings | Data before the date is kept but not shown | **[UI]** |
| Hidden | Bank settings | Hides the account; blocked when it is the only visible one | **[UI]** |
| Disconnect this account | Bank settings | OTP; tags, notes and transactions for the account are lost. Consent can also be revoked on the AA's own site | **[Doc]** delink article; not tapped |
| Delete account | Settings | Fold retains data it is legally obliged to keep | **[Doc]** |

---

## 3. Data flow

How one bank record becomes what the user sees. S = source-provided, D = documented as derived, U = unknown transformation.

| Field | Origin | Class | Evidence |
|---|---|---|---|
| Amount, direction | AA transaction | S | **[UI]** More Details |
| Timestamp | AA transaction; some banks send no time or an offset time | S (with known defects) | **[UI]**; **[Doc]** known issues |
| Narration, mode, reference | AA transaction | S | **[UI]** More Details shows them verbatim |
| Account, masked number, holder profile | AA profile | S | **[UI]** F38 |
| Counterparty on the card | Three outcomes seen: a clean merchant name, a raw UPI handle lifted from the narration, or "Paid to?" | D for merchants ("F1" engine recognises merchants); U for the rule that decides between handle and blank | **[UI]**; **[Doc]**; **[Bin]** no on-device rules, server "intelligent tag" flags |
| Tag | Server auto-tagging; user override; optional "intelligent tagging" that learns from the user (beta toggle) | D; exact rules U | **[UI]** F41; **[Doc]** |
| Own-account transfers | Recognised and excluded from spend ("Self Transfer" tag exists) | D | **[Doc]**; tag list **[UI]** |
| Duplicates | A duplicate flag exists on the transaction record | U | **[Bin]** |
| Cash-flow month | Transaction date, unless moved with "Account in" | D | **[UI]** F23 |
| Refund-adjusted amount | Expense minus linked refunds | D | **[UI]** F24 |
| Balance | AA summary; charted over time | S; the daily series between refreshes is U (the home chart draws a flat line across the unrefreshed year) | **[UI]** |
| Spending total | Sum of tagged outgoing transactions for the period, excluding cash-flow-excluded items and self transfers | D in outline; exact scope U (not rendered here) | **[Doc]** |
| Net worth | Sum of included instruments | D ("calculated using the instruments below") | **[UI]** F3; arithmetic checked |
| Mutual fund value | Units from MF Central × nightly NAV | D | **[UI]** F33 |
| XIRR, benchmark XIRR | Cash-flow-based return; benchmark "on your exact investments" | D; solver and benchmark series U | **[UI]** F32 |
| Recurring suggestion | Pattern detection over history | U (trigger not documented) | **[UI]** F34 |

---

## 4. End-to-end walkthroughs

### 4.1 Spending figure to records

Home had no spending figure in this account state (the Spending summary widget is enabled but hidden without current-month transactions). I ran the same trace from the nearest equivalent that was available: a search-scoped spending total.

| Step | Screen | Taps (cumulative) | Scope visible? |
|---|---|---|---|
| 1 | Home → Transactions tab | 1 | — |
| 2 | Tap search, type a merchant name, submit | 2 (+ typing) | Header "Results matching …" |
| 3 | Summary row: "All time · 6 transactions · −total" | 2 | Period, count and sign shown together |
| 4 | Tap a row → detail, header "1 of 6" with prev / next | 3 | The result set survives into detail as a pager |
| 5 | PAID TO chevron → merchant page: total "From 6 transactions", month groups | 4 | Scope changes from "search" to "merchant", restated in the title |
| 6 | Back, back | — | Search text and results still there; feed scroll position retained across tab switches |

Result: total = sum of the six rows (see `05`, check C1). Filter persistence: the query survives drill-down and return; it is cleared only with "Clear".

From official material, the home path would be: Spending summary widget (today / week / month) → category → transactions. Marked D, not observed.

### 4.2 Find and investigate a transaction

| Step | Taps |
|---|---|
| Transactions tab → scroll or search → tap card | 2 |
| Read amount, account, date, payee state | 0 |
| More Details → raw narration, mode, timestamp, reference (copy / share) | +1 |
| Unknown payee: tap "Search merchants & contacts" → pick a directory merchant, a generic merchant ("ATM Withdrawal", "Autorickshaw"…) or a contact | +1 to open, +1 to pick |
| Fix category: tap the tag chip → "Most used" chip or family → sub-tag → ✓ | +1 to open, +1–2 to pick, +1 to confirm |

The quickest fix for a wrong category is 3 taps from the feed (TAG button on the card → chip → ✓) without opening the detail screen. The narration is repeated at the top of the tag sheet, so the user can decide without going back.

### 4.3 Freshness

| Step | Taps | What it tells you |
|---|---|---|
| Home, top of screen | 0 | Nothing explicit. The bank widget says "Current Balance" with no date |
| Tap the floating pill (hourglass) | 1 | "Last refresh 1 year ago · Next refresh today at <time>"; per bank "Balance: 1 year old", "Transactions: Could be 1 year old" |
| Refresh Schedule | 2 | Slot and a per-bank history strip with success % |
| Known issues chip | 2 | Bank reliability rating |
| Alternative: tap bank widget | 1 | "Balance on <date>" |

Balance and transaction freshness **are** shown separately, but only one tap in. Recovery paths offered: REFRESH NOW; "Re-establish connection" in bank settings; the Updates feed reports the failure. Two contradictions were visible (see `05`, C6 and C7).

### 4.4 One real automation: recurring-payment suggestions

| Aspect | Finding | How determined |
|---|---|---|
| Input | Past bank transactions | **[UI]** each suggestion is rendered as the original transaction card (payee, date, amount, tag) |
| Visible result | Bills → Recurring lists suggestions with ADD and IGNORE | **[UI]** F34 |
| Explanation | "Start with the suggestions below or tap the add button"; no reason is given for why a transaction was suggested | **[UI]** |
| Correction | IGNORE dismisses; ADD opens the form (name, frequency, date), "editable later"; manual creation from an existing transaction or from scratch | **[UI]** |
| Trigger | Not documented. Two of the three suggestions were the same amount to similar payees about four months apart; the third was a single large transfer. So it is not a strict "same amount every month" rule | **[UI]** inference; **[Doc]** says only "auto-detected"; **[Bin]** recurring tables and server endpoints, no on-device detector |
| Downstream | Added items feed the Home Bills widget and reminders; **[Doc]** "augmented balance" subtracts upcoming recurring payments and card dues | **[Doc]** |

A second automation, auto-tagging, is covered in section 3: the profile screen reports its coverage honestly as two percentages (share of transactions tagged, share with merchants), each tappable.
