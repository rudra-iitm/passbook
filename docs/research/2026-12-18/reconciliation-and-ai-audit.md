# Passbook: reconciliation, categorisation and AI pipeline audit

Read-only audit, 18 Dec 2026. No files in the repo were changed and Gradle was not run. Everything below comes from reading the code. Nothing was proved by a test unless it says so.

**Note on line numbers.** At about 20:01, while this audit was running, the working tree was updated: `Ingest.RULES` went from 10 to 11, `PassbookDb.VERSION` is now 10 and `StatementDb.VERSION` is 7. Every `Ingest.kt`, `Db.kt`, `Categorise.kt`, `Reconcile.kt`, `Statements.kt`, `Sync.kt` and `TransactionScreen.kt` reference below was re-anchored against the updated tree. `ai/*.kt` did not change.

Paths are relative to `app/src/main/java/app/passbook/` unless they start with `app/`.

---

## 1. The pipeline from email to stored ledger

| Stage | Code | What it stores |
|---|---|---|
| **Ingestion** (Gmail) | `gmail/Gmail.kt:61-90` `Gmail.sync`: query `from:(hints) newer_than:Nd`; full messages fetched two at a time | `Email` table (`data/Db.kt:113-126`). Mail from a sender that is not a known institution (`Institutions.of`, `gmail/Readers.kt:52-57`) is kept by id only, with its text blanked. Mail that fails DMARC or alignment (`Gmail.kt:200-207`, `gmail/Senders.kt:40`) is kept as `sender="unverified"` with its text blanked. |
| **Pre-classification** | `Gmail.kt:289-311` `Extract.read` sets `kind = candidate / statement / other`, plus a rough amount and last4 | `Email.kind`, `amountMinor`, `accountLast4`. These are hints only; the ledger does not use them. |
| **Statements** (PDF) | `statements/Statements.kt` fetch, unlock, `read` (`readOnPhone` for Canara by `CanaraPassSheet`, else `readByCloud`), then `forLedger` (`:~481`) | StatementDb: `StatementDoc` (status, period, opening and closing, `balanced`, `dropped`, `matched`, `added`, `note`), `StatementRow` (`chained` = direction proved by the running balance), `Holding` |
| **Normalisation** | `ai/Extracted.kt:35` `Verify.normalise` (collapses whitespace); `Readers.tidy`; `PayeeKey.words/of/merge` (`gmail/Categorise.kt:9-36`); `AccountMasks` (`gmail/Ingest.kt` bottom) | Nothing is stored. Normalisation runs in memory on every rebuild. |
| **Reading** (per email) | `ai/Pipeline.kt:88-152`. Order: Gemini cloud batch, then any earlier fallback reading, then Gemini Nano, then the exact rules, then `none` | `EmailReading` (`Db.kt:71-92`): `readBy` = `cloud` / `device` / `rules`, `kind` = `txn` / `balance` / `fund` / `none`, and `agreesWithRules`. Stored exactly as the reader gave it and never rewritten (`Pipeline.stored`, `:66-68`). After a `Readers.VERSION` bump, the rules' own readings are refreshed (`readAgainByRules`, `:76-86`; `sync/Sync.kt:347`). |
| **Settling AI against the rules** | `gmail/Ingest.kt:168-191` calls `Verify.settle` (`Extracted.kt:122-130`) | In memory only. For exact-bank senders, the rules win on amount, account kind, last4 and day. For the general reader, the rules win on amount only. A model's direction that the email's own words do not support is marked `doubtful` (`Ingest.kt:184`) and sent to Review. |
| **Accounts** | `Ingest.kt:212-254` (`accountFor`, `inViewFirst`, debit card mapped to its home account) | In memory; written as `Account` at the end |
| **Dedupe** | `Ingest.kt:265` (same account, amount and reference; a mandate also needs the same day), `:269` (same account, amount and printed time); `ai/Gemini.kt:124-128` `byEmail` (two answers naming one email are both dropped); statement overlap `Ingest.kt:297-299` (day and amount, counted per statement) | In memory |
| **Statement matching** | `Ingest.kt:282-330` (§3); not-in-statement `:336-348`; late rows `:589-617` | In memory, then `Txn.inStatement`, `Txn.excluded`, `Txn.note`, a `RawRecord(kind="statement")`, and per-document `matched`/`added` counts (`Sync.kt:389`) |
| **Pairing** | Own transfer within 36 h `Ingest.kt:385-397`; owner's own name, one side only `:400`; fund purchase `:402-414` (`Reconcile.matchBuys`); money back from investments `:372-383, 428-440`; card bill paid to the exact statement total `:442-453`; gateway card bill within 5 days `:461-471`; refunds, part refunds and reversals `:503-530`; ATM `:532` | In memory; then `categoryId` / `categorySource` = `transfer`, `match`, `rule` or `refund` and a `note`. **Only** card bills (`PAID_INTO`, `:724`) and fund purchases (`PAID_FOR`, `:726`) are written down as links. Transfer, refund and statement-row pairs are not. |
| **Categorisation** | `Ingest.kt:415-501` then `Categoriser.decide` (`Categorise.kt:166-224`); then SQL `applyRules` / `applyTxnChoices` / `applyTxnIdChoices` / `applyCountChoices` (`Ingest.kt:733-736`, `Db.kt:409-478`); routines (`:740`); `settleRefund` (`:745`) | `Txn.categoryId`, `Txn.categorySource` |
| **Persistence** | `Ingest.kt:675-728` clears `RawRecord`, `Txn`, `Account`, `Category` and `FundBuy` and inserts them again. Ids come from `TxnIds` and are inherited by each email (`keptIds`, `:675`, `:697-703`). | See below |
| **Payee judge** | `Sync.kt:383-386` runs `PayeeJudge.run` on `Result.unsettled`, then rebuilds again if anything was placed | `PayeeRule` with key `judge|out|<key>` and origin `device` |

