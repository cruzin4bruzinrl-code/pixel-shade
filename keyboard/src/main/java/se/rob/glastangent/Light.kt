package se.rob.glastangent

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * The light under the glass. One light field is shared by everything on the keyboard: the sheet shows it
 * directly, the keys block most of it, and every edge catches it, so light really seems to move beneath
 * the keys. Sources: Gemini's light from below, a point under each finger, and waves that sweep the board.
 *
 * Nothing here moves by itself: [step] says whether another frame is needed, and at rest it says no.
 */
internal class Light(private val d: Float) {
    private class Point(var x: Float, var y: Float, val r: Float, val power: Float, val t0: Long) { var up = 0L; var drop = false }
    private class Wave(val x: Float, val y: Float, val t0: Long, val power: Float)

    private val points = ArrayList<Point>()
    private val waves = ArrayList<Wave>()
    private var last = 0L

    /** 0..1: how strongly Gemini's light stays on from below. Only above zero while something is going on. */
    var target = 0f
    /** The light ripples while Gemini is working. */
    var working = false
    private var lit = 0f
    private var flow = 0f
    private var flareAt = 0L
    private var flareMs = 1
    private var flarePeak = 0f
    /** User setting: 0 = no light under the fingers, 1 = full. */
    var strength = 1f
    /** Follows the trackpad finger. */
    private var lampX = 0f; private var lampY = 0f; private var lampOn = 0f

    private fun now() = SystemClock.uptimeMillis()

    fun touch(id: Any, x: Float, y: Float, radius: Float = 62f * d, power: Float = 1f) {
        release(id)
        if (strength <= 0.01f) return
        if (points.size >= MAX - 3) { held.values.remove(points[0]); points.removeAt(0) }
        Point(x, y, radius, power, now()).also { points += it; held[id] = it }
    }
    private val held = HashMap<Any, Point>()
    fun release(id: Any) { held.remove(id)?.let { it.up = now() } }
    fun tap(x: Float, y: Float, radius: Float = 62f * d, power: Float = 1f) { val k = Any(); touch(k, x, y, radius, power); release(k) }
    fun releaseAll() { held.values.forEach { it.up = now() }; held.clear() }

    /** A short flash from below: something opened, arrived or finished. */
    fun flare(peak: Float = 1f, ms: Int = 1300) { flareAt = now(); flareMs = ms; flarePeak = peak }
    /** One ring of light that runs out over the whole board. */
    fun wave(x: Float, y: Float, power: Float = 1f) { if (waves.size > 2) waves.removeAt(0); waves += Wave(x, y, now(), power * (0.35f + 0.65f * strength)) }
    fun lamp(x: Float, y: Float, on: Float) { lampX = x; lampY = y; lampOn = on }

    fun reset() { points.clear(); held.clear(); waves.clear(); blooms.clear(); stopWork(); flareAt = 0L; lampOn = 0f; last = 0L }

    private val pts = FloatArray(MAX * 4)
    private val wvs = FloatArray(3 * 4)

    private fun smooth(x: Float): Float { val k = x.coerceIn(0f, 1f); return k * k * (3f - 2f * k) }

