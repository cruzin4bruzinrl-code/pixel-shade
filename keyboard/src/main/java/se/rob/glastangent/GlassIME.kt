package se.rob.glastangent

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import java.util.function.Consumer

class GlassIME : InputMethodService(), KeyboardView.Listener {

    private var kv: KeyboardView? = null
    private lateinit var dict: Dict
    private var info: EditorInfo? = null
    private var suggestOn = false
    private var learnOn = false
    private var autoCap = false
    private var autoSpace = false
    private var lastSpace = 0L
    private val wm by lazy { getSystemService(WindowManager::class.java) }
    private val blurListener = Consumer<Boolean> { applyTheme() }

    override fun onCreate() {
        // Translucent window theme: without windowIsTranslucent Android silently ignores the background blur.
        setTheme(R.style.ImeTheme)
        super.onCreate()
        dict = Dict.get(this)
        Crash.install(this)
        Pal.refresh(this)
        Pal.onChange = { applyTheme() }
        Thread { Sounds.preload(this) }.start()
        try { getSystemService(ClipboardManager::class.java).addPrimaryClipChangedListener(clipListener) } catch (_: Exception) { }
        try {
            android.app.WallpaperManager.getInstance(this).addOnColorsChangedListener({ colors, which -> if ((which and android.app.WallpaperManager.FLAG_SYSTEM) != 0) { Pal.refresh(this, colors); applyTheme() } },
                android.os.Handler(mainLooper))
        } catch (_: Exception) { }
        try { wm.addCrossWindowBlurEnabledListener(mainExecutor, blurListener) } catch (_: Exception) { }
    }

    override fun onDestroy() {
        try { getSystemService(ClipboardManager::class.java).removePrimaryClipChangedListener(clipListener) } catch (_: Exception) { }
        try { wm.removeCrossWindowBlurEnabledListener(blurListener) } catch (_: Exception) { }
        dict.save()
        super.onDestroy()
    }

    /** Never the big landscape "extract" editor: the keyboard stays a glass sheet over the app. */
    override fun onEvaluateFullscreenMode() = false

    override fun onCreateInputView(): View {
        val v = KeyboardView(this, this)
        v.setOnApplyWindowInsetsListener { view, ins ->
            (view as KeyboardView).navInset = ins.getInsets(WindowInsets.Type.navigationBars()).bottom
            ins
        }
        kv = v
        applyTheme()
        return v
    }

    private fun blurOk() = try { wm.isCrossWindowBlurEnabled } catch (_: Exception) { false }

    private val winBg = android.graphics.drawable.GradientDrawable().apply { setColor(Color.TRANSPARENT) }
    private val android.graphics.drawable.GradientDrawable.colorInt get() = color?.defaultColor ?: Color.TRANSPARENT
    private var bgAnim: android.animation.ValueAnimator? = null

    /** Window-level setup: translucent IME window, tint behind keys and nav bar, real background blur. */
    private fun applyTheme() {
        val t = Themes.get(this, Prefs.theme(this), blurOk())
        kv?.theme = t
        kv?.showPopups = Prefs.popup(this)
        kv?.showGemini = Prefs.geminiButton(this)
        val w = window?.window ?: return
        w.setFormat(PixelFormat.TRANSLUCENT)
        val rr = if (t.glass > 0) 26f * resources.displayMetrics.density else 0f
        winBg.cornerRadii = floatArrayOf(rr, rr, rr, rr, 0f, 0f, 0f, 0f)
        if (w.decorView.background !== winBg) { winBg.setColor(t.bg); w.setBackgroundDrawable(winBg) }
        // tint crossfades with the keys when the theme changes
        val from = winBg.colorInt
        if (from != t.bg) {
            bgAnim?.cancel()
            bgAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 280
                addUpdateListener { winBg.setColor(lerpColor(from, t.bg, it.animatedValue as Float)) }
                start()
            }
        }
        w.navigationBarColor = Color.TRANSPARENT
        w.isNavigationBarContrastEnforced = false
        val r = if (t.blurDp > 0 && blurOk()) (t.blurDp * resources.displayMetrics.density).toInt() else 0
        try { w.setBackgroundBlurRadius(r) } catch (_: Exception) { }
        // Light glass over light apps: dark navigation handle; dark themes: light handle.
        try {
            w.insetsController?.setSystemBarsAppearance(
                if (t.dark) 0 else android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        } catch (_: Exception) { }
    }

