package app.passbook.ui.workflow

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.floor
import kotlin.math.tan

/*
 * The twelve workflow illustrations, drawn on the reference's 440 x 265 stage.
 * Shapes, colours, offsets and keyframes are those of the HTML reference; only the renderer differs.
 */

const val STAGE_W = 440f
const val STAGE_H = 265f

// ---- Timing: CSS keyframes, evaluated by hand ----

private val Ease: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val EaseInOut: Easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
private val EaseOut: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

/** One animated property: keyframe position (0..1) to value. Easing applies within each interval, as in CSS. */
private class Track(private vararg val stops: Pair<Float, Float>) {
    fun at(p: Float, ease: Easing): Float {
        if (p <= stops.first().first) return stops.first().second
        for (i in 1 until stops.size) {
            val (b, vb) = stops[i]
            if (p <= b) {
                val (a, va) = stops[i - 1]
                if (b == a) return vb
                return va + (vb - va) * ease.transform((p - a) / (b - a))
            }
        }
        return stops.last().second
    }
}

/** Where a repeating animation is in its cycle; with reduced motion, its resting point. */
private fun Scene.loop(duration: Float, delay: Float = 0f, rest: Float = 0.7f): Float {
    if (still) return rest
    val x = (t - delay) / duration
    return if (x < 0f) 0f else x - floor(x)
}

/** Progress of an animation that plays once when the stage appears. */
private fun Scene.once(duration: Float, delay: Float = 0f): Float = if (still) 1f else ((t - delay) / duration).coerceIn(0f, 1f)

// ---- Drawing helpers on the stage's own coordinates ----

private val Ink = Color(0xFF494255)

internal class Scene(val d: DrawScope, private val measurer: TextMeasurer, val t: Float, val still: Boolean) {
    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Color, stroke: Color? = null) {
        d.drawRoundRect(fill, Offset(x, y), Size(w, h), CornerRadius(r))
        if (stroke != null) d.drawRoundRect(stroke, Offset(x, y), Size(w, h), CornerRadius(r), style = Stroke(1f))
    }
    fun line(path: Path, color: Color, width: Float = 3f, dash: FloatArray? = null) =
        d.drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash?.let { PathEffect.dashPathEffect(it) }))
    fun text(x: Float, y: Float, value: String, size: Float = 13f, color: Color = Ink, weight: FontWeight = FontWeight.Normal, maxWidth: Float? = null) {
        if (value.isEmpty()) return
        val style = with(d) { TextStyle(color = color, fontSize = size.toSp(), fontWeight = weight) }
        var shown = value
        var layout = measurer.measure(AnnotatedString(shown), style, maxLines = 1)
        // Real names can be long; they are shortened to fit their card rather than run off it.
        while (maxWidth != null && layout.size.width > maxWidth && shown.length > 4) {
            shown = shown.dropLast(2).trimEnd().dropLast(1) + "…"
            layout = measurer.measure(AnnotatedString(shown), style, maxLines = 1)
        }
        d.drawText(layout, topLeft = Offset(x, y - layout.firstBaseline))
    }
    /** translate, then rotate and scale about the group's own origin: the order CSS uses for "translate() rotate() scale()". */
    inline fun group(x: Float = 0f, y: Float = 0f, rotate: Float = 0f, scale: Float = 1f, pivot: Offset = Offset.Zero, alpha: Float = 1f, crossinline block: () -> Unit) {
        if (alpha <= 0.004f) return
        d.withTransform({
            translate(x, y)
            if (rotate != 0f) rotate(rotate, pivot)
            if (scale != 1f) scale(scale, scale, pivot)
        }) {
            if (alpha >= 0.996f) block()
            else drawIntoCanvas { c ->
                c.saveLayer(Rect(-600f, -600f, 1200f, 1200f), Paint().apply { this.alpha = alpha })
                block()
                c.restore()
            }
        }
    }
}

private fun svg(d: String): Path = PathParser().parsePathString(d).toPath()

