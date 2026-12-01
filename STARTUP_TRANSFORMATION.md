# Passbook — startup transformation state

Single source of truth for the transformation work. Read this first in a new session; update it after each milestone.
Older history is in `OVERNIGHT-HANDOFF.md`; build and signing steps are in `RELEASE.md`.
The design audit is in `docs/audit/DESIGN_AUDIT.md`; launch drafts are in `docs/launch/`.

Last updated: 1 Dec 2026, after financial round 2.

## Current phase

All work is on `overnight/polish` (nothing pushed, no PR). Security and design batch 1 are merged; the app targets Android 16; two rounds of financial fixes are in.

| Priority | State |
|---|---|
| P0 financial correctness, security, build | Done in code and unit-tested, with the open risks listed below. Not yet run against a real ledger |
| P1 core experience, design system, performance | Design batch 1 done. Startup speed and design batch 2 **next** |
| P2 polish | Not started beyond batch 1 |
| P3 intelligence | Not started. Three designs written down (stable ids, fund buys, refunds) |
| P4 launch | Drafts written; Android 16 target done; the rest waits on the owner (signing key, Google verification, testers) |

## Next actions, in order

1. Startup: measure the shrunk build on a quiet machine (the Keystore read is now off the main thread); consider a baseline profile.
   Design batch 2 is running in a worktree (brief: audit items, first run led by the statement check, haptics, hide Delete in sample data).
2. Design batch 2 (list under Backlog).
3. QA pass on the emulator in demo mode: every tab, light theme, 1.5× text, back, rotation, process death.
4. Align `docs/launch/*` with what shipped (S12 is merged; blocker 1 is done).
5. Final report.

## Environment facts

