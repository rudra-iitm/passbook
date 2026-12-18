# Passbook UI / design-system / motion audit — 18 Dec 2026

Read-only audit. Paths are relative to `app/src/main/java/app/passbook/` unless they start with `app/` or `docs/`.
Line numbers are from the tree as read today. Nothing was built or run.

---

## 1. Design tokens

All tokens live in one file, `ui/Theme.kt`, under hand-written objects (not M3's token system).

### Colour — **two themes now exist (the "dark only" handoff is out of date)**
- `PbColors` data class, 27 roles + `edge`, `barShadow`, `toneAsk` (`ui/Theme.kt:15-29`).
- **Ink (dark)** `InkColors` (`Theme.kt:31-40`) and **Paper (light)** `PaperColors` (`Theme.kt:42-52`).
- Choice: Settings > Look > Appearance offers Light / Dark / System (`ui/SettingsScreen.kt:84`), stored as `Profile.theme`, default `"system"` (`ui/ProfileScreen.kt:75,112`). `MainActivity.kt:371-378` resolves it with `isSystemInDarkTheme()` and re-applies edge-to-edge bar styles.
- Roles: `bg, surface, glass, bar, surfaceRaised, hairline, borderControl, ink, inkMuted, inkFaint, accent, onAccent, accentSoft, gain/gainSoft, loss/lossSoft, stale/staleSoft, scrim`, plus per-tab **tones** `toneNeutral, toneHome, toneTxn, toneInvest, toneSources, toneWarn, toneAsk` that drive each page's backdrop glow.
- Data-viz hues: `PbData` (8 hues on ink, 8 on paper, `hueFor(name)` hashes a name to a stable hue; `Theme.kt:107-113`). It picks the set with `c === InkColors`, an identity check (`Theme.kt:110`).
- M3 bridge: `scheme()` maps tokens into `ColorScheme` (`Theme.kt:134-145`). Every `surfaceContainer*` collapses to `c.surface` (`Theme.kt:142`), so M3 has no tonal steps. No dynamic colour.
- Gaps: the cold-start window is black in both themes (`res/values/themes.xml`, `windowBackground=@android:color/black`, no `values-night`). `onCreate` first applies **dark** bar styles (`MainActivity.kt:336`) and only switches after composition (`:375-378`). Light-theme users get a black flash and a short wrong-icon-colour frame.

### Typography — `PbType` (`Theme.kt:73-97`)
One bundled variable font, Google Sans Flex, with weights set on its axis (`PbFont`, `Theme.kt:58-67`).

| token | size/line | weight | use |
|---|---|---|---|
| amountDisplay | 60/64, -0.04em | SemiBold | Home net worth |
| amountHero | 46/52 | SemiBold | page heroes, Ask headline |
| amountLg | 32/38 | SemiBold | card figures |
| titleRoot | 34/40 | SemiBold | tab titles |
| title | 24/30 | SemiBold | sub-page titles |
| section | 20/26 | SemiBold | section headers |
| lead | 18/26 | Normal | Brief sentence |
| heading | 17/24 | SemiBold | |
| cardTitle | 15/20 | SemiBold | |
| body / bodyStrong | 15/22 | Normal / SemiBold | |
| rowAmount | 16/22 tnum | Medium | list amounts |
| figure | 15/22 tnum | SemiBold | table totals |
| control | 14/20 | Medium | buttons, chips |
| caption | 13/18 | Normal | |
| label | 11/14, +0.08em | Medium | |
| source | 13/20 mono | | raw email text |

These are mapped onto M3 `Typography` (`Theme.kt:153-158`). `cardTitle` (15) and `heading` (17) are still very close, as the 1 Dec audit noted.

### Spacing — `PbSpace` (`Theme.kt:99`)
`s1 4, s2 8, s3 12, s4 16, s5 24, s6 32, s8 48`. Adoption is good: about 989 uses.

### Radii — `PbRadius` (`Theme.kt:104`)
`sm 8, md 12, lg 20 (cards), xl 28 (sheets)`. Wired into M3 `Shapes` (`Theme.kt:147-151`). 52 direct uses.

### Elevation — **no token**
The design is deliberately flat. Cards have no shadow, and on paper only they get a 1dp `edge` border (`ui/Components.kt:173-189`). The only shadows are hard-coded `shadow(16.dp)`, used on the bottom bar (`ui/Scaffold.kt:283`) and the Ledger selection bar (`ui/LedgerScreen.kt:412`), both paper-only.

### Motion — `PbMotion` (`Theme.kt:119-129`): a shared spec object does exist
`short 150ms, medium 300ms, long 460ms`, `standard` easing `CubicBezier(0.2,0,0,1)`, `spatial()` spring (ζ 0.9, k 700), `spatialFast()` (ζ 0.9, k 1400), `effects()` (ζ 1, k 1600). The comment says it mirrors M3 Expressive. M3 1.5.0-alpha18's own `MotionScheme` / `MaterialExpressiveTheme` is not used, so M3 components (sheets, wavy progress) keep the default motion scheme.

### Where screens bypass tokens (counted with grep over `ui/`)
- **Literal `N.dp`: about 650** occurrences, against about 989 `PbSpace` uses. Worst: `AskBlocks.kt` 53, `AskScreen.kt` 41, `TagScreens.kt` 39, `Components.kt` 32, `SourcesScreen.kt` 29, `HomeScreen.kt` 29, `TxnCard.kt` 24, `TransactionScreen.kt` 19, `Trend.kt` 18, `ProfileScreen.kt` 18, `ProgressArc.kt` 17. Many are legitimately component-intrinsic (icon sizes 18/20/22/24, 44/46 avatars). The real offenders are paddings: about 83 `padding(... N.dp)` calls, for example `AskScreen.kt:763` `end = 6.dp, top = 4.dp`, `LedgerScreen.kt:409` `bottom = 92.dp`, `Scaffold.kt:48` `BottomClearance = 104.dp`, and `MainActivity.kt:632` `padding(bottom = 88.dp)` for the sync pill.
- **Literal corner radii: 18** `RoundedCornerShape(N.dp)` with values 2, 3, 4, 6, 7, 10 and 28 (for example `AskScreen.kt:761` uses 28.dp instead of `PbRadius.xl`; `HomeScreen.kt:348-354,569,650`; `TagScreens.kt:227,477,577,604-612`; `TxnCard.kt:277`; `SourcesScreen.kt:576`). There is no `xs` radius token, but legend swatches and bar segments keep needing 2–4dp.
- **Literal colours outside Theme.kt: 23** (95 `Color(0x…)` total, 72 of them in Theme.kt). Worst: `workflow/WorkflowStatusCard.kt` 14 (Gmail/Drive brand marks, which is legitimate). The ones that matter are `ProgressArc.kt:188,254,257`: hard-coded greys `0xFF6B6F7A / 0xFF8A8E99 / 0xFF9A9AA6 / 0xFF14141C` for the sync coins, which do not follow `inkMuted` or `inkFaint`. Also `Components.kt:834-840` (logo mark, legitimate) and `ProfileScreen.kt:430` (appearance thumbnails). There are 7 `Color.White/Black` uses.
- **Literal `.sp` outside Theme.kt: 9.** For example `Components.kt:305`: the `Pill` uses `caption.copy(fontSize = 12.sp, lineHeight = 16.sp)`, an off-scale size. `Logos.kt:141` and `ProfileScreen.kt:159` derive sizes from the avatar size, which is fine.
- **Literal animation durations: 16** `tween(N)` calls, listed in section 4.
- **Sheets:** 31 `ModalBottomSheet(` call sites in 22 files, each repeating `containerColor = c.surface, contentColor = c.ink`. There is no `PbSheet` wrapper, so drag handle, insets and the "Save below the fold" fix are re-done per site (`SheetForm` in `Components.kt:643` only covers the body).

**Verdict:** the token set is real and well documented, and adoption for spacing and type is high. The drift is in (a) small radii, (b) the sync-coin greys, (c) nav/transition durations that ignore `PbMotion.short/medium`, and (d) no sheet or elevation abstraction.

---

## 2. Navigation structure

- **One Activity, one `NavHost`** in `AppRoot` (`MainActivity.kt:443-637`), wrapped in `SharedTransitionLayout` (`:488`). navigation-compose 2.8.7.
- **45 `composable` routes** (`MainActivity.kt:502-623`).
- **4 tabs** (`ui/Scaffold.kt:165-180`): Home `home`, Transactions `ledger`, Investments `invest`, Sources `sources?show={show}`. A floating pill `BottomBar` (`Scaffold.kt:268-323`) has the **Ask orb button** beside it. The bar, the `SyncPill` (shown on every tab except Sources) and a 148dp `BarScrim` are drawn only when the current route is a tab (`MainActivity.kt:628-636`).
- **Tab switching** goes through `TabNav` (`Scaffold.kt:212-262`): `select()` pops anything over the tab and navigates with `saveState/restoreState`; `jump()` opens a tab's page over a sub-page so Back returns; `go()` drops double taps.
- **Profile hub:** every tab title has an avatar. A tap opens `profile`, a long press opens `settings` (`Scaffold.kt:127-129, 78-81`). Profile lists most secondary pages in three groups, "Money", "Understand it" and "Trust it" (`ui/Places.kt:31-36`). Settings has five groups (`Places.kt:44-52`).
- **Routes:** `profile, settings, review, health, log, categories, tags, tag/{name}, tagmore/{name}?from=, search, ask?q=, recurring, goals, tax, owed, budget, routines, payees, documents, backup, networth, flow/{period}, account/{id}, accounts, cards, card/{id}, breakdown/{period}, category/{period}/{id}, bills, bill/{id}, manual/{id}, add-bill, txn/{id}, holding/{key}, statements, proof/{account}, reader, senders, emails/{sender}`, plus the dev-only `workflow` and `orbs`.
- **Deep links / launch flags:** `--es open <route>`. The public set is `sources, invest, ledger, ask`; debuggable builds accept about 30 more, including `orbs` and `workflow` (`MainActivity.kt:400`). The launcher shortcut "Ask Passbook" opens Ask over Home (`:627`).
- **Sheets and dialogs:** 31 `ModalBottomSheet`s (filters, tag/title/category bulk edits, sync panel from the pill, goal/budget/limit editors, Ask settings, and others), about 12 `AlertDialog`s and 2 `DatePickerDialog`s (ManualScreens, Backup, Sources, Ask, Categories, Tags). No nested navigation graphs and no `dialog()` destinations.
- **Transitions** (`MainActivity.kt:486-501`):
  - tab to tab: `fadeIn(tween 220, standard) + scaleIn(0.985, tween 220)`; exit `fadeOut(tween 120)`.
  - deeper page: `fadeIn(220) + slideInHorizontally(width/8, tween 320)`; pop: `fadeIn(220)` in, and `fadeOut(160) + slideOut(width/8, 320)` out.
  - Durations are literals and do not use `PbMotion.short/medium` (150/300). Only the easing comes from the tokens.
  - **Shared element:** a transaction's merchant logo travels from the row to the transaction page (`ui/TxnCard.kt:93` to `ui/TransactionScreen.kt:91`) via `Modifier.shared()` (`ui/Components.kt:859-866`, ad hoc spring ζ 0.86, k 380). `LocalPageScope` is only provided on the `ledger` and `txn/{id}` routes (`MainActivity.kt:573,589`). The same row tapped from Home, an Account, Review, Search or a Tag gets **no** shared transition.
  - Predictive back: no manifest opt-out. targetSdk 36 means system predictive back is on, and NavHost's pop transitions are what will be scrubbed.

---

## 3. Screen inventory (45 routes, about 40 distinct screens)

P = primary (a reason to open the app). S = secondary (reached on purpose to do one job). T = tertiary/plumbing.

| Route | File | Purpose (one line) | Tier |
|---|---|---|---|
| home | HomeScreen.kt:193 | Net worth hero + proof line, quick actions, in-bank/invested/cards tiles, Brief sentence, period chips, net cash-flow card, spend card, attention rows, accounts/cards/bills/investments widgets | **P** |
| ledger | LedgerScreen.kt:154 | Every transaction, search, filter sheet, by-purpose/by-payee, multi-select bulk edit, CSV export | **P** |
| invest | InvestmentsScreen.kt | Portfolio value, holdings, NAV refresh | **P** |
| sources | SourcesScreen.kt:324 | Sync hero with coin arc, tiles, coverage, where data comes from, reader settings | **P** (but it is plumbing occupying a tab) |
| ask | AskScreen.kt:173 | Conversational Q&A over the ledger, with "How I got this" steps | **P** (entry is the orb) |
| txn/{id} | TransactionScreen.kt | One transaction: category, tags, notes, source email | S |
| search | SearchScreen.kt:69 | "Ask or search": text search, offers an "Ask this" row | S |
| review | ReviewScreen.kt:194 | Queue of uncategorised rows, one-tap filing with undo | S |
| networth | NetWorth.kt:360 | Net worth breakdown + bank balance chart | S |
| accounts / account/{id} | AccountScreens.kt | Account list; one account's balance line, provenance, rows | S |
| cards / card/{id} | CardScreens.kt:200,320 | Credit cards, dues, unbilled | S |
| bills / bill/{id} / add-bill | BillsScreen, BillDetailScreen, ManualScreens:329 | Tracked bills, suggestions, payments matched | S |
| budget | BudgetScreen.kt:179 | Monthly limit, left per day | S |
| flow/{period} | FlowScreen.kt:79 | Cash flow in full: running total chart, in/out, daily bars, largest payments, money in | S |
| breakdown/{period} | HomeScreen.kt:537 | "<period> spend": spend by category donut/list | S |
| category/{period}/{id} | HomeScreen.kt:621 | One category's subcategories and rows | S |
| recurring | MoneyScreens.kt:255 | "Regular money": subscriptions/bills + detected rhythms + regular income | S |
| goals | MoneyScreens.kt:330 | Savings goals | S |
| tax | MoneyScreens.kt:422 | Tax-year totals | T |
| owed | MoneyScreens.kt:457 | Money owed to you | T |
| categories | CategoriesScreen.kt:83 | Manage the category tree | T |
| tags / tag / tagmore | TagScreens.kt:161,292 | Tags, a tag's analysis, suggestions | S/T |
| payees | PayeesScreen.kt:97 | Payees by spend; set a category for every payment to a payee | T |
| routines | RoutinesScreen.kt:71 | Pattern rules for filing | T |
| health | HealthScreen.kt:87 | "Ledger health": balance drift, not counted, possible dupes, months with no statement, how figures are made | T |
| statements | SourcesScreen.kt:787 (`StatementsCard(full=true)`) | Statements read, balanced, locked | T |
| proof/{account} | ProofScreen.kt:110 | "Statement check": each statement as opening + in − out = closing, matched rows | S (the product's differentiator) |
| documents | DocumentsScreen.kt:107 | Files the owner attached | T |
| log | LogScreen.kt:23 | Activity/error log | T |
| reader / senders / emails/{sender} | SourcesScreen.kt:802,814,854 | Email reader settings, senders, one sender's emails | T |
| profile | ProfileScreen.kt:203 | Hub: Money / Understand it / Trust it | S (navigation hub) |
| settings | SettingsScreen.kt:70 | Look, privacy, mail, data, about | T |
| backup | BackupScreen.kt:326 | Drive backup / restore | T |
| manual/{id} | ManualScreens.kt:257 | Add/edit transaction | S |
| holding/{key} | HoldingDetailScreen.kt:81 | One fund | S |
| workflow (dev) | workflow/WorkflowPreviewScreen.kt:121 | Sync stages with fake data | dev |
| orbs (dev) | app/src/debug/.../OrbGalleryEntry.kt | Orb lab | dev |

### Redundancy and overlap (ruthless but fair)
1. **"Is my ledger right?" is split across five places.** These are the Home proof line (`HomeScreen.kt:430-435`, which goes to one of *three* destinations depending on state: `proof/-1`, Sources coverage or `statements`), **Proof** (`proof/{account}`), **Statements** (`statements`, a card that links to Proof), **Ledger health** (`health`, whose "Months with no statement" section, `HealthScreen.kt:125-134`, restates coverage), and Sources' coverage block. The account page also links to Proof. Proof is the strong one. Health's drift/dupe sections are valuable, but its "months with no statement" and "how figures are made" duplicate Proof and the Home info sheets. Recommendation: make Proof the single "Trust" page with tabs or sections (Statements · Coverage · Issues). Fold Statements into it, and keep Health only as the "Issues" section.
2. **Flow vs Breakdown vs Category vs Budget vs "MoneyScreens".** Home has two adjacent cards: net cash flow, which opens `flow/{period}`, and spend, which opens `breakdown/{period}`. Flow ends with "Largest payments", which overlaps Breakdown's top rows. Budget restates this month's spend. "Regular money" (`recurring`) overlaps **Bills** (it lists tracked bills too, `MoneyScreens.kt:245-247`) and is a different thing from **Routines** despite the similar names. Recommendation: one "This month" page (flow + by category + budget remaining) reached from one Home card. Merge Recurring into Bills as "Subscriptions & regular" and keep Routines under Categories/Rules.
3. **Four ways to classify a payment:** Review (queue), Payees (by payee), Routines (by pattern), and Categories/Tags management, plus bulk edit in Ledger. Each is defensible, but together they form a maze. Review should be the only *task* entry, with Payees and Routines as tools inside it.
4. **Three search/ask entries:** the Home header disc opens `search`, titled "Ask or search" (`HomeScreen.kt:207`, `SearchScreen.kt:69`). The bar orb opens `ask`. Ledger has its own `SearchField` (`LedgerScreen.kt:158-160`). Profile also lists "Ask Passbook" (`Places.kt:33`). Recommendation: the Home disc opens Ledger search (or is removed), and the orb owns Ask.
5. **Accounts vs Net worth vs Home tiles/AccountsWidget.** Home shows the In bank tile and an Accounts widget with the same figure (the 1 Dec audit flagged this). `accounts` and `networth` are separate pages with overlapping lists.
6. **Sources as a tab.** It is sync plumbing in a primary slot, while Ask is a floating button. Bills or a "This month" page would earn the tab more. Sync status already has the floating pill on every other tab (`MainActivity.kt:631`).
7. **Dead-in-prod UI:** `workflow/WorkflowStatusCard.kt` (178 lines) is used only by the dev preview. The orb's `Thinking/Processing/Responding/Listening/Error` moods are used only in the debug gallery; production uses Idle and Pressed only (`Scaffold.kt:335`).

---

## 4. Motion inventory

### Shared spec
`PbMotion` (`Theme.kt:119-129`) exists and is the most-used source: `PbMotion.spatial/effects/spatialFast/standard/short/medium/long`, about 60 references. About 25 sites still use ad hoc specs (listed below).

### Navigation (`MainActivity.kt:486-501`)
The fade/scale/slide set described in section 2, with literal tweens 220/320/120/160. Plus `SharedTransitionLayout` and the `sharedElement` logo.

### By API

**animate\*AsState**
- `Scaffold.kt:292-295`: tab fill and ink colours (`effects`), tab width (`animateDpAsState`, `spatial`).
- `Components.kt:196`: `pressScale` (`spatialFast`, skipped when reduced).
- `Components.kt:598`: chip fill.
- `TransactionScreen.kt:201` (`spatial`).
- `Charts.kt:73`: chart zero line (`tween(300)`, ad hoc).
- `ProgressArc.kt:165`: current coin grow (`spring ζ0.55, StiffnessMediumLow`, ad hoc; snaps when reduced).
- `SourcesScreen.kt:266,494`.
- `workflow/WorkflowStatusCard.kt:148-149`.

**animateContentSize** (most via `animateContentSizeSpring()`, `Components.kt:227`)
Home flow and figure cards (`HomeScreen.kt:275,335`), `BillDetailScreen.kt:102,127,182`, `BillsScreen.kt:94`, `ProofScreen.kt:211`, `StatementsCard.kt:164`, `SourcesScreen.kt:441,916`, bottom bar when names are hidden (`Scaffold.kt:300`).

**LazyItem `animateItem`**
Every Home item (`HomeScreen.kt:240-379`, `effects` fade + `spatial` placement), Ask turns (`AskScreen.kt:360-362`, skipped when reduced), Bills (`BillsScreen.kt:71-130`), `BillDetailScreen.kt:92`.

**AnimatedVisibility**
- `SyncPill.kt:105`: fade + slideVertical on default specs.
- `AskScreen.kt:617`.
- `BackupScreen.kt:374`.
- `SourcesScreen.kt:472-474` (with delayed exit), `:975`.

**AnimatedContent / Crossfade**
- `BriefCard.kt:102`: text swap, `tween(medium)` in and `tween(short)` out.
- `SourcesScreen.kt:452` (slideInVertically + fade, staggered `delayMillis = short`), `:471`.
- `WorkflowStatusCard.kt:154-158`: literal 110/220/90ms.
- `AskScreen.kt:675` Crossfade (snap when reduced).
- `BillDetailScreen.kt:103` Crossfade.

**Animatable**
- `Charts.kt:74-76`: line reveal `tween(450)`.
- `AskBlocks.kt:111-112`: headline figure counts up `tween(620)` on first answer (skipped when reduced).
- `ProgressArc.kt:153-181`: per-coin flip (`spatial`), mid-coin mark flip (`spatialFast` then `spatial`); `:417-418` bank logo landing.
- `SyncPill.kt:187-188`: sheet open/close on `arcSpring()` (ζ0.82, k320, `ProgressArc.kt:85`).
- `SourcesScreen.kt:264-292`: coin fall uses a custom `CubicBezier(0.5,0,0.9,0.6)` at 860ms and `tween(600, standard)`; `:528-533`; `:628-629` `tween(long*2)`.

**Infinite transitions**
- `Components.kt:817`: `PulseDots`, 1050ms linear (still when reduced).
- `TxnCard.kt:298`: `breathe()` skeleton pulse, 900ms (skipped when reduced).
- `BriefCard.kt:114`: sweep shimmer over the Brief while Gemini Nano writes, 1600ms (gated by `calm`).
- `ProgressArc.kt:168`: waiting coin, 1400ms (gated).
- `SourcesScreen.kt:496`: 900ms (gated).
- **`InvestmentsScreen.kt:224`: "checking AMFI" dot pulse, 700ms reverse. Not gated by `reducedMotion()`.**

**Custom frame loops (`withFrameNanos`/`withFrameMillis`)**
- `Components.kt:686-700`: `Loader`, a coin turning on a Canvas (gated).
- `ProgressArc.kt:137`: shown-fraction chase (respects `stillNow`).
- `orb/AssistantOrb.kt:82-86`: orb clock.

**M3 built-ins:** `LinearWavyProgressIndicator` (`Components.kt:675-676`), ModalBottomSheet and dialogs on M3 default motion.

**Haptics:** `SegmentTick` on chip select (`Components.kt:592-593`).

### The orb engine (`ui/orb/`, about 840 lines)
- **What it is:** "the assistant's orb": a soft lobed form of 7 fused translucent bubble volumes with fresnel rim, striations and a colour sweep (`AssistantOrb.kt:30-42`, `OrbEngine.kt:31-36`). Seven moods: `Idle, Pressed, Thinking, Processing, Responding, Listening, Error` (`OrbMotion.kt:6`). Each mood sets 14 targets (amplitude, detail, rotation, flow, mesh, scale, saturation, direction, pulse, listen, ripple, time, brightness, level), and every parameter follows its target on an exact critically damped spring per frame (`OrbMotion.kt:30-72`). Mood changes are therefore always continuous and interruptible. Palette changes blend over `PALETTE_MS` with `PbMotion.standard` (`OrbFrame.kt:70-77`).
- **Where it is shown:** only as the **Ask button beside the bottom bar** (`Scaffold.kt:311-337`), 48dp (`AskOrbSize`, `Scaffold.kt:343`), tinted toward the current tab's tone, Idle or Pressed. It is **not on the Ask screen itself**: tapping it navigates to `ask`, where the bar and orb disappear and "thinking" is shown with a coin `Loader` and stepper (`AskScreen.kt:668-689`). The debug "Orb lab" (`app/src/debug/java/app/passbook/ui/orb/OrbGalleryEntry.kt`) shows all moods, tab tints, light/dark, 40/44/48dp, and a forced Canvas fallback.
- **Rendering:** on **API 33+** an **AGSL `RuntimeShader`** (`OrbEngine.kt:113-142`; shader source at `OrbEngine.kt:~230-320`; uniforms `uCenter, uSq, uLobe[7], uAx, uPal0..5, uDeep, uA, uB, uC`). Compiled shaders are pooled for the process (`OrbShaders`, `OrbEngine.kt:24-29`) because compiling takes about 2.5ms on the main thread. On **API 29–32** a Canvas fallback draws each lobe with prebuilt radial "rim" shaders and contour slices (`OrbEngine.kt:144-211`). The orb draws into a `Spacer` with `graphicsLayer().drawBehind { drawIntoCanvas { engine.render(nativeCanvas,…) } }` (`AssistantOrb.kt:94-101`). The frame time is held in a `mutableLongStateOf` that is read only in draw, so each frame invalidates draw only and never recomposes (`:81-99`).
- **Colour:** `OrbPalette` (`OrbPalette.kt`) works in OkLab/OkLCh (`OrbColor.kt`). It analytically samples what `Modifier.backdrop` paints at the top of a page (`screenGradient`, `OrbPalette.kt:45-53`) and builds 6 hue stops (dominant, +35°, light rim, the shared accent, −25°, rich) with per-theme L/C tables, gamut-trimmed to sRGB, plus a `deep` interior and a `muted` ink for Error.
- **Frame rate:** the loop runs only when resumed, not `paused`, and not reduced-motion (`OrbMotion.shouldAnimate`, `OrbMotion.kt:80`; `AssistantOrb.kt:70-86`). Frame gaps are capped at 100ms so a stall does not make it jump (`OrbEngine.kt:76-78`). On **API 35+** the host View votes `REQUESTED_FRAME_RATE_CATEGORY_NORMAL` (about 60Hz) while any orb animates, and restores the previous vote afterwards (`OrbFrameRate.kt`, `AssistantOrb.kt:74-80`). The rationale is documented: a small View's default LOW vote gave 30fps on a Pixel 10 under Battery Saver.
- **Cost:** because the orb is Idle-but-animating on every tab, **the app never reaches an idle frame on Home, Ledger, Invest or Sources**. It renders about 60fps continuously while a tab is in front. That is a battery cost, and it pins the display at NORMAL rate on API 35+.

### Reduced motion
- One helper: `reducedMotion()` (`Components.kt:219-224`) reads `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` (what Accessibility > "Remove animations" sets). It is **`remember(context)`-ed and never observed**, so toggling the setting while the app runs has no effect until the Activity is recreated. Only exactly 0 counts; 0.5× is treated as full motion. There is a duplicate alias at `workflow/WorkflowStatusCard.kt:54`.
- About 20 call sites honour it: orb (draws one still frame), Loader, PulseDots, breathe, pressScale, shared element (off), Ask `animateItem`/Crossfade/count-up, ProgressArc/SyncPill/Sources coin animations, and the BriefCard sweep.
- Compose's own animations (tween/spring via `animate*`, AnimatedVisibility, NavHost transitions) are scaled by the platform's `MotionDurationScale`, which Compose derives from the same global setting, so they collapse to instant on their own. The explicit checks matter for the custom `withFrameNanos` loops and infinite transitions.
- **Gaps:** `InvestmentsScreen.kt:224` (infinite pulse, unguarded); `Charts.kt:73-76` (relies on platform scaling, acceptable); the `reducedMotion()` value going stale.

### Ad hoc specs that bypass PbMotion
- `MainActivity.kt:486-499` (220/320/120/160)
- `Charts.kt:73,76` (300/450, default easing)
- `AskBlocks.kt:112` (620)
- `BriefCard.kt:114` (1600)
- `InvestmentsScreen.kt:224` (700)
- `TxnCard.kt:299` (900, FastOutSlowIn)
- `Components.kt:818` (1050)
- `Components.kt:865` (spring 0.86/380)
- `ProgressArc.kt:85` (`arcSpring` 0.82/320), `:165` (0.55/MediumLow), `:169` (1400)
- `SourcesScreen.kt:289` (custom bezier 860), `:497` (900)
- `WorkflowStatusCard.kt:157-158` (110/220/90)

Recommendation: add `PbMotion.nav` (enter/exit pairs), `PbMotion.loop` (breathing and shimmer periods) and `PbMotion.reveal`, and move these sites onto them.

---

## 5. Where a Gemini-style animated ambient gradient could live

### The component it would extend: `Modifier.backdrop(tone, c)` (`ui/Scaffold.kt:148-157`)
- Every page built on `Screen(...)` (`Scaffold.kt:56-89`, used by about 40 screens) and Ask (`AskScreen.kt:332`) already paints a **static ambient gradient** at the top. It has three layers inside the first `min(height, 560dp)`:
  - a vertical wash `lerp(bg, tone, 0.62) → 0.10 → bg`;
  - a radial glow of the tone at 0.95 alpha centred just above the top;
  - a cooler `lerp(tone, accent, .45)` at 0.34 alpha from the top-right.
- That gradient already *is* a Gemini-like two-source glow, just frozen. The animated version should be a drop-in variant of `backdrop` (for example `Modifier.ambient(tone, c, mood)`) behind the same `Screen` API, falling back to today's `backdrop` as its still frame.

### Where it is safe for money figures
- **Ask screen (best first home).** The header is only "Ask Passbook" plus a privacy chip (`AskScreen.kt:333-355`), and answers scroll below it. The orb is missing here today. An ambient band behind the header, driven by the same mood as the orb (Thinking or Responding while an answer is worked out), gives Ask its "alive" moment without touching a figure. Headline figures in answers (`AskBlocks.kt:104-115`, amountHero 46sp) appear further down the list, where the wash has already faded to `bg`.
- **Home, constrained.** Home's net-worth hero (`amountDisplay` 60sp white, `HomeScreen.kt:423`) sits roughly 180–420dp from the top. That is squarely inside the 560dp wash (see `docs/screenshots/home.png`), as are the `inkMuted` "Net worth" label and the proof line. Rules for Home:
  - animate **hue and position only, never lightness**, and clamp OkLab L of every stop to the current wash's L ±0.03, so the contrast of `ink`/`inkMuted` on the glow never drops below today's;
  - keep the moving energy above the hero (status bar + greeting row, the top ~120dp) and let it decay to the static wash by the figure's baseline;
  - stop animating once the list scrolls (the existing nested-scroll hook at `MainActivity.kt:465-470` already knows when a page is being scrolled) and when the hero is off-screen.
- **Not** behind Ledger rows, Proof sums or the Investments hero. Those are dense figure pages; leave them on the static `backdrop`.
- **Paper theme:** the light tones are pastel (`toneHome 0xFFD6D8F6`). Animated pastel washes behind dark ink are safe for contrast but read as "loading"; consider dark-only, or halve the motion on paper.

### Reusing the orb engine and palette
- **Palette:** `OrbPalette.fromTheme(c, tone)` (`OrbPalette.kt:34-37`) already derives 6 OkLCh hue stops from exactly the backdrop's top colour and the accent, plus the shared periwinkle identity stop. An ambient gradient can use the same stops at much lower chroma and lightness, so the bar orb and the page glow are visibly one system. Add something like `OrbPalette.ambient(L, Cscale)` beside `inkL/inkC` (`OrbPalette.kt:57-61`).
- **Engine pieces to reuse:**
  - `OrbMotion` targets and the exact spring step (`OrbMotion.kt:45-72`) give mood-driven, interruptible flow speed and brightness for free. The ambient would follow `FLOW`, `ROT` and `SAT`, not geometry.
  - The `AssistantOrb` frame plumbing (`AssistantOrb.kt:68-101`): a draw-only frame state, the lifecycle-resumed gate, the `reducedMotion()` still frame and `FrameRateVotes` (prefer LOW, not NORMAL, for a slow ambient).
  - `OrbShaders`-style process-wide pooling of a second AGSL shader (`OrbEngine.kt:24-29`).
- **Rendering:** an AGSL `RuntimeShader` on API 33+, for example 3–4 drifting soft radial blobs in OkLab, or domain-warped noise sampled from the 6 stops, drawn in `drawBehind` over the first 560dp only. On 29–32, fall back to today's static `backdrop`; there is no need to port a Canvas version.
- **Budget:** the bar orb already keeps tabs at 60fps. If the ambient lands on Home, drive both from **one** frame clock (a shared `withFrameNanos` provider) and consider pausing the bar orb while the ambient is visible, or vice versa.

---

## 6. Existing dev-only screens and how they are reached

1. **Orb lab: the pattern to copy.**
   - It is a source-set split: `app/src/debug/java/app/passbook/ui/orb/OrbGalleryEntry.kt` defines `internal val orbGallery: (@Composable (onBack) -> Unit)? = { OrbGallery(it) }`. `app/src/perf/...` and `app/src/release/...` define it as `null`.
   - The NavHost registers the route only when it is non-null: `app.passbook.ui.orb.orbGallery?.let { gallery -> composable("orbs") { … } }` (`MainActivity.kt:621`).
   - It is reached only by `adb shell am start -n app.passbook/.MainActivity --es open orbs`, accepted only when the build is debuggable (`MainActivity.kt:400`). No in-app entry.
   - **The code is not compiled into release or perf**, so it cannot ship.
   - The same split is used for `ask/AskDebugModel.kt` (debug/perf/release).
   - Debug hooks it flips live in main: `OrbDebug.forceCanvas/barSizeDp` (`OrbEngine.kt:17`).
2. **Sync stages preview (`workflow`).**
   - `ui/workflow/WorkflowPreviewScreen.kt` is in **main**. It is gated at runtime by `ApplicationInfo.FLAG_DEBUGGABLE` (`WorkflowPreview.allowed`, `WorkflowPreviewScreen.kt:72-74`, re-checked at `:84-85`). The route is registered only if `previewAllowed` (`MainActivity.kt:454,619`).
   - Reached from Settings > About > "Sync stages (developer preview)" (`Places.kt:23,51`; `SettingsScreen.kt:62,134`) or `--es open workflow`.
   - **It ships in release bytecode** (dead at runtime). Its code and `WorkflowStatusCard` stay in the APK unless R8 proves them unreachable, which it cannot do for a runtime flag.
3. **Launch flags** `--ez demo`, `--es pretend <stage>` (`MainActivity.kt:337-360`, `ui/PretendSync.kt`) are debuggable-only runtime switches.

**Where a "Motion Playground" should hook in:** copy the orb-lab split exactly.
- Add `ui/motion/MotionPlaygroundEntry.kt` in `app/src/debug/java/...` (real composable) and `null` stubs in `app/src/perf/...` and `app/src/release/...`.
- Register `motionPlayground?.let { composable("motion") { … } }` next to `MainActivity.kt:621`.
- Add `"motion"` to the debuggable `open` allow-list at `MainActivity.kt:400`.
- Optionally add a Settings > About row whose presence is `motionPlayground != null`, not `FLAG_DEBUGGABLE`, so the row and code both vanish from release.
- Consider merging the orb lab into it: one "Motion lab" with Orb · Ambient · Transitions · Specs tabs.
- Do **not** follow the `workflow` pattern, which keeps dev code in main.

---

## 7. Top 10 UI/UX issues, ranked by user impact

1. **The product's core promise is spread over five overlapping places.** The proof line goes to one of three destinations depending on state (`HomeScreen.kt:430-435`), and Proof, Statements, Ledger health and Sources coverage restate one another (`ProofScreen.kt`, `SourcesScreen.kt:787`, `HealthScreen.kt:125-134`). Users cannot form a model of "where do I check it adds up". *Fix:* one Trust page (Proof) with sections; Health becomes its "Issues" section.
2. **Home is long and repeats itself.** Count the parts: greeting, demo/stale banner, setup guide, net worth hero, proof line, 4 quick actions, 3 tiles, Brief, period chips, cash-flow card, spend card, pinned tag, attention rows, accounts, cards, bills and investments widgets (`HomeScreen.kt:211-400`). In bank appears as both a tile and the Accounts widget. "Review" and "Budget" quick actions duplicate Profile and widgets. *Fix:* cut to hero + proof, one "This month" card, attention, and at most two widgets.
3. **Too many near-duplicate analysis pages:** Flow vs Breakdown vs Category vs Budget, and Recurring vs Bills vs Routines (section 3, items 2–3). Each is a separate route with its own period chips. *Fix:* merge into a "This month" page and a "Bills & subscriptions" page.
4. **Navigation hierarchy is inverted.** Sources (sync plumbing) holds a tab, while Ask, Bills and Budget live in a floating button or behind the avatar. Profile is a 19-row hub reachable only through a tiny avatar (`Places.kt:31-36`). *Fix:* re-rank the tabs (Home · Transactions · Invest · Bills or "Plan"), and move Sources under Profile/Settings with the pill as its live surface.
5. **The Ask orb never expresses its state where it matters.** Seven moods exist (`OrbMotion.kt:6,45-56`), but production uses only Idle and Pressed (`Scaffold.kt:335`). Tapping the orb takes you to a page without it, where "thinking" is a coin Loader (`AskScreen.kt:668-689`). The continuity Gemini-style UIs rely on is missing. *Fix:* put the orb (or the ambient band from section 5) in Ask's header, driven by Thinking/Responding, and use a shared-element hand-off from the bar.
6. **Three Ask/search entry points that disagree.** The Home disc opens "Ask or search" (`HomeScreen.kt:207`, `SearchScreen.kt:69`), the bar orb opens Ask, Ledger has its own search field, and Profile has an Ask row. *Fix:* the orb is Ask; search lives in Ledger; remove the Home disc or point it at Ledger search.
7. **The orb animates at about 60fps forever on every tab** (`AssistantOrb.kt:72-86`; NORMAL frame-rate vote on API 35+, `OrbFrameRate.kt`). It is a battery and thermal cost on the screens people leave open, for a decorative idle state. *Fix:* idle on a slow duty cycle (for example, animate 3s after a page appears or the bar is touched, then hold a still frame), or a LOW frame-rate category when Idle.
8. **Reduced motion is fragile.** `reducedMotion()` is captured once and never updated (`Components.kt:219-224`); it ignores partial scales; `InvestmentsScreen.kt:224` pulses without checking it. *Fix:* observe the setting with a `ContentObserver` into a `CompositionLocal`, provide it at the root, and guard all infinite transitions.
9. **Inconsistent transitions and motion specs.** NavHost durations are literals that are not `PbMotion` (`MainActivity.kt:486-499`). The shared logo transition works only from Ledger (`MainActivity.kt:573,589`), not from Home, Account, Review, Search or Tag rows. About 25 ad hoc specs are scattered (section 4). The same tap therefore feels different depending on where you came from. *Fix:* add `PbMotion.nav`, and provide `LocalPageScope` on every route that renders `TxnCard`.
10. **Theme and chrome polish.**
    - Black cold-start window and dark bar icons for light-theme users (`res/values/themes.xml`; `MainActivity.kt:336` vs `:375-378`).
    - The paper theme's flat surfaces rely on a hairline only, and M3's surface containers are all collapsed to one colour (`Theme.kt:142`), so sheets and menus have no depth.
    - The floating bar, sync pill (+88dp) and 148dp scrim stack about 150dp of chrome over content on every tab (`MainActivity.kt:630-636`, `Scaffold.kt:48,349`).
    - Off-token greys on the sync coins (`ProgressArc.kt:188,254,257`) and the off-scale 12sp pill (`Components.kt:305`).
    - *Fix:* a `values-night` + light `windowBackground` (or SplashScreen API); add `surfaceContainerHigh` for sheets; let the pill dock into the bar instead of floating above it.

Honourable mentions:
- 31 hand-rolled bottom sheets with no wrapper (save buttons below the fold were a past P1).
- `WorkflowStatusCard` (178 lines) ships in release, used only by the dev preview.
- Home reserves 340dp/150dp blank boxes while loading (`HomeScreen.kt:239,242`) instead of skeletons, so the first paint is an empty glow.
