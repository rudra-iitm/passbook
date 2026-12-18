# Motion-design research: premium personal-finance Android app (Jetpack Compose)

Date: 2026-12-18. Scope: research only, no code edits. Target: minSdk 29. AGSL `RuntimeShader` only on API 33+, so every shader effect needs a Canvas fallback.

Status legend used below: **[loaded]** = page fetched and read; **[summary]** = fetched, but only an auto-summary or headings were usable (interactive demo or JS-heavy page); **[not loaded]** = could not inspect, or seen as a search snippet only.

---

## 0. TL;DR (what to build)

| Use case | Pattern selected | Compose core | Phase cost |
|---|---|---|---|
| Balance header ambient | Gemini/Aurora-style soft glow: 4 Gaussian blobs on slow Lissajous paths, top-anchored vertical mask, static dither | AGSL `RuntimeShader` in a `DrawModifierNode` (33+); `drawWithCache` + `Brush.radialGradient` blobs (29–32) | Draw only |
| Balance number change | Per-digit roll (odometer). Only changed digits move; direction encodes up/down. No count-up through fake intermediate totals | `AnimatedContent` per digit slot + `SizeTransform`, `slideInVertically`/`slideOutVertically` | Recompose once per value change; animation in layout/draw |
| List insert/remove | Fade + placement spring. No lateral slide-ins. Optional 1.2 s "new" tint | `Modifier.animateItem(...)` with stable keys | Placement-phase |
| Expand/collapse txn details | Height expands with a spatial spring; content fades with an effects spring | `AnimatedVisibility(expandVertically + fadeIn)` inside item + `animateItem()` on neighbours | Layout per frame, one item |
| Unmatched → matched | Chip colour crossfade (effects spring) + small icon pop (expressive fast spatial) + a check path drawn on + haptic | `AnimatedContent` keyed on status, `animateColorAsState`, `PathMeasure.getSegment` | Draw-phase except one recomposition |
| Bottom sheet | M3 `ModalBottomSheet`; inner step changes via `AnimatedContent` + `SizeTransform` | `MotionScheme.standard()` springs | Layout during resize only |
| Press feedback | Scale 1 → 0.97 + slight tonal overlay | `graphicsLayer { }` lambda reading an `Animatable` | Draw-phase only |
| AI processing (not bouncing dots) | "Comet" border sweep (sharp head, diffuse tail) around the card + shimmer across placeholder text | `drawWithCache` + `Brush.sweepGradient` rotated in draw; `BlendMode.SrcIn` text mask | Draw-phase only |

Motion stance: Material 3 **Standard** motion scheme as the base (near-critically damped springs, ζ = 0.9; reads as calm and trustworthy). Expressive springs only for one or two "moments" (status matched, first-run). Linear's principle, "Don't compete for attention you haven't earned", applies: at most one thing moves continuously on screen, and it is the ambient header.

---

## 1. Source-by-source pattern log

### 1.1 prompt-motion.com [loaded]
- **What it is:** a library of AI-generated motion-graphics **videos** (made with Claude Opus / ChatGPT), each with the prompt or "skill" behind it. These are marketing or explainer reels, not UI components.
- **Finance-app use:** none in-product. It could feed App Store preview videos or an onboarding reel.
- **Verdict: REJECT for in-app motion.** It is video content, not interaction patterns. It has no timing or easing data that maps to Compose.

### 1.2 motion.dev: transitions / springs [loaded] https://motion.dev/docs/react-transitions
- **What it does:** springs can be physics-based (`stiffness`, `damping`, `mass`, which carry the velocity of an interrupted gesture) or duration-based (`visualDuration` + `bounce`). `bounce: 0` is critically damped. A negative bounce is overdamped: it starts fast and settles slowly with no overshoot. Default tween duration is 0.3 s.
- **Why it works:** `visualDuration` separates "when it looks done" from the tail of the settle, so a spring can be coordinated with time-based animations. Physics springs keep velocity when interrupted, so there is no hitch when the user re-triggers an animation mid-flight.
- **Finance use:** every interruptible spatial motion (sheet drag release, expand then collapse quickly, press/release).
- **Compose:** `spring(dampingRatio, stiffness)` is the physics form. Compose has no `visualDuration`, so use M3's published spring-to-curve table (section 2) to reason about perceived duration. `Animatable.animateTo` keeps velocity automatically when retargeted.
- **Perf:** n/a (concept).
- **Verdict: SELECT (concept).** Use springs for anything spatial or interruptible, and tweens only for opacity crossfades in `AnimatedContent`.

### 1.3 motion.dev: layout animations [loaded] https://motion.dev/docs/react-layout-animations
- **What it does:** the `layout` prop animates size and position changes (list reorder, add/remove, `justify-content` flips) using CSS `transform` (FLIP), not width/height. `layoutId` enables shared-element transitions. `mass: "auto"` makes big elements feel heavier. `layoutScroll` is needed inside scroll containers.
- **Why it works:** it animates transforms rather than layout, so it is cheap. "Adaptive acceleration" caps the number of compositor layers alive at once.
- **Finance use:** list insertion/removal; transaction row → transaction detail (shared element).
- **Compose:** `Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec)` is the FLIP analogue. Placement is an offset applied at placement time with no re-measure. Defaults (verified in androidx source `LazyItemScope.kt`) are `spring(stiffness = StiffnessMediumLow)` for all three. For row → detail, use `SharedTransitionLayout` + `Modifier.sharedBounds()`.
- **Perf:** placement-phase only. `animateContentSize` re-measures every frame, so avoid it on long lists.
- **Verdict: SELECT.**

### 1.4 motion.dev: AnimateNumber [loaded] https://motion.dev/docs/react-animate-number
- **What it does:** a number ticker built on layout animations. Each part (prefix, integer, fraction, suffix) gets its own transition for `layout`, `y` and `opacity`. It uses `Intl.NumberFormat` for locale/currency. The doc example uses `y: { type: "spring", visualDuration: 0.4, bounce: 0.2 }` and `layout: { duration: 0.3 }`.
- **Why it works:** digits slide vertically while the container width animates when the digit count changes (e.g. $9,999 → $10,000), so the layout never jumps. Locale-aware formatting is built in.
- **Finance use:** **balance number change**, category totals, budget remaining.
- **Compose:** see 3.2. Note: the live "Number counter" example is Motion+ (paywalled) and could not be inspected.
- **Verdict: SELECT the pattern (per-digit roll + animated width).** For money, set bounce to ~0: use a spring with ζ = 0.9, whose overshoot is about 0.15%, i.e. invisible.

### 1.5 hover.dev [loaded: homepage/catalog only]
- **What it is:** React + Tailwind + Framer Motion copy-paste components: Wet Paint / Encrypt buttons, navbars, carousels, loaders, stats, countdown, toggles, and more.
- **Why it (sometimes) works:** playful hover states for marketing sites.
- **Finance use:** almost none. The "Encrypt" scramble-text button and wet-paint drips are gimmicky for money UI and depend on hover, which phones do not have.
- **Note:** individual component demos are interactive JS and were not inspected one by one.
- **Verdict: REJECT.** Hover-centric, marketing-flavoured, and no mobile equivalent of hover.

