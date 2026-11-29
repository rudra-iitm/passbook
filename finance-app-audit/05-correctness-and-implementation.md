# 05 · Correctness checks and mechanism chains

All checks were read-only. Values are described, not quoted.

## 1. Checks

| # | Product | Check | Method | Outcome | Reason |
|---|---|---|---|---|---|
| C1 | Fold | Search / merchant total vs its rows | Searched one merchant; summed the six listed amounts; compared with the summary row and with the merchant page total | **Consistent** | Sum equals the displayed total on both screens |
| C2 | Fold | Drill-down preserves scope | Opened a search result; checked pager count; returned | **Consistent** | Detail shows "1 of 6", matching the result count; query still applied on return |
| C3 | Fold | Net worth = components | Home card: balance stat + investments stat vs net worth; net-worth screen component list | **Consistent** | Two components sum to the total to the rupee |
| C4 | Fold | Mutual-fund returns arithmetic | Value − invested vs "Returns"; returns ÷ invested vs "Absolute returns" | **Consistent** | Difference matches to the paisa; ratio rounds to the shown percentage |
| C5 | Fold | "This month" change shown two ways | Collapsed home card percentage vs net-worth screen 1M percentage | **Discrepant** | The two differ by 0.2 points. Likely calendar month vs trailing 30 days; neither is labelled precisely |
| C6 | Fold | Balance label vs its date | Home widget label vs bank screen heading | **Discrepant** | Home says "Current Balance"; the bank screen dates the same value about a year back |
| C7 | Fold | Refresh status vs notification | Refresh panel banner vs Updates feed | **Discrepant** | Panel says the last refresh was successful; the feed reports a failed refresh under an hour earlier. The banner may mean "last completed" refresh |
| C8 | Fold | Benchmark gap rounding | One fund: benchmark and fund returns differ by 0.1 point in the displayed figures; "Behind by" shows 0.0% | **Discrepant** (minor) | Gap is computed from unrounded values, then rounded; displayed inputs do not reproduce it |
| C9 | Fold | Home balance chart during a gap | 30-day chart on the home widget | **Inconclusive** | It draws a flat line across a period with no data. Could be "last known value carried forward" or a real flat balance; no cue distinguishes them |
| C10 | Fold | Refund and transfer handling in totals | — | **Inconclusive** | Spending widgets were not rendered; no refund groups exist in this account |
| C11 | Fold | Month header count | "N transactions" on a month vs rows | **Inconclusive** | Not counted row by row (68–113 rows per month) |
| C12 | Spend Lens | Headline vs store rows | Summed five store amounts | **Consistent** | Equals the headline |
| C13 | Spend Lens | Shares add up | Summed five percentages; recomputed the largest | **Consistent** | 100.00; recomputed share matches to two decimals |
| C14 | Spend Lens | Chart point vs record | MAX range, last bucket tooltip vs the only order in "Last 30 Days" | **Consistent** | Same amount; order date falls in that month |
| C15 | Spend Lens | Headline responds to range | Switched 7D / 1Y / MAX | **Discrepant** (labelling) | Headline is unchanged and carries no period |
| C16 | Spend Lens | Store total vs sub-service total | Store headline vs one sub-service tab | **Discrepant** | The sub-service "Total spent" is larger than the store total, with a different order count |
| C17 | Spend Lens | Timestamp meaning | Tooltip date on MAX | **Discrepant** (labelling) | A month bucket is labelled with a single day |
| C18 | Spend Lens | "Last 30 Days" window | Order date vs audit date | **Consistent** | Within 30 days |
| C19 | Spend Lens | Cancelled / refunded orders | — | **Inconclusive** | No order status is shown anywhere |
| C20 | Wealthfolio | Total vs account cards | Dashboard total vs two account cards | **Consistent** | Sum matches |
| C21 | Wealthfolio | Activity → cash → total | One withdrawal vs cash holding, account value, overview tile, net-worth breakdown | **Consistent** | Same magnitude everywhere, negative as expected |
| C22 | Wealthfolio | Allocation adds up | Holdings weight | **Consistent but odd** | Single negative cash position shows weight −100.00%; follows the weight = value ÷ Σ│value│ rule |
| C23 | Wealthfolio | Summary wording | Overview "1 holding · 2 accounts" with Invested 0 | **Discrepant** (minor) | Cash is counted as a holding in the count but not in "Invested" |
| C24 | Wealthfolio | Timestamp meaning | Activity "Created" and "Updated" vs activity time | **Consistent** | All equal for an unedited record |
| C25 | Wealthfolio | Invalid data handling | Negative balance | **Consistent** | Performance shows "unavailable" and Data Health raises a warning instead of printing a return |
| C26 | Cross-product | Same merchant, two sources | A marketplace's total from bank transactions (Fold) vs from its order history (Spend Lens) | **Discrepant, expected** | Different scopes: one bank account vs all payment methods and orders. Shows why a total must state its source |