// Service marks on a 64-unit grid.
private val gmail by lazy {
    listOf(
        svg("M4 17h9v34H6q-2 0-2-2z") to Color(0xFF4285F4), svg("M51 17h9v32q0 2-2 2h-7z") to Color(0xFF34A853),
        svg("M4 14l7-3 21 16 21-16 7 3v9L32 44 4 23z") to Color(0xFFEA4335), svg("M4 15q0-7 7-4l2 2v17l-9-7z") to Color(0xFFC5221F),
        svg("M51 13l2-2q7-3 7 4v8l-9 7z") to Color(0xFFFBBC04),
    )
}
private val drive by lazy {
    listOf(svg("M22 6h19L13 55 3 39z") to Color(0xFF0F9D58), svg("M22 6h19l20 33H41z") to Color(0xFFFBBC04), svg("M22 39h39L51 55H13z") to Color(0xFF4285F4))
}
private val gemini by lazy { svg("M32 1Q36 28 63 32Q36 36 32 63Q28 36 1 32Q28 28 32 1Z") }
private val geminiBrush = Brush.linearGradient(listOf(Color(0xFF9D68DC), Color(0xFF4285F4), Color(0xFFAD83CD)), Offset(0f, 0f), Offset(64f, 64f))

internal enum class Mark { Gmail, Drive, Gemini }

private fun Scene.mark(x: Float, y: Float, size: Float, which: Mark) = group(x, y, scale = size / 64f) {
    when (which) {
        Mark.Gmail -> gmail.forEach { (p, c) -> d.drawPath(p, c) }
        Mark.Drive -> drive.forEach { (p, c) -> d.drawPath(p, c) }
        Mark.Gemini -> d.drawPath(gemini, geminiBrush)
    }
}

private val backdropPath by lazy { svg("M72 127C76 65 134 24 204 30c49 4 68-20 115 6 59 32 81 117 28 168-35 34-75 16-114 24-89 17-171-26-161-101Z") }
private val letterFold by lazy { svg("M3 4l19 13L41 4") }
private val envelope by lazy { svg("M0 0l73 32L146 0v44q0 9-9 9H9q-9 0-9-9z") }
private val lensHandle by lazy { svg("M19 19l19 19") }
private val route by lazy { svg("M93 180Q169 182 184 120T317 90") }
private val perforation by lazy { svg("M15 59h117") }
private val sortedTick by lazy { svg("M140 14l3 3 7-8") }
private val filedTick by lazy { svg("M146 11l4 4 7-9") }
private val badgeTick by lazy { svg("M-8 0l5 5 11-12") }
private val headTick by lazy { svg("M-5 0l3.5 3.5 7-8") }
private val folderIcon by lazy { svg("M1 5h7l2 2h11v12H1z") }
private val mailIconFold by lazy { svg("m3 7 7 5 8-5") }

private fun Scene.backdrop(g: WorkflowGroup) {
    d.drawPath(backdropPath, g.back)
    d.drawCircle(g.shade, 11f, Offset(355f, 55f))
    d.drawCircle(g.shade, 5f, Offset(83f, 194f))
}

private fun Scene.card(x: Float, y: Float, w: Float, h: Float, inside: () -> Unit) = group(x, y) {
    rect(0f, 4f, w, h, 11f, Color(0xFFC5BBCB))
    rect(0f, 0f, w, h, 11f, Color(0xFFFFFAFC), Color(0xFFE1D9E6))
    inside()
}

private fun Scene.documentCard(name: String) = card(0f, 0f, 105f, 119f) {
    text(13f, 27f, name, 14f, maxWidth = 80f)
    listOf(65f, 76f, 51f, 66f).forEachIndexed { i, w -> rect(13f, 42f + i * 13f, w, 4f, 2f, Color(0xFFC5BDCC)) }
}

// ---- Connections: the account panel ----

/** Where the Material circular indicator sits while connecting, in stage units: left, top, size. */
internal val ConnectingIndicator = Rect(115f + 168f, 53f + 13.5f, 115f + 192f, 53f + 37.5f)

