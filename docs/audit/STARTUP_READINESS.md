# Passbook: startup readiness report

5 December 2026. Branch `overnight/polish`, nothing pushed. Final check: 1,001 unit tests, 0 failures, 2 skipped; lint 0 errors (5 at the start); debug, shrunk and release builds succeed. Written by Claude (Opus 5.5) acting as CTO, product, design, security and growth lead, from the code, the running app on an emulator, three audit agents and a market and policy research agent. Facts marked **[measured]** were run or seen this session; **[from code]** were read in the source; **[research]** come from web sources dated in the research notes; **[assumption]** and **[hypothesis]** are not evidence.

## 1. Product diagnosis

**What it is.** An Android app for India that builds one ledger from the alert emails and statement PDFs banks already send to Gmail. It keeps everything on the phone, and checks the ledger against the bank's own statement. Around it: Review queue, budgets, cards, net worth, mutual funds (XIRR), bills, tags, goals, documents, a widget, Drive backup, app lock, and "Ask Passbook" (questions answered from the ledger, optionally through Gemini with function calling).

**Size.** 31,200 lines of Kotlin in 155 files, 12,650 lines of tests in 131 files **[measured]**. 272 commits on `overnight/polish` that are not on `main` **[measured]**.

**The honest picture.**
- **The headline promise is mostly unbuilt.** "Every rupee, checked against your bank's own statement" is what the first screen says. Today the phone checks statements on its own for **one bank (Canara)** **[from code: `Statements.onPhoneBanks`]**. For every other bank the check needs the owner's own Gemini key, plus opting in to send statement text to Google. That is the product's whole differentiation, and the main gap.
- **Alerts are read well for four banks.** HDFC, Axis, Canara and Groww have exact readers; 19 more are read by a general reader **[from code: `Institutions.exactly/generally`]**. ICICI, SBI and Kotak, which the thesis names as target banks, are only "read with care".
- **The feature surface is far ahead of the evidence.** Ask with function calling, routines, tag analytics, goals and documents exist for a product with one real user (the owner, 616 transactions) and one second phone (Canara, 19 statements) **[from the state file]**. There are no external users, retention data or willingness-to-pay data. Feature count is not value.
- **Correctness was not yet proven when this session started.** The audits found one money P0 (a statement missing its first rows counted as balanced, so real payments were marked "Not counted"), and two crash P0s:
  - every restore on Android 10–12;
  - every launch with app lock on.

  All three are fixed. The test suite was green before them, so a green suite here means less than it looks.
- **Engineering is careful.** Pure functions are tested, guard tests stop known regressions (schema, not-counted rows, owner prefs), the release build is shrunk, and there is no server. The risk is breadth, not sloppiness.

## 2. Critical findings

P0 = loses or misstates money, crashes, or exposes data. P1 = wrong figures or a real attack path. P2 = hardening or a smaller wrong figure. Each was verified in code; each fix has a regression test that failed first where practical.

