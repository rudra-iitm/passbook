# 04 · UI / UX atlas

Mainly Fold (v1.11.80, "Black" theme as found on the device), with shorter notes on Spend Lens and Wealthfolio. **All names, numbers and merchants in wireframes are fictional.** Screen is 1080 × 2424 px at 420 dpi, so 1 dp ≈ 2.6 px; measurements below are converted to dp and rounded.

---

## 1. Fold: system-level observations

| Topic | Observation | Principle you can reuse |
|---|---|---|
| Canvas | Pure black page; cards are a slightly lighter near-black with a 1 px hairline border and large corner radius (about 20 dp). No shadows | Separate surfaces by one step of luminance plus a hairline, not by shadow. It keeps dense financial screens calm |
| Card rhythm | Side margin 16 dp; gap between cards about 24 dp; inner padding 16 dp. Cards span the full width | One column of full-width cards; let vertical rhythm, not grids, organise the page |
| Type | One geometric sans family throughout **[Bin: GT Walsheim, with a rounded face for numerals in places]**. Three working sizes: hero amounts (about 40 sp, bold), card titles and amounts (about 22–26 sp), labels (about 13 sp). Labels above values are small caps in a muted grey with letter-spacing ("THIS MONTH", "FROM", "ON", "VALUE") | Small-caps grey label + large white value is the only "field" pattern. It removes the need for table headers |
| Amounts | Rupee sign is a small superscript left of the digits; Indian digit grouping; paise shown smaller and greyer than rupees (or dropped in summaries); sign is a separate thin grey glyph, not part of the number | Shrink currency symbol and decimals so the integer part carries the weight. Draw the minus sign as a quiet prefix; do not colour amounts red |
| Amount alignment | In feed cards the amount is left-aligned on the second line with the tag at the right. In tables (fund list) values sit in a left-aligned middle column and returns in a right column | In a card list, left-align amounts so the eye runs down one edge; right-align only inside true tables |
| Dates | Feed: "Nov 22, ‘25 9:11PM" right-aligned on the card's header line. Detail: "Sat, Nov. 22 ‘25". Month header: "November 2025". Chart ends: "OCT. 14" | Short absolute dates everywhere; relative time only for freshness ("57 minutes ago") |
| Colour | Almost monochrome. Blue is reserved for things you can tap (links, primary buttons, icons that navigate). Green appears only for gains and success; a salmon bar marks a failed refresh. Tags are white-on-black chips, not coloured by category | Spend colour on meaning: one accent for interactivity, green/red only for direction or status. Categories do not need colours |
| Dividers | Inside cards, hairlines split header from body and split a card into cells (FROM │ ON). Between cards, space only | Hairlines inside, whitespace outside |
| Charts | Single-series lines or soft gradient areas, no gridlines, no axis on home widgets; a y-axis with 3–4 abbreviated labels (70K, 1.4L, 2.2L) appears only on the full bank screen. Range selector is a row of plain text chips with the active one in a filled pill | Home charts are shape-only sparklines; put axes and range pickers on the drill-down screen |
| Icons | One custom outline icon set **[Bin: about 330 named icons]**; bottom bar is icon-only | — |
| Navigation shell | A floating pill-shaped bottom bar with four icons; the active one sits in a lighter capsule. A second floating pill above it carries data-freshness status and hides on scroll. Top tabs on Home are plain text, active one in a capsule | Float the bar over content so cards scroll under it; give data freshness a permanent, tappable home in the shell |
| Sheets | Editors and pickers open as near-full-height sheets with ✕ at top-left and ✓ at top-right; explainers open as bottom sheets | ✕ / ✓ at the top keeps save and cancel away from the content and from accidental taps |
| Empty states | Illustration, one sentence, one blue action; often a second line that links to a short explainer video | An empty state should teach the feature and offer exactly one next step |
| First-use explainers | Split, Refund center and widget editing show a one-time explainer before the tool | — |
| Ads and upsell (Lite) | A rotating one-line upsell strip under the header and partner cards between widgets, each with "Hide this Ad" | Not something to copy for a personal app |

### Back navigation, scroll retention, filter persistence

