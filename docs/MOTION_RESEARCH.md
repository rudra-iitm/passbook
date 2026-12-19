# Motion research

What was studied, what was chosen and rejected, and where each choice now lives. The full source-by-source log (with links and
what each page actually showed) is `docs/research/2026-12-18/motion-sources.md`; the Mobbin notes are
`docs/research/2026-12-18/mobbin-notes.md`.

## Sources

| Source | How it was studied | What it gave |
|---|---|---|
| Mobbin: Gemini (iOS) | Screens viewed in Chrome, idle and while generating | **The glow is a state signal**: it blooms into the upper half while generating, its hue moves teal → green → blue, header chips take the tint, and it settles to white when the answer arrives |
| Mobbin: "Linear animation" link | Opened in Chrome | The link resolves to a **Muse** "Invite friends" sheet, not Linear. Recorded as such; nothing taken from it beyond the sheet rising over dimmed content |
| Mobbin: Linear Mobile | Screens | One status glyph family whose fill is progress; dense inbox rows; floating capsule bar |
| Mobbin: Airbnb, N26 | Screens | Stat trio, trust pill; balance header; plain-language verification row |
| design.google, "Illustrating the Gemini App" | Read | Soft circle-based gradients; each animation has a start and an end; anticipation then release |
| Linear, "A calmer interface…" (Mar 2026) | Read | "Don't compete for attention you haven't earned": one ambient mover per screen at most |
| Material 3 motion (easing/duration tokens; Expressive physics) | Read | Standard scheme springs (ζ 0.9) as the base, expressive overshoot only for a moment |
| motion.dev (transitions, layout, AnimateNumber) | Read | Interruptible springs; per-digit number transitions |
| prompt-motion.com, hover.dev | Catalogue only | Micro-interaction vocabulary; nothing adopted directly |
| React Bits, Magic UI (Count Up, Number Ticker, Border Beam, Shimmer, Animated Gradient Text, backgrounds) | Pages and source read | Count-up and number tickers rejected (they pass through amounts that were never true); border beam considered as a working signal |
| GSAP, LottieFiles, Awwwards fintech | Summaries | Rejected as runtimes for an Android app; Lottie adds a dependency for effects Compose draws natively |

No public engineering breakdown of how the Gemini app renders its glow was found; ours is a reconstruction from the design write-up
and observed behaviour.

## Decisions

| Use | Chosen | Rejected, and why |
|---|---|---|
| A page while a sync works | **Ambient light**: three soft radial lights in the page's own tone on slow Lissajous paths, top 560 dp, fade in and out over 1.1 s, only while working (`ui/motion/Ambient.kt`) | *Breathe* (one pulsing wash): reads as a loading spinner. *Always-on drift*: competes with the figures and costs battery for no information. AGSL shader: needs API 33 (min is 29) and the Canvas version already looks right |
| A balance that changes | **Per-digit roll**: only changed places move, direction says up or down, staggered right to left (`ui/motion/Figures.kt`) | *Count-up*: shows totals that never existed, which a ledger must not do. *Cut*: correct but the change goes unseen |
| How sure a payment is | **Assurance glyph** after Linear: one ring, fill is progress, tick drawn on after the fill (`ui/motion/StatusGlyph.kt`) | Colour-only chips: fail in grey and for colour-blind readers |
| Opening detail in place | **Content-size spring** (the card grows, text fades in) — keeps the row under the finger | `expandVertically`: clips text while it opens |
| Press | **0.975** scale on a quick spring | 0.95 reads as a toy; 0.99 is not felt |
| Saying "working" in a card | **Quiet bar** for a figure not read yet | *Edge light* around the card: two working signals on one page compete, and it draws the eye to a card with nothing to read |
| Rows arriving | `animateItem` with stable keys (Home, Bills, Ask, and since the second pass the Transactions list's days) | Lateral slide-ins: read as navigation |
| Going between tabs | Fade through: the new tab fades in over 240 ms while growing from 98.5%, the old one fades out in 90 ms | Sliding sideways: tabs are peers, not a sequence, so a direction would be invented |
| Going deeper and back | The new page fades in and comes in from an eighth of the width; the page under it moves a sixteenth the other way. Back reverses it. The app targets Android 16, where predictive back is on by default, so the back gesture should scrub it (not yet tried by hand) | A full-width slide: heavy for a list → detail step that happens dozens of times a session |
| A page's figure as it scrolls | It shrinks to 94% towards its baseline and fades as it passes under the top edge; the slim bar shows the figure at the moment it is gone. It moves with the page, never against it | Parallax (slower than the page): tried, and it slid the fading figure into the shortcuts below |
| A figure that changes with a choice (Cash flow periods) | The per-digit roll, with the figure's own tracking kept (each place was set looser than the still figure) | Cut: the change is unseen |
| Under the finger | A tick as the finger crosses each day on a chart; the switch's own on and off ticks; chips tick when chosen | A tick on every tap, scroll or tab: noise that teaches the hand to ignore it |
| Idle orb | About 30 frames a second while idle, full rate when pressed or working | Still: it is the one living thing in the bar, and its slow drift is what says it can be asked |

## Rules that came out of it

1. At most one thing moves continuously on a screen, and only while something is happening.
2. Things that move use springs (they can be interrupted); things that only fade use a short tween with no overshoot.
3. Expressive overshoot is kept for one moment: a payment becoming confirmed.
4. Every motion has a still form for "Remove animations" that says the same thing; the setting is observed live.
5. Nothing animates behind a figure brighter than the figure.
6. Draw-phase only where possible: the ambient light reads its clock in `drawBehind`, and a hero's scroll fade reads the list in
   `graphicsLayer`, so neither recomposes the page.
7. Haptics only where a hand would expect a feel: crossing a mark, flipping a switch, choosing. Never on scroll, tabs or navigation.

Sources for the second pass are summarised in `docs/research/2026-12-18/motion-craft-2.md`.

## Where to try them

The Motion Playground (debug builds only) shows every variant above side by side, in both themes, at 0.5×/1×/2× pace and with
animations removed:

```bash
adb shell am start -n app.passbook/.MainActivity --ez demo true --es open motion
```

Checked on the emulator (Android 16, sample data) on 18 Dec 2026: Home's figure renders with the rolling component; the
playground's sections render and respond; the transaction page shows the Assurance glyph and its evidence.
