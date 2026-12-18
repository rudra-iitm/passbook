# AI architecture

Where Passbook uses Gemini, what it is trusted with, how it fails, and how the categoriser is measured. The official-source research
behind this page (fetched 18 December 2026) is `docs/research/2026-12-18/gemini-api-and-nano.md`; items there marked UNVERIFIED
were not acted on.

## What AI is allowed to do

| Job | Model | Trusted with | Checked by |
|---|---|---|---|
| Read a bank alert email | Gemini cloud (owner's key), else Gemini Nano, else exact rules | Type, direction, amount, account, payee, mode, reference, a category guess | Every value is checked against the email text by the rules (`Verify` in `ai/Extracted.kt`); a disagreement goes to Review, never into a figure |
| Read a statement PDF | Gemini cloud, only with "Send statements to Gemini cloud" on; account, card, PAN and phone numbers are taken out first (`StatementRedact`) and put back on the phone | Rows, balances, period | The statement must add up (opening + rows = closing) before its rows confirm anything |
| Place a payee in a category ("judge") | Gemini cloud or Nano | A category from an allowed list, or "unsure" | Only for payees usually paid under ₹10,000; never Fees, Card payment or Investment; the owner's choices and the brand table come first |
| Ask | Nano or cloud turns a question into a query; full context (opt-in) lets cloud Gemini call tools | Interpreting the question and wording the answer | Every number in an answer must come from a tool result (`ask/Grounding`); otherwise Passbook's own computed answer is shown |
| Matching, pairing, totals, balances, budgets, bills | **None** | — | Pure Kotlin on the phone |

No call is made to make the app look clever: with no key saved and Nano unavailable, every feature still works from the rules.

## Gemini cloud client (`ai/Gemini.kt`)

- REST `v1beta/models/{model}:generateContent`, key in the `x-goog-api-key` header (never in a URL or log).
- Default model `gemini-3.5-flash-lite`. Fallbacks, in order: `gemini-3.6-flash`, `gemini-3.8-flash`.
  **Changed in this pass:** `gemini-3.1-flash-lite` was removed; Google deprecated it with a shutdown on 2027-05-07 and announced no
  automatic routing.
- **Errors (changed in this pass).** `GeminiCloud.failure(code, body)` reads Google's `error.message` and `error.details[].reason`.
  A refused key is `badKey` (401, 403, any `API_KEY_*` reason, or a 400 whose message names the API key). Before, *every* 400 was
  treated as a refused key and stopped the cloud for the whole run; but Google also answers 400 for a request one model cannot take
  (for example a setting a newer model rejects). Now such a 400 moves on to the next model, like a 404. 429 and 5xx are retried
  after 4, 12 and 30 s (5, 15, 35 s for statements). All three callers (`ai/Pipeline.kt`, `statements/Statements.kt`,
  `ask/AskModels.kt`) use the same split. Tests: `ai/GeminiFailureTest.kt`.
- **Function calls (changed in this pass).** Each `functionResponse` now carries the `id` of the `functionCall` it answers
  (`ask/Agent.kt`, `functionAnswer`). Google asks for this so answers to several calls in one reply are matched correctly.
- A 200 answer that is not JSON is retried like a busy server.

## Consent and data use

Nothing goes to Gemini without a saved key, and the owner is asked before the key is saved, in a dialog that says what is sent,
how often, and what Google may do with it. **Changed in this pass:** the dialog and Ask's full-context consent now say that on the
free tier Google may use the text to improve its products and people at Google may read it, that Google's own terms ask that
personal information not be sent on the free tier, and so to use a key from a project with billing on (`GEMINI_TERMS` in
`ui/SourcesScreen.kt`, `AskSettings.FULL_TIER`). Source: Google's Gemini API terms and pricing page, December 2026.

## Measuring the categoriser (new in this pass)

`app/src/test/java/app/passbook/gmail/CategoryAccuracyTest.kt` runs `Categoriser.decide` with **no AI guesses** over a labelled set
of 149 invented payees in the forms banks and readers write them (`src/test/resources/categoriser-eval.tsv`: UPI handles, gateway
prefixes, card strings, utilities, people, wallets, salary, refunds, interest). It reports three numbers, because one accuracy figure
would hide the mistake that matters most:

- **precision** — of the payees it placed, how many it placed right. A wrong category looks settled; an empty one gets filled in.
- **coverage** — of the payees with a right answer, how many it answered at all (the rest wait for the judge or the owner).
- **restraint** — of the payees only the owner can place (a person, a wallet top-up, cash), how many it left alone.

| Measured 18 Dec 2026 | Precision | Coverage | Restraint |
|---|---|---|---|
| Before the fixes | 117/117 (1.000) | 117/129 (0.907) | 19/20 (0.950) |
| After the fixes | 126/126 (1.000) | 126/130 (0.969) | 19/19 (1.000) |

The floors are held by the test (precision 1.0, coverage 0.965, restraint 1.0) as a ratchet: if a change lowers a number the test
fails; if it raises one, raise the floor.

**Read these numbers with care.** The labelled set was written by the same engineer who had just read the rules, so it leans towards
what the rules know; precision of 1.000 here does not mean 100% on real ledgers. What it does do is catch regressions and make gaps
visible. The next step is the one the audit recommended: measure against the owner's own category choices on a real ledger (run
`CategoriserEvalTest` with `PASSBOOK_EVAL` pointing at an exported file; it prints counts only, so no payee is ever written into a
test).

Fixes the measurement found, each with a test:
- A UPI handle written out with its gateway (`UPI/UBER/uber.payu@hdfc`) was not recognised: the handle's first word that is not a
  gateway's is now used (`ui/MerchantBrands.kt`).
- A masked card number before the merchant (`POS 4521XXXXXXXX1234 ZOMATO LTD`) stopped the match: it is now skipped.
- "BSES Rajdhani" / "BSES Yamuna" (Delhi power) were uncategorised; "LIC OF INDIA" and "INDIAN CLEARING CORP" were missed;
  "INDIGO INTERGLOBE AVIATION" was not IndiGo. All added. The logo table's golden test (`CategoriserLogoTableTest`) was updated for
  exactly the eight BSES lines this changes, which before filed a power bill as whatever the reader said, including "Shopping".

Still missed (documented, not forced): "Shell" when the same name is also a person's UPI handle (left for the owner, on purpose),
`ACH D- INDIAN CLEARING CORP` (the ACH prefix is part of the payee key), an Apple handle written out by a statement, and
`INT PD` for interest.

## Not done, and why

| Item | Why not now |
|---|---|
| `thinkingConfig.thinkingLevel` per model | A wrong level returns 400 and allowed levels differ by model (3.8 Flash rejects `minimal`). Needs one live call per model with a test key before shipping. The new 400 handling makes it safe to try. |
| JSON schema in requests (`responseJsonSchema`) | The preferred REST field name is unverified (the docs show two). Same: verify with one live call first. |
| Removing `temperature` | Deprecated and ignored on 3.6 Flash and newer, but whether 3.5 Flash-Lite (the default) still honours it is unverified; removing it could change readings. |
| `store: false` on paid keys | Where the field goes in a generateContent body is unverified. |
| ML Kit `genai-prompt` 1.0.0 (GA 2026-12-08) | Source-breaking for Kotlin callers; the changed APIs are not documented. Needs a device with Nano to test. |
| AI provenance per reading (model, prompt version, tokens, latency) | Needs a schema change; planned with the "why" record in `RECONCILIATION_ENGINE.md`. |
| Versioned prompts | Prompts are code constants today; versioning them is useful only together with provenance. |
