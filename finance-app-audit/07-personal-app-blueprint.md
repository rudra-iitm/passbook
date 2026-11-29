# 07 · Personal app blueprint

An original, local-first personal finance app for one person in India, at zero recurring cost wherever feasible. Recommendations cite audit findings by ledger row (F, B, W in `01`) or check (C in `05`).

---

## 1. Cross-product comparison by task

| Task | Fold | Spend Lens | Wealthfolio | Adopt |
|---|---|---|---|---|
| Connecting data | Account Aggregator with daily server pulls; Gmail for cards; OTP flows for funds (F37, `02` §2) | Sign in to each store in a web view; server-directed scraping (B4, `03` A3) | Manual entry, 5-step CSV import with saved templates, optional paid broker sync (W10, W11) | Wealthfolio's import wizard with saved per-source templates and duplicate hashing. Fold's idea that every source has a visible health line (F37). Not the AA or scraping mechanisms: neither is open to an individual or durable |
| Understanding spending | Tag-based; refunds netted; month reassignment; widgets hide when empty (F23, F24, F9) | Store-first totals with no stated period (B2, C15) | Period is printed in the label: "Spent · past 3 months"; Income / Spending / Net row (W3) | Wealthfolio's rule that the period is part of the figure's label. Fold's "Account in" and refund linking, because they fix the two commonest reasons a monthly total is wrong |
| Finding a transaction | Search with a summary total, scoped retries, pager through results (F20, F21) | No transaction search; deepest level is an item row (B8) | Search and filters on activities (W9) | Fold's result summary row and the "n of N" pager |
| Checking freshness | Dedicated panel: last, next, per-bank balance age and transaction age, history strip, reliability note (F11–F13). But the home card says "Current" (C6) | Last sync only inside an account sheet (B7) | "Updated <time>" on Data Health; price staleness warnings at 48 h / 72 h (W4, source) | Fold's panel and history strip, plus an as-of date on every balance, which Fold lacks |
| Tracking investments | Value, invested, absolute return, XIRR, benchmark on the same cash flows; nightly NAV (F31–F33) | — | Lots, cost-basis methods, TWR, XIRR, volatility, drawdown, income; refuses to print a return on bad data (W6, C25) | Wealthfolio's calculation definitions and its "unavailable, and here is why" behaviour. Fold's compact four-line fund summary |
| Verifying a number | Net worth lists its components under the total; raw bank narration one tap from any transaction (F3, F22) | Totals reconcile with rows, but rows and cards are dead ends (C12, B8) | Data Health explains the issue, names the account and date, links to the records (W4) | All three ideas together: components under every total, raw source record behind every transaction, a health page that links to offending records |
| Recovering from errors | Refresh now, re-establish consent, failure notices; but contradictory status (C7) | Re-sync icon | "Review Transactions" from the issue | A single "needs attention" queue where each item has one fix action |

Design choices to adopt, each tied to an observation:

1. **Two-line transaction card with prompts in place of missing data** (F17). Untagged and unknown-payee records become a visible to-do list without a separate screen.
2. **Label + value field pattern, quiet currency symbol and decimals, unsigned-colour amounts** (`04` §1).
3. **One accent colour for interactivity; green and red only for direction and status** (`04` §1).
4. **Period and scope printed with every total** (W3 against C15, C5).
5. **As-of date on every balance and price** (against C6, C9).
6. **Statistics about the app's own coverage** (Fold Profile: % tagged, % with merchants, F36).
7. **Fake-data mode** for screenshots and demos (F40).
8. **Never print a number computed from invalid inputs** (C25).

Choices to avoid: hiding widgets when empty (F9), rows that look tappable but are not (B8), a status banner that can contradict the event log (C7), bucket tooltips labelled as single days (C17).

---

## 2. The app

Working name: **Passbook** (placeholder).

### 2.1 Principles

- All data in one SQLite file on your device. No server, no account.
- Every figure states its period, its scope and its as-of time, and opens the records behind it.
- Every record keeps the raw source text it came from.
- Automation proposes; you confirm once; a rule remembers.
- Each data source reports its own health.