private fun Scene.connection(driveSide: Boolean, done: Boolean, labels: SceneLabels) = group(115f, 53f) {
    rect(0f, 2f, 210f, 156f, 31f, Color(0x2E8E7695))
    rect(0f, 0f, 210f, 156f, 31f, Color(0xFFFFFDFF))
    d.drawPath(Path().apply { addRoundRect(RoundRect(Rect(6f, 6f, 204f, 45f), CornerRadius(26f), CornerRadius(26f), CornerRadius(13f), CornerRadius(13f))) }, if (driveSide) Color(0xFFECF4EE) else Color(0xFFF5F0F8))
    mark(18f, 13f, 25f, if (driveSide) Mark.Drive else Mark.Gmail)
    text(53f, 31.5f, if (driveSide) "Drive" else "Gmail", 16f, Color(0xFF26232D), FontWeight.Medium)
    if (done) {
        val p = EaseOut.transform(once(0.42f))
        group(180f, 25.5f, scale = 0.4f + 0.6f * p, alpha = p) {
            d.drawCircle(Color(0xFFD0ECD9), 12f, Offset.Zero)
            line(headTick, Color(0xFF234D38), 2f)
        }
    }
    text(22f, 61f, if (driveSide) "My Drive" else "Inbox", 11f, Color(0xFF665D6B), FontWeight.SemiBold)
    val names = if (driveSide) labels.folders else labels.inbox
    for (i in 0 until 3) {
        val y = 67f + i * 23f
        if (done) {
            val p = EaseOut.transform(once(0.48f, i * 0.085f))
            group(0f, (1f - p) * 5f, alpha = p) {
                group(23f, y + 2f, scale = 19f / 24f) {
                    if (driveSide) d.drawPath(folderIcon, Color(0xFFE6B960))
                    else { rect(1f, 5f, 19f, 13f, 3f, Color(0xFFBFCEDC)); line(mailIconFold, Color(0xFF70879B), 1.4f) }
                }
                text(52f, y + 15.5f, names.getOrElse(i) { "" }, 11f, Color(0xFF3D3941), maxWidth = 140f)
            }
        } else {
            // Waiting rows breathe; nothing is named until the connection is confirmed.
            val a = Track(0f to 1f, 0.5f to 0.45f, 1f to 1f).at(loop(1.8f, i * 0.085f, rest = 0f), EaseInOut)
            group(alpha = a) {
                rect(23f, y + 5f, 16f, 13f, 6.5f, Color(0xFFE8E3EB))
                rect(49f, y + 8f, 164f * listOf(0.63f, 0.47f, 0.55f)[i], 7f, 3.5f, Color(0xFFE8E3EB))
            }
        }
    }
}

// ---- Inbox ----

private fun Scene.sync(labels: SceneLabels) {
    card(125f, 49f, 205f, 151f) {
        mark(13f, 9f, 25f, Mark.Gmail)
        text(46f, 27f, "Inbox", 15f)
        for (i in 0 until 3) {
            val p = loop(3.4f, i * 0.22f)
            val k = Track(0f to 0f, 0.32f to 1f, 1f to 1f).at(p, EaseOut)
            group(14f, 46f + i * 32f + (1f - k) * -12f, alpha = k) {
                rect(0f, 0f, 177f, 26f, 7f, Color(0xFFE7EFF7))
                rect(9f, 9f, 8f, 8f, 4f, Color(0xFF83A3C4))
                text(24f, 18f, labels.inbox.getOrElse(i) { "" }, 12f, maxWidth = 145f)
            }
        }
    }
    // A letter arrives from the left and shrinks into the inbox.
    val p = loop(3.4f)
    val move = Track(0f to 0f, 0.63f to 1f, 1f to 0f).at(p, Ease)
    val alpha = Track(0f to 0f, 0.2f to 1f, 0.63f to 0f, 1f to 0f).at(p, Ease)
    group(69f + (-12f + 74f * move), 122f + (12f - 22f * move), rotate = -8f * (1f - move), scale = 1f - 0.35f * move, alpha = alpha) {
        rect(0f, 0f, 44f, 31f, 6f, Color(0xFFFFF9FF), Color(0xFFAEA2BB))
        line(letterFold, Color(0xFFAA92BB), 2f)
    }
}

