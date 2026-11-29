# 03 · BuyHatke Spend Lens and Wealthfolio

Labels: **[UI]** observed on this Pixel · **[Doc]** official material · **[Bin]** from the APK · **[Src]** Wealthfolio source at tag `v3.12.0` · **[Hyp]** hypothesis.

---

# Part A — BuyHatke Spend Lens (BuyHatke 8.0.9)

## A1. What it is

Spend Lens is a section inside BuyHatke, a price-comparison app. It totals what you have spent **at online stores you have connected**, from those stores' own order histories. It is not a bank or payments tracker.

## A2. Entry points

| Entry | Path | Status |
|---|---|---|
| Tools grid | Home → View All → Spend Lens | **[UI]** |
| Browser extension | The Chrome extension carries Spend Lens in its name | **[Doc]** store listing |
| Others (Profile, deep links, notifications) | Not found in the time available | Unverified |

## A3. Data sources and permissions

| Question | Finding | Evidence |
|---|---|---|
| SMS, notifications, email, Account Aggregator, accessibility? | None of them. No such permissions, services or strings | **[Bin]** manifest and bundle strings |
| Actual mechanism | You sign in to each store inside an in-app web view. The app keeps that store session and then replays store requests that a server tells it to make, parses the responses with server-supplied patterns, and relays results to BuyHatke's backend. A script injected into the in-app browser also captures orders while you shop | **[Bin]**; consistent with **[UI]** "Connected Stores / Yet to Connect", a per-store account selector, and "1 week ago" last-sync text |
| Where totals are computed | On the server. The app stores no local spend tables | **[Bin]** |
| Background behaviour | Sync runs as a foreground service with a wake lock and resumes unfinished syncs. Separately the app holds usage-stats and draw-over-apps permissions for its price overlay | **[Bin]** |
| Official explanation | None found. Listings say only "See your lifetime spending across platforms…" | **[Doc]** |
| Disclosure gap | The Play data-safety page says no data is collected, while the browser-extension listing declares personally identifiable information | **[Doc]** |

Unknown: whether store session cookies leave the device; what the per-store recipes contain (they are fetched at run time).

## A4. Screens and controls

See ledger rows B1–B10. In short: **Total Spend** (lifetime total, share bar, store rows, time chart), **Store Insights** (one store at a time: total, order count, account, sub-services, chart, Top Spends, Last 30 Days), **Search store** (connected and unconnected stores), **Goodies** (placeholder).

Defaults: the landing view is Total Spend; the chart opens on MAX; Store Insights opens on the first store chip.

## A5. Figure-by-figure analysis

| Figure / chart | 1. Includes | 2. Period | 3. What interaction changes | 4. Traceable to |
|---|---|---|---|---|
| Headline total | All orders from connected stores, all linked accounts | Lifetime. **Not labelled**; the subtitle says only "across N stores" | Nothing. Changing the chart range leaves it unchanged | Store rows below it (sum matches) |
| Share bar and store rows | One segment and row per connected store: %, name, amount | Lifetime | Nothing; rows are not tappable | The same store in Store Insights, by navigating manually |
| Total Spend chart | Spend per bucket across stores | 7D daily, 3M / 6M / 1Y / MAX in larger buckets (MAX is monthly) | Range chip changes buckets and axis; pressing shows "amount │ date" | A bucket only. No list of orders for a bucket |
| Store total | Orders at that store for the selected account | Lifetime, "(N orders)" | Store chip, account selector, category selector change it | Top Spends and Last 30 Days rows |
| Sub-service tab figures | "Total spent" and "Total orders" for one sub-service of the store | Lifetime (unlabelled) | Tab switch | Nothing further |
| Store chart | Spend per bucket for the store | As range chips | Range; a chart / stack toggle | Bucket only |
| Top Spends | Largest items or merchants: order count, name, amount | Lifetime (unlabelled) | Horizontal scroll | Dead end; cards do not open |
| Last 30 Days Spend | Item, "N order · date", amount | 30 days, labelled | — | Dead end. **Deepest level available**: item name, date, amount. No order ID, no payment method, no link to the store order |
| Savings banner | "… spent on your top orders, BuyHatke could've saved you …" | Unlabelled | — | Nothing |

### Deepest trace performed

Total Spend → Store Insights (1 tap) → food-delivery store chip → range MAX (1 tap) → press the last chart point: tooltip shows the month's amount → scroll to Last 30 Days: one order with the same amount and a date inside that month. The chart point and the record agree (check C14 in `05`). Three taps and a scroll; you cannot go further than the item row.

## A6. How presentation communicates meaning

