package app.passbook.ui.workflow

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import app.passbook.ui.PbColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * The story of a sync, told in small drawn scenes on the app's own dark (or light) surfaces: two tiles being joined, letters
 * dropping into a tray, a letter read line by line, papers fanned and sent, rows lifted off a statement and filed, a book closed
 * with a tick. Each scene is drawn on a 320 by 200 stage from the seconds since it appeared, so it can be paused, replayed and
 * held still. Nothing here is text: bars stand for words, so a scene never says something the page beneath it does not.
 */
internal const val STORY_W = 320f
internal const val STORY_H = 200f

/** Which picture a stage gets. Several stages share one, differing by a detail. */
internal enum class StoryKind { Connect, Collect, Read, Papers, Send, File, Finished, Halted }

internal fun storyOf(stage: WorkflowStage, state: OpState): StoryKind = when {
    state == OpState.Failed || state == OpState.Empty -> StoryKind.Halted
    stage.ordinal < 4 -> StoryKind.Connect
    stage == WorkflowStage.SyncingGmail -> StoryKind.Collect
    stage == WorkflowStage.ReadingEmails || stage == WorkflowStage.FindingAttachments -> StoryKind.Read
    stage == WorkflowStage.PreparingFiles -> StoryKind.Papers
    stage == WorkflowStage.UploadingToDrive -> StoryKind.Send
    stage == WorkflowStage.Complete -> StoryKind.Finished
    else -> StoryKind.File
}

// ---- Timing ----

private fun clamp01(x: Float) = x.coerceIn(0f, 1f)
/** Progress through the stretch [a, b] of a cycle, held at 0 before and 1 after. */
private fun seg(p: Float, a: Float, b: Float) = clamp01((p - a) / (b - a))
private fun easeOut(x: Float) = 1f - (1f - x).pow(3)
private fun easeIn(x: Float) = x * x * x
private fun easeInOut(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
/** Arrives a little past its mark and settles back: the overshoot that makes a thing feel placed rather than stopped. */
private fun backOut(x: Float): Float { val c1 = 1.70158f; val c3 = c1 + 1f; return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2) }
/** A bump that is 1 at [at] and falls to 0 within [width] either side. */
private fun bump(x: Float, at: Float, width: Float) = clamp01(1f - abs(x - at) / width)

internal class Story(val d: DrawScope, val c: PbColors, val hue: Color, val t: Float, val still: Boolean) {
    val card: Color = lerp(c.surface, c.ink, 0.07f)
    val cardHi: Color = lerp(c.surface, c.ink, 0.13f)
    val edge: Color = c.ink.copy(alpha = 0.14f)
    val bar: Color = c.ink.copy(alpha = 0.26f)

    /** Where a repeating motion is in its cycle; with reduced motion, a chosen resting point. */
    fun loop(seconds: Float, delay: Float = 0f, rest: Float = 0.6f): Float {
        if (still) return rest
        val x = (t - delay) / seconds
        return if (x < 0f) 0f else x - floor(x)
    }
    /** Progress of a motion that plays once when the scene appears. */
    fun once(seconds: Float, delay: Float = 0f): Float = if (still) 1f else clamp01((t - delay) / seconds)

