package app.passbook.ui.orb

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How an orb is built and drawn: the core mesh, an optional outer shell and latitude ribbons, and the soft body behind them. Sizes
 * are in dp at the 40 dp design size and scale with the orb.
 */
internal data class OrbStyle(
    val name: String,
    val points: Int = 96, val k: Int = 3,
    val edgeAlpha: Float = 0.5f, val edgeWidthDp: Float = 0.32f,
    val dotAlpha: Float = 0.55f, val dotRadiusDp: Float = 0.42f,
    val shellPoints: Int = 0, val shellK: Int = 3, val shellRadius: Float = 1.14f, val shellAlpha: Float = 0.2f,
    val ribbons: Int = 0, val ribbonAlpha: Float = 0.3f,
    val bodyAlpha: Float = 0.22f, val amp: Float = 1f, val rim: Float = 0.3f,
    /** The sphere's radius as a fraction of the orb's size. */
    val radius: Float = 0.36f,
    /** Point jitter (fraction of spacing): 0 is the bare golden spiral, ~0.4 reads as grown. */
    val jitter: Float = 0f,
    /** On ink, the body adds light (additive) rather than covering: luminous without a halo. */
    val glow: Boolean = false,
    /** How much travelling light bands modulate the mesh's edges (0 = even). */
    val shimmer: Float = 0f,
    /** Soft coloured lights drifting inside the body (0..3): the flowing gradient under the mesh. */
    val lobes: Int = 0, val lobeAlpha: Float = 0.35f,
) {
    companion object {
        /**
         * The orb: a coloured luminous body with three soft lights drifting inside it, carrying a grown, irregular, faint mesh that
         * light travels through. Chosen over a bare wireframe, a point cloud, layered shells and ribbons (see the debug gallery).
         */
        val Default = OrbStyle("Nebula", points = 84, k = 3, edgeAlpha = 0.4f, dotAlpha = 0.34f, dotRadiusDp = 0.38f, bodyAlpha = 0.34f, jitter = 0.42f, glow = true, shimmer = 0.6f, lobes = 3, lobeAlpha = 0.42f)
    }
}

/**
 * One orb's state and drawing. Every buffer is allocated here, once; [render] allocates nothing (it reuses its arrays, paint and
 * matrix). Time only moves forward in [render], by the frame-to-frame gap capped at 100 ms (as Thinking Orbs does), so an orb
 * coming back from a pause carries on instead of jumping.
 */
internal class OrbEngine(val style: OrbStyle) {
    private val n = style.points
    private val bx = FloatArray(n); private val by = FloatArray(n); private val bz = FloatArray(n)
    private val sx = FloatArray(n); private val sy = FloatArray(n); private val sz = FloatArray(n); private val sc = FloatArray(n)
    private val pairs: IntArray

    private val m = style.shellPoints
    private val hx = FloatArray(m); private val hy = FloatArray(m); private val hz = FloatArray(m)
    private val tx = FloatArray(m); private val ty = FloatArray(m); private val tz = FloatArray(m); private val tc = FloatArray(m)
    private val shellPairs: IntArray

    private val seg = 44
    private val ringCos = FloatArray(seg); private val ringSin = FloatArray(seg)
    private val rx = FloatArray(style.ribbons * seg); private val ry = FloatArray(style.ribbons * seg); private val rz = FloatArray(style.ribbons * seg)
    private val rc = FloatArray(style.ribbons * seg)

    // Motion: current values, velocities and targets of every parameter.
    private val value = FloatArray(OrbMotion.COUNT)
    private val velocity = FloatArray(OrbMotion.COUNT)
    private val target = FloatArray(OrbMotion.COUNT)
    private val ph = FloatArray(OrbGeometry.PHASES)

    // Palette: current OKLab stops + muted, springing toward the target palette's.
    private val pal = FloatArray(OrbPalette.STOPS * 3 + 3)
    private val palV = FloatArray(OrbPalette.STOPS * 3 + 3)
    private val palT = FloatArray(OrbPalette.STOPS * 3 + 3)
    private val lut = IntArray(LUT)
    private val scratch = FloatArray(3)
    private var palette: OrbPalette? = null