### 1.6 React Bits backgrounds
**Aurora [loaded]** https://www.reactbits.dev/backgrounds/aurora
- "A soft, calm aurora that flows across the top of the page." Props: `height 0.45`, `amplitude 1`, `blend 0.5` (edge softness), `glow 0.6`, `layers 1–3` (extra layers fainter, for depth), `speed 1`, `intro` (fades in on mount), `paused`, `time` (drive from your own clock, e.g. scroll), `lightMode` (pastel on white), `dpr` capped at 2.
- **Why it works:** it is top-anchored and occupies about 45% of the height, with a soft falloff edge, one slow flow, an intro fade, and resolution capped for cost. That is exactly the Gemini-glow recipe.
- **Finance use:** **balance header ambient**.
- **Verdict: SELECT the concept** (top-hung, ~45% height, soft blend, intro fade, pausable, external clock, resolution cap). Implement our own AGSL/Canvas version (section 4) rather than porting WebGL.

**Silk [loaded]** https://www.reactbits.dev/backgrounds/silk
- Satin folds with glossy sheen, grain (`noiseIntensity 1.5`), click ripple, and default `speed 5`.
- **Verdict: REJECT** for the header. High-frequency folds and specular sheen compete with the balance figure. **Keep one idea: fine grain/noise**, used to kill gradient banding (we use static dither).

**Iridescence [summary]** https://www.reactbits.dev/backgrounds/iridescence
- A liquid iridescent surface stirred by the cursor.
- **Verdict: REJECT.** The rainbow oil-slick look reads as "crypto/novelty", and the cursor interaction has no touch equivalent.

**Liquid Chrome [summary]** https://www.reactbits.dev/backgrounds/liquid-chrome
- Chrome ribbons swirling through a dark pool, rippling under the cursor.
- **Verdict: REJECT.** High contrast and constant attention-grabbing, and it would need a heavy shader on low-end API 29 devices.

**Gradient Blinds [summary]** https://www.reactbits.dev/backgrounds/gradient-blinds
- Satin gradient blinds lit by a spotlight that follows the cursor.
- **Verdict: REJECT.** Stripe structure fights list content and the spotlight depends on the cursor. A one-off, scroll-driven static version could suit a marketing/onboarding screen.

### 1.7 React Bits Count Up [loaded page + GitHub source] https://www.reactbits.dev/text-animations/count-up
- **What it does** (from the raw source `CountUp.jsx`): `mode: 'count'` (default, 2 s, `easeOut` = cubic-bezier(0.33, 1, 0.68, 1)) or `mode: 'roll'` (odometer). Roll mode has a 0.07 s per-column stagger capped at 40% of the total, an optional "spring" easing with 6% overshoot, and a **vertical SVG motion blur whose stdDeviation scales with digit speed**. It honours `prefers-reduced-motion` by jumping to the end value.
- **Why it works:** roll mode, the stagger, and velocity-proportional blur sell real mechanical motion. The reduced-motion check is built in.
- **Finance use:** **balance change** (roll mode). Count mode is rejected for balances (see verdict).
- **Compose:** per-digit `AnimatedContent`. Fake the motion blur cheaply by fading alpha mid-slide (a blur via `RenderEffect` per digit per frame is not worth it).
- **Verdict: SELECT roll mode; REJECT count mode for money.** A 2 s count-up shows totals the user never had (e.g. $1,203.17 → passes through $3,000 → $4,812.55). That is misleading in a finance context, and 2 s is too slow for a value the user is waiting to read.

### 1.8 Magic UI Number Ticker [loaded page + GitHub source] https://magicui.design/docs/components/number-ticker
- **What it does:** `useSpring(motionValue, { damping: 60, stiffness: 100 })` interpolates the number and writes `textContent` directly with `Intl.NumberFormat` and `tabular-nums`. It starts when in view (`useInView once`).
- **Why it works:** writing text outside React rendering avoids a re-render per frame; that is the web equivalent of draw-phase-only. `tabular-nums` prevents width jitter.
- **Finance use:** only for **non-monetary** "hero stats" on first reveal (e.g. "142 transactions categorised this month").
- **Compose:** `Animatable(0f).animateTo(target, spring(1f, 200f))`, read in a `Text` (this recomposes the `Text` each frame, which is acceptable for a single small Text). Or draw via `TextMeasurer` in `drawBehind` for draw-only. Use `fontFeatureSettings = "tnum"`.
- **Verdict: SELECT tabular figures and the "start when visible" idea. REJECT continuous count-up for currency** (same reason as 1.7).

### 1.9 Magic UI Border Beam [loaded] https://magicui.design/docs/components/border-beam
- **What it does:** a light beam travels along the container's border. Defaults: `size 50`, `duration 6 s`, `colorFrom #ffaa40 → colorTo #9c40ff`, `borderWidth 1`. Demos also show two beams offset by half a period and a `reverse` option.
- **Why it works:** the motion is confined to a 1 px perimeter, so it signals "alive/working" without moving content. The gradient tail makes the motion directional.
- **Finance use:** **AI-processing indicator** (e.g. "Categorising…", "Reconciling statement…") on the card being processed. It replaces bouncing dots.
- **Compose:** in `drawWithCache`, build a rounded-rect `Path` (stroke) once. Each frame, `rotate(angle, pivot = center) { drawPath(path, Brush.sweepGradient(stops), style = Stroke(1.5.dp)) }`. Sweep stops follow Gemini's "sharp leading edge, diffuse tail": `0f to Transparent, 0.70f to Transparent, 0.97f to accent, 1f to Transparent`. Drive `angle` from `rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)))` and read it inside the draw lambda only. Note: rotating a sweep gradient around a rectangle makes speed uneven at corners. That is acceptable for a 1–2 px stroke; for exact uniform speed, use `PathMeasure.getSegment` on the perimeter.
- **Perf:** draw-phase only; one path draw per frame.
- **Verdict: SELECT.** Use a 2.4 s period while processing (6 s reads as decorative), then fade out with an effects spring on completion.

### 1.10 Magic UI Shimmer Button [loaded] https://magicui.design/docs/components/shimmer-button
- A shimmer light travels around the perimeter of a pill button (`shimmerDuration 3s`, `shimmerSize 0.05em`).
- **Verdict: REJECT for buttons.** Persistent shimmer on CTAs feels salesy in finance. The same mechanic is already covered by 1.9 for the AI state.