private fun Scene.read(labels: SceneLabels) {
    // The paper rises out of the envelope; the Gmail mark is part of the paper's header and travels with it.
    val lift = Track(0f to 16f, 0.45f to -7f, 0.72f to -7f, 1f to 16f).at(loop(3f), EaseInOut)
    group(158f, 64f + lift) {
        card(0f, 0f, 125f, 115f) {
            mark(13f, 10f, 25f, Mark.Gmail)
            text(45f, 28f, labels.message, 14f, maxWidth = 70f)
            listOf(80f, 90f, 68f).forEachIndexed { i, w ->
                val k = Track(0f to 0.12f, 0.12f to 0.12f, 0.6f to 1f, 1f to 1f).at(loop(2.7f, i * 0.22f), Ease)
                rect(15f, 44f + i * 15f, w * k, 5f, 2f, Color(0xFF93ABC4))
            }
        }
    }
    group(147f, 143f) {
        d.drawPath(envelope, Color(0xFF88A9CA))
        d.drawPath(envelope, Color(0xFF7898B7), style = Stroke(1f))
    }
}

private fun Scene.find(labels: SceneLabels) {
    card(124f, 65f, 192f, 132f) {
        mark(13f, 10f, 22f, Mark.Gmail)
        text(43f, 26f, "Message files", 14f)
        rect(16f, 43f, 103f, 5f, 2f, Color(0xFFC1BBCB))
        rect(16f, 57f, 143f, 4f, 2f, Color(0xFFD4CED8))
        val a = Track(0f to 0.35f, 0.35f to 0.35f, 0.6f to 1f, 0.8f to 1f, 1f to 0.35f).at(loop(3.3f), Ease)
        group(alpha = a) {
            rect(13f, 78f, 163f, 36f, 8f, Color(0xFFCFDFEF))
            text(25f, 101f, labels.attachment, maxWidth = 140f)
        }
    }
    val p = loop(3.3f)
    val k = Track(0f to 0f, 0.58f to 1f, 0.78f to 1f, 1f to 0f).at(p, EaseInOut)
    group(210f + (-45f + 72f * k), 125f + (-25f + 44f * k)) {
        d.drawCircle(Color(0x66D7EFFF), 26f, Offset.Zero)
        d.drawCircle(Color(0xFF496984), 26f, Offset.Zero, style = Stroke(5f))
        line(lensHandle, Color(0xFF496984), 7f)
    }
}

// ---- Files ----

private fun Scene.prepare(labels: SceneLabels) {
    for (i in 0 until 3) {
        val k = Track(0f to 1f, 0.65f to 0f, 1f to 0f).at(loop(3f, i * 0.1f), Ease)
        group(149f + 18f * i + (-52f + i * 50f) * k, 52f + 12f * i - 26f * k, rotate = (-12f + i * 10f) * k) {
            documentCard(labels.documents.getOrElse(i) { "" })
        }
    }
}

private fun Scene.upload(labels: SceneLabels) {
    line(route, Color(0xFF84B29B), 3f, floatArrayOf(3f, 8f))
    val p = loop(2.8f)
    val k = Track(0f to 0f, 1f to 1f).at(p, Ease)
    val a = Track(0f to 0f, 0.25f to 1f, 0.75f to 1f, 1f to 0f).at(p, Ease)
    group(151f + (-44f + 110f * k), 107f + (48f - 87f * k), scale = 1f - 0.15f * k, alpha = a) {
        card(0f, 0f, 83f, 49f) { text(10f, 29f, labels.upload, maxWidth = 66f) }
    }
    // The Drive mark stays upright on its round seat.
    group(279f, 58f) {
        d.drawCircle(Color(0xFFFFFDFA), 46f, Offset(47f, 47f))
        d.drawCircle(Color.White, 46f, Offset(47f, 47f), style = Stroke(2f))
        mark(18f, 18f, 58f, Mark.Drive)
    }
}

// ---- Results ----

private val slipTones = listOf(Color(0xFFE5DCF4), Color(0xFFDAE8F3), Color(0xFFD8EADF))
private val slipAngles = listOf(-5f, 1f, 6f)
private val SlipEase: Easing = CubicBezierEasing(0.22f, 0.72f, 0.24f, 1f)