Stale-price check for Wealthfolio could not be run (no priced holdings); behaviour is documented from source in `03`.

---

## 2. Mechanism chains

Each claim is tagged: **O** observed behaviour · **D** documented mechanism · **B** binary evidence · **H** implementation hypothesis.

### Fold

| Feature | Data source | Processing | User-visible result | Refresh / failure |
|---|---|---|---|---|
| Bank transactions and balance | Account Aggregator consent; Fold is the Financial Information User; Finvu (and CAMS Finserv for one bank) as aggregator (D: help centre; B: Finvu SDK wrapper) | Server pulls on a schedule, stores in India-hosted cloud (D), syncs to two on-device Room databases with roughly 100 tables (B) | Feed cards, balance, charts (O) | Daily slot (O, D); limited manual refreshes (D); failure → Updates entry and history strip (O). **Unknown:** consent expiry and what happens at expiry; this account stopped receiving data about a year ago and the UI does not say why |
| Merchant and tag | Narration from the bank (O) | Server-side engine ("F1") with user overrides and merchant rules (D); "intelligent tag" flags and a tag-similar action (B); no on-device rules or model (B) | Tag chip, merchant name, or prompts "Paid to?" / TAG (O); coverage percentages on Profile (O) | Re-tag by hand. **Unknown:** rule set, confidence threshold, whether re-tagging one record changes others without the explicit action |
| Cash flow and spending | Tagged transactions (D) | Excludes self transfers and user-excluded items; refunds netted through refund groups; month reassignable (O for controls, D for effect) | Widgets (not rendered here) | Recomputed on device from local tables (H; consistent with B) |
| Net worth | Balances + holdings + manual entries (O) | Sum of included instruments (O) | Total, history chart (O) | History points appear to be recorded at refresh time (H); gaps are drawn as flat or interpolated lines (O) |
| Mutual funds | MF Central with OTP (D, B) | Units × NAV; XIRR; benchmark XIRR on the same cash flows (O) | Portfolio card and analysis (O) | NAV nightly around 11 PM; holdings refresh manual with a cooldown of about two weeks on Lite (O, D) |
| Credit cards | Gmail read-only access or forwarded emails (D, B) | Statement and alert parsing; Fold says on-device for emails (D, 2024 blog) | Card transactions (not observed) | **Unknown:** how much parsing is local in this version |
| Recurring suggestions | Transaction history (O) | Server detection (B: no local detector) | Suggestion cards with ADD / IGNORE (O) | **Unknown:** detection rule |
| Freshness UI | Refresh job records from the server (B: pull-status and window enums) | — | Pill, panel, schedule, history strip (O) | Next-refresh time is a one-time local job set from a server timestamp (B) |
| Bill pay | Bharat Connect inside a web view (O, D) | — | Biller search and payment (O) | — |
| MCP | Remote server with phone + OTP sign-in (D) | Read and some write tools (D) | Toggle in Profile (O) | Plus yearly plans only (D) |

### BuyHatke Spend Lens

