package se.rob.glastangent

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("glas", Context.MODE_PRIVATE)
    private fun b(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    private fun setB(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()

    /** How brightly the keys light up under your fingers: 0 = not at all, 1 = full. */
    fun light(c: Context) = sp(c).getFloat("light", 0.85f)
    fun setLight(c: Context, v: Float) = sp(c).edit().putFloat("light", v).apply()
    /** 0 = like the phone, 1 = always light, 2 = always dark. */
    fun appearance(c: Context) = sp(c).getInt("appearance", 0)
    fun setAppearance(c: Context, v: Int) = sp(c).edit().putInt("appearance", v).apply()
    /** The light's colour: Gemini blue, or the home screen wallpaper's colour. */
    fun lightFromWall(c: Context) = b(c, "lightFromWall", false)
    fun setLightFromWall(c: Context, v: Boolean) = setB(c, "lightFromWall", v)
    fun numberRow(c: Context) = b(c, "numberRow", false)
    fun setNumberRow(c: Context, v: Boolean) = setB(c, "numberRow", v)
    fun suggest(c: Context) = b(c, "suggest", true)
    fun setSuggest(c: Context, v: Boolean) = setB(c, "suggest", v)
    fun haptic(c: Context) = b(c, "haptic", true)
    fun setHaptic(c: Context, v: Boolean) = setB(c, "haptic", v)
    fun sound(c: Context) = b(c, "sound2", true)
    fun setSound(c: Context, v: Boolean) = setB(c, "sound2", v)
    fun soundStyle(c: Context) = sp(c).getInt("soundStyle2", 0)
    fun setSoundStyle(c: Context, v: Int) = sp(c).edit().putInt("soundStyle2", v).apply()
    fun soundVolume(c: Context) = sp(c).getInt("soundVolume2", 35)
    fun setSoundVolume(c: Context, v: Int) = sp(c).edit().putInt("soundVolume2", v).apply()
    fun popup(c: Context) = b(c, "popup", true)
    fun setPopup(c: Context, v: Boolean) = setB(c, "popup", v)
    /** 0 low, 1 normal, 2 high */
    fun height(c: Context) = sp(c).getInt("height", 1)
    fun setHeight(c: Context, v: Int) = sp(c).edit().putInt("height", v).putFloat("kbSize", -1f).apply()
    /** 0 = compact (keys tight together), 1 = roomy (tall keys, more space between them). */
    fun kbSize(c: Context): Float = sp(c).getFloat("kbSize", -1f).takeIf { it >= 0f }
        ?: floatArrayOf(0.18f, 0.45f, 0.73f)[height(c).coerceIn(0, 2)]
    fun setKbSize(c: Context, v: Float) = sp(c).edit().putFloat("kbSize", v).apply()
    /** How far the board is pulled down (0 = full size, 1 = smallest, near your thumb). */
    fun dropLevel(c: Context): Float {
        // sizes saved by the old strip-drag could leave the board stuck small: start fresh once
        if (!sp(c).getBoolean("dropV2", false)) { sp(c).edit().putBoolean("dropV2", true).putFloat("dropLevel", 0f).apply() }
        return 0f   // the board always fills the full width now; size = key height
    }
    fun setDropLevel(c: Context, v: Float) = sp(c).edit().putFloat("dropLevel", v).apply()
    /** Split keyboard gap as a fraction of the width (0 = whole). */
    fun split(c: Context) = sp(c).getFloat("split", 0f)
    fun setSplit(c: Context, v: Float) = sp(c).edit().putFloat("split", v).apply()
    /** Magnet: 0 auto-detect hand, 1 right, 2 left, 3 off */
    fun magnetHand(c: Context) = sp(c).getInt("magnetHand", 0)
    fun setMagnetHand(c: Context, v: Int) = sp(c).edit().putInt("magnetHand", v).apply()
    fun magnetStrength(c: Context) = sp(c).getFloat("magnetStrength", 0.7f)
    fun setMagnetStrength(c: Context, v: Float) = sp(c).edit().putFloat("magnetStrength", v).apply()
    fun offL(c: Context) = sp(c).getFloat("offL", 0f)
    fun offR(c: Context) = sp(c).getFloat("offR", 0f)
    fun setHandOffsets(c: Context, l: Float, r: Float) = sp(c).edit().putFloat("offL", l).putFloat("offR", r).apply()
    fun tools(c: Context): List<String> {
        // F3: four calm tools by default (emoji already has its own key); once, older setups get the same
        if (!sp(c).getBoolean("tools4", false)) { sp(c).edit().putBoolean("tools4", true).putBoolean("trAdded", true).apply(); setTools(c, listOf("gem", "tr", "clip", "set")) }
        val saved = sp(c).getString("tools", null)?.split(',')?.filter { it in Tools.all }
            ?: return listOf("gem", "tr", "clip", "set")
        // the translate button is new: put it next to Gemini once
        if (!sp(c).getBoolean("trAdded", false)) {
            sp(c).edit().putBoolean("trAdded", true).apply()
            if ("tr" !in saved) { val l = saved.toMutableList(); l.add((l.indexOf("gem") + 1).coerceAtLeast(0), "tr"); setTools(c, l); return l }
        }
        return saved
    }
    fun setTools(c: Context, v: List<String>) = sp(c).edit().putString("tools", v.joinToString(",")).apply()
    fun clipHistory(c: Context) = b(c, "clipHistory", true)
    fun setClipHistory(c: Context, v: Boolean) = setB(c, "clipHistory", v)
    fun chatLang(c: Context) = sp(c).getString("chatLang", "Engelska")!!
    fun setChatLang(c: Context, v: String) = sp(c).edit().putString("chatLang", v).apply()
    fun rollRows(c: Context) = b(c, "rollRows", false)
    fun setRollRows(c: Context, v: Boolean) = setB(c, "rollRows", v)
    fun smartRoll(c: Context) = b(c, "smartRoll", true)
    fun setSmartRoll(c: Context, v: Boolean) = setB(c, "smartRoll", v)
    fun oneHand(c: Context) = b(c, "oneHand", false)
    fun setOneHand(c: Context, v: Boolean) = setB(c, "oneHand", v)
    /** 1 = docked right (right thumb), 0 = left */
    fun oneSide(c: Context) = sp(c).getFloat("oneSide", 1f)
    fun setOneSide(c: Context, v: Float) = sp(c).edit().putFloat("oneSide", v).apply()
    fun oneScale(c: Context) = sp(c).getFloat("oneScale", 0.8f)
    fun setOneScale(c: Context, v: Float) = sp(c).edit().putFloat("oneScale", v).apply()
    fun precision(c: Context) = b(c, "precision", true)
    fun setPrecision(c: Context, v: Boolean) = setB(c, "precision", v)
    fun autocorrect(c: Context) = b(c, "autocorrect", true)
    fun setAutocorrect(c: Context, v: Boolean) = setB(c, "autocorrect", v)
    fun arcGesture(c: Context) = b(c, "arcGesture", false)
    fun setArcGesture(c: Context, v: Boolean) = setB(c, "arcGesture", v)
    fun biasX(c: Context) = sp(c).getFloat("biasX", 0f)
    fun biasY(c: Context) = sp(c).getFloat("biasY", 0.05f)
    fun setBias(c: Context, x: Float, y: Float) = sp(c).edit().putFloat("biasX", x).putFloat("biasY", y).apply()

    /** Tumbåge strength 0..1 */
    fun arc(c: Context) = if (arcGesture(c)) sp(c).getFloat("arc", 0f) else 0f
    fun setArc(c: Context, v: Float) = sp(c).edit().putFloat("arc", v).apply()
    fun geminiKey(c: Context) = sp(c).getString("geminiKey", "")!!.trim()
    fun setGeminiKey(c: Context, v: String) = sp(c).edit().putString("geminiKey", v.trim()).apply()
    fun geminiModel(c: Context) = sp(c).getString("geminiModel", "")!!.trim().ifEmpty { "gemini-flash-lite-latest" }
    fun setGeminiModel(c: Context, v: String) = sp(c).edit().putString("geminiModel", v.trim()).apply()
    fun geminiButton(c: Context) = b(c, "geminiButton", true)
    fun setGeminiButton(c: Context, v: Boolean) = setB(c, "geminiButton", v)

    /** Pixel theme colours from the wallpaper (true, like Pixel) or from One UI's palette. */
    fun wallColors(c: Context) = colorSource(c) == 0
    fun setWallColors(c: Context, v: Boolean) = setColorSource(c, if (v) 0 else 2)
    /** 0 = wallpaper, 1 = own colour, 2 = One UI palette */
    fun colorSource(c: Context) = 0   // always the wallpaper
    fun setColorSource(c: Context, v: Int) = sp(c).edit().putInt("colorSource", v).apply()
    fun customSeed(c: Context) = sp(c).getInt("customSeed", 0xFF4C6EF5.toInt())
    fun setCustomSeed(c: Context, v: Int) = sp(c).edit().putInt("customSeed", v).apply()
    fun lastLang(c: Context) = sp(c).getString("lastLang", "Svenska")!!
    fun setLastLang(c: Context, v: String) = sp(c).edit().putString("lastLang", v).apply()

    fun recents(c: Context): List<String> = sp(c).getString("recents", "")!!.split('\u0001').filter { it.isNotEmpty() }
    fun addRecent(c: Context, e: String) {
        val l = (listOf(e) + recents(c).filter { it != e }).take(32)
        sp(c).edit().putString("recents", l.joinToString("\u0001")).apply()
    }
}