**`RawRecord` kinds** (`Db.kt:103-111`; `kind` is free text, so adding a kind needs no migration):
- `email`: the alert's quoted text (`Ingest.kt:719`)
- `statement`: `locator` = "<label> · row N" and the row's text (`:721`)
- `card` (`PAID_INTO`): `origin` = "name|masked" of the card paid (`:724`)
- `purchase` (`PAID_FOR`): `origin` = the order id (`:726`)
- `manual` (`data/Manual.kt:92`)

`dao.records()` (`Db.kt:362`) leaves out `card` and `purchase`. In `ui/TransactionScreen.kt:190`, any other kind is shown as "Statement".

**`PayeeRule` keys** (`Db.kt:58-63`, `156-168`):
- `out|<ascii-lower payeeRaw>` and `in|…`: owner payee rules
- `txn|account|masked|postedAt|amount`: an old one-off key
- `txnid|<id>`: a one-off choice
- `txnid|<id>|count`: "count it anyway"
- `judge|out|<PayeeKey>`: an on-device judge answer, origin `device`

---

## 2. Where Gemini cloud and Gemini Nano are called

### Gemini cloud (REST, `generativelanguage.googleapis.com/v1beta/models/{model}:generateContent`, key in `x-goog-api-key`)

| Call site | Model | Prompt | Output schema | Validation | Retry, timeout, fallback |
|---|---|---|---|---|---|
| **Email extraction** `GeminiCloud.extract` (`ai/Gemini.kt:92-117`), called from `Pipeline.cloudChunk` (`Pipeline.kt:27-49`), 8 emails per batch (`:103`) | `Secrets.model` (`ai/Secrets.kt:62-64`), default `gemini-3.5-flash-lite` (`Gemini.kt:33`); fallbacks `gemini-3.6-flash`, `gemini-3.1-flash-lite` (`:35`) | Instruction `:94-97` + `rules()` (`:13-17`, category lists from `Categories`) + `FIELDS` (`:11`). Each email is cut to 1,400 characters after normalising (`:19`), with its received time in IST and its sender. | JSON array with one object per email: `i, type, direction, amount, last4, account_kind, institution, date, time, payee_raw, payee, mode, reference, category, scheme, units, nav, order_id`. `responseMimeType=application/json`, temperature 0. **No `responseSchema`** and no `maxOutputTokens`. | `Verify.toReading` (`Extracted.kt:49-96`): the amount must be printed whole; last4 must be 3–6 digits and appear in the text; direction must be in or out; institution 2–40 characters (then ignored by the ledger, which goes by the sender, `Ingest.kt` `bank()`); a date more than 3 days from receipt becomes the receipt day; `payee_raw`, the reference (6+ characters) and fund units and NAV must appear in the text; the category must be in the list for that direction; refused or declined wording becomes `none`. Unreadable JSON is a `Failed(502)` and is retried (`Gemini.kt:114`). A cloud `none` where the rules found a payment is dropped (`Pipeline.kt:117`). | Connect 20 s, read 90 s (`Gemini.kt:104`). Pauses of 0, 4, 12 and 30 s per model; 400/401/403 stop the cloud for this run; 404 moves to the next model; 429 and 5xx retry then move on; IOException retries (`Pipeline.kt:31-46`). After that, the run falls back to the earlier reading, then Nano, then the rules (`:123-145`). An email the cloud was asked about and gave nothing usable for is marked so it is not resent (`:56`, `:121`). |
| **Statement rows** `Statements.ask` (`statements/Statements.kt:226-246`) calling `GeminiCloud.ask` (`Gemini.kt:43-62`) | Same model and fallbacks (`Statements.kt` `readByCloud` `:318`) | `prompt(part,n,of)` (`:191-203`) + `STAND_INS` (`:189`). Text is redacted by `StatementRedact.redact` and put back after the answer (`StatementRedact.kt:23-50`). Parts of up to 6,000 characters (`StatementCheck.parts`). | One JSON object per part: header fields plus `rows[]{date, description, amount, direction, balance, reference, payee, mode, category}`. Temperature 0, json MIME, `maxOutputTokens 32000`. | `StatementCheck.check` (date and amount printed, date within range); `assemble` (opening + rows = closing); a total-repair heuristic (`:~336-342`); any unreadable part means the statement is not balanced; reasons for dropped rows **go only to logcat** (`:367`) | Connect 20 s, read 180 s (`Gemini.kt:49`); pauses of 0, 5, 15 and 35 s with the same code handling (`Statements.kt:230-240`). Gated by `GeminiConsent.sendStatements` (`ai/Consent.kt`). With no consent the statement waits, and the page says why (`notReadWhy`). |
| **Holdings statement** `readHoldings` (`Statements.kt` ~`:401-410` prompt) | Same | Inline prompt | `{as_on, total_value, holdings[]}` | `HoldingsCheck.check/addsUp` and an `as_on` date that must be printed | Same `ask` |
| **Holding names** `nameHoldings` (`Statements.kt` ~`:497`) | Same | Inline prompt | `{names[]{isin,name}}` | `HoldingNames.plausible` | Same `ask`; returns 0 when the cloud is down |
| **Ask full context** (`ask/AskModels.kt:93-98`, `:155`) | `model()` + `FALLBACK_MODELS` | Elsewhere | Function calling | Grounding (`ask/Grounding.kt`) | `generate`: read timeout 60 s, temperature 0.2. Out of scope here. |