| Feature | Data source | Processing | User-visible result | Refresh / failure |
|---|---|---|---|---|
| Store spend | Your signed-in session at each store, held in an in-app web view (B) | Server-directed request-and-parse loop; results sent to BuyHatke; aggregation on the server (B) | Totals, shares, charts, top spends (O) | Manual re-sync icon; last sync shown per account (O); foreground service with recovery (B). **Unknown:** whether store cookies are uploaded; treatment of cancellations and refunds; why a sub-service can exceed the store total |
| Passive capture | Orders placed in the in-app browser (B) | Injected script (B) | Same totals (H) | — |

### Wealthfolio (source at the matching tag)

| Feature | Data source | Processing | User-visible result | Refresh / failure |
|---|---|---|---|---|
| Holdings and cash | Activities you enter or import (O, source) | Deterministic pipeline: normalise → project lots and cash → value → aggregate → measure (`docs/architecture/portfolio-engine.md`) | Holdings, totals (O) | Recomputed locally after changes |
| Prices | Yahoo by default; optional keyed providers; AMFI NAV file; manual quotes (`crates/core/src/quotes/constants.rs`, `provider/amfi/mod.rs`) | Preferred provider, then priority order, with fallback | Valuations | Mobile: on start, on resume after 5 minutes, pull-to-refresh. Missing quote → carried forward and flagged after 7 days; Data Health warns at 48 h and 72 h |
| Returns | Daily valuations and external flows | TWR chain; XIRR by bisection (`measure.rs`) | Performance tiles | Any unknown flow or invalid day → "unavailable" plus a quality note (O for the unavailable state) |
| Spending | Activities in accounts marked as spending accounts; category rules; budgets (O for settings) | `crates/spending` | Dashboard and Insights spending views (O, empty) | Local |
| Sync and backup | Local SQLite file; optional paid end-to-end-encrypted sync (source) | — | Backup & export page (O) | Works offline; Connect optional |

---

## 3. Source links

| Topic | Source |
|---|---|
| Fold AA partners, FIU status, supported accounts | fold.money/faq · help.fold.money "How are you connecting to my bank account…" |
| Fold refresh cadence and limits | help.fold.money "How frequently is my bank data refreshed" · "What are Ad-hoc refreshes" |
| Fold bank issues | help.fold.money "Known Issues (Banks)" |
| Fold delink and delete | help.fold.money "How do I delink a bank account" · "Can I delete all my data" |
| Fold card tracking through Gmail | help.fold.money "How does Fold track my credit card transactions" · fold.money/blog/what-we-have-been-up-to |
| Fold MCP | fold.money/mcp |
| Fold privacy posture | fold.money/blog/privacy-by-design · docs.fold.money/privacy-policy (body not retrievable in this session) |
| Spend Lens descriptions | Play Store and Chrome Web Store listings for BuyHatke |
| Who may be an FIU | RBI NBFC-AA Directions 2025 (rbi.org.in, Master Directions id 12936) · sahamati.org.in/faq |
| Self-use consent on AA apps | Sahamati fair-use template CT019 |
| Wealthfolio | github.com/wealthfolio/wealthfolio at tag `v3.12.0` · wealthfolio.app/docs (describes 3.13) |
| Binary evidence | `06-reverse-engineering-notes.md` |

## 4. Open questions

1. Fold's actual AA consent terms (history window, expiry, fetch frequency) and whether an expired consent is what stopped this account's data. Answerable by reading the consent screen during a re-consent, which needs your approval.
2. Fold's spending-summary scope (transfers, investments, refunds). Needs current-month data.
3. Fold's tagging and recurring-detection rules. Server-side; not knowable from the app.
4. Whether Fold's "last refresh was successful" banner refers to the last attempt or the last success.
5. Spend Lens: definition of "spend", refund handling, and where store sessions are kept.
6. Whether any Account Aggregator app lets a person export their own data as a file.
7. Wealthfolio: behaviour with real Indian holdings (AMFI lookups, NSE symbols) was read in source but not exercised on device.
