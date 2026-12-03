package app.passbook.ui.orb

import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Debug builds only flip this (from the orb gallery): draw with the Canvas fallback even where the shader is available, so the
 * fallback can be looked at on any phone.
 */
internal object OrbDebug { @Volatile var forceCanvas = false }

/**
 * One orb's state and drawing. A soft lobed form (a core and six lobes, see [OrbGeometry.lobes]) drawn as fused translucent bubble
 * volumes: a see-through deep interior, fine contour striations, a bright fresnel rim where each lobe turns away, and a colour
 * gradient that sweeps round the form. On Android 13+ an AGSL shader draws it per pixel; below, a Canvas version draws each lobe
 * as a few concentric contour rings over a translucent fill.
 *
 * Every buffer is allocated here, once. Time only moves forward in [render], by the frame-to-frame gap capped at 100 ms, so an
 * orb coming back from a pause carries on instead of jumping.
 */
internal class OrbEngine {
    // Motion: current values, velocities and targets of every parameter.
    private val value = FloatArray(OrbMotion.COUNT)
    private val velocity = FloatArray(OrbMotion.COUNT)
    private val target = FloatArray(OrbMotion.COUNT)
    private val ph = FloatArray(OrbGeometry.PHASES)
    private val lobes = FloatArray(OrbGeometry.LOBES * OrbGeometry.STRIDE)

    // Palette: current OKLab stops + muted + deep, springing toward the target palette's.
    private val pal = FloatArray(PAL)
    private val palV = FloatArray(PAL)
    private val palT = FloatArray(PAL)
    private var palette: OrbPalette? = null
    private val rgb = FloatArray(OrbPalette.STOPS * 3)   // stops as sRGB 0..1, drained by SAT
    private val deepRgb = FloatArray(3)
    private val lut = IntArray(LUT)                       // the loop of colours for the Canvas path
    private var deepArgb = 0
    private val scratch = FloatArray(3)

    // Clocks (ms of the orb's own time, which a mood can slow).
    private var shapeMs = 41_000.0; private var colourMs = 23_000.0; private var flowMs = 0.0; private var pulseMs = 0.0
    private var yaw = 0.9; private var wobble = 0.4; private var rollPhase = 2.2; private var stripeMs = 0.0
    private var lastNanos = 0L
    private var mood = OrbMood.Idle; private var shown = OrbMood.Idle; private var shownMs = 0.0

    // Shader path (API 33+), built once on first use.
    private var shader: Any? = null
    private val shaderPaint = Paint()
    private val lobeU = FloatArray(OrbGeometry.LOBES * 4)
    private val axisU = FloatArray(OrbGeometry.LOBES * 4)

    // Canvas path.
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val order = IntArray(OrbGeometry.LOBES)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** One fresnel-profile radial light per palette stop, plus the muted ink: made when the palette changes, never per frame. */
    private val rims = arrayOfNulls<android.graphics.Shader>(OrbPalette.STOPS + 1)

    init { OrbMotion.targets(OrbMood.Idle, 0.0, value) }

    /** Forget the last frame time, so the first frame after a pause advances by nothing rather than by the pause. */
    fun resetClock() { lastNanos = 0L }