| Element | Observation |
|---|---|
| Headline | One very large number on a white card over a dark green header; everything else is subordinate. Amounts are whole rupees with Indian digit grouping |
| Ordering | Stores sorted by amount, largest first; the share bar repeats that order left to right |
| Colour | Each store gets a pastel segment colour in the bar; the rows identify stores by logo, not by that colour, so the bar has no legend and relies on order |
| Percentages | Two decimals, placed before the store name; they add to 100.00 |
| Chart | Single-series area in the brand indigo; right-hand axis with abbreviated values (k); a floating tooltip pairs amount and date |
| Navigation | Its own floating bottom bar (Back, Total Spend, Store Insights, Goodies) replaces the app's bar, so Spend Lens feels like an app inside the app |
| Selectors | Store chips with logos; a dropdown for account; text tabs for sub-services |

## A7. Figures whose scope or calculation a user must guess

1. **Headline period.** Nothing says "lifetime". A user who has just tapped "7D" sees the chart change and the headline stay.
2. **Chart bucket dates.** On MAX, a point is labelled with the first day of the month ("1 Oct 2026") although it is a month total.
3. **Sub-service totals versus store total.** For one store, a sub-service tab reported a higher "Total spent" than the store's headline total, with a different order count. Either the headline excludes that sub-service or the two use different rules (cancellations, refunds, fees). Nothing explains it.
4. **What "spend" means.** Order value at checkout, amount paid after discounts, or net of refunds and cancellations? Unstated.
5. **"All stores" selector.** It is a store-category filter, not a store picker and not an "all stores combined" view.
6. **Top Spends.** By item for a marketplace, by restaurant for food delivery; the unit is not stated.
7. **Freshness.** Last-sync time is shown only inside the account sheet ("1 week ago"), not beside any total.
8. **Axis rescaling.** The same 7-day empty chart was drawn once with a ₹300 top and once with ₹500.

---

# Part B — Wealthfolio (3.12.0, Android)

## B1. What exists on the inspected build

The source at tag `v3.12.0` matches the build (same version strings and application identifier). Mobile-only differences from desktop **[Src: `apps/tauri/src/lib.rs`, `settings-layout.tsx`, `portfolio_jobs.rs`]**:

| Capability | On this Android build |
|---|---|
| Accounts, manual activities, CSV import, holdings, performance, income, goals, contribution limits | Yes **[UI]** |
| Net-worth and spending modes, budgets, categorisation rules | Yes **[UI]** |
| Data Health centre | Yes **[UI]** |
| Local backup, data export (CSV / JSON; 5 datasets at this tag) | Yes **[UI]** entry seen, **[Src]** |
| Market-data provider settings, manual quotes, custom providers | Yes **[UI]** |
| AI assistant with your own provider key | Yes **[UI]** menu, **[Src]** |
| Add-ons | Yes **[UI]** menu |
| Periodic 6-hour quote sync | No. Mobile refreshes on start, on resume after 5 minutes, and on pull-to-refresh **[Src]** |
| Embedded MCP server, auto-update, cloud-backup restore, open backup folder | No **[Src]** |
| Broker sync, device sync, cloud backup | Paid "Connect" plans **[UI]**, **[Src]** |

The website docs already describe 3.13 (for example 23 export datasets); treat them as newer than this build.

## B2. Workflows

| Workflow | Steps | Evidence |
|---|---|---|
| Account setup | Settings → Accounts; each account has type, currency, tracking mode (transactions or holdings snapshots) and a cost-basis method | **[Src]** schema; menu **[UI]** |
| Manual entry | More → Activities → + → pick type (Buy, Sell, Deposit, Withdrawal, Transfer, Dividend, Interest, Fee, Tax, Split…) → details | **[UI]** W10 |
| Import | Activities → upload icon → Upload (account, CSV, optional template, parse settings) → Mapping → Assets → Review → Confirm. Duplicates are caught with a hash key | **[UI]** W11; **[Src]** `activity-import-page.tsx`, `idempotency.rs` |
| Holdings | Holdings tab; asset page with lots and quote history | **[UI]** W8; **[Src]** routes |
| Allocation | Insights → Overview (Accounts, Classes); Settings → Classifications | **[UI]** |
| Performance | Insights → Performance; scope chips, range, TWR / Annualized / Volatility | **[UI]** W6 |
| Income | Insights → Income (YTD, last year, all) | **[UI]** W7 |
| Pricing | Settings → Market data: ordered providers, per-asset preferred provider, manual quote mode, quote CSV import | **[UI]** W16; **[Src]** |
| Currencies | Settings → General: base currency; FX rates are stored as quotes of currency-pair assets | **[UI]** W13; **[Src]** `schema.rs` |
| Fees | A field on each activity plus FEE and TAX activity types | **[Src]** |
| Export / backup | Settings → Backup & export | **[UI]** W15 |

## B3. One activity followed through

No investment activity exists in this install, so I followed the single record present, a cash withdrawal, and describe a buy from source.

