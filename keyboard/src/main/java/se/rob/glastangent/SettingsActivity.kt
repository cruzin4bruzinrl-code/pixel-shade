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
        if (intent?.getBooleanExtra("askShots", false) == true && !Shots.allowed(this)) askShots()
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
            c.addView(label("Färger: följer din hemskärmsbakgrund, som på Pixel", 15f, fg).apply { setPadding(0, dp(12f), 0, 0) })
            val src = RadioGroup(this)
            listOf("Från bakgrundsbilden (som Pixel)", "Egen färg", "One UI:s färgpalett").forEachIndexed { i, n ->
                src.addView(RadioButton(this).apply { id = 7300 + i; text = n; setTextColor(fg) })
            }
            src.check(7300 + Prefs.colorSource(this))
            src.setOnCheckedChangeListener { _, id -> Prefs.setColorSource(this, id - 7300); colorsChanged() }
            src.visibility = View.GONE   // colours always come from the wallpaper
            c.addView(src)
            colorStatus = label("", 13f, fg2)
            c.addView(colorStatus)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8f), 0, dp(4f)) }
            listOf(0xFF4C6EF5, 0xFF2E9E8F, 0xFF3A8F5B, 0xFF7E57C2, 0xFFE0567A, 0xFFD84343, 0xFFE8833A, 0xFFB08D57).forEach { col ->
                row.addView(View(this).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col.toInt()) }
                    setOnClickListener { Prefs.setCustomSeed(this@SettingsActivity, col.toInt()); Prefs.setColorSource(this@SettingsActivity, 1); src.check(7301); colorsChanged() }
                }, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginEnd = dp(8f) })
            }

            backdropStatus = label("", 14f, fg).apply { setPadding(0, dp(10f), 0, 0) }
            c.addView(backdropStatus)
            c.addView(button("Slå på riktig oskärpa (Tillgänglighet)") {
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { }
            })
            c.addView(label("One UI suddar inte ut det som ligger bakom tangentbord. Slå på \"Glastangent – glasbakgrund\" under Tillgänglighet → Installerade appar så tar tangentbordet en skärmbild när det öppnas och suddar ut den själv: kraftigt för frosted glass, lätt med ljusbrytning för liquid glass. Tjänsten kan inte läsa text eller knappar.", 13f, fg2))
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

        card("Urklipp och verktyg") { c ->
            c.addView(label("Allt du kopierar sparas som glaskort under urklippsikonen. Tryck för att klistra in, svep åt sidan för att ta bort, håll inne för att fästa. Lösenord och annat som markerats som känsligt sparas aldrig.\n\nHåll inne en ikon i verktygsraden för att ordna, lägga till eller ta bort verktyg.\n\nHåll inne eller dra på mellanslaget: tangentbordet blir en styrplatta och markören glider åt alla håll.", 14f, fg2))
            c.addView(switch("Spara urklippshistorik", Prefs.clipHistory(this)) { Prefs.setClipHistory(this, it) })
            c.addView(button(if (Shots.allowed(this)) "✓ Skärmbilder visas i urklipp" else if (Shots.partial(this)) "Visa ALLA skärmbilder (nu bara utvalda)" else "Visa mina skärmbilder i urklipp") {
                askShots()
            })
            Shots.recent(this, 5)
            c.addView(label("Skärmbilder: " + Shots.diag, 12f, fg2))
            c.addView(button("Visa tipsen igen") { getSharedPreferences("glas", MODE_PRIVATE).edit().putInt("tipIdx", 0).apply(); Toast.makeText(this, "Tipsen visas nästa gång du öppnar tangentbordet", Toast.LENGTH_SHORT).show() })
            c.addView(button("Rensa urklippshistorik") { Clips.clearAll(this); Toast.makeText(this, "Rensad", Toast.LENGTH_SHORT).show() })
        }

        card("Rullande rader") { c ->
            c.addView(label("Bokstäverna sitter på en trumma i 3D. Bara två rader vänds mot dig, så tangentbordet blir en rad lägre och allt hamnar närmare tummen. Svep upp eller ner på bokstäverna för att vrida trumman.", 14f, fg2))
            c.addView(switch("Rullande rader på", Prefs.rollRows(this)) { Prefs.setRollRows(this, it); preview.requestLayout(); refreshPreview() })
            c.addView(switch("Smart rullning (vrider sig själv mot nästa troliga bokstav)", Prefs.smartRoll(this)) { Prefs.setSmartRoll(this, it) })
        }

        card("Magnetzon och dropp") { c ->
            c.addView(label("Magnetzon: tangentbordet känner av vilken tumme du skriver med. Tangenterna långt bort glider mjukt närmare och de nära blir lite större. Med två tummar händer inget.\n\nDropp: dra nedåt i verktygsraden så sjunker hela tangentbordet ner mot tummen som en droppe. Dra upp eller tryck i den tomma ytan för att lyfta tillbaka det.", 14f, fg2))
            c.addView(label("Hand", 15f, fg).apply { setPadding(0, dp(10f), 0, 0) })
            val hg2 = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            listOf("Automatisk", "Höger", "Vänster", "Av").forEachIndexed { i, n -> hg2.addView(RadioButton(this).apply { id = 7500 + i; text = n; setTextColor(fg) }) }
            hg2.check(7500 + Prefs.magnetHand(this))
            hg2.setOnCheckedChangeListener { _, id -> Prefs.setMagnetHand(this, id - 7500); preview.invalidate() }
            c.addView(HorizontalScrollView(this).apply { addView(hg2) })
            c.addView(label("Styrka", 15f, fg).apply { setPadding(0, dp(8f), 0, 0) })
            c.addView(SeekBar(this).apply {
                max = 100; progress = (Prefs.magnetStrength(this@SettingsActivity) * 100).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { Prefs.setMagnetStrength(this@SettingsActivity, p / 100f); preview.invalidate() } }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            })
            c.addView(button("Lär om vilken hand") { Prefs.setHandOffsets(this, 0f, 0f); Toast.makeText(this, "Nollställd", Toast.LENGTH_SHORT).show() })
        }

        card("Enhandsläge") { c ->
            c.addView(label("Tryck på handen i tangentbordets verktygsrad. Tangentbordet krymper och dockar mot sidan där din tumme är. Pilen flyttar det till andra sidan, och du drar i kanten för att ändra bredden. Fyrkanten gör det fullbrett igen.", 14f, fg2))
            c.addView(switch("Enhandsläge på", Prefs.oneHand(this)) { Prefs.setOneHand(this, it); recreate() })
            val sideGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            listOf("Vänster hand", "Höger hand").forEachIndexed { i, n -> sideGroup.addView(RadioButton(this).apply { id = 7400 + i; text = n; setTextColor(fg) }) }
            sideGroup.check(if (Prefs.oneSide(this) >= 0.5f) 7401 else 7400)
            sideGroup.setOnCheckedChangeListener { _, id -> Prefs.setOneSide(this, if (id == 7401) 1f else 0f); recreate() }
            c.addView(sideGroup)
        }

        card("Tumbåge (test)") { c ->
            c.addView(switch("Aktivera gesten", Prefs.arcGesture(this)) { Prefs.setArcGesture(this, it); preview.setArc(Prefs.arc(this)) })
            c.addView(label("Lägg båda tummarna på tangentbordet och dra isär: raderna böjer sig mjukt som ett leende och följer tummarnas naturliga båge, så att mitten kommer närmare. Tangenterna behåller sin storlek. Dra ihop för att släta ut.", 14f, fg2))
            c.addView(label("Böjning", 15f, fg).apply { setPadding(0, dp(10f), 0, 0) })
            c.addView(SeekBar(this).apply {
                max = 100; progress = (Prefs.arc(this@SettingsActivity) * 100).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                        if (fromUser) { Prefs.setArc(this@SettingsActivity, p / 100f); preview.setArc(p / 100f) }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            })
        }

        card("Inställningar") { c ->
            c.addView(switch("Sifferrad överst", Prefs.numberRow(this)) { Prefs.setNumberRow(this, it); refreshPreview() })
            c.addView(switch("Ordförslag", Prefs.suggest(this)) { Prefs.setSuggest(this, it) })
            c.addView(switch("Autokorrigering (backsteg ångrar)", Prefs.autocorrect(this)) { Prefs.setAutocorrect(this, it) })
            c.addView(switch("Smart träffsäkerhet (lär sig hur du trycker)", Prefs.precision(this)) { Prefs.setPrecision(this, it) })
            c.addView(button("Nollställ inlärd träffpunkt") { Prefs.setBias(this, 0f, 0.05f); Toast.makeText(this, "Nollställd", Toast.LENGTH_SHORT).show() })
            c.addView(switch("Förstora tangent vid tryck", Prefs.popup(this)) { Prefs.setPopup(this, it) })
            c.addView(switch("Vibration vid tangenttryck", Prefs.haptic(this)) { Prefs.setHaptic(this, it) })
            c.addView(switch("Ljud vid tangenttryck", Prefs.sound(this)) { Prefs.setSound(this, it); if (it) Sounds.play(this, Sounds.KEY) })
            c.addView(label("Ljud", 15f, fg).apply { setPadding(0, dp(8f), 0, 0) })
            val sg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            Sounds.styles.forEachIndexed { i, n -> sg.addView(RadioButton(this).apply { id = 7200 + i; text = n; setTextColor(fg) }) }
            sg.check(7200 + Prefs.soundStyle(this))
            sg.setOnCheckedChangeListener { _, id -> Prefs.setSoundStyle(this, id - 7200); Sounds.play(this, Sounds.KEY)
                postDelayedSafe(140) { Sounds.play(this, Sounds.SPACE) } }
            c.addView(HorizontalScrollView(this).apply { addView(sg) })
            c.addView(label("Ljudvolym", 15f, fg).apply { setPadding(0, dp(8f), 0, 0) })
            c.addView(SeekBar(this).apply {
                max = 100; progress = Prefs.soundVolume(this@SettingsActivity)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) Prefs.setSoundVolume(this@SettingsActivity, p) }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) { Sounds.play(this@SettingsActivity, Sounds.KEY) }
                })
            })
            c.addView(label("Tips: högtalaren i tangentbordets verktygsrad öppnar volym och ljudval direkt medan du skriver.", 13f, fg2))
            c.addView(label("Ljudet följer telefonens läge: tyst eller vibration ger inget ljud.", 13f, fg2))
            c.addView(label("Tangenthöjd", 15f, fg).apply { setPadding(0, dp(12f), 0, 0) })
            val hg = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
            listOf("Låg", "Normal", "Hög").forEachIndexed { i, n ->
                hg.addView(RadioButton(this).apply { id = 7100 + i; text = n; setTextColor(fg) })
            }
            hg.check(7100 + Prefs.height(this))
            hg.setOnCheckedChangeListener { _, id -> Prefs.setHeight(this, id - 7100); preview.reloadSize(); preview.requestLayout(); refreshPreview() }
            c.addView(hg)
            c.addView(button("Glöm inlärda ord") { Dict.get(this).clearLearned(); Toast.makeText(this, "Inlärda ord borttagna", Toast.LENGTH_SHORT).show() }
                .apply { (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(12f) })
        }

        list.addView(label("Tips: dra isär tangentbordet med två tummar för att dela det. Håll inne mellanslag för att byta tangentbord, dra på mellanslag för att flytta markören, håll inne en bokstav för accenter och siffror. Paletten i verktygsraden byter tema direkt.", 13f, fg2)
            .apply { setPadding(dp(4f), dp(8f), dp(4f), 0) })
    }

    private lateinit var colorStatus: TextView
    private var backdropStatus: TextView? = null

    private fun colorsChanged() {
        Pal.refresh(this)
        val hex = Pal.shown?.let { String.format("#%06X", it and 0xFFFFFF) } ?: "—"
        if (::colorStatus.isInitialized) colorStatus.text = if (Pal.status.startsWith("Från")) "${Pal.status} · $hex" else "${Pal.status} · $hex" + "\n" + Pal.homeDiag(this) + (if (Pal.lastCandidates.isNotEmpty()) "\nBakgrundens färger: " + Pal.lastCandidates.joinToString(" ") { String.format("#%06X", it and 0xFFFFFF) } else "\nBakgrunden rapporterade inga färger")
        refreshPreview()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req != 42 || res != RESULT_OK) return
        val uri = data?.data ?: return
        val bmp = try { contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 }) } } catch (_: Exception) { null }
        val seed = bmp?.let { Pal.seedFromBitmap(it) }
        if (seed == null) { Toast.makeText(this, "Kunde inte läsa bilden", Toast.LENGTH_SHORT).show(); return }
        Prefs.setCustomSeed(this, seed); Prefs.setColorSource(this, 1); recreate()
    }

    override fun onResume() {
        super.onResume()
        val imm = getSystemService(InputMethodManager::class.java)
        val mine = imm.enabledInputMethodList.any { it.packageName == packageName }
        val def = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith(packageName) == true
        status1.text = (if (mine) "✓ " else "1. ") + "Slå på Glastangent"
        status2.text = (if (def) "✓ " else "2. ") + "Använd som tangentbord"
        colorsChanged()
        backdropStatus?.text = if (Backdrop.available()) "✓ Riktig oskärpa är på" else "Riktig oskärpa är av"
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
            override fun sound(kind: Int) = Sounds.play(this@SettingsActivity, kind)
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

    private fun postDelayedSafe(ms: Long, f: () -> Unit) = list.postDelayed({ f() }, ms)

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

    /** Asks for all photos; if Android only offers "selected", open the app's permission page instead. */
    private fun askShots() {
        if (Shots.partial(this) || (shouldShowRequestPermissionRationale(android.Manifest.permission.READ_MEDIA_IMAGES).not() &&
                getSharedPreferences("glas", MODE_PRIVATE).getBoolean("askedShots", false))) {
            Toast.makeText(this, "Behörigheter → Foton och videor → Tillåt alla", Toast.LENGTH_LONG).show()
            startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)))
        } else {
            getSharedPreferences("glas", MODE_PRIVATE).edit().putBoolean("askedShots", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES), 77)
        }
    }
}