    /**
     * Advances to [nanos] (ignored when [still]) and draws into [canvas], a [w]×[h] px area. With [still], nothing moves: the form
     * holds its Idle shape and the mood shows only in colour and brightness, as a single frame.
     */
    fun render(canvas: Canvas, w: Float, h: Float, p: OrbPalette, requested: OrbMood, intensity: Float, speed: Float, level: () -> Float, nanos: Long, still: Boolean) {
        val dtMs = if (still || lastNanos == 0L || nanos <= lastNanos) 0.0 else min((nanos - lastNanos) / 1e6, 100.0)
        if (!still) lastNanos = nanos

        // Mood: the requested one, except that a press is held long enough to be seen.
        mood = requested
        val next = if (shown == OrbMood.Pressed && requested != OrbMood.Pressed && shownMs < OrbMotion.PRESS_HOLD_MS) OrbMood.Pressed else requested
        if (next != shown) { shown = next; shownMs = 0.0 } else shownMs += dtMs
        OrbMotion.targets(shown, shownMs, target)
        // The level is read only while listening matters: a () -> Float call boxes its result, so reading it always would allocate.
        target[OrbMotion.LEVEL] = if (target[OrbMotion.LISTEN] > 0f || value[OrbMotion.LISTEN] > 0.001f) level().coerceIn(0f, 1f) * target[OrbMotion.LISTEN] else 0f

        if (p !== palette) {
            val first = palette == null
            palette = p
            p.stops.copyInto(palT); p.muted.copyInto(palT, MUTED); p.deep.copyInto(palT, DEEP)
            if (first) palT.copyInto(pal)
            if (Build.VERSION.SDK_INT < 33 || OrbDebug.forceCanvas) {
                for (i in 0 until OrbPalette.STOPS) rims[i] = rim(p.argb(i))
                rims[OrbPalette.STOPS] = rim(OkLab.toArgb(p.muted[0], p.muted[1], p.muted[2], scratch))
                rimPaint.blendMode = if (p.dark) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER
            }
        }

        if (still) {
            OrbMotion.targets(OrbMood.Idle, 0.0, value)
            value[OrbMotion.SAT] = target[OrbMotion.SAT]; value[OrbMotion.BRIGHT] = target[OrbMotion.BRIGHT]; value[OrbMotion.MESH] = target[OrbMotion.MESH]
            // Without the squash to show it, a press is a clear dim of the still frame.
            if (shown == OrbMood.Pressed) value[OrbMotion.BRIGHT] = 0.62f
            palT.copyInto(pal)
        } else if (dtMs > 0) {
            val dt = (dtMs / 1000).toFloat()
            OrbMotion.step(value, velocity, target, dt)
            OrbMotion.stepAll(pal, palV, palT, 4.5f, dt)
            val rate = dtMs * speed * value[OrbMotion.TIME]
            shapeMs += rate * (1 + 0.9 * (value[OrbMotion.DETAIL] - 0.12))
            colourMs += rate * value[OrbMotion.FLOW]
            flowMs += rate; pulseMs += rate
            stripeMs += rate * (1 + 1.5 * value[OrbMotion.DETAIL] + value[OrbMotion.DIR])
            // Two slow, incommensurate turns: a yaw of about 21 s and a nodding wobble, never one mechanical spin.
            yaw = (yaw + rate * value[OrbMotion.ROT] * TAU / 21_000.0) % TAU
            wobble = (wobble + rate * value[OrbMotion.ROT] * TAU / (9_000.0 * 1.41421356)) % TAU
            // Roll has its own phase: deriving it from the wrapped wobble (wobble × φ) would jump at every wrap.
            rollPhase = (rollPhase + rate * value[OrbMotion.ROT] * TAU / (9_000.0 * 1.41421356) * 1.618) % TAU
        }

        OrbGeometry.phases(shapeMs, colourMs, flowMs, ph)
        val pulse = 0.5f + 0.5f * sin((pulseMs % 1_700.0) / 1_700.0 * TAU).toFloat()
        val amp = value[OrbMotion.AMP] * (0.6f + 0.4f * intensity) * (1f + value[OrbMotion.PULSE] * 0.7f * pulse * pulse) + value[OrbMotion.LEVEL] * 0.09f
        OrbGeometry.lobes(ph, amp, yaw, wobble, rollPhase, lobes)
        colours()

        val cx = w / 2f; val cy = h / 2f
        val breath = 1f + 0.022f * sin((shapeMs % 6_300.0) / 6_300.0 * TAU).toFloat()
        val s = value[OrbMotion.SCALE]
        // A press squashes: shorter and a little wider, as something soft would.
        val sx = (1f + (1f - s) * 0.45f) * breath * (s * 0.35f + 0.65f); val sy = s * breath
        val radius = min(w, h) * RADIUS
        val bright = (value[OrbMotion.BRIGHT] * (0.75f + 0.25f * intensity) * (1f + value[OrbMotion.PULSE] * 0.1f * pulse)).coerceIn(0f, 1.4f)
        val colourTurn = (ph[8] / TAU).toFloat()
        val stripeDrift = ((stripeMs * 0.0011) % TAU).toFloat()
        val freq = 78f + 40f * value[OrbMotion.DETAIL] + 10f * value[OrbMotion.DIR]
        val dark = p.dark

        if (Build.VERSION.SDK_INT >= 33 && !OrbDebug.forceCanvas) {
            drawShader(canvas, w, h, cx, cy, sx, sy, radius, bright, colourTurn, stripeDrift, freq, dark)
        } else {
            drawCanvas(canvas, cx, cy, sx, sy, radius, bright, colourTurn, dark)
        }
    }