    // Clocks (ms of the orb's own time, which a mood can slow).
    private var shapeMs = 0.0; private var colourMs = 0.0; private var flowMs = 0.0; private var pulseMs = 0.0
    private var yaw = 0.0; private var wobble = 0.0; private var rippleMs = 0.0
    private var lastNanos = 0L
    private var mood = OrbMood.Idle; private var moodMs = 0.0; private var shown = OrbMood.Idle; private var shownMs = 0.0
    private var started = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bodyNow: Shader? = null; private var bodyWas: Shader? = null; private var bodyMuted: Shader? = null
    private var bodyMix = 1f; private var bodyMixV = 0f
    private val lobeNow = arrayOfNulls<Shader>(3); private val lobeWas = arrayOfNulls<Shader>(3)

    init {
        OrbGeometry.sphere(n, bx, by, bz, jitter = style.jitter.toDouble())
        pairs = if (style.k > 0) OrbGeometry.neighbourPairs(bx, by, bz, n, style.k) else IntArray(0)
        OrbGeometry.sphere(m, hx, hy, hz, turn = 1.1)
        shellPairs = if (m > 0) OrbGeometry.neighbourPairs(hx, hy, hz, m, style.shellK) else IntArray(0)
        for (i in 0 until seg) { val a = TAU * i / seg; ringCos[i] = cos(a).toFloat(); ringSin[i] = sin(a).toFloat() }
        OrbMotion.targets(OrbMood.Idle, 0.0, value)
        // A pleasant starting pose rather than every phase at zero.
        shapeMs = 41_000.0; colourMs = 23_000.0; flowMs = 0.0; yaw = 0.9; wobble = 0.4
    }

    /** Forget the last frame time, so the first frame after a pause advances by nothing rather than by the pause. */
    fun resetClock() { lastNanos = 0L }

