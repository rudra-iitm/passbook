package app.passbook.ui.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.passbook.ui.Amount
import app.passbook.ui.Card
import app.passbook.ui.Chip
import app.passbook.ui.LocalPb
import app.passbook.ui.PassbookTheme
import app.passbook.ui.PbColors
import app.passbook.ui.PbMotion
import app.passbook.ui.PbRadius
import app.passbook.ui.PbSpace
import app.passbook.ui.PbType
import app.passbook.ui.T
import app.passbook.ui.backdrop
import app.passbook.ui.breathe
import app.passbook.ui.pressScale
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Debug builds only: the motion playground behind `--es open motion` (and Settings → About in a debug build). */
internal val motionPlayground: (@Composable (onBack: () -> Unit) -> Unit)? = { MotionPlayground(it) }

/**
 * Where motion is tried before it reaches a money screen. Each section shows the variants side by side with replay, timing and
 * intensity controls, and says which one ships ("Shipped") and why the others do not. It uses the app's own tokens and the very
 * composables the app uses ([ambientLight], [RollingAmount], [AssuranceGlyph], [pressScale]), so what is judged here is what ships.
 * Nothing here reads or writes the ledger; every figure is invented.
 */
@Composable
private fun MotionPlayground(onBack: () -> Unit) {
    var dark by remember { mutableStateOf(true) }
    var still by remember { mutableStateOf(false) }
    var pace by remember { mutableStateOf(1f) }
    PassbookTheme(dark = dark) {
        val c = LocalPb.current
        LazyColumn(
            Modifier.fillMaxSize().background(c.bg).statusBarsPadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(PbSpace.s4),
            verticalArrangement = Arrangement.spacedBy(PbSpace.s4),
        ) {
            item(key = "head") {
                Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T("‹ Back", PbType.control, c.accent, Modifier.clickable(onClick = onBack).padding(end = PbSpace.s3))
                        T("Motion playground", PbType.title)
                    }
                    T("Debug builds only. Figures are invented.", PbType.caption, c.inkMuted)
                    Controls("Theme", listOf("Ink", "Paper"), if (dark) "Ink" else "Paper") { dark = it == "Ink" }
                    Controls("Pace", listOf("0.5×", "1×", "2×"), "${if (pace == 1f) "1" else if (pace < 1f) "0.5" else "2"}×") { pace = when (it) { "0.5×" -> 2f; "2×" -> 0.5f; else -> 1f } }
                    Controls("Remove animations", listOf("Off", "On"), if (still) "On" else "Off") { still = it == "On" }
                }
            }
            ambient(still, pace)
            figures(still, pace)
            assurance(still)
            curves(pace)
            listMotion()
            expand()
            press()
            working(still)
        }
    }
}

// ---- Shared bits ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(label: String, options: List<String>, selected: String, onPick: (String) -> Unit) {
    val c = LocalPb.current
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        T(label, PbType.label, c.inkMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            options.forEach { o -> Chip(o, selected = o == selected, onClick = { onPick(o) }) }
        }
    }
}

private fun LazyListScope.section(key: String, title: String, verdict: String, body: @Composable () -> Unit) = item(key = key) {
    val c = LocalPb.current
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T(title, PbType.section)
            T(verdict, PbType.caption, c.inkMuted)
            body()
        }
    }
}

@Composable
private fun Tag(text: String, shipped: Boolean) {
    val c = LocalPb.current
    T(text, PbType.label, if (shipped) c.gain else c.inkFaint,
        Modifier.clip(RoundedCornerShape(PbRadius.sm)).background(if (shipped) c.gainSoft else c.surfaceRaised).padding(horizontal = 6.dp, vertical = 2.dp))
}

private fun ms(base: Int, pace: Float) = (base * pace).roundToInt()

// ---- 1. Ambient light ----