    /** Moves everything one frame on. True while something is still changing. */
    fun step(): Boolean {
        val t = now()
        val dt = (if (last == 0L) 16L else t - last).coerceIn(1L, 40L).toFloat(); last = t
        var busy = false
        // light from below: a quick rise, a slow fade
        val k = 1f - exp(-dt / (if (target > lit) 130f else 340f))
        lit += (target - lit) * k
        if (abs(target - lit) < 0.004f) lit = target else busy = true
        flow += ((if (working) 1f else 0f) - flow) * (1f - exp(-dt / 260f))
        if (working) busy = true else if (flow < 0.01f) flow = 0f else busy = true
        var fl = 0f
        if (flareAt != 0L) {
            val p = (t - flareAt).toFloat() / flareMs
            if (p >= 1f) flareAt = 0L else { busy = true; fl = flarePeak * (if (p < 0.16f) smooth(p / 0.16f) else (1f - smooth((p - 0.16f) / 0.84f))) }
        }
        level = maxOf(lit, fl)
        // points under the fingers
        pts.fill(0f)
        var i = 0
        val it = points.iterator()
        while (it.hasNext()) {
            val q = it.next()
            val inn = smooth((t - q.t0) / 70f)
            var a = inn; var r = q.r
            if (q.up != 0L) {
                val start = maxOf(q.up, q.t0 + 60)      // even the quickest tap gets to light up fully
                val o = ((t - start) / 460f).coerceIn(0f, 1f)
                a = inn * (1f - smooth(o)); r = q.r * (1f + 0.7f * o)
                if (o >= 1f) { it.remove(); continue }
                busy = true
            } else if (inn < 1f) busy = true
            pts[i++] = q.x; pts[i++] = q.y; pts[i++] = r; pts[i++] = a * q.power * strength
        }
        if (lampOn > 0.01f) { pts[i++] = lampX; pts[i++] = lampY; pts[i++] = 88f * d; pts[i++] = lampOn * 0.95f }
        wvs.fill(0f)
        var w = 0
        waves.removeAll { t - it.t0 > 900 }
        for (q in waves) {
            val p = (t - q.t0) / 900f; busy = true
            wvs[w++] = q.x; wvs[w++] = q.y; wvs[w++] = (1f - (1f - p) * (1f - p)) * 520f * d; wvs[w++] = q.power * (1f - smooth(p))
        }
        if (stepRaster(t)) busy = true
        return busy
    }
    val lively get() = blooms.isNotEmpty()
    var level = 0f; private set

    // ---- drawing ------------------------------------------------------------------------------
    private val sheet by lazy { make(SHEET) }
    private val rim by lazy { make(RIM) }
    private val sheetPaint = Paint()
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var rimOk = false

    private fun make(src: String) = Raster.make(src)

    private fun f(s: RuntimeShader, n: String, vararg v: Float) = s.setFloatUniform(n, v)
    private fun set(s: RuntimeShader, t: KbTheme, w: Float, h: Float, oy: Float) {
        f(s, "size", w, h)
        f(s, "oy", oy)
        f(s, "time", if (flow > 0f) (now() % 600000L) / 1000f else 0f)
        f(s, "lit", level)
        f(s, "flow", flow)
        s.setFloatUniform("pts", pts)
        s.setFloatUniform("wvs", wvs)
        f(s, "ww", 46f * d)
        fun c(n: String, v: Int) = f(s, n, Color.red(v) / 255f, Color.green(v) / 255f, Color.blue(v) / 255f)
        f(s, "day", t.day); c("hi", t.lightHi); c("mid", t.lightMid); c("low", t.lightLow)
    }

    /** The glass sheet with the light beneath it. */
    fun drawSheet(c: Canvas, t: KbTheme, w: Float, h: Float) {
        val s = sheet
        if (s != null) {
            set(s, t, w, h, 0f)
            fun col(n: String, v: Int) = f(s, n, Color.red(v) / 255f, Color.green(v) / 255f, Color.blue(v) / 255f)
            col("top", t.top); col("bot", t.bottom)
            sheetPaint.shader = s
        } else sheetPaint.shader = LinearGradient(0f, 0f, 0f, h, t.top, t.bottom, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, sheetPaint)
    }

    /** Prepares the edge light for this frame; [oy] is how far down the board is shifted in the sheet. */
    fun prepareRim(t: KbTheme, w: Float, h: Float, oy: Float) {
        val s = rim
        rimOk = s != null
        if (s != null) { set(s, t, w, h, oy); rimPaint.shader = s }
        else { rimPaint.shader = null; rimPaint.color = (if (t.day > 0.5f) Color.BLACK else Color.WHITE).alpha(24) }
    }

    /** A hairline around a glass shape: barely there in the dark, bright where the light touches it. */
    fun edge(c: Canvas, r: RectF, rad: Float, a: Float) {
        val sw = 1.1f * d
        rimPaint.strokeWidth = sw
        rimPaint.alpha = ((if (rimOk) 255 else 24) * a).toInt().coerceIn(0, 255)
        c.drawRoundRect(r.left + sw / 2, r.top + sw / 2, r.right - sw / 2, r.bottom - sw / 2, rad - sw / 2, rad - sw / 2, rimPaint)
    }
    fun edge(c: Canvas, p: Path, a: Float) {
        rimPaint.strokeWidth = 1.2f * d; rimPaint.alpha = ((if (rimOk) 255 else 24) * a).toInt().coerceIn(0, 255)
        c.drawPath(p, rimPaint)
    }