private fun Scene.parse(labels: SceneLabels) {
    group(rotate = -9f, pivot = Offset(169f, 130f)) { rect(103f, 61f, 139f, 145f, 16f, Color(0xFFD9C3AA), Color(0xFFCDB79F)) }
    group(93f, 52f) {
        rect(0f, 4f, 148f, 155f, 15f, Color(0xFFCDBBA7))
        rect(0f, 0f, 148f, 155f, 15f, Color(0xFFFFFAF1), Color(0xFFD9CABC))
        text(15f, 27f, labels.paperTitle, 18f, maxWidth = 118f)
        val (from, date, total) = List(3) { labels.paperLines.getOrElse(it) { "" } }
        if (from.isEmpty()) rect(15f, 39f, 74f, 5f, 2f, Color(0xFFD7CDC0)) else text(15f, 47f, from, 12f, maxWidth = 118f)
        line(perforation, Color(0xFFDCD1BF), 1f, floatArrayOf(3f, 4f))
        if (date.isEmpty()) rect(15f, 73f, 48f, 5f, 2f, Color(0xFFD7CDC0)) else text(15f, 81f, date, 12f, maxWidth = 118f)
        rect(15f, 93f, 81f, 4f, 2f, Color(0xFFD7CDC0))
        rect(15f, 104f, 61f, 4f, 2f, Color(0xFFE4DACE))
        if (total.isEmpty()) rect(15f, 126f, 66f, 9f, 3f, Color(0xFFD7CDC0)) else text(15f, 138f, total, 19f, maxWidth = 118f)
    }
    for (i in 0 until 3) {
        val p = loop(3.6f, i * 0.44f, rest = 0.6f)
        val k = Track(0f to 1f, 0.07f to 1f, 0.32f to 0f, 1f to 0f).at(p, SlipEase)                 // 1 = still on the paper
        val a = Track(0f to 0f, 0.07f to 0f, 0.32f to 1f, 0.86f to 1f, 1f to 0f).at(p, SlipEase)
        val out = Track(0f to 0f, 0.86f to 0f, 1f to -3f).at(p, SlipEase)
        val (label, value) = labels.slips.getOrElse(i) { "" to "" }
        group(220f, 53f + i * 51f, rotate = slipAngles[i], pivot = Offset(15f, 20f)) {
            group(-57f * k, (41f - i * 28f) * k + out, scale = 1f - 0.22f * k, alpha = a) {
                rect(0f, 3f, 134f, 40f, 12f, Color(0xFFCBBDB7))
                rect(0f, 0f, 134f, 40f, 12f, slipTones[i], Color.White)
                text(12f, 16f, label, 10f)
                if (value.isEmpty()) rect(12f, 23f, 70f, 7f, 3f, Color(0x33494255)) else text(12f, 31f, value, 14f, maxWidth = 112f)
            }
        }
    }
    group(172f, 153f) {
        rect(0f, 4f, 61f, 61f, 19f, Color(0xFFBDAEC7))
        rect(0f, 0f, 61f, 61f, 19f, Color(0xFFFFFAFF), Color(0xFFE1D4E5))
        val s = Track(0f to 1f, 0.22f to 1.1f, 0.48f to 1.1f, 0.8f to 1f, 1f to 1f).at(loop(3.6f, rest = 0f), EaseInOut)
        group(scale = s, pivot = Offset(30f, 30f)) { mark(12f, 12f, 37f, Mark.Gemini) }
    }
}

private fun Scene.organize(labels: SceneLabels) {
    rect(125f, 57f, 193f, 153f, 16f, Color(0xFFC5AD94))
    rect(125f, 54f, 193f, 153f, 16f, Color(0xFFE4CBB3))
    text(143f, 79f, labels.resultsTitle, 13f)
    val xs = listOf(-54f, 45f, -28f); val ys = listOf(-15f, -3f, 10f); val rs = listOf(-9f, 7f, -3f)
    val names = labels.results.ifEmpty { labels.documents }
    for (i in 0 until 3) {
        val k = Track(0f to 1f, 0.15f to 1f, 0.65f to 0f, 1f to 0f).at(loop(3f, i * 0.12f), Ease)
        group(139f + xs[i] * k, 91f + i * 35f + ys[i] * k, rotate = rs[i] * k) {
            card(0f, 0f, 165f, 27f) {
                text(10f, 18f, names.getOrElse(i) { "" }, 12f, maxWidth = 120f)
                line(sortedTick, Color(0xFF588367), 2f)
            }
        }
    }
}