| # | Pri | Finding | Evidence | State |
|---|---|---|---|---|
| 1 | P0 | A statement missing its first rows was marked balanced. Alerts it did not list were then "Not counted", taking real payments out of every total | `StatementCheck.assemble` made up an opening from the first row; test with the first row dropped | **Fixed** `430d679` |
| 2 | P0 | Restoring a locked backup crashed on Android 10–12 (`InputStream.readNBytes` is API 33; D8 does not backport it) | dex inspection; test | **Fixed** `425a765` |
| 3 | P0 | With app lock on, every launch crashed: `BiometricPrompt` without `USE_BIOMETRIC`. A phone whose screen lock was later removed could never open the app | Robolectric test fails without the manifest line | **Fixed** `8f47bcb` |
| 4 | P1 | Forged bank mail: the From address was the first `<…>`, so `"HDFC <alerts@hdfcbank.net>" <x@forger.example>` read as HDFC; Gmail's own verdict was never read | `SendersTest` | **Fixed** `5dcc641`: RFC 5322 trailing address, and Gmail's `Authentication-Results` (DMARC fail or a misaligned domain is refused) |
| 5 | P1 | Sample mode wrote into the real data. Notes, tags, goals, limits and values were one file for both, with shared ids. A restore made in sample mode replaced the real files | `OwnerPrefsGuardTest` | **Fixed** `be20c4c` |
| 6 | P1 | Three different "owed on cards" figures (Cards page, Home widget, net worth) | audit scenario | **Fixed** `9b6f931` |
| 7 | P1 | A card bill paid through a gateway counted twice when the card's credit came more than 36 h later | audit scenario, end-to-end test | **Fixed** `c7b020d` |
| 8 | P1 | The Cards page credited a bill payment to the wrong card | audit scenario | **Fixed** `934db31` |
| 9 | P1 | Ask's figure check accepted any number found anywhere (an account's last 4, a payee's name) as "from your records" | `Grounding.kt` | **Fixed** `307624e`: money only from money keys |
| 10 | P2 | Ask: a left-out payment kept its refund; compare's category changes ignored exclusions | audit scenarios | **Fixed** `d55fd90`, `4a97493` |
| 11 | P2 | Ask full context: the model could save "same person" aliases itself; statement passwords were not removed from what was sent, though the consent says they are; private mode sent record shape to the cloud | audit | **Fixed** `0d86b50`, `ec3ffe3`, `c21e750`, `167be92` |
| 12 | P2 | A fund at an old price was counted in one figure and not another | audit | **Fixed** `a8413f1` |
| 13 | P2 | The Welcome page implied all banks work equally | `WelcomeBanks` | **Fixed** `8e697a0`: names the four exact banks and says statements are checked on the phone for Canara only |
| 14 | P2 | Backup password typed once, hidden, then never typed again: one slip and no backup opens elsewhere | `NewPasswordTest`, seen on emulator | **Fixed** `b769ad0` |
| 15 | P2 | PBKDF2 at 210k rounds, a third of OWASP's 600k, with no round count in the file | `BackupCryptoTest` | **Fixed** `dad5dd2`: `PBKENC2` header carries the count, 600k; old files open |
| 16 | P2 | Restore checked only the version number; a same-version, different-shape database stopped the app opening | `RestoreShapeTest` (incl. a real Room ledger) | **Fixed** `7446c3a`: Room identity hash per kept version |
| 17 | P2 | App lock off, and Delete all my data, needed no re-authentication | `AppLockDoorTest` | **Fixed** `7f1486c` |
| 18 | P2 | Secret fields used the text keyboard (keyboards may learn keys and passwords) | `NewPasswordTest` | **Fixed** `b769ad0` |
| 19 | P2 | Delete all my data left the last figures on the home-screen widget | `WidgetLockTest` | **Fixed** `47da7a2` |
| 20 | P2 | Two Gemini answers naming the same email silently overwrote each other | `BatchAnswersTest` | **Fixed** `e64479a` |
| 21 | P2 | Copies (references, account details) shown in Android's clipboard preview | `SensitiveCopyTest` | **Fixed** `17eeb51` (Ask's copy button after merge) |
| 22 | P1 | **Statement checking on the phone exists for Canara only** | `Statements.onPhoneBanks` | **Open**: the top product item |
| 23 | P2 | Fund redemptions count as money in, while purchases are transfers: income is overstated when funds are sold | audit | **Fixed** (`5bbaf88`): money back from a fund house, registrar, clearing corporation or investing app into a bank account is filed as Investment by rule; dividends and salaries stay income; the owner's choice wins |
| 24 | P2 | Unlocked backup files are restored without a warning even when a backup password is set; restored files are not checked for extra triggers or views | audit | **Fixed** (`0af0e4e`): the restore dialog warns about an unlocked file when this phone locks its backups, and a database holding a trigger or a view is refused |
| 25 | P2 | If the sync start day is after the newest statement or balance email, payments in between drop out of the balance | audit, `Ingest.kt` | **Fixed** (`da33638`): the start day only hides. The ledger is worked out from every stored email and statement row, and payments before the day are left out only when rows are stored, so a balance counts every payment after it was stated. Where mail for the days between was never fetched, the balance's source says so. `Ingest.RULES` 9 |
| 26 | P2 | `ScreenEqualityTest` compares Ask against unrolled spend and skips subcategories, exclusions, tags, Cards, old prices and day ranges, which is how 6, 10 and 12 got through | audit | **Fixed** (`bffedfa`, `7977c8f`): six new screen-equality classes. Five gaps agreed already; cards did not (a card in credit cancelled another's debt, one card's balance was negative, no known balance read as ₹0) and now go by the Cards page's rule |
| 27 | P1 | A restore's "no triggers or views" check could be passed: an added unique index or CHECK makes the app's own "insert or ignore" writes vanish, a trigger can hide behind a forged type, and a file with none of the app's tables was accepted | independent review, `RestoreShapeTest` | **Fixed** (`35824ad`): a restored database must hold only ordinary tables and indexes, must equal a database this build has just made (after an older one is brought forward on the unpacked copy), and must pass SQLite's integrity check |
| 28 | P1 | A restore could switch merchant-logo fetching on, sending payee domains to Google's icon service without the owner choosing it | independent review | **Fixed** (`35824ad`): `webLogos` is kept from this phone, like the app lock |
| 29 | P2 | The restore warning missed a file locked with someone else's password, and the file could be swapped between the look and the restore | independent review | **Fixed** (`35824ad`): the warning also shows for a foreign password and leads the dialog; the picked file is copied into the app once and that copy is what is described and restored |
| 30 | P2 | A backup's description was read whole whatever its size; two descriptions were accepted (the dialog showed one, the restore used the other); a backup of sample data could replace a real ledger | independent review, `BackupFormatTest` | **Fixed** (`35824ad`) |
| 31 | P2 | The coverage report called every email from a bank an alert, so a bank that also sends offers and codes looked badly read | independent review, `CoverageReportTest` | **Fixed** (`5d9e512`): read, missed (looked like an alert, read as nothing), other mail and not yet read are counted apart; "Alerts read" is read out of read plus missed |
| 32 | P2 | Money back from a fund under a cut-short name, or from a broker, still counted as income; a short dividend, a commission or a cashback "redemption" was hidden as Investment; a clearing-corporation payout could pair with an unrelated debit as an own transfer | review of `5bbaf88`, `LedgerEndToEndTest` | **Fixed** (`adb36bf`, `23e5e33`) |
| 33 | P2 | Net worth could differ from the sum of its shown parts (a card in credit was in no tile; the widget rounded differently) | QA, `NetWorthShownTest` | **Fixed** (`955613a`): one `NetWorthShown` makes every shown figure |
| 34 | P2 | The owner's own name was in test fixtures and comments | review | **Fixed** (`59a4628`): replaced by an invented name. Earlier commits still hold it; history is not rewritten |
| 35 | P1 | A card's page dated its figure to the statement while the figure included later spending, and showed a total where none was known | emulator walkthrough, `CardViewTest` | **Fixed** (`d9b006d`): the figure is dated to the newest payment it counts ("Outstanding · as of 10 Dec"); "Not known yet" where no balance is known. Seen on the emulator |
| 36 | P1 | A bill five days late was still "upcoming" on Bills while its own line said "was due", and Ask called it overdue | emulator walkthrough, `BillStatesTest`, `ExecutorTest` | **Fixed** (`0d0eb67`, `0ce07bf`): a bill is overdue from the day after its due date on every page and in Ask; there are no days of grace |
| 37 | P1 | Sample data wrote the profile name and logo choice into the real profile, and a sync on sample data marked the email and statement readers as up to date for the real ledger | emulator walkthrough, review, `SyncPolicyTest` | **Fixed** (`7c1ca57`, `fa7b9f5`, `3857373`): the sample has its own profile file; a sync on sample data marks nothing and posts no notification |
| 38 | P1 | The on-device Gemini library could store and send usage reports to Google, which "What leaves this phone" did not list | emulator walkthrough, manifest | **Fixed** (`7c1ca57`): the three `datatransport` components are removed from the manifest and the sheet says so. On the emulator the log shows the backend "is not registered" and no upload is scheduled |
| 39 | P2 | The developer preview of sync stages was reachable in any build and showed another product's copy | emulator walkthrough | **Fixed** (`7c1ca57`, `ef53b07`): it shows Passbook's own stages and exists only in a debuggable build |
| 40 | P2 | Ask's net worth was not the figure Home draws; Ask's sheet made two privacy statements that contradicted each other | emulator walkthrough, `NetWorthAskTest` | **Fixed** (`d9b006d`, `7c1ca57`). Seen on the emulator: Ask says ₹4,29,850 = ₹4,27,223 + ₹26,268 − ₹23,641, as Home does |
| 41 | P2 | A holding's page paired purchases with bank payments by itself, apart from the ledger, so two like purchases could show each other's payment and swap between builds | independent review, `FundBuyLedgerTest`, `HoldingDetailTest` | **Fixed** (`b9fbfd9`): the ledger build writes the pairing down and the page reads it |
| 42 | P2 | A screen reader was told "minus" for a hyphen before an amount; the logos switch did not hold for every logo | independent review, `SpokenTest`, `LogoShownTest` | **Fixed** (`80a8fb8`, `7ff35d0`) |
| 43 | P1 | A restore replaced settings, budgets, goals, tags and statement PDFs with no copy and no way back; a locked backup had to fit in memory whole (a few hundred MB of PDFs could run the app out of memory) | audit, `BeforeRestoreTest`, `LockedChunksTest` | **Fixed in code** (`59e6e9e`): what a restore replaces is kept 30 days and can be put back; locked backups are sealed a chunk at a time (`PBKENC3`). An independent review and an on-emulator run of the new format are recorded in the state file |
| 44 | P2 | The budget's projection multiplied the month so far, so rent paid on the 1st was projected for every day (96,100 where 43,600 was right in the test's month) | emulator walkthrough, `BudgetsTest` | **Fixed** (`0d0eb67`): spent, plus the days to come at the day-to-day pace, plus regular payments still due |
| 45 | P2 | Regular money ignored tracked bills; a category's count (all time, own payments) sat beside an amount (this month, rolled up); a new goal the balance covered read "100%" | emulator walkthrough, `RegularPaymentsTest`, `CategoriesTest`, `InsightsTest` | **Fixed** (`0d0eb67`) |
| 46 | P2 | Monthly pay from a broker or investing app was hidden as money back from investments; a statement row with no payee was never judged; a payment in a statement's last days was in the ledger but not in the balance | review of the 11 Dec ledger merge, `LedgerEndToEndTest`, `ReconcileTest` | **Fixed** (`59d114c`, `Ingest.RULES` 10) |
| 47 | P2 | A quarter of the shrunk APK was post-quantum parameter tables nothing uses | lead, APK listing | **Fixed** (`87c9d21`): 16.9 MB to 13.3 MB |