private fun LazyListScope.ambient(still: Boolean, pace: Float) = section("ambient", "Ambient light",
    "Studied from Gemini: the glow is the state. It comes up while Passbook is working and settles when done. Shipped: drifting lights, " +
        "on every page's own tone, only while a sync runs. Breathing reads as a loading spinner; always-on drift fights the figures.") {
    val c = LocalPb.current
    var working by remember { mutableStateOf(true) }
    var variant by remember { mutableStateOf("Drift") }
    var intensity by remember { mutableStateOf(1f) }
    var period by remember { mutableStateOf(18f) }
    var lights by remember { mutableIntStateOf(3) }
    var toneName by remember { mutableStateOf("Home") }
    val tone = when (toneName) { "Ledger" -> c.toneTxn; "Invest" -> c.toneInvest; "Sources" -> c.toneSources; else -> c.toneHome }
    val spec = AmbientSpec(intensity = intensity, periodSeconds = period * pace, lights = lights)
    val breathe = if (variant == "Breathe" && working && !still) {
        rememberInfiniteTransition(label = "breathe").animateFloat(0.4f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "b").value
    } else 1f
    Box(
        Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(PbRadius.md)).background(c.bg).backdrop(tone, c)
            .then(
                when (variant) {
                    "Drift" -> Modifier.ambientLight(tone, c, working, spec, still)
                    "Breathe" -> Modifier.drawWithContent { drawContent() }.ambientLight(tone, c, working, spec.copy(intensity = intensity * breathe), still = true)
                    else -> Modifier
                },
            ),
    ) {
        Column(Modifier.padding(PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
            T("Net worth", PbType.label, c.inkMuted)
            Amount(42_985_000, PbType.amountHero, showPaise = false)
            T(if (working) "Reading 24 new emails…" else "Up to date", PbType.caption, c.inkMuted)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
        Tag("Shipped: Drift", variant == "Drift")
        T("Toggle work to see it come and go", PbType.caption, c.inkMuted)
    }
    Controls("Variant", listOf("Still", "Breathe", "Drift"), variant) { variant = it }
    Controls("Working", listOf("Resting", "Working"), if (working) "Working" else "Resting") { working = it == "Working" }
    Controls("Page tone", listOf("Home", "Ledger", "Invest", "Sources"), toneName) { toneName = it }
    Controls("Intensity", listOf("0.6", "1.0", "1.4"), "%.1f".format(intensity)) { intensity = it.toFloat() }
    Controls("Slowest path (s)", listOf("10", "18", "26"), period.roundToInt().toString()) { period = it.toFloat() }
    Controls("Lights", listOf("2", "3", "4"), lights.toString()) { lights = it.toInt() }
}

// ---- 2. Figures that change ----

private fun LazyListScope.figures(still: Boolean, pace: Float) = section("figures", "A balance that changes",
    "Shipped: roll. Only the places that changed move, up for more and down for less, units first. Count-up was rejected: for " +
        "half a second it shows totals the ledger never held. A cut is honest but a change after a sync goes unseen.") {
    val c = LocalPb.current
    var value by remember { mutableLongStateOf(4_29_850_00L) }
    var millis by remember { mutableIntStateOf(420) }
    var stagger by remember { mutableIntStateOf(28) }
    val roll = RollSpec(ms(millis, pace), ms(stagger, pace))
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Row(verticalAlignment = Alignment.CenterVertically) { T("Cut", PbType.caption, c.inkMuted, Modifier.width(72.dp)); Amount(value, PbType.amountLg, showPaise = false) }
        Row(verticalAlignment = Alignment.CenterVertically) { T("Count", PbType.caption, c.inkMuted, Modifier.width(72.dp)); CountingAmount(value, ms(millis * 2, pace), still) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Roll", PbType.caption, c.inkMuted, Modifier.width(72.dp)); RollingAmount(value, PbType.amountLg, spec = roll, still = still)
            Spacer(Modifier.width(PbSpace.s2)); Tag("Shipped", true)
        }
    }
    Controls("Change", listOf("+ 1,240", "− 18,500", "+ 1,00,000", "Random"), "") {
        value += when (it) { "+ 1,240" -> 1_240_00L; "− 18,500" -> -18_500_00L; "+ 1,00,000" -> 1_00_000_00L; else -> (-50_000..50_000).random() * 100L }
    }
    Controls("Roll length (ms)", listOf("280", "420", "600"), millis.toString()) { millis = it.toInt() }
    Controls("Stagger per place (ms)", listOf("0", "28", "60"), stagger.toString()) { stagger = it.toInt() }
}

/** The rejected variant, kept here only to be compared: a figure counted from the old value to the new. */
@Composable
private fun CountingAmount(target: Long, millis: Int, still: Boolean) {
    val shown = remember { Animatable(target.toFloat()) }
    LaunchedEffect(target, still) { if (still) shown.snapTo(target.toFloat()) else shown.animateTo(target.toFloat(), tween(millis, easing = RollSpec.Emphasized)) }
    Amount((shown.value / 100).roundToInt() * 100L, PbType.amountLg, showPaise = false)
}

// ---- 3. Assurance ----