private fun Scene.ready(labels: SceneLabels) {
    card(120f, 56f, 201f, 145f) {
        mark(15f, 10f, 24f, if (labels.resultsFromDrive) Mark.Drive else Mark.Gmail)
        text(48f, 28f, labels.resultsTitle, 15f)
        labels.results.take(3).forEachIndexed { i, name ->
            val k = Track(0f to 0f, 0.32f to 1f, 1f to 1f).at(once(0.7f, i * 0.16f), EaseOut)
            group(16f, 47f + i * 29f - 12f * (1f - k), alpha = k) {
                rect(0f, 0f, 169f, 23f, 6f, Color(0xFFEDF2EC))
                text(10f, 16f, name, 12f, maxWidth = 128f)
                line(filedTick, Color(0xFF4C7B5B), 2f)
            }
        }
    }
    val p = CubicBezierEasing(0.22f, 1.5f, 0.5f, 1f).transform(once(0.6f))
    group(323f, 189f, scale = 0.4f + 0.6f * p, alpha = once(0.6f)) {
        d.drawCircle(Color(0xFF304C40), 19f, Offset.Zero)
        line(badgeTick, Color(0xFFD8F8DC), 3f)
    }
}

/** Empty, paused and failed runs: the service's tile beside a short note. Nothing moves, because nothing is happening. */
private fun Scene.halted(g: WorkflowGroup, note: String) {
    val which = when (g) { WorkflowGroup.Connections -> Mark.Gmail; WorkflowGroup.Results -> Mark.Gemini; else -> Mark.Drive }
    d.withTransform({
        translate(117f, 96f)
        transform(Matrix().apply { this[0, 1] = tan(Math.toRadians(-5.0)).toFloat() })
        scale(89f / 90f, 89f / 90f, Offset.Zero)
    }) {
        rect(0f, 7f, 90f, 90f, 25f, Color(0xFFB7ADC1))
        rect(0f, 4f, 90f, 90f, 25f, Color(0xFFD8CFDF))
        d.drawRoundRect(Brush.linearGradient(listOf(Color.White, Color(0xFFF2EBF6)), Offset.Zero, Offset(90f, 90f)), Offset.Zero, Size(90f, 90f), CornerRadius(25f))
        d.drawRoundRect(Color.White, Offset.Zero, Size(90f, 90f), CornerRadius(25f), style = Stroke(1f))
        mark(18f, 18f, 54f, which)
    }
    card(231f, 110f, 100f, 53f) { text(14f, 32f, note, 15f, maxWidth = 76f) }
}

/** Draws one stage. [t] is seconds since the stage appeared. */
internal fun Scene.draw(stage: WorkflowStage, state: OpState, labels: SceneLabels, sourceIsGmail: Boolean = true) {
    val g = stage.group
    if (state == OpState.Failed || state == OpState.Empty) {
        backdrop(g)
        val brandGroup = if (g == WorkflowGroup.Inbox && sourceIsGmail) WorkflowGroup.Connections else g
        halted(brandGroup, if (state == OpState.Empty) "No items" else labels.paused)
        return
    }
    if (stage.ordinal < 4) {
        // Panel and background grow together, so the pastel shape shows on all four sides of the panel.
        d.withTransform({ translate(220f, 132f); scale(1.13f, 1.1f, Offset.Zero); translate(-220f, -132f) }) { backdrop(g) }
        connection(driveSide = stage.ordinal >= 2, done = stage.connected, labels = labels)
        return
    }
    backdrop(g)
    val enter = if (still) 1f else EaseOut.transform((t / 0.46f).coerceIn(0f, 1f))
    group(0f, 6f * (1f - enter), alpha = enter) {
        when (stage) {
            WorkflowStage.SyncingGmail -> sync(labels)
            WorkflowStage.ReadingEmails -> read(labels)
            WorkflowStage.FindingAttachments -> find(labels)
            WorkflowStage.PreparingFiles -> prepare(labels)
            WorkflowStage.UploadingToDrive -> upload(labels)
            WorkflowStage.ParsingWithGemini -> parse(labels)
            WorkflowStage.OrganizingResults -> organize(labels)
            else -> ready(labels)
        }
    }
}

@Suppress("unused") private val keepLinear = LinearEasing