    override fun onStartInputView(ei: EditorInfo, restarting: Boolean) {
        super.onStartInputView(ei, restarting)
        // "Svara på …" from the screen translation: open straight into chat translation
        val sp0 = getSharedPreferences("glas", MODE_PRIVATE)
        val ls = sp0.getLong("liveStart", 0L)
        if (ls != 0L) {
            sp0.edit().remove("liveStart").apply()
            if (System.currentTimeMillis() - ls < 120_000) kv?.post {
                kv?.liveLang = Prefs.chatLang(this); kv?.livePreview = ""
                Local.fast("hej", Prefs.chatLang(this)) { _, _ -> }
            }
        }
        Pal.refresh(this)
        if (kv == null) setInputView(onCreateInputView())
        info = ei
        val v = kv ?: return
        val cls = ei.inputType and InputType.TYPE_MASK_CLASS
        val variation = ei.inputType and InputType.TYPE_MASK_VARIATION
        val password = cls == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        val numPassword = cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        v.email = cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        v.url = cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI
        v.mode = when (cls) {
            InputType.TYPE_CLASS_NUMBER -> KeyboardView.Mode.NUM
            InputType.TYPE_CLASS_PHONE -> KeyboardView.Mode.PHONE
            InputType.TYPE_CLASS_DATETIME -> KeyboardView.Mode.SYM
            else -> KeyboardView.Mode.LETTERS
        }
        val incognito = ei.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        suggestOn = Prefs.suggest(this) && cls == InputType.TYPE_CLASS_TEXT && !password && !v.email && !v.url
        learnOn = suggestOn && !incognito && !numPassword
        autoCap = cls == InputType.TYPE_CLASS_TEXT && ei.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0
        v.enterIcon = enterIconFor(ei)
        v.hasClip = clipText() != null
        captureClip()
        autoSpace = false
        applyTheme()
        v.showGemini = Prefs.geminiButton(this) && !password && !numPassword
        v.reloadSize()
        v.resetTransient()
        // moving to another app closes the translation (it was about that chat)
        if (kv?.liveLang != null && transPkg != null && ei.packageName != transPkg) stopTranslate()
        if (!restarting) {
            // F8: first-run tips, one per opening
            val sp1 = getSharedPreferences("glas", MODE_PRIVATE)
            val ti = sp1.getInt("tipIdx", 0)
            val tips = listOf("Håll på mellanslaget och dra – flytta markören", "Tryck på ⚙ för att ändra tangentbordets storlek", "Jordgloben översätter chatten åt dig")
            if (ti < tips.size) {
                sp1.edit().putInt("tipIdx", ti + 1).apply()
                v.tip = tips[ti]; v.postDelayed({ if (kv?.tip == tips[ti]) kv?.tip = null }, 7000)
            }
            // glass: stay invisible until the screen behind has been captured, then rise in once (no double entry)
            if (glassCapture()) { v.alpha = 0f; winBg.setColor(Color.TRANSPARENT) } else v.playEnter()
            offerRecent()
        }
        updateShift(); updateSuggestions()
    }

    /**
     * Glass needs to know what is really behind the keyboard: when it appears, it turns invisible for a
     * moment, the backdrop service takes one screenshot, then the keys rise in over the blurred copy.
     */
    private fun glassCapture() = Themes.get(this, Prefs.theme(this), blurOk()).glass > 0 && Backdrop.available()

    private fun captureBehind() {
        val v = kv ?: return
        if (!glassCapture()) { if (v.alpha < 1f) { v.alpha = 1f; v.playEnter() }; return }
        Backdrop.clear = null; Backdrop.frost = null
        bgAnim?.cancel()
        v.animate().cancel()
        v.alpha = 0f; winBg.setColor(Color.TRANSPARENT)
        var done = false
        val restore = {
            if (!done) {
                done = true
                val b = Backdrop.brightness
                if (b >= 0f) Themes.glassNight = b < 0.55f
                val th = Themes.get(this, Prefs.theme(this), blurOk())
                v.snapTheme = true; applyTheme(); v.snapTheme = false
                bgAnim?.cancel(); winBg.setColor(th.bg)
                v.animate().alpha(1f).setDuration(180).start()
                v.playEnter()
            }
        }
        v.postDelayed({ Backdrop.capture { restore() } }, 60)
        v.postDelayed({ restore() }, 800)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        kv?.saveBias()
        undoFix = null
        if (compose != null) composeCancel()
        kv?.calChip = null
        dict.save()
        kv?.suggestions = emptyList()
        if (kv?.mode in listOf(KeyboardView.Mode.GEMINI, KeyboardView.Mode.CLIP, KeyboardView.Mode.TOOLS)) kv?.mode = KeyboardView.Mode.LETTERS
    }