## 3. Changes made this session

Mine (lead), each with a regression test, all on `overnight/polish`:

| Commit | Change | Files |
|---|---|---|
| `8f47bcb` | App lock: `USE_BIOMETRIC`, unlock sheet never crashes, no lockout without a screen lock | `AndroidManifest.xml`, `ui/AppLock.kt`, `MainActivity.kt`, `AppLockDoorTest` |
| `425a765`, `5f99555` | Restore on Android 10–12; category sheet lint fix; restricted-API lint | `backup/BackupCrypto.kt`, `ui/LedgerScreen.kt`, `MainActivity.kt` |
| `8e697a0` | Welcome says which banks work, from the readers' own lists | `ui/WelcomeBanks.kt`, `ui/HomeScreen.kt`, `gmail/Readers.kt` |
| `430d679` | A statement missing its first rows does not add up; an unreadable part means not proven | `statements/StatementCheck.kt`, `statements/Statements.kt` |
| `5dcc641` | Forged sender: trailing address and Gmail's verdict | `gmail/Senders.kt`, `gmail/Gmail.kt` |
| `be20c4c` | Sample data keeps its own owner additions; no backup or restore in sample mode | `data/OwnerPrefs.kt`, 6 stores, `backup/BackupRunner.kt`, `ui/BackupScreen.kt`, `MainActivity.kt` |
| `47da7a2` | Widget blanked on wipe | `ui/Widget.kt`, `ui/Wipe.kt` |
| `7f1486c` | Phone lock asked before lock-off and wipe | `ui/AppLock.kt`, `ui/SettingsScreen.kt` |
| `b769ad0` | Backup password typed twice; password keyboard for secrets | `ui/BackupScreen.kt`, `ui/Components.kt` |
| `dad5dd2`, `ce0fd68` | 600k rounds, written in each file; v1 still opens; measured cost recorded | `backup/BackupCrypto.kt` |
| `7446c3a` | Restore checks Room's identity hash | `backup/BackupFormat.kt`, `backup/BackupRunner.kt`, `SchemaGuardTest` |
| `e64479a` | Gemini batch duplicates set aside | `ai/Gemini.kt` |
| `17eeb51` | Sensitive clipboard | `ui/Components.kt` |

