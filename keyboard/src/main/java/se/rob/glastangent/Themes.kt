package se.rob.glastangent

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color

/** Colours and material for the keyboard. glass: 0 solid, 1 frosted, 2 liquid. */
class KbTheme(
    val bg: Int, val key: Int, val mod: Int, val text: Int, val modText: Int,
    val accent: Int, val accentText: Int, val pressed: Int, val popup: Int, val popupText: Int,
    val hint: Int, val blurDp: Int, val glass: Int, val radiusDp: Float, val dark: Boolean,
)

fun Int.alpha(a: Int): Int = (this and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

object Themes {
    const val PIXEL = 0
    const val LIGHT = 1
    const val DARK = 2
    const val BLACK = 3
    const val FROSTED = 4
    const val LIQUID = 5
    val names = listOf("Pixel (dina färger)", "Ljust", "Mörkt", "Svart", "Frosted glass", "Liquid glass")
    val hints = listOf(
        "Material You som Gboard på Pixel 10",
        "Klassiskt ljust Gboard",
        "Klassiskt mörkt Gboard",
        "Helsvart, sparar batteri på OLED",
        "Riktig oskärpa bakom tangentbordet, mjölkiga tangenter",
        "Lätt oskärpa, klara tangenter med ljusbrytning i kanten",
    )

    private fun night(c: Context) =
        (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun get(c: Context, idx: Int = Prefs.theme(c), blurOk: Boolean = true): KbTheme {
        fun s(id: Int) = c.getColor(id)
        val n = night(c)
        val a1_100 = s(android.R.color.system_accent1_100); val a1_200 = s(android.R.color.system_accent1_200)
        val a1_600 = s(android.R.color.system_accent1_600); val a1_800 = s(android.R.color.system_accent1_800)
        val a2_100 = s(android.R.color.system_accent2_100); val a2_700 = s(android.R.color.system_accent2_700)
        val n1_10 = s(android.R.color.system_neutral1_10); val n1_50 = s(android.R.color.system_neutral1_50)
        val n1_100 = s(android.R.color.system_neutral1_100); val n1_800 = s(android.R.color.system_neutral1_800)
        val n1_900 = s(android.R.color.system_neutral1_900); val n2_700 = s(android.R.color.system_neutral2_700)
        val n2_200 = s(android.R.color.system_neutral2_200); val n2_600 = s(android.R.color.system_neutral2_600)
        val n1_700 = s(android.R.color.system_neutral1_700)
        val t = when (idx) {
            LIGHT -> KbTheme(0xFFE8EAED.toInt(), Color.WHITE, 0xFFD2D6DC.toInt(), 0xFF202124.toInt(), 0xFF202124.toInt(),
                0xFF1A73E8.toInt(), Color.WHITE, 0x22000000, Color.WHITE, 0xFF202124.toInt(), 0xFF80868B.toInt(), 0, 0, 8f, false)
            DARK -> KbTheme(0xFF202124.toInt(), 0xFF3C4043.toInt(), 0xFF5F6368.toInt(), 0xFFE8EAED.toInt(), 0xFFE8EAED.toInt(),
                0xFF8AB4F8.toInt(), 0xFF202124.toInt(), 0x33FFFFFF, 0xFF5F6368.toInt(), Color.WHITE, 0xFF9AA0A6.toInt(), 0, 0, 8f, true)
            BLACK -> KbTheme(Color.BLACK, 0xFF1C1C1E.toInt(), 0xFF2C2C2E.toInt(), Color.WHITE, Color.WHITE,
                0xFF8AB4F8.toInt(), Color.BLACK, 0x33FFFFFF, 0xFF3A3A3C.toInt(), Color.WHITE, 0xFF8E8E93.toInt(), 0, 0, 8f, true)
            FROSTED -> if (n) KbTheme(Color.BLACK.alpha(110), Color.WHITE.alpha(40), Color.WHITE.alpha(20), Color.WHITE, Color.WHITE,
                    a1_200.alpha(225), a1_800, Color.WHITE.alpha(50), 0xFF3A3A3C.toInt().alpha(235), Color.WHITE, Color.WHITE.alpha(150), 48, 1, 12f, true)
                else KbTheme(Color.WHITE.alpha(80), Color.WHITE.alpha(155), Color.WHITE.alpha(85), 0xFF1C1C1E.toInt(), 0xFF1C1C1E.toInt(),
                    a1_600.alpha(225), Color.WHITE, Color.BLACK.alpha(28), Color.WHITE.alpha(240), 0xFF1C1C1E.toInt(), 0xFF1C1C1E.toInt().alpha(140), 48, 1, 12f, false)
            LIQUID -> if (n) KbTheme(Color.BLACK.alpha(45), Color.WHITE.alpha(24), Color.WHITE.alpha(12), Color.WHITE, Color.WHITE,
                    a1_200.alpha(190), a1_800, Color.WHITE.alpha(45), 0xFF2C2C2E.toInt().alpha(230), Color.WHITE, Color.WHITE.alpha(150), 8, 2, 14f, true)
                else KbTheme(Color.WHITE.alpha(28), Color.WHITE.alpha(55), Color.WHITE.alpha(28), 0xFF111111.toInt(), 0xFF111111.toInt(),
                    a1_600.alpha(200), Color.WHITE, Color.WHITE.alpha(80), Color.WHITE.alpha(235), 0xFF111111.toInt(), 0xFF111111.toInt().alpha(150), 8, 2, 14f, false)
            else -> if (n) KbTheme(n1_900, n1_800, a2_700, n1_50, a2_100, a1_200, a1_800, 0x33FFFFFF, n1_700, n1_50, n2_200, 0, 0, 8f, true)
                else KbTheme(n1_100, n1_10, a2_100, n1_900, n1_900, a1_600, Color.WHITE, 0x1F000000, n1_10, n1_900, n2_600, 0, 0, 8f, false)
        }
        if (t.glass == 0 || blurOk) return t
        // Blur off (battery saver etc.): thicken the tint so the keys stay readable.
        val solid = if (t.dark) 0xFF1F1F22.toInt() else 0xFFECEEF2.toInt()
        return KbTheme(solid.alpha(240), t.key, t.mod, t.text, t.modText, t.accent, t.accentText, t.pressed, t.popup, t.popupText,
            t.hint, 0, t.glass, t.radiusDp, t.dark)
    }
}
