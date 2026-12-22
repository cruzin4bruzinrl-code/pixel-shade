package se.rob.glastangent

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader

/**
 * Geminiglas' light raster: a fixed halftone grid of small round dots. Nothing flies. A wave of light
 * passes (Gemini is working) or an edge lights up (something opened), and each dot grows, glows and goes
 * out where it stands. All distances in the shaders are in dp.
 */
internal object Raster {
    /** One wave crosses in [WAVE] ms, the next one starts [CYCLE] ms after it, the other way round. */
    const val WAVE = 1100L
    const val CYCLE = 2550L
    const val OPEN = 800
    const val CLOSE = 260

    /** False when the phone is set to remove animations: then things only fade. */
    fun moves() = ValueAnimator.areAnimatorsEnabled()

    fun smooth(x: Float): Float { val k = x.coerceIn(0f, 1f); return k * k * (3f - 2f * k) }

    /** Where the wave front is after [ms] in the current cycle: into the middle, or from the middle and out. */
    fun front(ms: Long, outward: Boolean): Float { val p = smooth(ms.toFloat() / WAVE); return if (outward) -0.25f + 1.75f * p else 1.5f - 1.75f * p }
    fun energy(ms: Long): Float { val p = ms.toFloat() / WAVE; return if (p >= 1f) 0f else smooth(p / 0.14f) * (1f - smooth((p - 0.82f) / 0.18f)) }
    /** The edge light when something opens: up in 90 ms, gone after 0.8 s. Closing is the same thing backwards, quicker. */
    fun bloom(ms: Long, closing: Boolean): Float =
        if (closing) { val p = ms.toFloat() / CLOSE; smooth(p / 0.7f) * (1f - smooth((p - 0.7f) / 0.3f)) * 0.9f }
        else 1.25f * smooth(ms / 90f) * (1f - smooth((ms - 90f) / (OPEN - 90f)))

    const val CORE = """
        float h21(float2 p) { p = fract(p * float2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
        float vn(float2 p) {
            float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
            return mix(mix(h21(i), h21(i + float2(1.0, 0.0)), f.x), mix(h21(i + float2(0.0, 1.0)), h21(i + float2(1.0)), f.x), f.y);
        }
        float sdR(float2 p, float2 c, float2 b, float r) { float2 q = abs(p - c) - b + r; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r; }
        float2 bend(float2 p) { return p + 9.0 * float2(vn(p / 85.0) - 0.5, vn(p / 85.0 + 31.0) - 0.5); }
        float2 cellC(float2 b, float s) { float2 q = float2(b.x + b.y, b.x - b.y) / s; q = (floor(q) + 0.5) * s; return float2(q.x + q.y, q.x - q.y) * 0.5; }
        float dotM(float d, float e) { float r = mix(0.3, 1.0, clamp(e, 0.0, 1.0)); return (1.0 - smoothstep(r - 0.45, r + 0.45, d)) * smoothstep(0.02, 0.45, e); }
        float field(float2 uv) { float2 n = uv * 2.0 - 1.0; return abs(n.y + 0.30 * n.x + 0.55 * (vn(uv * 2.3 + 7.0) - 0.5)); }
        float bell(float x, float w) { return exp(-x * x / (w * w)); }
    """

    /** On the keyboard's glass: up to three lit edges, and one working wave inside a card. */
    const val GLASS = CORE + """
        uniform float dens;
        uniform float oy;
        uniform float time;
        uniform float4 box[3];     // centre, half size
        uniform float4 lit[3];     // corner radius, energy, reach inward
        uniform float4 card;       // left, top, width, height
        uniform float2 wave;       // front, energy
        uniform half3 ca;
        uniform half3 cb;
        half4 main(float2 px) {
            float2 p = (px + float2(0.0, oy)) / dens;
            float2 b = bend(p); float2 cb0 = cellC(b, 9.3); float2 c0 = p + (cb0 - b);
            float dc = distance(b, cb0);
            float e = 0.0;
            for (int i = 0; i < 3; i++) {
                if (lit[i].y > 0.004) {
                    float d = sdR(c0, box[i].xy, box[i].zw, lit[i].x);
                    float k = d > 0.0 ? exp(-d / 38.0) : 0.75 * exp(d / lit[i].z);
                    e = max(e, lit[i].y * k * (0.55 + 0.9 * vn(c0 / 38.0 + time * 0.7)));
                }
            }
            float a = dotM(dc, e) * 0.8 * clamp(e * 1.5, 0.0, 1.0);
            float glow = 0.0;
            if (wave.y > 0.004) {
                float2 uv = (p - card.xy) / card.zw; float2 uvc = (c0 - card.xy) / card.zw;
                if (sdR(p, card.xy + card.zw * 0.5, card.zw * 0.5, 24.0) < 0.0) {
                    glow = bell(field(uv) - wave.x, 0.21) * wave.y * 0.20;
                    float w = bell(field(uvc) - wave.x, 0.36) * wave.y * (0.55 + 0.75 * vn(c0 / 46.0 + 3.0));
                    a = max(a, dotM(dc, w) * clamp(0.25 + w, 0.0, 0.92));
                }
            }
            half3 col = mix(ca, cb, half(vn(c0 / 60.0)));
            half al = half(a + glow * (1.0 - a));
            return half4(col * al, al);
        }
    """

