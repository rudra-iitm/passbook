# Architecture

A map of the code as of 18 December 2026, for someone about to change it. Decisions recorded in earlier passes (F1–F16, S1–S12)
are in `STARTUP_TRANSFORMATION.md` and still hold.

## Shape

One Android app (`:app`, package `app.passbook`) and a baseline-profile module (`:baselineprofile`). Kotlin, Jetpack Compose,
Room, WorkManager. minSdk 29, target and compile SDK 36. Build types: `debug` (sample data, dev screens), `perf` (release
settings, debuggable off, for measuring), `release` (minified). No server of ours: the phone talks to Gmail, Google Drive,
Gemini (with the owner's key), AMFI and a favicon service, and "What leaves this phone" (Profile) lists each.

## Packages (`app/src/main/java/app/passbook/`)

| Package | What it owns |
|---|---|
| `gmail` | Fetching mail (`Gmail`), the exact readers per bank (`Readers`), building the ledger (`Ingest.rebuild`), statement matching and pairing, the categoriser (`Categorise`) |
| `ai` | Gemini cloud client (`Gemini`), Nano (`OnDevice`), the reading pipeline and retries (`Pipeline`), checking AI readings against rules (`Verify` in `Extracted`), the payee judge, consent, the encrypted key (`Secrets`) |
| `statements` | Fetching, unlocking, redacting and reading statement PDFs; `StatementDb` (separate Room database, v7) |
| `data` | `PassbookDb` (Room, v10; schemas in `app/schemas`), DAOs, net worth, insights, fund kinds |
| `sync` | `SyncWork` (WorkManager, half-hourly and on demand), `SyncState` flows the UI watches |
| `ask` | Ask: interpreting a question, executing the query deterministically over the ledger, the tool-calling agent, grounding every figure |
| `bills` | Bill detection, states, regular payments |
| `prices` | AMFI daily NAV and BSE prices for holdings |
| `backup` | Drive backup and restore, locked with the backup password |
| `ui` | Every screen, tokens (`Theme`), shared components (`Components`, `Scaffold`), `Evidence`; `ui/motion` the motion pieces; `ui/orb` the Ask orb |

Debug-only code lives in `app/src/debug`; `perf` and `release` provide the same names as `null` so the routes do not exist there
(`ui/orb/orbGallery`, `ui/motion/motionPlayground`).

## Data flow

```
Gmail ──fetch──▶ Email rows ──read (cloud → earlier → Nano → rules, checked by rules)──▶ readings ─┐
Statement PDFs ──unlock, redact, read──▶ StatementDb rows ─────────────────────────────────────────┤
Manual entries, card and fund records ─────────────────────────────────────────────────────────────┤
                                                                                                   ▼
                                    Ingest.rebuild (in memory, every sync, versioned by RULES)
                          match statement rows ↔ alerts · pair transfers, card bills, fund buys
                                    · categorise · apply the owner's choices
                                                                                                   ▼
                                             Txn rows + RawRecords (source text kept)
                                                                                                   ▼
                     Screens (Home, Transactions, Proof, Bills, Ask…) read through DAOs and flows
```

The ledger is derived. What must never be lost is the input (emails, statement rows, manual entries) and the owner's choices
(categories, tags, notes, rules), and both are kept apart from the derived rows. A schema change to derived tables can be undone
by rebuilding; a change to input or choice tables needs a tested migration.

## Where AI sits

Only in reading text and suggesting categories, always behind rules that check it. See `AI_ARCHITECTURE.md`.

## Changed in this pass

- Branches integrated (see `PRODUCT_AUDIT.md`).
- `ui/Evidence.kt` and two read-only DAO queries in `statements/StatementDb.kt`: the transaction page says how sure a payment is.
- `ui/motion/` (Ambient, Figures, StatusGlyph) and the debug Motion Playground; `ReducedMotion` observed live.
- `ai/Gemini.kt`: shared error parsing, fallback models; the three callers use it; function-call ids echoed.
- Categoriser and brand matcher gaps fixed; `CategoryAccuracyTest` added.

This pass's own changes alter no database schema. The integrated `phase1` branch did: `PassbookDb` 8 → 10 (a `NetWorthDay` table,
then its `epfMinor` column with a default of 0) and `StatementDb` 5 → 7. Both are additive Room migrations, and `MigrationTest` and
`StatementMigrationTest` upgrade every kept version to the current one with its data; both pass. Versions older than the kept ones
(`FIRST_KEPT`) were already rebuilt from mail before this pass, as they are on `main`.