### Gemini Nano (ML Kit `com.google.mlkit:genai-prompt:1.0.0-beta4`, `app/build.gradle.kts:95`)

`OnDevice` (`ai/OnDevice.kt:26-91`) is the single entry point. It uses `Generation.getClient()` (`:38`), so **the app never names a model id**; AICore supplies whatever Nano version is installed. It refuses when the app is in the background, holds a mutex so only one request runs at a time, stops for the process once the quota is spent, times out each request, uses topK 10, and folds the system prompt into the prompt where system instructions are unsupported.

| Call site | Prompt | Output and validation | Limits and fallback |
|---|---|---|---|
| `GeminiNano.extract` (`Gemini.kt:139-148`), from `Pipeline.kt:124-144` | System: one email + `rules()`; prompt: `FIELDS` + the email cut to 1,000 characters | First `{…}` found by regex, parsed into `Extracted`, then the same `Verify.toReading` | `maxOutputTokens 400`, 45 s. **Temperature defaults to 0.2** (`OnDevice.kt:55`; extraction does not pass 0, unlike the cloud). Non-retryable refusals switch Nano off for the run; 3 errors in a row switch it off; Busy backs off at 1.5 s × 2ⁿ. Then the exact rules. |
| `PayeeJudge.run` (`ai/PayeeJudge.kt:69-87`) | `system(q)` (`:37-41`); `prompt(q, examples)` (`:43-52`) with up to 12 examples, 2 per category, from firmly placed payees, the owner's own first (`Ingest.kt` "settled" list) | `parse` (`:58-63`): one allowed category copied exactly, or a sentence that names exactly one. "Unsure" is stored as a null category. Allowed answers are narrowed to the readers' split when there is one (`:35`). | 24 per run, `maxOutputTokens 16`, 20 s, temperature 0. Skipped when the usual amount is ₹10,000 or more (`JUDGE_CAP_MINOR`) and for `judgeBarred` categories (`Categorise.kt:70-71`). |
| Brief (`ui/BriefCard.kt:61`) | `Brief.SYSTEM` / `Brief.prompt` (`ai/Brief.kt:98-102`) | Free text | 120 tokens, 20 s, temperature 0.3 |

### Central configuration, prompt versioning and token tracking

- **Model config is partly central.** Ids are constants in `GeminiCloud` plus one owner-editable string (`Secrets.model`). The fallback-loop pattern is repeated four times (`Pipeline.kt:96`, `Statements.kt` ×3, `AskModels.kt:94`), along with two copies of the retry ladder.
- **Prompts are not versioned.** They are inline strings in six places. `Readers.VERSION` (rules), `Statements.READER` and `Ingest.RULES` version the rules, but nothing versions prompts. `EmailReading` stores `readBy="cloud"` only: **which model** read an email (a fallback is used silently on 404 or overload) and **which prompt** was used are not recorded. `StatementDoc` records neither.
- **No token or latency tracking.** `usageMetadata` is never read (grep finds nothing). The only metrics are counts: `readerCounts()` and `disagreements()` (`Db.kt:487-489`, shown in `ui/SourcesScreen.kt:935-937`), and the Coverage report.

---

## 3. Matching statements to alerts (`gmail/Ingest.kt:282-330`)

**Algorithm.**
1. Statements are processed balanced first, then by end date (`:282`). Each is assigned to an account by number, else the only account of that bank in view, else a new account (`:283-289`).
2. `open` holds that account's alerts no statement row has claimed yet, grouped by amount (`:292`).
3. Each row is first de-duplicated against overlapping statements by account, day and amount, counted per statement (`:297-299`).
4. **Reference first.** An alert whose reference (6+ characters, not a mandate UMRN) equals the row's reference, or appears inside the row's narration, matches with **no date window at all** (`:302-303`, `:309`).
5. **Otherwise, amount and date.** Among alerts of exactly the same amount, the one with the fewest days between it and the row's posting day, or the row's printed transaction day (`txnDay`, Canara), within ±3 days. On a statement read by the rules, an alert with its own reference is excluded when the row also carries a different reference of 6+ characters (`:307`, `:310`). Ties go to the first alert in `pending` order, which is email `receivedAt` order.
6. **On a hit** (`:313-318`): the alert gets `statement`/`line`; its `note` is cleared; it takes the row's payee and reference only if it had none; `standing` comes from the narration. **On a miss**: the row becomes a statement-only `Pending` (`:320-326`).
7. **Afterwards**: an alert with no row, whose day and next 3 days are all covered by balanced statements, is `absent`, meaning excluded with the note `NOT_IN_STATEMENT` (`:336-346`). One whose day is covered but not all 3 following days is `unproved` (`:347`) and gets the note "No matching row … may have failed or been reversed". Late rows are counted on top of the closing balance with their own note (`:589-617`, `:714`).