### 2.2 Prioritised first release

| Priority | Feature | Why first |
|---|---|---|
| 1 | Accounts with as-of balance | Everything hangs off accounts |
| 2 | Statement import (CSV / XLS first, then PDF) with saved column mappings and duplicate detection | Authoritative, free, works for any bank |
| 3 | SMS capture for near-real-time transactions | Freshness between statements |
| 4 | Transaction feed, search with summary total, detail with raw source | The daily-use surface |
| 5 | Categories, payees, and rules created from corrections | Makes totals meaningful |
| 6 | Home: this-month spend with drill-down; account balances with dates | The worked example below |
| 7 | Sources page (health, last data, gaps) and a needs-attention queue | Trust |
| 8 | Backup and export of the database file and CSV | Safety |

Later: mutual funds and stocks from statements with free NAV and price feeds, returns (TWR and XIRR), recurring detection, refunds and transfer matching, month reassignment, budgets, Gmail alerts, net worth history.

### 2.3 Screen map

```
Home
├─ Spend this month (period · scope · as-of) ─→ Breakdown ─→ Category ─→ Transactions ─→ Transaction
├─ Accounts strip (balance + as-of date each) ─→ Account ─→ Transactions (scoped)
├─ Needs attention (N) ─→ Queue: untagged · unknown payee · possible duplicate · unmatched transfer · stale source
└─ Net worth (later) ─→ Components list
Transactions
├─ Search (summary row) · Filters (type, category, account, date presets, flags)
└─ Transaction ─→ Raw source · Category · Payee · Split · Refund link · Move to month · Note
Investments (later)
├─ Holdings ─→ Holding (lots, price history, as-of)
└─ Performance (period, TWR, XIRR, "why unavailable")
Sources
├─ Per source: last received, last statement period covered, gaps, parse failures
├─ Import statement (wizard: file → mapping → review → confirm)
└─ SMS / email capture settings and a log of unparsed messages
Settings
└─ Categories · Rules · Payees · Backup & export · Appearance · Fake data · App lock
```

Four bottom-bar items: Home, Transactions, Investments, Sources. Sources is a top-level tab because freshness and import are routine tasks, not settings.

### 2.4 Core data model

| Table | Key columns | Notes |
|---|---|---|
| `account` | id, name, institution, kind (bank, card, cash, wallet, demat, mf_folio), currency, masked_number, track_mode (active, passive), opened_on, archived | "Passive" keeps an account out of spending totals (Fold F8) |
| `source` | id, kind (statement, sms, email, manual, cas, price_feed), account_id, label, config_json, last_received_at, last_ok_at, last_error | One row per feed per account |
| `import_run` | id, source_id, started_at, file_hash, period_start, period_end, rows_seen, rows_new, rows_duplicate, status | Gives the refresh-history strip |
| `raw_record` | id, source_id, import_run_id, received_at, raw_text, raw_hash, parse_status, parser_version | Immutable. Every transaction points at one or more of these |
| `txn` | id, account_id, posted_at, amount_minor (signed integer paise), currency, direction, counterparty_raw, payee_id, category_id, mode (upi, card, neft, atm…), reference, balance_after_minor, status (posted, pending), cashflow_month, note, exclude_from_totals, dedupe_key, created_from (raw_record ids), user_modified | Money as integers. `cashflow_month` defaults to the posting month |
| `txn_split` | id, txn_id, amount_minor, category_id, note | Children sum to the parent |
| `txn_link` | id, kind (transfer, refund, duplicate), from_txn_id, to_txn_id, confidence, confirmed | One table for transfer pairs, refund links and duplicate merges |
| `payee` | id, display_name, kind (merchant, person, self, institution), default_category_id | |
| `payee_alias` | id, payee_id, pattern, match_kind (exact, prefix, regex, upi_handle) | Raw handles and narration fragments map here |
| `category` | id, name, parent_id, kind (expense, income, transfer, investment), icon | Two levels, as in Fold's tag families |
| `rule` | id, priority, condition_json, set_payee_id, set_category_id, created_from_txn_id, hits, last_hit_at, enabled | Created when you correct a transaction and choose "apply to similar" |
| `balance_snapshot` | account_id, as_of, balance_minor, source_id | Never interpolate; chart only known points |
| `recurring` | id, payee_id, amount_minor, cadence, next_due, status (suggested, active, ignored) | |
| `security` | id, kind, name, isin, scheme_code, symbol, exchange, currency | |
| `inv_activity` | id, account_id, security_id, type (buy, sell, dividend, interest, fee, tax, split, transfer_in, transfer_out, deposit, withdrawal), trade_date, quantity, unit_price, amount_minor, fee_minor, tax_minor, raw_record_id | Same activity vocabulary as Wealthfolio so its formulas apply |
| `lot` | id, activity_id, remaining_qty, cost_minor, closed | FIFO by default |
| `price` | security_id, day, close, source, fetched_at | Carry forward, but expose `day` as the as-of date |
| `issue` | id, kind, severity, entity_ref, detected_at, dismissed_at, detail | Feeds the needs-attention queue |
| `setting` | key, value | |

