package app.passbook.ui.orb

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Debug builds only flip these (from the orb gallery): draw with the Canvas fallback even where the shader is available, and try
 * another size for the bar's orb (dp; 0 keeps the app's own).
 */
internal object OrbDebug { @Volatile var forceCanvas = false; @Volatile var barSizeDp = 0f }

/**
 * Compiled orb shaders, kept for the life of the process. Compiling the AGSL takes ~2.5 ms on the main thread; without this, the bar
 * orb paid it every time it came back on screen (returning to a tab), in the middle of the pages' cross-fade, which costs a frame
 * at 120 Hz. Main thread only (orbs are drawn there).
 */
@RequiresApi(33)
internal object OrbShaders {
    private val free = ArrayList<android.graphics.RuntimeShader>(2)
    fun take(): android.graphics.RuntimeShader = if (free.isEmpty()) android.graphics.RuntimeShader(OrbEngine.AGSL) else free.removeAt(free.size - 1)
    fun give(s: android.graphics.RuntimeShader) { if (free.size < 4) free += s }
}

/**
 * Draws the orb that an [OrbFrame] describes: a soft lobed form of fused translucent bubbles, lit from the upper left, with a
 * bright fresnel rim, glowing folds where lobes meet, fine striations that follow the surface, and colour sweeping round it. On
 * Android 13+ an AGSL shader shades it per pixel; below, a Canvas version draws each lobe as a prebuilt rim light with a few
 * curved contour slices. All buffers, paints and shaders are made once (shaders again only when the palette changes).
 */
internal class OrbEngine {
    val frame = OrbFrame()
    private var lastNanos = 0L

    private val rgb = FloatArray(OrbPalette.STOPS * 3)   // the current stops as sRGB 0..1, drained by SAT
    private val deepRgb = FloatArray(3)
    private val lut = IntArray(LUT)                       // the loop of colours, for the Canvas path
    private var deepArgb = 0
    private val scratch = FloatArray(3)

    // Shader path (API 33+), built once on first use.
    private var shader: Any? = null
    private val shaderPaint = Paint()
    private val lobeU = FloatArray(OrbGeometry.LOBES * 4)

    // Canvas path.
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()
    private val order = IntArray(OrbGeometry.LOBES)
    /** One fresnel-profile radial light per palette stop, plus the muted ink: made when the palette changes, never per frame. */
    private val rims = arrayOfNulls<android.graphics.Shader>(OrbPalette.STOPS + 1)
    private var rimsFor: OrbPalette? = null

    /** Gives the compiled shader back for the next orb to use: called when this orb leaves the screen. */
    fun release() {
        val s = shader ?: return
        shader = null; shaderPaint.shader = null
        if (Build.VERSION.SDK_INT >= 33) OrbShaders.give(s as android.graphics.RuntimeShader)
    }

    /** Forget the last frame time, so the first frame after a pause advances by nothing rather than by the pause. */
    fun resetClock() { lastNanos = 0L }

    /**
     * Advances to [nanos] (the display's frame time; ignored when [still]) and draws into [canvas], a [w]×[h] px area. The gap
     * between frames is capped at 100 ms, so coming back from a stall carries on rather than leaping.
     */
    fun render(canvas: Canvas, w: Float, h: Float, p: OrbPalette, requested: OrbMood, intensity: Float, speed: Float, level: () -> Float, nanos: Long, still: Boolean) {
        val dtMs = if (still || lastNanos == 0L || nanos <= lastNanos) 0.0 else min((nanos - lastNanos) / 1e6, 100.0)
        if (!still) lastNanos = nanos
        val f = frame
        f.advance(dtMs, requested, p, intensity, speed, level, still)
        val canvasPath = Build.VERSION.SDK_INT < 33 || OrbDebug.forceCanvas
        colours(canvasPath)
        val radius = min(w, h) * RADIUS
        if (!canvasPath) drawShader(canvas, w, h, radius, p.dark) else drawCanvas(canvas, w / 2f, h / 2f, radius, p)
    }