### 1.11 Magic UI Animated Gradient Text [loaded] https://magicui.design/docs/components/animated-gradient-text
- A gradient (`#ffaa40 → #9c40ff`, `bg-size 300%`) pans across the text. There is a `speed` prop.
- **Finance use:** the **AI-processing label** ("Analysing 23 transactions…"), as shimmer text alongside the border comet. Never on amounts.
- **Compose:** `Text` inside `Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithCache { val b = Brush.linearGradient(...); onDrawWithContent { drawContent(); translate(left = shift()) { drawRect(b, size = Size(size.width * 3, size.height), blendMode = BlendMode.SrcIn) } } }`. Here `shift()` is a lambda that reads the infinite-transition value in the draw phase. Do **not** animate `TextStyle(brush = …)`, because that recomposes and re-lays-out the text every frame.
- **Perf:** draw-phase only, plus one offscreen layer the size of the label.
- **Verdict: SELECT** (slow: 1.8–2.4 s pass, low-contrast highlight).

### 1.12 GSAP [summary] https://gsap.com/docs/v3/Eases/
- GSAP's ease visualizer; the default ease is `power1.out`, and `gsap.defaults()` sets global easing.
- **Finance use:** none as a library (web only).
- **Verdict: REJECT the library. SELECT the "defaults" idea:** expose motion tokens through a `CompositionLocal` so every component pulls the same specs (section 2). The interactive visualizer itself was not inspectable.

### 1.13 LottieFiles [summary] https://lottiefiles.com
- A library of 800k+ animations, AI generation, "Motion Tokens", a dotLottie runtime and CDN.
- **Finance use:** possibly onboarding or empty-state illustrations.
- **Compose:** `com.airbnb.android:lottie-compose` (`LottieAnimation`, `rememberLottieComposition`).
- **Perf:** Lottie renders on the main thread through Canvas. It is fine for one illustration and wasteful for list chips.
- **Verdict: REJECT for core UI states** (matched checkmark, loaders). Native Compose path animation is lighter, themable with dynamic colour, and has no asset pipeline. **Optional** for 1–2 onboarding illustrations.

### 1.14 Awwwards [summary] https://www.awwwards.com/websites/fintech/
- A fintech listing (e.g. "VELTO — Fintech App Concept"). It shows thumbnails only; individual sites were **not inspected**.
- **Verdict: REJECT as a source of concrete specs** (web marketing sites with scroll-jacking and WebGL heroes). It is useful only for mood.

### 1.15 Google Gemini gradient glow
- **design.google, "Illustrating the Gemini App" [loaded]** https://design.google/library/gemini-ai-visual-design
  - Gradients are Gemini's core visual metaphor, "more about energy than objectness". They have **sharp, almost opaque leading edges that diffuse at the tail**, which act as directional pointers.
  - "Each animation has a defined start and end point."
  - The speed of movement gives "a sense of anticipation, then release".
  - Rippling radial gradients are used for voice. Material shapes are "softened and blurred" for the thinking state, built from circles.
  - "When a system is hard to approach, the design must be soft": guided, pulsing gradient shapes.
- **Android overlay glow [loaded]** https://www.newsbytesapp.com/news/science/googles-gemini-gets-a-colorful-glow-on-android/tldr
  - A four-colour glow cycles red / yellow / green / blue, then **settles** into a blue-dominant glow (Aug 2025, Google app beta 16.30).
- **Technobugg "new animated background" [not loaded]**: search snippet only.
- **Not found:** there is no public engineering breakdown of how the Gemini app renders the glow (shader vs. blurred bitmaps). Section 4 is a reconstruction based on the design write-up and observed behaviour.
- **Takeaways:** (1) soft, circle-based blobs; (2) an intro that transitions in, then **settles** to a calm state (not a perpetual loud loop); (3) a directional comet shape for "working" indicators; (4) modulate the glow in response to events (input or processing), then return to rest.
- **Verdict: SELECT.** It is the basis for the balance header (section 4) and the AI indicator (1.9).

### 1.16 Linear
- **"A calmer interface for a product in motion" (Mar 12 2026) [loaded]** https://linear.app/now/behind-the-latest-design-refresh
  - Principles: "Don't compete for attention you haven't earned": navigation recedes so content leads. "Structure should be felt not seen": fewer and softer separators. Success is when "most people don't immediately notice what changed".
- **"A design reset (part I)" [summary]** https://linear.app/now/a-design-reset: design debt; redesigns need leadership buy-in. Not motion-specific.
- **Linear Mobile [summary]** https://linear.app/mobile: built natively in Swift and Kotlin "for performance". The focus is speed (inbox, snooze, create issue in seconds).
- **Not found:** no Linear blog post specifically about **mobile animation principles** came up in searches of linear.app/now.
- **Takeaways for us:** a motion budget (one ambient mover per screen); functional motion is fast (≤ 250 ms perceived); prefer native APIs over heavy runtimes; restraint is the brand.
- **Verdict: SELECT (as principles).**

### 1.17 Material 3 motion (easing/duration + Expressive physics)
- **Easing & duration tokens [loaded]** https://m3.material.io/styles/motion/easing-and-duration/tokens-specs
  - The page now notes that the easing/duration system is "no longer maintained" in favour of the physics system, but it is "still used for transitions".
  - Emphasized: path `M0,0 C0.05,0 0.133333,0.06 0.166666,0.4 C0.208333,0.82 0.25,1 1,1`.
  - Emphasized decelerate: (0.05, 0.7, 0.1, 1). Emphasized accelerate: (0.3, 0, 0.8, 0.15).
  - Standard: (0.2, 0, 0, 1). Standard decelerate: (0, 0, 0, 1). Standard accelerate: (0.3, 0, 1, 1).
  - Durations: short1–4 = 50/100/150/200 ms; medium1–4 = 250/300/350/400; long1–4 = 450/500/550/600; extra-long1–4 = 700–1000 ms ("ambient transitions that don't involve user input").
- **Motion physics system [summary]** https://m3.material.io/styles/motion/overview/how-it-works: two schemes (expressive and standard). Springs are defined by stiffness, damping and initial velocity. **Spatial** springs move position/size; **effects** springs animate colour/opacity.
- **Specs [loaded]** https://m3.material.io/styles/motion/overview/specs: a web spring-to-curve conversion table that gives perceived durations:
  - Expressive spatial: fast 350 ms, default 500 ms, slow 650 ms.
  - Standard spatial: fast 350 ms, default 500 ms, slow 750 ms.
  - Effects: fast 150 ms, default 200 ms, slow 300 ms.
- **Compose source (androidx-main) [loaded]**:
  - `StandardMotionTokens.kt`: spatial ζ = 0.9 with stiffness 1400 / 700 / 300 (fast / default / slow); effects ζ = 1.0 with stiffness 3800 / 1600 / 800.
  - `ExpressiveMotionTokens.kt`: spatial fast ζ = 0.6 / k = 800, default 0.8 / 380, slow 0.8 / 200; effects same as standard.
  - `MotionTokens.kt`: Compose's `EasingEmphasizedCubicBezier` is `(0.2, 0, 0, 1)`, a single-cubic **approximation** of the two-segment Emphasized path. Use `PathEasing` for the exact curve.

