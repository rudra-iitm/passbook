# Reconciliation engine

How Passbook turns emails and statements into one ledger, how it decides two records are the same payment, and how it tells the
owner why. Code paths are under `app/src/main/java/app/passbook/`. The full read-only audit behind this page is
`docs/research/2026-12-18/reconciliation-and-ai-audit.md`.

## Principles (kept from earlier passes)

- **Rules are the authority for money.** An amount, a direction, a day or an account comes from exact rules or is checked against
  them. AI may read text and suggest a category; it never sets or changes a figure.
- **Rebuilt, not patched.** `gmail/Ingest.rebuild` builds the whole ledger in memory from the raw records on every sync. The
  version `Ingest.RULES` (now 11) is bumped whenever the rules change, so old ledgers are rebuilt with them. This makes matching
  idempotent: the same records always give the same ledger.
- **Raw records are kept.** `RawRecord` (kinds email, statement, card, purchase, manual) holds the source text each ledger row came
  from, so a reading can be shown and redone.
- **The owner's choices win** and can be undone; they are stored apart from the rebuilt ledger and applied on top.

## Stages

1. **Ingest.** Gmail bank-alert emails are fetched (`gmail/Gmail.kt`), DMARC and alignment checked; mail failing either is kept by id
   with its text blanked. Statements (PDF) are fetched, unlocked and read (`statements/Statements.kt`), on the phone for Canara
   pass sheets, otherwise by Gemini cloud after redaction (`StatementRedact`).
2. **Read.** Each alert is read by Gemini cloud, an earlier reading, Gemini Nano, or exact rules, in that order, and every AI reading
   is checked against the rules (`ai/Pipeline.kt`, `Verify` in `ai/Extracted.kt`). Disagreements go to Review.
3. **Match.** Each statement row is matched to an alert for the same account: same amount and **either** the same reference **or**
   the nearest day within ±3 days, greedily (`Ingest.kt`, the statement stage). A statement row with no alert becomes its own ledger
   row ("taken from the statement").
4. **Pair.** Own transfers (money leaving one of the owner's accounts and arriving in another), card-bill payments (`PAID_INTO`) and
   fund purchases (`PAID_FOR`) are paired and taken out of spending.
5. **Categorise.** `gmail/Categorise.kt` (see `AI_ARCHITECTURE.md` for how it is measured).
6. **Prove.** A statement *balances* when its opening balance plus every row equals its closing balance. Proof
   (`proof/{account}`) shows that sum per statement.

## How sure a payment is — the evidence (new in this pass)

Before this pass the transaction page showed a green "Confirmed by the statement" for any payment that had a statement row, even
when that statement did not add up. That was a false claim (audit G1). Now `ui/Evidence.kt` decides what can be said, from facts
the ledger already has, with no schema change:

| State | When | Headline |
|---|---|---|
| **Confirmed** | Matched to a row of a statement that balances | "Confirmed by the {statement}" |
| **Partial** | Matched, but the statement does not add up, or has no totals to check | "In the {statement}, which does not add up yet" / "…which has no totals to check" |
| **Confirmed / Partial** | A row taken from a statement, with no alert behind it | "Taken from the {statement}" when it adds up; otherwise as the row above |
| **Unchecked** | No statement covers it yet | "From an alert email; no statement yet" |
| **Left out** | Excluded by the owner or a rule | "Left out of the totals" |

`NeedsLook` exists in the glyph family for Review and the list rows; the transaction page does not use it yet.

The grade is said in words, from the signals actually present, never as a number:

- **Strong match**: the same reference on both, or the same day.
- **Good match**: one day apart.
- **Possible match**: further apart (up to the ±3-day window).

Tapping the row opens the signals, each with ✓ or ·: same amount (with the figure), same day or how many days apart, reference
(last four) on both, same account, whether the statement adds up. Under them: "Matched on this phone from the amount, the day and
any reference both carry. No AI takes part in matching." This is true: matching is pure Kotlin on the phone.

To find the statement row for a payment the page reads two new DAO queries (`StatementDao.docsAt`, `StatementDao.row`) — reads
only, no migration.

Tests: `ui/EvidenceTest.kt` (7), including the regression `aMatchOnAStatementThatDoesNotAddUpIsNeverConfirmed`. Verified on the
emulator with sample data: an October payment shows "Confirmed by the Oct 2026 statement · Strong match" with five ✓ signals; a
December payment shows the dashed ring and "From an alert email; no statement yet".

## Known gaps (next)

- **G2 — transfers are re-paired in the UI** by `Transfers.counterparts` (`ui/TxnCard.kt`) with a flat 36 h window, while the
  ledger pairs card bills up to 5 days apart. The fix is to store the pair when the ledger is built (a "why" record per match and
  pair, listing the signals and the number of other candidates) and have the UI read it. This is a schema change (new table,
  migration, `Ingest.RULES` bump), so it was left for a pass that can test a migration on real data.
- **G8 — a statement-only row's id changes when its alert arrives later**, orphaning notes and tags on it. Needs a stable id derived
  from the statement row, kept when the alert joins it.
- **Greedy matching** can pair the wrong two of several same-amount payments within three days. A global assignment (minimum total
  day distance) per account and amount would be deterministic and better; it changes which rows match, so it needs its own pass with
  before/after counts on real ledgers.
- **No undo for a wrong match or pair** (G6).
