# Motion and craft, second pass (18 Dec 2026, evening)

Research for the UI and motion pass that followed the phone test. Gathered by a research agent from official docs and design
write-ups; what it could not verify is marked. What was adopted is in `docs/MOTION_RESEARCH.md` and `docs/DESIGN_SYSTEM.md`.

## Material 3 motion values (verified in androidx source)

| Scheme | Spatial fast / default / slow (damping, stiffness) | Effects fast / default / slow |
|---|---|---|
| Standard | 0.9/1400, 0.9/700, 0.9/300 | 1.0/3800, 1.0/1600, 1.0/800 |
| Expressive | 0.6/800, 0.8/380, 0.8/200 | as Standard |

Sources: `compose/material3/.../tokens/StandardMotionTokens.kt` and `ExpressiveMotionTokens.kt` in androidx.
Durations (`MotionTokens.kt`): short 50–200, medium 250–400, long 450–600 ms. Emphasized (0.2, 0, 0, 1); emphasized decelerate
(0.05, 0.7, 0.1, 1); emphasized accelerate (0.3, 0, 0.8, 0.15).
Material Components Android (`docs/theming/Motion.md`): container transform 300 ms in, 250 ms back; shared axis and fade through
300 ms; fade 150 ms in, 75 ms out. Not verified: fade through's 0.92 starting scale (the m3.material.io pages need JavaScript).

Passbook's `spatial` (0.9/700) and `spatialFast` (0.9/1400) are already Standard's default and fast spatial springs.

## Navigation

- Row to detail as a container transform: `sharedBounds` on both surfaces, `sharedElement` on the logo, `skipToLookaheadSize()`
  on body text, `OverlayClip(RoundedCornerShape)`; data-class keys; the floating bar kept above with
  `renderInSharedTransitionScopeOverlay`. No interop with dialogs or bottom sheets.
  (developer.android.com/develop/ui/compose/animation/shared-elements)
- Predictive back: navigation-compose 2.8.0+ scrubs NavHost's pop transitions with the gesture; on by default from Android 15 and
  for targetSdk 36. Google's example: pop exit `scaleOut(0.9)` about the centre. A back callback used for logging disables the
  system animation. (developer.android.com/develop/ui/compose/system/predictive-back-setup)

## Scroll-linked motion

Read scroll in the draw or layout phase (`graphicsLayer {}`, `offset {}`), `derivedStateOf` for thresholds. Large title as item 0,
small bar title fading in past it, divider only once collapsed. Hero parallax suggestion (agent's, not sourced): translate at half
the scroll, scale toward 0.85, fade out, never above 1.

## Haptics

Compose UI 1.8+: Confirm, Reject, SegmentTick, SegmentFrequentTick, ToggleOn/Off, GestureThresholdActivate, GestureEnd,
ContextClick, VirtualKey. Platform: CONFIRM/REJECT API 30, TOGGLE/SEGMENT API 34; `HapticFeedbackConstantsCompat` falls back.
Use: Confirm on a save or a figure that adds up; Reject on a failure; SegmentTick per point while scrubbing a chart; toggles for
switches and filter chips. Never on scroll, tab taps or navigation. "Less is more" (developer.android.com/develop/ui/views/haptics/haptics-principles).

## Lists, charts, micro-interactions

- `animateItem` needs stable keys; for ledger rows placement spatial (0.9/700), fade in effects (1/1600), fade out (1/3800).
- Line draw-on 500–600 ms, emphasized decelerate; animate on first reveal only, morph on data change; no overshoot on values.
- Press: fast spatial down, default spatial up; under 300 ms, interruptible, transform and opacity only (emilkowal.ski).
- Pull to refresh: `PullToRefreshBox`, custom indicator from `state.distanceFraction`.
- Skeletons (NN/g): nothing under 1 s; prefer a still skeleton or slow pulse to shimmer.

## What reads as generated

Inter everywhere, purple accent, decorative gradients, identical cards and radii, donut top-right, three-dot onboarding, generic
empty states and polite vague errors; the test is whether a screen could belong to any product.
(builtin.com/articles/ai-design-slop-era; superdesign.dev/blog/why-ai-design-looks-generic; arxiv.org/pdf/2603.13036)

## Accessibility

48 dp targets; 4.5:1 text contrast under 18 sp, 3:1 for large text and for non-text marks such as the status ring (WCAG 1.4.11).
Compose's finite animations follow `ANIMATOR_DURATION_SCALE` (community sources, not official docs); infinite loops and custom
frame clocks need their own still form.

Reference apps: little was verifiable. Copilot Money's cash flow is built on interactive charts (Apple interview); CRED's NeoPOP
press is 50 ms; Linear built its own take on Liquid Glass without refraction. Claims about Things 3 and Revolut were not citable.