- The shell has no Java by default: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home` before `./gradlew`.
- Gradle 8.12 was re-fetched with curl and checked against gradle.org's SHA-256 (Java's own download times out).
- Emulator `emulator-5554` (AVD `pixel`, Android 16, 1080×2400); system image reinstalled from Google this session. No phone connected.
- adb: `~/Library/Android/sdk/platform-tools/adb`.
- Demo mode (debug build only): `adb shell am start -n app.passbook/.MainActivity --ez demo true`. The shrunk `perf` build ignores the flag.
- Screens can also be drawn without a device through the Roborazzi tests (`-PrecordShots` re-records).
- Only synthetic data has been used on the emulator, in screenshots and in research. No real ledger has been opened.

## Product thesis

- **User:** salaried Android user, 25–40, several accounts at banks that email every alert (HDFC, ICICI, Axis, Kotak), cards, mutual funds; has left Walnut or Fold over trust or staleness.
- **The one capability nobody else has:** the ledger is reconciled on the phone against the bank's own statement and shown to add up, with every line that does not. Account Aggregator apps show what the bank sends; SMS apps guess.
- **Privacy is the permission, not the product.** It only counts if the user can check it.
- **First-run moment to build towards:** connect Gmail → "HDFC, 31 Oct: ₹X per statement, ₹X per alerts. Matches." plus subscriptions found.
- **Return reasons:** day 7 a short "needs a look" queue that empties; day 30 the month closes against the statement; day 90 holdings, renewals, goals.
- **Business models that keep privacy:** paid subscription with a lifetime option (Fold Plus ₹2,999/yr, Copilot $95/yr, Cashew lifetime are the precedents); free core with paid power features.
- **Why an investor would pass:** Indians rarely pay for finance apps; Google controls the Gmail scope; Account Aggregator may become good enough. Each needs evidence we do not have yet (conversion, a passed Google verification, measured parse rates per bank).

## Launch blockers

| # | Blocker | State |
|---|---|---|
| 1 | Target API 36 | **Done** (`efa37d9`); builds, tests pass, opens on Android 16. Edge-to-edge and predictive back still need a walk-through |
| 2 | Gmail read access is a restricted scope: warning screen and 100-user cap until Google verifies; possibly a paid yearly security assessment (about US$500–600) | Owner. Material drafted in `docs/launch/PLAY_CONSOLE.md` |
| 3 | Gmail text to Gemini cloud on a free-tier key conflicts with Google's Limited Use policy | Mitigated: cloud statements are off by default and a consent dialog blocks saving a key. Still a review risk |
| 4 | Play Console declarations, Data safety form, deletion, 18+ | Answers drafted; "Delete all my data" is built |
| 5 | Closed test, 12 testers for 14 days; developer verification from Jan 2027 | Owner |
| 6 | Release signing key | Owner (`RELEASE.md`) |
| 7 | Gemini Nano runs only in the foreground, under 4,000 tokens | Design constraint: rules stay the primary reader |
| 8 | Libraries behind: Material3 1.5.0 stable needs AGP 9.1 and compileSdk 37; Compose BOM 2025.02 | Backlog; tried and reverted this session |

## Financial correctness

Round 1 (13 commits, `309cb31`..`a100c6a`) was independently reviewed; the review found six of them could themselves damage a ledger. Round 2 (10 commits, `856fa08`..`eddae8d`) corrected them.

| # | Finding | State |
|---|---|---|
| F1 | Repeating mandate/SIP debits dropped after the first | Fixed. A payment's own reference dedupes across days; a mandate's includes the day |
| F2 | AI reading kept when it disagrees with the rules | Fixed. Bank-specific readers decide amount, direction, account, day; the general reader only amount and direction. Stored readings are never rewritten |
| F3 | One AI vote of "Card payment"/"Investment" removes a purchase from spending | Fixed. Such a vote needs the money to bear it out; otherwise the payment waits in Review with a note |
| F4 | Any equal debit and credit within 36 h became an own transfer | Fixed. Not paired when the outgoing side is a known shop or the credit names someone the owner cannot be; payment apps are not shops |
| F5 | A statement that does not add up treated as confirmed | Fixed. Its rows and balance are kept and labelled unchecked; only a balanced statement confirms |
| F6 | Alert balance ignored later payments | Fixed: payments on a later day are added, and same-day ones whose alert prints a time after the balance email arrived. **Open:** a same-day payment with no printed time is not taken off until the next balance email |
| F7 | Card in credit counted as debt | Fixed |
| F8 | Notes/tags orphaned when a transaction's time changes | **Open.** Round 2 keeps ids stable through settling (test `LedgerIdsKeptTest`), but a corrected amount still makes a new id. Design below |
| F9 | Fund purchase counted on top of a statement holding | **Open.** Design below |
| F10 | Refunds never reduce spending | **Open.** Design below |
| F11 | Same alert stored twice counted twice | Partly. Merged when the reference or the printed time matches. With neither, both are counted (two equal fares in a day look the same, and nothing stored proves two emails are one) |
| F12 | "Rs. 1,234.00" failed to parse | Fixed |
| F13 | Net worth dropped funds with stale prices | Fixed |
| F14 | Amounts truncated instead of rounded | Fixed (±₹1 between a rounded total and rounded parts is possible) |
| F15 | Month boundaries mixed IST and phone timezone | Fixed on every money screen |
| F16 | Declined/failed alerts not rejected | Fixed; "credited back" wording is read, help text refuses nothing |

**What can still change an existing ledger on the first sync with this build** (a copy of both databases is taken first, `LedgerRules.copyDue`):
- Where the rules correct a misread amount or direction, that transaction gets a new id; a note or one-off category on it is orphaned.
- An alert with no time and no reference, stored from two linked Gmail accounts, counts twice.
- A failed payment followed by "credited back", with no debit alert, adds income.
- Two payments of the same amount in the same minute on one account are merged.
- Rows from statements that do not add up now appear, marked unchecked.
- Statements misread by the old "Rs." bug cannot be re-checked without sending them to Gemini again; left as they are.

**Designs for the three open items**
- **Stable ids:** add `txnKey` = hash(account, Indian day, amount, reference or else email id) in the next schema change; move owner choices to it once; fall back to the old key.
- **Fund buys:** count each by order id, dated by the allotment date in the email; skip one already inside a statement holding (`ui/HoldingsSection.kt` ~74).
- **Refunds:** let a refund carry the paid transaction's id; spending totals net it against that category in that month; the refund stays visible as its own row.

## Security and privacy

Fixed and merged (23 new tests): S1 Gemini consent (cloud statements off by default for new installs, blocking dialog before a key is saved), S2 lock kept on restore, S3 private notifications, S4 Drive backup requires a password, S7 strong biometrics or device credential and pages not drawn while locked, S8 path containment, S9 PDF parse guarded with a 400-page cap, S11 honest "what leaves the phone" list and web logos off by default, S12 "Delete all my data".

Open: S5 encrypted backups held whole in memory; S6 no database encryption at rest; S10 sender trust rests on the From header.
Noticed since: the home-screen widget shows figures even when app lock is on; users with daily Drive backup and no password will see an error until they set one; "Delete all my data" is reachable in demo mode and would delete real data too.

Checked and clean: no cleartext traffic, only the launcher activity exported, FileProvider scoped, system backup off, secrets under a Keystore key, zip-slip guarded, statement link fetch host-checked, logs carry no financial data, release build minified and not debuggable, no secrets in git history.

## Data leaving the device (for the Play Data safety form)

| Data | Host | When | Told beforehand |
|---|---|---|---|
| Alert email text + sender | generativelanguage.googleapis.com | after a Gemini key is saved and consent given, every sync | Yes |
| Statement and holdings text | same | only with "Send statements to Gemini cloud" on | Yes |
| Gmail requests | gmail.googleapis.com | connect, every sync | Yes |
| Full backup, encrypted | Google Drive (drive.file) | manual or daily | Yes |
| Merchant/bank domains | google.com/s2/favicons | only with web logos on (off by default) | Yes |
| NAV file download (IP only) | portal.amfiindia.com | after sync | Listed in Profile |
| Statement link | HDFC hosts | sync | Listed in Profile |

## Design

Batch 1, merged: "Statement check" proof page (`ui/ProofScreen.kt`, `ui/Proof.kt`), Home proof line "Adds up to your bank statements", demo data with six balanced statements, misleading figures corrected (Cards due/unbilled, Bills, Budget, XIRR under a year), Review label, Accounts list, ten new icons, search off the main thread, one card-number mask, fixed-width nav bar.

Batch 2, not started: every figure through `Amount()` with tabular numerals; radii (cards 20, sheets 28, fields 12, badges 8); Net worth chart label and tile truncation; light theme card separation; transaction detail, Add, Goals and Bills P2 items; holding detail screen; first run led by the statement check; haptics; Cards hero paise; period chips at 1.5× text; raw "UPI/…" payee text on the proof page.

## Performance

- Shrunk `perf` APK 15.9 MB; debug 80.4 MB.
- Cold start of the shrunk build on the emulator: 5.5, 5.4, 4.2, 5.2 s (first run 15.2 s), measured **while other builds were running** (host load about 9), on the first-run page. Not a trustworthy number; to be repeated on a quiet machine.
- Known main-thread work before first frame: `secrets.geminiKey` (Keystore) in `MainActivity.onCreate`; prefs, sync state, holding names and profile loads in `PassbookApp.onCreate`.
- The app froze twice under emulator load during the audit (Search typing, since fixed; Home scroll).

## Decisions

- Rules are the authority for money whenever they read an email; AI may add payee and category. Stored readings are never rewritten; settling happens in memory on each rebuild.
- Only money-matching code may mark something a transfer, card payment or investment; an AI label alone waits in Review.
- A statement that does not add up keeps its rows and balance, labelled unchecked; only a balanced one confirms. (Reversed from round 1, which hid them.)
- When two readings cannot be proven to be one payment, both are counted and shown; never merged on wording alone.
- Before the first rebuild under changed ledger rules, both databases are copied (`Ingest.RULES`).
- Cloud reading of statements is opt-in; on-device and rules are the default.
- Material3 stays on 1.5.0-alpha18 until the build tools move to AGP 9.

## Skills and agents used

- Skills invoked: superpowers (using-superpowers, test-driven-development in agent briefs), gstack `qa` (loaded; pass not yet run).
- Agents (Opus unless noted): competitor research, Play policy research, financial audit, security audit, design audit on emulator, financial fixes round 1, security fixes (worktree), design batch 1 (worktree), independent review of the financial fixes, financial fixes round 2. The lead reviewed the security branch, both merges and round 2's ledger changes.

## Verification log

| When | What | Result |
|---|---|---|
| 1 Dec | First test run | Did not run (no Java in shell); the "323" seen was from old result files |
| 1 Dec | Unit tests, fresh run, untouched code | 323 tests, 2 skipped, 0 failures |
| 1 Dec | Debug build on emulator, demo mode opens Home | Yes |
| 1 Dec | After merging security + design + round 1, API 36 | 381 tests, 2 skipped, 0 failures; debug and shrunk builds succeed; app opens |
| 1 Dec | After round 2, run by the lead | 404 tests, 2 skipped, 0 failures; debug and shrunk builds succeed |
| 1 Dec | After the same-day balance refinement and moving the key read off the main thread | 405 tests, 2 skipped, 0 failures; both builds succeed |