**Per-match confidence, reasons and signals: none.** The match leaves:
- `Txn.inStatement = true` (`:711`)
- a `RawRecord("statement")` with the row's text and number (`:721`)
- per-document `matched`/`added` counts

None of these say whether the match was by reference or by amount and date, how many days apart, or **how many other alerts were also candidates**.

**What the owner sees.**
- `TransactionScreen.kt:149-150` and `:174-176` show "Confirmed by the {month} statement" with a green "Confirmed" pill, plus the row's text behind "Show the text that was read".
- **This label is shown whenever `inStatement` is true, including for rows from a statement that does not add up** and for statement-only rows. Those carry `UNCHECKED_ROW` in their note (`Ingest.kt:713`), shown below in muted text (`TxnNote.shown`, `TransactionScreen.kt:263`). So the page says both "Confirmed" and "unchecked", which contradicts decision F5 ("only a balanced statement confirms").

**Can the owner undo a match? No.** There is no "these are different payments" action. The only owner override on matching is "Count it anyway" for an `absent` alert (`Db.kt:171-180`, `TransactionScreen.kt:110-115`).

**Is it the same on every rebuild? Mostly, because it is recomputed from scratch each time**, and the alert keeps its email-inherited id (`keptIds`, `Ingest.kt:675`, `697`). Gaps, from reading the code:
- A pairing is not written down, so a newly arrived alert or statement can silently move a match. The team already fixed this class of problem for fund purchases (`PAID_FOR`, see STARTUP_TRANSFORMATION "Holding page pairing").
- A **statement-only row's id** comes from (row day at noon, amount, ordinal). If an alert for that row turns up later (the start day moved earlier, or a second Gmail account linked), the row becomes the alert's transaction with the alert's id. Notes, tags and `txnid|` choices attached to the statement-only id are orphaned. This is close to F8; the planned `txnKey` would not cover it, because the email id differs.
- Ties within the window are broken by `pending` order. That order comes from `allReadings()` (unordered SQL) re-sorted by `receivedAt`, so two alerts with the same `receivedAt` could swap between rebuilds. Low impact.
- Matching is **greedy by row order with nearest-day choice**, not an optimal assignment. Example, from reading: rows on d3 and d6, alerts of the same amount on d1 and d4. Row d3 takes d4 (1 day), so d1 cannot be matched and row d6 becomes a statement-only row. Under a balanced statement covering d1 to d4, alert d1 is then marked "not in statement" although it is in the statement. Totals stay right under a balanced statement; the explanation is wrong. Under an unbalanced one this counts twice. Fixing it is a money-rule change, so it is out of scope here, but recording each match's alternatives (Rec 1) would make it visible.

---

## 4. Categorisation

### Precedence (actual order)

1. **The money decides** (locked, never changed later): own transfer (`Ingest.kt:385-400`), fund purchase `match` / investment rail `rule` (`:402-414`), money back from investments `rule` (`:438`), card bill paid to a statement total (`:450`), gateway card bill (`:469`). `Categoriser.Item.locked` (`Ingest.kt:479`, `Categorise.kt:204`).
2. `Categoriser.decide` per payee group (`PayeeKey` with prefix merge of 8+ characters, split by direction) (`Categorise.kt:166-224`):
   - (0) **Owner choice** under any spelling (`yours`, `Ingest.kt:419-423`)
   - (1) Merchant table: `MerchantBrands` brands (`:79-92`), then `chains` (`:98-111`)
   - (2) Reader votes when 2 or more agree and make up at least 60% (`:185`, `:197`)
   - (3) A telling word in the name (`:124-140`, `:199`)
   - (4) A stored judge answer: cap ₹10,000, barred categories excluded (`:193`, `:200`)
   - (5) The single or most common vote (`:201`); marked unsettled only when the votes split
   - Afterwards, an empty short name takes its one fuller form's category (`:212-221`)
3. Owner choices about a payer of money back, under every name (`saidOfPayer`, `Ingest.kt:428-434`, `486-489`, `Reconcile.samePayer` `:165`)
4. A reader's Card payment or Investment vote that the money does not support goes to Review (`:493-501`). Refunds, part refunds and reversals (`:503-530`). ATM (`:532`). Doubtful direction goes to `check` (`:537-539`).
5. After insert, in SQL: `applyRules` (exact `out|lower(payeeRaw)`, never on transfers; on `refund` or `routine` rows only when the owner made the rule) → `applyTxnChoices` → `applyTxnIdChoices` → `applyCountChoices` (`Db.kt:409-478`) → routines (`Ingest.kt:740`, `data/Routines.kt` precedence) → `settleRefund` gives a refund its payment's category and month (`Db.kt:425-433`).

