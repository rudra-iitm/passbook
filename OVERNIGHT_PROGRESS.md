# Overnight sprint — progress log (started 30 Nov 2026)

Branch `overnight/polish` (git repo created this session; `main` holds the untouched baseline commit).
Baseline: 165 unit tests pass, debug build OK, lint 0 errors / 46 warnings. Tested on the emulator (`pixel` AVD, Android 16) in demo mode only. The Pixel was not connected and was never touched.

How to run: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home; ./gradlew :app:testDebugUnitTest :app:assembleDebug`
Demo: `adb shell am force-stop app.passbook; adb shell am start -n app.passbook/.MainActivity --ez demo true`
Screenshots: `docs/sprint/before/`, `docs/sprint/after/`.

## Done
- Design tokens v3 (Theme.kt): Google Sans on Pixels via the system family (Roboto elsewhere), lighter type scale, spring motion tokens, radius xl.
- Backdrop: two soft light sources per page tone (Scaffold.kt `backdrop`).
- Bottom bar: selected tab widens to show its name; scrim under the bar; spring animations.
- Navigation transitions: fade-through between tabs, short slide+fade for deeper pages.
- Cards give under the finger (`pressScale`), skipped when animations are off.
- `ai/OnDevice.kt`: single gateway to Gemini Nano (foreground check, mutex, timeout, error-code mapping, quota latch).
- `ai/Brief.kt`: Home summary facts + exact wording + model prompt + validator.

- Home restructure, brief card, welcome page, sample-data isolation, light theme + appearance setting, compact accounts card.
- Engine fixes: review items 1, 2, 3, 4 (partly), 8, 10, 12, 15, 16, 17, 18, and data extraction rules from 21.
- Second (independent) review of the sprint diff: all ten findings fixed.
- 181 unit tests pass; lint 0 errors.

## Open (see OVERNIGHT_REPORT.md for the full list)
- Review items 5, 6, 7, 9, 11 and the favicon part of 21 are not done.
- Final build was only partly seen on the emulator (host under load); real device untested.
- Older screens (Bills, Documents, Backup, Statements) not restyled beyond shared tokens.

## Research findings (agents, 30 Nov)
### On-device AI
- ML Kit `genai-prompt` latest is 1.0.0-beta5 (app is on beta4); nothing is stable. beta4 already has system instructions, structured output, temperature, token counting.
- Nano answers only for the top foreground app (`BACKGROUND_USE_BLOCKED` 30; a foreground service does not count). Quota errors: `BUSY` 9, `PER_APP_BATTERY_USE_QUOTA_EXCEEDED` 27. Unlocked bootloader unsupported. Emulator: undocumented, treat as unsupported.
- Devices: Pixel 9 (Nano 3), Pixel 10/11 (Nano 4), recent Samsung/OnePlus/Xiaomi etc.
- Summarization API is bullets-only, article-tuned: wrong tool for a numeric summary; Prompt API + validation is right.
- Third parties get exactly the ML Kit GenAI APIs; no documented access to whatever Pixel Weather uses.
- Google guidance: temperature ~0.2 for extraction, `##` delimiters, one task per call, validate output.

### Design
- M3 standard springs: spatial 0.9/700 (default), 0.9/1400 (fast); effects 1.0/1600. Expressive spatial 0.8/380.
- Segmented lists: 16–20dp outer, 4dp inner corners, 2dp gap. Short nav bar 64dp with labels.
- Gemini: gradient reserved for thinking/activation moments, never static containers. One gradient moment per screen.
- Pixel Weather: hero number on the background, one labelled AI card, single-level tonal tiles.
- Google Sans Flex is OFL on Google Fonts (could be bundled; not done — would need a file download the owner has not approved).

### Engine review (21 findings; H = high)
1. H Restore not atomic; wrong failure message (BackupRunner.kt:142-166, BackupScreen.kt:185).
2. H Sender matching by substring: spoofed sender can create transactions (Gmail.kt:22,59; Readers.kt:13,40; Ingest.kt:46).
3. H Demo rows seeded into the real database (MainActivity.kt seed; FakeData.kt).
4. M Unparseable cloud answers re-sent every sync (Gemini.kt:89; Pipeline.kt).
5. M "Read again" deletes readings before cloud is known to work (Sync.kt:260).
6. M Reader version bump hides statements until re-read (Sync.kt:269; Statements.kt).
7. M Transaction ids shift on rebuild (Ingest.kt:189-192).
8. M Demo flag can be flipped by any app after DB open (MainActivity.kt).
9. M One-off decision key collides for same-amount statement rows on one day (Db.kt:137,245).
10. M Gmail token failures mislabelled; 401 never clears token (Sync.kt:337-361).
11. M Backups are plaintext.
12. M Attachments read whole into memory; OOM not caught (Gmail.kt:37,116).
13. L Statement failures swallowed (Sync.kt:281-351).
14. L Backup checkpoint result ignored.
15. L Restore accepts versions the destructive fallback will wipe (BackupFormat.kt:80).
16. L No total size cap on backup extract.
17. L No timeout on on-device Gemini (fixed by OnDevice.ask).
18. L Unencoded URL parts (model name, pageToken).
19. L Batch answers can be remapped by model `i`.
20. L Blocking work on main thread at DB open / Keystore.
21. L Release config: minify off, no signing, no dataExtractionRules; favicon fetch reveals merchant domains to Google.
Checked and sound: migrations 6→8, transactions, sync mutex, HTTP timeouts, key storage, FileProvider scope, zip-slip, CSV formulas, amount verification.

## Decisions
- Kept the existing "ink" identity and the rule that amounts are never coloured; refined rather than replaced.
- The Home summary never shows a number that is not computed from the ledger; the model only rephrases, and its answer is checked.
- No font file downloaded; no dependency added so far.

## Not verified
- Anything involving Gemini Nano at runtime (emulator has no AICore model). Logic is unit-tested only.
- Google Sans rendering (emulator has Roboto only).