    /**
     * Advances to [nanos] (ignored when [still]) and draws into [canvas], a [w]×[h] px area, at [density] px per dp. With [still],
     * nothing moves: geometry stays at Idle and the mood shows only in colour and brightness, as a single frame.
     */
    fun render(canvas: Canvas, w: Float, h: Float, density: Float, p: OrbPalette, requested: OrbMood, intensity: Float, speed: Float, level: () -> Float, nanos: Long, still: Boolean) {
        val dtMs = if (still || lastNanos == 0L || nanos <= lastNanos) 0.0 else min((nanos - lastNanos) / 1e6, 100.0)
        if (!still) lastNanos = nanos

        // Mood: the requested one, except that a press is held long enough to be seen.
        if (requested != mood) { mood = requested; moodMs = 0.0 } else moodMs += dtMs
        val next = if (shown == OrbMood.Pressed && requested != OrbMood.Pressed && shownMs < OrbMotion.PRESS_HOLD_MS) OrbMood.Pressed else requested
        if (next != shown) { shown = next; shownMs = 0.0 } else shownMs += dtMs
        OrbMotion.targets(shown, shownMs, target)
        // The level is read only while listening matters: a () -> Float call boxes its result, so reading it always would allocate.
        target[OrbMotion.LEVEL] = if (target[OrbMotion.LISTEN] > 0f || value[OrbMotion.LISTEN] > 0.001f) level().coerceIn(0f, 1f) * target[OrbMotion.LISTEN] else 0f

        if (p !== palette) {
            val first = palette == null
            if (palette != null && palette != p) { bodyWas = bodyNow; lobeNow.copyInto(lobeWas); bodyMix = 0f; bodyMixV = 0f }
            palette = p
            p.stops.copyInto(palT); p.muted.copyInto(palT, OrbPalette.STOPS * 3)
            if (first) palT.copyInto(pal)
            bodyNow = body(p, 2); bodyMuted = body(p, -1)
            for (i in 0 until style.lobes) lobeNow[i] = lobe(p, LOBE_STOPS[i])
            bodyPaint.blendMode = if (style.glow && p.dark) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER
        }

        if (still) {
            // One still frame: Idle geometry; the mood in colour and brightness only.
            OrbMotion.targets(OrbMood.Idle, 0.0, value)
            value[OrbMotion.SAT] = target[OrbMotion.SAT]; value[OrbMotion.BRIGHT] = target[OrbMotion.BRIGHT]; value[OrbMotion.MESH] = target[OrbMotion.MESH]
            // Without the compression to show it, a press is a clear dim of the still frame.
            if (shown == OrbMood.Pressed) value[OrbMotion.BRIGHT] = 0.62f
            palT.copyInto(pal); bodyMix = 1f
        } else if (dtMs > 0) {
            val dt = (dtMs / 1000).toFloat()
            OrbMotion.step(value, velocity, target, dt)
            OrbMotion.stepAll(pal, palV, palT, 4.5f, dt)
            val e = kotlin.math.exp(-4.5f * dt); val x0 = bodyMix - 1f; val k = bodyMixV + 4.5f * x0
            bodyMix = 1f + (x0 + k * dt) * e; bodyMixV = (bodyMixV - 4.5f * k * dt) * e
            val rate = dtMs * speed * value[OrbMotion.TIME]
            shapeMs += rate * (1 + 0.7 * (value[OrbMotion.DETAIL] - 0.12))
            colourMs += rate * value[OrbMotion.FLOW]
            flowMs += rate; pulseMs += rate; rippleMs += dtMs
            // Two slow, incommensurate turns: a yaw of about 17 s and a nodding wobble, never one mechanical spin.
            yaw = (yaw + rate * value[OrbMotion.ROT] * TAU / 17_000.0) % TAU
            wobble = (wobble + rate * value[OrbMotion.ROT] * TAU / (9_000.0 * 1.41421356)) % TAU
        }
        started = true

        OrbGeometry.phases(shapeMs, colourMs, flowMs, ph)
        buildLut()

        val cx = w / 2f; val cy = h / 2f
        val unit = min(w, h) / 40f   // px per design dp
        val breath = 1f + 0.022f * sin((shapeMs % 6_300.0) / 6_300.0 * TAU).toFloat()
        val radius = min(w, h) * style.radius * value[OrbMotion.SCALE] * breath
        val pulse = 0.5f + 0.5f * sin((pulseMs % 1_700.0) / 1_700.0 * TAU).toFloat()
        val amp = value[OrbMotion.AMP] * style.amp * (0.6f + 0.4f * intensity) * (1f + value[OrbMotion.PULSE] * 0.6f * pulse * pulse) + value[OrbMotion.LEVEL] * 0.1f
        val detail = value[OrbMotion.DETAIL]; val dir = value[OrbMotion.DIR]
        val ripple = value[OrbMotion.RIPPLE]; val ripPhase = ((rippleMs * 0.018) % TAU).toFloat()
        // On paper, thin coloured lines over white lose more than they do over ink: they carry a little more opacity.
        val ink = if (p.dark) 1f else 1.45f
        val bright = ink * (value[OrbMotion.BRIGHT] * (0.75f + 0.25f * intensity) * (1f + value[OrbMotion.PULSE] * 0.08f * pulse)).coerceIn(0f, 1.9f)

        // View rotation: yaw, then a pitch that nods around 18°, then a little roll.
        val pitch = 0.32 + 0.16 * sin(wobble); val roll = 0.10 * sin(wobble * 1.618 + 1.0)
        val cyaw = cos(yaw).toFloat(); val syaw = sin(yaw).toFloat()
        val cp = cos(pitch).toFloat(); val sp = sin(pitch).toFloat()
        val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()

        // --- Body: a soft radial light, offset up-left, cross-faded between palettes and toward the muted ink.
        drawBody(canvas, cx - radius * 0.16f, cy - radius * 0.2f, radius * 1.18f, bright / ink)
        if (style.lobes > 0) drawLobes(canvas, cx, cy, radius, bright / ink, cyaw, syaw, cp, sp)

        // --- Core points.
        for (i in 0 until n) {
            val x = bx[i]; val y = by[i]; val z = bz[i]
            var r = 1f + amp * OrbGeometry.field(x, y, z, ph, detail, dir)
            // Rotate the unit point into view.
            val x1 = x * cyaw + z * syaw; val z1 = -x * syaw + z * cyaw
            val y2 = y * cp - z1 * sp; val z2 = y * sp + z1 * cp
            val x3 = x1 * cr - y2 * sr; val y3 = x1 * sr + y2 * cr
            if (ripple > 0.001f) r += ripple * 0.045f * sin(8f * z2 + ripPhase)
            val f = PERSPECTIVE / (PERSPECTIVE - z2 * r)
            sx[i] = cx + radius * r * x3 * f; sy[i] = cy - radius * r * y3 * f; sz[i] = z2
            sc[i] = OrbGeometry.colour(x, y, z, ph, dir)
        }

        // --- Ribbons: latitude rings that drift up and down, carried by the same surface.
        if (style.ribbons > 0) {
            for (k in 0 until style.ribbons) {
                val base = if (style.ribbons == 1) 0f else -0.62f + 1.24f * k / (style.ribbons - 1)
                val lat = (base + 0.09f * sin(ph[k % 8] + k * 1.7f)).coerceIn(-0.9f, 0.9f)
                val rr = sqrt(1f - lat * lat)
                // Each ribbon has its own tilt, so they cross rather than stack.
                val tilt = 0.3f + 0.22f * k; val ct = cos(tilt); val st = sin(tilt)
                for (s in 0 until seg) {
                    val ux = rr * ringCos[s]; val uz0 = rr * ringSin[s]
                    val uy = lat * ct - uz0 * st; val uz = lat * st + uz0 * ct
                    val r = 1f + amp * OrbGeometry.field(ux, uy, uz, ph, detail, dir)
                    val x1 = ux * cyaw + uz * syaw; val z1 = -ux * syaw + uz * cyaw
                    val y2 = uy * cp - z1 * sp; val z2 = uy * sp + z1 * cp
                    val x3 = x1 * cr - y2 * sr; val y3 = x1 * sr + y2 * cr
                    val f = PERSPECTIVE / (PERSPECTIVE - z2 * r)
                    val o = k * seg + s
                    rx[o] = cx + radius * r * x3 * f; ry[o] = cy - radius * r * y3 * f; rz[o] = z2
                    rc[o] = OrbGeometry.colour(ux, uy, uz, ph, dir) * 0.8f + 0.2f
                }
            }
        }

        // --- Shell: a larger, sparser surface turning the other way, slower.
        if (m > 0) {
            val sy2 = sin(-yaw * 0.6 + 0.7).toFloat(); val cy2 = cos(-yaw * 0.6 + 0.7).toFloat()
            for (i in 0 until m) {
                val x = hx[i]; val y = hy[i]; val z = hz[i]
                val r = style.shellRadius + amp * 0.8f * OrbGeometry.field(y, z, x, ph, detail * 0.5f, dir)
                val x1 = x * cy2 + z * sy2; val z1 = -x * sy2 + z * cy2
                val y2 = y * cp - z1 * sp; val z2 = y * sp + z1 * cp
                val f = PERSPECTIVE / (PERSPECTIVE - z2 * r)
                tx[i] = cx + radius * r * x1 * f; ty[i] = cy - radius * r * y2 * f; tz[i] = z2
                tc[i] = 1f - OrbGeometry.colour(x, y, z, ph, dir)
            }
        }

        val minStroke = 0.6f
        paint.style = Paint.Style.STROKE

        // Ribbons first (they sit in the surface), then shell edges, then the core mesh, then joints on top.
        if (style.ribbons > 0) {
            paint.strokeWidth = maxOf(minStroke, 0.36f * unit)
            for (k in 0 until style.ribbons) for (s in 0 until seg) {
                val a = k * seg + s; val b = k * seg + (s + 1) % seg
                val d = (rz[a] + rz[b]) * 0.5f
                val alpha = style.ribbonAlpha * depth(d, 0f) * depth(d, 0f) * bright
                line(canvas, rx[a], ry[a], rx[b], ry[b], alpha, (rc[a] + rc[b]) * 0.5f)
            }
        }
        if (shellPairs.isNotEmpty()) {
            paint.strokeWidth = maxOf(minStroke, 0.26f * unit)
            var e = 0
            while (e < shellPairs.size) {
                val a = shellPairs[e]; val b = shellPairs[e + 1]; e += 2
                val d = (tz[a] + tz[b]) * 0.5f
                line(canvas, tx[a], ty[a], tx[b], ty[b], style.shellAlpha * depth(d, 0.05f) * bright, (tc[a] + tc[b]) * 0.5f)
            }
        }
        if (pairs.isNotEmpty() && style.edgeAlpha > 0f) {
            paint.strokeWidth = maxOf(minStroke, style.edgeWidthDp * unit)
            val ea = style.edgeAlpha * value[OrbMotion.MESH] * bright
            var e = 0
            while (e < pairs.size) {
                val a = pairs[e]; val b = pairs[e + 1]; e += 2
                val d = (sz[a] + sz[b]) * 0.5f
                // Back edges faint, front edges full, and the silhouette a touch brighter, so it reads as a sphere.
                val rimBoost = 1f + style.rim * (1f - abs(d)).let { it * it * it }
                val s = (sc[a] + sc[b]) * 0.5f
                // Light travelling through the mesh: bands that ride the colour field, so the net glints as it turns.
                val band = if (style.shimmer > 0f) 1f - style.shimmer + style.shimmer * (0.5f + 0.5f * sin(s * 9f + ph[8] * 3f)) else 1f
                line(canvas, sx[a], sy[a], sx[b], sy[b], ea * depth(d, 0.1f) * rimBoost * band, s)
            }
        }
        if (style.dotAlpha > 0f) {
            paint.style = Paint.Style.FILL
            val dr = maxOf(0.45f, style.dotRadiusDp * unit)
            for (i in 0 until n) {
                val d = sz[i]
                val alpha = style.dotAlpha * depth(d, 0.06f) * bright
                if (alpha < 0.01f) continue
                paint.color = withAlpha(lut[(sc[i] * (LUT - 1) + 0.5f).toInt()], alpha)
                canvas.drawCircle(sx[i], sy[i], dr * (0.7f + 0.45f * (d + 1f) * 0.5f), paint)
            }
        }
    }