    /** The current stops as sRGB floats (and, for the Canvas path, the loop of colours), drained toward the muted ink by (1 − SAT). */
    private fun colours(canvasPath: Boolean) {
        val pal = frame.pal; val sat = frame.sat; val m = OrbFrame.MUTED; val d = OrbFrame.DEEP
        for (i in 0 until OrbPalette.STOPS) {
            var L = pal[i * 3]; var A = pal[i * 3 + 1]; var B = pal[i * 3 + 2]
            if (sat < 0.999f) { L = pal[m] + (L - pal[m]) * sat; A = pal[m + 1] + (A - pal[m + 1]) * sat; B = pal[m + 2] + (B - pal[m + 2]) * sat }
            OkLab.linear(L, A, B, scratch)
            for (k in 0..2) rgb[i * 3 + k] = OkLab.toGamma(scratch[k].coerceIn(0f, 1f))
        }
        OkLab.linear(pal[d], pal[d + 1] * sat, pal[d + 2] * sat, scratch)
        for (k in 0..2) deepRgb[k] = OkLab.toGamma(scratch[k].coerceIn(0f, 1f))
        deepArgb = OkLab.toArgb(pal[d], pal[d + 1] * sat, pal[d + 2] * sat, scratch)
        if (canvasPath) {
            val n = OrbPalette.STOPS
            for (i in 0 until LUT) {
                val t = i * n / LUT.toFloat(); val a = t.toInt() % n; val b = (a + 1) % n
                var g = t - t.toInt(); g = g * g * (3 - 2 * g)
                var L = pal[a * 3] + (pal[b * 3] - pal[a * 3]) * g
                var A = pal[a * 3 + 1] + (pal[b * 3 + 1] - pal[a * 3 + 1]) * g
                var B = pal[a * 3 + 2] + (pal[b * 3 + 2] - pal[a * 3 + 2]) * g
                if (sat < 0.999f) { L = pal[m] + (L - pal[m]) * sat; A = pal[m + 1] + (A - pal[m + 1]) * sat; B = pal[m + 2] + (B - pal[m + 2]) * sat }
                lut[i] = OkLab.toArgb(L, A, B, scratch)
            }
        }
    }

    @RequiresApi(33)
    private fun drawShader(canvas: Canvas, w: Float, h: Float, radius: Float, dark: Boolean) {
        val f = frame; val l = f.lobes; val v = f.value
        val sh = (shader as? android.graphics.RuntimeShader) ?: OrbShaders.take().also { shader = it; shaderPaint.shader = it }
        var reach = 0f
        for (i in 0 until OrbGeometry.LOBES) {
            val o = i * OrbGeometry.STRIDE
            lobeU[i * 4] = l[o] * radius; lobeU[i * 4 + 1] = -l[o + 1] * radius; lobeU[i * 4 + 2] = l[o + 2] * radius; lobeU[i * 4 + 3] = l[o + 3] * 0.5f + 0.5f
            reach = maxOf(reach, sqrt(lobeU[i * 4] * lobeU[i * 4] + lobeU[i * 4 + 1] * lobeU[i * 4 + 1]) + lobeU[i * 4 + 2])
        }
        val glowPx = min(w, h) * 0.03f
        sh.setFloatUniform("uCenter", w / 2f, h / 2f)
        sh.setFloatUniform("uSq", f.sx, f.sy)
        sh.setFloatUniform("uLobe", lobeU)
        // The striation axis: the core's, which turns with the form.
        sh.setFloatUniform("uAx", l[4], l[5], l[6])
        sh.setFloatUniform("uPal0", rgb[0], rgb[1], rgb[2])
        sh.setFloatUniform("uPal1", rgb[3], rgb[4], rgb[5])
        sh.setFloatUniform("uPal2", rgb[6], rgb[7], rgb[8])
        sh.setFloatUniform("uPal3", rgb[9], rgb[10], rgb[11])
        sh.setFloatUniform("uPal4", rgb[12], rgb[13], rgb[14])
        sh.setFloatUniform("uPal5", rgb[15], rgb[16], rgb[17])
        sh.setFloatUniform("uDeep", deepRgb[0], deepRgb[1], deepRgb[2])
        sh.setFloatUniform("uA", f.colourTurn, f.stripePhase, f.stripeFreq, if (dark) 3.0f else 1.7f)
        sh.setFloatUniform("uB", v[OrbMotion.DIR] * 0.35f, f.bright, 0.55f * v[OrbMotion.MESH], if (dark) 1f else 0f)
        sh.setFloatUniform("uC", glowPx, if (dark) 0.45f else 0.25f, if (dark) 0.8f else 0.55f, radius)
        // Everything the shader can light lies within the furthest lobe's rim plus a few glow lengths: drawn no wider than that.
        val e = reach * maxOf(f.sx, f.sy) + glowPx * 5f
        canvas.drawRect(w / 2f - e, h / 2f - e, w / 2f + e, h / 2f + e, shaderPaint)
    }