### 1.18 Android/Compose platform sources [loaded]
- `WindowRecomposer.android.kt`: Compose reads `Settings.Global.ANIMATOR_DURATION_SCALE` and observes it with a `ContentObserver`, exposing it as `MotionDurationScale` in the recomposer's coroutine context. Finite Compose animations scale with it.
- `InfiniteAnimationPolicy.kt`: `withInfiniteAnimationFrameNanos` applies the `InfiniteAnimationPolicy` (tests can pause infinite loops). Plain `withFrameNanos` ignores both the policy and the duration scale.
- `LazyItemScope.kt`: `animateItem` defaults (above). `AnimatedContent.kt`: `SizeTransform(clip = true, sizeAnimationSpec = …)`.
- Compose Brush doc https://developer.android.com/develop/ui/compose/graphics/draw/brush: the AGSL `RuntimeShader` + `ShaderBrush` + `drawWithCache` sample (`@RequiresApi(TIRAMISU)`, `layout(color) uniform half4`).
- JetLagged sample `SolarFlareShaderBackground.kt`: the production pattern. It uses a `Modifier.Node` + `DrawModifierNode` that holds one `RuntimeShader`/`ShaderBrush`, a `mutableFloatStateOf` time updated in `withInfiniteAnimationFrameMillis`, uniforms set in `draw()`, and an `SDK_INT >= TIRAMISU` check that falls back to `Modifier.simpleGradient()`.

---

## 2. Recommended motion token set (Compose)

Grounding: the M3 physics-system spring tokens (Standard scheme as the base; Expressive reserved for "moments"), the M3 easing/duration tokens for crossfades, and the extra-long range for ambient motion. All values are verbatim from m3.material.io and androidx token sources unless marked "ours".

```kotlin
// motion/FinMotion.kt  (illustrative; research only)
@Immutable
object FinMotion {
    // ---- Springs: spatial (position, size, scale) ----
    // M3 Standard scheme, ζ = 0.9 → ~0.15 % overshoot: calm, trustworthy.
    fun <T> quick()    = spring<T>(dampingRatio = 0.9f, stiffness = 1400f) // std fast spatial ~350 ms perceived
    fun <T> standard() = spring<T>(dampingRatio = 0.9f, stiffness = 700f)  // std default spatial ~500 ms
    fun <T> gentle()   = spring<T>(dampingRatio = 0.9f, stiffness = 300f)  // std slow spatial ~750 ms
    // M3 Expressive: ONLY for celebratory moments (matched, goal reached).
    fun <T> emphasized()      = spring<T>(dampingRatio = 0.8f, stiffness = 380f) // expr default spatial
    fun <T> emphasizedQuick() = spring<T>(dampingRatio = 0.6f, stiffness = 800f) // expr fast spatial (tiny icons only)

    // ---- Springs: effects (alpha, colour) — always critically damped ----
    fun <T> effectsQuick() = spring<T>(dampingRatio = 1f, stiffness = 3800f) // ~150 ms
    fun <T> effects()      = spring<T>(dampingRatio = 1f, stiffness = 1600f) // ~200 ms
    fun <T> effectsSlow()  = spring<T>(dampingRatio = 1f, stiffness = 800f)  // ~300 ms

    // ---- Easing (for tween-based crossfades / enter-exit) ----
    val Standard            = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardDecelerate  = CubicBezierEasing(0f, 0f, 0f, 1f)      // enter
    val StandardAccelerate  = CubicBezierEasing(0.3f, 0f, 1f, 1f)    // exit
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Emphasized = PathEasing(Path().apply {              // exact M3 two-segment curve
        moveTo(0f, 0f)
        cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
        cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
    })

    // ---- Durations (ms) — M3 tokens ----
    const val Short2 = 100; const val Short3 = 150; const val Short4 = 200
    const val Medium1 = 250; const val Medium2 = 300; const val Medium4 = 400
    const val Long2 = 500
    // ---- Ambient (ours; beyond M3 extra-long, "no user input") ----
    const val AmbientIntroMs = 900            // header glow fade-in (≈ extra-long2)
    val AmbientPeriodSec = 60f..110f          // Lissajous periods (non-repeating feel)
    const val ProcessingSweepMs = 2400        // AI comet border period
}
```

Usage rules (ours):
- Spatial motion uses springs; opacity and colour use effects springs. Tweens are used only inside `AnimatedContent` `fadeIn/fadeOut` and when a hard duration is needed.
- Enter animations use `StandardDecelerate` and exits use `StandardAccelerate` (M3 rule). Exits are faster than enters (e.g. 150 ms vs 250 ms).
- Wire M3 components through `MaterialTheme(motionScheme = MotionScheme.standard())` (material3 1.4+, `@ExperimentalMaterial3ExpressiveApi`), so the sheet, FAB and so on match the tokens. Provide `FinMotion` plus a `LocalReducedMotion` via `CompositionLocalProvider`.
- Budget: at most one continuously animating element per screen (the header glow); it pauses when scrolled away. Haptics accompany state changes, not decoration.

---

## 3. Concrete Compose approaches per use case

### 3.1 Balance header ambient gradient
See section 4 (algorithm + AGSL + fallback).
- **Perf:** draw-phase only (time is a float state read inside `draw()`). The GPU cost is trivial; the main cost is keeping RenderThread awake.
- **Mitigations:**
  - Stop the loop when the lifecycle is below RESUMED.
  - Stop it when the header has collapsed past ~90%.
  - Optionally update time only every 2nd frame for ~30 fps. Draw is not invalidated when the state does not change.
- **Verdict: SELECT.**

### 3.2 Number transition on balance change (per-digit roll)
```kotlin
@Composable
fun RollingAmount(amount: BigDecimal, format: NumberFormat, style: TextStyle) {
    val text = remember(amount) { format.format(amount) }          // e.g. "$12,480.55"
    var previous by remember { mutableStateOf(amount) }
    val up = amount >= previous
    SideEffect { previous = amount }
    val reduce = LocalReducedMotion.current
    Row(Modifier.clearAndSetSemantics {
            contentDescription = text; liveRegion = LiveRegionMode.Polite }
        .animateContentSize(FinMotion.standard())) {               // width change ($9,999 → $10,000)
        // Key slots from the RIGHT so cents/units stay aligned when digit count changes.
        text.reversed().forEachIndexed { i, ch -> key(i) {
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    if (reduce || !targetState.isDigit()) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else {
                        val dir = if (up) 1 else -1
                        (slideInVertically(FinMotion.standard()) { h -> dir * h } +
                         fadeIn(FinMotion.effects())) togetherWith
                        (slideOutVertically(FinMotion.standard()) { h -> -dir * h } +
                         fadeOut(FinMotion.effectsQuick()))
                    }.using(SizeTransform(clip = true))
                },
                label = "digit"
            ) { c -> Text(c.toString(), style = style.copy(fontFeatureSettings = "tnum")) }
        } }.let { } // (render in reversed order; layoutDirection-aware in real code)
    }
}
```
- Only the digits that changed animate (`AnimatedContent` does not transition when `targetState` is equal). Up rolls upward and down rolls downward, so direction carries meaning. Use colour only for the change delta (e.g. "+$42.10" chip), not for the balance itself.
- Optional stagger: add `delayMillis = i * 20` on enter from the rightmost changed digit (React Bits used 70 ms on web; 20–30 ms feels tighter on mobile). Cap the total at ≤ 450 ms.
- Accessibility: one semantics node holding the full formatted string; `liveRegion = Polite`.
- **Perf:** one recomposition per value change (N small `Text`s). Slides run in layout/draw. Fine.
- **Verdict: SELECT.** Count-up interpolation is REJECTED for currency.

