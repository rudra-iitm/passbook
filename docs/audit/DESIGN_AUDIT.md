# Design audit — 1 December 2026

About 60 screens and states were walked on the emulator in demo mode (Android 16, 1080×2400), dark and light, at 1× and 1.5× text.
Screenshots were kept in the session scratchpad and are not in the repository. Status of each item is tracked in `STARTUP_TRANSFORMATION.md`.

Seen under heavy emulator load: Passbook froze twice (typing in Search; scrolling Home). No crashes.

## The five things that most make it feel unfinished

1. **The thing that makes the app different is invisible, and the app contradicts itself about it.** Sources and Statements say "None yet"; Profile says "Confirmed by a statement 75%"; Ledger health lists every month as "no statement" while its footnote says "107 of 142 appear in a statement"; the account page says "Confirmed to 31 Oct · 76 of 104" and cannot be tapped. Cause: `FakeData.kt` marks rows `inStatement` but seeds no statement. Fix: seed one balanced statement per demo account; make the account page's Statements row (`AccountScreens.kt:143`) open a statement proof page; give Ledger health the same source as the account page.
2. **Home is a stack of ₹0 heroes on the 1st of a month.** Net cash flow, its three legend figures and "Spent in December" all show a large ₹0, "Nothing spent" appears twice, the range reads "1–1 Dec". Budget and the month breakdown also lead with ₹0. Fix: when this month has no rows, default the period to Last month; fold "December so far" and the cash-flow card into one; never draw a hero-sized 0, use the empty-state sentence.
3. **Labels lead to the wrong place.** Home "Activity" opens Review (`HomeScreen.kt:203`, `MainActivity.kt:326`). Profile "Accounts" opens Net worth. Profile "How a sync works" opens the developer workflow preview with test chips.
4. **Icons are reused until they mean nothing** (`ProfileScreen.kt:157-190`). The chart glyph stands for Investments, Budget and Goals; the document glyph for Statements, Tax year, Activity log and Documents; the person glyph for Owed to you, Payees and App lock; Merchant logos uses a search icon. Fix: add lock, target, receipt, calendar, history and tag glyphs.
5. **Money is written three ways.** Superscript ₹ from `Amount()`; inline ₹ from `Money.plain` in about 60 places; paise on the Cards hero and a bill's matched payments only. Card numbers are masked "··4821", "•• 7716" and "•••• 4821". Fix: every figure through `Amount()`, paise only on the transaction detail, one masking helper.

## Defects by screen

P1 = broken, cut off or misleading. P2 = inconsistent or unpolished. P3 = nice to have.

**Home**
- P1 The pill "▲ ₹43,839 in bank since 2 Sep" sits under the Net worth figure but is the bank-only change.
- P1 3-months view: the chart's axis ends 30 Nov under a title saying "Oct–Dec"; the cumulative line starts above zero.
- P2 "Accounts ₹2,07,223 in all" repeats the In bank tile; Cards shows ₹23,640 twice. Accounts has no chevron, Cards does. The Bills card's date block sits beside text that is not a date.
- P2 At 1.5× text: "On car…" truncates, the period chips overflow, the legend items collide.

**Cards**
- P1 "Due ₹0.00" and "Unbilled ₹0.00" beside ₹23,640.75 outstanding, when no statement has been read: these are unknown, not zero (`CardScreens.kt:121`).
- P2 "Waiting for a statement to be read" is a pill that looks like a button. Rows repeat the card's own name on its own page. "Malabar card" and "Malabar" are both used.

**Transactions**
- P2 The sticky month header is a square band whose right-hand text sits outside the cards' edge. The account badge on avatars is about 8dp and unreadable. Filters use an outlined segmented button where the rest of the app uses filled chips.
- P3 No sign per row of statement agreement.

**Transaction detail**
- P2 "Record" and "Source" say the same thing. "Spent" is a pill where text would do. "Bookmark" is a stray action in the Tags header. Expanding notes shows a double hairline. "Show the text that was read" does not look tappable.

**Add transaction**
- P2 The amount is an ordinary field, not the hero. The validation error appears beside Save, away from the field. Save is not sticky. The account is "Kaveri Bank Savings" here and "Kaveri Bank Account" on Home.

**Review**
- P2 The source email loads late and pushes everything down about 130dp. Reserve its height.