| Behaviour | Observed |
|---|---|
| System Back from a sheet | Closes the sheet. A sheet with a nested picker needs one Back per layer |
| System Back at a tab root | Leaves the app (no "press again to exit") |
| Scroll position | Kept per bottom-bar tab, including after visiting other tabs; tapping the active tab icon again scrolls to top |
| Header on scroll | The large title collapses; search and filter stay pinned; the month header is sticky and updates with its count |
| Search query | Survives opening a result and returning; cleared only with "Clear" |
| Result set in detail | Carried as a pager ("1 of 6", ‹ ›) |
| Net-worth card collapsed state | Persists across launches |
| Filter sheet | Closing with the sheet handle discards changes; "CHOOSE FILTERS" applies |

### States that occurred naturally

| State | How Fold shows it |
|---|---|
| Stale | Refresh pill and panel: "Last refresh 1 year ago", per-bank ages. The home bank widget itself shows no staleness cue |
| Error | Updates feed entry "refresh failed"; salmon bar in the refresh-history strip; star rating for bank reliability |
| Empty | Groups, Refund Groups, Cards, Insurance, Family, Contacts; search with no hits offers four scoped retries |
| Hidden-when-empty | Spending summary and Cash flow widgets vanish instead of showing zero |
| Permission missing | Balance alerts and Notifications screens show a banner "You have disallowed Fold from sending notifications" with a single allow link |
| Loading | Not captured (screens were already loaded when dumped) |

---

## 2. Fold wireframes

### 2.1 Home (above the fold)

```
┌──────────────────────────────────────────────┐
│   (Home)   Insurance   Family   Cards        │  text tabs; active in capsule
│                                              │
│  (◍) Asha                          🔔   ✎    │  avatar · name · blue subtitle link
│      2 unread updates ⟶                      │
│ ┌──────────────────────────────────────────┐ │
│ │ Your savings on Plus            Upgrade  │ │  one-line upsell strip
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ ASHA                         ₹4,20,000   │ │  monogram left, hero number right
│ │ Asha Rao                     Net worth   │ │  grey caption under each
│ │        ___________/‾‾‾‾‾‾                │ │  line chart, no axes
│ │ ───────────  Last 180 days  ───────────  │ │  period label centred on a hairline
│ │ +₹12,000   +₹90,000  │ ₹1,10,000  ₹3,10… │ │  4 stats, horizontally scrollable
│ │ THIS MONTH THIS YEAR │ BALANCE    INVEST…│ │  small-caps labels
│ │                   ︿                      │ │  collapse handle
│ └──────────────────────────────────────────┘ │
│        ( •  ⧗ )                              │  floating freshness pill
│      (  ◐     ₹     ↗     ▦  )               │  floating bottom bar, icons only
└──────────────────────────────────────────────┘
```