    private fun drawCanvas(canvas: Canvas, cx: Float, cy: Float, radius: Float, p: OrbPalette) {
        val f = frame; val l = f.lobes; val dark = p.dark
        if (rimsFor !== p) {
            rimsFor = p
            for (i in 0 until OrbPalette.STOPS) rims[i] = rim(p.argb(i))
            rims[OrbPalette.STOPS] = rim(OkLab.toArgb(p.muted[0], p.muted[1], p.muted[2], scratch))
            rimPaint.blendMode = if (dark) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER
        }
        // Back lobes first, so nearer rims sit over farther ones.
        for (i in 0 until OrbGeometry.LOBES) order[i] = i
        for (i in 1 until OrbGeometry.LOBES) { var j = i; while (j > 0 && l[order[j - 1] * OrbGeometry.STRIDE + 3] > l[order[j] * OrbGeometry.STRIDE + 3]) { val t = order[j]; order[j] = order[j - 1]; order[j - 1] = t; j-- } }
        val sat = f.sat; val bright = f.bright
        canvas.save(); canvas.translate(cx, cy); canvas.scale(f.sx, f.sy)
        val px = 1f / ((f.sx + f.sy) / 2f)
        for (n in 0 until OrbGeometry.LOBES) {
            val o = order[n] * OrbGeometry.STRIDE
            fill.color = withAlpha(deepArgb, (if (dark) 0.42f else 0.22f) * l[o + 7])
            canvas.drawCircle(l[o] * radius, -l[o + 1] * radius, l[o + 2] * radius, fill)
        }
        // Contour slices: each lobe cut by planes across the turning axis, seen as ellipses (a circle of the slice, foreshortened
        // by how far the axis leans toward the viewer), so the lines curve round the lobe as the shader's do.
        val ax = l[4]; val ay = l[5]; val az = l[6]
        val axy = sqrt(ax * ax + ay * ay).coerceAtLeast(1e-3f)
        val angle = Math.toDegrees(atan2(-ay, ax).toDouble()).toFloat()
        for (n in 0 until OrbGeometry.LOBES) {
            val i = order[n]; val o = i * OrbGeometry.STRIDE
            val x = l[o] * radius; val y = -l[o + 1] * radius; val r = l[o + 2] * radius
            val front = 0.5f + 0.5f * l[o + 3]
            val wgt = l[o + 7] * (0.55f + 0.45f * front) * bright
            var turn = (atan2(-y, x) / TAU.toFloat()) + f.colourTurn + i * 0.022f
            turn = ((turn % 1f) + 1f) % 1f
            val t = turn * OrbPalette.STOPS; val a = t.toInt() % OrbPalette.STOPS; val b = (a + 1) % OrbPalette.STOPS
            var g = t - t.toInt(); g = g * g * (3 - 2 * g)
            val k = if (dark) 0.75f else 0.85f
            rimPass(canvas, rims[a], wgt * k * sat * (1f - g), x, y, r)
            rimPass(canvas, rims[b], wgt * k * sat * g, x, y, r)
            rimPass(canvas, rims[OrbPalette.STOPS], wgt * k * (1f - sat), x, y, r)
            ring.strokeWidth = 0.7f * px
            ring.color = withAlpha(lut[(turn * (LUT - 1)).toInt()], 0.22f * wgt * (if (dark) 1f else 1.2f))
            canvas.save(); canvas.translate(x, y); canvas.rotate(angle)
            for (q in SLICES) {
                val rr = r * sqrt(1f - q * q)
                val off = q * r * axy
                oval.set(off - rr * abs(az), -rr, off + rr * abs(az), rr)
                canvas.drawOval(oval, ring)
            }
            canvas.restore()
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

    companion object {
        private const val LUT = 128
        /** The core's radius as a fraction of the orb's size: the lobes reach about 0.97 of it, so the visible blob is the size. */
        private const val RADIUS = 0.5f
        private val SLICES = floatArrayOf(-0.55f, -0.2f, 0.15f, 0.5f)

        /**
         * One fused surface from a core and six lobes (each a sphere, heights blended by a smooth maximum), shaded per pixel:
         * - normal: the lobes' normals weighted by that smooth maximum, so lobes merge with soft creases;
         * - light: a soft key from the upper left, a slight specular sheen, fresnel from N·V for the rim;
         * - folds: where the two highest lobes are nearly level (a crease), a thin glow, as in the reference;
         * - striations: the 3D surface point sliced by planes across an axis that turns with the form, so the lines curve round
         *   each lobe and close up toward the silhouette; faded to their average wherever closer than ~4 px (their spacing is
         *   known analytically from the surface slope, so no derivatives are needed) so they never alias or crawl;
         * - colour: a loop of six stops by angle round the form; the rim leans a step further round than the face.
         * Outside every lobe a short glow falls off from the nearest rim. Pixels beyond the form's reach return at once.
         */
        const val AGSL = """
uniform float2 uCenter; uniform float2 uSq;
uniform float4 uLobe[7];
uniform float3 uAx;
uniform float3 uPal0; uniform float3 uPal1; uniform float3 uPal2; uniform float3 uPal3; uniform float3 uPal4; uniform float3 uPal5;
uniform float3 uDeep;
uniform float4 uA; uniform float4 uB; uniform float4 uC;

float3 pal(float t) {
    t = fract(t) * 6.0;
    float f = fract(t); f = f * f * (3.0 - 2.0 * f);
    if (t < 1.0) return mix(uPal0, uPal1, f);
    if (t < 2.0) return mix(uPal1, uPal2, f);
    if (t < 3.0) return mix(uPal2, uPal3, f);
    if (t < 4.0) return mix(uPal3, uPal4, f);
    if (t < 5.0) return mix(uPal4, uPal5, f);
    return mix(uPal5, uPal0, f);
}

half4 main(float2 fc) {
    float2 p = (fc - uCenter) / uSq;
    float R = uC.w;
    // Pass 1: the two highest lobe surfaces here, coverage, and the nearest rim outside.
    float hmax = -1e5; float h2 = -1e5; float near = 1e5; float cover = 0.0;
    for (int i = 0; i < 7; i++) {
        float4 L = uLobe[i];
        float2 v = (p - L.xy) / L.z;
        float d2 = dot(v, v);
        float r = sqrt(d2);
        if (d2 < 1.0) {
            float h = L.z * sqrt(1.0 - d2) + (L.w - 0.5) * R * 0.24;
            if (h > hmax) { h2 = hmax; hmax = h; } else { h2 = max(h2, h); }
            cover = max(cover, clamp((1.0 - r) * L.z / 1.2, 0.0, 1.0));
        }
        near = min(near, max((r - 1.0) * L.z, 0.0));
    }
    float turn = atan(p.y, p.x) / 6.2831853 + uA.x + uB.x * p.y / R;
    if (cover <= 0.0 && near > uC.x * 5.0) return half4(0.0);
    // The glow, faded out across the rim's last pixel so the edge has no seam between glow and surface.
    float g = exp(-near / uC.x) * uC.y * uB.y * (1.0 - cover);
    float3 gc = pal(turn);
    if (cover <= 0.0) return uB.w > 0.5 ? half4(half3(gc * g), half(g * 0.4)) : half4(half3(gc * g), half(g));
    // Pass 2: the fused surface's normal.
    float3 n = float3(0.0); float inner = 0.0;
    for (int i = 0; i < 7; i++) {
        float4 L = uLobe[i];
        float2 v = (p - L.xy) / L.z;
        float d2 = dot(v, v);
        if (d2 < 1.0) {
            float z = sqrt(1.0 - d2);
            float h = L.z * z + (L.w - 0.5) * R * 0.24;
            float k = exp((h - hmax) * 6.0 / R);
            n += float3(v.x, -v.y, z) * k;
            // Lobes toward the viewer let their own rim show through the form, faintly.
            float rr = 1.0 - z;
            inner += rr * rr * rr * L.w * L.w * k * clamp((1.0 - sqrt(d2)) * L.z / 1.2, 0.0, 1.0);
        }
    }
    n = normalize(n);
    float nz = max(n.z, 0.06);
    float fres = pow(1.0 - n.z, 1.45);
    // Light: a soft key from the upper left and a little in front; a slight sheen.
    float3 key = float3(-0.5, 0.62, 0.6);
    float dif = clamp(dot(n, key), 0.0, 1.0);
    float spec = pow(clamp(dot(n, float3(-0.29, 0.36, 0.89)), 0.0, 1.0), 36.0);
    // Folds: where the two highest surfaces are nearly level.
    float fold = h2 > -1e4 ? exp(-(hmax - h2) / (0.012 * R)) : 0.0;
    // Striations: slices of the surface point q across the turning axis; spacing from the surface slope.
    float3 q = float3(p.x / R, -p.y / R, hmax / R);
    float2 slope = uAx.xy - uAx.z * n.xy / nz;
    float spacing = 6.2831853 * R / (uA.z * max(length(slope), 1e-3));
    float aa = clamp((spacing - 4.0) / 4.0, 0.0, 1.0);
    float s = 0.5 + 0.5 * cos(dot(q, uAx) * uA.z + uA.y);
    s = mix(0.3125, s * s * s, aa);
    float3 c = mix(pal(turn), pal(turn + 0.12), fres);
    float light = (fres * uA.w + s * (0.05 + 1.2 * fres) * uB.z + fold * 0.4 + inner * 0.25 + 0.02) * cover * uB.y;
    float inside = cover * (0.55 + 0.45 * n.z);
    // The interior catches the key light: lighter on the lit side, deepest toward the folds and away from the light.
    float3 body = uDeep * (0.6 + 0.7 * dif) * (1.0 - 0.35 * fold);
    if (uB.w > 0.5) {
        float t = 1.0 - exp(-light * 1.5);
        float3 col = c * t + float3((fres * fres * fres * 0.12 + spec * 0.1) * cover * uB.y);
        float a = clamp(inside * uC.z, 0.0, 1.0);
        return half4(half3(body * a * (1.0 - col) + col + gc * g), half(clamp(a + g * 0.4, 0.0, 1.0)));
    }
    float la = clamp(light * 0.95, 0.0, 1.0);
    float fa = clamp(inside * uC.z, 0.0, 1.0) * (1.0 - la);
    float ga = g * (1.0 - la - fa);
    float a = clamp(la + fa + ga, 0.0, 1.0);
    return half4(half3(c * la + (body + spec * 0.25) * fa + gc * ga), half(a));
}
"""
    }
}