    // ---- the light raster (see Raster) -----------------------------------------------------------
    private class Bloom(val cx: Float, val cy: Float, val hw: Float, val hh: Float, val rad: Float, val power: Float, val inner: Float, val closing: Boolean, val t0: Long)
    private val blooms = ArrayList<Bloom>()
    /** Something opened (or closes): the dots around its edge light up. [r] in sheet pixels, [inner] = reach inward in dp. */
    fun bloom(r: RectF, rad: Float, power: Float = 1f, inner: Float = 16f, closing: Boolean = false) {
        if (!Raster.moves()) return
        if (blooms.size > 2) blooms.removeAt(0)
        blooms += Bloom(r.centerX() / d, r.centerY() / d, r.width() / 2 / d, r.height() / 2 / d, rad / d, power, inner, closing, now())
    }
    private var workAt = 0L
    private var workSeen = false
    private var calm = 1f
    private var lastWave = -1L
    private val card = FloatArray(4)
    /** Called every frame while Gemini works on the card [r]. When the calls stop, the wave under way still runs to its end. */
    fun work(r: RectF) {
        if (!Raster.moves()) return
        workSeen = true; lastWave = -1L
        if (workAt == 0L) workAt = now()
        card[0] = r.left / d; card[1] = r.top / d; card[2] = max(1f, r.width() / d); card[3] = max(1f, r.height() / d)
    }
    fun stopWork() { workAt = 0L; workSeen = false; lastWave = -1L }

    private val box = FloatArray(12)
    private val litE = FloatArray(12)
    private var front = 0f; private var energy = 0f
    private var dotsOn = false
    private fun stepRaster(t: Long): Boolean {
        blooms.removeAll { t - it.t0 >= (if (it.closing) Raster.CLOSE else Raster.OPEN) }
        litE.fill(0f)
        blooms.forEachIndexed { i, b ->
            val k = i * 4
            box[k] = b.cx; box[k + 1] = b.cy; box[k + 2] = b.hw; box[k + 3] = b.hh
            litE[k] = b.rad; litE[k + 1] = Raster.bloom(t - b.t0, b.closing) * b.power; litE[k + 2] = b.inner
        }
        energy = 0f
        if (workAt != 0L) {
            val n = (t - workAt) / Raster.CYCLE; val ms = (t - workAt) % Raster.CYCLE
            if (!workSeen && lastWave < 0) lastWave = n
            if (!workSeen && (n > lastWave || ms >= Raster.WAVE)) stopWork()
            else { front = Raster.front(ms, n % 2 == 1L); energy = Raster.energy(ms) * calm }
        }
        calm = if (workSeen || workAt == 0L) 1f else max(0.4f, calm - 0.05f)   // the answer is on its way in: leave room for its text
        workSeen = false
        dotsOn = blooms.isNotEmpty() || energy > 0f
        return blooms.isNotEmpty() || workAt != 0L
    }
    private val dotShader by lazy { make(Raster.GLASS) }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** [oy] as in [prepareRim]. Call before [dots]. */
    fun prepareDots(t: KbTheme, oy: Float) {
        if (!dotsOn) return
        val s = dotShader ?: run { dotsOn = false; return }
        f(s, "dens", d); f(s, "oy", oy); f(s, "time", (now() % 600000L) / 1000f)
        s.setFloatUniform("box", box); s.setFloatUniform("lit", litE); s.setFloatUniform("card", card)
        f(s, "wave", front, energy)
        f(s, "ca", Color.red(t.dotA) / 255f, Color.green(t.dotA) / 255f, Color.blue(t.dotA) / 255f)
        f(s, "cb", Color.red(t.dotB) / 255f, Color.green(t.dotB) / 255f, Color.blue(t.dotB) / 255f)
        dotPaint.shader = s
    }
    /** The raster on one glass shape: call after its fill and before its text, so dots never lie on letters. */
    fun dots(c: Canvas, r: RectF, rad: Float, a: Float = 1f) {
        if (!dotsOn || a <= 0.01f) return
        dotPaint.alpha = (255 * a).toInt().coerceIn(0, 255)
        c.drawRoundRect(r, rad, rad, dotPaint)
    }

