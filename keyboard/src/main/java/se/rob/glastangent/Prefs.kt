package se.rob.glastangent

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("glas", Context.MODE_PRIVATE)
    private fun b(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    private fun setB(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()

    fun theme(c: Context) = sp(c).getInt("theme", Themes.PIXEL)
    fun setTheme(c: Context, v: Int) = sp(c).edit().putInt("theme", v).apply()
    fun numberRow(c: Context) = b(c, "numberRow", false)
    fun setNumberRow(c: Context, v: Boolean) = setB(c, "numberRow", v)
    fun suggest(c: Context) = b(c, "suggest", true)
    fun setSuggest(c: Context, v: Boolean) = setB(c, "suggest", v)
    fun haptic(c: Context) = b(c, "haptic", true)
    fun setHaptic(c: Context, v: Boolean) = setB(c, "haptic", v)
    fun sound(c: Context) = b(c, "sound", false)
    fun setSound(c: Context, v: Boolean) = setB(c, "sound", v)
    fun popup(c: Context) = b(c, "popup", true)
    fun setPopup(c: Context, v: Boolean) = setB(c, "popup", v)
    /** 0 low, 1 normal, 2 high */
    fun height(c: Context) = sp(c).getInt("height", 1)
    fun setHeight(c: Context, v: Int) = sp(c).edit().putInt("height", v).apply()
    fun recents(c: Context): List<String> = sp(c).getString("recents", "")!!.split('\u0001').filter { it.isNotEmpty() }
    fun addRecent(c: Context, e: String) {
        val l = (listOf(e) + recents(c).filter { it != e }).take(32)
        sp(c).edit().putString("recents", l.joinToString("\u0001")).apply()
    }
}