Helpers (in worktrees, diffs reviewed by the lead, merged as `ec2a360` and `0a1eefd`):
- Cards (`9b6f931`, `934db31`, `c7b020d`, `a8413f1`, `5dde9a0`): `ui/CardScreens.kt`, `ui/NetWorth.kt`, `ui/HomeWidgets.kt`, `ui/InvestmentsScreen.kt`, `gmail/Ingest.kt`, `gmail/Reconcile.kt`, `prices/Valuation.kt`, `data/Db.kt`, `ask/Executor.kt`. `Ingest.RULES` 5 → 7.
- Ask (`d55fd90`, `4a97493`, `307624e`, `0d86b50`, `ec3ffe3`, `c21e750`, `167be92`): `ask/Grounding.kt`, `ask/AgentTools.kt`, `ask/Executor.kt`, `ask/Answer.kt`, `ask/Agent.kt`, `ask/AskModels.kt`, `ask/Interpreter.kt`, `ai/Secrets.kt`, `ui/AskScreen.kt`.

## 4. What is left, by stage

**Before a private beta (10–30 people you know, unverified Gmail app, up to 100 test users):**
- Engineering:
  - Check app lock on a real phone that has a screen lock (it could not be tested on the emulator).
  - Measure backup and restore time on a low-end phone: 600k rounds took 4.7 s on the emulator.
  - Cold start: the debug build takes 7–10 s on the emulator and the shrunk build about 2 s. Finish the unmerged startup branch and add a baseline profile.
  - Squash or rewrite the privacy-incident commits (`41ce0d4`..`157f5b2`) before anything is pushed.