- **Above the fold:** identity, one upsell line, net worth with its trend and four supporting numbers. No transactions.
- **Emphasis:** the net-worth figure (largest text on screen, right-aligned so it is under the thumb's reading path), then the chart.
- **Row vs detail:** the card shows totals only; components, range switching and exclusions live on the net-worth screen one tap away.
- **Detail worth copying:** the two change stats and the two level stats are separated by a vertical hairline, so "how it moved" and "what it is made of" read as two groups. The period label is drawn on the chart's baseline rule, so the chart never lacks a stated period.

### 2.2 Home (scrolled): bank, bills, investments

```
│ ┌──────────────────────────────────────────┐ │
│ │ (logo) NORTHERN BANK                     │ │
│ │        ***1234                           │ │
│ │ Current Balance                      👁  │ │  label left, hide toggle right
│ │ ──────────────────────────────────────── │ │
│ │ ₹1,10,000.50                             │ │  paise smaller and grey
│ │ ▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓▓ │ │  gradient area chart, edge to edge
│ │ OCT. 14                         NOV. 13  │ │  only the two end dates
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ ▤ Bills                              ••• │ │  widget header: icon, title, menu
│ │ Nov  │ Your upcoming dues will appear…   │ │  month block │ empty-state sentence
│ │ 2026 │                                   │ │
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ ↗ Investments                        ••• │ │
│ │ MUTUAL FUNDS                             │ │
│ │ ₹3,10,000.00                             │ │
│ │ Top Funds            Value        Rtn.   │ │  3-column table, no rules
│ │ Index Fund A         ₹1,20,000    6.2%   │ │
│ │ Flexi Cap Fund B     ₹90,000      5.1%   │ │
│ └──────────────────────────────────────────┘ │
```

- Every widget uses the same header: 16 dp icon, title, "•••" menu that opens that widget's own settings.
- The bank chart bleeds to the card edges, which makes the card read as "an account" at a glance.
- Weakness to avoid: the label says "Current Balance" although the value was a year old. Put the as-of date on the card.

### 2.3 Accounts (Profile → Bank Accounts → account)

```
┌──────────────────────────────────────────────┐
│ ‹ Back                                    ⤴  │
│             ( Northern Bank )                │  bank name in a pill
│ ┌──────────────────────────────────────────┐ │
│ │ 👣 Track                     Actively  › │ │  settings rows: icon · label · value · ›
│ │ ▦ Track from            The beginning  › │ │
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ 🔔 Balance alerts                 Off  › │ │
│ └──────────────────────────────────────────┘ │
│ Account Details                              │
│ ACCOUNT NUMBER                               │
│ ⊕ ADD ACCOUNT NUMBER                         │
│ HOLDER’S NAME                                │
│ A. RAO                                    ⧉  │  copy icon on every value
│ IFSC CODE                                    │
│ NRTH0000123                               ⧉  │
│  …                                           │
│ ┌──────────────────────────────────────────┐ │
│ │ Hidden                              ( o) │ │  switch + sentence explaining why disabled
│ └──────────────────────────────────────────┘ │
│        ↻ Re-establish connection             │  blue text action + grey explanation
│   Give a fresh data fetch consent…           │
│          Disconnect this account             │  last item, plain text, no red button
└──────────────────────────────────────────────┘
```

- Order of the screen is by frequency and risk: tracking options, alerts, read-only details, then recovery, then the destructive action at the very bottom.
- Each recovery or destructive action carries one sentence saying what it does.
- The Bank Accounts list above this screen puts a one-line health status under each bank ("BANK IS WORKING FINE") in small caps.

### 2.4 Transaction feed

```
┌──────────────────────────────────────────────┐
│ Transactions                        ✎   ⊞    │  large title; bulk-select; add
│ ┌────────────────────────────────┐  (≡)      │  search field + filter button
│ │ 🔍 Search transactions         │           │
│ └────────────────────────────────┘           │
│ All    Groups    Refund Groups               │  underline tabs
│ ──                                           │
│ November 2025                 68 transactions│  sticky month header with count
│ ──────────────────────────────────────────── │
│ ┌──────────────────────────────────────────┐ │
│ │ Paid to?                Nov 22, ‘25 9:11PM│ │  line 1: payee (grey if unknown) · timestamp
│ │ ──────────────────────────────────────── │ │
│ │ – ₹105                        ( 🔍 TAG ) │ │  line 2: sign, amount · tag action
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ Corner Mart             Nov 21, ‘25 1:04PM│ │  known merchant: white text
│ │ ──────────────────────────────────────── │ │
│ │ – ₹374                      ( SHOPPING ) │ │  tagged: chip replaces the button
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ Received from?          Nov 20, ‘25 6:27PM│ │
│ │ + ₹80                       ( EARNINGS ) │ │  incoming: plus glyph, same white amount
│ └──────────────────────────────────────────┘ │
```

- **Each transaction is a two-line card**, not a table row. Line 1 answers who and when in small text; line 2 answers how much and what for in large text. About 2.5 cards fit per screen height below the header, so density is low by design.
- **Missing data is phrased as a question in the place where the answer will go** ("Paid to?", "Received from?", a TAG button where the chip will be). The gaps double as the to-do list.
- **In the row:** payee, timestamp, signed amount, tag. **Moved to detail:** account, narration, notes, receipt, refund links, group, month assignment.
- The account is not shown on the card, which works with one account and would be ambiguous with several.
- Incoming and outgoing differ only by a small + or – glyph; the amounts are the same colour. Scanning for income is therefore slow; the filter (Incoming / Outgoing) is the intended route.
- Raw UPI handles appear as payee text when no merchant matches; they look like data but are not readable names.

### 2.5 Transaction detail

```
┌──────────────────────────────────────────────┐
│ ‹        1 of 6              ⧈    ‹    ›     │  back · position · split · prev / next
│ ┌──────────────────────────────────────────┐ │
│ │                                     🔖   │ │  bookmark tab on the card corner
│ │               – ₹366                     │ │  hero amount, centred
│ │             ( ◌ SHOPPING )               │ │  tag chip directly under amount
│ │ ───────────────────┬──────────────────── │ │
│ │ FROM               │ ON                  │ │  two cells split by a hairline
│ │ (logo) ***1234     │ Sat, Oct. 04 ‘25    │ │
│ │ ───────────────────┴──────────────────── │ │
│ │ PAID TO                                › │ │
│ │ ✎ Corner Mart                            │ │  pencil = editable; chevron = merchant page
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ ▦ Account in                Oct 2025   › │ │  action rows: icon · label · current value
│ │ ↺ Refund center           No refunds   › │ │
│ │ ⊞ Add transaction to group               │ │
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ 🔬 More Details                        › │ │  raw bank data behind one row
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ ▭ NOTES                    ▤ ADD RECEIPT │ │
│ │ Something about this transaction you…    │ │  placeholder as a prompt
│ └──────────────────────────────────────────┘ │
│ ┌──────────────────────────────────────────┐ │
│ │ ⇅ Exclude from Cash Flow           ( o)  │ │  rare action last, with a sentence
│ └──────────────────────────────────────────┘ │
└──────────────────────────────────────────────┘
```

- **Above the fold:** amount, tag, account, date, payee: the five facts, in one card.
- Cards are grouped by intent: facts → adjustments that change totals → raw evidence → your own annotations → exclusion.
- Each action row shows its current value on the right ("Oct 2025", "No refunds"), so the screen is readable without opening anything.
- "More Details" is a plain key–value list of what the bank sent, each with a copy icon, plus a one-sentence summary at the top. Keeping the raw record one tap away is what makes the interpreted fields trustworthy.
- The pager lets you work through a filtered set without returning to the list.

### 2.6 Insight views

**Net worth screen**

```
│ ‹                                            │
│ (◍) ASHA                                     │
│     Asha Rao                                 │
│ ₹4,20,000.28                                 │  paise small and grey
│ ↑ 13.5%                                      │  green, with arrow
│            ______/‾‾‾‾                       │  white line, no axes
│ (1M)   3M   6M   1Y   All                    │
│ Your net worth is calculated using the       │  one sentence stating the rule
│ instruments below. Tap and hold on any       │
│ instrument to exclude it…                    │
│ ┌ ⊕ Custom entries                   ₹0  › ┐ │  component rows: icon · name · value · ›
│ ┌ ⧖ Mutual Funds               ₹3,10,000 › ┐ │
│ ┌ ₹ Bank Balance   Using 1 account · Edit  ┐ │
│ ┌ ▭ Credit Card Debt             CONNECT   ┐ │  unconnected components stay listed
```

The total is followed immediately by the list that produces it, including components that are not connected yet. That is the clearest "verify this number" pattern in the three products.

**Portfolio and mutual-fund analysis**

```
│ Portfolio                     ₹3,10,000.36   │
│                                 Total value  │
│ ┌ ▣ Fixed Deposits            (TAP TO ADD) ┐ │
│ ┌ ⧖ Mutual Funds                (REFRESH)  ┐ │
│ │ VALUE                                    │ │
│ │ ₹3,10,000.36                  __▁▂▃      │ │  sparkline right of the value
│ │ Invested                     ₹3,00,000   │ │  label left, value right
│ │ Returns                       +₹10,000   │ │
│ │ Absolute returns               (▲ 3.3%)  │ │  green pill
│ │ XIRR                          (▲ 17.1%)  │ │
│ └──────────────────────────────────────────┘ │
│   ( •  ⧖ REFRESHED 57 MINUTES AGO )          │  freshness pill
```

The fund analysis screen compares "Your XIRR" with "Benchmark XIRR — market returns on your exact investments", then lists funds behind or ahead of their benchmark with three numbers each (benchmark, this fund, gap).

**Refresh panel** (the freshness view)

```
│ ﹀                                        ?   │
│ ┌──────────────────────────────────────────┐ │
│ │        Last refresh 1 year ago           │ │  grey
│ │     Next refresh today at 9:09 PM        │ │  white, bolder
│ │ [        ▦ Refresh Schedule            ] │ │
│ └──────────────────────────────────────────┘ │
│ ┌ [          ⧖ REFRESH NOW              ] ┐ │  primary blue
│ │        ● ● ● ● ● ● ● ● ● ● · · · · ·    │ │  dot row under the button
│ ( ⓘ FEW KNOWN ISSUES WITH YOUR BANKS )       │
│ ┌──────────────────────────────────────────┐ │
│ │ (logo) NORTHERN BANK                     │ │
│ │ Balance                      1 year old  │ │
│ │ Transactions        Could be 1 year old  │ │
│ │ [ ⧖ LAST REFRESH WAS SUCCESSFUL! ]       │ │  status banner
│ └──────────────────────────────────────────┘ │
```

Refresh Schedule adds a per-bank strip of thin vertical bars (one per refresh; green for success, salmon for failure, dark for none) with a success percentage: an uptime chart for your own data.

### 2.7 Other distinct layouts

| Layout | Wireframe in words |
|---|---|
| Filter sheet | Title bar; "Transaction type" three-way segmented row; "Tags & Icons" with a centred ⊕ and helper text; "Range" with start and end date tiles joined by a slider and a "Presets" link; "Only show transactions…" list of seven switch rows, each in its own bordered row; footer with RESET (secondary) and CHOOSE FILTERS (primary, wide) |
| Tag sheet | ✕ title ✓; a miniature of the transaction card; the narration in a collapsible line; "Add a note…"; search; "Most used" three chips; then tag families, each a title, a grey example line and a wrap of sub-tag chips |
| Search results | Query in the field with Clear beneath; "Results matching …"; a summary row (period · count on the left, signed total and chevron on the right); month-grouped cards |
| Merchant page | Title = merchant; centred signed total; "From N transactions"; month-grouped cards |
| Bills → Recurring | Large title; two text tabs; animated illustration; headline; blue "Add a recurring transaction"; suggestion cards = transaction card + a footer row with ADD and IGNORE |
| Customize & Reorder | ✕ and a blue Save pill; title; Widget / Tabs segmented control; rows with drag handle, name and switch |
| Profile | ✕ title ⚙; plan badge, handle, name; upsell card; link rows with right-aligned status chips; a 2 × 3 grid of count tiles (icon, big number, label); "Statistics" with two percentage rows |
| Settings | Sheet; upsell card; grouped rows under small headings; destructive items as centred text links near the bottom; version and legal links last under "Nerd stuff" |
| Explainer sheets | Illustration, bold question as title, short answer paragraphs |

---

## 3. Tap counts (Fold)

| Task | Taps from Home |
|---|---|
| See net-worth components | 1 |
| See data age per bank | 1 (pill) |
| See refresh history | 2 |
| Open latest transaction | 2 |
| Tag an untagged transaction | 3–4 (tab, TAG, chip, ✓) |
| See raw bank narration | 3 |
| Find all transactions for a merchant with a total | 2 + typing, or 3 from any of its transactions |
| Move a transaction to next month's cash flow | 4 |
| Bank reconnect control | 4 (avatar, Bank Accounts, bank, scroll) |
| Recurring suggestions | 1 |

---

## 4. Spend Lens: design notes

- One white card with a very large total over a saturated dark header; a thin multi-colour share bar; then rows of logo · percentage · name · amount with dashed separators and right-aligned amounts.
- Light theme, rounded sans **[Bin: Google Sans Flex]**, indigo accent for the chart and the active tab.
- Chart tooltips are a small white pill "amount │ date" attached to a dot.
- Range chips sit in one rounded container with the active chip raised in white.
- Weak points to avoid: rows that look tappable but are not; a selector whose label describes something else; totals with no period; a second bottom bar that replaces the app's own.

## 5. Wealthfolio: design notes

- Dark neutral theme with a faint warm gradient behind the dashboard; cards are low-contrast rounded rectangles (radius about 16 dp) **[Src: default theme "Signature", background `#0f0f10`, foreground `#f4f4f5`]**; Inter for text.
- Mode switches are icon chips that expand to icon + label when active ("Investments", "Net Worth", "Spending"), which fits three or four modes in a narrow header.
- The hero number dims its decimals; under it sits a line of "change │ percent · period" that prints "N/A" rather than a misleading zero.
- Range chips (1D … ALL) plus a calendar icon for custom dates are identical on every chart screen.
- Tiles on Insights use small-caps labels, large values and a grey sub-line that states the basis ("Available cash", "0.00% of portfolio", "Current holdings").
- Data Health uses a dot + count badge, a last-updated time, and issue cards whose detail view has three parts: what is wrong, why it matters for your numbers, and a button to the records involved.
- Labelled bottom bar with five items; "More" opens a sheet.
- Balance-hiding is an eye icon beside the hero number.
