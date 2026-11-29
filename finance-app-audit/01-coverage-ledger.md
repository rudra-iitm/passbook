# 01 · Coverage ledger

Audit date: 2026-11-13. Device: Google Pixel 10, Android 17, over ADB (USB).
Evidence IDs (`fold-0xx`, `bh-0xx`, `wf-0xx`) refer to screenshots and UI-hierarchy dumps captured during the session. Raw captures contain personal data, so they were kept in a temporary session folder and are **not** part of these deliverables; wireframes in `04-ui-ux-atlas.md` use fictional values.

Status key: **P** observed on this Pixel · **W** observed on an official web surface · **B** found in app binary · **D** officially documented but unobserved · **U** unverified.

## Session log

| Item | Value |
|---|---|
| Stay-awake setting before audit | `stay_on_while_plugged_in = 2` (USB) — it was already on |
| Stay-awake during audit | `svc power stayon usb` (value stays 2) plus `KEYCODE_WAKEUP` every 4 min |
| Lock state at start | Awake, keyguard not showing |
| Unintended actions | Twice, an extra Back press left Fold for the launcher and a launcher widget opened Calendar; once a tap on a scrolled Home opened the Bharat Connect bill-pay webview, which was aborted with "YES, ABORT". Nothing was edited, linked, paid or exported. After this a guarded helper was used that refuses input when the audited app is not in the foreground. |

## Product identity

| Product | Package | Version | Surface |
|---|---|---|---|
| Fold | `money.fold.marble` | v1.11.80 (build 1345) — matches in-app "Nerd stuff" | Android app, plan "Fold Lite" |
| BuyHatke | `com.buyhatke.assistant` | 8.0.9 (779) | Android app |
| Wealthfolio | `com.teymz.wealthfolio` | 3.12.0 (3012000) | Android app |

---

## Fold

### Navigation tree (all P unless marked)

```
Bottom bar (floating pill, 4 icons, no labels)
├─ Home
│   ├─ Top tabs: Home · Insurance · Family · Cards
│   ├─ Header: avatar → Profile · rotating subtitle ("N unread updates" / "N days left in <month>") → Updates
│   │          bell → Updates sheet · pencil → Customize & Reorder
│   ├─ Upsell strip (rotating copy) → Plus paywall
│   ├─ Widget: Net worth (collapsible) → Net worth screen
│   ├─ Ad card (Hide this Ad → paywall)
│   ├─ Widget: Bank account → Bank account screen
│   ├─ Widget: Bills (… menu) + Pay shortcuts (Electricity/Gas/Water → Bharat Connect webview)
│   ├─ Widget: Investments (… menu) → Investments tab
│   ├─ Widget: Others ("Other accounts", … menu → Customize widget)
│   ├─ "1 WIDGET HIDDEN" → Customize
│   └─ Floating freshness pill → Refresh panel
├─ Transactions
│   ├─ Sub-tabs: All · Groups · Refund Groups
│   ├─ Search (natural-language hints) · Filter sheet · Bulk-select toggle · Add (+)
│   └─ Row → Transaction detail → Tag sheet / Merchant picker / Merchant page / Account in /
│                                  Refund center / Add to group / More Details / Notes / Receipt / Split
├─ Investments (Portfolio)
│   ├─ Fixed Deposits (add) · Stocks & ETFs (connect) · Mutual Funds (card) · NPS · EPF (connect) · PPF (add)
│   ├─ Mutual Funds → detail (XIRR analysis, benchmark, under/top performing)
│   └─ Freshness pill → MF refresh panel
└─ Bills
    ├─ Recurring: suggestions (ADD / IGNORE), add recurring (+)
    └─ Pay Bills: Gas · Water · Electricity · FasTag · Credit Card · History (Bharat Connect)

Profile (sheet)
├─ Plan badge, handle, name
├─ Upgrade to Plus → paywall (₹999/yr shown against ₹1,749, "Billed yearly")
├─ Web app (early alpha, Plus only; demo at demo.fold.money)
├─ Connect with ChatGPT → MCP page (fold.money/mcp)
├─ Referrals · Contacts & merchants
├─ Tiles: Bank Accounts · Credit Cards · Investments · Credit Reports · Insurance · Emails
├─ Statistics: % transactions tagged · % transactions with merchants (info sheet)
└─ Settings (sheet)
    ├─ App settings: Appearance (theme Light/Midnight/Black/System, app icon) · Notifications · Beta playground
    │                Unlock using biometric · Show fake data · Show tips on home screen
    ├─ Help and support: Community · Support
    ├─ Account settings: View active sessions · Log out · Rate · Feedback · Delete account
    └─ Nerd stuff: version · Changelog · Privacy policy · Google API Usage Policy · Legal · Licenses · Report an error
```

