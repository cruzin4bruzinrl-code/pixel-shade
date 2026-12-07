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

    /** What the colours come from, shown in settings. */
    @Volatile var status = ""
    @Volatile var shown: Int? = null
    @Volatile var lastCandidates: List<Int> = emptyList()

    /** Always from the home screen wallpaper, like Pixel – never One UI's palette. */
    fun refresh(ctx: Context, fresh: android.app.WallpaperColors? = null) {
        val s = run {
            val wm = WallpaperManager.getInstance(ctx)
            // the home screen only – the lock screen can be a different picture with other colours
            val c = fresh ?: try { wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) } catch (_: Exception) { null }
            // like Pixel: the wallpaper's dominant colour wins, unless it is practically grey;
            // a small colourful detail must never take over (that is what made the keyboard blue)
            val cand = listOfNotNull(c?.primaryColor, c?.secondaryColor, c?.tertiaryColor).map { it.toArgb() }
            val best = cand.firstOrNull { Hct.fromInt(it).chroma >= 5.0 } ?: cand.firstOrNull()
            lastCandidates = cand
            val sp = ctx.getSharedPreferences("glas", Context.MODE_PRIVATE)
            if (!sp.getBoolean("homeSeed3", false)) sp.edit().putBoolean("homeSeed2", true).putBoolean("homeSeed3", true).remove("homeSeed").apply()
            if (sp.contains("homeSeed") && Hct.fromInt(sp.getInt("homeSeed", 0)).tone < 12) sp.edit().remove("homeSeed").apply()
            if (sp.contains("homeSeed")) {   // what the home screen really looks like beats what the wallpaper reports
                status = "Från din hemskärm, som den ser ut nu"
                return@run sp.getInt("homeSeed", 0)
            }
            // next best: the wallpaper picture itself (Samsung can report stale colours for it)
            val wid = try { wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM) } catch (_: Throwable) { -1 }
            if (wid >= 0 && sp.getInt("wallPicId", -2) == wid && sp.contains("wallPicSeed")) {
                status = "Från bakgrundsbilden"; return@run sp.getInt("wallPicSeed", 0)
            }
            val picSeed = try {
                (wm.peekDrawable() ?: wm.drawable)?.let { d ->
                    val bm = android.graphics.Bitmap.createBitmap(96, 200, android.graphics.Bitmap.Config.ARGB_8888)
                    val cv = android.graphics.Canvas(bm); d.setBounds(0, 0, 96, 200); d.draw(cv)
                    dominantPublic(bm)
                }
            } catch (_: Throwable) { null }
            if (picSeed != null) {
                sp.edit().putInt("wallPicId", wid).putInt("wallPicSeed", picSeed).apply()
                status = "Från bakgrundsbilden"; return@run picSeed
            }
            // the old choice could have cached a blue picked from a detail: forget it once
            if (!sp.getBoolean("wallSeed2", false)) sp.edit().putBoolean("wallSeed2", true).remove("wallSeed").apply()
            val pick = best ?: try {
                // no colours reported (some live wallpapers): read the picture itself, if Android lets us
                (wm.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { seedFromBitmap(it) }
            } catch (_: Throwable) { null }
            if (pick != null) {
                sp.edit().putInt("wallSeed", pick).apply()
                status = "Från din hemskärmsbakgrund"; pick
            } else if (false) {
                null
            } else if (sp.contains("wallSeed")) {
                status = "Från din hemskärmsbakgrund (senast lästa)"; sp.getInt("wallSeed", 0)
            } else { status = "Kunde inte läsa bakgrunden – neutral grå"; 0xFF7A7A72.toInt() }
        }
        shown = s
        if (s == seed && (s == null || pals != null)) return
        seed = s
        pals = s?.let {
            val h = Hct.fromInt(it)
            val grey = h.chroma < 6.0
            fun tp(hue: Double, c: Double) = TonalPalette.fromHueAndChroma(((hue % 360.0) + 360.0) % 360.0, if (grey) minOf(c, 4.0) else c)
            arrayOf(tp(h.hue, maxOf(h.chroma, 36.0)), tp(h.hue, 16.0), tp(h.hue + 60.0, 24.0), tp(h.hue, 6.0), tp(h.hue, 8.0))
        }
    }

    /** Seed colour from a picked image (Material quantizer + score, as Pixel's wallpaper picker does). */
    /** Called with a picture of the home screen: its biggest (non-grey) colour area is the seed. */
    /** What the last look at the home screen found (shown in settings, to see why colours do or don't follow). */
    fun homeDiag(ctx: Context) = ctx.getSharedPreferences("glas", Context.MODE_PRIVATE).getString("homeDiag", "Har inte sett hemskärmen än")!!
    private fun diag(ctx: Context, s: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
        ctx.getSharedPreferences("glas", Context.MODE_PRIVATE).edit().putString("homeDiag", "Hemskärm $t: $s").apply()
    }

    fun homeSeen(ctx: Context, first: android.graphics.Bitmap, b: android.graphics.Bitmap) {
        val s1 = dominant(first) ?: return diag(ctx, "ingen tydlig bakgrund i bilden")
        val s2 = dominant(b) ?: return diag(ctx, "ingen tydlig bakgrund i bilden")
        // both looks must show the same picture
        val h1 = Hct.fromInt(s1); val h2 = Hct.fromInt(s2)
        val dh = kotlin.math.abs(h1.hue - h2.hue).let { minOf(it, 360 - it) }
        if (kotlin.math.abs(h1.tone - h2.tone) > 8 || (minOf(h1.chroma, h2.chroma) > 8 && dh > 20))
            return diag(ctx, String.format("bilderna skilde sig (#%06X / #%06X)", s1 and 0xFFFFFF, s2 and 0xFFFFFF))
        val seed = s2
        // a black (or blown-out) frame is a capture that went wrong – never a wallpaper colour to follow
        if (Hct.fromInt(seed).tone < 12 || Hct.fromInt(seed).tone > 97) return diag(ctx, String.format("svart/vit bild ignorerad (#%06X)", seed and 0xFFFFFF))
        diag(ctx, String.format("färg #%06X använd", seed and 0xFFFFFF))
        val sp = ctx.getSharedPreferences("glas", Context.MODE_PRIVATE)
        if (sp.getInt("homeSeed", 0) == seed) return
        sp.edit().putInt("homeSeed", seed).apply()
        android.os.Handler(android.os.Looper.getMainLooper()).post { refresh(ctx); onChange?.invoke() }
    }

    fun dominantPublic(b: android.graphics.Bitmap): Int? = dominant(b)

    private fun dominant(b: android.graphics.Bitmap): Int? {
        val seed = try {
            val sc = 96f / maxOf(b.width, b.height)
            val sm = android.graphics.Bitmap.createScaledBitmap(b, maxOf(1, (b.width * sc).toInt()), maxOf(1, (b.height * sc).toInt()), true)
            val px = IntArray(sm.width * sm.height); sm.getPixels(px, 0, sm.width, 0, 0, sm.width, sm.height)
            val q = com.google.android.material.color.utilities.QuantizerCelebi.quantize(px, 32)
            val n = px.size.toDouble()
            // A gradient wallpaper splits into many shades of one hue, so look at hues, not single shades:
            // the hue that covers the most screen (±20°) wins – a wallpaper, never a small icon or widget.
            val hct = q.entries.map { Triple(Hct.fromInt(it.key), it.value / n, it.key) }
            val tinted = hct.filter { it.first.chroma >= 3.0 }
            if (tinted.sumOf { it.second } < 0.15) {
                // practically grey: the most common shade, as a neutral seed
                return hct.maxByOrNull { it.second }?.third
            }
            fun near(a: Double, b: Double) = kotlin.math.abs(a - b).let { minOf(it, 360 - it) } <= 20
            val best = tinted.maxByOrNull { c -> tinted.filter { near(it.first.hue, c.first.hue) }.sumOf { it.second } } ?: return null
            val group = tinted.filter { near(it.first.hue, best.first.hue) }
            val w = group.sumOf { it.second }
            if (w < 0.12) return hct.maxByOrNull { it.second }?.third     // the "colour" is only small things: stay neutral
            val chroma = (group.sumOf { it.first.chroma * it.second } / w).coerceAtMost(40.0)
            Hct.from(best.first.hue, chroma, 50.0).toInt()
        } catch (_: Throwable) { null }
        return seed
    }
    /** The keyboard listens to repaint when the home screen colour changes. */
    @Volatile var onChange: (() -> Unit)? = null

    fun seedFromBitmap(b: android.graphics.Bitmap): Int? = try {
        val sc = minOf(1f, 128f / maxOf(b.width, b.height))
        val sm = android.graphics.Bitmap.createScaledBitmap(b, maxOf(1, (b.width * sc).toInt()), maxOf(1, (b.height * sc).toInt()), true)
        val px = IntArray(sm.width * sm.height); sm.getPixels(px, 0, sm.width, 0, 0, sm.width, sm.height)
        val q = com.google.android.material.color.utilities.QuantizerCelebi.quantize(px, 128)
        com.google.android.material.color.utilities.Score.score(q).firstOrNull()
    } catch (_: Throwable) { null }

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