### 2.5 Architecture

| Layer | Choice | Reason |
|---|---|---|
| Platform | Android app (your daily device), Kotlin + Jetpack Compose | SMS and notification access need a native Android app; Fold is built the same way |
| Storage | SQLite through Room or SQLDelight; optional SQLCipher | Single file, easy backup; both audited local-first apps use SQLite |
| Parsing | Pure functions `raw_text → parsed fields`, versioned, with a test corpus of your own redacted messages and statement rows | Parsers drift; a corpus makes fixes safe and lets you re-parse history |
| Calculation | A small deterministic module: totals are SQL over `txn`; returns follow the TWR and XIRR definitions in `03` B4 | Reproducible numbers |
| Background | WorkManager: SMS receiver writes `raw_record` immediately; a daily job fetches NAVs and prices and runs issue detection | No server |
| Backup | Export the database file (optionally encrypted) to a folder you choose; CSV export per table | Works without any service |
| Desktop companion (optional, later) | A small script or Tauri app that reads the same SQLite backup for bulk statement import and analysis | PDFs are easier to handle on a laptop |
| Distribution | Sideload your own build | No store policy review; SMS permission needs the one-time "allow restricted settings" step on recent Android |

Licences: reimplement ideas from Wealthfolio and the AGPL SMS-parser projects rather than copying code, unless you are content to make your app AGPL. MIT-licensed parsers (`transaction-sms-parser`, `casparser`) can be used directly.

### 2.6 Principal user journeys

| Journey | Flow |
|---|---|
| Daily glance | Open → Home shows month spend, balances with dates, attention count → done in under ten seconds |
| Clear the queue | Needs attention → card shows a transaction with a proposed payee and category → accept, change, or "apply to similar" (creates a rule) → next |
| Month-end reconcile | Sources → Import statement → mapping remembered → review: new rows, rows matched to SMS-captured ones, conflicts → confirm → closing balance compared with the statement's |
| Investigate a number | Any total → breakdown → records → raw source text |
| Fix a stale source | Sources shows "no data for 9 days; last statement covers to 31 Oct" → import or check SMS permission |
| Add an investment | Import a consolidated account statement → holdings with lots → prices fetched → returns shown, or "unavailable: missing deposit before first buy" |

### 2.7 Phased build

| Phase | Deliverable | Done when |
|---|---|---|
| 0 | Schema, migrations, fake-data generator | App opens on generated data |
| 1 | Statement import for your main bank; feed; detail with raw source | One real month imported; closing balance matches the statement |
| 2 | Categories, payees, rules from corrections; search with summary | Re-importing the same file creates no duplicates; a rule tags next month's rows |
| 3 | Home with month spend and drill-down; Sources page; issue queue | The worked example below works end to end |
| 4 | SMS capture and reconciliation with statements | A card swipe appears within a minute and is later matched, not duplicated, by the statement row |
| 5 | Transfers, refunds, splits, month reassignment, recurring suggestions | Self-transfers drop out of spend automatically |
| 6 | Investments: CAS import, NAV feed, holdings, XIRR and TWR | Fund value matches the fund house statement on the same NAV date |
| 7 | Net worth, budgets, Gmail alerts, backups on a schedule | — |