    /** The current stops as sRGB floats (and the Canvas path's loop of colours), drained toward the muted ink by (1 − SAT). */
    private fun colours() {
        val sat = value[OrbMotion.SAT].coerceIn(0f, 1f)
        for (i in 0 until OrbPalette.STOPS) {
            var L = pal[i * 3]; var A = pal[i * 3 + 1]; var B = pal[i * 3 + 2]
            if (sat < 0.999f) { L = pal[MUTED] + (L - pal[MUTED]) * sat; A = pal[MUTED + 1] + (A - pal[MUTED + 1]) * sat; B = pal[MUTED + 2] + (B - pal[MUTED + 2]) * sat }
            OkLab.linear(L, A, B, scratch)
            for (k in 0..2) rgb[i * 3 + k] = OkLab.toGamma(scratch[k].coerceIn(0f, 1f))
        }
        OkLab.linear(pal[DEEP], pal[DEEP + 1] * sat, pal[DEEP + 2] * sat, scratch)
        for (k in 0..2) deepRgb[k] = OkLab.toGamma(scratch[k].coerceIn(0f, 1f))
        deepArgb = OkLab.toArgb(pal[DEEP], pal[DEEP + 1] * sat, pal[DEEP + 2] * sat, scratch)
        if (Build.VERSION.SDK_INT < 33 || OrbDebug.forceCanvas) {
            val stops = OrbPalette.STOPS
            for (i in 0 until LUT) {
                val t = i * stops / LUT.toFloat(); val a = t.toInt() % stops; val b = (a + 1) % stops
                var f = t - t.toInt(); f = f * f * (3 - 2 * f)
                var L = pal[a * 3] + (pal[b * 3] - pal[a * 3]) * f
                var A = pal[a * 3 + 1] + (pal[b * 3 + 1] - pal[a * 3 + 1]) * f
                var B = pal[a * 3 + 2] + (pal[b * 3 + 2] - pal[a * 3 + 2]) * f
                if (sat < 0.999f) { L = pal[MUTED] + (L - pal[MUTED]) * sat; A = pal[MUTED + 1] + (A - pal[MUTED + 1]) * sat; B = pal[MUTED + 2] + (B - pal[MUTED + 2]) * sat }
                lut[i] = OkLab.toArgb(L, A, B, scratch)
            }
        }
    }

