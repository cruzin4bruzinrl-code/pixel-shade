package se.rob.glastangent

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** Setup, theme picker with a live glass preview, and options. */
class SettingsActivity : Activity() {

    private lateinit var list: LinearLayout
    private lateinit var preview: KeyboardView
    private lateinit var blurImg: ImageView
    private lateinit var status1: TextView
    private lateinit var status2: TextView
    private val d by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * d).toInt()
    private val night get() = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    private val fg get() = if (night) 0xFFE6E1E5.toInt() else 0xFF1C1B1F.toInt()
    private val fg2 get() = if (night) 0xFFC9C5CA.toInt() else 0xFF49454F.toInt()
    private val bg get() = if (night) 0xFF141218.toInt() else 0xFFF7F2FA.toInt()
    private val cardBg get() = if (night) 0xFF211F26.toInt() else Color.WHITE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pal.refresh(this)
        actionBar?.hide()
        window.statusBarColor = bg; window.navigationBarColor = bg
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(28f), dp(16f), dp(40f)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(list) })

        list.addView(label("Glastangent", 32f, fg))
        Crash.read(this)?.let { log ->
            list.addView(label("Senaste fel (skicka till Claude):\n$log", 11f, 0xFFE57373.toInt()).apply { setTextIsSelectable(true); setPadding(0, dp(8f), 0, 0) })
            list.addView(button("Rensa fel") { Crash.clear(this); recreate() })
        }
        list.addView(label("Ditt eget tangentbord med glas, delat läge och Gemini.", 14f, fg2).apply { setPadding(0, dp(6f), 0, dp(16f)) })

        card("Kom igång") { c ->
            status1 = label("", 15f, fg); status2 = label("", 15f, fg)
            c.addView(row(status1, button("Slå på") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }))
            c.addView(row(status2, button("Välj") { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }))
        }

        card("Tema") { c ->
            c.addView(buildPreview())
            val group = RadioGroup(this)
            Themes.names.forEachIndexed { i, n ->
                group.addView(RadioButton(this).apply {
                    id = 7000 + i; text = n + "\n" + Themes.hints[i]; textSize = 15f; setTextColor(fg)
                    setPadding(dp(8f), dp(8f), 0, dp(8f))
                })
            }
            group.check(7000 + Prefs.theme(this))
            group.setOnCheckedChangeListener { _, id -> Prefs.setTheme(this, id - 7000); refreshPreview() }
            c.addView(group)
            c.addView(switch("Pixel-temat följer bakgrundsbilden (som Gboard på Pixel)", Prefs.wallColors(this)) {
                Prefs.setWallColors(this, it); Pal.refresh(this); refreshPreview()
            })
            c.addView(label("Glasteman använder Androids riktiga fönsteroskärpa. Är oskärpa avstängd (t.ex. i energisparläge) blir bakgrunden täckande i stället.", 13f, fg2).apply { setPadding(0, dp(8f), 0, 0) })
        }

        card("Prova") { c ->
            c.addView(EditText(this).apply { hint = "Skriv något här…"; setTextColor(fg); setHintTextColor(fg2) })
        }

        card("Gemini") { c ->
            c.addView(label("Tryck på gnistan i verktygsraden. Gemini läser texten i fältet, din markering eller urklippet och kan förbättra, rätta, korta, översätta, föreslå svar m.m. Knappen Skärmen öppnar Gemini i Android för frågor om det som syns på skärmen.", 14f, fg2))
            c.addView(label("Din Gemini-nyckel (gratis):", 15f, fg).apply { setPadding(0, dp(12f), 0, 0) })
            c.addView(EditText(this).apply {
                setText(Prefs.geminiKey(this@SettingsActivity)); hint = "Klistra in API-nyckeln"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                setTextColor(fg); setHintTextColor(fg2); isSingleLine = true
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(e: android.text.Editable?) { Prefs.setGeminiKey(this@SettingsActivity, e?.toString() ?: "") }
                    override fun beforeTextChanged(a: CharSequence?, b: Int, c2: Int, d2: Int) {}
                    override fun onTextChanged(a: CharSequence?, b: Int, c2: Int, d2: Int) {}
                })
            })
            c.addView(button("Skaffa gratis nyckel") {
                try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/apikey"))) } catch (_: Exception) { }
            })
            c.addView(label("Modell:", 15f, fg).apply { setPadding(0, dp(10f), 0, 0) })
            c.addView(EditText(this).apply {
                setText(Prefs.geminiModel(this@SettingsActivity)); isSingleLine = true; setTextColor(fg)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(e: android.text.Editable?) { Prefs.setGeminiModel(this@SettingsActivity, e?.toString() ?: "") }
                    override fun beforeTextChanged(a: CharSequence?, b: Int, c2: Int, d2: Int) {}
                    override fun onTextChanged(a: CharSequence?, b: Int, c2: Int, d2: Int) {}
                })
            })
            c.addView(switch("Visa Gemini-knappen", Prefs.geminiButton(this)) { Prefs.setGeminiButton(this, it); preview.showGemini = it })
            c.addView(label("Integritet: Glastangent använder internet bara när du själv trycker på en Gemini-åtgärd. Då skickas bara den valda texten till Googles Gemini-tjänst. Allt annat du skriver stannar i telefonen. I lösenordsfält visas ingen Gemini-knapp.", 13f, fg2).apply { setPadding(0, dp(8f), 0, 0) })
        }

        card("Delat tangentbord") { c ->
            c.addView(label("Lägg båda tummarna mitt på tangentbordet och dra isär – halvorna följer tummarna tills du släpper. Dra ihop för att göra det helt igen.", 14f, fg2))
            c.addView(button("Gör helt igen") { Prefs.setSplit(this, 0f); recreate() })
        }

        card("Inställningar") { c ->
            c.addView(switch("Sifferrad överst", Prefs.numberRow(this)) { Prefs.setNumberRow(this, it); refreshPreview() })
            c.addView(switch("Ordförslag", Prefs.suggest(this)) { Prefs.setSuggest(this, it) })
            c.addView(switch("Förstora tangent vid tryck", Prefs.popup(this)) { Prefs.setPopup(this, it) })
            c.addView(switch("Vibration vid tangenttryck", Prefs.haptic(this)) { Prefs.setHaptic(this, it) })
            c.addView(switch("Ljud vid tangenttryck", Prefs.sound(this)) { Prefs.setSound(this, it) })
            c.addView(label("Tangenthöjd", 15f, fg).apply { setPadding(0, dp(12f), 0, 0) })
            val hg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            listOf("Låg", "Normal", "Hög").forEachIndexed { i, n ->
                hg.addView(RadioButton(this).apply { id = 7100 + i; text = n; setTextColor(fg) })
            }
            hg.check(7100 + Prefs.height(this))
            hg.setOnCheckedChangeListener { _, id -> Prefs.setHeight(this, id - 7100); preview.requestLayout(); refreshPreview() }
            c.addView(hg)
            c.addView(button("Glöm inlärda ord") { Dict.get(this).clearLearned(); Toast.makeText(this, "Inlärda ord borttagna", Toast.LENGTH_SHORT).show() }
                .apply { (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(12f) })
        }

        list.addView(label("Tips: dra isär tangentbordet med två tummar för att dela det. Håll inne mellanslag för att byta tangentbord, dra på mellanslag för att flytta markören, håll inne en bokstav för accenter och siffror. Paletten i verktygsraden byter tema direkt.", 13f, fg2)
            .apply { setPadding(dp(4f), dp(8f), dp(4f), 0) })
    }

    override fun onResume() {
        super.onResume()
        val imm = getSystemService(InputMethodManager::class.java)
        val mine = imm.enabledInputMethodList.any { it.packageName == packageName }
        val def = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(packageName) == true
        status1.text = (if (mine) "✓ " else "1. ") + "Slå på Glastangent"
        status2.text = (if (def) "✓ " else "2. ") + "Använd som tangentbord"
        refreshPreview()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) onResume()
    }

    // ---- preview: colourful "app" behind, blurred under the keyboard like the real window blur ----
    private val sample: Bitmap by lazy {
        val w = 540; val h = 700
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
            val c = Canvas(b)
            c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF5B8DEF.toInt(), 0xFFE96FB0.toInt(), Shader.TileMode.CLAMP) })
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            listOf(Triple(120f, 380f, 0xFFFFD166.toInt()), Triple(420f, 470f, 0xFF06D6A0.toInt()), Triple(260f, 610f, 0xFFFF6B6B.toInt()),
                Triple(80f, 640f, 0xFF8338EC.toInt()), Triple(470f, 650f, 0xFFFFFFFF.toInt())).forEach { (x, y, col) ->
                p.color = col; c.drawCircle(x, y, 70f, p)
            }
            p.color = Color.WHITE; p.textSize = 40f; p.typeface = Typeface.DEFAULT_BOLD
            c.drawText("Hej! Så här ser", 40f, 110f, p); c.drawText("glaset ut 👋", 40f, 160f, p)
        }
    }

    private fun buildPreview(): View {
        val frame = FrameLayout(this)
        frame.clipToOutline = true
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, 24f * d)
        }
        frame.addView(ImageView(this).apply { setImageBitmap(sample); scaleType = ImageView.ScaleType.CENTER_CROP },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val kbBox = FrameLayout(this).apply { clipChildren = true }
        blurImg = ImageView(this).apply { setImageBitmap(sample); scaleType = ImageView.ScaleType.CENTER_CROP }
        kbBox.addView(blurImg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        preview = KeyboardView(this, object : KeyboardView.Listener {
            override fun onText(s: String) { if (preview.shift == 1) preview.shift = 0 }
            override fun onDelete() {}
            override fun onEnter() {}
            override fun onSpace() {}
            override fun onCursor(steps: Int) {}
            override fun onSuggestion(s: String) {}
            override fun onEmoji(s: String) {}
            override fun onPaste() {}
            override fun onSettings() {}
            override fun onCycleTheme() { Prefs.setTheme(this@SettingsActivity, (Prefs.theme(this@SettingsActivity) + 1) % Themes.names.size); recreate() }
            override fun onHide() {}
            override fun onPickIme() {}
            override fun onModeChanged() {}
            override fun feedback(strong: Boolean) {}
            override fun onGemini() { preview.openGemini(listOf("Exempel" to "hej! vill du ses imorgon kanske vid sex, jag kan ta med fika")) }
            override fun geminiRun(action: Gemini.Action, text: String) { Gemini.run(this@SettingsActivity, action, text) { r, e -> preview.geminiResult(r, e) } }
            override fun geminiApply(text: String, replace: Boolean, source: Int) {}
            override fun geminiCopy(text: String) {}
            override fun geminiScreen() {}
            override fun geminiTranslateScreen(lang: String) {
                startActivity(Intent(this@SettingsActivity, ScreenTranslateActivity::class.java).putExtra("lang", lang))
            }
        })
        preview.drawBg = true
        preview.suggestions = listOf("Hej", "Hejsan", "Hallå")
        kbBox.addView(preview, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        frame.addView(kbBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { topMargin = dp(110f) })
        frame.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f) }
        return frame
    }

    private fun refreshPreview() {
        if (!::preview.isInitialized) return
        val t = Themes.get(this, Prefs.theme(this), true)
        preview.theme = t
        preview.showPopups = Prefs.popup(this)
        preview.relayout(); preview.requestLayout()
        val r = t.blurDp * d
        blurImg.setRenderEffect(if (r > 0) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null)
        blurImg.visibility = if (t.glass > 0) View.VISIBLE else View.INVISIBLE
        // the blurred copy must line up with the sharp picture above: shift it up by the visible part
        blurImg.post {
            val frameH = (blurImg.parent.parent as View).height
            val boxH = (blurImg.parent as View).height
            blurImg.translationY = 0f
            blurImg.layoutParams = (blurImg.layoutParams as FrameLayout.LayoutParams).apply { height = frameH; topMargin = -(frameH - boxH) }
        }
    }

    // ---- small UI helpers ----------------------------------------------------------------------
    private fun label(s: String, sp: Float, col: Int) = TextView(this).apply { text = s; textSize = sp; setTextColor(col) }

    private fun card(title: String, body: (LinearLayout) -> Unit) {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
            background = GradientDrawable().apply { setColor(cardBg); cornerRadius = 24f * d }
        }
        c.addView(label(title, 18f, fg).apply { setPadding(0, 0, 0, dp(10f)) })
        body(c)
        list.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f) })
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun row(left: View, right: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(right)
    }

    private fun switch(s: String, on: Boolean, cb: (Boolean) -> Unit) = Switch(this).apply {
        text = s; isChecked = on; textSize = 15f; setTextColor(fg)
        setPadding(0, dp(8f), 0, dp(8f))
        setOnCheckedChangeListener { _, v -> cb(v) }
    }
}
