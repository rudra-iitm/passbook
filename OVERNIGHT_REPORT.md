# Overnight report — 30 Nov 2026

## Summary

Passbook has a new visual system, a restructured Home with an on-device summary, a welcome page, a working light theme, and fixes for the most serious reliability and security problems found in two code reviews. 181 unit tests pass (165 at the start), the debug build succeeds and lint reports 0 errors.

Three things to know before trusting it:

- **Everything was checked on the emulator with sample data only.** Your Pixel was not connected and was not touched. Nothing here has run against your real ledger.
- **Gemini Nano could not be exercised.** The emulator has no on-device model, so the Home summary was only seen in its plain (non-model) wording. The model path is covered by unit tests of its checks, not by a real run.
- **The fixes to sync, restore and sign-in were unit-tested or compiled only.** They cannot be exercised without your Gmail account and data.

The work is on branch `overnight/polish` in a git repository created tonight (there was none). `main` holds the code exactly as it was.

## What changed

### Design
| Area | Change |
|---|---|
| Type | Lighter scale: figures and titles are medium weight with tight tracking instead of bold everywhere. On Pixels the app uses the phone's own Google Sans; elsewhere Roboto. |
| Backdrop | Each page's tone now glows from two soft sources at the top instead of a flat band. |
| Bottom bar | The tab you are on widens to show its name. Pages fade out beneath the bar instead of colliding with it. Icons only on very narrow screens. |
| Motion | Tabs fade through; deeper pages slide in a short way and reverse on back. Tappable cards give slightly under the finger. All on springs; decorative motion is skipped when the phone's animations are off. |
| Home | Net worth sits directly on the page as the hero, with the change since the chart's first day and one point per day (transfer spikes are gone). Flow figures are a plain row, not tiles inside a card. Spending shows a bar split by its three largest categories. Bank accounts are one compact card instead of one large chart card each. |
| Charts | Lighter gradient fills, an end dot that stays inside the card, and the invested chart is a true staircase (it used to draw slopes between purchases). |
| Themes | Light theme now works and follows the phone; Profile → Settings → Appearance overrides it. Before tonight the app was locked to dark. |
| First run | A new install opens on a welcome page (what the app reads, what it never does, Connect Gmail, sample data, or add by hand) instead of a dashboard of generated numbers. |

### On-device AI
- **`ai/OnDevice.kt`**: one gateway to Gemini Nano. It refuses to try in the background (the system blocks that), allows one request at a time, applies a time limit, and stops for the session when the battery quota is spent.
- **Home summary ("November so far")**: two sentences comparing this month with the same days of last month, the largest category and the biggest payment. The plain wording is computed from the ledger and shown at once. If Nano is ready, it is asked to rephrase; its answer is shown only if every amount in it is a ledger amount, it names no other month, gives no percentage or advice, and does not reverse the comparison. Otherwise the plain wording stays.
- **Email reader**: the Nano fallback now goes through the gateway, so background syncs no longer waste three failed attempts per run, and the reason given when it stops is the real one.
- **Email reader screen**: a card states whether on-device Gemini is ready, downloadable (with a Download button), or not available on this phone.

Feasibility, from current Google documentation: third-party apps get exactly the ML Kit GenAI APIs (Prompt, Summarization, Proofreading, Rewriting, Image Description, all still beta). Nano answers only for the app in the foreground. Supported on Pixel 9 and later and many recent Samsung, OnePlus and Xiaomi phones. Nothing documents what Pixel Weather's report uses, and there is no public way around the foreground rule. The Summarization API returns bullets only and suits articles, so the Prompt API with our own checks was used.

### Reliability and security
| Fix | Before |
|---|---|
| Sender must be an institution's real domain | `hdfcbank@anything.example` was read as HDFC, and could create accounts and transactions |
| Restore stages files, swaps by rename, rolls back on failure, and survives the screen being rebuilt | A failure mid-copy left no ledger while the app said "nothing was changed" |
| Generated data lives only in the sample database | It was seeded into the real database of any install without mail; leftovers from that are removed once |
| Sample mode is entered and left inside the app; the launch flag works only in debug builds; sync never runs in sample mode | Any app could flip Passbook to its sample files |
| Gmail token: a refused token is cleared and re-requested; an unreachable Google is no longer reported as lost access | Stuck "needs approval" after a passing failure |
| Statement PDFs over 12 MB are skipped | A large attachment could crash the app |
| Backups older than the app can read are refused; extraction has a total size and file-count cap | Restoring one would have wiped the ledger |
| Nothing is copied by Android's cloud backup or device transfer | Device-to-device transfer could copy the databases |
| An unreadable Gemini answer is retried; an email it skipped is not re-sent every 30 minutes | Same emails sent to Gemini on every sync |

## Verification

| Check | Result |
|---|---|
| Unit tests | 181 pass, 0 fail (16 new: summary facts and checks, sender trust, daily closes, AI error mapping) |
| Debug build | Succeeds |
| Lint | 0 errors, 49 warnings (dependency updates and style) |
| Seen on emulator, sample data, final build | Welcome page, entering sample data, Home (dark and light, 1.5× text, narrow screen), Transactions, a transaction, Investments, Sources, Email reader with the on-device card ("Not available on this phone", correct for an emulator). No crash or app ANR in the log. |
| Not tested at all | Real Gmail sync, restore and its rollback, token recovery, the legacy-data cleanup, Gemini Nano, Google Sans rendering, TalkBack |