### 3.3 List insertion/removal
```kotlin
LazyColumn(state = listState) {
    items(txns, key = { it.id }, contentType = { "txn" }) { t ->
        TransactionRow(t, Modifier.animateItem(
            fadeInSpec = FinMotion.effects(),
            placementSpec = spring(0.9f, 700f, IntOffset.VisibilityThreshold),
            fadeOutSpec = FinMotion.effectsQuick()))
    }
}
```
- New rows fade in while neighbours spring into place. Do not slide in from the side.
- Mark a new row with a background tint `Animatable(0.12f → 0f, tween(1200, easing = StandardDecelerate))` drawn in `drawBehind`.
- Caveat: inserting at index 0 while scrolled to the top keeps the old first item anchored, so the new item lands above the viewport. If the user was at the top before the insert, call `listState.animateScrollToItem(0)` (or `requestScrollToItem(0)`).
- **Perf:** placement offsets only, no re-measure.
- **Verdict: SELECT.**

### 3.4 Expand/collapse transaction details
- `AnimatedVisibility(expanded, enter = expandVertically(FinMotion.standard(), expandFrom = Alignment.Top) + fadeIn(FinMotion.effects()), exit = shrinkVertically(FinMotion.quick()) + fadeOut(FinMotion.effectsQuick()))` inside the row. The row keeps `animateItem()` so the rows below follow with the same spring.
- Rotate the chevron in `graphicsLayer { rotationZ = rot.value }`.
- Prefer this over `animateContentSize` on the whole row, so only the detail block re-measures.
- **Perf:** layout per frame for one item, for about 400 ms. Acceptable.
- **Verdict: SELECT.**

### 3.5 Reconciliation status: unmatched → matched
1. Chip container colour: `animateColorAsState(target, FinMotion.effectsSlow())`, which crossfades the amber outline to a green tonal fill. Read it in `drawBehind` to keep it draw-only.
2. Icon: `AnimatedContent(status) { … }` with `scaleIn(initialScale = 0.6f, animationSpec = FinMotion.emphasizedQuick()) + fadeIn(FinMotion.effects())` togetherWith `fadeOut(FinMotion.effectsQuick())`. This is the one place a slight overshoot is allowed (ζ = 0.6), because it is a success moment.
3. Checkmark stroke drawn on: `PathMeasure.getSegment(0f, len * progress, dst)` with `progress` animated 0 → 1 over `tween(250, easing = EmphasizedDecelerate)`, starting 60 ms after the chip colour.
4. Label: `AnimatedContent` text swap (fade 150 ms) with `SizeTransform(clip = false)`.
5. Haptic: `LocalHapticFeedback.current.performHapticFeedback(HapticFeedbackType.Confirm)` (Compose 1.8+; on older versions use `TextHandleMove` / `View.performHapticFeedback(CONFIRM)` API 30+).

For a batch reconcile, stagger chips by 40 ms with a maximum of about 8 animated (the rest snap) to avoid a "domino show".
- **Perf:** one recomposition per status change; the rest is draw.
- **Verdict: SELECT.** Lottie for this is REJECTED (1.13).

### 3.6 Bottom sheet
- Use M3 `ModalBottomSheet` / `rememberModalBottomSheetState` (it handles drag, fling and anchors, with springs from `MaterialTheme.motionScheme`).
- For multi-step sheets (Categorise → Split → Confirm), use `AnimatedContent(step, transitionSpec = { (fadeIn(FinMotion.effects()) + slideInHorizontally(FinMotion.standard()) { it / 6 }) togetherWith fadeOut(FinMotion.effectsQuick()) using SizeTransform(clip = false) { _, _ -> FinMotion.standard() } })`. The sheet height glides between steps.
- Keep the scrim alpha on effects springs.
- **Perf:** layout only while the size animates.
- **Verdict: SELECT.**

### 3.7 Press feedback
```kotlin
val scale = remember { Animatable(1f) }
LaunchedEffect(interactionSource) {
    interactionSource.interactions.collect { i ->
        when (i) { is PressInteraction.Press -> launch { scale.animateTo(0.97f, FinMotion.quick()) }
                   is PressInteraction.Release, is PressInteraction.Cancel -> launch { scale.animateTo(1f, FinMotion.standard()) } }
    }
}
Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }   // lambda form → draw-phase only
```
- Press is fast (stiff); release is softer and keeps velocity.
- Scale 0.97 for cards and 0.94 for small icon buttons. Never scale amounts text alone.
- At reduced motion, drop the scale and keep the tonal overlay (or the ripple).
- **Perf:** draw-phase only (`graphicsLayer` lambda; RenderNode property update).
- **Verdict: SELECT.**

### 3.8 AI-processing indicator (not bouncing dots)
- **Comet border** (1.9) around the card being processed, period 2.4 s, stroke 1.5 dp, accent colour at 70% alpha, with a sharp head and diffuse tail (per the Gemini design write-up).
- **Shimmer label** (1.11) on the status text, e.g. "Matching 12 transactions…". Its pass period (1.8–2.4 s) is aligned with the sweep.
- **Header coupling:** while AI work runs, the header glow's speed multiplier eases from 1 to 2.2 (`Animatable`, effectsSlow). Integrate the phase (section 4) so the glow does not jump.
- **On completion:** the beam fades out (effects spring, ~300 ms); the label crossfades to the result; then the matched-status moment (3.5).
- Determinate work: if progress is known, show a thin `LinearProgressIndicator` with M3's expressive wavy style instead. Honest progress beats ambient shimmer.
- **Perf:** draw-phase only.
- **Verdict: SELECT.**

---

## 4. Gemini-like ambient gradient: algorithm, AGSL shader, Canvas fallback