    /** Over a picture: it dims and melts at the edge while the wave burns through its bright parts. */
    private const val IMAGE = CORE + """
        uniform shader img;
        uniform float dens;
        uniform float time;
        uniform float4 box;        // centre, half size
        uniform float rad;
        uniform float soft;        // 0 = sharp edge, 1 = melted 30 dp in
        uniform float dim;
        uniform float open;        // edge raster
        uniform float glow;        // Gemini's light from below and around
        uniform float2 wave;
        half4 main(float2 px) {
            float2 p = px / dens;
            float d = sdR(p, box.xy, box.zw, rad);
            float mask = (1.0 - smoothstep(-0.4, 0.4, d)) * mix(1.0, 1.0 - smoothstep(-30.0, 0.0, d), soft);
            float3 im = float3(img.eval(px).rgb) * dim;
            float2 b = bend(p); float2 cb0 = cellC(b, 9.3); float2 c0 = p + (cb0 - b);
            float dc = distance(b, cb0);
            float2 tl = box.xy - box.zw; float2 sz = box.zw * 2.0;
            if (wave.y > 0.004) {
                float L = dot(im, float3(0.299, 0.587, 0.114));
                float f = field((p - tl) / sz); float fc = field((c0 - tl) / sz);
                float3 w = float3(bell(f - wave.x, 0.225), bell(f - wave.x, 0.21), bell(f - wave.x, 0.195)) * wave.y;
                float3 k = w * smoothstep(0.10, 0.36, L);
                im = mix(im, float3(0.95, 0.935, 0.925), clamp(k * 1.35, 0.0, 1.0) * 0.95) + w * (0.035 + L * 0.22);
                float e = bell(fc - wave.x, 0.36) * wave.y * (0.55 + 0.75 * vn(c0 / 46.0 + 3.0));
                im = mix(im, float3(0.97, 0.955, 0.95), dotM(dc, e) * clamp(0.25 + e, 0.0, 0.92));
            }
            if (glow > 0.004) {
                float up = max(box.y + box.w - p.y, 0.0);
                float x = (p.x - box.x) / box.z;
                float g = glow * exp(-up / 24.0) * (1.0 - 0.45 * x * x);
                im = mix(im, float3(0.38, 0.67, 0.98), clamp(g * 0.75, 0.0, 1.0)) + float3(0.5, 0.75, 0.9) * glow * exp(-up / 3.0) * 0.5;
            }
            float3 col = clamp(im, 0.0, 1.0) * mask;
            float a = mask;
            if (glow > 0.004) { float o = glow * 0.55 * exp(-max(d, 0.0) / 14.0) * (1.0 - mask); col += float3(0.16, 0.47, 1.0) * o; a = max(a, o); }
            if (open > 0.004) {
                float dd = sdR(c0, box.xy, box.zw, rad);
                float e = open * (dd > 0.0 ? exp(-dd / 38.0) : 0.75 * exp(dd / 16.0)) * (0.55 + 0.9 * vn(c0 / 38.0 + time * 0.7));
                float m = dotM(dc, e) * 0.8 * clamp(e * 1.5, 0.0, 1.0);
                col = mix(col, mix(float3(0.62, 0.75, 1.0), float3(0.80, 0.78, 1.0), vn(c0 / 60.0)), m); a = max(a, m);
            }
            return half4(half3(min(col, float3(a))), half(a));
        }
    """

    private val image by lazy { make(IMAGE) }
    fun make(src: String): RuntimeShader? = try { RuntimeShader(src) } catch (e: Throwable) { Light.error = e; null }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private var bmp: Bitmap? = null
    private var bmpShader: BitmapShader? = null
    private val m = Matrix()

    /** Draws [b] in [r]. [w] and [h] are the whole view, so the light can spill outside the picture. */
    fun picture(c: Canvas, b: Bitmap, r: RectF, rad: Float, d: Float, w: Float, h: Float, time: Float,
                soft: Float, dim: Float, front: Float, energy: Float, open: Float, glow: Float) {
        val s = image
        if (s == null) {
            clip.rewind(); clip.addRoundRect(r, rad, rad, Path.Direction.CW)
            c.save(); c.clipPath(clip); c.drawBitmap(b, null, r, null); c.restore()
            return
        }
        if (bmp !== b) { bmp = b; bmpShader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR } }
        m.setScale(r.width() / b.width, r.height() / b.height); m.postTranslate(r.left, r.top)
        bmpShader!!.setLocalMatrix(m)
        s.setInputShader("img", bmpShader!!)
        s.setFloatUniform("dens", d); s.setFloatUniform("time", time)
        s.setFloatUniform("box", r.centerX() / d, r.centerY() / d, r.width() / 2 / d, r.height() / 2 / d)
        s.setFloatUniform("rad", rad / d); s.setFloatUniform("soft", soft); s.setFloatUniform("dim", dim)
        s.setFloatUniform("open", open); s.setFloatUniform("glow", glow); s.setFloatUniform("wave", front, energy)
        paint.shader = s
        c.drawRect(0f, 0f, w, h, paint)
    }
    /** Lets go of the screenshot when its view closes. */
    fun forget() { bmp = null; bmpShader = null; paint.shader = null }
}
