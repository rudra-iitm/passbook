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
| Type | `PbType`: display and amount styles, heading, body, bodyStrong, caption, label, control, source | Amount styles carry tabular figures |
| Space | `PbSpace` s1 4 · s2 8 · s3 12 · s4 16 · s5 24 · s6 32 · s8 48 dp | All padding and gaps |
| Radius | `PbRadius` sm 8 · md 12 · lg 20 · xl 28 dp | sm badges, md controls and nested blocks, lg cards, xl sheets |
| Motion | `PbMotion` short 150 · medium 300 · long 460 ms; `standard` easing (0.2, 0, 0, 1); springs `spatial` (0.9, 700), `spatialFast` (0.9, 1400), `effects` (1.0, 1600) | Things that move use springs; things that only fade use a short tween with no overshoot |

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

## Out of line (measured in the 18 Dec audit, not yet fixed)

- About 650 literal `dp` values in `ui/` bypass `PbSpace`.
- 31 bottom sheets are built by hand; one `PbSheet` wrapper should own shape, scrim and drag handle.
- Navigation transitions (`MainActivity.kt`) use literal 220/320/160 ms instead of `PbMotion`.
- The Ask orb animates at about 60 fps on every tab even when idle; it should idle still or at a low frame rate.
- The shared logo transition from a row to the transaction page works only from the Transactions tab.
- No elevation token.
- The Transactions list does not use `animateItem` (Home, Bills and Ask do).