    override fun onUpdateSelection(os: Int, oe: Int, ns: Int, ne: Int, cs: Int, ce: Int) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce)
        if (kv?.liveLang != null) scheduleLive()
        if (suggestOn) { kv?.removeCallbacks(calRun); kv?.postDelayed(calRun, 450) }
        updateShift(); updateSuggestions()
    }

    private fun enterIconFor(ei: EditorInfo): String {
        if (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return Ic.RETURN
        return when (ei.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> Ic.SEARCH
            EditorInfo.IME_ACTION_SEND -> Ic.SEND
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> Ic.GO
            EditorInfo.IME_ACTION_DONE -> Ic.DONE
            else -> Ic.RETURN
        }
    }

    private fun updateShift() {
        val v = kv ?: return
        if (v.mode != KeyboardView.Mode.LETTERS || v.shift == 2) return
        val ic = currentInputConnection ?: return
        val ei = info ?: return
        v.shift = if (autoCap && ic.getCursorCapsMode(ei.inputType) != 0) 1 else 0
    }

    private fun currentWord(): String {
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString() ?: return ""
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        return before.substring(i)
    }

    private fun updateSuggestions() {
        val v = kv ?: return
        if (!suggestOn || v.mode != KeyboardView.Mode.LETTERS) { v.suggestions = emptyList(); return }
        val w = currentWord()
        if (w.isEmpty()) { v.suggestions = emptyList(); v.hasClip = clipText() != null; return }
        val list = dict.suggest(w).map { matchCase(w, it) }.toMutableList()
        if (!dict.known(w) && list.none { it.equals(w, true) }) list.add(minOf(1, list.size), w)
        v.suggestions = list.take(3).ifEmpty { listOf(w) }
    }

    private fun matchCase(typed: String, s: String) = when {
        typed.length > 1 && typed.all { it.isUpperCase() } -> s.uppercase()
        typed.first().isUpperCase() -> s.replaceFirstChar { it.uppercase() }
        else -> s
    }

    private fun clipText(): String? = try {
        getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) { null }

    // ---- KeyboardView.Listener ---------------------------------------------------------------

    override fun onText(s: String) {
        if (composeKey(s)) return
        val ic = currentInputConnection ?: return
        kv?.recent = null
        if (s.length == 1 && s[0] in ".,!?" && kv?.mode == KeyboardView.Mode.LETTERS && !autoSpace) autocorrect(ic)
        else undoFix = null
        val v = kv
        if (autoSpace && s.length == 1 && s[0] in ".,?!:;)") {
            val b = ic.getTextBeforeCursor(1, 0)
            if (b == " ") ic.deleteSurroundingText(1, 0)
            ic.commitText(s + (if (s[0] in ".,?!:;") " " else ""), 1)
        } else {
            if (s.length == 1 && !s[0].isLetterOrDigit() && s != "'" && learnOn) currentWord().takeIf { it.isNotEmpty() }?.let { dict.learn(it) }
            ic.commitText(s, 1)
        }
        autoSpace = false
        if (v != null && v.shift == 1) v.shift = 0
        click()
    }

    override fun onDelete() {
        if (composeKey(null, delete = true)) return
        val ic = currentInputConnection ?: return
        // backspace right after an autocorrection puts your own word back (and learns it)
        undoFix?.let { (orig, fix) ->
            undoFix = null
            val before = ic.getTextBeforeCursor(fix.length + 1, 0)?.toString()
            if (before == "$fix ") {
                ic.beginBatchEdit(); ic.deleteSurroundingText(fix.length + 1, 0); ic.commitText(orig, 1); ic.endBatchEdit()
                dict.learn(orig); dict.learn(orig)
                return
            }
        }
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) ic.commitText("", 1)
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        autoSpace = false
        click(AudioManager.FX_KEYPRESS_DELETE)
    }

    override fun onEnter() {
        if (compose != null) { composeSend(); return }
        // chat translation: send the translated text
        if (kv?.liveLang != null && liveReady && !kv!!.livePreview.isBlank()) {
            liveApply(); kv?.postDelayed({ doEnter() }, 60); return
        }
        doEnter()
    }

    private fun doEnter() {
        val ic = currentInputConnection ?: return
        val ei = info
        if (learnOn) currentWord().takeIf { it.isNotEmpty() }?.let { dict.learn(it) }
        val action = (ei?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noAction = ei == null || ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
            action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
        if (noAction) {
            val multi = ei != null && ei.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
            if (multi) ic.commitText("\n", 1) else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        } else ic.performEditorAction(action)
        autoSpace = false
        click(AudioManager.FX_KEYPRESS_RETURN)
    }

    override fun prior(): Map<Char, Float>? {
        if (!suggestOn) return null
        val w = currentWord()
        return dict.nextLetter(w)
    }

    /** Last autocorrection, so an immediate backspace can undo it. */
    private var undoFix: Pair<String, String>? = null

    private fun autocorrect(ic: android.view.inputmethod.InputConnection): Boolean {
        if (!Prefs.autocorrect(this) || !learnOn) return false
        val w = currentWord()
        val fix = dict.correct(w) ?: return false
        val shown = matchCase(w, fix)
        ic.beginBatchEdit()
        ic.deleteSurroundingText(w.length, 0)
        ic.commitText(shown, 1)
        ic.endBatchEdit()
        undoFix = w to shown
        return true
    }

    override fun onSpace() {
        if (composeKey(" ")) return
        val ic = currentInputConnection ?: return
        val fixed = kv?.mode == KeyboardView.Mode.LETTERS && autocorrect(ic)
        val now = System.currentTimeMillis()
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        if (now - lastSpace < 900 && before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit() && kv?.mode == KeyboardView.Mode.LETTERS) {
            ic.deleteSurroundingText(1, 0); ic.commitText(". ", 1); lastSpace = 0
        } else {
            if (learnOn && !fixed) currentWord().takeIf { it.isNotEmpty() }?.let { dict.learn(it) }
            ic.commitText(" ", 1); lastSpace = now
            if (!fixed) undoFix = null
        }
        autoSpace = false
        click(AudioManager.FX_KEYPRESS_SPACEBAR)
    }

    override fun clipPaste(text: String) { currentInputConnection?.commitText(text, 1); recentUsed() }

    /** Pastes a screenshot: straight into the field if the app takes images, otherwise onto the clipboard. */
    override fun clipPasteImage(uri: String) {
        recentUsed()
        val main = android.os.Handler(mainLooper)
        Thread {
            val share = Shots.shareable(this, uri)
            main.post {
                if (share == null) { android.widget.Toast.makeText(this, "Kunde inte läsa bilden", android.widget.Toast.LENGTH_SHORT).show(); return@post }
                val mimes = currentInputEditorInfo?.contentMimeTypes ?: emptyArray()
                val ok = mimes.any { android.content.ClipDescription.compareMimeTypes("image/png", it) }
                if (ok) {
                    val info = android.view.inputmethod.InputContentInfo(share, android.content.ClipDescription("Skärmbild", arrayOf("image/png")), null)
                    currentInputConnection?.commitContent(info, android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
                } else {
                    ignoreClip = true
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newUri(contentResolver, "Skärmbild", share))
                    android.widget.Toast.makeText(this, "Appen tar inte emot bilder här – bilden ligger i urklipp, håll inne i fältet och välj Klistra in", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private var ignoreClip = false
    private var lastOffered: Long
        get() = getSharedPreferences("glas", MODE_PRIVATE).getLong("lastOffered", 0L)
        set(v) { getSharedPreferences("glas", MODE_PRIVATE).edit().putLong("lastOffered", v).apply() }

    /** Offers what you just copied, or the screenshot you just took, when you tap into a field. */
    private fun offerRecent() {
        val v = kv ?: return
        captureClip()   // read what is on the clipboard right now, even if it was copied while we were asleep
        val now = System.currentTimeMillis()
        val seen = lastOffered
        val txt = Clips.latestText(this)?.takeIf { now - it.time < 300_000 && it.time > seen }
        val shot = Shots.recent(this, 1).firstOrNull()?.takeIf { now - it.time < 300_000 && it.time > seen }
        val pick = listOfNotNull(txt, shot).maxByOrNull { it.time }
        offering = pick?.time ?: 0L
        v.recent = pick?.let { KeyboardView.Recent(if (it.uri == null) it.text else null, it.uri) }
        // shown each time you open the keyboard for a few minutes; once used, or after 20 s on screen, it steps aside
        if (pick != null) { v.removeCallbacks(dropRecent); v.postDelayed(dropRecent, 20_000) }
    }
    private var offering = 0L
    private val dropRecent = Runnable { kv?.recent = null; if (offering > 0) lastOffered = offering }
    /** The top-row suggestion was used: don't offer it again. */
    fun recentUsed() { if (offering > 0) lastOffered = offering; offering = 0L }

    override fun onCursorV(steps: Int) {
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(code) }
        feedback()
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureClip()
        // copied while the keyboard is up: offer it in the top row right away
        if (kv?.isShown == true) { offerRecent(); kv?.clipChanged() }
    }

    override fun refreshClips() { captureClip() }

    // ---- size handle: the window is tall while dragging, but apps keep seeing the old keyboard top ----
    override fun onSizeDrag(active: Boolean) {
        bgAnim?.cancel()
        winBg.setColor(if (active) Color.TRANSPARENT else Themes.get(this, Prefs.theme(this), blurOk()).bg)
    }

    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val slack = kv?.sizeSlack() ?: 0
        if (slack > 0) {
            outInsets.contentTopInsets += slack
            outInsets.visibleTopInsets += slack
        }
    }

    // a new screenshot while the keyboard is open shows up in the top row at once
    private val shotObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            kv?.removeCallbacks(shotCheck); kv?.postDelayed(shotCheck, 700)
        }
    }
    private val shotCheck = Runnable { if (kv?.isShown == true) { offerRecent(); kv?.clipChanged() } }
    private var shotWatching = false
    private fun watchShots(on: Boolean) {
        if (on == shotWatching) return
        try {
            if (on) contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, shotObserver)
            else contentResolver.unregisterContentObserver(shotObserver)
            shotWatching = on
        } catch (_: Exception) { }
    }

    /** Back closes the keyboard with its own glide instead of vanishing. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val v = kv
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && isInputViewShown && v != null && v.isShown) {
            if (v.isPanelOpen()) { v.closePanel(); return true }
            if (!v.busyExit) v.playExit { requestHideSelf(0) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        watchShots(false)
    }

    /** Saves what was just copied into the history (skips items marked sensitive, like passwords). */
    private fun captureClip() {
        if (!Prefs.clipHistory(this)) return
        try {
            val cm = getSystemService(ClipboardManager::class.java)
            val clip = cm.primaryClip ?: return
            val ex = clip.description?.extras
            if (ex != null && (ex.getBoolean("android.content.extra.IS_SENSITIVE") || ex.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE))) return
            if (ignoreClip) { ignoreClip = false; return }
            if (clip.getItemAt(0)?.uri != null && clip.getItemAt(0)?.text == null) return
            val txt = clip.getItemAt(0)?.coerceToText(this)?.toString() ?: return
            // the clipboard is re-read every time a field opens: only count it as new when it really was copied again
            val stamp = clip.description?.timestamp ?: 0L
            // the clip's timestamp is wall-clock on this phone (older Androids used uptime): accept either, never the future
            val now = System.currentTimeMillis()
            val copiedAt = when {
                stamp <= 0 -> now
                stamp in (now - 400L * 86_400_000)..(now + 60_000) -> stamp
                else -> now - (android.os.SystemClock.elapsedRealtime() - stamp)
            }.coerceAtMost(now)
            val sp = getSharedPreferences("glas", MODE_PRIVATE)
            val key = "$stamp|${txt.hashCode()}"
            if (sp.getString("lastClipKey", "") == key) return
            sp.edit().putString("lastClipKey", key).apply()
            Clips.add(this, txt, if (copiedAt > 0) copiedAt else System.currentTimeMillis())
            kv?.hasClip = true
        } catch (_: Exception) { }
    }

    override fun onCursor(steps: Int) {
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(code) }
        feedback()
    }

    override fun onSuggestion(s: String) {
        val ic = currentInputConnection ?: return
        val w = currentWord()
        ic.beginBatchEdit()
        if (w.isNotEmpty()) ic.deleteSurroundingText(w.length, 0)
        ic.commitText("$s ", 1)
        ic.endBatchEdit()
        if (learnOn) dict.learn(s)
        autoSpace = true
        kv?.let { if (it.shift == 1) it.shift = 0 }
    }

    override fun onEmoji(s: String) {
        currentInputConnection?.commitText(s, 1)
        Prefs.addRecent(this, s)
    }

    override fun onPaste() { clipText()?.let { currentInputConnection?.commitText(it, 1) } }

    override fun onSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onSettings(askShots: Boolean) {
        requestHideSelf(0)
        startActivity(Intent(this, SettingsActivity::class.java).putExtra("askShots", askShots).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- Komponera: the strip becomes a prompt field; typing goes there until you send ----
    private var compose: StringBuilder? = null
    override fun composeStart() { compose = StringBuilder(); kv?.composeText = ""; kv?.shift = 1 }
    override fun composeCancel() { compose = null; kv?.composeText = null }
    override fun composeSend() {
        val p = compose?.toString()?.trim() ?: return
        if (p.isEmpty()) return
        compose = null; kv?.composeText = null
        kv?.geminiCompose(p)
    }
    private fun composeKey(s: String?, delete: Boolean = false): Boolean {
        val b = compose ?: return false
        if (delete) { if (b.isNotEmpty()) b.setLength(b.length - 1) } else if (s != null) b.append(s)
        kv?.composeText = b.toString()
        kv?.let { if (it.shift == 1) it.shift = 0 }
        return true
    }

    override fun onCycleTheme() {
        Prefs.setTheme(this, (Prefs.theme(this) + 1) % Themes.names.size)
        applyTheme()
        android.widget.Toast.makeText(this, Themes.names[Prefs.theme(this)], android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun onHide() = requestHideSelf(0)

    override fun onPickIme() { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }

    override fun onModeChanged() { updateShift(); updateSuggestions() }

    // ---- Gemini ------------------------------------------------------------------------------
    private var geminiSel = false
    private var geminiSources: List<Pair<String, String>> = emptyList()

    override fun onGemini() {
        val ic = currentInputConnection
        val list = ArrayList<Pair<String, String>>()
        val sel = ic?.getSelectedText(0)?.toString()
        geminiSel = !sel.isNullOrBlank()
        if (!sel.isNullOrBlank()) list += "Markering" to sel
        val field = fieldText()
        if (!field.isNullOrBlank() && field != sel) list += "Fältet" to field
        clipText()?.takeIf { it.isNotBlank() }?.let { list += "Urklipp" to it }
        geminiSources = list
        kv?.openGemini(list)
    }

    private fun fieldText(): String? {
        val ic = currentInputConnection ?: return null
        ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 8000 }, 0)?.text?.toString()
            ?.let { return it }
        val b = ic.getTextBeforeCursor(4000, 0)?.toString() ?: ""
        val a = ic.getTextAfterCursor(4000, 0)?.toString() ?: ""
        return b + a
    }

    override fun geminiRun(action: Gemini.Action, text: String) {
        val lang = action.lang
        // translation works without a key: on-device (ML Kit)
        if (lang != null && Prefs.geminiKey(this).isEmpty() && Local.supported(lang)) {
            Local.translate(listOf(text), lang, {}) { out, e -> kv?.geminiResult(out?.firstOrNull(), e) }
            return
        }
        Gemini.run(this, action, text) { r, e -> kv?.geminiResult(r, e) }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        // the blur only sticks once the window really exists: apply again now and right after
        applyTheme()
        captureBehind()
        watchShots(true)
    }

    override fun geminiApply(text: String, replace: Boolean, source: Int) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        if (replace && geminiSources.getOrNull(source)?.first == "Fältet") ic.performContextMenuAction(android.R.id.selectAll)
        ic.commitText(text, 1)
        ic.endBatchEdit()
    }

    override fun geminiCopy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Gemini", text))
    }

    // ---- Gemini reading the screen (needs the backdrop service; no screen-share dialog) ----
    override fun geminiScreenTask(kind: String) {
        val v = kv ?: return
        if (!Backdrop.available()) { v.geminiResult(null, "screenoff"); return }
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        Backdrop.fullShot { bmp ->
            if (bmp == null) { kv?.geminiResult(null, "Kunde inte läsa skärmen."); return@fullShot }
            // only what is above the keyboard
            val cut = loc[1].coerceIn(1, bmp.height)
            val top = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, cut)
            val sb = (resources.getDimensionPixelSize(resources.getIdentifier("status_bar_height", "dimen", "android")) * 1.1f).toInt()
            Local.read(top, sb) { found ->
                val text = found?.sortedBy { it.box.top }?.joinToString("\n") { it.text }.orEmpty()
                if (text.isBlank()) { kv?.geminiResult(null, "Hittade ingen text på skärmen."); return@read }
                if (kind == "reply") Gemini.replies(this, text) { list, err -> if (list != null) kv?.geminiReplies(list) else kv?.geminiResult(null, err) }
                else Gemini.run(this, Gemini.summary, text) { r, e -> kv?.geminiResult(r, e) }
            }
        }
    }

    override fun openA11y() {
        requestHideSelf(0)
        try { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
    }

    // ---- live chat translation: on-device, updates as you type ----
    private val liveRun = Runnable { runLive() }
    private var liveSeq = 0
    private var liveReady = false
    // ---- Översätt in one tap: read the chat, show their messages in Swedish, and translate what you write into their language ----
    override fun quickTranslate() {
        val v = kv ?: return
        if (v.liveLang != null || v.transItems != null) { stopTranslate(); return }
        transPkg = currentInputEditorInfo?.packageName
        v.transNote = null; v.transFrom = null; v.transItems = emptyList()
        v.liveLang = "?"; v.livePreview = ""; v.transPicking = false
        if (!Backdrop.available()) {
            v.transNote = "För att läsa chatten behöver Glastangent se skärmen (Tillgänglighet, en gång). Du kan redan skriva – det blir ${Prefs.chatLang(this).lowercase()}."
            return
        }
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        Backdrop.fullShot { bmp ->
            if (kv?.transItems == null) return@fullShot
            if (bmp == null) { kv?.transNote = "Kunde inte läsa skärmen just nu."; return@fullShot }
            val cut = loc[1].coerceIn(1, bmp.height)
            val top = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, cut)
            val sb = (bmp.height * 0.09f).toInt()     // skip the status bar and the chat header
            Local.read(top, sb) { found ->
                val w = top.width
                val all = found.orEmpty().filter { it.box.top > sb }.sortedBy { it.box.top }
                // their bubbles sit on the left, yours on the right
                val h = top.height
                val real = all.filter { b ->
                    val t = b.text.trim()
                    b.box.bottom < h * 0.9f &&                                        // not the text field at the bottom
                        !(t.length < 28 && (t.endsWith("…") || t.endsWith("...")))  // not a placeholder like "Meddelande …"
                }
                val theirs = real.filter { it.box.left < w * 0.3f && it.box.right < w * 0.88f }.ifEmpty { real }.takeLast(3)
                if (theirs.isEmpty()) { kv?.transNote = "Hittade ingen text i chatten."; return@read }
                val texts = theirs.map { it.text }
                Local.detect(texts.joinToString(" ")) { lang ->
                    kv?.transFrom = lang
                    if (kv?.liveLang != null) {
                        if (lang != null) { Prefs.setChatLang(this, lang); kv?.liveLang = lang; Local.fast("hej", lang) { _, _ -> }; scheduleLive() }
                        else { kv?.liveLang = "?"; kv?.livePreview = "" }   // not sure: ask, never guess
                    }
                    Local.translate(texts, "Svenska", { }) { out, err ->
                        if (kv?.transItems == null) return@translate
                        if (out == null) kv?.transNote = err ?: "Kunde inte översätta."
                        else kv?.transItems = texts.zip(out)
                    }
                }
            }
        }
    }

    private var transPkg: String? = null
    private fun stopTranslate() {
        kv?.transItems = null; kv?.transNote = null; kv?.transPicking = false
        kv?.liveLang = null; kv?.livePreview = ""
    }

    override fun fullScreenTranslate() { stopTranslate(); geminiTranslateScreen("Svenska") }

    override fun clipCopy(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("översättning", text))
    }

    override fun liveTranslateToggle() {
        val v = kv ?: return
        if (v.liveLang != null) { stopTranslate(); return }
        if (v.liveLang == null) {
            v.liveLang = Prefs.chatLang(this); v.livePreview = ""
            Local.fast("hej", v.liveLang!!) { _, _ -> }   // start the language pack now, so typing is instant
            scheduleLive()
        }
        else { v.liveLang = null; v.livePreview = "" }
    }
    override fun setChatLang(lang: String) {
        Prefs.setChatLang(this, lang)
        Local.fast("hej", lang) { _, _ -> }
        kv?.liveLang = lang; kv?.livePreview = ""; scheduleLive()
    }
    private fun scheduleLive() { kv?.removeCallbacks(liveRun); kv?.postDelayed(liveRun, 60) }
    private fun runLive() {
        val v = kv ?: return
        val lang = v.liveLang ?: return
        if (lang == "?") { v.livePreview = ""; liveReady = false; return }
        val txt = fieldText()?.trim().orEmpty()
        if (txt.isEmpty()) { v.livePreview = ""; return }
        val my = ++liveSeq
        Local.fast(txt, lang) { out, note ->
            if (my != liveSeq || kv?.liveLang == null) return@fast
            liveReady = out != null
            kv?.liveIsNote = out == null
            kv?.livePreview = out ?: note ?: ""
        }
    }
    /** Replaces what you wrote with the translation. */
    override fun liveApply() {
        val v = kv ?: return
        val p = v.livePreview
        if (p.isBlank() || !liveReady) return
        val ic = currentInputConnection ?: return
        // replace exactly what is in the field (select-all is ignored by some chat apps)
        val b = ic.getTextBeforeCursor(8000, 0)?.length ?: 0
        val a = ic.getTextAfterCursor(8000, 0)?.length ?: 0
        ic.beginBatchEdit()
        ic.finishComposingText()
        ic.deleteSurroundingText(b, a)
        ic.commitText(p, 1)
        ic.endBatchEdit()
        liveSeq++; liveReady = false
        v.livePreview = ""
    }

    // ---- calendar chip ----
    private val calRun = Runnable { checkDate() }
    private var calDismissed = ""
    private fun checkDate() {
        val txt = fieldText()?.takeLast(300).orEmpty()
        val hit = if (txt.length >= 3) DateFind.find(txt) else null
        kv?.calChip = hit?.takeIf { it.label != calDismissed }
    }
    override fun addToCalendar(hit: DateFind.Hit) {
        calDismissed = hit.label
        val title = fieldText()?.trim()?.take(80).orEmpty().ifEmpty { "Händelse" }
        requestHideSelf(0)
        try {
            startActivity(Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, hit.start.timeInMillis)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, hit.start.timeInMillis + 3_600_000)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, !hit.hasTime)
                .putExtra(android.provider.CalendarContract.Events.TITLE, title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { android.widget.Toast.makeText(this, "Hittade ingen kalenderapp", android.widget.Toast.LENGTH_SHORT).show() }
    }

    override fun geminiScanScreen() {
        requestHideSelf(0)
        try { startActivity(Intent(this, ScreenTranslateActivity::class.java).putExtra("mode", "copy").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { Crash.log(this, "scanScreen", e) }
    }

    override fun geminiTranslateScreen(lang: String) {
        requestHideSelf(0)
        try { startActivity(Intent(this, ScreenTranslateActivity::class.java).putExtra("lang", lang).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { Crash.log(this, "translateScreen", e) }
    }

    override fun geminiScreen() {
        // The keyboard may not read the rest of the screen; Android's assistant (Gemini) can.
        requestHideSelf(0)
        try { startActivity(Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) {
            try { startActivity(Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
        }
    }

    override fun feedback(strong: Boolean) {
        if (!Prefs.haptic(this)) return
        val v = kv
        if (v != null && !strong) { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING); return }
        try {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createPredefined(
                if (strong) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK))
        } catch (_: Exception) { }
    }

    @Suppress("UNUSED_PARAMETER") private fun click(fx: Int = 0) {}

    override fun sound(kind: Int) = Sounds.play(this, kind)

    @Suppress("unused") private val sdk = Build.VERSION.SDK_INT
}