### Ledger

| # | Label | Tap path | What it shows / does | Variations | Evidence | Status |
|---|---|---|---|---|---|---|
| F1 | Home | launch | Stack of widgets; first screenful is header, upsell strip, Net worth card | Subtitle and upsell copy rotate between launches | fold-001…006 | P |
| F2 | Net worth card | Home | Initials monogram, name, net worth, 180-day line, four stats (this month Δ, this year Δ, balance, investments); chevron collapses to one line "x% this month" | Collapsed / expanded state persists across launches | fold-001, 110, 112 | P |
| F3 | Net worth screen | Home → card | Value to the paisa, % change, line chart, 1M/3M/6M/1Y/All, list of instruments included (Custom entries, Mutual Funds, Bank Balance "Using 1 account · Edit", Credit Card Debt, Loans, Stocks & ETFs, FDs, NPS, EPF, PPF with CONNECT/ADD). Long-press an instrument to exclude it | Tapping a home stat opens the same screen with a matching range preselected | fold-113…116 | P |
| F4 | Bank account widget | Home (scroll 1) | Bank logo, masked number, "Current Balance", eye toggle, 30-day area chart with end dates | — | fold-002, 127 | P |
| F5 | Bank account screen | Home → bank widget | "Balance on <date>", M/6M/Y/All time chart with y-axis, Account Details (copy buttons, share), Download statement | Statement download not triggered (export boundary) | fold-128, 129 | P |
| F6 | Bills widget | Home | Month label + empty copy; Pay shortcuts open Bharat Connect biller search inside a webview | — | fold-002, 070 | P |
| F7 | Investments widget | Home | Asset-class label, value, "Top Funds" table (name, value, return %) | — | fold-003 | P |
| F8 | Others widget / Customize widget | Home → Others … | Order of "Cash on hand" and "Passive accounts"; explainer for passive tracking | Editor closed with ✕, not saved | fold-007…012 | P |
| F9 | Customize & Reorder | Home → pencil | Widget list with drag handles and toggles: Net worth, Bank account, Credit cards, Bills, Spending summary, Cash flow, Investments, Other accounts. Tabs reorder is Plus-only | Spending summary and Cash flow are enabled but **not rendered on Home** in this account's state (no transactions in the current month) | fold-124, 125 | P |
| F10 | Updates | Home → bell | "For you" / "What's new"; grouped by week; refresh failure and portfolio-fetched notices with relative time; Clear | — | fold-120 | P |
| F11 | Refresh panel (banks) | Home → floating pill | Last refresh (relative), next scheduled refresh (time), Refresh Schedule, REFRESH NOW with a dot row, known-issues chip, per-bank card with separate Balance age and Transactions age, last-refresh status banner | REFRESH NOW not pressed (sync boundary) | fold-155 | P |
| F12 | Refresh Schedule | F11 → Refresh Schedule | Slot "Everyday before bed, 9–11 PM" (editing is Plus), Refresh history bar strip per bank with success % | — | fold-156 | P |
| F13 | Refresh help / known issues | F11 → ? / chip | Explains scheduled / successful / failed icons; per-bank reliability rating out of 5 stars with a one-line caveat | — | fold-157, 158 | P |
| F14 | Insurance tab | Home → Insurance | My policies / Discover; "Link your policy" | Empty state only | fold-131 | P |
| F15 | Family tab | Home → Family | Shared "Space" pitch; Create your first Space | Empty state only | fold-132 | P |
| F16 | Cards tab | Home → Cards | My cards / Credit report / Discover; Add your credit card | Empty state only | fold-133 | P |
| F17 | Transactions feed | bottom bar 2 | Sticky month header with count; card rows: counterparty (or "Paid to?" / "Received from?"), timestamp, signed amount, tag chip or TAG button | Row types seen: untagged+unknown payee, raw UPI handle, recognised merchant with tag, incoming with tag | fold-020, 021, 05s-* | P |
| F18 | Groups / Refund Groups | Transactions → sub-tab | Empty states with explainer video link, create, archived groups; refund groups filter "Settled, Active, Surplus" | Empty only | fold-022, 023 | P |
| F19 | Filter transactions | Transactions → filter icon | Type (Incoming/Outgoing/Both), Tags & Icons picker (~40 tags), Range slider with Presets (Today … This/Last Financial Year, All time), toggles: Bookmarked, Cash, With notes, With receipts, Untagged, Without payor/payee, Excluded from Cash Flow; RESET / CHOOSE FILTERS | Closed without applying | fold-024…029 | P |
| F20 | Search | Transactions → search | Rotating example prompts; results header "Results matching …", a summary row (period, count, signed total), results grouped by month; when nothing matches, offers scoped retries (in Tags / Merchants / Notes / Narration) | Natural-language phrase "food last month" returned no results on this data | fold-041, 044, 061 | P |
| F21 | Transaction detail | feed row | Amount hero, tag chip, FROM account, ON date, PAID TO, bookmark, pager "n of N" with prev/next, Split, Account in, Refund center, Add to group, More Details, Notes, Add receipt, Exclude from Cash Flow | "Paid to?" search field when merchant unknown; merchant name + pencil + chevron when known | fold-030, 031, 063 | P |
| F22 | More Details | detail → More Details | Sentence summary, type, amount, account, raw narration, timestamp, mode, reference; copy and share | — | fold-032 | P |
| F23 | Account in | detail → Account in | Assign the transaction to previous / same / next month's cash flow | — | fold-033 | P |
| F24 | Refund center | detail → Refund center | Two-column explainer: expenses vs refunds, leftover = outgoing − refunds; auto-adjusts cash flow | First-run explainer overlay seen | fold-034 | P |
| F25 | Tag transaction | detail → TAG | Mini transaction card, narration, add note, tag search, "Most used" chips, tag families with sub-tags | Closed without saving | fold-036 | P |
| F26 | Merchant picker | detail → Paid to? | Search merchants & contacts; generic merchants list | Closed without saving | fold-039 | P |
| F27 | Merchant page | detail → PAID TO chevron | Total and count for that merchant, month-grouped rows | — | fold-064, 065 | P |
| F28 | Split | detail → split icon | First-run explainer | Not proceeded | fold-037 | P |
| F29 | Add (+) on Transactions | Transactions → + | "Cash on hand" set-up prompt (add current balance / later) | Dismissed | fold-046 | P |
| F30 | Bulk select | Transactions → pencil icon | Rows indent to make room for selection | Toggled off, nothing selected | fold-049 | P |
| F31 | Portfolio | bottom bar 3 | Total value; asset-class cards; Mutual Funds: value, sparkline, invested, returns, absolute %, XIRR; REFRESH | — | fold-140 | P |
| F32 | Mutual Funds detail | Portfolio → MF card | XIRR analysis vs Nifty 50 on the same cash flows, time-horizon selector, under-performing and top-performing funds vs benchmark | Labelled as a Plus feature temporarily open to all | fold-145…148 | P |
| F33 | MF refresh panel | Portfolio → pill | "NAV updated <time>", nightly ~11 PM NAV update, manual refresh cooldown ("Available in N days") | — | fold-143 | P |
| F34 | Bills → Recurring | bottom bar 4 | Suggested recurring payments from history, each with ADD / IGNORE; add form (name, frequency, date) with "choose transaction" or "create manually" | Form opened, not submitted | fold-150…154 | P |
| F35 | Bills → Pay Bills | Bills → Pay Bills | Biller categories, History, Bharat Connect explainer | — | fold-152 | P |
| F36 | Profile | Home → avatar | See tree | — | fold-072…074 | P |
| F37 | Bank Accounts | Profile → Bank Accounts | "Connected to <mobile>", bank row with status line "BANK IS WORKING FINE"; + starts discovery ("Fetch Bank Accounts connected to <mobile>?" → use this / a different number) | Discovery not continued (linking boundary) | fold-076, 084 | P |
| F38 | Bank settings | Bank Accounts → bank | Track (Actively / Passively), Track from (beginning / chosen date), Balance alerts (threshold, needs notification permission), profile fields supplied by the bank, Hidden toggle (blocked for the only visible account), Re-establish connection, Disconnect this account | Re-establish and Disconnect not tapped | fold-077…081 | P |
| F39 | Credit cards / reports / insurance / investments tiles | Profile → tile | Empty-state pitches: "START TRACKING · SUPPORTED CARDS"; "Fetch my credit report" with terms line; "Link your policy"; Mutual Funds row | Emails tile did not open a screen when tapped | fold-100…104 | P |
| F40 | Settings | Profile → gear | See tree | Log out / Delete account not tapped | fold-086…091 | P |
| F41 | Beta playground | Settings → Beta playground | Toggles: fetch card transactions and rewards from statement emails, show icon name instead of tag, show notes on cards, intelligent tagging | Not toggled | fold-091 | P |
| F42 | Plus paywall | several | Benefits list; yearly price | Not purchased | fold-094 | P |