### 2.8 Worked example

*Fictional values.*

1. **Open Home.** The first card reads: "Spent in November · ₹38,420 · 3 accounts · data to 12 Nov, 9:40 pm". Below it: "Excludes transfers between your accounts and 2 refunds (₹1,150)". A small line: "4 transactions untagged (₹2,300) are included as Uncategorised".
2. **Understand the figure.** Tap the card. The breakdown lists categories largest first with amount and share: Groceries ₹9,800, Rent ₹15,000, Food ₹6,120, Transport ₹2,900, Uncategorised ₹2,300, other ₹2,300. The header repeats period and scope; the rows sum to ₹38,420, and the screen says so ("6 categories · total ₹38,420").
3. **Trace it.** Tap Food. Title: "Food · November · 3 accounts · 14 transactions · ₹6,120". The list is the ordinary transaction feed with that filter applied and visible as chips you can remove.
4. **Open a record.** Tap "Café Aroma – ₹480". Detail shows amount, category, account, date, payee, and "1 of 14" with next / previous. "Source" shows two entries: the SMS text received at 8:02 pm and row 37 of the November statement, both matched to this record.
5. **Correct it.** It was a gift, not food. Change category → "apply to this one only". Go back: the Food header now reads 13 transactions · ₹5,640, and Home still reads ₹38,420 because the amount moved between categories, not out of spending.

Every step keeps period and scope on screen, every total equals the rows under it, and the last step ends at the text the bank actually sent.

---

## 3. Automation options

### 3.1 Can an individual use the Account Aggregator framework?

**No.** RBI's directions define a Financial Information User as an entity regulated by a financial-sector regulator, and Sahamati says plainly that an unregulated party cannot be one. Technology providers that sell AA access require their customer to hold that licence; their sandboxes return mock data. A "self-use" consent template exists for AA apps (view your own data inside the app, download only if the app offers it, no auto-fetch), and I could not confirm that any AA app offers a machine-readable export. The cheapest AA-derived programmatic route today is a paid Fold yearly plan with its MCP server, which is beta, personal-use only, and not something to build on.

### 3.2 Options