    @RequiresApi(33)
    private fun drawShader(canvas: Canvas, w: Float, h: Float, cx: Float, cy: Float, sx: Float, sy: Float, radius: Float, bright: Float, colourTurn: Float, drift: Float, freq: Float, dark: Boolean) {
        val sh = (shader as? android.graphics.RuntimeShader) ?: android.graphics.RuntimeShader(AGSL).also { shader = it; shaderPaint.shader = it }
        for (i in 0 until OrbGeometry.LOBES) {
            val o = i * OrbGeometry.STRIDE
            lobeU[i * 4] = lobes[o] * radius; lobeU[i * 4 + 1] = -lobes[o + 1] * radius; lobeU[i * 4 + 2] = lobes[o + 2] * radius; lobeU[i * 4 + 3] = lobes[o + 3]
            axisU[i * 4] = lobes[o + 4]; axisU[i * 4 + 1] = lobes[o + 5]; axisU[i * 4 + 2] = lobes[o + 6]; axisU[i * 4 + 3] = lobes[o + 7]
        }
        sh.setFloatUniform("uCenter", cx, cy)
        sh.setFloatUniform("uSq", sx, sy)
        sh.setFloatUniform("uLobe", lobeU)
        sh.setFloatUniform("uAxis", axisU)
        sh.setFloatUniform("uPal0", rgb[0], rgb[1], rgb[2])
        sh.setFloatUniform("uPal1", rgb[3], rgb[4], rgb[5])
        sh.setFloatUniform("uPal2", rgb[6], rgb[7], rgb[8])
        sh.setFloatUniform("uPal3", rgb[9], rgb[10], rgb[11])
        sh.setFloatUniform("uPal4", rgb[12], rgb[13], rgb[14])
        sh.setFloatUniform("uDeep", deepRgb[0], deepRgb[1], deepRgb[2])
        val rim = if (dark) 2.6f else 1.6f
        sh.setFloatUniform("uA", colourTurn, drift, freq, rim)
        sh.setFloatUniform("uB", value[OrbMotion.DIR] * 0.35f, bright, 0.6f * value[OrbMotion.MESH], if (dark) 1f else 0f)
        // Glow reach: about 4% of the orb's size, the most the owner's brief allows without a halo.
        sh.setFloatUniform("uC", min(w, h) * 0.035f, if (dark) 0.5f else 0.28f, if (dark) 0.78f else 0.5f, radius)
        // The glow may reach a little past the box (nothing clips it there), so the rect is drawn with a margin.
        val m = min(w, h) * 0.2f
        canvas.drawRect(-m, -m, w + m, h + m, shaderPaint)
    }

    private fun drawCanvas(canvas: Canvas, cx: Float, cy: Float, sx: Float, sy: Float, radius: Float, bright: Float, colourTurn: Float, dark: Boolean) {
        if (rims[0] == null) palette?.let { p -> for (i in 0 until OrbPalette.STOPS) rims[i] = rim(p.argb(i)); rims[OrbPalette.STOPS] = rim(OkLab.toArgb(p.muted[0], p.muted[1], p.muted[2], scratch)); rimPaint.blendMode = if (p.dark) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER }
        // Back lobes first, so nearer rims sit over farther ones.
        for (i in 0 until OrbGeometry.LOBES) order[i] = i
        for (i in 1 until OrbGeometry.LOBES) { var j = i; while (j > 0 && lobes[order[j - 1] * OrbGeometry.STRIDE + 3] > lobes[order[j] * OrbGeometry.STRIDE + 3]) { val t = order[j]; order[j] = order[j - 1]; order[j - 1] = t; j-- } }
        val sat = value[OrbMotion.SAT].coerceIn(0f, 1f)
        canvas.save(); canvas.translate(cx, cy); canvas.scale(sx, sy)
        val px = 1f / ((sx + sy) / 2f)
        // The deep interior, once for the whole form, under every lobe.
        for (n in 0 until OrbGeometry.LOBES) {
            val o = order[n] * OrbGeometry.STRIDE
            fill.color = withAlpha(deepArgb, (if (dark) 0.42f else 0.2f) * lobes[o + 7])
            canvas.drawCircle(lobes[o] * radius, -lobes[o + 1] * radius, lobes[o + 2] * radius, fill)
        }
        for (n in 0 until OrbGeometry.LOBES) {
            val i = order[n]; val o = i * OrbGeometry.STRIDE
            val x = lobes[o] * radius; val y = -lobes[o + 1] * radius; val r = lobes[o + 2] * radius
            val front = 0.5f + 0.5f * lobes[o + 3]
            val wgt = lobes[o + 7] * (0.55f + 0.45f * front) * bright
            // The colour where this lobe sits on the sweep round the form: a crossfade of the two nearest stops.
            var turn = (atan2(-y, x) / TAU.toFloat()) + colourTurn + i * 0.022f
            turn = ((turn % 1f) + 1f) % 1f
            val t = turn * OrbPalette.STOPS; val a = t.toInt() % OrbPalette.STOPS; val b = (a + 1) % OrbPalette.STOPS
            var f = t - t.toInt(); f = f * f * (3 - 2 * f)
            val k = if (dark) 0.75f else 0.85f
            rimPass(canvas, rims[a], wgt * k * sat * (1f - f), x, y, r)
            rimPass(canvas, rims[b], wgt * k * sat * f, x, y, r)
            rimPass(canvas, rims[OrbPalette.STOPS], wgt * k * (1f - sat), x, y, r)
            // A few fine contour rings near the rim: the striations, as far as a Canvas can draw them.
            val c = lut[(turn * (LUT - 1)).toInt()]
            ring.strokeWidth = 0.7f * px
            for (q in RINGS.indices) {
                ring.color = withAlpha(c, RING_ALPHA[q] * wgt * (if (dark) 0.55f else 0.7f))
                canvas.drawCircle(x, y, r * RINGS[q], ring)
            }
        }
        canvas.restore()
    }