### Branches not followed, and why

| Branch | Reason |
|---|---|
| Continue bank discovery, Re-establish connection, Disconnect | Linking / consent boundary; onboarding reconstructed from docs in `02` |
| REFRESH NOW, MF REFRESH | Sync that writes data |
| Download statement, Share details | Export boundary |
| Saving a tag, merchant, note, split, group, recurring item | Edit boundary; sheets were opened and options recorded |
| Credit report fetch, card linking, insurance linking, Gmail linking | Consent boundary |
| Notifications permission prompt | Android permission boundary |
| Spending summary and Cash flow widgets | Not rendered: the account has no transactions in the current month (last bank data is about a year old). Described from official material in `02`, marked D |

---

## BuyHatke Spend Lens

### Navigation tree (all P unless marked)

```
BuyHatke Home (tabs: Home · Deals · Search · Alerts · Profile)
└─ View All ("Explore Buyhatke") → Spend Lens tile            ← only entry point found on device
    Spend Lens (own floating bar: Back · Total Spend · Store Insights · Goodies[coming soon])
    ├─ Total Spend
    │   ├─ Headline total + "Total spend across N stores"
    │   ├─ Stacked share bar + store rows (logo, %, name, amount)   — rows are not tappable
    │   ├─ "Add more stores to calculate spend" → store search
    │   ├─ Spend-over-time area chart, scrub tooltip, 7D · 3M · 6M · 1Y · MAX (default MAX)
    │   ├─ "Most connected stores" logo strip, marketing stats
    │   └─ Search icon → Search store (Connected Stores N · Yet to Connect N)
    ├─ Store Insights
    │   ├─ Category selector (labelled "All stores": Grocery, Food & Drink, E-Commerce, Lifestyle, Travel)
    │   ├─ Store chips (one per connected store)
    │   ├─ Store total + "(N orders)" + re-sync icon + account selector (Accounts sheet: account, total, last synced)
    │   ├─ Sub-service tabs (vary by store)
    │   ├─ Chart + range + chart/stack view toggle
    │   ├─ Savings banner (on some stores)
    │   ├─ Top Spends (cards: order count, name, amount)
    │   └─ Last 30 Days Spend (rows: item, "N order · date", amount) or "Last month spends not found"
    └─ Goodies → "coming soon" placeholder
```