| View | Effect of the withdrawal | Evidence |
|---|---|---|
| Activities | Row "Cash · Withdrawal · time", amount; detail sheet with status "Posted", account, currency, created and updated times | **[UI]** W9 |
| Holdings | A cash-balance row for the currency, negative, weight −100.00% | **[UI]** W8 |
| Dashboard · Investments | Total equals the negative cash balance; the account card shows the same amount; the other account shows zero | **[UI]** W1 |
| Insights · Overview | Cash balance = that amount; Invested, Book cost, Unrealized P&L = 0 | **[UI]** W5 |
| Net Worth | Assets → Cash = the same amount (abbreviated) | **[UI]** W2 |
| Performance | No number: "Performance unavailable: at least…" | **[UI]** W6 |
| Data Health | Warning "Account had a negative balance", naming the account and date, with "Review Transactions" | **[UI]** W4 |

This matches the engine's rules **[Src: `crates/portfolio-engine/src/project.rs`, `measure.rs`]**: a withdrawal reduces cash and net contribution and is an external flow; a day with a negative value makes time-weighted return unavailable rather than wrong.

What a **buy** would do **[Src]**: cash − amount (the stored amount already includes fees and taxes); quantity + qty; a new lot opens with basis = gross + charges; net contribution unchanged; it is an internal flow, so it does not distort returns.

## B4. Performance metrics as implemented

All **[Src]** at `v3.12.0`; file · function in the last column.

| Metric | Definition | Period | Cash flows | Fees / taxes | Currency | Missing or stale prices | Where |
|---|---|---|---|---|---|---|---|
| Total value | Cash + market value per account per day; scope = sum of accounts | Daily series | — | Already in cash | Converted to base with that day's rate | Quote carried forward without limit; flagged after 7 days; unpriced positions count as zero with a warning | `model/valuation.rs` · `DailyValuation`; `resolve.rs` · `latest_on_or_before` |
| Cost basis | Lot-based per account: FIFO by default; average cost, LIFO, HIFO available | — | — | Buy fees and taxes are part of basis | Acquisition-day rate | — | `policy.rs` · `CostBasisMethod` |
| Unrealised gain | Market value − cost basis; % = gain ÷ │cost basis│ | Point in time | — | In basis | Position currency | Live view falls back to FX rate 1.0 with only a log line when a rate is missing | `holdings_valuation_service.rs` · `calculate_security_valuation`, `get_fx_rate_or_fallback` |
| Day gain | (latest close − previous close) × quantity, both at the latest FX rate | One day | — | — | FX movement excluded | Empty when there is no previous quote | same |
| Net contribution | Running sum of deposits, withdrawals and external transfers | Cumulative | It is the cash-flow measure | Not included | Base | — | `project.rs` |
| Time-weighted return | Daily r = (V_t + out_t − V_{t−1} − in_t) ÷ (V_{t−1} + in_t); chained geometrically | Selected range | Inflows at start of day, outflows at end | Reduce returns (not flows) | Base values | A day with an unknown flow, unavailable valuation or negative value makes the whole figure unavailable | `measure.rs` · `time_weighted_returns` |
| Money-weighted return | True XIRR by bisection, 365.25-day year; flows = −start value, −inflows, +outflows, +end value | Selected range; reported annualised and de-annualised | Dated external flows | As above | Base | Unavailable with an unknown flow or no sign change | `measure.rs` · `xirr` |
| Annualised return | (1+r)^(365.25/days) − 1, only for windows of 30 days or more | — | — | — | — | — | `measure.rs` · `annualized_return` |
| Volatility | Sample standard deviation of daily log returns × √(periods per year) | Range | — | — | — | Excluded days drop out | `measure.rs` · `volatility` |
| Max drawdown | On the cumulative TWR path, with peak, trough, recovery dates | Range | — | — | — | — | `measure.rs` · `risk_from_samples` |
| Income | Sum of dividend and interest activities, excluding return of capital; monthly buckets, year-on-year | All / YTD / last year | — | — | Rate on the day received; unconvertible income is listed separately, not dropped silently | — | `income_service.rs` · `get_income_summary` |
| Allocation | Weight = value ÷ Σ│value│; class % rounded to 2 dp | Point in time | — | — | Base | — | `holdings_service.rs` · `apply_portfolio_weights` |
| Sharpe ratio | Not implemented | — | — | — | — | — | only an unused label string |

Price sources **[Src]**: Yahoo (default, no key), plus keyed providers; AMFI daily NAV file for Indian mutual funds (off by default, matched by ISIN or scheme code only); NSE and BSE symbols resolve through Yahoo suffixes; manual quotes and quote CSV import.

Licence: AGPL-3.0. Reimplement ideas and formulas freely; do not copy code into an app you do not want under AGPL.