    private fun rimPass(canvas: Canvas, s: android.graphics.Shader?, a: Float, x: Float, y: Float, r: Float) {
        if (s == null || a < 0.004f) return
        if (rimPaint.shader !== s) rimPaint.shader = s
        rimPaint.alpha = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        canvas.save(); canvas.translate(x, y); canvas.scale(r, r)
        canvas.drawCircle(0f, 0f, 1f, rimPaint)
        canvas.restore()
    }

    /** A unit radial light that is clear in the middle and brightest just inside the edge: a sphere's fresnel rim, flattened. */
    private fun rim(argb: Int): android.graphics.Shader {
        val c = argb and 0xFFFFFF
        return android.graphics.RadialGradient(0f, 0f, 1f, intArrayOf(c, c, 0x30 shl 24 or c, 0x9A shl 24 or c, 0xFF shl 24 or c, c),
            floatArrayOf(0f, 0.45f, 0.75f, 0.9f, 0.97f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }

    private fun withAlpha(rgb: Int, alpha: Float): Int = ((alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24) or (rgb and 0xFFFFFF)

    private companion object {
        const val LUT = 128
        const val MUTED = OrbPalette.STOPS * 3
        const val DEEP = MUTED + 3
        const val PAL = DEEP + 3
        /** The core's radius as a fraction of the orb's box; the lobes reach about 1.0–1.15 of it. */
        const val RADIUS = 0.6f
        val RINGS = floatArrayOf(0.985f, 0.95f, 0.91f, 0.86f)
        val RING_ALPHA = floatArrayOf(0.5f, 0.35f, 0.24f, 0.15f)

        /**
         * Each pixel adds up the lobes it lies in. Inside a lobe, with z the height of its sphere at that pixel, the rim term
         * (1 − z)² is the fresnel glow where the surface turns away; the striations are cosines of the height along a tilted axis,
         * faded to their average where they would be closer than ~2 px apart (the spacing is known analytically, so no derivatives
         * are needed); the interior is a see-through deep fill. Colour is a loop of five stops by angle round the form, offset per
         * lobe. Outside every lobe a short glow falls off from the nearest rim.
         */
        const val AGSL = """
uniform float2 uCenter; uniform float2 uSq;
uniform float4 uLobe[7]; uniform float4 uAxis[7];
uniform float3 uPal0; uniform float3 uPal1; uniform float3 uPal2; uniform float3 uPal3; uniform float3 uPal4;
uniform float3 uDeep;
uniform float4 uA; uniform float4 uB; uniform float4 uC;

float3 pal(float t) {
    t = fract(t) * 5.0;
    float f = fract(t); f = f * f * (3.0 - 2.0 * f);
    if (t < 1.0) return mix(uPal0, uPal1, f);
    if (t < 2.0) return mix(uPal1, uPal2, f);
    if (t < 3.0) return mix(uPal2, uPal3, f);
    if (t < 4.0) return mix(uPal3, uPal4, f);
    return mix(uPal4, uPal0, f);
}

half4 main(float2 fc) {
    float2 p = (fc - uCenter) / uSq;
    float turn = atan(p.y, p.x) / 6.2831853 + uA.x + uB.x * p.y / uC.w;
    // Pass 1: each lobe's surface height here (px, relative to the orb's radius), the highest, and the nearest rim outside.
    float hmax = -1e5; float near = 1e5; float cover = 0.0;
    for (int i = 0; i < 7; i++) {
        float4 L = uLobe[i];
        float2 v = (p - L.xy) / L.z;
        float d2 = dot(v, v);
        float r = sqrt(d2);
        if (d2 < 1.0) { hmax = max(hmax, L.z * sqrt(1.0 - d2) + L.w * uC.w * 0.12); cover = max(cover, clamp((1.0 - r) * L.z / 1.2, 0.0, 1.0)); }
        near = min(near, max((r - 1.0) * L.z, 0.0));
    }
    float3 gc = pal(turn);
    float glow = exp(-near / uC.x) * uC.y * uB.y * (1.0 - cover);
    if (cover <= 0.0) {
        return uB.w > 0.5 ? half4(half3(gc * glow), half(glow * 0.4)) : half4(half3(gc * glow), half(glow));
    }
    // Pass 2: blend the lobes' normals by a smooth maximum of their heights: one fused surface, soft creases where lobes meet.
    float3 n = float3(0.0); float wsum = 0.0; float inner = 0.0; float sweight = 0.0; float3 ax = float3(0.0);
    for (int i = 0; i < 7; i++) {
        float4 L = uLobe[i]; float4 X = uAxis[i];
        float2 v = (p - L.xy) / L.z;
        float d2 = dot(v, v);
        if (d2 < 1.0) {
            float z = sqrt(1.0 - d2);
            float h = L.z * z + L.w * uC.w * 0.12;
            float k = exp((h - hmax) * 6.0 / uC.w) * X.w;
            n += float3(v.x, -v.y, z) * k; wsum += k; ax += X.xyz * k;
            // Each lobe's own rim, faint: the bubbles show through each other where they overlap.
            // Only lobes toward the viewer show their rim through the form, as folds; the rest stay inside the deep.
            float front = clamp(L.w * 0.5 + 0.5, 0.0, 1.0);
            float rr = 1.0 - z; inner += rr * rr * rr * X.w * front * front * clamp((1.0 - sqrt(d2)) * L.z / 1.2, 0.0, 1.0);
        }
    }
    n = normalize(n); ax = normalize(ax);
    float fres = pow(1.0 - n.z, 1.7);
    // Fine striations: contours of the fused surface along a tilted axis, faded to their average where closer than ~2 px.
    float lat = dot(n, ax);
    float spacing = 6.2831853 * uC.w * max(n.z, 0.05) / uA.z;
    float aa = clamp((spacing - 1.6) / 2.4, 0.0, 1.0);
    float s = 0.5 + 0.5 * cos(lat * uA.z + uA.y);
    s = mix(0.3, s * s * s, aa);
    // The rim leans a step further round the colour loop than the face: the gradient has depth as well as direction.
    float3 c = mix(pal(turn), pal(turn + 0.12), fres);
    float light = (fres * uA.w + s * (0.06 + 1.4 * fres) * uB.z + inner * 0.34 + 0.01) * cover * uB.y;
    float inside = cover * (0.55 + 0.45 * n.z);
    if (uB.w > 0.5) {
        // Hue-preserving tonemap: light scales the colour up to the palette's own full value (never past it toward white),
        // with only a touch of white where the rim is hottest.
        float t = 1.0 - exp(-light * 1.5);
        float3 col = c * t + float3(fres * fres * fres * 0.22 * cover * uB.y);
        float a = clamp(inside * uC.z, 0.0, 1.0);
        return half4(half3(uDeep * a * (1.0 - col) + col), half(a));
    }
    float la = clamp(light * 0.95, 0.0, 1.0);
    float fa = clamp(inside * uC.z, 0.0, 1.0) * (1.0 - la);
    float a = clamp(la + fa, 0.0, 1.0);
    return half4(half3(c * la + uDeep * fa), half(a));
}
"""
    }
}
