# Product audit — 18 December 2026

What Passbook is, what every branch held, what was kept, and what each part of the product should become. Written during the
transformation pass on branch `transform/product-pass`. Supporting reports, unedited, are in `docs/research/2026-12-18/`.

## What the product is

Passbook is a private ledger for one person in India, built on the phone from the bank alert emails in their Gmail and checked
against the bank's own statements. Nothing runs on a server of ours. Money figures come from exact rules; AI (Gemini cloud with the
owner's own key, or Gemini Nano on the phone) only reads text and suggests categories, and every reading is checked against the
rules before it can touch a figure. The product's real difference is **proof**: a balance that can be shown to add up, statement by
statement.

The job a person hires it for, in their words: *"Tell me where my money is and where it went, without me typing anything, and let
me trust the numbers."* Every decision below was weighed against that sentence.

## Branches

All branches of `origin` were read commit by commit. Nothing was merged blindly; each unfinished commit was read and tested before
it was kept. There are no tags.

| Branch | State on 18 Dec | Decision |
|---|---|---|
| `main` | Released line. 1,546 unit tests, 0 failures, 2 skipped. | Base. |
| `overnight/polish` | Same commit as `main` (already merged). | Nothing to do. |
| `phase1` | 6 commits ahead of `main`, 0 behind, all finished: BSE/AMFI price job, Net worth page, statement redaction before Gemini, CAS/EPF reading, Bills calendar and reminders, card statement fields. | **Fast-forwarded.** |
| `wip/ledger-start-day` | 6 ahead, 36 behind. Fixes for the first day the ledger knows (balances on accounts that start mid-period), mutual-fund and short-name income, account numbering, a rebuild about 3× faster, a note on how far back mail reaches. | **Taken** (cherry-picked without committing; clean). The mail-reach constant and the sync default had become two numbers; they are one again, with a test that holds them equal. |
| `wip/bills-review-fixes` | 9 ahead, 11 behind. Eight finished bill and review fixes, then one commit marked *Unfinished* (Ask's regular payments follow the Regular money page's own list; the rent-scaling projection is removed). | **All taken.** One conflict in `BillsScreen.kt` resolved by keeping both sides. The unfinished commit was read line by line: it is coherent and complete, and the full suite passed with it. |
| `wip/phase1-sips` | 7 ahead, 0 behind; last commit marked *Unfinished*: a monthly fund instalment ("SIP") model. | **Partly taken.** The model (`Sips.kt`) is not wired to any screen, so it stays on its branch. Its fix to `FundKinds.sips` (a lump sum between instalments no longer hides the plan) is a real bug fix and was kept, with three new tests (`FundKindsSipsTest`). |

A snapshot of the tree before the two unfinished commits were applied is kept outside the repo; the integration can be redone from
the branch list above.

## Feature inventory

**Keep** — works, earns its place: Gmail sync with DMARC check; exact-rules readers for each bank; Gemini cloud and Nano as readers
checked by rules; statement reading and Proof (`proof/{account}`); Review queue with undo; Bills with calendar and reminders; Net
worth; Investments with AMFI prices; Ask with deterministic execution and figure grounding; Drive backup locked with a password;
"What leaves this phone"; app lock; sample data.

**Improve** — right idea, weak execution:
- *How sure a payment is.* The transaction page said "Confirmed" for rows matched to a statement that does not add up. **Done in
  this pass** (see `RECONCILIATION_ENGINE.md`).
- *Categorisation.* Never measured. **Done in this pass**: a labelled set and a ratchet test, and five rule gaps fixed.
- *Gemini client.* A deprecated fallback model; every HTTP 400 treated as a bad key. **Done in this pass.**
- *Motion.* Tokens exist but navigation, sheets and most specs bypass them; the orb animates at full frame rate on every tab.
  The new motion pieces and the playground are in; the rest is listed in `DESIGN_SYSTEM.md`.
- *Ask entry points.* Three ways in (Home search disc, bar orb, Profile row). Proposal: the orb owns Ask; the disc opens search.

**Merge** — one job split across pages:
- "Is my ledger right?" lives in five places (Home proof line, Proof, Statements, Ledger health, Sources coverage). Proposal: one
  **Trust** page with sections Statements · Coverage · Issues, Proof as its heart.
- Flow, Breakdown, Budget and the Home cash-flow and spend cards. Proposal: one **This month** page reached from one Home card.
- Regular money and Bills overlap; Routines sounds like them but is a filing tool. Proposal: Bills gains "Subscriptions and
  regular"; Routines moves under Categories.

**Rebuild** — nothing needs rebuilding from scratch. The architecture (rebuild the ledger in memory from raw records on every sync,
rules as the money authority) is sound and was kept.

**Remove** — `workflow/WorkflowStatusCard.kt` is used only by a debug preview; the orb's five unused moods are used only by the
debug gallery. Left in place (debug-only cost) and listed for the next cleanup.

**Introduce**:
- Evidence on the transaction page (done).
- A Motion Playground for choosing motion (done, debug builds only).
- Planned, not built: a stored "why" record per match and pair (so the UI stops re-pairing transfers by its own rule), AI provenance
  per reading (model, prompt version, tokens, latency), and a way for the owner to undo a wrong match.

## Defects found and their status

| # | Impact | Defect | Status |
|---|---|---|---|
| G1 | High | "Confirmed by the statement" shown for a statement that does not add up | **Fixed**, regression test `EvidenceTest.aMatchOnAStatementThatDoesNotAddUpIsNeverConfirmed` |
| G2 | High | Transfers are paired again in the UI (`ui/TxnCard.kt`, `Transfers.counterparts`) with a flat 36 h window, while the ledger pairs card bills up to 5 days apart; the page can say "the receiving account was not seen" for a pair the ledger made | Open — needs the stored pair record (next pass) |
| G3 | High | No record of why two records were matched or paired | Partly: the transaction page now derives and shows the evidence for statement matches; transfer pairs still need the stored record |
| G5 | Med-High | Categorisation accuracy never measured | **Fixed** (`CategoryAccuracyTest`) |
| — | Medium | Every Gemini 400 read as "key rejected", which would stop the cloud for the run on a request one model cannot take | **Fixed** (`GeminiFailureTest`) |
| — | Medium | Fallback model `gemini-3.1-flash-lite` shuts down 2027-05-07 | **Fixed** |
| G7 | Medium | No AI observability (model, prompt version, tokens) | Open — see `AI_ARCHITECTURE.md` |
| G8 | Medium | A statement-only row loses its id when the alert arrives later (notes and tags on it are orphaned) | Open |
| G10 | Low | Statement prompt asks for "Family and friends", which is then dropped | Open |

## Launch blockers carried from earlier passes

`STARTUP_TRANSFORMATION.md` keeps the security decisions (S1–S12) and launch blockers from earlier passes. None were changed by this
pass. The one this pass adds: free-tier Gemini keys send financial text that Google may use and people may read; the key dialog now
says so plainly and recommends a billed key.