private fun LazyListScope.assurance(still: Boolean) = section("assurance", "How sure a payment is",
    "After Linear's status icons: one ring whose fill is the progress, so the state reads by shape before colour. Shipped on the " +
        "transaction page's evidence (the list rows are next). Confirming fills on a spring and draws the tick after.") {
    val c = LocalPb.current
    var size by remember { mutableIntStateOf(16) }
    // Short names that fit five across; each glyph's full words are what a screen reader says and what the row below shows.
    val short = mapOf(Assurance.Unchecked to "Not yet", Assurance.NeedsLook to "Look", Assurance.Partial to "Partial", Assurance.Confirmed to "Sure", Assurance.LeftOut to "Left out")
    Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Assurance.entries.forEach { a ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PbSpace.s1), modifier = Modifier.weight(1f)) {
                AssuranceGlyph(a, size = size.dp, still = still)
                T(short.getValue(a), PbType.caption, c.inkMuted, maxLines = 1)
            }
        }
    }
    var step by remember { mutableIntStateOf(0) }
    val path = listOf(Assurance.Unchecked, Assurance.NeedsLook, Assurance.Partial, Assurance.Confirmed, Assurance.LeftOut)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).clickable { step = (step + 1) % path.size }.padding(PbSpace.s3)) {
        AssuranceGlyph(path[step], size = 20.dp, still = still)
        Column(Modifier.weight(1f)) {
            T("Swiggy", PbType.bodyStrong)
            AnimatedContent(path[step].words, transitionSpec = { fadeIn(tween(PbMotion.short)) togetherWith fadeOut(tween(PbMotion.short)) }, label = "words") { T(it, PbType.caption, c.inkMuted) }
        }
        Amount(-48_600, PbType.rowAmount)
    }
    T("Tap the row to step it through its states", PbType.caption, c.inkFaint)
    Controls("Size (dp)", listOf("14", "16", "20", "28"), size.toString()) { size = it.toInt() }
}

// ---- 4. Curves ----

private fun LazyListScope.curves(pace: Float) = section("curves", "Durations and curves",
    "The app's tokens side by side. Things that move use springs (they can be interrupted mid-way); things that only fade use a short " +
        "tween with no overshoot. Expressive overshoot is kept for one moment: a payment becoming confirmed.") {
    val c = LocalPb.current
    var run by remember { mutableIntStateOf(0) }
    val rows: List<Pair<String, androidx.compose.animation.core.AnimationSpec<Float>>> = listOf(
        "Linear ${ms(PbMotion.medium, pace)}" to tween(ms(PbMotion.medium, pace), easing = LinearEasing),
        "Standard ${ms(PbMotion.medium, pace)}" to tween(ms(PbMotion.medium, pace), easing = PbMotion.standard),
        "Emphasized ${ms(420, pace)}" to tween(ms(420, pace), easing = RollSpec.Emphasized),
        "Spring spatial" to spring(0.9f, 700f / (pace * pace)),
        "Spring quick" to spring(0.9f, 1400f / (pace * pace)),
        "Spring expressive" to spring(0.8f, 380f / (pace * pace)),
    )
    rows.forEach { (name, spec) ->
        val x = remember(name) { Animatable(0f) }
        LaunchedEffect(run) { x.snapTo(0f); x.animateTo(1f, spec) }
        Column {
            T(name, PbType.caption, c.inkMuted)
            Box(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(c.surfaceRaised)) {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                    val travel = maxWidth - 14.dp
                    Box(Modifier.offset(x = travel * x.value).size(14.dp).clip(CircleShape).background(c.accent))
                }
            }
        }
    }
    Chip("Replay", onClick = { run++ })
}

// ---- 5. Lists ----

private data class Row5(val id: Int, val name: String, val minor: Long)

private fun LazyListScope.listMotion() = section("list", "Rows arriving and leaving",
    "Stable keys and animateItem, so a new row slides in and the rest make room on a spring instead of the list jumping. " +
        "Already on Home, Bills and Ask; the Transactions list is next.") {
    val names = listOf("Swiggy", "Uber", "Airtel", "Zerodha", "Amazon", "BigBasket", "Rent", "Netflix")
    val rows = remember { mutableStateListOf(Row5(1, "Swiggy", -48_600), Row5(2, "Salary", 85_000_00), Row5(3, "Uber", -312_00)) }
    var next by remember { mutableIntStateOf(4) }
    // A real LazyColumn inside a fixed height, so animateItem behaves exactly as it does on the Transactions page.
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().height(220.dp), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        items(rows, key = { it.id }) { r -> PlayRow(r.name, r.minor, Modifier.animateItem()) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Chip("Add", onClick = { rows.add(0, Row5(next, names[next % names.size], -(100..9_000).random() * 100L)); next++ })
        Chip("Remove", onClick = { if (rows.isNotEmpty()) rows.removeAt(rows.indices.random()) })
        Chip("Shuffle", onClick = { val s = rows.shuffled(); rows.clear(); rows.addAll(s) })
    }
}

