package se.rob.glastangent

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.content.res.ResourcesCompat

/**
 * Settings around the real thing: the keyboard itself lives at the bottom of the screen, every choice
 * shows on it at once, and the sections sit right above it where the thumb is.
 */
class SettingsActivity : Activity() {
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d).toInt()
    private val t get() = Themes.get(this)
    private val day by lazy { Themes.isDay(this) }
    private fun tone(dark: Int, light: Int) = if (day) light else dark
    private val fg get() = t.text
    private val fg2 get() = t.hint
    private val page get() = tone(0xFF0C0D10.toInt(), 0xFFFDFDFE.toInt())
    private val well get() = tone(0xFF101115.toInt(), 0xFFFFFFFF.toInt())      // fields and choices
    private val line get() = tone(Color.WHITE.alpha(20), Color.BLACK.alpha(22))
    private val gsf by lazy { ResourcesCompat.getFont(this, R.font.gsf_regular) }
    private val gsfMed by lazy { ResourcesCompat.getFont(this, R.font.gsf_medium) }

    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var tabs: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var preview: KeyboardView
    private var section = 0
    private var ready = false

    private val sections: List<Pair<String, () -> Unit>> = listOf(
        "Ljus" to ::lightSection, "Skrivning" to ::typingSection, "Storlek" to ::sizeSection, "En hand" to ::handSection,
        "Ljud" to ::soundSection, "Gemini" to ::geminiSection, "Urklipp" to ::clipSection)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pal.refresh(this)
        if (intent?.getBooleanExtra("askShots", false) == true && !Shots.allowed(this)) askShots()
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(page) }
        root.addView(label("Glastangent", 30f, fg, true).apply { setPadding(dp(24f), dp(18f), dp(24f), dp(10f)) })
        body = column().apply { setPadding(dp(14f), dp(4f), dp(14f), dp(18f)) }
        scroll = ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(22f)) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        tabs = LinearLayout(this).apply { setPadding(dp(14f), dp(8f), dp(14f), dp(10f)) }
        tabScroll = HorizontalScrollView(this).apply { addView(tabs); isHorizontalScrollBarEnabled = false }
        root.addView(tabScroll)
        preview = KeyboardView(this, PreviewListener())
        preview.suggestions = listOf("Hej", "Hejsan", "Hallå")
        root.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime = ins.isVisible(WindowInsets.Type.ime())
            // a text field is open: the real keyboard takes the preview's place
            preview.visibility = if (ime) View.GONE else View.VISIBLE
            preview.navInset = bars.bottom
            v.setPadding(bars.left, bars.top, bars.right, if (ime) ins.getInsets(WindowInsets.Type.ime()).bottom else 0)
            ins
        }
        setContentView(root)
        val bars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (day) bars else 0, bars)
        ready = true
        section = savedInstanceState?.getInt("section") ?: 0
        show(section, false)
        root.post { preview.playEnter() }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("section", section) }
    override fun onResume() { super.onResume(); if (ready) { Pal.refresh(this); refreshPreview(); show(section, false) } }
    private var setupKey = ""
    /** The keyboard picker is a dialog on top: check again when it closes. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ready && setupKey != setupState()) show(section, false)
    }
    private fun enabled() = getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName }
    private fun chosen() = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(packageName) == true
    private fun setupState() = "${enabled()}${chosen()}${Backdrop.available()}"

    private fun show(i: Int, animate: Boolean = true) {
        val dir = if (i >= section) 1f else -1f
        val same = i == section
        section = i; setupKey = setupState()
        val y = scroll.scrollY
        tabs.removeAllViews()
        sections.forEachIndexed { k, (name, _) ->
            tabs.addView(pill(name, if (k == i) t.sel else tone(0xFF1B1C21.toInt(), 0xFFF0F2F6.toInt()), if (k == i) t.selText else fg2) { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); show(k) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)).apply { marginEnd = dp(8f) })
        }
        body.removeAllViews()
        setup()
        sections[i].second()
        if (animate) {
            tabs.post { tabs.getChildAt(i)?.let { tabScroll.smoothScrollTo(it.left - (tabScroll.width - it.width) / 2, 0) } }
            scroll.scrollTo(0, 0)
            for (k in 0 until body.childCount) body.getChildAt(k).apply {
                alpha = 0f; translationX = dir * dp(36f)
                animate().alpha(1f).translationX(0f).setStartDelay(k * 35L).setDuration(380)
                    .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.9f, 0.3f, 1f)).start()
            }
            lit()
        } else if (same) scroll.post { scroll.scrollTo(0, y) }
    }

    /** Only while something is missing: switch the keyboard on, then choose it. */
    private fun setup() {
        Crash.read(this)?.let { log ->
            card { c ->
                c.addView(label("Senaste felet", 16f, fg, true))
                c.addView(label(log.take(1500), 11f, fg2).apply { setTextIsSelectable(true); setPadding(0, dp(6f), 0, dp(10f)) })
                c.addView(button("Rensa") { Crash.clear(this); show(section, false) })
            }
        }
        if (enabled() && chosen()) return
        card { c ->
            val on = enabled()
            c.addView(label(if (on) "Välj Glastangent" else "Slå på Glastangent", 18f, fg, true))
            c.addView(label(if (on) "Sista steget: gör det till ditt tangentbord." else "Slå på det i listan och kom sedan tillbaka hit.", 14f, fg2).apply { setPadding(0, dp(4f), 0, dp(12f)) })
            c.addView(button(if (on) "Välj" else "Slå på", true) {
                if (on) getSystemService(InputMethodManager::class.java).showInputMethodPicker() else startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            })
        }
    }

    // ---- sections ------------------------------------------------------------------------------
    private fun lightSection() {
        card { c ->
            c.addView(label("Ljus under fingrarna", 16f, fg, true))
            c.addView(slider(100, (Prefs.light(this) * 100).toInt()) { p, _ -> Prefs.setLight(this, p / 100f); preview.light.strength = p / 100f; glint() })
            c.addView(label("Dra till noll om du vill skriva helt utan ljus.", 13f, fg2))
        }
        card { c ->
            c.addView(label("Utseende", 16f, fg, true))
            c.addView(choice(listOf("Auto", "Ljust", "Mörkt"), Prefs.appearance(this)) { Prefs.setAppearance(this, it); recreate() })
            c.addView(label("Auto följer telefonens ljusa och mörka läge.", 13f, fg2).apply { setPadding(0, dp(10f), 0, 0) })
        }
        card { c ->
            c.addView(label("Ljusets färg", 16f, fg, true))
            c.addView(choice(listOf("Geminiblått", "Från hemskärmen"), if (Prefs.lightFromWall(this)) 1 else 0) {
                Prefs.setLightFromWall(this, it == 1); Pal.refresh(this); refreshPreview(); lit(); show(section, false)
            })
            if (Prefs.lightFromWall(this)) c.addView(label(Pal.status + "\n" + Pal.homeDiag(this), 12.5f, fg2).apply { setPadding(0, dp(10f), 0, 0) })
        }
        screenCard()
    }

    private fun typingSection() {
        card { c ->
            c.addView(toggle("Ordförslag", null, Prefs.suggest(this)) { Prefs.setSuggest(this, it) })
            c.addView(toggle("Rätta automatiskt", "Backsteg ångrar rättningen", Prefs.autocorrect(this)) { Prefs.setAutocorrect(this, it) })
            c.addView(toggle("Lär sig hur du trycker", "Flyttar träffytan efter din tumme", Prefs.precision(this)) { Prefs.setPrecision(this, it) })
            c.addView(toggle("Sifferrad överst", null, Prefs.numberRow(this)) { Prefs.setNumberRow(this, it); refreshPreview() })
            c.addView(toggle("Förstora bokstaven", "Visar den i en droppe ovanför tummen", Prefs.popup(this)) { Prefs.setPopup(this, it); refreshPreview() })
            c.addView(toggle("Vibrera vid tryck", null, Prefs.haptic(this)) { Prefs.setHaptic(this, it) })
        }
        card { c ->
            c.addView(label("Prova på riktigt", 16f, fg, true))
            c.addView(field("Skriv något här…", ""))
        }
        card { c ->
            c.addView(label("Börja om", 16f, fg, true).apply { setPadding(0, 0, 0, dp(10f)) })
            c.addView(wrap(button("Glöm inlärda ord") { Dict.get(this).clearLearned(); toast("Inlärda ord borttagna") },
                button("Nollställ träffytan") { Prefs.setBias(this, 0f, 0.05f); toast("Nollställd") },
                button("Visa tipsen igen") { sp().edit().putInt("tipIdx", 0).apply(); toast("Tipsen visas nästa gång du öppnar tangentbordet") }))
        }
        card { c ->
            c.addView(label("Bra att kunna", 16f, fg, true))
            c.addView(label("Håll på eller dra på mellanslaget för att flytta markören åt alla håll. Håll på en bokstav för accenter och siffror. Håll på en ikon i verktygsraden för att ordna raden.", 14f, fg2).apply { setPadding(0, dp(6f), 0, 0) })
        }
    }

    private fun sizeSection() {
        card { c ->
            c.addView(label("Höjd och luft", 16f, fg, true))
            c.addView(slider(100, (Prefs.kbSize(this) * 100).toInt()) { p, done -> Prefs.setKbSize(this, p / 100f); preview.reloadSize(); if (done) lit() })
            c.addView(ends("Kompakt", "Luftigt"))
        }
        card { c ->
            c.addView(toggle("Rullande rader", "Två bokstavsrader i taget. Svep upp eller ner för att vrida.", Prefs.rollRows(this)) { Prefs.setRollRows(this, it); preview.requestLayout(); refreshPreview(); show(section, false) })
            if (Prefs.rollRows(this)) c.addView(toggle("Vrid själv", "Mot nästa troliga bokstav", Prefs.smartRoll(this)) { Prefs.setSmartRoll(this, it) })
        }
        card { c ->
            c.addView(toggle("Tumbåge", "Raderna böjer sig efter tummens svep", Prefs.arcGesture(this)) { Prefs.setArcGesture(this, it); preview.setArc(Prefs.arc(this)); show(section, false) })
            if (Prefs.arcGesture(this)) c.addView(slider(100, (Prefs.arc(this) * 100).toInt()) { p, _ -> Prefs.setArc(this, p / 100f); preview.setArc(p / 100f) })
        }
    }

    private fun handSection() {
        card { c ->
            c.addView(toggle("Enhandsläge", "Tangentbordet dockar mot tummen. Dra i kanten för bredd.", Prefs.oneHand(this)) { Prefs.setOneHand(this, it); recreate() })
            if (Prefs.oneHand(this)) c.addView(choice(listOf("Vänster", "Höger"), if (Prefs.oneSide(this) >= 0.5f) 1 else 0) { Prefs.setOneSide(this, it.toFloat()); recreate() })
        }
        card { c ->
            c.addView(label("Magnetzon", 16f, fg, true))
            c.addView(label("Tangenter långt bort glider närmare tummen du skriver med.", 14f, fg2).apply { setPadding(0, dp(4f), 0, 0) })
            c.addView(choice(listOf("Auto", "Höger", "Vänster", "Av"), Prefs.magnetHand(this)) { Prefs.setMagnetHand(this, it); preview.invalidate(); show(section, false) })
            if (Prefs.magnetHand(this) != 3) {
                c.addView(slider(100, (Prefs.magnetStrength(this) * 100).toInt()) { p, _ -> Prefs.setMagnetStrength(this, p / 100f); preview.invalidate() })
                c.addView(ends("Svag", "Stark"))
            }
            if (Prefs.magnetHand(this) == 0) c.addView(button("Lär om vilken hand") { Prefs.setHandOffsets(this, 0f, 0f); toast("Nollställd") }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10f) })
        }
    }

    private fun soundSection() {
        card { c ->
            c.addView(toggle("Ljud vid tryck", "Följer telefonens ljudläge", Prefs.sound(this)) { Prefs.setSound(this, it); if (it) Sounds.play(this, Sounds.KEY); show(section, false) })
            if (Prefs.sound(this)) {
                c.addView(chips(Sounds.styles.toList(), Prefs.soundStyle(this)) { Prefs.setSoundStyle(this, it); Sounds.play(this, Sounds.KEY); body.postDelayed({ Sounds.play(this, Sounds.SPACE) }, 140); show(section, false) })
                c.addView(slider(100, Prefs.soundVolume(this)) { p, done -> Prefs.setSoundVolume(this, p); if (done) Sounds.play(this, Sounds.KEY) })
                c.addView(ends("Tyst", "Högt"))
            }
        }
    }

    private fun geminiSection() {
        card { c ->
            c.addView(toggle("Visa Gemini-knappen", "Döljs alltid i lösenordsfält", Prefs.geminiButton(this)) { Prefs.setGeminiButton(this, it); preview.showGemini = it })
            c.addView(label("Din Gemini-nyckel", 16f, fg, true).apply { setPadding(0, dp(14f), 0, 0) })
            c.addView(field("Klistra in nyckeln", Prefs.geminiKey(this), true) { Prefs.setGeminiKey(this, it) })
            c.addView(button("Skaffa gratis nyckel") { open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/apikey"))) }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10f) })
            c.addView(label("Modell", 16f, fg, true).apply { setPadding(0, dp(16f), 0, 0) })
            c.addView(field("gemini-flash-lite-latest", Prefs.geminiModel(this), true) { Prefs.setGeminiModel(this, it) })
        }
        screenCard()
        card { c -> c.addView(label("Texten skickas till Google bara när du själv trycker på en Gemini-åtgärd. Allt annat du skriver stannar i telefonen.", 13.5f, fg2)) }
    }

    private fun clipSection() {
        card { c ->
            c.addView(toggle("Spara det du kopierar", "Lösenord och känsligt sparas aldrig", Prefs.clipHistory(this)) { Prefs.setClipHistory(this, it) })
            c.addView(label("Tryck på ett kort för att klistra in, svep bort det, eller håll på det för att fästa.", 14f, fg2).apply { setPadding(0, dp(6f), 0, dp(12f)) })
            c.addView(wrap(button(if (Shots.allowed(this)) "Skärmbilder visas" else "Visa skärmbilder") { if (!Shots.allowed(this)) askShots() },
                button("Rensa urklipp") { Clips.clearAll(this); toast("Rensat") }))
            if (!Shots.allowed(this)) { Shots.recent(this, 5); c.addView(label(Shots.diag, 12f, fg2).apply { setPadding(0, dp(8f), 0, 0) }) }
        }
    }

    /** One switch in Android's settings that screen reading and the home screen's colour both need. */
    private fun screenCard() = card { c ->
        val on = Backdrop.available()
        c.addView(label(if (on) "Läs skärmen är på" else "Läs skärmen", 16f, fg, true))
        c.addView(label("Behövs för svarsförslag, översättning av skärmen och ljus från hemskärmen. Tar en bild när du ber om det, och en liten bild av hemskärmen för färgen. Inget sparas.", 14f, fg2).apply { setPadding(0, dp(4f), 0, if (on) 0 else dp(12f)) })
        if (!on) c.addView(button("Slå på i Tillgänglighet") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
    }

    // ---- the live keyboard ---------------------------------------------------------------------
    private inner class PreviewListener : KeyboardView.Listener {
        override fun onText(s: String) { if (preview.shift == 1) preview.shift = 0 }
        override fun onDelete() {}
        override fun onEnter() {}
        override fun onSpace() {}
        override fun onCursor(steps: Int) {}
        override fun onSuggestion(s: String) {}
        override fun onEmoji(s: String) {}
        override fun onPaste() {}
        override fun onSettings() {}
        override fun onCycleLight() { Prefs.setLightFromWall(this@SettingsActivity, !Prefs.lightFromWall(this@SettingsActivity)); refreshPreview(); lit(); show(section, false) }
        override fun onHide() { preview.playEnter() }
        override fun onPickIme() {}
        override fun onModeChanged() {}
        override fun feedback(strong: Boolean) { if (Prefs.haptic(this@SettingsActivity)) preview.performHapticFeedback(if (strong) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.KEYBOARD_TAP) }
        override fun sound(kind: Int) = Sounds.play(this@SettingsActivity, kind)
        override fun onGemini() { preview.openGemini(listOf("Exempel" to "hej! vill du ses imorgon kanske vid sex, jag kan ta med fika")) }
        override fun geminiRun(action: Gemini.Action, text: String) { Gemini.run(this@SettingsActivity, action, text) { r, e -> preview.geminiResult(r, e) } }
        override fun geminiScreenTask(kind: String) { preview.geminiResult(null, "Öppna tangentbordet i en annan app för att läsa skärmen.") }
        override fun geminiApply(text: String, replace: Boolean, source: Int) {}
        override fun geminiCopy(text: String) {}
        override fun geminiScreen() {}
        override fun geminiTranslateScreen(lang: String) { startActivity(Intent(this@SettingsActivity, ScreenTranslateActivity::class.java).putExtra("lang", lang)) }
    }

    private fun refreshPreview() {
        preview.theme = t
        preview.showPopups = Prefs.popup(this); preview.showGemini = Prefs.geminiButton(this)
        preview.reloadSize()
    }
    /** A changed setting answers with light in the keyboard below. */
    private fun lit() { preview.light.flare(0.8f, 1200); preview.invalidate() }
    private fun glint() { preview.light.tap(preview.width * 0.5f, preview.height * 0.5f, 90f * d); preview.invalidate() }

    // ---- small UI pieces -----------------------------------------------------------------------
    private fun sp() = getSharedPreferences("glas", MODE_PRIVATE)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun open(i: Intent) { try { startActivity(i) } catch (_: Exception) { } }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(s: String, size: Float, col: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(col); typeface = if (bold) gsfMed else gsf; setLineSpacing(0f, 1.08f)
    }

    private fun glass(top: Int, bottom: Int, r: Float) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
        cornerRadius = r * d; setStroke(max1(d), line)
    }
    private fun max1(v: Float) = v.toInt().coerceAtLeast(1)

    private fun card(fillIn: (LinearLayout) -> Unit) {
        val c = column().apply { setPadding(dp(18f), dp(16f), dp(18f), dp(16f)); background = glass(tone(0xFF1E1F24.toInt(), 0xFFF3F5F9.toInt()), tone(0xFF16171B.toInt(), 0xFFEDF1F7.toInt()), 26f) }
        fillIn(c)
        body.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f) })
    }

    private fun pill(s: String, fill: Int, col: Int, onClick: (View) -> Unit) = label(s, 14.5f, col, true).apply {
        gravity = Gravity.CENTER; setPadding(dp(18f), 0, dp(18f), 0); maxLines = 1
        val base = GradientDrawable().apply { setColor(fill); cornerRadius = 24f * d; setStroke(max1(d), line) }
        background = RippleDrawable(ColorStateList.valueOf(tone(Color.WHITE.alpha(40), Color.BLACK.alpha(28))), LayerDrawable(arrayOf(base)), base)
        setOnClickListener(onClick)
    }

    private fun button(s: String, main: Boolean = false, onClick: () -> Unit) =
        pill(s, if (main) t.accent else tone(0xFF2A2B31.toInt(), Color.WHITE), if (main) t.accentText else fg) { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onClick() }
            .apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46f)) }

    /** Buttons under each other, so long Swedish labels never get cut. */
    private fun wrap(vararg v: View) = column().apply { v.forEachIndexed { i, b -> if (i > 0) (b.layoutParams as LinearLayout.LayoutParams).topMargin = dp(8f); addView(b) } }

    private fun choice(items: List<String>, sel: Int, onPick: (Int) -> Unit): View {
        val box = LinearLayout(this).apply {
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f)); background = GradientDrawable().apply { setColor(well); cornerRadius = 26f * d; setStroke(max1(d), line) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52f)).apply { topMargin = dp(12f) }
        }
        items.forEachIndexed { i, s ->
            box.addView(label(s, if (items.size > 4) 12.5f else 14f, if (i == sel) t.selText else fg2, true).apply {
                gravity = Gravity.CENTER; maxLines = 1
                if (i == sel) background = GradientDrawable().apply { setColor(t.sel); cornerRadius = 22f * d }
                setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onPick(i) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, if (items.size > 3) s.length + 4f else 1f))
        }
        return box
    }

    /** Many choices: a row to swipe through, opened at the one you have. */
    private fun chips(items: List<String>, sel: Int, onPick: (Int) -> Unit): View {
        val line = LinearLayout(this)
        items.forEachIndexed { i, s ->
            line.addView(pill(s, if (i == sel) t.sel else well, if (i == sel) t.selText else fg2) { it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onPick(i) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(46f)).apply { marginEnd = dp(8f) })
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(line); isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(dp(20f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) }
            post { line.getChildAt(sel)?.let { scrollTo(it.left - (width - it.width) / 2, 0) } }
        }
    }

    private fun slider(maxV: Int, value: Int, onChange: (Int, Boolean) -> Unit) = SeekBar(this).apply {
        max = maxV; progress = value; splitTrack = false
        progressTintList = ColorStateList.valueOf(t.lite); thumbTintList = ColorStateList.valueOf(t.lite)
        progressBackgroundTintList = ColorStateList.valueOf(tone(Color.WHITE.alpha(90), Color.BLACK.alpha(90)))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(6f) }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) onChange(p, false) }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) { onChange(sb.progress, true) }
        })
    }
    private fun ends(a: String, b: String) = LinearLayout(this).apply {
        addView(label(a, 13f, fg2), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(label(b, 13f, fg2))
        setPadding(dp(14f), 0, dp(14f), 0)
    }

    private fun toggle(title: String, sub: String?, on: Boolean, cb: (Boolean) -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(54f)
        val words = column().apply { addView(label(title, 16f, fg, true)); if (sub != null) addView(label(sub, 13.5f, fg2)) }
        addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(14f) })
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = Switch(this@SettingsActivity).apply {
            isChecked = on; contentDescription = title
            thumbTintList = ColorStateList(states, intArrayOf(tone(Color.WHITE, t.lite), tone(0xFFB9BBC2.toInt(), Color.WHITE)))
            trackTintList = ColorStateList(states, intArrayOf(t.lite, tone(0xFF6A6C74.toInt(), 0xFF8E929B.toInt())))
            setOnCheckedChangeListener { v, k -> v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); cb(k) }
        }
        addView(sw)
        setOnClickListener { sw.toggle() }
    }

    private fun field(hintText: String, value: String, plain: Boolean = false, onChange: (String) -> Unit = {}) = EditText(this).apply {
        hint = hintText; setText(value); setTextColor(fg); setHintTextColor(fg2); textSize = 15.5f; typeface = gsf
        background = GradientDrawable().apply { setColor(well); cornerRadius = 24f * d; setStroke(max1(d), line) }
        setPadding(dp(18f), dp(13f), dp(18f), dp(13f))
        if (plain) { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; isSingleLine = true }
        else inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        typeface = gsf   // Android switches to a monospace face for this input type
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) }
        addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) = onChange(e?.toString() ?: "")
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, n: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, n: Int) {}
        })
    }

    /** Asks for all photos; if Android only offers "selected", open the app's permission page instead. */
    private fun askShots() {
        if (Shots.partial(this) || (shouldShowRequestPermissionRationale(android.Manifest.permission.READ_MEDIA_IMAGES).not() && sp().getBoolean("askedShots", false))) {
            Toast.makeText(this, "Behörigheter → Foton och videor → Tillåt alla", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        } else {
            sp().edit().putBoolean("askedShots", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES), 77)
        }
    }
}