### How owner corrections are stored and applied

- `decide()` (`Db.kt:187-199`): **per payee** as `PayeeRule("out|<ascii-lower raw>", display, cat, "you")`, or **one-off** as `txnid|<id>`. The UI defaults to "every payment to this payee" unless `PayeeNames.isGeneric(raw)` (`data/PayeeNames.kt:19-24`, `TransactionScreen.kt:357`, `LedgerScreen.kt:515`). **Well handled**: a bare VPA, an account mask or "UPI/NEFT/Transfer" never silently becomes a payee rule.
- At rebuild, the exact-text rule is carried to every spelling through `PayeeKey` (`Ingest.kt:419-423` into `Categoriser` stage 0). SQL `applyRules` only matches the exact text. For money-back payers, a whole-word prefix generalises (`Reconcile.samePayer`).
- Owner choices outrank everything automatic, never override what the money settled (except one-offs, `Db.kt:438-457`), and can be undone (`Db.kt:231-267`, `Decisions`). They are also fed to the judge as few-shot examples (learning without retraining).
- **Over-generalisation risks** (low to medium):
  - A payee rule ignores account and amount. "Amazon" filed as Subscriptions for Prime moves every Amazon purchase.
  - `PayeeKey.merge` joins a cut-off key of 8+ characters to its single longer form.
  - `ownerFiled`, which suppresses the MONEY_BACK and LIKE_PAY notes, checks only the exact payee key (`Ingest.kt:707-708`), while the category was carried by `PayeeKey`. A different spelling can keep a note that contradicts the owner's filing.
  - There is no "this payee, only above or below ₹X" scope. Routines cover only time-window patterns.

### Evaluation dataset and accuracy: none

- `app/src/test/java/app/passbook/gmail/CategoriserEvalTest.kt` is **skipped unless `PASSBOOK_EVAL` points to a TSV**. No code in the app produces that TSV. It has **no gold labels and no assertions**: it prints how many were filled, how many groups were mixed before and after, and the source mix. It runs `decide` with no judge answers and no owner map. It measures consistency, not accuracy.
- `CategoriserLogoTableTest` + `src/test/resources/categoriser-logo-golden.txt` (567 lines) is a **stability golden**: the categoriser's output must not move when brands are added. It says nothing about correctness.
- The owner's corrections (`categorySource="you"`) are never used as labels. Stored judge answers are never compared with later owner choices.

### Test coverage (good for behaviour, none for accuracy)

- `gmail/CategoriserTest.kt`: 37 behaviour tests covering spelling keys, agreement threshold, judge, merchant precedence, telling words, family/People, locked rows, refunds, part refunds, reversals, chains, bill totals, standing orders, the judge cap, and short names taking fuller forms.
- `ai/PayeeJudgeTest.kt`: 6 tests on parse and prompt.
- `gmail/ReconcileTest.kt`: 18 tests on owner names, rails, investments, regular pay, buys and card paid.
- `data/PayeeNamesTest.kt` (5), `data/CategoriesLedgerTest.kt` (5), `data/DecisionUndoTest.kt`, `ui/ReviewUndoTest.kt`, `data/RuleKeysTest.kt`.
- Ledger end-to-end: `LedgerEndToEndTest`, `CanaraPassSheetLedgerTest` (reference, day and txnDay matching), `NotInStatementLedgerTest`.

---

## 5. Gaps, ranked by user impact

**Already well handled (do not redo):**
- The rules are the money authority; AI readings are verified against the text, never rewritten, and settled in memory.
- `doubtful` and model votes the money does not support go to Review.
- Generic payees default to one-off; owner choices win and can be undone.
- The judge is constrained (allowed list, Unsure, ₹10k cap, barred categories, few-shot from the owner).
- Batch answers naming the same email are dropped.
- Statement redaction before cloud; consent gating.
- Card-bill (`PAID_INTO`) and fund-purchase (`PAID_FOR`) links are written down.
- Coverage report, drift report, reader disagreement count, per-statement matched/added counts.
- `bills/Detector.reason()` is a good "say what was seen, never a guess" pattern.
- No fake precision: the app shows no percentages anywhere.