    fun group(x: Float = 0f, y: Float = 0f, rotate: Float = 0f, scale: Float = 1f, alpha: Float = 1f, block: () -> Unit) {
        if (alpha <= 0.004f || scale <= 0f) return
        d.withTransform({ translate(x, y); if (rotate != 0f) rotate(rotate, Offset.Zero); if (scale != 1f) scale(scale, scale, Offset.Zero) }) {
            if (alpha >= 0.996f) block()
            else d.drawIntoCanvas { cv -> cv.saveLayer(Rect(-400f, -400f, 400f, 400f), Paint().apply { this.alpha = alpha }); block(); cv.restore() }
        }
    }
    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Color, stroke: Color? = null) {
        d.drawRoundRect(fill, Offset(x, y), Size(w, h), CornerRadius(r))
        if (stroke != null) d.drawRoundRect(stroke, Offset(x, y), Size(w, h), CornerRadius(r), style = Stroke(1.2f))
    }
    fun pill(x: Float, y: Float, w: Float, h: Float, color: Color) = box(x, y, w, h, h / 2f, color)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Color, w: Float = 2f) = d.drawLine(color, Offset(x1, y1), Offset(x2, y2), w, StrokeCap.Round)
    fun stroke(path: Path, color: Color, w: Float = 2f) = d.drawPath(path, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    /** The first [part] of a path, for drawing a stroke in. */
    fun partial(path: Path, part: Float): Path = Path().also { out -> PathMeasure().apply { setPath(path, false); getSegment(0f, length * clamp01(part), out, true) } }

    /** A filled circle with a tick drawn into it by [drawn]; centred on the origin. */
    fun tickBadge(r: Float, pop: Float, drawn: Float, fill: Color = c.gain) = group(scale = pop) {
        d.drawCircle(c.bg, r + 2.5f, Offset.Zero); d.drawCircle(fill, r, Offset.Zero)
        val p = Path().apply { moveTo(-r * 0.42f, 0.02f * r); lineTo(-r * 0.1f, r * 0.34f); lineTo(r * 0.46f, -r * 0.32f) }
        stroke(partial(p, drawn), c.bg, r * 0.24f)
    }

    /** A rounded tile for a service or for Passbook itself; centred on the origin. */
    fun tile(size: Float, inside: () -> Unit) {
        box(-size / 2f, -size / 2f + 3f, size, size, size * 0.28f, c.bg.copy(alpha = 0.35f))
        box(-size / 2f, -size / 2f, size, size, size * 0.28f, cardHi, edge)
        inside()
    }
    /** Passbook's own mark: the P of the app icon, a stem in ink and a bowl in the chapter's colour. [lines] draws the bowl in. */
    fun book(size: Float, lines: Float = 1f) {
        val s = size; val w = s * 0.2f
        val bowl = Path().apply { moveTo(-s * 0.2f, -s * 0.33f); lineTo(s * 0.04f, -s * 0.33f); arcTo(Rect(-s * 0.2f, -s * 0.33f, s * 0.28f, s * 0.15f), -90f, 180f, false); lineTo(0f, s * 0.15f) }
        stroke(partial(bowl, lines), hue, w)
        line(-s * 0.2f, -s * 0.33f, -s * 0.2f, s * 0.36f, c.ink, w)
    }
    fun mark(which: Mark, size: Float) = d.withTransform({ translate(-size / 2f, -size / 2f) }) { d.drawMarkAt(which, size, c.ink) }

    /** An envelope, closed; centred on the origin. */
    fun envelope(w: Float, h: Float, unread: Boolean = true) {
        box(-w / 2f, -h / 2f, w, h, 6f, cardHi, edge)
        stroke(Path().apply { moveTo(-w / 2f + 4f, -h / 2f + 5f); lineTo(0f, 3f); lineTo(w / 2f - 4f, -h / 2f + 5f) }, c.ink.copy(alpha = 0.4f), 1.6f)
        if (unread) d.drawCircle(hue, 3f, Offset(w / 2f - 7f, h / 2f - 7f))
    }
    /** A sheet of paper with a coloured heading and ruled lines; its top-left corner at the origin. [lit] lights the first rows. */
    fun paper(w: Float, h: Float, rows: Int = 3, lit: Float = 0f, fold: Boolean = true) {
        box(0f, 3f, w, h, 7f, c.bg.copy(alpha = 0.3f))
        box(0f, 0f, w, h, 7f, cardHi, edge)
        pill(9f, 10f, w * 0.42f, 6f, hue)
        for (i in 0 until rows) {
            val on = clamp01(lit * rows - i)
            pill(9f, 26f + i * 12f, (w - 18f) * (if (i == rows - 1) 0.6f else 1f), 5f, lerp(bar, hue, on * 0.85f))
        }
        if (fold) stroke(Path().apply { moveTo(w - 14f, 0.6f); lineTo(w - 14f, 10f); lineTo(w - 0.6f, 10f) }, edge, 1.2f)
    }

    // ---- Scenes ----

    /** Passbook on the left, the service on the right, and the line between them. */
    fun connect(service: Mark, done: Boolean) {
        val near = if (done) backOut(once(0.55f)) else 0f                   // the tiles close up a little when joined
        val breathe = if (done) 0f else sin(loop(2.4f, rest = 0.25f) * 2f * PI.toFloat())
        val lx = 84f + 7f * near; val rx = 236f - 7f * near; val y = 100f
        val a = lx + 40f; val b = rx - 40f
        if (done) {
            line(b, y, b + (a - b) * easeOut(once(0.45f)), y, c.gain, 3f)
        } else {
            // Dots carry from the service to Passbook: each brightens as the wave passes it.
            val p = loop(1.5f, rest = 0.5f)
            for (i in 0..6) {
                val x = b + (a - b) * i / 6f
                val k = bump(i / 6f, p * 1.3f - 0.15f, 0.34f)
                d.drawCircle(lerp(c.ink.copy(alpha = 0.22f), hue, k), 2.2f + 1.6f * k, Offset(x, y - 3f * k))
            }
        }
        group(lx, y, scale = 1f + 0.02f * breathe) { tile(72f) { book(40f) } }
        group(rx, y, scale = 1f - 0.02f * breathe) { tile(72f) { mark(service, 38f) } }
        if (done) {
            val pop = backOut(once(0.4f, 0.28f))
            // One ring leaves the badge as it lands, so the joining has a beat to it.
            val ring = once(0.8f, 0.45f)
            if (ring > 0f && ring < 1f) d.drawCircle(c.gain.copy(alpha = 0.5f * (1f - ring)), 12f + 26f * easeOut(ring), Offset(rx + 30f, y - 30f), style = Stroke(2f))
            group(rx + 30f, y - 30f) { tickBadge(12f, pop, once(0.3f, 0.5f)) }
        }
    }

    /** Letters drop into a tray one after another. */
    fun collect() {
        val cx = 160f; val trayY = 146f
        // The tray dips as each letter lands.
        val land = (0 until 3).maxOf { i -> bump(loop(2.7f, i * 0.9f), 0.62f, 0.08f) }
        val dip = if (still) 0f else 3f * land
        // Back of the tray, then the letters, then its front lip: the letters go in behind the lip.
        box(cx - 84f, trayY - 16f + dip, 168f, 40f, 12f, card, edge)
        for (i in 0 until 3) {
            val p = loop(2.7f, i * 0.9f, rest = 0.3f + i * 0.12f)
            val fall = easeIn(seg(p, 0.05f, 0.62f))
            val x = cx + listOf(-58f, 6f, 54f)[i] * (1f - fall)
            val y = 24f + (trayY - 24f - 8f) * fall
            val alpha = seg(p, 0f, 0.12f) * (1f - seg(p, 0.62f, 0.7f))
            group(x, y, rotate = listOf(-14f, 8f, 16f)[i] * (1f - fall), scale = 1f - 0.12f * fall, alpha = alpha) { envelope(50f, 34f) }
        }
        box(cx - 84f, trayY + 4f + dip, 168f, 26f, 10f, cardHi, edge)
        group(cx - 62f, trayY + 17f + dip) { mark(Mark.Gmail, 15f) }
        pill(cx - 44f, trayY + 14f + dip, 64f, 6f, bar)
    }

    /** A letter rises out of its envelope and is read line by line; with [attachment], a file comes off it. */
    fun read(attachment: Boolean) {
        val cx = 160f
        val p = loop(3.6f, rest = 0.62f)
        val rise = easeOut(seg(p, 0.02f, 0.26f)) - easeIn(seg(p, 0.88f, 1f))
        val lit = seg(p, 0.28f, 0.66f)
        box(cx - 62f, 104f, 124f, 70f, 10f, card, edge)                                  // the envelope's back
        group(cx - 46f, 112f - 74f * rise) { paper(92f, 84f, rows = 4, lit = lit, fold = false) }
        // The envelope's pocket, drawn over the foot of the letter.
        val pocket = Path().apply { moveTo(cx - 62f, 118f); lineTo(cx, 148f); lineTo(cx + 62f, 118f); lineTo(cx + 62f, 164f); quadraticTo(cx + 62f, 174f, cx + 52f, 174f); lineTo(cx - 52f, 174f); quadraticTo(cx - 62f, 174f, cx - 62f, 164f); close() }
        d.drawPath(pocket, cardHi); stroke(pocket, edge, 1.2f)
        if (attachment) {
            // The file lifts off the letter, swings out to the side and settles.
            val out = backOut(seg(p, 0.5f, 0.72f)) * (1f - seg(p, 0.9f, 1f))
            group(cx + 34f + 46f * out, 86f - 22f * out, rotate = -8f + 14f * out, scale = 0.5f + 0.5f * out, alpha = clamp01(out * 3f)) {
                box(-22f, -15f, 44f, 30f, 7f, lerp(cardHi, hue, 0.22f), hue.copy(alpha = 0.7f))
                pill(-14f, -6f, 20f, 4f, hue); pill(-14f, 3f, 28f, 4f, bar)
            }
        }
    }

    /** Papers fan out of a stack and are checked. */
    fun papers() {
        val p = loop(3.2f, rest = 0.5f)
        val fan = easeInOut(seg(p, 0.05f, 0.35f)) - easeInOut(seg(p, 0.8f, 0.98f))
        for (i in 0 until 3) {
            val spread = (i - 1) * fan
            group(160f + 44f * spread, 62f + 8f * abs(spread), rotate = 11f * spread) { group(-36f, 0f) { paper(72f, 94f, rows = 4, lit = if (i == 1) seg(p, 0.38f, 0.62f) else 0f) } }
        }
        group(196f, 66f) { tickBadge(11f, backOut(seg(p, 0.6f, 0.72f)) * (1f - seg(p, 0.82f, 0.9f)), seg(p, 0.66f, 0.76f)) }
    }

    /** A paper travels along an arc into the Drive tile. */
    fun send() {
        val p = loop(2.4f, rest = 0.45f)
        val go = easeInOut(seg(p, 0.08f, 0.72f))
        val from = Offset(78f, 138f); val to = Offset(238f, 76f); val bend = Offset(150f, 40f)
        fun at(u: Float) = Offset((1 - u) * (1 - u) * from.x + 2 * (1 - u) * u * bend.x + u * u * to.x, (1 - u) * (1 - u) * from.y + 2 * (1 - u) * u * bend.y + u * u * to.y)
        // The route ahead is faint; what has been covered is lit.
        for (i in 0..14) { val u = i / 14f; d.drawCircle(if (u <= go) hue.copy(alpha = 0.75f) else c.ink.copy(alpha = 0.16f), 1.7f, at(u)) }
        val arrive = bump(p, 0.74f, 0.1f)
        group(to.x, to.y, scale = 1f + 0.07f * arrive) { tile(70f) { mark(Mark.Drive, 36f) } }
        val pos = at(go)
        group(pos.x, pos.y, rotate = -10f + 22f * go, scale = 1f - 0.55f * easeIn(go), alpha = seg(p, 0f, 0.08f) * (1f - seg(p, 0.66f, 0.74f))) { group(-24f, -31f) { paper(48f, 62f, rows = 2) } }
        group(to.x + 28f, to.y - 28f) { tickBadge(10f, backOut(seg(p, 0.74f, 0.84f)) * (1f - seg(p, 0.94f, 1f)), seg(p, 0.78f, 0.88f)) }
    }

    /** Rows are lifted off a statement by Gemini's spark and filed, one by one, into the book. */
    fun file() {
        val p = loop(4.2f, rest = 0.7f)
        val sx = 46f; val sy = 34f; val sw = 104f
        group(sx, sy) { paper(sw, 132f, rows = 0) }
        val bx = 190f; val by = 34f; val bw = 96f
        box(bx, by + 3f, bw, 132f, 12f, c.bg.copy(alpha = 0.3f)); box(bx, by, bw, 132f, 12f, cardHi, edge)
        line(bx + 18f, by + 1f, bx + 18f, by + 131f, edge, 1.2f)
        pill(bx + 28f, by + 12f, 34f, 6f, c.ink.copy(alpha = 0.6f))
        val beam = seg(p, 0.06f, 0.78f)
        for (i in 0 until 4) {
            val rowY = sy + 34f + i * 22f
            val startAt = 0.10f + i * 0.17f
            val lift = easeInOut(seg(p, startAt, startAt + 0.2f))
            val gone = seg(p, 0.92f, 1f)
            // What is left on the statement once a row has been read: its outline only.
            pill(sx + 10f, rowY, sw - 20f, 8f, lerp(bar, c.ink.copy(alpha = 0.08f), clamp01(lift * 4f)))
            val tx = sx + 10f + (bx + 28f - sx - 10f) * lift
            val ty = rowY + (by + 34f + i * 22f - rowY) * lift - 14f * sin(lift * PI.toFloat())
            if (lift > 0f) group(tx, ty, alpha = 1f - gone) {
                pill(0f, 0f, (sw - 20f) + ((bw - 40f) - (sw - 20f)) * lift, 8f, lerp(hue, c.ink.copy(alpha = 0.55f), seg(lift, 0.85f, 1f)))
            }
            val ticked = seg(p, startAt + 0.2f, startAt + 0.27f)
            if (ticked > 0f) group(bx + 9f, by + 38f + i * 22f, alpha = 1f - gone) { tickBadge(4.5f, backOut(ticked), 1f) }
        }
        // The spark rides the beam down the statement.
        val beamY = sy + 26f + 96f * beam
        val on = seg(p, 0.04f, 0.08f) * (1f - seg(p, 0.78f, 0.84f))
        if (on > 0f) group(alpha = on) {
            d.drawLine(Brush.horizontalGradient(listOf(Color.Transparent, hue, Color.Transparent), sx, sx + sw), Offset(sx, beamY), Offset(sx + sw, beamY), 2f)
            group(sx + sw + 2f, beamY, rotate = 90f * beam) { mark(Mark.Gemini, 18f) }
        }
    }

    /** The book, closed, with a ring drawn round it and a tick. */
    fun finished() {
        val cx = 160f; val cy = 98f
        val ring = easeOut(once(0.6f, 0.1f))
        d.drawCircle(c.ink.copy(alpha = 0.08f), 62f, Offset(cx, cy), style = Stroke(3f))
        d.drawArc(c.gain, -90f, 360f * ring, false, Offset(cx - 62f, cy - 62f), Size(124f, 124f), style = Stroke(3.5f, cap = StrokeCap.Round))
        // A few specks leave the ring as it closes.
        val burst = once(0.9f, 0.55f)
        if (burst > 0f && burst < 1f) for (i in 0 until 8) {
            val a = (i / 8f) * 2f * PI.toFloat() + 0.3f
            val r = 66f + 22f * easeOut(burst)
            d.drawCircle((if (i % 2 == 0) c.gain else hue).copy(alpha = 1f - burst), 2.6f * (1f - 0.5f * burst), Offset(cx + r * cos(a), cy + r * sin(a)))
        }
        val float = if (still) 0f else 2.5f * sin(t * 1.6f)
        group(cx, cy + float, scale = 0.9f + 0.1f * backOut(once(0.5f))) { tile(78f) { book(44f, lines = easeOut(once(0.5f, 0.3f))) } }
        group(cx + 44f, cy - 44f) { tickBadge(15f, backOut(once(0.42f, 0.55f)), once(0.32f, 0.75f)) }
    }

    /** Stopped: the book alone, with a pause mark, quite still. */
    fun halted() {
        group(160f, 98f) { tile(78f) { book(44f) } }
        group(204f, 54f) {
            d.drawCircle(c.bg, 17.5f, Offset.Zero); d.drawCircle(c.stale, 15f, Offset.Zero)
            line(-4.5f, -5.5f, -4.5f, 5.5f, c.bg, 3.4f); line(4.5f, -5.5f, 4.5f, 5.5f, c.bg, 3.4f)
        }
    }

    fun draw(stage: WorkflowStage, state: OpState) {
        // A soft light in the chapter's colour behind whatever is on stage.
        d.drawCircle(Brush.radialGradient(listOf(hue.copy(alpha = 0.20f), Color.Transparent), Offset(160f, 100f), 150f), 150f, Offset(160f, 100f))
        when (storyOf(stage, state)) {
            StoryKind.Halted -> halted()
            StoryKind.Connect -> connect(if (stage.ordinal >= 2) Mark.Drive else Mark.Gmail, done = stage.connected)
            StoryKind.Collect -> collect()
            StoryKind.Read -> read(attachment = stage == WorkflowStage.FindingAttachments)
            StoryKind.Papers -> papers()
            StoryKind.Send -> send()
            StoryKind.File -> file()
            StoryKind.Finished -> finished()
        }
    }
}
