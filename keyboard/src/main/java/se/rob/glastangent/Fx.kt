package se.rob.glastangent

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader

/**
 * GPU (AGSL) effects: a living Gemini-coloured edge glow that breathes and flows, and a soft
 * light wash that drifts over the screen while something is being read. Drawn per frame.
 */
object Fx {
    private const val PAL = """
        half3 pal(float t) {
            t = fract(t);
            half3 a = half3(0.26, 0.52, 0.96);
            half3 b = half3(0.61, 0.45, 0.86);
            half3 c = half3(0.88, 0.42, 0.52);
            half3 d = half3(0.98, 0.70, 0.30);
            if (t < 0.25) return mix(a, b, smoothstep(0.0, 1.0, t * 4.0));
            if (t < 0.5) return mix(b, c, smoothstep(0.0, 1.0, (t - 0.25) * 4.0));
            if (t < 0.75) return mix(c, d, smoothstep(0.0, 1.0, (t - 0.5) * 4.0));
            return mix(d, a, smoothstep(0.0, 1.0, (t - 0.75) * 4.0));
        }
    """

    private const val GLOW = """
        uniform float2 size;
        uniform float time;
        uniform float strength;
        uniform float radius;
        uniform float width;
        $PAL
        half4 main(float2 p) {
            float2 c = size * 0.5;
            float2 q = abs(p - c) - (c - float2(radius));
            float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
            float inside = max(-dist, 0.0);
            float ang = atan(p.y - c.y, p.x - c.x) / 6.2831853 + 0.5;
            float wob = sin(ang * 17.0 + time * 2.3) * 0.5 + sin(ang * 6.0 - time * 1.4) * 0.5;
            float breathe = 0.82 + 0.18 * sin(time * 1.6);
            float w = width * breathe * (1.0 + 0.4 * wob);
            float bloom = exp(-inside / w);
            float core = exp(-inside / (width * 0.16));
            half3 col = pal(ang + time * 0.07 + 0.04 * wob);
            col = mix(col, half3(1.0), core * 0.35);
            float outside = dist > 0.0 ? exp(-dist / (width * 0.35)) : 1.0;   // fade softly outside the shape
            float a = clamp((bloom * 0.6 + core * 0.7) * strength * outside, 0.0, 1.0);
            return half4(col * a, a);
        }
    """

    private const val WASH = """
        uniform float2 size;
        uniform float time;
        uniform float strength;
        $PAL
        half4 main(float2 p) {
            float2 uv = p / size;
            float phase = fract(time * 0.38);
            float band = uv.y * 1.2 + (uv.x - 0.5) * 0.25 - (phase * 1.7 - 0.25);
            float w = exp(-band * band * 18.0);
            float flow = sin(uv.x * 5.0 + time * 1.3) * 0.5 + sin(uv.y * 3.0 - time * 0.9) * 0.5;
            half3 col = pal(uv.x * 0.7 + flow * 0.12 + time * 0.05);
            float a = w * 0.26 * strength;
            return half4(col * a, a);
        }
    """

    private val glow by lazy { try { RuntimeShader(GLOW) } catch (e: Throwable) { GlassFx.error = e; null } }
    private val wash by lazy { try { RuntimeShader(WASH) } catch (e: Throwable) { GlassFx.error = e; null } }
    private val paint = Paint()

    fun glow(c: Canvas, r: RectF, timeS: Float, strength: Float, radiusPx: Float, widthPx: Float) {
        if (strength <= 0.005f) return
        val s = glow ?: return
        s.setFloatUniform("size", r.width(), r.height())
        s.setFloatUniform("time", timeS)
        s.setFloatUniform("strength", strength)
        s.setFloatUniform("radius", radiusPx)
        s.setFloatUniform("width", widthPx)
        paint.shader = s
        c.save(); c.translate(r.left, r.top)
        c.drawRect(0f, 0f, r.width(), r.height(), paint)
        c.restore()
    }

    fun wash(c: Canvas, r: RectF, timeS: Float, strength: Float) {
        if (strength <= 0.005f) return
        val s = wash ?: return
        s.setFloatUniform("size", r.width(), r.height())
        s.setFloatUniform("time", timeS)
        s.setFloatUniform("strength", strength)
        paint.shader = s
        c.save(); c.translate(r.left, r.top)
        c.drawRect(0f, 0f, r.width(), r.height(), paint)
        c.restore()
    }
}

/**
 * Real glass for the keyboard: a soft aurora in the wallpaper's colours as the keyboard's own
 * backdrop, and keys that act as lenses over it (refraction, chromatic edges, specular rim, inner
 * shadow) for liquid glass, or a milky frost for frosted glass.
 */
object GlassFx {
    private const val BG = """
        uniform float2 size;
        uniform float time;
        uniform half3 c1;
        uniform half3 c2;
        uniform half3 c3;
        uniform half3 base;
        half3 bgAt(float2 p) {
            float k = size.y;
            float2 uv = p / k;
            float ar = size.x / k;
            float2 a = float2(0.22 * ar + 0.06 * sin(time * 0.31), 0.25 + 0.05 * cos(time * 0.23));
            float2 b = float2(0.80 * ar + 0.05 * cos(time * 0.27), 0.65 + 0.06 * sin(time * 0.19));
            float2 c = float2(0.50 * ar + 0.08 * sin(time * 0.17), 1.05);
            half3 col = base;
            col = mix(col, c1, smoothstep(0.85, 0.0, length(uv - a)) * 0.9);
            col = mix(col, c2, smoothstep(0.80, 0.0, length(uv - b)) * 0.85);
            col = mix(col, c3, smoothstep(0.90, 0.0, length(uv - c)) * 0.7);
            return col;
        }
    """

