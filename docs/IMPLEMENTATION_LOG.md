# Implementation log — transformation pass, 18 December 2026

Branch `transform/product-pass`, cut from `main` and fast-forwarded to `origin/phase1` (d3aa27b). **Nothing in this pass is
committed or pushed**; every change below is in the working tree, waiting for the owner's go-ahead.

## Done, and how it was checked

| Unit | What changed | Checked by |
|---|---|---|
| Branch audit and integration | `phase1` fast-forwarded; `wip/ledger-start-day` (5 commits) and `wip/bills-review-fixes` (8 + 1 unfinished) applied; `wip/phase1-sips`'s bug fix kept, its unwired SIP model left on the branch. Details in `PRODUCT_AUDIT.md` | Full suite after each step; one failure (`StartFromTest`, the sync default had become a constant) fixed with a test holding the two equal; `FundKindsSipsTest` (3) |
| How sure a payment is | `ui/Evidence.kt`; two read-only queries in `StatementDb`; the transaction page's Record card leads with the Assurance glyph, headline, grade and a tap-to-open "why". "Confirmed" only for a statement that adds up | `EvidenceTest` (7, incl. the regression); on the emulator with sample data (October payment: confirmed, strong, five signals; December payment: unchecked) |
| Categoriser measured | `CategoryAccuracyTest` + `categoriser-eval.tsv` (149 cases); five rule gaps fixed in `Categorise.kt` and `MerchantBrands.kt`; eight golden lines updated | Precision 126/126, coverage 126/130 (was 117/129), restraint 19/19 (was 19/20); two new matcher tests in `MerchantBrandsTest.kt` |
| Gemini client | Deprecated fallback replaced; key refusals told apart from request errors in all three callers; function-call ids echoed; free-tier disclosure strengthened | `GeminiFailureTest` (5); Ask, AI and statement suites |
| Motion | `ui/motion/Ambient.kt`, `Figures.kt`, `StatusGlyph.kt`; `ReducedMotion` observed live; ambient light on every `Screen()` while a sync runs; rolling net worth on Home | `FigurePartsTest` (2); emulator screenshots of Home, the playground and the transaction page |
| Motion Playground | `app/src/debug/.../ui/motion/MotionPlayground.kt` (8 sections); `null` in perf and release; debug-only route | Compiles in debug, perf and release; opened on the emulator; two of its own claims ("shipped on the list rows", "already in the app") were found untrue on review and corrected |
| Docs | `PRODUCT_AUDIT`, `ARCHITECTURE`, `DESIGN_SYSTEM`, `RECONCILIATION_ENGINE`, `AI_ARCHITECTURE`, `MOTION_RESEARCH`, this log; research and audit reports kept in `docs/research/2026-12-18/` | Each file and symbol named in the docs was checked against the tree |

**Full unit suite at the end: 1,750 tests, 0 failures, 2 skipped** (`./gradlew :app:testDebugUnitTest`; the baseline on untouched
`main` was 1,546 / 0 / 2). `compileDebugKotlin`, `compilePerfKotlin` and `compileReleaseKotlin` succeed. A debug APK was built
and run on the `passbook36` emulator (Android 16) in sample-data mode. **Not checked:** a release (minified) APK on a device, the
ambient light during a real sync with real mail, TalkBack on the new rows, and the instrumented/benchmark tests.