### 4.1 Algorithm
1. **Space.** Work in aspect-corrected space `p = (uv.x * aspect, uv.y)`, where `uv ∈ [0,1]²` and `aspect = w / h`, so blobs stay circular.
2. **Blobs.** Use 4 blobs `i ∈ {0..3}`, each with a base centre in the top band (y ≈ 0.05–0.30), a radius `r_i ≈ 0.55–0.85 × width`, and a colour `c_i` (brand palette, e.g. indigo / violet / teal / mint).
3. **Lissajous paths.** `centre_i(φ) = base_i + (Ax_i · sin(fx_i·φ + ph_i), Ay_i · sin(fy_i·φ))`.
   - `Ax ≈ 0.18–0.35·aspect` (horizontal drift) and `Ay ≈ 0.06–0.12` (keep blobs in the top band).
   - Use frequencies with irrational-ish ratios (e.g. 0.071, 0.113, 0.097, 0.059 rad/s), so each blob's period is 50–110 s and the composite never visibly loops.
   - Radius "breathes" by ±6% at about 0.04 Hz.
4. **Soft falloff without blur.** Use a Gaussian weight `w_i = exp(-|p - centre_i|² / r_i²)`. This is an analytic blur; no `RenderEffect` is needed. The Canvas fallback approximates the Gaussian with radial-gradient stops at `exp(-4x²)`: 0 → 1.00, 0.25 → 0.78, 0.5 → 0.37, 0.75 → 0.10, 1 → 0.
5. **Blend.**
   - Colour: `col = Σ c_i·w_i / Σ w_i` (weighted average, so overlaps mix instead of saturating to white).
   - Coverage: `cov = 1 - Π(1 - w_i)` (screen-like union; never exceeds 1).