### Ledger

| # | Label | Tap path | What it shows / does | Variations | Evidence | Status |
|---|---|---|---|---|---|---|
| B1 | Entry point | Home → View All → Spend Lens | Tile in the tools grid | No tile on the first Home screenful; Profile tab not searched exhaustively | bh-001, 002 | P |
| B2 | Total Spend | Spend Lens landing | Lifetime total over connected stores; share bar; per-store % and amount | Headline does not change with the chart range | bh-003, 010 | P |
| B3 | Spend chart | Total Spend (scroll) | Area chart; MAX is monthly buckets, 1Y monthly, 7D daily; scrub tooltip "amount │ date" | Vertical scroll gestures also move the tooltip | bh-005, 008, 009 | P |
| B4 | Search store | Total Spend → search icon | Connected stores with totals; 31 stores "yet to connect" | Tapping an unconnected store was not allowed in this session (linking boundary) | bh-028 | P |
| B5 | Store Insights | bar → Store Insights | Per-store total, order count, per-account selector, sub-service tabs, chart, top spends, last-30-days list | Sub-tabs differ per store (food store: four sub-services; marketplace: shopping + flights) | bh-012…026 | P |
| B6 | Category selector | Store Insights → "All stores" | Filters the store chips by store category | Label reads as a store picker but is a category filter | bh-021 | P |
| B7 | Accounts sheet | Store Insights → account dropdown | Account label, identifier, total, relative last-sync time ("1 week ago"), Apply | One account per store here | bh-022 | P |
| B8 | Top Spends / Last 30 Days | Store Insights (scroll) | Cards and rows; neither opens a detail view | Deepest level is item/restaurant + date + amount | bh-014…018, 025 | P |
| B9 | Goodies | bar → Goodies | Placeholder | — | bh-032 | P |
| B10 | Re-sync icon | Store Insights | Not pressed (sync boundary) | — | bh-012 | P (seen only) |