| # | Impact | Gap | Evidence |
|---|---|---|---|
| G1 | **High** | **"Confirmed by the statement" is shown for rows the ledger itself calls unchecked** (statement-only rows, and matches against a statement that does not add up). A green pill contradicts the note under it and decision F5. | `TransactionScreen.kt:149-150, 174-176`; `Ingest.kt:711, 713` |
| G2 | **High** | **Pairings are worked out again in the UI by a different rule.** `Transfers.counterparts` (`ui/TxnCard.kt:56-75`) re-pairs own transfers with a flat 36 h window sorted by `postedAt`. Ingest pairs in `pending` order and also pairs gateway card bills up to **5 days** apart (`Ingest.kt:461-471`), plus one-sided transfers to the owner's own name (`:400`). For a 5-day pair the page says "The receiving account was not seen" (`TransactionScreen.kt:122-124`). With several same-amount transfers, sides can swap. This is the same class of defect the team fixed for holdings with `PAID_FOR`. Refund to payment is only in note text ("Refund of the payment on 3 Dec"), with no link. | as cited |
| G3 | **High** | **No record of why two records were matched or paired.** There is no signal list (reference vs amount and day, days apart, printed txnDay, payee rule, card names, statement balanced), no count of other candidates, and no "automatic vs AI-assisted" mark. A pair built from an alert *read by Gemini*, or a row *read by Gemini cloud*, looks the same as one read by exact rules. | `Ingest.kt:309-318, 392-396, 504-529`; `RawRecord` only stores the source text |
| G4 | **Med-High** | **Category confidence is not tied to evidence.** "Chosen by Gemini" (`TransactionScreen.kt:131`) covers both one Gemini vote on a one-off payee (`Categorise.kt:201`, `unsettled=false` when `votes.size==1`) and twelve agreeing votes. "Chosen by Gemini on this phone" is a name-only Nano guess. `Decision.unsettled` is the only internal signal and is not stored. A `check` source overwrites the real source (`Ingest.kt:710`). The `rules` source (Canara statement rows) shows no label (`:131` `else -> null`). | as cited |
| G5 | **Medium-High** | **Categorisation accuracy is not measured** (see §4). The natural gold set, the owner's own choices, is unused. Judge precision is unknown, yet the judge files payees automatically. | `CategoriserEvalTest.kt` |
| G6 | **Medium** | **The owner cannot undo a wrong match or pair.** They can only recategorise one side, which leaves the other side as an own transfer. This needs a money-rule change and is out of scope for Rec 1–3, but it should follow once G2 and G3 exist. | `Db.kt:409-417` excludes `transfer` from payee rules |
| G7 | **Medium** | **AI observability is missing:** which model or fallback read each email or statement, the prompt version, tokens, latency, Nano refusals by reason, and judge asked / placed / unsure counts. Reasons for dropped statement rows go to logcat only. | `Pipeline.kt:96`, `Statements.kt:367`, `Db.kt:71-92` |
| G8 | **Medium** | **Matching stability:** a statement-only id is lost when an alert arrives later (orphaned notes and tags); greedy nearest-day matching can produce wrong "not in statement" verdicts; tie order depends on SQL row order. | §3 |
| G9 | **Low-Med** | **Correction scope:** a payee rule ignores account and amount; the note suppression (`ownerFiled`) uses the exact key while the category uses `PayeeKey`. | `Ingest.kt:707-708` vs `:419-423` |
| G10 | **Low** | **Prompt and setting drift:** the statement prompt asks for "Family and friends" (`Statements.kt:199`), which is then dropped because it is not in `Categories.all` (`:371`), while the email prompt says "People" (`Gemini.kt:16`). Nano extraction runs at temperature 0.2 and the cloud at 0. There is no `responseSchema`, so shape errors become retried 502s. | as cited |

---

## 6. Recommended changes: explainability and an evaluation harness, with no change to money

All three only **add** records or reports. None changes `amountMinor`, `excluded`, `categoryId`, `cashflowMonth` or any balance. **Guard test for each:** build the ledger fixtures in `LedgerEndToEndTest` / `CanaraPassSheetLedgerTest` with and without the change, and assert that the `Txn` and `Account` rows are equal field by field (ids included). `Ingest.RULES` need not be raised, because figures do not move; as with `PAID_FOR`, a ledger built before the change shows no evidence until its next sync.

### Rec 1: write down the evidence for each match and pair when the ledger is built (fixes G1, G2, G3, G4; makes G8 visible)

**Storage, with no schema change:** add a new `RawRecord.kind = "why"`, following the existing `PAID_INTO`/`PAID_FOR` precedent. Room needs no migration, no new JSON and no `RestoreShapeTest` change. **Required:** add `'why'` to the `NOT IN` list of `dao.records()` (`Db.kt:362`). Otherwise `TransactionScreen.kt:190` and `ReviewScreen.kt:226` will list it as "Statement".

New pure file `gmail/Evidence.kt`:

```kotlin
object Evidence {
    const val KIND = "why"
    enum class Link { STATEMENT_ROW, NOT_IN_STATEMENT, UNPROVED, OWN_TRANSFER, CARD_BILL_LATE, BILL_TOTAL, FUND_BUY,
                      OWNER_NAME, MONEY_BACK, REFUND, PART_REFUND, REVERSAL, CATEGORY }
    enum class Signal { REFERENCE, AMOUNT_EXACT, DAYS_APART, TXN_DAY_PRINTED, WITHIN_36H, WITHIN_5D, SAME_PAYEE_KEY,
                        NAMES_ACCOUNT_DIGITS, PAYEE_IS_CARD_BILL, STATEMENT_BALANCED, STATEMENT_UNCHECKED, COVERED_DAYS,
                        OWNER, MERCHANT_TABLE, CHAIN, VOTES, NAME_WORD, JUDGE, SINGLE_VOTE, SPLIT_VOTES }
    /** Whether anything a model said went into this: a cloud or device reading of either side, a cloud-read statement row, or a judge answer. */
    enum class Reader { RULES, CLOUD, DEVICE, OWNER }
    data class Why(
        val link: Link,
        val other: Long?,                    // the counterpart's txn id (pair, row's alert, refund's payment)
        val signals: Map<Signal, String?>,   // e.g. DAYS_APART -> "2", VOTES -> "3/4", REFERENCE -> "…5521" (last 4 only)
        val readers: Set<Reader>,            // "automatic" vs "AI-assisted" is derived from this
        val alternatives: Int,               // how many other records passed the same test and were not chosen
    )
    /** A grade from a fixed table, never a percentage: reference, or one candidate the same day, is Strong; 1–3 days or >0 alternatives is Weak … */
    enum class Grade { STRONG, GOOD, WEAK }
    fun grade(w: Why): Grade
    fun sentence(w: Why): String             // "Same reference ending 5521 and the same amount; the row is dated 2 days after the alert."
    fun record(txnId: Long, w: Why, at: Long): RawRecord   // origin = link name, locator = other id, rawText = compact encoding
    fun decode(r: RawRecord): Why?
}
```