    /** Opacity by depth: [floor] at the very back, rising to 1 at the front. */
    private fun depth(z: Float, floor: Float): Float { val t = ((z + 1f) * 0.5f).coerceIn(0f, 1f); return floor + (1f - floor) * t * sqrt(t) }

    private fun line(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, alpha: Float, s: Float) {
        if (alpha < 0.01f) return
        paint.color = withAlpha(lut[(s.coerceIn(0f, 1f) * (LUT - 1) + 0.5f).toInt()], alpha)
        canvas.drawLine(x0, y0, x1, y1, paint)
    }

    private fun withAlpha(rgb: Int, alpha: Float): Int = ((alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) or (rgb and 0xFFFFFF)

    /** The palette gradient as 128 sRGB colours, interpolated in OKLab and drained toward the muted ink by (1 − SAT). */
    private fun buildLut() {
        val stops = OrbPalette.STOPS; val sat = value[OrbMotion.SAT].coerceIn(0f, 1f)
        val mo = stops * 3
        for (i in 0 until LUT) {
            val t = i / (LUT - 1f) * (stops - 1)
            val a = min(t.toInt(), stops - 2); val f = t - a
            var L = pal[a * 3] + (pal[a * 3 + 3] - pal[a * 3]) * f
            var A = pal[a * 3 + 1] + (pal[a * 3 + 4] - pal[a * 3 + 1]) * f
            var B = pal[a * 3 + 2] + (pal[a * 3 + 5] - pal[a * 3 + 2]) * f
            if (sat < 0.999f) { L = pal[mo] + (L - pal[mo]) * sat; A = pal[mo + 1] + (A - pal[mo + 1]) * sat; B = pal[mo + 2] + (B - pal[mo + 2]) * sat }
            lut[i] = OkLab.toArgb(L, A, B, scratch)
        }
    }

    /** A radial body for stop [stop] of [p] (or its muted ink for −1). Made only when the palette changes, never per frame. */
    private fun body(p: OrbPalette, stop: Int): Shader {
        if (stop < 0) {
            val rgb = OkLab.toArgb(p.muted[0], p.muted[1], p.muted[2], FloatArray(3)) and 0xFFFFFF
            return RadialGradient(0f, 0f, 1f, intArrayOf(0xFF shl 24 or rgb, 0x5C shl 24 or rgb, 0x1A shl 24 or rgb, rgb), floatArrayOf(0f, 0.45f, 0.78f, 1f), Shader.TileMode.CLAMP)
        }
        // A light lavender centre falling through periwinkle and violet to indigo at the edge, gone before the edge.
        // On paper the centre is periwinkle rather than lavender: a pale centre on a pale ground would only wash out.
        val l = p.argb(if (p.dark) 2 else 1) and 0xFFFFFF; val pw = p.argb(1) and 0xFFFFFF; val v = p.argb(3) and 0xFFFFFF; val ind = p.argb(4) and 0xFFFFFF
        return RadialGradient(0f, 0f, 1f, intArrayOf(0xFF shl 24 or l, 0x9E shl 24 or pw, 0x40 shl 24 or v, 0x12 shl 24 or ind, ind), floatArrayOf(0f, 0.3f, 0.62f, 0.85f, 1f), Shader.TileMode.CLAMP)
    }

    private fun drawBody(canvas: Canvas, x: Float, y: Float, r: Float, bright: Float) {
        val base = style.bodyAlpha * bright * (if (palette?.dark == false) 0.8f else 1f)
        if (base < 0.005f) return
        val sat = value[OrbMotion.SAT].coerceIn(0f, 1f)
        val mix = bodyMix.coerceIn(0f, 1f)
        bodyPass(canvas, bodyWas, base * sat * (1f - mix), x, y, r)
        bodyPass(canvas, bodyNow, base * sat * mix, x, y, r)
        bodyPass(canvas, bodyMuted, base * (1f - sat), x, y, r)
    }

    /** A single-colour soft light for a lobe; made when the palette changes, never per frame. */
    private fun lobe(p: OrbPalette, stop: Int): Shader {
        val rgb = p.argb(stop) and 0xFFFFFF
        return RadialGradient(0f, 0f, 1f, intArrayOf(0xFF shl 24 or rgb, 0x70 shl 24 or rgb, 0x18 shl 24 or rgb, rgb), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
    }

    /**
     * Lobes: three coloured lights inside the sphere, each wandering on its own slow incommensurate path and turning with the
     * orb, so the colour under the mesh flows rather than sits. Front lobes are brighter than those behind.
     */
    private fun drawLobes(canvas: Canvas, cx: Float, cy: Float, radius: Float, bright: Float, cyaw: Float, syaw: Float, cp: Float, sp: Float) {
        val sat = value[OrbMotion.SAT].coerceIn(0f, 1f)
        val mix = bodyMix.coerceIn(0f, 1f)
        val base = style.lobeAlpha * bright * sat * (if (palette?.dark == false) 0.55f else 1f)
        for (i in 0 until style.lobes) {
            // A point inside the sphere, 0.45 of the radius out, moving on a Lissajous-like path of the colour phases.
            val a = ph[8] * (1f + 0.37f * i) + i * 2.1f; val b = ph[9] * (1f - 0.23f * i) + i * 1.3f
            val x = 0.45f * cos(a) * cos(b); val y = 0.45f * sin(b); val z = 0.45f * sin(a) * cos(b)
            val x1 = x * cyaw + z * syaw; val z1 = -x * syaw + z * cyaw
            val y2 = y * cp - z1 * sp; val z2 = y * sp + z1 * cp
            val lx = cx + radius * x1; val ly = cy - radius * y2; val lr = radius * (0.78f + 0.12f * z2)
            val front = 0.55f + 0.45f * (z2 / 0.45f + 1f) * 0.5f
            bodyPass(canvas, lobeWas[i], base * front * (1f - mix), lx, ly, lr)
            bodyPass(canvas, lobeNow[i], base * front * mix, lx, ly, lr)
        }
    }

    private fun bodyPass(canvas: Canvas, s: Shader?, a: Float, x: Float, y: Float, r: Float) {
        if (s == null || a < 0.004f) return
        // The shaders are made at unit size about the origin and never changed; the canvas places them. (Changing a shader's
        // local matrix makes Android rebuild its native object, which allocates every frame.)
        if (bodyPaint.shader !== s) bodyPaint.shader = s
        bodyPaint.alpha = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        canvas.save(); canvas.translate(x, y); canvas.scale(r, r)
        canvas.drawCircle(0f, 0f, 1f, bodyPaint)
        canvas.restore()
    }

    private companion object {
        const val LUT = 128
        /** Which palette stops the lobes take: periwinkle, violet, teal. */
        val LOBE_STOPS = intArrayOf(1, 3, 0)
        /** Camera distance in radii: a gentle perspective, enough that the front reads nearer. */
        const val PERSPECTIVE = 4.2f
    }
}
