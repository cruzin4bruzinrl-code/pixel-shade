package se.rob.glastangent

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import com.google.android.material.color.utilities.Hct

fun Int.alpha(a: Int): Int = (this and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

/**
 * Geminiglas: the keyboard's one and only look, dark or light with the phone like the Gemini app itself.
 * Dark: near-black glass, white icons, light that glows. Light: near-white glass, black icons, sky blue
 * that washes in from below. Either way the light only shows when something happens.
 */
class KbTheme(
    val bg: Int, val top: Int, val bottom: Int,     // the sheet, from top to bottom
    val key: Int, val mod: Int, val field: Int,     // letters · other keys and buttons · the Gemini field in the strip
    val text: Int, val modText: Int, val hint: Int,
    val accent: Int, val accentText: Int,           // the one filled main button (Enter, Infoga …)
    val sel: Int, val selText: Int,                 // a chosen tab or language: tonal, never a second main button
    val lite: Int,                                  // thin marks: sliders, carets, pins
    val pressed: Int, val popup: Int, val popupText: Int,
    val lightHi: Int, val lightMid: Int, val lightLow: Int,   // the light under the glass: core, body, falloff
    val radiusDp: Float,
    val day: Float,                                 // 0 = dark, 1 = light (in between only while it blends over)
    val dotA: Int, val dotB: Int,                   // the light raster's two tones
)

object Themes {
    private val dark = night(0xFF2B55C4.toInt(), 0xFFA8C7FA.toInt(), 0xFFB4DCFF.toInt(), 0xFF4A8DF8.toInt(), 0xFF2350BE.toInt(), 0xFF9EBFFF.toInt(), 0xFFCCC7FF.toInt())
    private val light = day(0xFFB8DDFF.toInt(), 0xFF0A1E38.toInt(), 0xFF0B57D0.toInt(), 0xFFCDE5FF.toInt(), 0xFF5AA7FF.toInt(), 0xFF9CD0FF.toInt(), 0xFFD3EAFF.toInt(), 0xFF3B7CF0.toInt(), 0xFF7F7AF0.toInt())
    private var tintKey = ""
    private var tinted: KbTheme? = null

    private fun night(accent: Int, lite: Int, hi: Int, mid: Int, low: Int, dotA: Int, dotB: Int) = KbTheme(
        bg = 0xFF131418.toInt(), top = 0xFF1E1F24.toInt(), bottom = 0xFF131418.toInt(),
        key = 0xFF2D2E34.toInt().alpha(214), mod = 0xFF212227.toInt().alpha(226), field = 0xFF16171C.toInt(),
        text = 0xFFF1F3F4.toInt(), modText = 0xFFE3E3E3.toInt(), hint = Color.WHITE.alpha(163),
        accent = accent, accentText = Color.WHITE,
        sel = 0xFF45474F.toInt(), selText = Color.WHITE, lite = lite,
        pressed = Color.WHITE.alpha(34), popup = 0xFF2B2C32.toInt(), popupText = Color.WHITE,
        lightHi = hi, lightMid = mid, lightLow = low, radiusDp = 13f, day = 0f, dotA = dotA, dotB = dotB)

    private fun day(accent: Int, accentText: Int, lite: Int, sel: Int, hi: Int, mid: Int, low: Int, dotA: Int, dotB: Int) = KbTheme(
        bg = 0xFFE9EDF4.toInt(), top = 0xFFF6F7FA.toInt(), bottom = 0xFFE9EDF4.toInt(),
        key = Color.WHITE.alpha(238), mod = 0xFFDDE3EC.toInt().alpha(236), field = Color.WHITE,
        text = 0xFF1B1B1D.toInt(), modText = 0xFF1F1F21.toInt(), hint = Color.BLACK.alpha(150),
        accent = accent, accentText = accentText, sel = sel, selText = accentText, lite = lite,
        pressed = Color.BLACK.alpha(20), popup = Color.WHITE, popupText = 0xFF1B1B1D.toInt(),
        lightHi = hi, lightMid = mid, lightLow = low, radiusDp = 13f, day = 1f, dotA = dotA, dotB = dotB)

    fun isDay(c: Context) = when (Prefs.appearance(c)) {
        1 -> true
        2 -> false
        else -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES
    }

    /** Gemini blue, or (a setting) the same glass with its light in the home screen wallpaper's colour. */
    @android.annotation.SuppressLint("RestrictedApi")
    fun get(c: Context): KbTheme {
        val d = isDay(c); val plain = if (d) light else dark
        if (!Prefs.lightFromWall(c)) return plain
        val seed = Pal.shown ?: return plain
        val key = "$seed$d"
        tinted?.let { if (tintKey == key) return it }
        return try {
            val h = Hct.fromInt(seed)
            val grey = h.chroma < 6
            fun tone(chroma: Double, t: Double) = Hct.from(h.hue, if (grey) 4.0 else chroma, t).toInt()
            (if (d) day(tone(34.0, 86.0), tone(20.0, 12.0), tone(48.0, 40.0), tone(24.0, 90.0), tone(52.0, 68.0), tone(38.0, 82.0), tone(20.0, 92.0), tone(56.0, 52.0), tone(40.0, 60.0))
                else night(tone(52.0, 40.0), tone(34.0, 80.0), tone(30.0, 91.0), tone(60.0, 62.0), tone(56.0, 36.0), tone(44.0, 78.0), tone(28.0, 84.0))).also { tinted = it; tintKey = key }
        } catch (_: Throwable) { plain }
    }
}

fun lerpColor(a: Int, b: Int, f: Float): Int {
    fun ch(s: Int) = (((a ushr s) and 255) + (((b ushr s) and 255) - ((a ushr s) and 255)) * f).toInt().coerceIn(0, 255) shl s
    return ch(24) or ch(16) or ch(8) or ch(0)
}

/** Dark to light, or one light colour to another: everything blends over, nothing jumps. */
fun KbTheme.lerp(o: KbTheme, f: Float): KbTheme = if (f >= 1f) o else KbTheme(
    lerpColor(bg, o.bg, f), lerpColor(top, o.top, f), lerpColor(bottom, o.bottom, f), lerpColor(key, o.key, f),
    lerpColor(mod, o.mod, f), lerpColor(field, o.field, f), lerpColor(text, o.text, f), lerpColor(modText, o.modText, f),
    lerpColor(hint, o.hint, f), lerpColor(accent, o.accent, f), lerpColor(accentText, o.accentText, f), lerpColor(sel, o.sel, f),
    lerpColor(selText, o.selText, f), lerpColor(lite, o.lite, f), lerpColor(pressed, o.pressed, f), lerpColor(popup, o.popup, f),
    lerpColor(popupText, o.popupText, f), lerpColor(lightHi, o.lightHi, f), lerpColor(lightMid, o.lightMid, f), lerpColor(lightLow, o.lightLow, f),
    o.radiusDp, day + (o.day - day) * f, lerpColor(dotA, o.dotA, f), lerpColor(dotB, o.dotB, f))