### Branches not followed

| Branch | Reason |
|---|---|
| Connecting a new store / store login | Account-linking boundary (the tap was blocked by the session's safety layer) |
| Re-sync | Sync that writes data |
| Deals, Alerts, compare tools | Outside the Spend Lens scope |

---

## Wealthfolio

The Android build renders in a webview and exposes no accessibility tree, so evidence is screenshots only. Source citations are for tag `v3.12.0` (commit `f217ef5f…`), whose `Cargo.toml`, `package.json` and Tauri identifier match the inspected build.

### Navigation tree (P = seen on device, S = read in source at the matching tag)

```
Bottom bar: Dashboard · Insights · Holdings · Search · More
├─ Dashboard (mode switch: Investments · Net Worth · Spending)                      P
│   ├─ Investments: value, period change, range 1D…ALL + custom dates, Accounts list, Holdings, Goals
│   ├─ Net Worth: value, range, Breakdown (Assets by category, value, Δ over range, Net Worth row)
│   ├─ Spending: "Spent · past 3 months", Income / Spending / Net, MTD · Prev · 3M · 6M · YTD · 1Y, "Where it went" (List / Map)
│   ├─ Warning icon → Data Health (issue list, "Updated <time>", refresh) → issue detail (Review Transactions, Dismiss)
│   ├─ Filter icon (account / portfolio scope) · kebab menu                         P (seen, not opened)
│   └─ Eye icon: hide balances
├─ Insights (Overview · Performance · Income · Spending)                            P
│   ├─ Overview: Portfolio value, holdings and accounts count, Cash balance, Invested, Book cost, Unrealized P&L, Accounts, Classes
│   ├─ Performance: scope chips, range 1W…ALL + custom, TWR, Annualized, Volatility (info icons), chart
│   ├─ Income: YTD · Last Yr · All
│   └─ Spending: Where I am · What changed · When & where; budget card, Spent this period, Net cashflow
├─ Holdings (Investments · two other views; search, filter, kebab; row: name, value, weight) P
├─ Search                                                                            P (tab seen)
└─ More: profile ("Personal") · Activities · Goals · Assistant · Settings · Connect  P
    ├─ Activities: search, view toggle, filter, import (upload icon), add (+); day-grouped rows; row menu
    │      (More details · Edit · Duplicate · Loan payment… · Delete); Activity Details sheet
    ├─ Add Activity (2 steps): Trade (Buy, Sell) · Cash (Deposit, Withdrawal, Transfer) · Income (Dividend, Interest) · Other (Fee, Tax, Stock Split, …)
    ├─ Import Activities (5 steps): Upload (account, CSV, format, parse settings) → Mapping → Assets → Review → Confirm
    ├─ Settings
    │   ├─ Preferences: General (base currency, language, region & formats, …) · Appearance
    │   ├─ Finance: Accounts · Portfolios · Contribution limits · Spending tracker
    │   ├─ Data: Securities · Classifications · Backup & export (Backups / Data export)
    │   ├─ Connections: Wealthfolio Connect · Market data (provider priority, toggles, add provider, custom providers) · AI providers
    │   ├─ Extensions: Add-ons
    │   └─ About (version, links)
    └─ Connect: Connected accounts · Device Sync & Backup · Family portfolios (optional, paid)
```

### Ledger

| # | Label | Tap path | What it shows / does | Evidence | Status |
|---|---|---|---|---|---|
| W1 | Dashboard · Investments | launch | Total with decimals dimmed, "N/A │ N/A past 3 months" when no return is computable, range chips, account cards, empty holdings and goals cards with next-step links | wf-001, 002 | P |
| W2 | Dashboard · Net Worth | Dashboard → wallet icon | Abbreviated total, Breakdown table with category value and change over the selected range | wf-023 | P |
| W3 | Dashboard · Spending | Dashboard → hand icon | Period-labelled spend, Income / Spending / Net, empty state linking to spending settings | wf-024 | P |
| W4 | Data Health | Dashboard → warning icon | Count badge, last-updated time, issue rows; detail explains cause, names the account and date, offers "Review Transactions" and "Dismiss" | wf-025, 026 | P |
| W5 | Insights · Overview | Insights | Six summary tiles and two breakdown cards | wf-003 | P |
| W6 | Insights · Performance | Insights → 2nd icon | Date range printed under the title; TWR tile says "Performance unavailable: at least…" instead of a number | wf-027 | P |
| W7 | Insights · Income / Spending | Insights → 3rd / 4th icon | Empty states; spending has three sub-views and a budget prompt | wf-028, 029 | P |
| W8 | Holdings | bottom bar 3 | Cash balance row with weight | wf-004 | P |
| W9 | Activities | More → Activities | One activity (a cash withdrawal dated today); count footer "1/1 activities" | wf-006…008 | P |
| W10 | Add Activity | Activities → + | Type picker, step 1 of 2 | wf-010, 011 | P (not submitted) |
| W11 | Import Activities | Activities → upload icon | Five-step wizard, CSV only, optional format template, parse settings auto-detect | wf-013 | P (no file chosen) |
| W12 | Settings index | More → Settings | Sections as in the tree | wf-014, 015 | P |
| W13 | General | Settings → General | Base currency (INR here), language, region with a live format sample | wf-020 | P |
| W14 | Spending tracker | Settings → Spending tracker | Tracking switch, spending accounts, categorization rules, planned vs income, budget groups | wf-021 | P |
| W15 | Backup & export | Settings → Backup & export | Local backups ("Back up now"), cloud backup upsell, Data export tab | wf-016 | P (no backup made) |
| W16 | Market data | Settings → Market data | Ordered provider list with enable switches and per-provider settings; history and refresh icons | wf-017 | P (refresh not pressed) |
| W17 | About | Settings → About | Version 3.12.0, links | wf-018 | P |
| W18 | Connect | More → Connect | Diagram of device → Connect → aggregators; three paid capabilities | wf-031 | P |
| W19 | Appearance, Accounts, Portfolios, Contribution limits, Securities, Classifications, AI providers, Add-ons, Goals, Assistant, Search results, asset page, account page | — | Listed in the menu; not opened, or (account page) the tap did not land | — | S (routes file) |

### Branches not followed

| Branch | Reason |
|---|---|
| An investment activity → holdings → performance | **No investment activity exists in this install.** The only record is one cash withdrawal. It was traced instead (see `03`); buy/sell behaviour is described from source |
| Saving any form, importing a CSV, backup, export, market-data refresh, Connect sign-in | Edit / import / export / sync boundaries |

---

## Session end

Keep-awake loop stopped; `stay_on_while_plugged_in` re-applied as `2`, which is the value recorded before the audit; phone left on its home screen. The pulled APKs and the shallow source clone sit in the temporary session folder, not in these deliverables.
