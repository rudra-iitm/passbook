# Passbook — startup transformation state

Single source of truth for the transformation work. Read this first in a new session; update it after each milestone.
Older history is in `OVERNIGHT-HANDOFF.md`; build and signing steps are in `RELEASE.md`.

Last updated: 1 Dec 2026 (session 1, audit complete, fixes starting).

## Current phase

P0 and P1 in progress. Three lines of work, each on its own branch until reviewed and merged into `overnight/polish`:

| Work | Where | State (1 Dec, mid-session) |
|---|---|---|
| Financial fixes F1–F7, F11–F16 | main checkout, `overnight/polish` | In progress; commits landing one per fix |
| Security fixes S1–S4, S7–S9, S11, S12 | branch `worktree-agent-a75a09d3dbc68b4fc` | Done there: 346 tests pass, debug build passes. Reviewed by the lead. **Not merged yet** |
| Design batch 1 (statement proof page, Home proof line, misleading figures, search, icons) | a second worktree, built on the security branch | In progress |

Merge order: security → design → then re-run all tests on `overnight/polish` with the financial fixes.
The design audit is in `docs/audit/DESIGN_AUDIT.md`; launch drafts are in `docs/launch/`.

## Environment facts (1 Dec 2026)

- Branch `overnight/polish`, clean at start, 69 commits. No remote work, no PR.
- The shell has no Java by default: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home` before `./gradlew`.
- `~/.gradle` had been emptied. Gradle 8.12 was re-fetched with curl (Java's own download times out on the GitHub redirect) and checked against gradle.org's published SHA-256.
- No phone connected. Both emulators (`pixel`, `pixel16k`) exist but their system images are no longer on disk, so nothing has been run on a device or emulator this session.
- Screens can still be drawn without a device through the Roborazzi tests (`app/src/test/snapshots`).

## Product thesis (from the competitor research, evidence in the session report)

- **User:** salaried Android user, 25–40, several accounts at banks that email every alert (HDFC, ICICI, Axis, Kotak), cards, mutual funds; has left Walnut or Fold over trust or staleness.
- **The one capability nobody else has:** the ledger is reconciled on the phone against the bank's own statement and shown to add up, with every line that does not. Account Aggregator apps show what the bank sends; SMS apps guess.
- **Privacy is the permission, not the product.** It only counts if the user can check it.
- **First-run moment to build towards:** connect Gmail → "HDFC, 31 Oct: ₹X per statement, ₹X per alerts. Matches." plus subscriptions found.
- **Return reasons:** day 7 a short "needs a look" queue that empties; day 30 the month closes against the statement; day 90 holdings, renewals, goals.
- **Business models that keep privacy:** paid subscription with a lifetime option (Fold Plus ₹2,999/yr, Copilot $95/yr, Cashew lifetime are the precedents); free core with paid power features.
- **Why an investor would pass:** Indians rarely pay for finance apps; Google controls the Gmail scope; Account Aggregator may become good enough. Each needs evidence we do not have yet (conversion, a passed Google verification, measured parse rates per bank).

## Launch blockers found (Play policy research, sources in the session report)

1. **Target API 36 is required** for new apps since 31 Aug 2026. The app targets 35. Edge-to-edge can no longer be opted out of at 36; predictive back is on by default.
2. **Gmail read access is a restricted scope.** Without Google's verification the app shows a warning screen and stops at 100 users. Needs a privacy policy with the Limited Use statement, a demo video, and possibly a yearly paid security assessment (about US$500–600) — likely avoidable if no mail data reaches a server of ours.
3. **Sending Gmail text to Gemini cloud on a free-tier key likely breaks Google's Limited Use policy** (free tier lets Google train on it). Needs: on-device or rules as default, cloud only after explicit consent, paid key recommended.
4. Play Console: financial features declaration, Data safety form (emails and financial info count as collected when sent to Gemini or Drive), data deletion, 18+ rating (ML Kit GenAI terms).
5. A personal developer account created after Nov 2023 needs a closed test with 12 testers for 14 days first. Developer identity verification becomes global in Jan 2027.
6. Gemini Nano runs only while the app is in the foreground and takes under 4,000 tokens; it cannot run inside background sync. Rules must remain the primary reader.
7. Libraries are behind: Compose BOM 2025.02 (current 2026.11.01), Material3 1.5.0-alpha18 (1.5.0 is stable), AGP 8.9 (9.5 current).

## Financial correctness findings (audit by reading code; none fixed yet)

| # | Sev | Finding | Where | Status |
|---|---|---|---|---|
| F1 | P0 | A repeating mandate/SIP debit after the first is dropped: the mandate's permanent id is used as the duplicate key | `gmail/Readers.kt:177`, `gmail/Ingest.kt:99` | confirmed in code by me |
| F2 | P1 | Gemini's reading is kept even when it disagrees with the exact rules on direction or amount | `ai/Pipeline.kt:87-119`, `ai/Extracted.kt:59` | to verify |
| F3 | P1 | One AI vote of "Card payment"/"Investment" removes a purchase from spending and lowers the card's owed amount | `ai/Extracted.kt:22`, `gmail/Categorise.kt:175-193`, `Ingest.kt:262-268` | to verify |
| F4 | P1 | Any equal debit and credit on two accounts within 36 h become an "own transfer" | `Ingest.kt:149-154` | to verify |
| F5 | P1 | A statement that does not add up still adds rows and sets the balance; "not checked" is shown as confirmed | `Ingest.kt:110,253` | to verify |
| F6 | P1 | A balance taken from an alert email ignores payments after it | `Ingest.kt:245-250` | to verify |
| F7 | P1 | A card in credit is counted as debt in net worth | `ui/NetWorth.kt:62` | to verify |
| F8 | P1 | Notes, tags, one-off categories and attachments are orphaned when a transaction's time changes | `Ingest.kt:299-300` | to verify |
| F9 | P1 | A fund purchase can be added on top of a statement that already holds it (decided by email arrival time) | `ui/HoldingsSection.kt:74` | unconfirmed |
| F10 | P1 | Refunds never reduce spending or budgets | `data/Seed.kt:11`, `data/HomeDao.kt:15` | to verify |
| F11 | P1 | The same alert stored twice (two Gmail accounts) with no reference is counted twice | `Ingest.kt:99,123` | to verify |
| F12 | P2 | "Rs. 1,234.00" fails to parse | `statements/StatementCheck.kt:52` | to verify |
| F13 | P2 | Net worth silently drops funds with a stale or missing price | `ui/NetWorth.kt:58` | to verify |
| F14 | P2 | Shown amounts truncate paise instead of rounding | `ui/Format.kt:26` | to verify |
| F15 | P2 | Month boundaries mix IST and the phone's timezone | `CashFlow`, Brief, Budgets, TaxYear | to verify |
| F16 | P2 | Declined/failed alerts are not rejected | `Verify` | unconfirmed |

## Security and privacy findings (audit by reading code; none fixed yet)

| # | Sev | Finding | Where |
|---|---|---|---|
| S1 | High | Email text, whole statements and holdings go to Gemini cloud once a key is saved, every 30 min in background; the screen does not say so before saving | `ai/Gemini.kt:65-71`, `statements/Statements.kt:156-167,284-291`, `ui/SourcesScreen.kt:539` |
| S2 | Med | Restoring a backup silently turns the app lock off (only String settings are kept) | `backup/BackupRunner.kt:51-52,190-197` |
| S3 | Med | Notifications show amounts and payees on the lock screen even with app lock on | `sync/Notices.kt:31-65` |
| S4 | Med | Daily Drive backups are plain zips unless a password was set | `backup/DriveBackup.kt:58-64` |
| S5 | Med | Encrypted backups are held whole in memory (single-shot AES-GCM); PBKDF2 at 210k rounds | `backup/BackupCrypto.kt` — unconfirmed |
| S6 | Low | No database encryption at rest | `data/Db.kt:329` |
| S7 | Low | App lock allows weak biometrics; recents preview shows balances when lock is off | `ui/AppLock.kt:49`, `MainActivity.kt:202` |
| S8 | Low | A crafted backup can point document paths outside the documents folder | `data/Documents.kt:106,146` |
| S9 | Low | A crafted PDF can crash every sync (StackOverflowError not caught, no page cap) | `statements/PdfText.kt:81-93` — unconfirmed |
| S10 | Low | Sender trust rests on the From header only | `gmail/Gmail.kt:198`, `Readers.kt:46` |
| S11 | Low | In-app privacy text says nothing else leaves the device (it omits AMFI, HDFC link fetch, favicons, Drive); web logos are on by default | `ui/ProfileScreen.kt:69,242` |
| S12 | Low | No "delete all my data"; old database copies and a Drive temp file persist | `BackupRunner.kt:155`, `DriveBackup.kt:79` |

Checked and clean: no cleartext traffic, only the launcher activity exported, FileProvider scoped, system backup off, secrets under a Keystore key, zip-slip guarded, statement link fetch host-checked, logs carry no financial data, release build minified and not debuggable, no secrets in git history.

## Data leaving the device (for the Play Data safety form)

| Data | Host | When | Told beforehand |
|---|---|---|---|
| Alert email text + sender | generativelanguage.googleapis.com | after a Gemini key is saved, every sync | No |
| Statement and holdings text | generativelanguage.googleapis.com | sync, when a key is saved | No |
| Gmail requests | gmail.googleapis.com | connect, every sync | Yes |
| Full backup | Google Drive (drive.file) | manual or daily | Partly |
| Merchant/bank domains | google.com/s2/favicons | any list, on by default | No |
| NAV file download (IP only) | portal.amfiindia.com | after sync | No |
| Statement link | HDFC hosts | sync | No |

## Backlog (in order)

1. Baseline: full unit test run, debug build. **In progress.**
2. P0/P1 financial fixes F1–F11 with a failing test first for each; then F12–F16.
3. Security fixes S1–S4, S7–S9, S11, S12; then S5.
4. Target API 36, library updates to stable, edge-to-edge and predictive back check.
5. Design system audit and screen-by-screen polish (needs emulator image or Roborazzi).
6. First-run flow built around the reconciliation moment; "how was this calculated" on every total.
7. Performance: baseline profile, startup measurement (needs emulator or device).
8. Launch assets: privacy policy with Limited Use statement, Data safety answers, store listing, deletion.

## Decisions

- Rules are the authority for amount, direction, account and date whenever they read an email; AI may only add payee and category. (Financial correctness outranks coverage.)
- Only money-matching code may mark something a transfer or card payment; an AI label alone may not.
- A statement that does not add up may confirm alerts but may not add rows or set a balance.

## Verification log

| When | What | Result |
|---|---|---|
| 1 Dec | First test run | Did not run (no Java in shell); the "323" figure seen was from old result files |
| 1 Dec | Emulator boot | Failed: system image missing; image reinstalled from Google, emulator now runs (Android 36, 1080×2400) |
| 1 Dec | Unit tests, fresh run, untouched code | 323 tests, 2 skipped, 0 failures |
| 1 Dec | Debug build installed on emulator, demo mode opens Home | Yes |