**Changes in `Ingest.kt`.** These are data capture only. No condition changes.
- `Pending` gains `val why = ArrayList<Evidence.Why>()`.
- Statement matching (`:309-318`): note whether `hit` came from `sameRef` or from `days`, keep `days(hit)` and `txnDay`, and set `alternatives = same.count { it !== hit && (sameRef(it) || days(it) <= 3) }`. Readers: the alert's `readBy` (from `Pending.source` before categorisation; keep a copy, `val readBy`) and `s.readBy`. Add `STATEMENT_BALANCED` or `STATEMENT_UNCHECKED` from `s.balanced`.
- Absent and unproved (`:343-347`): record the covering statement ids in signals.
- Own transfer (`:392-396`): `alternatives` = other candidates that passed the same filter; signals `WITHIN_36H` and `NAMES_ACCOUNT_DIGITS` when `namesIt` returned true.
- Owner name (`:400`), fund buy (`:407-412`), bill total (`:448-451`), late card bill (`:466-469`), refunds, part refunds and reversals (`:509-529`).
- Categories: carry a `Categoriser.Evidence` out of `decide` (next point) and attach one `CATEGORY` record **only when the source is automatic** (not `you` or `routine`, which already say who decided).
- **Counterpart ids:** split the id loop (`:698-704`) into two passes. The first pass assigns `idOf` for every `Pending` in the same sorted order with the same `twins`/`givenIds` logic, so ids come out identical. The second pass inserts. Then `Why.other = idOf[counterpart]`. A counterpart hidden before the first day has an id but no row, so keep the id and let the UI say "before your start day".

**`Categoriser.Decision` (`Categorise.kt:63`).** Add `val evidence: Evidence? = null`, with `votesFor: Int, votesTotal: Int, readers: Set<String>`, filled at `:192-206`. Existing `data class` equality in tests is unaffected because of the default. The `categoriser-logo-golden.txt` lines print only category, source and unsettled, so they stay byte-identical (check with `CategoriserLogoTableTest`).

**DAO and UI (no money):**
- `@Query("SELECT * FROM RawRecord WHERE txnId = :id AND kind = 'why'") fun why(id: Long): Flow<List<RawRecord>>`.
- `TransactionScreen`: the Record header becomes "Confirmed by the Oct statement" **only** when the `STATEMENT_ROW` evidence has `STATEMENT_BALANCED`. Otherwise "In the Oct statement, which does not add up" with a neutral pill (fixes G1). Add one line "Why: {sentence}" + grade + "Automatic" / "Read with Gemini's help", and a link to the counterpart.
- `Transfers.counterparts`: prefer the stored `other`; keep the 36 h re-pair **only** for ledgers with no `why` rows (fixes G2).
- `ProofScreen` can list Weak matches ("3 matches had another candidate").

**Tests:**
- `EvidenceTest` (pure grade and sentence)
- `LedgerEvidenceTest` (Room/Robolectric like `LedgerEndToEndTest`): a reference match, a 2-day match with an alternative, a 5-day gateway pair whose counterpart id is the card credit, a refund pointing at its payment, and an unbalanced-statement row that is not "Confirmed"
- the money-equality guard above
- `LedgerSpeedTest`: at most one extra insert per linked txn, folded into the existing per-txn `insertRecords` batch (`:727`)

### Rec 2: a categorisation evaluation harness grounded in the owner's own choices (fixes G5; measures G4 and G9)

New pure file `gmail/CategoryEval.kt` (main source set, so `Ingest` and a JVM test can both use it):

```kotlin
object CategoryEval {
    enum class Gold { OWNER_PAYEE, OWNER_ONE_OFF, FIXTURE }
    data class Case(val item: Categoriser.Item, val gold: String, val goldFrom: Gold)
    data class Tally(val cases: Int, val answered: Int, val right: Int)       // shown as "right of answered of cases", never %
    data class Report(
        val all: Tally,
        val bySource: Map<String, Tally>,          // merchant, name, judge, votes(cloud/device), single vote, payee, none
        val confusion: Map<String, Map<String, Int>>, // gold -> predicted (category names only)
        val judge: Tally,                          // stored judge answers vs the owner's later choice for the same group
    )
    /** The counterfactual: what the automatic categoriser says with the owner's own choices removed (owner = emptyMap()). */
    fun run(cases: List<Case>, judged: Map<String, String?>, allowedOut: List<String>, allowedIn: List<String>): Report
}
```

