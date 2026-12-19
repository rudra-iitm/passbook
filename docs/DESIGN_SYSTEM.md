# Design system

The rules every Passbook screen follows, where they live in code, and what is still out of line. Tokens are in
`app/src/main/java/app/passbook/ui/Theme.kt`; components in `ui/Components.kt` and `ui/Scaffold.kt`; motion pieces in `ui/motion/`.

## Principles

1. **The figure is the hero, and it is never decorated.** Money is set in tabular digits with Indian grouping, the ₹ small and
   raised, paise smaller still. Nothing moves behind a figure while it is being read, and no light is brighter than the text.
2. **Every claim shows its evidence.** "Confirmed" appears only when a statement that adds up says so (see
   `RECONCILIATION_ENGINE.md`). Uncertainty is said in words ("Possible match", "no statement yet"), never as a percentage.
3. **State reads by shape before colour.** The Assurance glyph (dashed ring → ring → half → filled tick, or ×) works in grey.
4. **Motion says something happened or is happening.** It is never idle decoration. With Android's "Remove animations" on, every
   motion has a still form that says the same thing.
5. **Plain words.** Sentences a person would say, no jargon ("reconciled", "confidence"), no dashes in place of sentences.

Patterns studied for this pass (on Mobbin, December 2026, notes in `docs/research/2026-12-18/mobbin-notes.md`):
- **Gemini**: the gradient glow is a *state* signal — it blooms while the model works and settles when done. Adopted as the page's
  ambient light during a sync.
- **Linear**: one status glyph family whose fill is the progress. Adopted as the Assurance glyph.
- **N26**: a plain-language verification row ("Looks good. The name matches…"). Adopted as the evidence row's headline.
- **Airbnb**: a stat trio with hairlines and a trust pill ("Prices include all fees"). Candidate for the Trust page header.

## Tokens

| Token | Values | Use |
|---|---|---|
| Colour | `InkColors` (dark) and `PaperColors` (light), chosen by the owner (Light / Dark / System) | Never a literal colour in a screen; `PbData.hueFor(name)` gives a payee or category the same hue everywhere |
| Type | `PbType`: display and amount styles, heading, body, bodyStrong, caption, label, control, source. Each style above 18 sp is drawn from Google Sans Flex at its own optical size (`PbFont.at(size, width)`); figures are a touch narrower (96–98% width) | Amount styles carry tabular figures below 28 sp |
| Space | `PbSpace` s1 4 · s2 8 · s3 12 · s4 16 · s5 24 · s6 32 · s8 48 dp | All padding and gaps |
| Radius | `PbRadius` sm 8 · md 12 · lg 20 · xl 28 dp | sm badges, md controls and nested blocks, lg cards, xl sheets |
| Motion | `PbMotion` short 150 · medium 300 · long 460 ms; page in 240 · page out 90 ms; `standard` easing (0.2, 0, 0, 1); springs `spatial` (0.9, 700), `spatialFast` (0.9, 1400), `effects` (1.0, 1600), `effectsFast` (1.0, 3800) | Things that move use springs; things that only fade use a short tween with no overshoot |

## Components added in this pass

| Component | File | What it does | Still form |
|---|---|---|---|
| `Modifier.ambientLight(tone, c, working)` | `ui/motion/Ambient.kt` | Three soft lights in the page's own tone drift on slow Lissajous paths in the top 560 dp while `working`; they fade in and out over 1.1 s. At rest it draws nothing, so pages and screenshot tests are unchanged. Frame clock runs only while lit, throttled to 30 fps. | The same glow, held still |
| `RollingAmount(minor, style)` | `ui/motion/Figures.kt` | Each digit place rolls up or down only if it changed, right to left with a 28 ms stagger, 420 ms emphasized easing. A screen reader hears the whole amount once. Shrinks to fit rather than wrapping. | Plain `Amount` |
| `AssuranceGlyph(state)` | `ui/motion/StatusGlyph.kt` | Unchecked (dashed ring), NeedsLook, Partial (half), Confirmed (fill on a spring, tick drawn after 90 ms), LeftOut (×). Content description is the state's sentence. | Drawn at its end state |
| `ReducedMotion.of(context)` | `ui/Components.kt` | One process-wide observer of Android's animator scale, so turning "Remove animations" on or off takes effect at once (it was read once at start). | — |

Where they are used: every page made with `Screen()` gets the ambient light while a sync runs; Home's net worth figure rolls; the
transaction page's Record card leads with the Assurance glyph and its evidence.

## Motion Playground (debug builds only)

`app/src/debug/java/app/passbook/ui/motion/MotionPlayground.kt`. Release and perf builds define the entry as `null`, so the route
does not exist there; MainActivity accepts the launch argument only when the build is debuggable.

```bash
adb shell am start -n app.passbook/.MainActivity --ez demo true --es open motion
```

