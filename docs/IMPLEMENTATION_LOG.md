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
5. **Design-system debt** (`DESIGN_SYSTEM.md`, "Out of line"): `PbSheet` wrapper for the 31 sheets, navigation transitions on
   `PbMotion`, orb idle frame rate, `animateItem` on Transactions, Assurance glyph on list rows.
6. **Merge pages** proposed in `PRODUCT_AUDIT.md` (Trust; This month; Bills with regular payments) — each a product decision for the
   owner before building.
7. **Measure the categoriser on a real ledger** with `PASSBOOK_EVAL` and add real misses (as invented look-alikes) to the labelled set.

Environment notes for whoever continues: JDK 21 (`/opt/homebrew/opt/openjdk@21`); `local.properties` needs `sdk.dir`; the machine
has 8 GB, so run one Gradle build at a time and stop the daemon before booting an emulator. Sample data:
`adb shell am start -n app.passbook/.MainActivity --ez demo true`.