**On a Pixel 10 (Android 17), same day.** The debug build was installed beside the owner's own Passbook as `app.passbook.dev`
(`-PbesideOwn`, added for this; the owner's app and data were not touched) and run on sample data. Seen working: Home's net worth;
a bank and a card payment both "Confirmed by the Oct 2026 statement · Strong match", with all five signals on the card one; the
glow coming up in the playground while working (1 of 226 frames over its deadline, median 7 ms, in the slower debug build; it
redraws at most 30 times a second by design); the rolling figure caught mid-roll with only the changed places moving
(₹4,29,850 + 1,240 = ₹4,31,090); and with animations removed, the glow still and 0 frames drawn in 6 s. Found and fixed: the
screen-reader tree read the status twice ("Confirmed by the bank statement" from the ring, then the headline) and spoke "· Why"
beside the row's own "Show why" action; the ring is now silent where words beside it say the same, and the row is heard once.
The file provider's name now follows the app id, so two copies can be installed together. **Still not checked:** a release APK,
a real sync's glow (sample data has no mail), and TalkBack itself (only the accessibility tree was read).

## Skills, agents and tools

Recorded as they were, not as they might have been.

- **Skills available and used:** `superpowers:using-superpowers` (loaded by the session's start hook); `anthropic-skills:chrome-browser`
  (read before using Claude in Chrome for Mobbin). `superpowers:brainstorming` was available and **not** used: it asks the owner
  questions before building, and the brief said to proceed without asking. No other skill fitted a step closely enough to use.
- **Skills installed:** none. Nothing was downloaded or installed, and no install script was run.
- **Agents used:** four general-purpose subagents, all read-only (no file edits, no Gradle), run in parallel early in the pass:
  a UI/design-system/motion audit, a reconciliation/categorisation/AI audit, Gemini API and Nano research from Google's official
  pages, and motion research across the requested sites. Their reports are in `docs/research/2026-12-18/`. All code was written in
  the main session, so no two agents edited the same files.
- **Browsers:** Claude in Chrome, for Mobbin (free tier: only highlight screens past the paywall). The tab was closed afterwards.
  No sign-in or form was used.
- **Not available or not used:** no Figma, Linear or GitHub connectors were authorised; no AGSL or Lottie work; no access to a device
  with Gemini Nano; no Gemini key (none was asked for: experiments with the owner's key would send their data).

## UI and motion pass: reading as designed (18 Dec 2026, evening)

Asked for: work through the whole app's look and motion so it reads as thoughtfully designed rather than generated, keeping the
floating bottom bar as it is. The bar was not touched.

Method: every main screen captured before the pass; each critiqued for the patterns that make an app look assembled from a kit
(decorative washes, identical cards, the same centred number on every page, filled circle shortcuts, pagers and sideways rows that
hide items); research on motion and craft summarised in `docs/research/2026-12-18/motion-craft-2.md`; changes checked screen by
screen in both themes. The decisions are in `DESIGN_SYSTEM.md` ("Second pass") and `MOTION_RESEARCH.md` ("Decisions").

Done:
- **Type**: each style above 18 sp drawn from Google Sans Flex at its own optical size; large figures slightly narrower.
- **Ground**: one quiet light in the page's tone over the top 460 dp; the pinned month header on Transactions draws the same slice.
- **Heroes**: one left edge on every secondary page; only Home centres its figure. Accounts gained a hero; Cards shows its three
  figures together instead of in a pager with dots.
- **Home**: a ruled toolbar replaces the four circle shortcuts; one ruled strip with a parts bar replaces three stat tiles; the
  month's summary sits on the page as a paragraph.
- **Ask**: the opening is an index of questions, one per line, all visible.
- **Slim bar**: once a page's title (on Home, its net worth) has gone under the top edge, a slim bar shows it; Home's figure fades
  and shrinks as it goes, so the two hand over in one place.
- **Motion**: tab-to-tab fade-through and a lighter deeper-page transition on `PbMotion`; every route has its own transition scope,
  so a payment's logo travels from any list; Transactions' days move into place when a filter changes the list; Cash flow's figure
  rolls when the period changes, and rolling figures now keep the style's tight tracking; the idle Ask orb draws at about 30 fps;
  the Investments "checking" pulse holds still with animations removed.
- **Haptics**: a tick per day while scrubbing a chart; the switch's own on and off ticks.
- **Launch**: the window behind the first frame follows the phone's light or dark setting (it was black in both).

Checked: each screen on the emulator (Android 16, sample data) in dark, and Home in light, after each change; mid-scroll captures for
the hero hand-over; a mid-roll capture for Cash flow. Earlier in the pass the first changes were also checked on the Pixel 10. Full
unit suite: 1,750 tests, 0 failures, 2 skipped (both Roborazzi goldens re-recorded, after checking that only the large figure's
optical size had changed). `ReviewGuardTest`'s undo test failed once in a full run with "connection pool has been closed" and passed
in the next full run and four runs on its own; nothing in this pass touches it, so it is an existing flaky test. Perf and release compile.

At 1.5× text on the emulator: Home's toolbar falls to one action per line, the parts strip to tiles, and Cards' three figures fit.

Not checked: the predictive back gesture by hand; the idle orb's frame rate on a device.

## Phone build features rebuilt (18 Dec 2026, night)

The owner's Pixel runs a build (`app.passbook`, updated 15 Dec) made from code that was never pushed and is now lost. The owner
preferred it, so its features were rebuilt here and the Gemini-style rework kept on top. Nothing was taken from the phone's screen
after it was found to be in use: the APK was copied off the phone, disassembled, and every feature was rebuilt from its strings and
the shape of its code (obfuscated names, intact text). The database is identical (same 51 tables, same Room identity hash); what the
phone build added lives in SharedPreferences, so its keys were kept exactly.

- **Bills tab** in place of Sources: Home · Transactions · Investments · Bills. Sources is now "Gmail and statements", a page opened
  from a Settings group called "Connected accounts" (`SourcesRoute`). The sync's state moved to a line at the foot of Home
  (`SyncLine`); a tap opens the same sync panel.
- **Profile and More.** Profile keeps Accounts, Cards, Budget, Goals, then More and Settings. More (`profile/more`) holds Plan ahead
  (Regular money, Owed, Tax year), Sort it (Categories, Tags, Payees, Routines) and Check it (Ledger health, Statements, Activity
  log, Documents). Investments and Bills have tabs and Ask has the orb, so they are no longer Profile rows.
- **Safe to spend** (`SafeToSpend.kt`): take-home pay (pref `flex.income` in `passbook-budget`, as the phone kept it) or, without
  one, the salary found in the payments; less this month's regular payments, SIPs, what goals still need this month, and day-to-day
  spending so far. Budget shows the card with "How it is worked out"; Home shows one line. The arithmetic is the phone build's
  (`Month(incomeMinor, incomeFound, regularMinor, sipMinor, goalsMinor, dayToDayMinor, daysLeft)`).
- **Plan ahead** on Budget: with no limit set, "Start from your last three months" offers each category's usual month, rounded up,
  as limits in one tap.
- **Goals paid for by funds, SIPs and accounts** (`GoalMoney.kt`): a goal names funds and shares (by `HoldingKey`), SIPs (by
  scheme), a bank balance shared with goals due earlier (or none: `NO_BANK`), and money kept elsewhere. Stored as the phone did: the
  old five tab-separated fields, then two comma lists of URL-encoded keys only when there are any, so old goals read unchanged. Each
  goal says Reached, On course, Behind, No plan, Late or "needs a look" (a stopped SIP, a fund gone from the statement).
- **Payees learned from the owner's filing** (`Categoriser.learned`, source `"learned"`, "Like other payees you filed"): two or more
  payees the owner filed whose names share a telling first word, all in one category, file a new one alike.
- **Smaller**: "N payments to sort" on Home; the crash notice once after a crash (`crashed.mark` in files, as the phone build);
  pages found by search ("Backup", "Tax"); 15 category glyphs and the phone's category marks; wording for logos, restore and
  sign-in failures.

Not rebuilt: **Upstox live prices** (a token kept encrypted, quotes from `api.upstox.com/v3/market-quote/ltp` every 15 minutes in
market hours). It sends the owner's holdings to a third party with the owner's own token, and could not be checked here without
one, so it is left for its own change rather than shipped untested.

Checked: compile of every change; new pure tests in `PhoneBuildFeaturesTest` (goal funding order, course states, SIP stopping,
safe-to-spend arithmetic and words, learned categories, page search, Profile and More, the bar); `TabNavTest` and `PlacesTest`
rewritten for the Bills tab and the More page. On the emulator (Android 16, sample data, the `app.passbook.dev` copy): Home with
the safe-to-spend line and "13 payments to sort"; the Bills tab; More; Budget with Safe to spend (₹59,393, ₹4,242 a day for 14
days) and the three-month plan; Settings with Connected accounts; the goal sheet with the sample funds, SIPs, accounts and money
kept elsewhere. No crash in the log. Perf and release compile.

Fixed on the way: the aurora's frame loop used plain frames, so a page never went idle and 21 screen tests timed out; it now uses
the infinite-animation frame clock, which tests and the idle checks know to skip. The orb's deepest stop on dark fell to 2.99:1
against the bar after the new ground colour; its lightness went from 0.56 to 0.575. Goldens re-recorded (ground colour only).

Then on the Pixel 10 (the `app.passbook.dev` copy, sample data): the same screens, the safe-to-spend line opening Budget, and "How
it is worked out" (₹1,05,000 − ₹19,838 − ₹8,000 − ₹17,769 = ₹59,393). Full unit suite after the fixes: 1,767 tests, 0 failures,
2 skipped. The owner's own `app.passbook` was not touched (still its 15 Dec install). Not checked: the sync line, which sample data
hides because it never syncs; it shows on real data only.

## Screen-by-screen pass on the Pixel (18 Dec 2026, late)

Every page of the dev copy was opened on the Pixel 10 with sample data and read as a person would. What was wrong, and what changed:

- **Net worth** said "Today is the first day on record" above a chart running from 1 Oct, and called that chart "one point a day,
  as this page showed it". With nothing recorded before today the filled-in days (bank balances and statements, no card debt) now
  carry their own note, and the line under the figure says daily records start today (`NetWorthLog.FIRST_DAY`).
- **Bills** offered the Groww SIP as a bill to add. Money put into investments on a rhythm is no longer suggested
  (`Detector`), as Regular money already left it out of spending. The "No bills set up yet" card is left out when the card above
  already asks for the suggestions to be added.
- **A card's page** drew two bars for two statements, which read as a pause sign. Two statements are now compared in words ("The
  statement before asked for ₹42,292, ₹6,497 more than this one"); bars are drawn from three up.
- **Statements** had a card titled Statements on the page titled Statements; it now leads with "6 of 6 read" and "All of them add up".
- **Categories** said "Built in" on every one of twenty rows; only the owner's own are marked now.
- **Profile** had a gear in the header and a Settings row below it; the row stays. **Documents**, empty, had a header "+" and the
  page's own add button; the header holds nothing until there is a list.
- **Gmail and statements**: "none in sample data" was cut off in its third of the width; it reads "sample data".

Checked: each change on the Pixel or, once the phone was in use, on the emulator; tests for each (`NetWorthLogTest`,
`DetectorTest`, `CardStatementLayoutTest`, `CategoryWordsTest`). While driving the Pixel, a message notification and then another
app came to the front; those captures were deleted, and the phone was not used after that. Full suite: 1,770 tests, 1 failure, 2 skipped. The failure was
`ReviewGuardTest`'s undo test with "connection pool has been closed", the known flaky one; it passed in two runs on its own.
Perf and release compile.

## The scrolled header (18 Dec 2026, late)

The owner did not like the band that appeared at the top once a page scrolled (Home's showed "Net worth ₹4,29,809"). It painted
the page's tone itself, while the aurora is drawn behind the whole page, so the two never matched and the band had a hard edge.
Replaced by a fade: the top of the list dissolves into the page's light (`veil` in `Scaffold.kt`), the back circle and the
page's name float on it, and Home shows nothing there. Checked scrolled on the emulator (Home, Budget, Settings, Bills).

## Flow and wiring pass (18 Dec 2026, night)

A read-only audit of every route, link and callback in `MainActivity.kt`, then each flow walked on the emulator by its labels
(sort payments, add a transaction, search, Bills, Home's links).

- **Back always leads somewhere.** A page the app was opened straight onto had nothing under it, so its Back did nothing (and
  the workflow preview's Back opened Sources, which went back to the preview, for ever). `back()` goes Home in its place.
- **Links to tabs.** Any route that is a tab now opens as a link to a tab does (`go` → `TabNav.jump`), so Search's
  Investments and Bills results no longer pile a tab's page over itself; Gmail and statements' Transactions tile keeps the pages
  under it. `TabNav.jump` lost its unused part argument, which would have opened a route no tab registers.
- **Right place.** Settings' Email reader row opens the reader, as Search and Ask do. Home's "gaps in coverage" opens Gmail and
  statements at its coverage list (`SourcesRoute.at("coverage")`), not at its top. Tag pages no longer decode their name twice
  (a tag with "%" in it was mangled).
- **Words left from the old layout**: "added under Sources", "Connect Gmail in Settings, under Gmail and statements", "the gear
  on Profile", "Profile > Backup".
- **Sort payments**: the page Home calls "N payments to sort" was titled "Review"; it is "Sort payments" now, and each category
  chip carries its own mark in its own colour, as the phone build's categories did.
- **Home's Bills card** drew this month and year as a date block beside "nothing due"; a plain mark now, and the suggestions read
  "4 regular payments look like bills".
- **The phone's own Back** on a page reached straight from a notification or shortcut closed the app; it goes Home now, as
  the page's back arrow does (a `BackHandler` in `MainActivity`, only while such a page has nothing under it).

Checked on the Pixel (dev copy only): the scroll fade on Home and Budget, Budget's floating back row, Sort payments' marks, Home's
Bills card, and Back then Back again from a page opened straight (Home, then out of the app).

Checked: each change on the emulator; full suite 1,770 tests, the one failure the known flaky `ReviewGuardTest` undo test,
which passed on its own. Perf and release compile.

## Tried and taken back (19 Dec 2026)

A shorter top fade, a "halo" ring and then a Material 3 Expressive picture (Google's morphing shapes and wavy ring in Gemini's
colours) for the sync and Drive, and a Gemini light sweep across working words. The owner found all of it bad and asked for
everything changed that day to go back; it was taken out and the coin row, the words and the fade are exactly as before (the
picture restored from the last commit). The owner will send a reference for the sync and Drive animation to build to.
Kept: the phone's own Back from a page opened straight goes Home (a fix, not a look).

## Continuation: what to do next, in order

1. **Review and commit this pass** (owner's go-ahead needed). Suggested split: (a) branch integration, (b) evidence on the
   transaction page, (c) categoriser measurement and fixes, (d) Gemini client, (e) motion components, playground and integration,
   (f) docs.
2. **Stored "why" record per match and pair** (`RECONCILIATION_ENGINE.md`, G2/G3): new table written by `Ingest.rebuild`, migration
   with a test, `RULES` bump; then `TxnCard.kt`'s `Transfers.counterparts` reads it instead of re-pairing; then an undo for a wrong
   match.
3. **AI provenance**: model, prompt version, token counts from `usageMetadata`, latency, per reading; prompt strings versioned.
4. **Live-verify, then ship** thinking levels and a JSON schema for extraction (`AI_ARCHITECTURE.md`, "Not done") using a test key on
   a billed project.
5. **Design-system debt** (`DESIGN_SYSTEM.md`, "Out of line"): `PbSheet` wrapper for the 31 sheets, literal `dp` values, an
   elevation token, Assurance glyph on list rows.
6. **Merge pages** proposed in `PRODUCT_AUDIT.md` (Trust; This month; Bills with regular payments) — each a product decision for the
   owner before building.
7. **Measure the categoriser on a real ledger** with `PASSBOOK_EVAL` and add real misses (as invented look-alikes) to the labelled set.

Environment notes for whoever continues: JDK 21 (`/opt/homebrew/opt/openjdk@21`); `local.properties` needs `sdk.dir`; the machine
has 8 GB, so run one Gradle build at a time and stop the daemon before booting an emulator. Sample data:
`adb shell am start -n app.passbook/.MainActivity --ez demo true`.

### Shape morphing from the owner's references: tried and removed (19 Dec 2026)

The owner pointed to three references (promptmotion "shape morphing through UI states", Wabi's "Connect Gmail" icon orbit,
React Bits' Folder) and asked for the shape-morphing idea in the Gmail sync, Drive upload and connect moments. Two attempts were
built and checked on the emulator, and the owner rejected both. Both were removed completely:

- A black "island" above the bar that merged the sync pill and the toasts into one morphing shape; the main button shrinking
  into a spinner circle; two tiles orbiting each other for Gmail and Drive connect. Rejected as a whole.
- A morphing shape in place of the action button on the Gmail page and the Drive backup card (button, then spinner circle,
  then a pill naming the stage with a percentage and bar, then "Synced", then back to the button). Rejected as the wrong idea.

The Gmail page, the Drive card, the sync pill, the toasts and the main button are again as they were before 19 Dec. Next step:
the owner to say, or show with a screenshot, where the morph belongs.

### The sync as one morphing shape (19 Dec 2026)

The owner pointed at the top of the Gmail page (the row of coins round the Gmail mark, the large "Syncing", the caption and the
four-part line) and asked for the whole component to be replaced by the shape-morphing idea. A playable mock was shown first and
approved. Built in `ui/SyncMorph.kt`:

- At rest: a card with the Gmail mark, the state ("Up to date", "Needs you", ...), when mail was checked, the banks read, and the
  action ("Sync now", "Approve Gmail access", ...).
- A run starts: the card shrinks into a circle with a turning ring while Google is asked (held at least 1.1 s, `SYNC_SPIN_MS`).
- Fetching: the circle widens into a slim pill, "Fetching · 7 of 12 new emails", the banks dropping in one at a time.
- Reading, statements, ledger: the pill grows into a card naming the part, what is being done, a bar of how far, and the parts.
- The end: the card shrinks into "Synced · 5 new" with a tick (held 1.4 s, `SYNC_DONE_MS`), then opens back into the resting card.

Size and corners move on one spring with a little overshoot; content swaps with a short blur. With animations removed each state
replaces the last. The same component replaces the coin row in the sync panel. `syncShapeOf` picks the state and is covered by
`SyncMorphTest`. Checked on the emulator, state by state, on sample data with a pretend run.

Second pass on the owner's notes (page jumps, resting card plain, progress card repeats, motion):
- The shape morphs inside a space of one height (`SYNC_HERO_MIN`, 176dp at the least), so the tiles below no longer move.
- The resting card is tighter: a 48dp Gmail tile carrying the state as a badge (a tick when up to date, the amber mark when
  something needs the owner), the banks' logos as circles with their names beside them ("Kaveri, Sahyadri +1"), and the button.
- A counted part shows the count alone, large ("7 / 12 emails"), under the part's name, instead of words repeating that name.
- One crisper spring (damping 0.8, stiffness 520) for size and corners, a shorter content swap and a lighter blur.

Third pass: the owner said the fixed-height area was not wanted, and that the components did not match the page's ambient light.
A mock was shown and approved, then built:
- No fixed area: the shape grows and shrinks on its spring and the page under it follows the same size, gliding rather than
  jumping (`SYNC_HERO_MIN` removed).
- (Superseded the same night: the owner found the see-through glass worse. `toneGlass` is now an opaque surface tinted 22% toward the page tone, with a hairline edge.)
- Glass tinted by the page's light (`Modifier.toneGlass`): the tone at the top fading toward the page at the foot, a faint rim of
  the tone, and a line of light along the top edge. The figures under the shape use it too (`Tiles(tone = ...)`, on the Gmail page
  only); quieter words take on a little of the tone (`glassInk`).
- Larger, as a hero: the state in 38sp at rest with a full-width button, a 128dp circle, a 92dp fetching pill, a counted part in
  60sp figures, a teal-to-green bar, and "Synced" with what the run brought ("5 new transactions", "Nothing new").

## Cleanup pass from the owner's walk through the app (19 Dec 2026)

The owner went through the app on the Pixel and listed what users should not see. Done:
- **One Gemini rule, no switches.** With a Gemini key saved, Gemini reads alert emails and statements and answers Ask questions
  with the records needed (what was "full context"); without one, everything runs on the phone (rules, then on-device Gemini).
  `GeminiConsent.sendStatements` and `AskSettings.cloud`/`fullContext` now follow the key, refreshed when it is saved or removed.
  Removed: "Use Gemini cloud for questions", "Full context" and its consent dialog, the debug "Scripted model" row, Ask's gear and
  its "How questions are read" sheet, the "Read and worked out on this phone" line, the "Full context · Gemini" header label,
  "Send statements to Gemini cloud" and the "Send your bank emails to Google?" dialog.
- **Email reader is now "Gemini"** (Settings → Connected accounts): one card with the key field, or "Read all emails again" and
  "Remove key". One line under the field says what a free-tier key means. The on-device model's card shows only without a key.
  The reader row is gone from the Gmail page.
- **Removed from Settings:** What leaves this phone (and the `Privacy` lists behind it), Merchant logos (logos are always on now),
  Coverage report, Send feedback. Groups are Look, Security and alerts, Connected accounts, Your data, About.
- **Removed from More:** Activity log (the page; errors are still noted internally) and Ledger health. What Ledger health found is
  kept: the page is now "Things to check", reached from a Home card that shows only when a balance does not add up or a payment
  may be counted twice. Its "How the figures are made" section is gone.
- **Gmail page on sample data:** no "Where it comes from" card, no settings, no notes about what sample data hides. The privacy
  footer under "Where it comes from" is gone.
- **Statements page:** grouped by account under the bank's logo, one line per statement by month ("November 2026 · 38
  transactions", with dates only when it is not a whole month). "Add a statement PDF" is folded to one row. "Share this statement's
  layout" is removed.
- Wording elsewhere that promised nothing leaves the phone was corrected. `docs/launch/PRIVACY_POLICY.md` was brought in line.
- Tests for removed features were deleted (Privacy, GmailInUse, CoverageReport, AskReading, SampleConsent) or adjusted.

## One shared light, after Gemini's wash (19 Dec 2026)

The owner asked for the page light to change colour visibly and flow, one component on every page instead of a tone per page, and
pointed at a screen recording of Gemini (frames read at 0.5 s steps). In it the whole top of the screen is one wash, brightest at
the top edge and gone a little past the middle, that turns blue, teal, green, yellow, orange, magenta, violet and back in about
eight seconds, each new colour sweeping in from one side.
- `ui/motion/Ambient.kt`: `drawAurora` now draws that wash. A horizontal gradient whose colour lags across the width (the lag
  rocks side to side, so colours come in from the left on one turn and the right on another), four soft patches inside it, every
  other one darker, faded top to bottom with a `DstIn` mask in its own layer. Seven colours at 1.6 s each (`SECONDS_PER_HUE`),
  eased at each step. Owner asked for more colours mid-change: the list went from Gemini's four to seven.
- One clock for every page (`AmbientTime`): the light carries on across a page change instead of starting again. Working (a sync, a
  question being answered) makes it brighter and reach two thirds of the page.
- The per-page tones are no longer used for the light: `backdrop(c)` and `ambientLight(c, ...)` take no tone. `Ambient.tone(c)` is
  the one tone for things that sat on the old Sources tone (SyncMorph, the Sources tiles). Transactions' pinned month header draws
  the same light behind itself (`drawLightSlice`), so the moving wash runs on under it without a band.
- Checked on the emulator: Home over twelve frames, Transactions with its header pinned, Ask, Settings, light theme.

## The accent follows the light (19 Dec 2026)

The owner asked for the app's colours (the orb, buttons, charts) to change with the light.
- `PbColors.accent` and `accentSoft` are now read through `LiveAccent` (`ui/motion/Ambient.kt`): the wash's colour at the moment,
  made into an accent at a fixed OKLab lightness and chroma (light on ink, deep on paper, and the tonal fills likewise), so text in
  it reads the same on every colour. It moves in steps, 12 per colour (about 7 a second), not per frame, so composables that read
  it are rebuilt only that often; charts read it while drawing and only redraw. Colours are cached per step and theme.
- The designed colours are `accentBase` / `accentSoftBase`. They are used where the accent carries a meaning beside gain and loss
  (the Investments part of net worth and its icons, the "invested" share in Ask), and for Material's colour scheme, which is
  handed to every composable and would rebuild every page if it moved.
- The orb (`rememberOrbPalette`) takes the light's colour, with the colour two steps ahead as its accent, and eases to each step.
- With motion removed, and in tests (no light running), the step is -1 and everything is the designed accent.
- Checked on the emulator: Home over six frames (Sort it and the orb turn orange, blue, teal, yellow, pink with the wash; the
  Investments dot stays), an Ask answer's chart, light theme Home and Settings. Frame timing is not meaningful on the windowless
  emulator (software rendering); to be measured on the Pixel.
- Owner: the text on the button should be white. Solid action buttons (Home's Check and Sort it, Bills' Add, Ask's send, the
  selection tick) now use `accentFill`, the light's colour at OKLab lightness 0.52, with white words (`onAccentFill`); checked on
  green, olive, pink, teal and violet.
- Measured on the Pixel (Home, 10 s, `dumpsys gfxinfo`). Debug build: 13% janky frames with the accent moving, 0.2% with it held
  still; a trace showed each colour step rebuilds four compositions (10 to 15 ms in the debug build); holding only the orb still
  changed nothing. Perf build (not debuggable, R8, as shipped): 0.7% and 0% janky over two runs, 99th percentile 15 ms. The cost is
  the debug build's slower Compose, so nothing was cut. The perf build is what is on the Pixel's dev copy now.
- Owner saw a horizontal line across the middle. It was one pixel row (y 1163 of 2424 on the Pixel) at the wash's full colour: the
  band ended part-way through a pixel row, and the DstIn fade only half-applied to that half-covered row. The band's height is now
  rounded down to whole pixels and the layer and fade run 4 px past it. Scanned every row from 700 to 1700 at three columns on the
  Pixel: the line was in all three before, and no thin bright row after.

## Updating the owner's own app (19 Dec 2026): blocked on the signing key

Asked to install the new build over the real app.passbook. Not done. The installed app (0.1, versionCode 1, installed 14 Dec, last
updated 15 Dec, not debuggable) is signed with the owner's own release key (certificate "Rudra Singh", Bangalore, Karnataka, valid
to 2054, SHA-256 98C175A9…95BE). That key is not on this Mac (searched home, Downloads, Documents, Desktop and the app's session
folders; only ~/.android/debug.keystore, 81EA46BD…, is here). Android installs an update over the data only when it is signed with
the same key, and Gmail access (Identity AuthorizationClient) is tied to the key's SHA-1 registered in Google Cloud. A copy of the
installed APK was kept in ~/Downloads/passbook-installed-2026-12-15/.

### The move itself (19 Dec 2026, later)

- The owner made a new release key in a Terminal tab, typing the password there: `~/Documents/Passbook signing/passbook-release.jks`
  (alias `passbook`, SHA-1 `21:48:C6:87:9A:0F:D7:3E:01:17:DD:26:4A:E3:6B:F1:9C:12:47:77`), with its `keystore.properties` beside it.
  The copy at the project root is git-ignored.
- Their backup's schema fingerprints matched this build's exactly (ledger v10 `5f4d7ed8…`, statements v7 `7826c9b0…`), so the restore
  needed no migration. The old app was uninstalled, the signed release installed, and the backup restored through Backup, Restore from a file.
- **Bug found by the move, and fixed.** The first restore came back with 647 transactions instead of 672 and nothing matched to a statement
  (net worth ₹6,01,237 against ₹6,19,438). The statements' "which reader read these" mark lives in the sync's own settings, which a backup
  does not carry, so a fresh install took every restored statement as unread, sent all 21 back to be read, and with no Gemini key on the
  phone they then stayed out of the ledger. `Swap.run` now sets that mark to the current reader once the restored databases are in place.
  `BeforeRestoreTest.restoredStatementsAreNotSentBackToBeRead` covers it; with the line taken out, that test fails.
- After the fix, a second restore of the same file gave exactly the old app's figures: net worth ₹6,19,438, In bank ₹2,79,341,
  Investments ₹4,09,637, On cards ₹69,540, ₹62,025 spent in 47 payments this month, 672 transactions, HDFC, Axis and Groww, Axis and ICICI cards.
- Still to do by the owner: register the new SHA-1 on the Google Cloud OAuth Android client before reconnecting Gmail; enter the Gemini
  key and PDF passwords again (they are hardware-keyed and never travel in a backup). Only the backup test classes were run after the fix,
  not the whole suite.
- Later the same night: the Android OAuth client for `app.passbook` in the Google Cloud project was changed from the lost key's
  SHA-1 (`9E:02:13:38…`) to the new one, and the owner reconnected Gmail on the phone successfully.

## Overnight polish (19–20 Dec 2026): the Gmail card, cards, readability, first launch

Uncommitted. Worked on the emulator and the `app.passbook.dev` build only; the owner's real app on the Pixel was not touched.

### The Gmail card (SyncCard.kt; SyncMorph.kt removed)

- **Problem.** The card at the top of "Gmail and statements" had a navy tint and border no other card has, and it changed shape
  (card, circle, pill) as a sync went, so the page jumped. Its three figures sat in a separate tinted block below it.
- **Concepts tried** in a debug-only playground (`SyncLab.kt`, opened with `--es open synclab`; `--es concept A|B|C|D`), each run
  through the same 16-second timeline of a real sync's stages:
  A, a progress rail under the header (clear, but the card's height changed); B, a pipeline of four stage icons (a good story, but
  decorative at rest and it says little about how far along a stage is); C, the figures themselves as the progress (honest, merges the
  two cards, but a bar per figure was busy). Chosen: **D, C with A's single rail.**
- **What it is now.** One ordinary `Card` (the same fill, radius and padding as every other card) holding the header, a thin rail and the
  three figures. The header names the stage ("Connecting", "Fetching", "Reading", "Statements", "Updating the ledger") with "n of 4",
  and its line says what is being counted ("Fetched 8 of 12 new emails"). The rail splits into four parts while a run goes; each part
  fills only as far as the sync has really counted. A part whose count is unknown shows a short moving light, never a made-up fill.
  The figure the stage is working on says so underneath ("+8 new", "+10 read", "2 of 3 opened"). When the run ends, the parts join
  into one green line, the title says what was added ("5 new transactions"), a changed figure rolls up to its new value, and the card
  returns to rest. A run that stopped keeps its parts up to the stop, the stopped one amber.
- Text changes slide, numbers roll digit by digit, the mark crossfades and the tick scales in. With reduced motion everything snaps.
  While a run goes, the header is read out as one live region.
- The button at rest is short ("Sync", "Approve", "Unlock", "Connect", "Leave"), so the line beside it no longer wraps; a new
  `SourcesHero.Action.short` carries these, and `label` is unchanged.
- The sync panel (opened from the floating pill) uses the same card and the same rules. Its account blocks no longer shout the bank in capitals.
- The floating pill shows a tick when synced and an amber mark when it needs you, not an hourglass for both. "Synced" now leaves after
  10–15 seconds instead of a minute, so it no longer covers words on Home and Transactions.
- Unused code left behind by the old card was removed from SourcesScreen.kt and SyncPill.kt (coin-row state, the open/close spring, `ArcAndWords`).
  `ProgressArc.kt` stays: `WorkArc` (backups, model download, workflow stages) still draws with it.

### Cards share one style

- `Tiles` lost its tinted variant; every card uses the one `Card` fill.
- A `Card` inside a sheet is now raised one step (`LocalOnSheet`, provided by `PbSheet`), as the sheet's other blocks already were;
  before, a card on a sheet was the sheet's own colour and looked sunk into it.

### Readability

- The (i) buttons were drawn in the faintest grey and disappeared on the tinted pages. Now muted ink, 22dp; in a page header they are white on their disc.
- The rupee sign was 0.55 of the figure's size and read as a speck beside small amounts (every row on Transactions). Now 0.7, raised less.

### First launch

- Before: a three-line headline, a paragraph, a five-line sample statement, the button, two paragraphs of small print and two links.
- Now: "Every rupee, checked.", one sentence, and a sample statement as one sum. Its closing balance runs up from the opening balance as
  money in and out are counted, then the tick arrives (one movement, once; it is simply there with reduced motion; it is read out as the
  finished sentence). Then Connect Gmail, one line ("Read-only. Works best with HDFC Bank, Axis Bank, Canara Bank and Groww.") with the
  rest behind (i), and "Try sample data" and "Add by hand" side by side.
- **Bug fixed.** A new install drew the dashboard's loading skeleton for a moment, then swapped it for the welcome. Home now waits blank
  until it knows whether there is any mail.

### Checked

- Emulator, dark and light: the Gmail page at rest and through a whole pretend sync (connect, fetch, read, statements, ledger, finish),
  the sync panel, the welcome (and with animations off), Home, Transactions, Investments, Bills, Statements and twelve more pages.
- Tests: SyncCardTest (new, 6), SourcesHeroTest, SyncCoinsTest, WelcomeBanksTest (updated for the shorter line), and
  PolishRegressionTest (updated for the shorter "Synced"). The full suite results are recorded below.
- Full suite (`testDebugUnitTest`, `compilePerfKotlin`, `compileReleaseKotlin`): 1,735 tests, 2 skipped, 2 failed. Both failures were the
  building-block screenshots (`ScreenshotTest.buildingBlocksDark/Light`); their only difference was the larger rupee sign. They were
  re-recorded with `-PrecordShots` and now pass (2 of 2). The perf and release sources compiled.