- Product:
  - An in-app way to send feedback. **Done** (`0e0dd2a`): Settings, About, Send feedback. It opens the share sheet until a support address is set in `Support.EMAIL`.
  - A link to the privacy policy (drafted in `docs/launch/PRIVACY_POLICY.md`, not hosted). **Row built** (`0e0dd2a`), shown once `Support.POLICY_URL` holds the hosted address.
  - A shareable "coverage report" (counts only: banks seen, emails read or not read, statements that add up) so beta users can tell you what fails without sending you their data. **Done** (`0e0dd2a`): Settings, About, Coverage report; shown in full before it is shared.
- Validation:
  - Recruit 10–30 people with HDFC/ICICI/Axis/SBI/Kotak accounts.
  - Measure, per bank, the share of alerts read and of statements that add up.
  - Ask one question: would you pay, and how much?

**Before public launch:**
- Engineering:
  - Statement readers on the phone for the top five banks (HDFC, ICICI, SBI, Axis, Kotak). Without them the headline is not true for most users.
  - ~~Fund redemptions~~ (done, finding 23).
  - ~~Restore warnings~~ (done, finding 24).
  - Close the `ScreenEqualityTest` gaps.
  - TalkBack pass.
  - Release signing.
- Business and policy:
  - Google OAuth verification for the restricted Gmail scope **[research: required for public use, several weeks; reassessed yearly]**.
  - Find out whether CASA applies to a serverless, on-device app **[research: the page ties it to server storage; unconfirmed]**. If it does, budget roughly US$540–1,000 a year **[research, vendor figure, low confidence]**.
  - Play closed test: 12 testers for 14 days on a personal developer account **[research]**, or an organisation account.
  - Data safety form (drafted).
  - Resolve Gemini free-tier keys against Gmail Limited Use: require a paid key, or leave cloud features out of the public build.
  - Have counsel check DPDP Act obligations **[assumption: on-device processing narrows them but does not remove them]**.

**Before the first paying customer:**
- Decide what is paid. **[hypothesis]**: the free tier gives the ledger and alerts. Paid gives statement proof history, more accounts, Ask full context and export.
- Price within the precedent: Fold Plus ₹999–2,999 a year, lifetime ₹25k–50k **[research, prices conflict between sources]**.
- Play Billing.
- One paid conversion experiment with beta users before building more features.

**Before scale:**
- More banks.
- A path for SMS-only payments **[research: RBI made SMS for ₹500 or less optional; HDFC keeps email for those from 1 Jan 2027, which favours email]**.
- Account Aggregator only through a regulated partner **[research: unregulated apps cannot be FIUs]**.
- Support process, crash reporting the user opts into, and a second engineer.

## 5. Product strategy

