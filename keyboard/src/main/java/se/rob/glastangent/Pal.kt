package se.rob.glastangent

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.TonalPalette

/**
 * Material You colours like Pixel's Gboard: taken straight from the wallpaper (tonal-spot recipe),
 * so the keyboard follows the wallpaper even when One UI's own colour palette is off.
 * Falls back to the system palette when turned off in settings.
 */
@SuppressLint("RestrictedApi")
object Pal {
    @Volatile private var seed: Int? = null
    @Volatile private var pals: Array<TonalPalette>? = null

    fun refresh(ctx: Context) {
        val s = if (Prefs.wallColors(ctx)) try {
            WallpaperManager.getInstance(ctx).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
        } catch (_: Exception) { null } else null
        if (s == seed && (s == null || pals != null)) return
        seed = s
        pals = s?.let {
            val h = Hct.fromInt(it)
            val grey = h.chroma < 6.0
            fun tp(hue: Double, c: Double) = TonalPalette.fromHueAndChroma(((hue % 360.0) + 360.0) % 360.0, if (grey) minOf(c, 4.0) else c)
            arrayOf(tp(h.hue, maxOf(h.chroma, 36.0)), tp(h.hue, 16.0), tp(h.hue + 60.0, 24.0), tp(h.hue, 6.0), tp(h.hue, 8.0))
        }
    }

    /** id = android.R.color.system_<group>_<step>. */
    fun color(ctx: Context, id: Int): Int {
        val p = pals ?: return ctx.getColor(id)
        val name = try { ctx.resources.getResourceEntryName(id) } catch (_: Exception) { return ctx.getColor(id) }
        val m = Regex("system_(accent1|accent2|accent3|neutral1|neutral2)_(\\d+)").matchEntire(name) ?: return ctx.getColor(id)
        val g = listOf("accent1", "accent2", "accent3", "neutral1", "neutral2").indexOf(m.groupValues[1])
        val step = m.groupValues[2].toInt()
        val tone = when (step) { 0 -> 100; 10 -> 99; 50 -> 95; else -> 100 - step / 10 }
        return p[g].tone(tone)
    }
}