    private const val AURORA = BG + """
        uniform float alpha;
        half4 main(float2 p) { half3 c = bgAt(p); return half4(c * alpha, alpha); }
    """

    private const val LIQUID = BG + """
        uniform shader backdrop;
        uniform float useBd;
        half3 behind(float2 q) { return useBd > 0.5 ? backdrop.eval(q).rgb : bgAt(q); }
        uniform float4 rect;
        uniform float rad;
        uniform float press;
        uniform float dark;
        uniform float alpha;
        half4 main(float2 p) {
            float2 c = (rect.xy + rect.zw) * 0.5;
            float2 hs = (rect.zw - rect.xy) * 0.5;
            float2 q = abs(p - c) - (hs - rad);
            float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;
            float aa = clamp(0.5 - d, 0.0, 1.0);
            if (aa <= 0.0) return half4(0.0);
            float inner = clamp(-d / (min(hs.x, hs.y) * 0.85), 0.0, 1.0);
            float2 nn = (p - c) / max(hs, float2(1.0));
            float bend = pow(1.0 - inner, 2.2);
            // lens: magnify the middle, bend the backdrop hard at the rim (more when pressed)
            float mag = 0.86 - 0.08 * press;
            float2 src = c + (p - c) * mag - nn * bend * (10.0 + 10.0 * press);
            float2 dd = (p - c) * 0.012 * (0.5 + bend);
            half3 col;
            col.r = behind(src + dd).r;
            col.g = behind(src).g;
            col.b = behind(src - dd).b;
            // glass body tint
            // glass body: a lighter, slightly brighter lens than the sheet around it, so every key reads as an object
            col = mix(col, half3(1.0), (dark > 0.5 ? 0.11 : 0.30) + 0.08 * press);
            col = mix(half3(dot(col, half3(0.299, 0.587, 0.114))), col, 1.15);
            // light from the top left: specular sweep on the rim + soft sheen on top
            float2 nd = normalize(nn + float2(0.0001));
            float spec = pow(clamp(dot(nd, normalize(float2(-0.55, -0.85))), 0.0, 1.0), 4.0) * bend;
            float back = pow(clamp(dot(nd, normalize(float2(0.6, 0.8))), 0.0, 1.0), 6.0) * bend;
            float rim = (1.0 - smoothstep(0.6, 2.2, -d));
            // a hairline of light that wraps the key, brightest at the top
            float edge = (1.0 - smoothstep(0.0, 1.4, -d)) * (0.55 + 0.45 * clamp(-nn.y, 0.0, 1.0));
            col += half3(edge * 0.35);
            float sheen = smoothstep(0.0, 1.0, 1.0 - (p.y - rect.y) / (hs.y * 1.1)) * 0.10;
            col += half3(spec * 0.32 + back * 0.12 + rim * 0.22 + sheen * 0.5);
            // a whisper of inner shadow along the bottom edge for thickness
            col -= half3(clamp(nn.y, 0.0, 1.0) * bend * 0.05);
            // real glass: clear in the middle so what is behind shows through, denser at the rim
            float body = (useBd > 0.5 ? 1.0 : mix(0.06, 0.55, bend)) + spec * 0.3 + rim * 0.45;
            float a = aa * alpha * clamp(body, 0.0, 1.0);
            return half4(clamp(col, 0.0, 1.0) * a, a);
        }
    """

    @Volatile var error: Throwable? = null
    private fun make(src: String): RuntimeShader? = try { RuntimeShader(src) } catch (e: Throwable) { error = e; null }
    private val aurora by lazy { make(AURORA) }
    private val liquid by lazy { make(LIQUID) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun setBg(s: RuntimeShader, w: Float, h: Float, time: Float, cols: IntArray) {
        s.setFloatUniform("size", w, h)
        s.setFloatUniform("time", time)
        fun c(n: String, v: Int) = s.setFloatUniform(n, android.graphics.Color.red(v) / 255f, android.graphics.Color.green(v) / 255f, android.graphics.Color.blue(v) / 255f)
        c("c1", cols[0]); c("c2", cols[1]); c("c3", cols[2]); c("base", cols[3])
    }

    fun drawAurora(c: Canvas, w: Float, h: Float, time: Float, cols: IntArray, alpha: Float): Boolean {
        val s = aurora ?: return false
        setBg(s, w, h, time, cols); s.setFloatUniform("alpha", alpha)
        paint.shader = s
        c.drawRect(0f, 0f, w, h, paint)
        return true
    }

    private val none by lazy { android.graphics.BitmapShader(android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888),
        android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }
    /** The real screen behind the keyboard, mapped into the keyboard's coordinates (or null). */
    @Volatile var backdrop: android.graphics.Shader? = null

    fun drawLiquidKey(c: Canvas, r: RectF, rad: Float, press: Float, dark: Boolean, w: Float, h: Float, time: Float, cols: IntArray, alpha: Float): Boolean {
        val s = liquid ?: return false
        setBg(s, w, h, time, cols)
        val bd = backdrop
        s.setInputShader("backdrop", bd ?: none)
        s.setFloatUniform("useBd", if (bd != null) 1f else 0f)
        s.setFloatUniform("rect", r.left, r.top, r.right, r.bottom)
        s.setFloatUniform("rad", rad)
        s.setFloatUniform("press", press)
        s.setFloatUniform("dark", if (dark) 1f else 0f)
        s.setFloatUniform("alpha", alpha)
        paint.shader = s
        c.drawRect(r.left - 1f, r.top - 1f, r.right + 1f, r.bottom + 1f, paint)
        return true
    }
}