Global controls: theme (Ink / Paper), pace (0.5× / 1× / 2×), remove animations. Sections, each with its variants side by side and
the chosen one marked: ambient light (still / breathe / drift; working toggle; tone, intensity, period, number of lights), a balance
that changes (cut / count-up / roll), how sure a payment is (all glyph states; tap to step), durations and curves (replay), rows
arriving and leaving, opening detail in place, under the finger (press scale), saying "working" without a spinner. Figures in it
are invented.

## Second pass: reading as designed rather than generated (18 Dec 2026)

Every main screen was captured before the pass and critiqued for the patterns that make an app look assembled from a kit. What
was found, and what each became:

| Seen | Now | Where |
|---|---|---|
| A strong purple-blue wash behind every page, with an accent light on top | One quiet light in the page's tone, over the top 460 dp only; a pinned header draws the same slice (`drawBackdrop`) so it never shows as a band | `Scaffold.kt` |
| Every secondary page opened on the same centred big number | **One left edge.** `PageHero` is left-aligned with its label above; only Home centres its figure, as the app's signature | `Components.kt`, every page with a hero |
| Large figures drawn with the body-text cut, so they looked blown up | Each style uses Google Sans Flex at its own optical size; text at 18 sp and below keeps the default cut, since the smaller cuts set wider | `Theme.kt` |
| Four tinted circles as shortcuts | A ruled toolbar: icon over name, hairlines between, nothing filled; Add in the accent as the main action; one per line at large text sizes | `QuickActions`, `NetWorth.kt` |
| Three identical stat tiles for In bank / Investments / On cards | One ruled strip with a bar of the three parts above it, drawn out from the left once | `NetWorthParts`, `PartsBar` |
| The month's summary in yet another card | A paragraph on the page: the one thing on Home meant to be read, not scanned | `BriefCard.kt` |
| Ask opened on a grid of icon cards that scrolled sideways, half hidden | A short index of questions, one per line, all visible; the greeting is a quiet line over a single title | `AskScreen.kt` |
| Cards hid two of its three figures behind a swipe, with dots | The total as the figure, what is due and unbilled side by side beneath it | `CardScreens.kt` |
| Accounts had only a small "in all" line | The same hero as every other page: "In your banks" | `AccountScreens.kt` |
| A page's title scrolled away and nothing said where you were | A slim bar fades in with the title (or, on Home, the net worth) once the page's top has gone under it | `CompactBar`, `Scaffold.kt` |
| The launch window was black in the light theme | The window and the system launch screen use the phone's own light or dark ground | `res/values*/themes.xml` |

Rules this pass adds:

1. **Vary density.** Figures to compare go in cards or ruled strips; prose sits on the page; shortcuts are type, not buttons.
2. **One left edge.** Everything on a secondary page starts at the same inset. Centring is reserved for Home's figure.
3. **Nothing hidden behind a gesture nothing asked for.** No pagers for three numbers, no sideways rows that cut items off.
4. **Fills mean something.** A filled shape is either chosen (a selected chip) or the main action; a shortcut is not filled.

## Navigation after the phone build's features (18 Dec 2026, night)

- **Bar**: Home · Transactions · Investments · Bills. Gmail and statements is a page (`SourcesRoute`), reached from Settings,
  Connected accounts; it is not a tab, so it takes the neutral tone of the page it opens over.
- **Profile** is short: your money (Accounts, Cards, Budget, Goals), then More and Settings. **More** groups the rest by the job a
  person comes to do: Plan ahead, Sort it, Check it. Each group answers "why would I open this?", not "what kind of screen is it?".
- **Sync** is a quiet line at the foot of Home (`SyncLine`), not a pill at the top: it is checked now and then, not watched.
- **One figure per job**: Safe to spend is the large figure on Budget and a single line on Home; the plan card shows one total and
  four lines, never the whole table.
- **No bar at the top when scrolled.** The slim bar that appeared once a page's title scrolled away painted its own copy of the
  page's light, which the moving glow behind the page never matched, so it read as a hard-edged band (on Home it also repeated
  the net worth). Now the top of the list fades out into the page's own light (`Modifier.veil`: hidden for the 52dp of the
  floating row, whole again by 104dp), and on a page with a way back the back circle and the page's name float on it. Home
  shows nothing there.
- **Lists that choose** (`PickList` in the goal sheet): whole-row toggles with a check circle, each row naming the thing and its
  value, so a choice is never made without seeing what it is worth.

## Out of line (measured in the 18 Dec audit, not yet fixed)

- About 650 literal `dp` values in `ui/` bypass `PbSpace`.
- 31 bottom sheets are built by hand; one `PbSheet` wrapper should own shape, scrim and drag handle.
- No elevation token.

Fixed in the second pass: navigation transitions now use `PbMotion` (`pageIn`, `pageOut`, `spatial`); the Ask orb draws at about
30 fps while idle (not yet measured on a device); the shared logo transition works from every page, since every route has its own
transition scope; the Transactions list uses `animateItem`.
