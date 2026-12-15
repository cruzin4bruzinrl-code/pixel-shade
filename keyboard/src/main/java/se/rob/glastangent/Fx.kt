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
            half3 b = half3(0.54, 0.71, 0.97);
            half3 c = half3(0.61, 0.45, 0.80);
            if (t < 0.34) return mix(a, b, smoothstep(0.0, 1.0, t * 2.94));
            if (t < 0.67) return mix(b, c, smoothstep(0.0, 1.0, (t - 0.34) * 3.03));
            return mix(c, a, smoothstep(0.0, 1.0, (t - 0.67) * 3.03));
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

    private val glow by lazy { try { RuntimeShader(GLOW) } catch (e: Throwable) { Light.error = e; null } }
    private val wash by lazy { try { RuntimeShader(WASH) } catch (e: Throwable) { Light.error = e; null } }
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