| Automation | Data it yields | Access requirements | Permissions | Dependencies | Ongoing cost | Maintenance | Manual fallback | Class |
|---|---|---|---|---|---|---|---|---|
| Bank / UPI / card **SMS parsing** | Amount, direction, masked account, counterparty fragment, often balance, within seconds | Your own sideloaded Android app | `RECEIVE_SMS`, `READ_SMS`; on recent Android a sideloaded app needs "allow restricted settings" once | Your bank's SMS formats | Zero | Medium: formats change a few times a year; keep unparsed messages in a log and add patterns | Statement import | **Durable zero-cost** |
| **Statement import** (CSV / XLS / PDF) | Complete ledger with running balance | Net-banking download or emailed statement | File access | Per-bank layout; PDF password | Zero | Low for CSV / XLS, medium for PDF | Type entries by hand | **Durable zero-cost** |
| Notification listener for bank and UPI apps | Similar to SMS, sometimes with payee names | Sideloaded app | Notification access (restricted setting) | App notification wording; battery optimisation | Zero | High: terse, changes often | SMS, statements | Durable zero-cost, fragile |
| **Gmail alerts and statements** | Card alerts, e-statements as attachments | Your own OAuth client in testing mode (tokens expire weekly), or IMAP with an app password, or a forwarding filter | Read-only mail scope | Google account policy | Zero | Medium | Download statement by hand | Durable zero-cost with friction |
| UPI app statement exports | Per-app history with payee names | In-app "download statement" | — | Each app's export format | Zero | Low | — | Durable zero-cost, manual |
| **Mutual funds via consolidated account statement** | Full transaction history per folio | Request the statement by email from the registrars; parse with `casparser` (MIT) | — | PDF format | Zero | Low | Enter purchases by hand | **Durable zero-cost** |
| **Mutual fund NAVs** | Daily NAV for every scheme | AMFI's public NAV file; unofficial JSON mirrors exist | Internet | AMFI file URL and format | Zero | Low | Type a NAV | **Durable zero-cost** |
| Stocks via depository statement | Holdings (monthly) | Emailed statement; `casparser` | — | PDF format | Zero | Low | Enter holdings | Durable zero-cost |
| Broker API (Zerodha personal tier) | Holdings and orders; no price history | Broker account, daily interactive login | — | Broker policy | Free tier | Medium | Depository statement | **Free tier** |
| Stock prices | End-of-day prices | Exchange daily files or unofficial Yahoo endpoints | Internet | Unofficial sources can break | Zero | Medium | Manual price | Zero-cost, not guaranteed |
| EPF / NPS | Passbook, statement | Manual portal download | — | — | Zero | Low | Type balance yearly | Zero-cost, manual |
| Credit report | Loans, cards, score | One free report per bureau per year | — | PDF | Zero | Low | — | Zero-cost, annual |
| Fold Plus + MCP | AA-sourced transactions and holdings | Paid yearly plan | — | Fold's service and terms | About ₹999 a year | Low | — | **Paid**, beta |
| Direct Account Aggregator access | Bank data by consent | A financial-sector licence | — | AA + technology provider | Commercial | — | — | **Commercial partnership only** |
| Store-order scraping (Spend Lens style) | Itemised orders | Store sessions | — | Each store's site | Zero | Very high; may breach store terms | — | Not recommended |

### 3.3 The best alternative to bank sync, in daily use

**SMS for speed, statements for truth.**

- **Through the day:** a bank SMS arrives. The app stores the raw text, parses it, and creates a transaction marked "from SMS". If a rule knows the payee, it is categorised silently; otherwise it joins the attention queue. Home updates within seconds.
- **Unparsed messages** from known bank senders go to a log on the Sources page with a count, so a format change shows up as "7 messages not understood since Tuesday" instead of silently missing spend.
- **Once a month (about five minutes):** download the statement from net banking and import it. The wizard remembers the mapping. Each statement row is matched to an SMS-captured transaction by account, amount, date window and reference; matches are confirmed, statement-only rows are added (SMS was missed), SMS-only rows are flagged (reversed or never posted). The statement's closing balance becomes a `balance_snapshot` and is compared with the app's running balance.
- **Result on Home:** "data to 12 Nov 9:40 pm (SMS) · reconciled to 31 Oct (statement)". Two freshness facts, as Fold separates balance age from transaction age.
- **Investments:** request a consolidated statement when you have made changes; NAVs update daily on their own.

### 3.4 What keeps working if every external service disappears

| Still works | Stops |
|---|---|
| The whole app: feed, search, categories, rules, totals, drill-down, budgets | — |
| Manual entry and statement import from any file you can obtain | — |
| SMS capture (it depends only on your phone receiving messages) | — |
| Holdings, lots, cost basis, returns on existing prices | Automatic NAV and price updates (enter prices by hand; values show their older as-of date) |
| Backups to local storage | Gmail-based capture, broker API |

Nothing in the first release depends on a service that can be withdrawn.

---

## 4. First complete workflow to build

**Import one bank statement → see this month's spend on Home → drill to category → transactions → the raw statement row.**

Why this one:

- It is the only data path that is complete, authoritative, free and open to an individual (`3.1`, `3.2`).
- It forces the three structural decisions that the audit shows matter most: keep the raw record (Fold's More Details, F22), make totals reconcile with their rows (C1, C12), and print period, scope and as-of time on every figure (failures C5, C6, C15).
- It exercises the import wizard and duplicate hashing that SMS reconciliation will need next (W11).
- Fold could not show its own spending widgets once data went stale (F9); building the Sources page alongside means your app says why a number is old instead of hiding it.