6. **Top-anchored mask.** `mask = 1 - smoothstep(0.05, 0.80, uv.y)`, so the glow hangs from the top (like Aurora's `height 0.45`) and dissolves into the surface.
7. **Composite.** `out = mix(bg, col, cov · mask · intensity · maxAlpha)`. Use `maxAlpha` about 0.55 in dark theme and 0.30 in light theme (pastel).
8. **Anti-banding.** Add static ±0.5/255 dither from a hash of `fragCoord` (not time-varying, so it does not sparkle). Dark AMOLED gradients band badly without it.
9. **Time integration.** Do not use `t * speed`. Accumulate `φ += dt · speed` each frame, so speed changes (idle 1.0 → AI-processing 2.2 → back) never cause a jump.
10. **Lifecycle.**
    - Intro: `intensity` 0 → 1 over 900 ms (EmphasizedDecelerate), then the settle (Gemini's "cycle, then settle").
    - Optional event pulse: on balance change, `intensity` 1 → 1.2 → 1 (effectsSlow).
    - Pause when the lifecycle is not RESUMED or the header is off-screen.
    - At reduced motion: render a single frame at a curated `φ` (e.g. 23.0) with intensity 1. No loop.

### 4.2 AGSL shader (API 33+)
```glsl
// AmbientGlow.agsl : uniforms set per frame: resolution, time(=accumulated phase), intensity
uniform float2 resolution;
uniform float  time;        // accumulated phase in seconds (speed already integrated)
uniform float  intensity;   // 0..1+ (intro fade, event pulse)
uniform float  maxAlpha;    // 0.55 dark / 0.30 light
layout(color) uniform half4 c0;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
layout(color) uniform half4 c3;
layout(color) uniform half4 bg;

float gauss(float2 p, float2 c, float r) {
    float2 d = p - c;
    return exp(-dot(d, d) / (r * r));
}

float2 liss(float t, float2 base, float2 amp, float2 freq, float ph) {
    return base + float2(amp.x * sin(freq.x * t + ph), amp.y * sin(freq.y * t));
}

float hash(float2 p) {                       // static dither, no time term
    return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / resolution;
    float aspect = resolution.x / resolution.y;
    float2 p = float2(uv.x * aspect, uv.y);
    float t = time;

    float2 p0 = liss(t, float2(0.20 * aspect, 0.10), float2(0.30 * aspect, 0.08), float2(0.071, 0.113), 0.0);
    float2 p1 = liss(t, float2(0.75 * aspect, 0.05), float2(0.25 * aspect, 0.10), float2(0.097, 0.061), 1.7);
    float2 p2 = liss(t, float2(0.50 * aspect, 0.25), float2(0.35 * aspect, 0.06), float2(0.059, 0.089), 3.1);
    float2 p3 = liss(t, float2(0.95 * aspect, 0.20), float2(0.20 * aspect, 0.12), float2(0.083, 0.047), 4.4);

    float breathe = 1.0 + 0.06 * sin(0.25 * t);
    float w0 = gauss(p, p0, 0.70 * aspect * breathe);
    float w1 = gauss(p, p1, 0.60 * aspect);
    float w2 = gauss(p, p2, 0.85 * aspect / breathe);
    float w3 = gauss(p, p3, 0.55 * aspect);

    float wsum = w0 + w1 + w2 + w3 + 1e-4;
    float3 col = (float3(c0.rgb) * w0 + float3(c1.rgb) * w1 +
                  float3(c2.rgb) * w2 + float3(c3.rgb) * w3) / wsum;
    float cov  = 1.0 - (1.0 - w0) * (1.0 - w1) * (1.0 - w2) * (1.0 - w3);
    float mask = 1.0 - smoothstep(0.05, 0.80, uv.y);

    float a = clamp(cov * mask * intensity * maxAlpha, 0.0, 1.0);
    float3 outc = mix(float3(bg.rgb), col, a);
    outc += (hash(fragCoord) - 0.5) / 255.0;   // anti-banding dither
    return half4(half3(outc), 1.0);
}
```
Per-pixel cost: 4 `exp`, 4 `sin`, 1 `smoothstep`, 1 hash. That is negligible on any GPU that has API 33.

Kotlin host (pattern from JetLagged `SolarFlareShaderBackground.kt`):
```kotlin
fun Modifier.ambientGlow(colors: GlowColors, reduced: Boolean, speed: () -> Float, intensity: () -> Float) =
    if (Build.VERSION.SDK_INT >= 33) this then AmbientGlowElement(colors, reduced, speed, intensity)
    else this.ambientGlowFallback(colors, reduced, speed, intensity)   // §4.3

@RequiresApi(33)
private class AmbientGlowNode(var colors: GlowColors, var reduced: Boolean,
                              var speed: () -> Float, var intensity: () -> Float)
    : Modifier.Node(), DrawModifierNode {
    private val shader = RuntimeShader(AMBIENT_GLOW_AGSL)
    private val brush = ShaderBrush(shader)
    private val phase = mutableFloatStateOf(23f)              // curated still frame for reduced motion
    override fun onAttach() {
        if (reduced) return
        coroutineScope.launch {
            var last = -1L
            while (isActive) withInfiniteAnimationFrameNanos { now ->
                if (last >= 0) phase.floatValue += (now - last) / 1e9f * speed()
                last = now
            }
        }
    }
    override fun ContentDrawScope.draw() {
        shader.setFloatUniform("resolution", size.width, size.height)
        shader.setFloatUniform("time", phase.floatValue)        // state read in draw → draw-only invalidation
        shader.setFloatUniform("intensity", intensity())
        shader.setFloatUniform("maxAlpha", colors.maxAlpha)
        shader.setColorUniform("c0", colors.c0.toArgb()) /* …c1..c3, bg (set in update(), not per frame) */
        drawRect(brush); drawContent()
    }
}
```
Notes:
- Make `intensity()` and `speed()` read `Animatable.value` (snapshot state), so draw re-invalidates when they change.
- Set colour uniforms in `update()` rather than every frame.
- Gate the loop with `LifecycleResumeEffect` (or by observing `LocalLifecycleOwner`) and with header visibility.

### 4.3 Canvas fallback (API 29–32), with no RenderEffect blur
```kotlin
fun Modifier.ambientGlowFallback(colors: GlowColors, reduced: Boolean,
                                 phase: () -> Float, intensity: () -> Float) =
    this.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithCache {
            val w = size.width
            val radii = floatArrayOf(0.70f, 0.60f, 0.85f, 0.55f).map { it * w }
            // One brush per blob, centred at (r, r): build once, then translate per frame (no per-frame allocation).
            val brushes = colors.blobs.mapIndexed { i, c ->
                val r = radii[i]
                Brush.radialGradient(
                    0f to c.copy(alpha = colors.maxAlpha),
                    0.25f to c.copy(alpha = colors.maxAlpha * 0.78f),
                    0.50f to c.copy(alpha = colors.maxAlpha * 0.37f),
                    0.75f to c.copy(alpha = colors.maxAlpha * 0.10f),
                    1f to Color.Transparent,
                    center = Offset(r, r), radius = r)
            }
            val mask = Brush.verticalGradient(0f to Color.Black, 0.05f to Color.Black, 0.80f to Color.Transparent)
            onDrawBehind {
                val t = phase()                                  // read in draw phase only
                val a = intensity().coerceIn(0f, 1f)
                brushes.forEachIndexed { i, b ->
                    val c = lissajous(i, t, size)                // same params as the shader
                    val r = radii[i]
                    translate(c.x - r, c.y - r) {
                        drawCircle(b, radius = r, center = Offset(r, r), alpha = a)
                    }
                }
                drawRect(mask, blendMode = BlendMode.DstIn)       // top-anchored fade
            }
        }
        .drawBehind { drawRect(colors.bg) }   // in final code, put bg first (modifier order)
```
- Softness comes from the Gaussian-shaped radial gradients; there is no blur pass.
- Overlaps use SrcOver. In dark theme, `BlendMode.Screen` inside the offscreen layer gives a brighter, luminous union; it is supported natively since API 29.
- **Banding:** Canvas cannot dither cheaply. Overlay a pre-baked 64×64 noise `ImageBitmap` via `ShaderBrush(ImageShader(noise, TileMode.Repeated, TileMode.Repeated))` at 3–4% alpha, built once in `drawWithCache`.
- **Perf:** 4 gradient circles plus 1 mask rect per frame in a single offscreen layer, draw-phase only. Drive `phase` with the same `withInfiniteAnimationFrameNanos` accumulator. On weak API 29 devices, update `phase` only on every other frame (~30 fps).

---

## 5. Reduced-motion guidance (Android)

- **The signal.** Android has no CSS-style `prefers-reduced-motion`. The accessibility setting **Settings → Accessibility → Color and motion → Remove animations** sets `Settings.Global.ANIMATOR_DURATION_SCALE` (and the window/transition scales) to **0**. Developer options can also set 0.5× / 2× / 0.
- **What Compose does automatically.** Compose reads that value and observes it with a `ContentObserver` in `WindowRecomposer.android.kt`. It exposes the value as `MotionDurationScale` in the recomposer coroutine context.
  - Finite animations (`Animatable.animateTo`, `animate*AsState`, `AnimatedContent`, `AnimatedVisibility`, `animateItem`) are scaled, and at 0 they jump to their end values.
  - **Not covered:** custom `withFrameNanos` / `withInfiniteAnimationFrameNanos` loops (our ambient glow and comet border) ignore the scale. You must check it yourself.
- **Reading it in Compose**, option A (observable, mirrors what Compose does):
```kotlin
@Composable
fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun read() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var reduced by remember { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduced = read() }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, obs)
        onDispose { resolver.unregisterContentObserver(obs) }
    }
    return reduced
}
// Provide once at the app root:
CompositionLocalProvider(LocalReducedMotion provides (rememberReducedMotion() || userPrefReduceMotion)) { … }
```
- **Option B:** inside a `LaunchedEffect` (or a Modifier.Node coroutine), `coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f`. This is the exact value Compose uses, and it is snapshot-backed, so `snapshotFlow { … }` works.
- **Option C:** `ValueAnimator.areAnimatorsEnabled()` (API 26+) as a one-shot check. A change listener, `ValueAnimator.registerDurationScaleChangeListener`, exists on API 33+ only.
- **Non-zero scales:** for 0.5× / 2×, multiply custom loop speeds by `1 / scale` so ambient motion honours "slower animations" too.
- **Also offer an in-app "Reduce motion" toggle** (OR-ed with the system flag). Many finance users want calm without changing the global setting.

Policy when reduced:

| Element | Reduced-motion behaviour |
|---|---|
| Ambient header | One static frame at a curated phase; no loop; no intro fade |
| Balance change | Instant text swap (crossfade 0 ms); the polite live-region announcement still fires |
| List insert/remove | No placement animation (`animateItem(null, null, null)`); the "new" tint shows statically for 1.2 s, then disappears |
| Expand/collapse | Instant |
| Status matched | Colour/icon swap instantly; keep the **haptic** (it is not motion) |
| Press | No scale; keep the tonal overlay |
| AI processing | No comet/shimmer; static accent outline + text "Analysing…" + `ProgressBarRangeInfo.Indeterminate` semantics |

---

## 6. Performance notes (phase discipline)

- **Draw-phase only (cheapest):**
  - `graphicsLayer { }` lambda reading state.
  - `drawWithCache`/`drawBehind` lambdas reading state.
  - Uniforms set in `DrawModifierNode.draw()`.
  - Lambdas (`() -> Float`) passed down instead of values, to defer reads.
- **Layout-phase per frame:** `AnimatedContent` `SizeTransform`, `animateContentSize`, `expandVertically`. Confine these to a single component at a time.
- **Recomposition:** only on discrete state changes (status, value, step). Never per frame.
- **Allocation:** build brushes, paths and shaders in `drawWithCache` or node fields. Never construct a `Brush` per frame in the fallback; translate pre-built ones instead.
- **Avoid:** `Modifier.blur()` / `RenderEffect` blur animated per frame; continuous `TextStyle(brush=…)` changes; Lottie in list items.
- **Verify** with Layout Inspector recomposition counts, `FrameMetrics` / Macrobenchmark `FrameTimingMetric`, and a Perfetto trace (RenderThread busy while the header is idle).

---

## 7. Reference table

| # | Source | URL | Status | Used for |
|---|---|---|---|---|
| 1 | Prompt Motion | https://prompt-motion.com | loaded | Rejected (video prompts, not UI) |
| 2 | Motion: Transitions | https://motion.dev/docs/react-transitions | loaded | Spring model, visualDuration, bounce |
| 3 | Motion: Layout animations | https://motion.dev/docs/react-layout-animations | loaded | FLIP/transform layout, layoutId, mass auto |
| 4 | Motion: AnimateNumber | https://motion.dev/docs/react-animate-number | loaded (live Motion+ example paywalled, not viewed) | Per-digit number roll |
| 5 | Motion: iOS App Store example | https://examples.motion.dev/react/app-store | not loaded (Motion+ paywall) | — |
| 6 | Hover.dev | https://www.hover.dev | loaded (catalog only; individual demos not inspected) | Rejected |
| 7 | React Bits: Aurora | https://www.reactbits.dev/backgrounds/aurora | loaded | Header glow concept (height, blend, intro, dpr cap) |
| 8 | React Bits: Silk | https://www.reactbits.dev/backgrounds/silk | loaded | Rejected; grain idea kept |
| 9 | React Bits: Iridescence | https://www.reactbits.dev/backgrounds/iridescence | summary | Rejected |
| 10 | React Bits: Liquid Chrome | https://www.reactbits.dev/backgrounds/liquid-chrome | summary | Rejected |
| 11 | React Bits: Gradient Blinds | https://www.reactbits.dev/backgrounds/gradient-blinds | summary | Rejected |
| 12 | React Bits: Count Up (page) | https://www.reactbits.dev/text-animations/count-up | summary | Roll vs count modes |
| 13 | React Bits: CountUp source | https://raw.githubusercontent.com/DavidHDev/react-bits/main/src/content/TextAnimations/CountUp/CountUp.jsx | loaded | Stagger 0.07 s, 6% overshoot, velocity blur, reduced-motion |
| 14 | Magic UI: Number Ticker | https://magicui.design/docs/components/number-ticker | loaded | Tabular nums, in-view start |
| 15 | Magic UI: Number Ticker source | https://raw.githubusercontent.com/magicuidesign/magicui/main/apps/www/registry/magicui/number-ticker.tsx | loaded | spring damping 60 / stiffness 100 |
| 16 | Magic UI: Border Beam | https://magicui.design/docs/components/border-beam | loaded | AI-processing comet border |
| 17 | Magic UI: Shimmer Button | https://magicui.design/docs/components/shimmer-button | loaded | Rejected for CTAs |
| 18 | Magic UI: Animated Gradient Text | https://magicui.design/docs/components/animated-gradient-text | loaded | AI label shimmer |
| 19 | GSAP: Eases | https://gsap.com/docs/v3/Eases/ | summary (visualizer interactive) | "defaults" → token CompositionLocal |
| 20 | LottieFiles | https://lottiefiles.com | summary | Rejected for core states |
| 21 | Awwwards: Fintech | https://www.awwwards.com/websites/fintech/ | summary (listing only; sites not inspected) | Mood only |
| 22 | Google Design: Illustrating the Gemini App | https://design.google/library/gemini-ai-visual-design | loaded | Gradient philosophy, sharp-head/diffuse-tail, settle |
| 23 | NewsBytes: Gemini four-colour glow | https://www.newsbytesapp.com/news/science/googles-gemini-gets-a-colorful-glow-on-android/tldr | loaded | Cycle-then-settle behaviour |
| 24 | Technobugg: Gemini new design | https://www.technobugg.com/google-gemini-gets-new-design-treatment/ | not loaded (snippet only) | — |
| 25 | Linear: A calmer interface… | https://linear.app/now/behind-the-latest-design-refresh | loaded | Restraint principles |
| 26 | Linear: A design reset (part I) | https://linear.app/now/a-design-reset | summary | Context only |
| 27 | Linear Mobile | https://linear.app/mobile | summary | Native-for-performance stance |
| 28 | M3: Easing & duration tokens | https://m3.material.io/styles/motion/easing-and-duration/tokens-specs | loaded | Easing curves, durations |
| 29 | M3: Motion physics, how it works | https://m3.material.io/styles/motion/overview/how-it-works | summary | Spatial vs effects, schemes |
| 30 | M3: Motion physics specs | https://m3.material.io/styles/motion/overview/specs | loaded | Spring → curve/duration table |
| 31 | androidx MotionTokens.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/MotionTokens.kt | loaded | Compose duration/easing values |
| 32 | androidx StandardMotionTokens.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/StandardMotionTokens.kt | loaded | Standard spring values |
| 33 | androidx ExpressiveMotionTokens.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/tokens/ExpressiveMotionTokens.kt | loaded | Expressive spring values |
| 34 | androidx WindowRecomposer.android.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/WindowRecomposer.android.kt | loaded | ANIMATOR_DURATION_SCALE → MotionDurationScale |
| 35 | androidx InfiniteAnimationPolicy.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/animation/animation-core/src/commonMain/kotlin/androidx/compose/animation/core/InfiniteAnimationPolicy.kt | loaded | withInfiniteAnimationFrameNanos |
| 36 | androidx LazyItemScope.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/foundation/foundation/src/commonMain/kotlin/androidx/compose/foundation/lazy/LazyItemScope.kt | loaded | animateItem defaults |
| 37 | androidx AnimatedContent.kt | https://raw.githubusercontent.com/androidx/androidx/androidx-main/compose/animation/animation/src/commonMain/kotlin/androidx/compose/animation/AnimatedContent.kt | loaded | SizeTransform signature |
| 38 | Android Dev: Compose Brush (AGSL) | https://developer.android.com/develop/ui/compose/graphics/draw/brush | loaded | RuntimeShader + ShaderBrush |
| 39 | JetLagged SolarFlareShaderBackground.kt | https://github.com/android/compose-samples/blob/main/JetLagged/app/src/main/java/com/example/jetlagged/backgrounds/SolarFlareShaderBackground.kt | loaded | DrawModifierNode shader + fallback pattern |
| 40 | JetLagged FadingCircleBackground.kt | https://github.com/android/compose-samples/blob/main/JetLagged/app/src/main/java/com/example/jetlagged/backgrounds/FadingCircleBackground.kt | loaded | drawWithCache Canvas pattern |

Gaps:
- No Linear blog post specifically on **mobile animation principles** was found.
- There is no public technical breakdown of the **Gemini app's gradient rendering**. Section 4 is a reconstruction from Google Design's write-up and observed behaviour.
- Hover.dev, Awwwards and GSAP pages are interactive. Only catalog/summary content was inspectable.
- The inline Compose snippets are illustrative research sketches and have not been compiled.