The emulator was restarted once late in the session and ran very slowly afterwards (the Mac was under load from a macOS background process). App start measured 7 s there against 5.5 s for the system Settings app at the same moment, so this was the emulator, not the app; start time was not measured under normal conditions.

Screenshots: `docs/sprint/before/` and `docs/sprint/after/`; intermediate passes in `docs/sprint/p1`–`p7`.

| | Before | After |
|---|---|---|
| Home | ![](docs/sprint/before/01-home.png) | ![](docs/sprint/after/01-home.png) |
| Home, lower | ![](docs/sprint/before/03-home-c.png) | ![](docs/sprint/after/03-home-accounts.png) |
| Investments | ![](docs/sprint/before/06-invest.png) | ![](docs/sprint/after/06-investments.png) |
| Email reader | ![](docs/sprint/before/07-sources.png) | ![](docs/sprint/after/08-email-reader.png) |
| First run | (generated dashboard) | ![](docs/sprint/after/00-welcome.png) |
| Light | (not reachable) | ![](docs/sprint/after/09-home-light.png) |

## Behaviour changes you may notice

- **If your phone is in light mode, the app will now open light.** Set Appearance to Dark to get the old look.
- **Mail from a sender domain not on the list is ignored.** The list was built from the domains in the copy of your data (`axis.bank.in`, `hdfcbank.bank.in`, `groww.in`, `icici.bank.in`, `bankofbaroda.bank.in` and their subdomains) plus the banks' older `.com` domains. If a transaction goes missing after the next sync, the sender's domain needs adding in `gmail/Readers.kt`.
- **Home no longer shows a balance chart per account**; those are on each account's page.
- **"Demo data" is now "Sample data"** with a Leave button, and connecting Gmail from sample mode first returns to your real ledger.

## Not done

- Review findings left open: transaction ids can shift when the ledger is rebuilt; a category decision can apply to two same-amount statement rows on one day; "Read again" clears readings before the cloud is known to work; a reader version bump hides statements until re-read; backups are not encrypted; merchant logos are still fetched from Google's icon service.
- Release build: minification is off and there is no signing configuration.
- Google Sans Flex was not bundled (it is open-licensed, but that needed a file download you had not approved). Non-Pixel phones get Roboto.
- `genai-prompt` stays on beta4; beta5 exists and was not tried.
- Mobbin, Refero and similar sites were not browsed directly; design research came from Google's Material sources and published write-ups.
- No instrumented or end-to-end tests were added.

## Scorecard

Evidence-based and deliberately conservative; none of these meets the 9+ targets.

| Dimension | Score | Why |
|---|---:|---|
| Visual design | 8 | Coherent and distinctive on Home; Bills, Documents, Backup and Statements pages were not revisited |
| UI consistency | 8 | Shared tokens throughout; a few older screens still use the heavier patterns |
| User experience | 8 | Real first-run now; Home is shorter and answers more |
| Mobile experience | 8 | Checked at large text and narrow width; no tablet or landscape pass |
| Motion | 7.5 | Transitions and press feedback added; no shared-element transitions |
| Functional completeness | 8 | No feature removed; search, manual entry and bills were already there |
| AI integration | 7 | Sound design and checks; unproven on a real device |
| Reliability | 7.5 | Major holes closed, six known issues open, engine fixes not device-tested |
| Performance | 7 | Not measured |
| Accessibility | 7.5 | Labels, 48dp targets, reduced motion, large text checked; no TalkBack pass |
| Security and privacy | 8 | Spoofing and transfer leaks closed; backups unencrypted |
| Code quality | 8 | Tested pure logic; long single-line style retained to match the codebase |
| Launch readiness | 6 | Needs a release build, device testing and the open issues |

## Commits

```
c6a6671 Review fixes: legacy generated rows, restore survives screen changes, stricter summary checks, sample mode never syncs, on-device status card
079cbfa Light theme and appearance setting, compact accounts card, staircase invested chart, no system data transfer
5ab84ef Engine: atomic restore with rollback, strict sender domains, sample data isolated, welcome page, token recovery, backup limits
96c1092 Home: net worth hero, on-device brief with validated wording, category strip; OnDevice gateway
7c4bbac Design tokens v3: type scale, spring motion, backdrop, labelled bottom bar, nav transitions, press feedback
070e968 Baseline before overnight sprint
```

## Run it

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Sample data on a debug build: `adb shell am force-stop app.passbook`, then `adb shell am start -n app.passbook/.MainActivity --ez demo true`.

To go back to last night's code: `git checkout main`.

## Next steps, in order

1. Install on the Pixel and run one sync. Check that the transaction count matches what it was, and that Home's summary appears (and whether it says "Worded on this phone").
2. Make a backup, then try a restore on the Pixel.
3. Decide on the six open review findings; stable transaction ids is the one most likely to bite.
4. Release build with minification and signing.
5. Bring Bills, Documents, Backup and Statements pages up to the new Home's standard.