- **Gold from the owner, in the app:** in `Ingest.rebuild`, after `decisions` (`:478`), build `Case`s for every unlocked `Pending` (not `settledBy`, not `refund`) whose payee key or `txnid|` key is the owner's (reuse `ownerKeys` and the `yours` map). Call `Categoriser.decide` **a second time** with `owner = emptyMap()`. That gives the automatic answer for exactly the payments the owner judged, and removing the whole owner map makes the hold-out per payee group. Add `val categoryEval: CategoryEval.Report? = null` to `Ingest.Result` (`:43`). The filed categories are not touched.
- **Surfacing, counts only and privacy-safe like the Coverage report:** one block in `ui/CoverageReport.kt`, for example "Of 143 payments you filed yourself, the automatic filing agreed on 97, differed on 21 and had none for 25. Known shops: 41 of 41. Gemini on this phone: 6 of 11." No payee names. Shared only on tap, after being shown in full, as the existing report already is.
- **A committed fixture with a ratchet:** `app/src/test/resources/categoriser-eval.tsv` with invented payees in the style of the logo golden. Columns: `payeeRaw, outgoing, amountMinor, readerVote, readBy, gold`. About 300 rows covering known shops, chains, telling words, people, split votes and short names. `CategoriserAccuracyTest` asserts:
  - `merchant` and `chain` precision equal to cases
  - overall `right` ≥ a frozen baseline
  - no gold `Family and friends` is ever predicted automatically

  It prints the confusion matrix, with a `PRINT_EVAL` env to refresh the baseline. This is the same pattern as `CategoriserLogoTableTest`.
- **Upgrade `CategoriserEvalTest`:** accept an optional 6th "gold" column and print `CategoryEval.Report`, so a redacted real-ledger TSV gives accuracy rather than only fill rates.
- No Room change.

### Rec 3: AI provenance and usage log (fixes G7; supports the "AI-assisted" flag in Rec 1)

1. **`ai/AiConfig.kt`** holds model ids (move `DEFAULT_MODEL` and `FALLBACK_MODELS`), one `PROMPT_*` version int per task (`EMAIL=1, STATEMENT=1, HOLDINGS=1, HOLDING_NAMES=1, JUDGE=1, BRIEF=1`), timeouts and token caps. Add `PromptVersionTest`: it hashes each prompt template (with categories filled in) and fails when the text changes without a version bump, using the golden-file pattern. This turns silent prompt edits into reviewed ones.
2. **Read `usageMetadata`** (`promptTokenCount`, `candidatesTokenCount`, `totalTokenCount`) in `GeminiCloud.extract/ask/generate` (`Gemini.kt:43-117`). Return it through an optional `onUsage: (model, Usage, ms) -> Unit` parameter, so callers that do not pass it are unchanged.
3. **`ai/AiRunLog.kt`**, a local file trimmed like `ErrorLog` (`ErrorLog.kt`), one JSON line per sync. Fields:
   - per task: the model tried and the model that answered, fallbacks taken with the reason code, requests, tokens, p50 and max latency
   - emails sent, answers unusable, answers dropped by `byEmail`
   - Nano refusals by `OnDevice.Why`
   - judge asked, placed and unsure
   - statement rows dropped, by reason (today logcat only, `Statements.kt:367`)

   No email or statement text and no payee names. Shown on the Activity log page beside `readerCounts`/`disagreements`. **No schema change.**
4. **Optional, needs Room:** to tie each reading to its model and prompt, add nullable `model TEXT` and `promptVersion INTEGER` to `EmailReading`, and `readModel TEXT` and `promptVersion INTEGER` to `StatementDoc`. This needs:
   - `PassbookDb.VERSION` 10 → 11 with `Migration(10, 11) { ALTER TABLE EmailReading ADD COLUMN model TEXT; ALTER TABLE EmailReading ADD COLUMN promptVersion INTEGER }`
   - a new `app/schemas/app.passbook.data.PassbookDb/11.json`
   - `StatementDb.VERSION` 7 → 8 with `8.json` under `app/schemas/app.passbook.statements.StatementDb/`
   - `SchemaGuardTest` and `MigrationTest` passing

   `RestoreShapeTest` brings older backups forward through `MIGRATIONS`, so they still restore; an older build cannot open the new schema. Do **not** encode the model into `readBy`: `cloud`, `device` and `rules` are compared literally in `Pipeline.cloudDue`, `Verify.settle`, `disagreements()` and the UI.

### Small fixes worth doing alongside (no money; each a one-liner plus a test)

- G1 is covered by Rec 1. If Rec 1 slips, the minimal fix is to show "Confirmed" only when the statement adds up, using `UNCHECKED_ROW` in the note or a `StatementDoc.balanced` lookup.
- `TransactionScreen.kt:131`: give `"rules"` a label ("Read from the statement" or "From the bank's own words"). Show `check` together with the original source.
- `Gemini.kt:142`: pass `temperature = 0f` for Nano extraction to match the cloud. This can change future Nano readings, but every one still passes `Verify`.
- `Statements.kt:199`: say "People", matching `Categories` (today the model's answer is dropped at `:371`). This changes categories of newly read statement rows, not totals; consider raising `Statements.READER`.