- **Target customer [assumption, one real user so far]:**
  - salaried Indian Android users, 25–40, with two or more accounts at banks that email every alert;
  - people who reconcile by hand today, or left an SMS tracker over trust;
  - privacy-minded enough to prefer "nothing leaves your phone".
- **Core problem [hypothesis]:** "I can't trust my tracker's numbers: it misses things, double counts, and I can't check it." Not "I lack charts".
- **Value proposition:** a ledger that shows it adds up to the bank's own statement, line by line, and lists what does not. It is built on the phone from mail you already get.
- **Keep:** ledger, alert readers, statement proof, Review queue, budgets, cards, net worth, funds, backup, app lock, Delete all my data.
- **Postpone (hide behind a labs switch or leave out of v1):**
  - Ask full context: cloud, a policy risk, and the heaviest code.
  - Routines: the owner chose tags.
  - Goals, documents, deep tag analytics.

  None of these is the reason anyone installs.
- **Remove:** nothing yet; hiding is cheaper than deleting until beta data says what is used.
- **Biggest risks:**
  - Google's control of the Gmail scope (verification can be refused or cost money every year).
  - Low willingness to pay for finance apps in India **[assumption]**.
  - Account Aggregator apps getting good enough **[hypothesis]**.

## 6. Scorecard (0–10)

| Area | Score | Evidence |
|---|---|---|
| Product clarity | 6 | The headline is sharp and on the first screen. The app around it sprawls (Ask, routines, tags, goals, documents), and the headline holds on the phone for one bank |
| Customer value | 4 | Real for the owner (616 transactions reconciled) and one Canara user (19 of 19 statements add up after fixes). No one else has used it |
| UX/UI | 7 | Consistent design system, careful copy, empty and error states, keyboard handling, sample mode; seen on the emulator throughout. Against it: slow debug start, density, no TalkBack pass, app lock unseen on a device |
| Feature completeness | 5 | Alerts for 4 banks exactly and 19 generally; statement proof on the phone for 1; no SMS; no AA. Many side features are complete while the core one is not |
| Engineering quality | 7 | 1,001 tests (0 failures), lint 0 errors, guard tests, schema migrations with copies, shrunk release, no server. Against it: 272 unmerged commits on one branch, very large UI files, and this session's P0s passed a green suite |
| Reliability | 5 | Two crash P0s and one money P0 found and fixed this session; validated on 2 real phones; no crash reporting, so field failures would be invisible |
| Security and privacy | 7 | On-device, no server, Keystore-wrapped secrets, AES-GCM backups, lock, honest data list, forged-sender fix. Open: no database encryption at rest; cloud features under Limited Use; verification not done |
| Performance | 5 | Shrunk build about 2 s cold start and debug 7–10 s on the emulator; no baseline profile; no real-device numbers; backup key 4.7 s |
| Launch readiness | 2 | Gmail scope unverified (100-user cap and warning screen), no signing key, no closed test, no hosted policy, no feedback channel, privacy-incident commits in history |
| Business viability | 3 | No users, no price test. Precedents exist (Fold), but costs (verification, possibly CASA) come before revenue, and one platform owner can switch the product off |
| Growth potential | 4 | Privacy and "it adds up" are distinctive and easy to show in a screenshot. Distribution is unproven, and the unverified-app warning will crush installs until verified |

## 7. Roadmap

| When | Engineering | Product validation | Business |
|---|---|---|---|
| Now | Merge and verify the helpers' fixes; real-phone app lock check; squash the incident commits | Write the 5 questions for beta users | Decide personal vs organisation Play account |
| Next 7 days | On-phone statement reader for HDFC; feedback link and privacy-policy link; coverage report | Recruit 10–30 beta users with the five big banks | Host the privacy policy; start Google OAuth verification paperwork |
| Next 30 days | Readers for ICICI, SBI, Axis, Kotak; fund redemptions; restore warnings; baseline profile; startup branch | Per-bank read and add-up rates from coverage reports; one pricing test (pre-order or pledge) | Closed test (12 × 14 days); confirm whether CASA applies |
| Before public launch | TalkBack pass; release signing; Gemini key policy; hide postponed features | 2+ weeks of beta retention (do they open it weekly?) | Verification passed; Data safety form; counsel on DPDP |
| After launch | More banks; SMS path; crash reporting users opt into | Paid conversion and churn; which features are used | Play Billing; partner talks for AA through a regulated entity |