    companion object {
        private const val MAX = 10
        @Volatile var error: Throwable? = null

        private const val FIELD = """
            uniform float2 size;
            uniform float oy;
            uniform float time;
            uniform float lit;
            uniform float flow;
            uniform float4 pts[10];
            uniform float4 wvs[3];
            uniform float ww;
            uniform float day;
            uniform half3 hi;
            uniform half3 mid;
            uniform half3 low;
            // rgb = the light's colour, a = how much light there is
            half4 light(float2 p) {
                half3 col = half3(0.0);
                float m = 0.0;
                if (lit > 0.002) {
                    float x = p.x / size.x;
                    float up = max(size.y - p.y, 0.0) / size.y;
                    float dome = 0.62 + 0.38 * sin(3.14159 * x) + 0.22 * (exp(-x * x * 60.0) + exp(-(1.0 - x) * (1.0 - x) * 60.0));
                    float wob = 1.0 + flow * (0.30 * sin(x * 5.2 + time * 1.9) + 0.20 * sin(x * 9.7 - time * 2.8));
                    float h = (0.10 + 0.20 * lit) * dome * wob;
                    float g = lit * exp(-up * up / (h * h * 2.2));
                    float core = lit * exp(-up / (h * 0.26));
                    col += half3(low * (g * 0.85) + mid * (g * g * 0.62) + hi * (core * 0.80));
                    m += g * 0.95 + core * 0.45;
                }
                for (int i = 0; i < 10; i++) {
                    float4 q = pts[i];
                    if (q.w > 0.002) {
                        float e = distance(p, q.xy) / q.z;
                        float g = q.w * exp(-e * e * 1.9);
                        col += half3(low * (g * 0.62) + mid * (g * g * 0.55) + hi * (g * g * g * g * 0.40));
                        m += g * 1.05;
                    }
                }
                for (int i = 0; i < 3; i++) {
                    float4 q = wvs[i];
                    if (q.w > 0.002) {
                        float e = (distance(p, q.xy) - q.z) / ww;
                        float g = q.w * exp(-e * e);
                        col += half3(low * (g * 0.45) + mid * (g * 0.35));
                        m += g * 0.6;
                    }
                }
                return half4(col, half(m));
            }
        """
        private const val SHEET = FIELD + """
            uniform half3 top;
            uniform half3 bot;
            half4 main(float2 p) {
                half3 base = mix(top, bot, half(clamp(p.y / size.y, 0.0, 1.0)));
                half4 q = light(p);
                half3 c = base + q.rgb;
                // too bright: keep the hue and let it glow toward white, instead of clipping to turquoise
                half m = max(c.r, max(c.g, c.b));
                if (m > 0.92) c = mix(c * (0.92 / m), half3(0.93, 0.97, 1.0), smoothstep(0.92, 2.6, m) * 0.75);
                if (day > 0.0) {   // light mode: the glass is already bright, so light is colour washing in
                    half a = clamp(q.a, 0.0, 1.0);
                    half3 k = mix(mid, hi, smoothstep(0.75, 1.5, q.a) * 0.75);
                    c = mix(c, mix(base, k, a), half(day));
                }
                float n = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
                c += half3(n / 255.0);
                return half4(clamp(c, 0.0, 1.0), 1.0);
            }
        """
        private const val RIM = FIELD + """
            half4 main(float2 p) {
                half4 l = light(float2(p.x, p.y + oy));
                half e = clamp(max(l.r, max(l.g, l.b)) * 1.15, 0.0, 1.0);
                half3 c = mix(half3(1.0), hi, e);
                half a = 0.085 + 0.80 * e;
                half4 dark = half4(c * a, a);
                if (day <= 0.0) return dark;
                // light mode: a faint grey hairline that turns into a white glass edge where the blue reaches it
                half w = clamp(l.a * 1.2, 0.0, 1.0);
                return mix(dark, half4(half3(0.95 * w), mix(0.075, 0.95, w)), half(day));
            }
        """
    }
}