**Search**
- P1 `Finder.search` runs on the main thread on every keystroke (`SearchScreen.kt:50`); the app froze here. Debounce it and move it off the main thread.
- P3 Matching text is not highlighted.

**Bills**
- P1 "₹0 · Nothing due until 31 Dec" while suggestions are due on 1, 5, 7, 12 and 18 Dec.
- P1 After adding a bill the hero says ₹663 due but the only list is "Paid this cycle"; there is no Upcoming section.
- P2 The suggestion said ₹663, the tracked bill shows ₹640. An avatar's colour differs from elsewhere. The Add pill's inset is uneven. Expected amount uses a ₹50 stepper; use a field. The bill paragraph repeats the tiles.

**Budget**
- P1 "Nothing either month" beside "Last month in full: ₹4,094" (`BudgetScreen.kt:83`).
- P2 The limit sheet does not suggest last month's total.

**Investments**
- P1 XIRR shows 83.4% on three months of holding. Hide under a year or say it is too early.
- P1 "Direct Growth₹5,000": text runs into its amount (`InvestmentsScreen.kt:118`).
- P2 Hero label "Purchases read from email" should be "Portfolio value". A second large figure competes with the hero. "Refresh" is a text button where other screens use an icon. Holding rows cannot be tapped.

**Net worth**
- P1 The chart is bank balance over time under a Net worth headline.
- P2 Range chips differ from the account page's.

**Goals**
- P1 The add sheet opens part-way with Save below the fold.
- P2 Account chips are clipped with no sign they scroll. "Add" is text on some screens and a "+" circle on others.

**Profile**
- P2 "Add your name" is the accent-coloured hero. A row with a chevron flips a setting (Merchant logos); use a switch. Scroll position is lost on back. "None read" here, "None yet" on Sources.

**Other**
- P2 Tax year chip truncates; use "FY 2025–26". A tag's "Spent" counts a card payment and a SIP. Email reader repeats its title and shows two accent links. The floating nav bar changes width on each tab; fix its width. Light theme: white cards barely separate from the page, and the bar blends in.

## Tokens

- **Type:** one hero-sized amount per screen. Account badge text at least 10sp. `cardTitle` (15) and `heading` (17) are too close.
- **Numerals:** tabular figures for list totals so columns align; one rupee treatment.
- **Radii:** cards 20, sheets 28, fields 12, badges 8. Nested blocks use the medium radius, not square corners.
- **Spacing:** 8dp between chip rows. Section headers outside cards, consistently.
- **Colour:** keep the per-tab glow. One chart line colour (indigo); teal only for money coming in. Amber for stale is right.
- **Motion and haptics:** reserve height for content that loads late. A light tick when a review item is filed and when a chip is selected.

## Proposal: put "it adds up" at the centre

- **Home, statements read:** under the net worth figure, replace the bank-delta pill with a proof line: a tick in a teal ring, "Adds up to your bank statements · to 31 Oct", tappable. Under it a thin bar per account (covered by a balanced statement vs alerts only) with "107 of 142 confirmed".
- **Statement proof page:** one card per statement set out as a sum — Opening, + In, − Out, = Closing, "matches the PDF" — then "76 rows matched, 0 missing" and the rows, each linking to its transaction. A transaction's detail says "In Kaveri statement, Oct · line 34".
- **Other states:** nothing read → "Not checked yet. Statements arrive at month-end, or add one now"; does not balance → amber "Kaveri Oct is off by ₹1,240 · see the gap"; locked → "1 statement needs its password". Never "0%".
- **First run:** lead with one worked sum on sample numbers and "Every rupee, checked against your bank's own statement", then Connect Gmail. After the first sync, show the proof page for the first statement before Home.

## Keep as it is

The dark ink theme, per-tab tinted glow and Google Sans Flex heroes; the floating pill navigation (targets are 48dp and content clears it); `Amount()` autosizing and spoken descriptions; "spending is never coloured"; the plain copy; skeletons; the source-text reveal; Review's one-tap filing; the bill detail tiles; empty states with an icon and a sentence.

## Not reached

Holding detail (no such screen); any error or retry state (needs a real failure); the first-run welcome; Gmail connected, sync and statement-password flows; a populated Documents list; a saved goal; the correct-balance and add-bill sheets.