@Composable
private fun PlayRow(name: String, minor: Long, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).padding(PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(app.passbook.ui.PbData.hueFor(name, c).copy(alpha = 0.3f)))
        Spacer(Modifier.width(PbSpace.s3))
        T(name, PbType.body, modifier = Modifier.weight(1f))
        Amount(minor, PbType.rowAmount, showSign = true, showPaise = false)
    }
}

// ---- 6. Expand ----

private fun LazyListScope.expand() = section("expand", "Opening a payment's detail in place",
    "Two ways to open the evidence under a row. Shipped: the content-size spring (the card grows and the text fades in), because it " +
        "keeps the row where the finger is; expandVertically clips text while it opens.") {
    var a by remember { mutableStateOf(false) }
    var b by remember { mutableStateOf(false) }
    val c = LocalPb.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).clickable { a = !a }.animateContentSize(PbMotion.spatial()).padding(PbSpace.s3)) {
        Row { T("Content-size spring", PbType.bodyStrong, modifier = Modifier.weight(1f)); Tag("Shipped", true) }
        if (a) Evidence()
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).clickable { b = !b }.padding(PbSpace.s3)) {
        T("expandVertically", PbType.bodyStrong)
        AnimatedVisibility(b, enter = expandVertically(PbMotion.spatial()) + fadeIn(), exit = shrinkVertically(PbMotion.spatial()) + fadeOut()) { Evidence() }
    }
}

@Composable
private fun Evidence() {
    val c = LocalPb.current
    Column(Modifier.padding(top = PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        T("Same amount, ₹486.00", PbType.caption, c.inkMuted)
        T("Same day on the statement as the alert", PbType.caption, c.inkMuted)
        T("Reference 4471 on both", PbType.caption, c.inkMuted)
    }
}

// ---- 7. Press ----

private fun LazyListScope.press() = section("press", "Under the finger",
    "How far a card gives when held. Shipped: 0.975 on a quick spring. 0.95 reads as a toy; 0.99 is not felt.") {
    Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        listOf(0.99f, 0.975f, 0.95f).forEach { s ->
            val source = remember { MutableInteractionSource() }
            val c = LocalPb.current
            Box(Modifier.weight(1f).height(72.dp).pressScale(source, s).clip(RoundedCornerShape(PbRadius.lg)).background(c.surfaceRaised)
                .clickable(source, indication = null) {}, contentAlignment = Alignment.Center) {
                T(if (s == 0.975f) "0.975 ✓" else s.toString(), PbType.control)
            }
        }
    }
}

// ---- 8. Working indicators ----

private fun LazyListScope.working(still: Boolean) = section("working", "Saying \"working\" without a spinner",
    "Compared: a quiet bar (shipped for a figure not read yet), a light travelling round a card's edge, and the page's ambient " +
        "light (shipped for a sync). The edge light was rejected: two working signals on one page compete, and it draws the eye " +
        "to a card that has nothing to read yet.") {
    val c = LocalPb.current
    Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 96.dp, height = 12.dp).clip(CircleShape).then(if (still) Modifier else Modifier.breathe()).background(c.surfaceRaised))
        Tag("Shipped: quiet bar", true)
    }
    Box(Modifier.fillMaxWidth().height(72.dp).edgeLight(c, still).padding(PbSpace.s3)) {
        T("Edge light (rejected)", PbType.body, c.inkMuted)
    }
}

/** A short bright arc travelling round a rounded card's outline. Kept here only to be compared. */
@Composable
private fun Modifier.edgeLight(c: PbColors, still: Boolean): Modifier {
    val t = if (still) 0f else rememberInfiniteTransition(label = "edge").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "t").value
    return this.drawWithContent {
        drawContent()
        val stroke = 1.5.dp.toPx()
        val r = PbRadius.lg.toPx()
        drawRoundRect(c.hairline, cornerRadius = CornerRadius(r), style = Stroke(stroke))
        val cx = size.width / 2f; val cy = size.height / 2f
        val angle = t * 2f * Math.PI.toFloat()
        val head = Offset(cx + kotlin.math.cos(angle) * size.width, cy + kotlin.math.sin(angle) * size.height)
        drawRoundRect(Brush.radialGradient(listOf(c.accent, Color.Transparent), center = head, radius = size.width * 0.35f), cornerRadius = CornerRadius(r), style = Stroke(stroke * 1.4f))
    }
}

@Suppress("unused") private val keepImports = listOf(IntOffset.Zero, Modifier.border(0.dp, Color.Transparent), Modifier.graphicsLayer())
