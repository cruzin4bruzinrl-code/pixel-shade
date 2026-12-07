package se.rob.glastangent

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.text.Layout as TextLayout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.pow

/**
 * The whole keyboard in one view: suggestion strip / toolbar, keys, key preview, accent popup,
 * emoji page and the Gemini panel. Everything is drawn here and animated per frame, so nothing
 * jumps: presses fade in and out, layouts crossfade, the keyboard rises in row by row, themes blend,
 * and the split keyboard follows your thumbs.
 */
@SuppressLint("ViewConstructor")
class KeyboardView(ctx: Context, private val l: Listener) : View(ctx) {

    interface Listener {
        fun onText(s: String)
        fun onDelete()
        fun onEnter()
        fun onSpace()
        fun onCursor(steps: Int)
        fun onSuggestion(s: String)
        fun onEmoji(s: String)
        fun onPaste()
        fun onSettings()
        fun onSettings(askShots: Boolean) { onSettings() }
        fun onCycleTheme()
        fun onHide()
        fun onPickIme()
        fun onModeChanged()
        fun onGemini()
        fun feedback(strong: Boolean = false)
        fun sound(kind: Int) {}
        /** Next-letter probabilities for the word being typed (for precise key detection). */
        fun prior(): Map<Char, Float>? = null
        fun clipPaste(text: String) {}
        fun clipPasteImage(uri: String) {}
        fun composeStart() {}
        fun geminiScanScreen() {}
        /** "reply" or "summary": read the screen and let Gemini work on it. */
        fun geminiScreenTask(kind: String) {}
        fun liveTranslateToggle() {}
        fun refreshClips() {}
        fun onSizeDrag(active: Boolean) {}
        fun quickTranslate() {}
        fun clipCopy(text: String) {}
        fun fullScreenTranslate() {}
        fun liveApply() {}
        fun setChatLang(lang: String) {}
        fun addToCalendar(hit: DateFind.Hit) {}
        fun openA11y() {}
        fun composeSend() {}
        fun composeCancel() {}
        fun onCursorV(steps: Int) {}
        // Gemini panel
        fun geminiRun(action: Gemini.Action, text: String)
        fun geminiApply(text: String, replace: Boolean, source: Int)
        fun geminiCopy(text: String)
        fun geminiScreen()
        fun geminiTranslateScreen(lang: String)
    }

    enum class Mode { LETTERS, SYM, SYM2, NUM, PHONE, EMOJI, GEMINI, CLIP, TOOLS }

    // ---- state set by the IME --------------------------------------------------------------
    private var themeFrom: KbTheme? = null
    private var themeAt = 0L
    /** Set before a theme change to switch instantly (e.g. while the keyboard is still invisible). */
    var snapTheme = false
    var theme: KbTheme = Themes.get(ctx)
        set(v) {
            if (width > 0 && isShown && !snapTheme && alpha > 0.5f) { themeFrom = current(); themeAt = now() } else themeFrom = null
            field = v; invalidate()
        }
    var mode = Mode.LETTERS
        set(v) { if (field != v) { field = v; relayout(animate = width > 0); requestLayout() } }
    /** 0 off, 1 once, 2 caps lock */
    private var shiftAt = 0L
    private var shiftFrom = 0f
    var shift = 0
        set(v) { if (field != v) { shiftFrom = shiftLevel(); shiftAt = now(); field = v; invalidate() } }
    var enterIcon = Ic.RETURN
        set(v) { if (field != v) { field = v; relayout() } }
    var email = false
    var url = false
    private var oldSuggestions: List<String> = emptyList()
    private var stripAt = 0L
    var suggestions: List<String> = emptyList()
        set(v) { if (field != v) { oldSuggestions = field; stripAt = now(); field = v; invalidate() } }
    var hasClip = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var showGemini = true
        set(v) { if (field != v) { field = v; invalidate() } }
    var navInset = 0
        set(v) { if (field != v) { field = v; requestLayout() } }
    var showPopups = true
    /** Something you just copied or a screenshot you just took, offered in the toolbar for pasting. */
    class Recent(val text: String?, val uri: String?)
    private var recentAt = 0L
    var recent: Recent? = null
        set(v) { if (field !== v) { field = v; recentAt = now(); stripAt = now(); invalidate() } }
    /** The IME draws the tint on its window (so it also covers the nav bar); the settings preview draws it here. */
    var drawBg = false

    internal val d = resources.displayMetrics.density
    internal fun dp(v: Float) = v * d
    private fun now() = SystemClock.uptimeMillis()
    private fun prog(t0: Long, dur: Int): Float = if (t0 == 0L) 1f else ((now() - t0).toFloat() / dur).coerceIn(0f, 1f)
    private fun ease(f: Float) = 1f - (1f - f).pow(3)
    private var animating = false

    // ---- paints ------------------------------------------------------------------------------
    internal val gsf = ResourcesCompat.getFont(ctx, R.font.gsf_regular) ?: Typeface.DEFAULT
    internal val gsfMed = ResourcesCompat.getFont(ctx, R.font.gsf_medium) ?: Typeface.DEFAULT_BOLD
    private val symO = ResourcesCompat.getFont(ctx, R.font.sym_outline) ?: Typeface.DEFAULT
    private val symF = ResourcesCompat.getFont(ctx, R.font.sym_filled) ?: Typeface.DEFAULT
    internal val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    internal val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val emojiPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val tmp = RectF()
    private val tmp2 = RectF()
    private val grain: Paint by lazy {
        val n = 96
        val px = IntArray(n * n)
        val rnd = java.util.Random(7)
        for (i in px.indices) { val v = rnd.nextInt(256); px[i] = Color.argb(rnd.nextInt(40), v, v, v) }
        Paint().apply { shader = BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    // ---- geometry ----------------------------------------------------------------------------
    internal class KR(val key: Key, val r: RectF, val row: Int) { var ang = 0f; var depth = 0f }
    private var keys = ArrayList<KR>()
    private var oldKeys: List<KR> = emptyList()
    private var modeAt = 0L
    private var layout: Layout = Layouts.letters(false, false, false, Ic.RETURN)
    internal val stripH get() = dp(46f)
    // size: one value drives both key height and the space between keys, so the whole board breathes together
    private var sizeLive = -1f
    private fun kbSize() = if (sizeLive >= 0f) sizeLive else Prefs.kbSize(context).also { sizeLive = it }
    internal val rowH get() = dp(46f + 22f * kbSize())
    internal val side get() = dp(4f)
    private val gapScale get() = 0.55f + 0.95f * kbSize()
    private val gapX get() = dp(3f) * gapScale
    private val gapY get() = dp(4.5f) * gapScale
    fun reloadSize() {
        sizeLive = -1f
        if (!dropDrag && !dropSim) { dropP = Prefs.dropLevel(context); dropTarget = dropP; dropStartH = dropP }
        requestLayout(); relayout()
    }

    // grab handle at the top of the keyboard: drag up = bigger and airier, down = smaller and tighter
    private var sizeDrag = false
    private var sizeY0 = 0f
    private var size0 = 0f
    private var sizeAt = 0L
    private var lastSizeTick = 0
    private fun sizeHandleHit(x: Float, y: Float) = false
    private fun sizeTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!sizeHandleHit(e.x, e.y)) return false
                sizeDrag = true; sizeY0 = e.rawY; size0 = kbSize(); sizeAt = now(); lastSizeTick = (size0 * 10).toInt()
                // grow the window once to the largest size; the app keeps its place, nothing jumps while dragging
                dragStartH = contentH().toInt()
                sizeLive = 1f; dragWinH = contentH().toInt(); sizeLive = size0
                l.onSizeDrag(true); requestLayout()
                l.feedback(); invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!sizeDrag) return false
                // the board grows by roughly the distance you drag (4 rows share it)
                val ns = (size0 + (sizeY0 - e.rawY) / dp(22f * letterRows())).coerceIn(0f, 1f)
                if (abs(ns - sizeLive) > 0.002f) {
                    sizeLive = ns
                    val tick = (ns * 10).toInt(); if (tick != lastSizeTick) { lastSizeTick = tick; l.feedback() }
                    relayout(); invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!sizeDrag) return false
                sizeDrag = false; sizeAt = now(); Prefs.setKbSize(context, kbSize())
                dragWinH = 0; dragStartH = 0
                l.onSizeDrag(false); requestLayout(); relayout()
                l.feedback(); invalidate(); return true
            }
        }
        return sizeDrag
    }

    private fun drawSizeHandle(c: Canvas) {
        if (panelMode()) return
        val k = if (dropDrag) 1f else 1f - ease(prog(sizeAt, 300))
        if (k > 0f && !sizeDrag && k < 1f) animating = true
        val w = dp(36f) + dp(24f) * k; val hh = dp(4f) + dp(1.5f) * k
        fill.color = (if (k > 0.01f) lerpColor(t.hint.alpha(110), t.accent, k) else t.hint.alpha(110))
        c.drawRoundRect(width / 2f - w / 2, dp(5f), width / 2f + w / 2, dp(5f) + hh, hh / 2, hh / 2, fill)
        if (sizeDrag) {
            text.typeface = gsfMed; text.textSize = dp(12f); text.color = t.hint
            val lab = if (kbSize() < 0.33f) "Kompakt" else if (kbSize() < 0.66f) "Normal" else "Luftig"
            val lw = text.measureText(lab) + dp(24f)
            fill.color = t.accent; c.drawRoundRect(width / 2f - lw / 2, dp(14f), width / 2f + lw / 2, dp(38f), dp(12f), dp(12f), fill)
            text.color = t.accentText
            c.drawText(lab, width / 2f, dp(30.5f), text)
        }
    }
    private fun letterRows() = if (rollOn()) 3 else if (Prefs.numberRow(context)) 5 else 4

    // Rolling rows: the three letter rows sit on a 3D drum; two face you, swipe (or let it roll itself) to turn it
    private fun rollOn() = Prefs.rollRows(context) && !landscape()
    private var rollPos = 1f            // 1 = top two rows (qwerty + asdf), 0 = bottom two (asdf + zxcv)
    private var rolling = false
    private var rollStart = 0f
    private var rollY0 = 0f
    private var rollAnim: ValueAnimator? = null
    private fun rollTo(target: Float) {
        if (abs(rollPos - target) < 0.01f) return
        rollAnim?.cancel()
        rollAnim = ValueAnimator.ofFloat(rollPos, target).apply {
            duration = 280; interpolator = OvershootInterpolator(1.4f)
            addUpdateListener { rollPos = it.animatedValue as Float; relayout() }
            start()
        }
        l.feedback()
    }
    /** After each letter: if the likeliest next letters sit on the hidden row, turn the drum toward them. */
    private fun smartRoll() {
        if (!rollOn() || mode != Mode.LETTERS || !Prefs.smartRoll(context)) return
        val pr = l.prior() ?: return
        val top = "qwertyuiopå".sumOf { (pr[it] ?: 0f).toDouble() }
        val bottom = "zxcvbnm".sumOf { (pr[it] ?: 0f).toDouble() }
        if (rollPos > 0.5f && bottom > 0.42 && bottom > top * 1.4) rollTo(0f)
        else if (rollPos < 0.5f && top > 0.42 && top > bottom * 1.3) rollTo(1f)
    }
    internal val keysTop get() = stripH
    internal val keysH get() = letterRows() * rowH

    // One-handed mode: the keyboard narrows and docks to the side your thumb is on.
    private var oneP = -1f          // 0 = full width, 1 = one-handed (animated)
    private var sideP = 1f          // 0 = docked left, 1 = docked right (animated)
    private var oneScale = 0.8f
    private var oneAnim: ValueAnimator? = null
    private fun initOne() { if (oneP < 0f) { oneP = if (Prefs.oneHand(context)) 1f else 0f; sideP = Prefs.oneSide(context); oneScale = Prefs.oneScale(context) } }
    private fun landscape() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    internal fun kbW(): Float { initOne(); val w = width.toFloat(); val p = if (landscape()) 0f else oneP; return w - w * (1f - oneScale) * p }
    internal val kbL get() = (width - kbW()) * sideP
    internal val kbR get() = kbL + kbW()
    private fun oneOn() = oneP > 0.5f && !landscape()

    private fun animOne(toP: Float, toSide: Float) {
        oneAnim?.cancel()
        val p0 = oneP; val s0 = sideP
        oneAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420; interpolator = OvershootInterpolator(0.9f)
            addUpdateListener { val f = it.animatedValue as Float
                oneP = (p0 + (toP - p0) * f).coerceIn(0f, 1.05f); sideP = (s0 + (toSide - s0) * f).coerceIn(-0.05f, 1.05f); relayout() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { oneP = toP; sideP = toSide; relayout() }
            })
            start()
        }
        Prefs.setOneHand(context, toP > 0.5f); Prefs.setOneSide(context, toSide)
        l.feedback(true)
    }

    // Magnetic thumb zone (signed: + right thumb, − left thumb), eased toward its target every frame
    private var magCur = 0f
    private var offL = Float.NaN
    private var offR = Float.NaN
    private fun magTarget(): Float {
        if (landscape()) return 0f
        val st = Prefs.magnetStrength(context)
        return when (Prefs.magnetHand(context)) {
            1 -> st; 2 -> -st; 3 -> 0f
            else -> { if (offL.isNaN()) { offL = Prefs.offL(context); offR = Prefs.offR(context) }
                ((offL + offR) * 5f).coerceIn(-1f, 1f) * st }
        }
    }

    // Drop keyboard: pull it down from the top and it sinks toward your thumb like a droplet (spring physics)
    private var dropP = 0f
    private var dropV = 0f
    private var dropTarget = 0f
    private var dropSim = false
    private var lastSimT = 0L
    private var dropDrag = false
    private var lifting = false
    private var stripTouch = false
    private var stripDownY = 0f
    private var dropStart = 0f
    private var lastDragY = 0f
    private var lastDragT = 0L
    private val dropM = Matrix()
    private val dropInv = Matrix()
    private fun dropRight() = if (oneOn()) sideP >= 0.5f else when (Prefs.magnetHand(context)) { 2 -> false; 1 -> true; else -> magCur >= 0f }
    private fun updateDropMatrix() {
        val s0 = 1f - 0.25f * dropP
        val st = (dropV * 0.05f).coerceIn(-0.08f, 0.08f)       // droplet stretch from the motion
        val px = width / 2f   // shrinks evenly toward the middle
        val py = keysTop + keysH
        dropM.reset(); dropM.setScale(s0 * (1f - st), s0 * (1f + st), px, py)
        dropM.invert(dropInv)
    }
    private fun animateDrop(target: Float) {
        dropTarget = target; dropSim = true; lastSimT = now(); l.feedback(true); invalidate()
    }
    private fun stepDrop() {
        if (!dropSim) return
        val t1 = now(); val dt = ((t1 - lastSimT) / 1000f).coerceIn(0f, 0.033f); lastSimT = t1
        val k = 230f; val damp = 15f
        dropV += (-k * (dropP - dropTarget) - damp * dropV) * dt
        dropP += dropV * dt
        if (abs(dropP - dropTarget) < 0.002f && abs(dropV) < 0.02f) {
            dropP = dropTarget; dropV = 0f; dropSim = false
            if (dragWinH > 0) post { dragWinH = 0; dragStartH = 0; dropStartH = dropP; l.onSizeDrag(false); requestLayout() }
        }
        animating = true
    }

    // Tumbåge: rows bend into a gentle smile that follows both thumbs' natural sweep
    private var arc = -1f
    private var arcCommitted = -1f
    private val arcMax get() = dp(30f)
    private fun arcNow(): Float { if (arc < 0f) { arc = Prefs.arc(context); arcCommitted = arc }; return arc }
    private fun arcRoom() = (if (arcCommitted < 0f) Prefs.arc(context).also { arcCommitted = it } else arcCommitted) * arcMax

    // (old split keyboard, kept at zero)
    private var gap = -1f
    private fun splittable() = mode == Mode.LETTERS || mode == Mode.SYM || mode == Mode.SYM2
    /** Keys stay at least ~78 % of their normal width in portrait (landscape allows a wider split). */
    private fun maxGap() = width * (if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) 0.4f else 0.22f)

    private fun contentH() = cardH() + stripH + keysH + arcRoom() + dp(6f) + navInset
    /** How much of the window top the shrunken (dropped) board leaves empty: we give it back to the app. */
    private fun dropShift(p: Float) = (keysTop + keysH) * 0.25f * p.coerceIn(0f, 1f)
    private fun fittedH() = if (panelMode()) contentH() else contentH() - dropShift(if (dropDrag || dropSim) dropStartH else dropP)
    /** The grip: its own thin band above everything, so resizing never presses a tool by mistake. */
    private val gripH get() = 0f   // F1: no grip any more – size lives in the settings button
    private var dropStartH = 0f
    private var dropRaw0 = 0f
    /** While the size handle is held the window stays at its tallest; the board is drawn at its live size at the bottom. */
    private var dragWinH = 0
    private var dragStartH = 0
    /** Extra window height above the board that the app should ignore (0 when not resizing). */
    fun sizeSlack() = if (dragWinH > 0) dragWinH - dragStartH else 0

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        setMeasuredDimension(w, if (dragWinH > 0) dragWinH else fittedH().toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        gap = 0f
        relayout()
    }

    fun relayout(animate: Boolean = false) {
        if (animate) { oldKeys = keys; modeAt = now() }
        layout = when (mode) {
            Mode.LETTERS, Mode.EMOJI, Mode.GEMINI, Mode.CLIP, Mode.TOOLS -> Layouts.letters(Prefs.numberRow(context) && !rollOn(), email, url, enterIcon)
            Mode.SYM -> Layouts.symbols(enterIcon)
            Mode.SYM2 -> Layouts.symbols2(enterIcon)
            Mode.NUM -> Layouts.numpad(false, enterIcon)
            Mode.PHONE -> Layouts.numpad(true, enterIcon)
        }
        val out = ArrayList<KR>()
        if (width == 0) { keys = out; return }
        gap = 0f
        when (mode) {
            Mode.EMOJI -> layoutEmoji(out)
            Mode.GEMINI, Mode.CLIP, Mode.TOOLS -> {}
            else -> {
                val rows = layout.rows
                val a = if (splittable()) arcNow() else 0f
                // the extra room for the bend is reserved when the gesture ends; while dragging, rows give a little height
                val rh = ((keysH + arcRoom() - a * arcMax).coerceAtMost(keysH + arcRoom())) / rows.size
                val g = if (splittable()) gap.coerceIn(0f, maxGap()) else 0f
                val full = kbW() - 2 * side
                val halfU = layout.units / 2f
                val halfW = (full - g) / 2f
                val su = halfW / halfU
                val mg = if (splittable()) magCur else 0f
                val ma = abs(mg)
                // Magnetic thumb zone: a smooth, monotonic warp – far keys glide toward the thumb, near keys grow a little
                fun wx(f: Float): Float {
                    if (ma < 0.001f) return f
                    val a0 = 0.08f * ma; val pw = 1f + 0.5f * ma
                    return if (mg > 0f) a0 + (1f - a0) * f.pow(pw) else 1f - (a0 + (1f - a0) * (1f - f).pow(pw))
                }
                fun wy(f: Float): Float = if (ma < 0.001f) f else f.pow(1f + 0.28f * ma)
                val rowsTotal = rh * rows.size
                fun pos(u: Float) = if (g <= 0f) kbL + side + full * wx(u / layout.units)
                    else if (u <= halfU) side + u * su else side + halfW + g + (u - halfU) * su
                rows.forEachIndexed { ri, row ->
                    val units = row.sumOf { it.w.toDouble() }.toFloat()
                    var u = (layout.units - units) / 2f
                    val top = keysTop + rowsTotal * wy(ri.toFloat() / rows.size)
                    val bot = keysTop + rowsTotal * wy((ri + 1f) / rows.size)
                    row.forEach { k ->
                        val u0 = u; val u1 = u + k.w
                        if (g > 0f && u0 < halfU - 0.01f && u1 > halfU + 0.01f) {
                            out += KR(k, RectF(pos(u0), top, side + halfW, bot), ri)
                            out += KR(k, RectF(side + halfW + g, top, pos(u1), bot), ri)
                        } else out += KR(k, RectF(pos(u0), top, pos(u1), bot), ri)
                        u = u1
                    }
                }
                if (mode == Mode.LETTERS && rollOn()) {
                    val rhS = keysH / 3f
                    val mid = keysTop + rhS
                    val c25 = kotlin.math.cos(Math.toRadians(25.0)).toFloat()
                    val rr = rhS / (2f * kotlin.math.sin(Math.toRadians(25.0)).toFloat())
                    for (kr in out) {
                        if (kr.row >= 3) { kr.r.top = keysTop + 2 * rhS; kr.r.bottom = keysTop + 3 * rhS; continue }
                        val o = kr.row - (1f - rollPos)
                        val phi = Math.toRadians(((o - 0.5f) * 50f).toDouble())
                        val cv = kotlin.math.cos(phi).toFloat()
                        val cy = mid + rr * kotlin.math.sin(phi).toFloat()
                        val hk = rhS * cv.coerceAtLeast(0f) / c25
                        kr.r.top = cy - hk / 2; kr.r.bottom = cy + hk / 2
                        kr.depth = (1f - cv / c25).coerceIn(0f, 1f)
                    }
                    out.removeAll { it.row < 3 && it.r.height() < dp(4f) }
                }
                if (a > 0f) {
                    val cx = (kbL + kbR) / 2f; val half = kbW() / 2f
                    for (kr in out) {
                        val uu = ((kr.r.centerX() - cx) / half).coerceIn(-1f, 1f)
                        kr.r.offset(0f, a * arcMax * (1f - uu * uu))
                        val slope = -2f * a * arcMax * uu / half
                        kr.ang = Math.toDegrees(kotlin.math.atan(slope.toDouble())).toFloat() * (if (kr.key.t == T.SPACE) 0.4f else 1f)
                    }
                }
            }
        }
        keys = out
        invalidate()
    }

    // ---- entry / exit -------------------------------------------------------------------------
    private var enterAt = 0L
    private var exitAt = 0L
    fun playEnter() {
        enterAt = now(); exitAt = 0L; invalidate()
        for (ms in longArrayOf(60, 160, 320, 520, 760)) postDelayed({ invalidate() }, ms)
    }

    /** Called whenever the keyboard is shown: clears anything a previous session could have left half-done. */
    fun setArc(v: Float) { arc = v; arcCommitted = v; requestLayout(); relayout() }

    fun resetTransient() {
        removeCallbacks(longPress); removeCallbacks(repeat)
        exitAt = 0L; popup = null; ptrs.clear(); primary = -1; splitting = false
        oldKeys = emptyList(); presses.clear(); previewKR = null; pressedSlot = null; pressedEmoji = null
        themeFrom = null
        if (width > 0) relayout() else post { relayout() }
        invalidate()
    }
    fun playExit(then: () -> Unit) { if (exitAt != 0L) return; exitAt = now(); invalidate(); postDelayed({ then(); exitAt = 0L }, 200) }
    val busyExit get() = exitAt != 0L
    fun isPanelOpen() = panelMode()

    // ---- emoji page --------------------------------------------------------------------------
    // Emoji: one long scrolling sheet of every emoji, sections with headers, tabs that glide to a section
    private var emojiCat = 0
    private val emojiTabs = ArrayList<Pair<Int, RectF>>()
    private var emSections: List<Emoji.Section> = emptyList()
    private val emStart = ArrayList<Float>()
    private var emCols = 8
    private var emCell = 0f
    private var emCellH = 0f
    private val emArea = RectF()
    private var emContentH = 0f
    private var emScroll = 0f
    private var emVel = 0f
    private var emTarget = Float.NaN
    private var emLast = 0L
    private var emDownX = 0f; private var emDownY = 0f; private var emLastY = 0f; private var emLastT = 0L
    private var emScrolling = false
    private var emActive = false
    private var emTabX = Float.NaN
    private val emHeader get() = dp(30f)

    private fun layoutEmoji(out: ArrayList<KR>) {
        emojiTabs.clear()
        val bottomH = rowH
        emArea.set(kbL + side, keysTop, kbR - side, keysTop + keysH - bottomH)
        val recents = Prefs.recents(context)
        emSections = listOf(Emoji.Section("Senaste", Ic.RECENT, recents)) + Emoji.sections(context)
        emCols = 8
        emCell = emArea.width() / emCols
        emCellH = min(emCell * 0.95f, emArea.height() / 3.6f)
        emStart.clear()
        var y = 0f
        for (sec in emSections) {
            emStart += y
            val rows = if (sec.list.isEmpty()) 1 else (sec.list.size + emCols - 1) / emCols
            y += emHeader + rows * emCellH
        }
        emContentH = y
        // bottom: ABC (1.5) · 10 sections · ⌫ (1.5) = 13 units
        val unit = (kbW() - 2 * side) / 13f
        val top = keysTop + keysH - bottomH
        out += KR(Key("ABC", T.ABC, 1.5f), RectF(kbL + side, top, kbL + side + 1.5f * unit, top + bottomH), 3)
        for (i in emSections.indices) {
            val x = kbL + side + (1.5f + i) * unit
            emojiTabs += i to RectF(x, top, x + unit, top + bottomH)
        }
        out += KR(Key("", T.DEL, 1.5f), RectF(kbR - side - 1.5f * unit, top, kbR - side, top + bottomH), 3)
    }

    private fun emojiAt(x: Float, y: Float): String? {
        if (!emArea.contains(x, y)) return null
        val cy = y - emArea.top + emScroll
        val si = emStart.indexOfLast { it <= cy }.coerceAtLeast(0)
        val ly = cy - emStart[si] - emHeader
        if (ly < 0) return null
        val row = (ly / emCellH).toInt(); val col = ((x - emArea.left) / emCell).toInt().coerceIn(0, emCols - 1)
        return emSections[si].list.getOrNull(row * emCols + col)
    }

    private fun scrollToSection(i: Int) { emTarget = emStart.getOrElse(i) { 0f }.coerceAtMost(max(0f, emContentH - emArea.height())); emVel = 0f; invalidate() }

    /** Handles touches on the emoji sheet and its tabs. Returns true if consumed. */
    private fun emojiTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                emojiTabs.firstOrNull { it.second.contains(e.x, e.y) }?.let { scrollToSection(it.first); l.feedback(); l.sound(Sounds.KEY); return true }
                if (!emArea.contains(e.x, e.y)) return false
                emActive = true; emScrolling = false; emVel = 0f; emTarget = Float.NaN
                emDownX = e.x; emDownY = e.y; emLastY = e.y; emLastT = now()
                pressedEmoji = emojiAt(e.x, e.y)
                invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!emActive) return false
                if (!emScrolling && abs(e.y - emDownY) > dp(8f)) { emScrolling = true; pressedEmoji = null }
                if (emScrolling) {
                    val t1 = now(); val inst = (e.y - emLastY) / max(1L, t1 - emLastT).toFloat()
                    emVel = emVel * 0.5f + inst * 0.5f
                    val maxS = max(0f, emContentH - emArea.height())
                    val over = emScroll < 0f || emScroll > maxS
                    emScroll -= (e.y - emLastY) * (if (over) 0.4f else 1f)
                    emLastY = e.y; emLastT = t1
                }
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!emActive) return false
                emActive = false
                val em = pressedEmoji; pressedEmoji = null
                if (!emScrolling) { emVel = 0f; if (em != null && e.actionMasked == MotionEvent.ACTION_UP) { l.feedback(); l.sound(Sounds.KEY); l.onEmoji(em) } }
                emScrolling = false
                invalidate(); return true
            }
        }
        return emActive
    }

    // ---- press animation state ---------------------------------------------------------------
    private class Press(var down: Boolean, var t0: Long, var from: Float)
    private val presses = HashMap<KR, Press>()
    private fun pressLevel(kr: KR): Float {
        val p = presses[kr] ?: return 0f
        return if (p.down) p.from + (1f - p.from) * ease(prog(p.t0, 60))
        else p.from * (1f - ease(prog(p.t0, 200)))
    }
    private fun pressDown(kr: KR) { presses[kr] = Press(true, now(), pressLevel(kr)); invalidate() }
    private fun pressUp(kr: KR) { presses[kr]?.let { val f = pressLevel(kr); it.down = false; it.t0 = now(); it.from = f }; invalidate() }

    private fun shiftLevel(): Float {
        val target = if (shift > 0) 1f else 0f
        return shiftFrom + (target - shiftFrom) * ease(prog(shiftAt, 140))
    }

    private fun current(): KbTheme {
        val f = themeFrom ?: return theme
        val p = ease(prog(themeAt, 280))
        if (p >= 1f) { themeFrom = null; return theme }
        return f.lerp(theme, p)
    }

    // ---- drawing -----------------------------------------------------------------------------
    private lateinit var t: KbTheme
    private var auroraCols = IntArray(4)
    private var auroraKey = ""
    private val auroraT0 = now()
    /** The aurora drifts very slowly; it only advances when the keyboard is redrawn anyway. */
    private fun auroraTime() = ((now() - auroraT0) / 1000f) * 0.25f
    // ---- the real screen behind the keyboard (via the optional backdrop service) ----
    private var bdFrost: Bitmap? = null
    private var bdVersion = -1
    private var bdLocX = Int.MIN_VALUE
    private var bdLocY = Int.MIN_VALUE
    private val bdPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.35f) })   // frost lifts colours a bit, like One UI
    }
    private val loc = IntArray(2)

    private fun drawBackdrop(c: Canvas) {
        val clear = Backdrop.clear; val frost = Backdrop.frost
        if (clear == null || frost == null) { bdFrost = null; GlassFx.backdrop = null; return }
        getLocationOnScreen(loc)
        val big = if (t.glass == 1) frost else clear
        val sx = big.width / Backdrop.screenW.toFloat(); val sy = big.height / Backdrop.screenH.toFloat()
        val src = Rect((loc[0] * sx).toInt(), (loc[1] * sy).toInt(), ((loc[0] + width) * sx).toInt(), ((loc[1] + height) * sy).toInt())
        c.drawBitmap(big, src, RectF(0f, 0f, width.toFloat(), height.toFloat()), bdPaint)
        bdFrost = frost
        if (bdVersion != Backdrop.version || bdLocX != loc[0] || bdLocY != loc[1] || GlassFx.backdrop == null) {
            bdLocX = loc[0]; bdLocY = loc[1]
            // liquid keys refract the lightly blurred screen: map view coordinates to the bitmap
            val csx = clear.width / Backdrop.screenW.toFloat(); val csy = clear.height / Backdrop.screenH.toFloat()
            val sh = BitmapShader(clear, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(Matrix().apply { setScale(1f / csx, 1f / csy); postTranslate(-loc[0].toFloat(), -loc[1].toFloat()) })
            GlassFx.backdrop = sh
            bdVersion = Backdrop.version
        }
    }

    private fun updateAurora() {
        val key = "${t.dark}${Pal.shown}${Prefs.colorSource(context)}"
        if (key == auroraKey) return
        auroraKey = key
        fun col(id: Int) = Pal.color(context, id)
        auroraCols = if (t.dark) intArrayOf(col(android.R.color.system_accent1_600), col(android.R.color.system_accent3_600),
                col(android.R.color.system_accent2_700), col(android.R.color.system_neutral1_900))
            else intArrayOf(col(android.R.color.system_accent1_200), col(android.R.color.system_accent3_200),
                col(android.R.color.system_accent2_100), col(android.R.color.system_neutral1_50))
    }

    override fun onDraw(c: Canvas) {
        try { drawAll(c) } catch (e: Throwable) {
            Crash.log(context, "onDraw", e)
            resetTransient()
        }
    }

    /** Glass themes: the sheet gets rounded top corners and a soft light edge instead of a hard line. */
    internal fun topRadius() = if (t.glass > 0) dp(26f) else 0f
    private val topPath = Path()

    private fun drawAll(c: Canvas) {
        // never show an empty keyboard: rebuild if the keys went missing
        if (keys.isEmpty() && width > 0 && !panelMode()) relayout()
        if (exitAt != 0L && now() - exitAt > 600) exitAt = 0L
        animating = false
        t = current()
        if (themeFrom != null) animating = true
        val exitP = if (exitAt != 0L) prog(exitAt, 200).let { it * it * (3f - 2f * it) } else 0f
        if (exitAt != 0L) animating = true
        val off = height - contentH()
        val offSave = c.save()
        if (off != 0f) c.translate(0f, off)
        val rTop = if (dragWinH > 0) dp(26f) else topRadius()
        var topClip = -1
        if (rTop > 0f) {
            topPath.reset()
            topPath.addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat() - off + rTop), floatArrayOf(rTop, rTop, rTop, rTop, 0f, 0f, 0f, 0f), Path.Direction.CW)
            topClip = c.save(); c.clipPath(topPath)
        }
        if (dragWinH > 0 && !drawBg) c.drawColor(t.bg)
        if (drawBg) c.drawColor(t.bg)
        if (t.glass > 0) drawBackdrop(c)
        if (t.glass > 0) {
            updateAurora()
            val hasBd = bdFrost != null
            if (!GlassFx.drawAurora(c, width.toFloat(), height.toFloat(), auroraTime(), auroraCols,
                    if (hasBd) (if (t.glass == 1) 0.16f else 0.06f) else if (t.glass == 1) 0.42f else 0.22f)) {
                fill.color = auroraCols[3]; c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
                GlassFx.error?.let { Crash.log(context, "shader", it) }
            }
            if (t.glass == 1) {   // frost: milky veil + grain over the colours
                fill.color = if (t.dark) Color.BLACK.alpha(55) else Color.WHITE.alpha(85)
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
                c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), grain)
            }
        }
        if (t.glass == 2) liquidSheet(c)

        // magnet eases toward its target
        val mt = magTarget()
        if (abs(mt - magCur) > 0.003f) { magCur += (mt - magCur) * 0.06f; relayout(); animating = true }
        stepDrop()
        if (dropP > 0.001f || dropDrag) animating = true

        c.save()
        val ch = cardH()
        if (ch > 0f) {
            // the grip and card always sit at the very top of the window, right above the (possibly shrunken) board
            c.save()
            withAlpha(c, 1f - exitP) {
                drawGrip(c)
                if (ch > gripH) { c.save(); c.translate(0f, gripH); drawTransCard(c, ch - gripH); c.restore() }
            }
            c.restore()
            c.translate(0f, ch)
        }
        if (exitP > 0f) { c.translate(0f, exitP * dp(44f)); c.scale(1f - 0.03f * exitP, 1f - 0.03f * exitP, width / 2f, height.toFloat()) }
        val dropped = dropP > 0.001f && !panelMode()
        if (dropped) { updateDropMatrix(); c.concat(dropM) }
        val stripIn = if (modeAt != 0L && now() - modeAt < 260) { animating = true; ease(prog(modeAt, 220)) } else 1f
        withAlpha(c, (1f - exitP) * (0.15f + 0.85f * stripIn)) { drawStrip(c) }

        if (panelMode()) {
            // the keys melt away under the opening panel, the panel rises in
            val mp0 = if (oldKeys.isEmpty() || now() - modeAt > 500) 1f else ease(prog(modeAt, 260))
            if (mp0 < 1f) { animating = true; for (kr in oldKeys) drawKey(c, kr, 0f, (1f - mp0) * (1f - exitP), dp(10f) * mp0) } else oldKeys = emptyList()
            c.save(); c.translate(0f, (1f - mp0) * dp(16f))
            withAlpha(c, mp0 * (1f - exitP)) {
                when (mode) { Mode.GEMINI -> gem.draw(c, t, 1f); Mode.CLIP -> clip.draw(c, t); else -> tools.draw(c, t) }
            }
            c.restore()
        }
        else {
            fadePanel?.let { fp ->
                val fpP = ease(prog(fadePanelAt, 240))
                if (fpP >= 1f) fadePanel = null else {
                    animating = true
                    c.save(); c.translate(0f, fpP * dp(14f))
                    withAlpha(c, 1f - fpP) { when (fp) { Mode.GEMINI -> gem.draw(c, t, 1f); Mode.CLIP -> clip.draw(c, t); Mode.TOOLS -> tools.draw(c, t); else -> {} } }
                    c.restore()
                }
            }
            if (mode == Mode.EMOJI) drawEmoji(c)
            val mp = if (oldKeys.isEmpty() || now() - modeAt > 500) 1f else ease(prog(modeAt, 220))
            if (mp < 1f) {
                animating = true
                for (kr in oldKeys) drawKey(c, kr, 0f, (1f - mp) * (1f - exitP), -dp(6f) * mp)
            } else oldKeys = emptyList()
            val tl = trackLevel()
            if (tl > 0f) animating = true
            if (!trackOn && trackOffAt != 0L && tl <= 0f) trackOffAt = 0L
            labelFade = 1f - 0.92f * tl
            for (kr in keys) {
                val rp = rowEnter(kr.row)
                drawKey(c, kr, pressLevel(kr), mp * (1f - exitP) * (1f - 0.45f * tl), dp(8f) * (1f - mp) + dp(18f) * (1f - rp))
            }
            labelFade = 1f
            drawPuck(c, tl)
            drawPreview(c)
            drawPopup(c)
            drawSidePanel(c)
        }
        c.restore()
        if (dropped) drawDropHandle(c)
        if (topClip >= 0) {
            // soft light rim along the rounded top edge
            stroke.strokeWidth = dp(1.2f)
            stroke.shader = LinearGradient(0f, 0f, width.toFloat(), 0f,
                intArrayOf(Color.WHITE.alpha(30), Color.WHITE.alpha(if (t.dark) 120 else 200), Color.WHITE.alpha(30)), null, Shader.TileMode.CLAMP)
            val inset = dp(0.6f)
            c.drawPath(Path().apply { addRoundRect(RectF(inset, inset, width - inset, height + rTop), floatArrayOf(rTop, rTop, rTop, rTop, 0f, 0f, 0f, 0f), Path.Direction.CW) }, stroke)
            stroke.shader = null
            c.restoreToCount(topClip)
        }
        c.restoreToCount(offSave)
        if (presses.values.any { !(it.down && prog(it.t0, 60) >= 1f) && !(!it.down && prog(it.t0, 200) >= 1f) }) animating = true
        presses.entries.removeAll { !it.value.down && prog(it.value.t0, 200) >= 1f }
        if (prog(shiftAt, 140) < 1f || prog(stripAt, 180) < 1f) animating = true
        if (animating) postInvalidateOnAnimation()
    }

    /** Grab handle in the space the dropped keyboard left behind: drag it up or tap to lift it back. */
    private fun drawDropHandle(c: Canvas) {
        val b = RectF(0f, 0f, width.toFloat(), keysTop + keysH); dropM.mapRect(b)
        val a = dropP.coerceIn(0f, 1f)
        val cx = b.centerX(); val y = b.top - dp(14f)
        if (y < dp(6f)) return
        fill.color = t.hint.alpha((200 * a).toInt())
        c.drawRoundRect(cx - dp(22f), y - dp(2.5f), cx + dp(22f), y + dp(2.5f), dp(2.5f), dp(2.5f), fill)
    }

    /** Rows rise in one after another when the keyboard opens (row -1 = the strip). */
    private fun rowEnter(row: Int): Float {
        if (enterAt == 0L) return 1f
        val el = now() - enterAt
        if (el > 700) { enterAt = 0L; return 1f }
        animating = true
        val delay = (row + 1) * 34
        val k = ((el - delay).toFloat() / 420f).coerceIn(0f, 1f)
        if (k <= 0f) return 0f
        val c1 = 0.9f; val x = k - 1f
        return 1f + (c1 + 1f) * x * x * x + c1 * x * x    // gentle overshoot, settles softly
    }

    private inline fun withAlpha(c: Canvas, a: Float, block: () -> Unit) {
        if (a <= 0.01f) return
        if (a >= 0.99f) { block(); return }
        val s = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (a * 255).toInt())
        block()
        c.restoreToCount(s)
    }

    private fun Int.mul(a: Float): Int = alpha(((this ushr 24) * a).toInt())

    /** Liquid glass: a faint light band along the top edge of the whole sheet, like the lip of a lens. */
    private fun liquidSheet(c: Canvas) {
        // the sheet sits a touch deeper than the keys, so the lenses lift off it
        if (bdFrost != null) { fill.color = Color.BLACK.alpha(if (t.dark) 60 else 14); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill) }
        fill.shader = LinearGradient(0f, 0f, 0f, dp(24f), Color.WHITE.alpha(if (t.dark) 40 else 90), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), dp(24f), fill)
        fill.shader = null
        stroke.shader = LinearGradient(0f, 0f, width.toFloat(), 0f,
            intArrayOf(Color.WHITE.alpha(40), Color.WHITE.alpha(200), Color.WHITE.alpha(60), Color.WHITE.alpha(170), Color.WHITE.alpha(40)),
            null, Shader.TileMode.CLAMP)
        stroke.strokeWidth = dp(1f)
        c.drawLine(0f, dp(0.5f), width.toFloat(), dp(0.5f), stroke)
        stroke.shader = null
    }

    private fun keyFill(k: Key): Int = when (k.t) {
        T.CHAR -> if (mode == Mode.EMOJI) t.mod else t.key
        T.SPACE -> t.key
        T.ENTER -> t.accent
        T.SHIFT -> lerpColor(t.mod, if (t.glass == 0) lerpColor(t.mod, t.accent, 0.35f) else t.accent.alpha(150), shiftLevel())
        else -> t.mod
    }

    private fun drawKey(c: Canvas, kr: KR, press: Float, alpha0: Float, dy: Float) {
        val alpha = if (t.glass == 2) alpha0 else alpha0 * (1f - kr.depth * 0.75f)
        if (alpha <= 0.01f) return
        val k = kr.key
        if (k.t == T.CHAR && k.label == " ") return
        val r = tmp.apply { set(kr.r); inset(gapX, gapY); offset(0f, dy) }
        c.save()
        if (kr.ang != 0f) c.rotate(kr.ang, r.centerX(), r.centerY())
        val s = if (t.glass == 2) 1f + 0.07f * press else 1f - 0.03f * press
        if (s != 1f) c.scale(s, s, r.centerX(), r.centerY())
        val rad = min(dp(t.radiusDp), r.height() / 2)
        if (kr.depth > 0f) c.translate(0f, 0f)
        if (t.glass == 2 && k.t != T.ENTER && GlassFx.error == null) {
            fill.color = Color.BLACK.alpha(if (t.dark) 70 else 34).mul(alpha)
            c.drawRoundRect(r.left + dp(0.5f), r.top + dp(2f), r.right - dp(0.5f), r.bottom + dp(2.5f), rad, rad, fill)
            if (!GlassFx.drawLiquidKey(c, r, rad, press, t.dark, width.toFloat(), height.toFloat(), auroraTime(), auroraCols,
                alpha * (1f - kr.depth * 0.6f))) { fill.color = keyFill(k).mul(alpha); c.drawRoundRect(r, rad, rad, fill) }
            // crisp outline so every key reads clearly even on bright backgrounds
            stroke.shader = null; stroke.strokeWidth = dp(1f)
            stroke.color = (if (t.dark) Color.WHITE.alpha(70) else Color.BLACK.alpha(34)).mul(alpha)
            c.drawRoundRect(RectF(r).apply { inset(dp(0.5f), dp(0.5f)) }, rad, rad, stroke)
            if (k.t == T.SHIFT && shiftLevel() > 0f) { fill.color = t.accent.alpha((90 * shiftLevel()).toInt()); c.drawRoundRect(r, rad, rad, fill) }
            drawLabel(c, k, r, alpha * (1f - kr.depth * 0.8f) * labelFade)
            c.restore()
            return
        }
        if (t.glass == 2) {
            fill.color = Color.BLACK.alpha(if (t.dark) 40 else 18).mul(alpha)
            c.drawRoundRect(r.left, r.top + dp(1.5f), r.right, r.bottom + dp(1.5f), rad, rad, fill)
        }
        if (kr.depth > 0f) { fill.color = Color.BLACK.alpha((140 * kr.depth).toInt()); }
        if (t.glass == 1) {   // frost: lifted keys with a soft shadow so they stand out on any background
            fill.color = Color.BLACK.alpha(if (t.dark) 45 else 24).mul(alpha)
            c.drawRoundRect(r.left, r.top + dp(1.5f), r.right, r.bottom + dp(1.5f), rad, rad, fill)
        }
        fill.color = keyFill(k).mul(alpha)
        c.drawRoundRect(r, rad, rad, fill)
        if (t.glass == 1) {
            stroke.shader = null; stroke.strokeWidth = dp(1f)
            stroke.color = (if (t.dark) Color.WHITE.alpha(55) else Color.BLACK.alpha(20)).mul(alpha)
            c.drawRoundRect(RectF(r).apply { inset(dp(0.5f), dp(0.5f)) }, rad, rad, stroke)
        }
        if (press > 0f) {
            fill.color = (if (t.glass == 2) Color.WHITE.alpha(if (t.dark) 34 else 70) else t.pressed).mul(press * alpha)
            c.drawRoundRect(r, rad, rad, fill)
        }
        when (t.glass) {
            1 -> { // One UI frost: soft top highlight, no hard outline
                stroke.strokeWidth = dp(1f)
                stroke.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.5f, Color.WHITE.alpha(if (t.dark) 50 else 150).mul(alpha),
                    Color.TRANSPARENT, Shader.TileMode.CLAMP)
                tmp2.set(r); tmp2.inset(dp(0.5f), dp(0.5f))
                c.drawRoundRect(tmp2, rad, rad, stroke)
                stroke.shader = null
            }
            2 -> liquidRim(c, r, rad, k.t == T.ENTER, alpha)
        }
        drawLabel(c, k, r, alpha * labelFade)
        c.restore()
    }

    /** Specular rim + inner sheen + a faint prism line: light bending through the edge of the key. */
    internal fun liquidRim(c: Canvas, r: RectF, rad: Float, accent: Boolean, a: Float = 1f) {
        val dk = t.dark
        fill.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.6f,
            Color.WHITE.alpha(if (accent) 50 else if (dk) 45 else 90).mul(a), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        tmp2.set(r); tmp2.inset(dp(1f), dp(1f))
        c.drawRoundRect(tmp2, rad, rad, fill)
        fill.shader = null
        stroke.strokeWidth = dp(1.4f)
        stroke.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
            intArrayOf(Color.WHITE.alpha(235).mul(a), Color.WHITE.alpha(50).mul(a), Color.WHITE.alpha(25).mul(a), Color.WHITE.alpha(160).mul(a)),
            floatArrayOf(0f, 0.38f, 0.62f, 1f), Shader.TileMode.CLAMP)
        tmp2.set(r); tmp2.inset(dp(0.7f), dp(0.7f))
        c.drawRoundRect(tmp2, rad, rad, stroke)
        stroke.strokeWidth = dp(1f)
        stroke.shader = LinearGradient(r.left, r.bottom, r.right, r.top,
            intArrayOf(0x5560E0FF.mul(a), Color.TRANSPARENT, 0x45FF70D0.mul(a)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        tmp2.set(r); tmp2.inset(dp(2.2f), dp(2.2f))
        c.drawRoundRect(tmp2, max(0f, rad - dp(1.5f)), max(0f, rad - dp(1.5f)), stroke)
        stroke.shader = null
    }

    private fun textColor(k: Key) = when (k.t) {
        T.ENTER -> t.accentText
        T.CHAR, T.SPACE -> t.text
        T.SHIFT -> if (t.glass > 0) lerpColor(t.modText, t.accentText, shiftLevel()) else t.modText
        else -> t.modText
    }

    private fun shadowFor(p: Paint) {
        if (t.glass == 2) p.setShadowLayer(dp(2f), 0f, dp(0.5f), if (t.dark) 0x66000000 else 0x55FFFFFF)
        else p.clearShadowLayer()
    }

    private fun drawLabel(c: Canvas, k: Key, r: RectF, a: Float) {
        val col = textColor(k).mul(a)
        when (k.t) {
            T.DEL -> icon(c, Ic.BACKSPACE, r.centerX(), r.centerY(), 24f, col, false)
            T.SHIFT -> icon(c, if (shift == 2) Ic.SHIFT_LOCK else Ic.SHIFT, r.centerX(), r.centerY(), 24f, col, shift > 0)
            T.ENTER -> icon(c, k.label, r.centerX(), r.centerY(), 24f, col, false)
            T.EMOJI -> icon(c, Ic.MOOD, r.centerX(), r.centerY(), 22f, col, false)
            T.SPACE -> if (mode == Mode.LETTERS && r.width() > dp(70f)) {
                text.typeface = gsf; text.textSize = dp(13f); text.color = t.hint.mul(a); shadowFor(text)
                c.drawText(if (gap > dp(30f)) "" else k.label, r.centerX(), r.centerY() + dp(4.5f), text)
            }
            T.SYM, T.SYM2, T.ABC -> {
                text.typeface = gsfMed; text.textSize = dp(15f); text.color = col; shadowFor(text)
                c.drawText(k.label, r.centerX(), r.centerY() + dp(5f), text)
            }
            T.CHAR -> {
                text.typeface = gsf; shadowFor(text)
                val lbl = k.label
                text.textSize = dp(if (lbl.length > 1) 17f else if (mode == Mode.NUM || mode == Mode.PHONE) 26f else 23f)
                val base = r.centerY() + text.textSize * 0.35f
                val sl = if (mode == Mode.LETTERS && lbl.length == 1 && lbl.uppercase() != lbl) shiftLevel() else 0f
                if (sl <= 0.001f) { text.color = col; c.drawText(lbl, r.centerX(), base, text) }
                else if (sl >= 0.999f) { text.color = col; c.drawText(lbl.uppercase(), r.centerX(), base, text) }
                else { // case morph: crossfade with a small lift
                    text.color = col.mul(1f - sl); c.drawText(lbl, r.centerX(), base + dp(3f) * sl, text)
                    text.color = col.mul(sl); c.drawText(lbl.uppercase(), r.centerX(), base - dp(3f) * (1f - sl), text)
                }
                if (k.hint.isNotEmpty()) {
                    text.textSize = dp(11f); text.color = t.hint.mul(a)
                    c.drawText(k.hint, r.right - dp(9f), r.top + dp(14f), text)
                }
            }
        }
        text.clearShadowLayer()
    }

    private fun caseOf(s: String) = if (mode == Mode.LETTERS && shift > 0 && s.length == 1) s.uppercase() else s

    internal fun icon(c: Canvas, sym: String, cx: Float, cy: Float, sizeDp: Float, color: Int, filled: Boolean) {
        text.typeface = if (filled) symF else symO
        text.textSize = dp(sizeDp); text.color = color; shadowFor(text)
        val fm = text.fontMetrics
        c.drawText(sym, cx, cy - (fm.ascent + fm.descent) / 2, text)
        text.clearShadowLayer()
    }

    /** Four-point AI sparkle with a blue–violet–rose gradient (rotates slowly while Gemini works). */
    internal fun sparkle(c: Canvas, cx: Float, cy: Float, size: Float, spin: Float = 0f, a: Float = 1f) {
        val p = Path()
        val r = size / 2; val k = r * 0.18f
        p.moveTo(cx, cy - r)
        p.quadTo(cx + k, cy - k, cx + r, cy)
        p.quadTo(cx + k, cy + k, cx, cy + r)
        p.quadTo(cx - k, cy + k, cx - r, cy)
        p.quadTo(cx - k, cy - k, cx, cy - r)
        p.close()
        c.save(); c.rotate(spin, cx, cy)
        fill.color = Color.WHITE   // reset: a leftover translucent colour would fade the gradient
        fill.shader = LinearGradient(cx - r, cy + r, cx + r, cy - r,
            intArrayOf(0xFF4285F4.toInt().mul(a), 0xFF9B72CB.toInt().mul(a), 0xFFD96570.toInt().mul(a)), null, Shader.TileMode.CLAMP)
        c.drawPath(p, fill)
        fill.shader = null
        c.restore()
    }

    // strip slots: suggestions (3) or toolbar icons
    private val stripSlots = ArrayList<Pair<String, RectF>>()
    private var pressedSlot: String? = null
    // quick sound panel in the strip: mute, volume slider, sound style
    private var soundPanel = false
    private var panelAt = 0L
    private var volDrag = false
    private val volTrack = RectF()
    // F1: tap ⚙ → a size slider in the strip, with the keyboard changing live under your thumb
    private var sizePanel = false
    private var sizeSliding = false
    private val sizeTrack = RectF()
    private fun drawStrip(c: Canvas) {
        stripSlots.clear()
        if (mode == Mode.GEMINI) { gem.drawHeader(c, t); return }
        if (mode == Mode.CLIP) { clip.drawHeader(c, t); return }
        if (mode == Mode.TOOLS) { tools.drawHeader(c, t); return }
        if (soundPanel) { drawSoundPanel(c); return }
        if (sizePanel) { drawSizePanel(c); return }
        composeText?.let { drawCompose(c, it); return }
        liveLang?.let { drawLive(c, it); return }
        tip?.let { if (suggestions.isEmpty() && recent == null) { drawTip(c, it); return } }
        val showSug = mode != Mode.EMOJI && suggestions.isNotEmpty()
        val showOldSug = mode != Mode.EMOJI && oldSuggestions.isNotEmpty()
        // word → word: a gentle in-place crossfade; toolbar ↔ words: a slower soft fade
        val sp = smooth(prog(stripAt, if (showSug && showOldSug) 200 else 260))
        if (sp < 1f) animating = true
        if (sp < 1f && !(showSug && showOldSug)) {
            if (showOldSug) drawSuggestions(c, oldSuggestions, 1f - sp, false) else drawToolbar(c, 1f - sp, false)
        }
        if (showSug && showOldSug && sp < 1f && calChip == null) { drawSugCross(c, sp); return }
        val cal = calChip
        if (cal != null && showSug) {
            val cw = drawCalChip(c, cal, kbL + side + dp(4f))
            drawSuggestions(c, suggestions.take(2), sp, true, cw + dp(6f))
        } else if (showSug) drawSuggestions(c, suggestions, sp, true) else drawToolbar(c, sp, true)
    }

    /** "Lägg i kalendern" chip: pops in when what you write contains a date or time. Returns its right edge. */
    private fun drawCalChip(c: Canvas, hit: DateFind.Hit, x: Float): Float {
        val ip = ease(prog(calAt, 340)); if (ip < 1f) animating = true
        val h = stripH
        text.typeface = gsfMed; text.textSize = dp(13.5f)
        val w = text.measureText(hit.label) + dp(46f)
        val r = RectF(x, dp(7f) + (1f - ip) * dp(10f), x + w, h - dp(7f) + (1f - ip) * dp(10f))
        stripSlots += "cal" to r
        fill.color = (if (pressedSlot == "cal") t.accent else t.accent.alpha(70)).mul(ip)
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        icon(c, Ic.EVENT, r.left + dp(18f), r.centerY(), 17f, (if (pressedSlot == "cal") t.accentText else t.text).mul(ip), false)
        text.textAlign = Paint.Align.LEFT; text.color = (if (pressedSlot == "cal") t.accentText else t.text).mul(ip)
        c.drawText(hit.label, r.left + dp(34f), r.centerY() + dp(5f), text)
        text.textAlign = Paint.Align.CENTER
        return r.right
    }

    // F8: three short first-run tips, one per opening, shown in place of the toolbar for a few seconds
    var tip: String? = null
        set(v) { field = v; tipAt = now(); invalidate() }
    private var tipAt = 0L
    private fun drawTip(c: Canvas, s: String) {
        val p = ease(prog(tipAt, 320)); if (p < 1f) animating = true
        val h = stripH; val L = kbL + side + dp(4f); val R = kbR - side - dp(4f)
        val r = RectF(L, dp(7f) + (1f - p) * dp(8f), R, h - dp(7f) + (1f - p) * dp(8f))
        stripSlots += "tip" to r
        fill.color = t.accent.alpha(60).mul(p); c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        icon(c, Ic.LIGHTBULB, r.left + dp(20f), r.centerY(), 18f, t.text.mul(p), false)
        text.typeface = gsfMed; text.textSize = dp(14f); text.textAlign = Paint.Align.LEFT; text.color = t.text.mul(p)
        c.drawText(TextUtils.ellipsize(s, text, r.width() - dp(48f), TextUtils.TruncateAt.END).toString(), r.left + dp(38f), r.centerY() + dp(5f), text)
        text.textAlign = Paint.Align.CENTER
    }

    /** Chat translation bar: language pill, live translation of your text (tap to use it), stop. */
    private fun drawLive(c: Canvas, lang0: String) {
        val ask = lang0 == "?"
        val lang = if (ask) "Välj språk" else lang0
        val h = stripH; val L = kbL + side + dp(4f); val R = kbR - side - dp(4f)
        val ip = ease(prog(stripAt, 260)); if (ip < 1f) animating = true
        text.typeface = gsfMed; text.textSize = dp(13f)
        val pillW = text.measureText(lang) + dp(46f)
        val pill = RectF(L, dp(7f), L + pillW, h - dp(7f))
        val close = RectF(R - dp(40f), 0f, R, h)
        val prev = RectF(pill.right + dp(6f), dp(5f), close.left - dp(4f), h - dp(5f))
        stripSlots += "live:lang" to pill; stripSlots += "live:stop" to close; stripSlots += "live:apply" to prev
        if (ask) {   // a soft breathing ring: "pick their language first"
            animating = true
            val br = ((kotlin.math.sin(now() / 260.0) + 1) / 2).toFloat()
            fill.color = t.accent.alpha((70 * br).toInt()).mul(ip)
            c.drawRoundRect(pill.left - dp(4f) * br, pill.top - dp(4f) * br, pill.right + dp(4f) * br, pill.bottom + dp(4f) * br, pill.height(), pill.height(), fill)
        }
        fill.color = t.accent.mul(ip); c.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, fill)
        icon(c, Ic.GLOBE, pill.left + dp(16f), pill.centerY(), 16f, t.accentText.mul(ip), false)
        text.textAlign = Paint.Align.LEFT; text.color = t.accentText.mul(ip)
        c.drawText(lang, pill.left + dp(30f), pill.centerY() + dp(4.5f), text)
        // preview: the newest translation slides in softly
        val pp = ease(prog(livePreviewAt, 200)); if (pp < 1f) animating = true
        fill.color = (if (pressedSlot == "live:apply") t.pressed else t.mod).mul(ip)
        c.drawRoundRect(prev, prev.height() / 2, prev.height() / 2, fill)
        text.typeface = gsf; text.textSize = dp(14.5f)
        val s = if (livePreview.isEmpty()) (if (ask) "Vilket språk skriver de?" else "Skriv – blir ${lang.lowercase()}") else livePreview
        val dim = livePreview.isEmpty() || liveIsNote
        if (liveIsNote && livePreview.startsWith("Hämtar")) {   // working: a soft pulse travelling through the pill
            animating = true
            val ph = (now() % 1200L) / 1200f
            fill.color = t.accent.alpha(50).mul(ip)
            val px = prev.left + prev.width() * ph
            c.save(); c.clipRect(prev); c.drawRect(px - dp(40f), prev.top, px + dp(40f), prev.bottom, fill); c.restore()
        }
        text.color = (if (dim) t.hint else t.text).mul(ip * (0.4f + 0.6f * pp))
        var disp = s
        val avail = prev.width() - dp(24f)
        if (livePreview.isNotEmpty() && !liveIsNote) while (disp.length > 1 && text.measureText(disp) > avail) disp = disp.substring(1)
        else disp = TextUtils.ellipsize(s, text, avail, TextUtils.TruncateAt.END).toString()
        c.drawText(disp, prev.left + dp(12f), prev.centerY() + dp(5f) + (1f - pp) * dp(4f), text)
        text.textAlign = Paint.Align.CENTER
        icon(c, Ic.CLOSE, close.centerX(), close.centerY(), 20f, t.modText.mul(ip), false)
    }

    private fun smooth(x: Float) = x * x * (3f - 2f * x)
    private fun sugOrder(n: Int) = when (n) { 1 -> listOf(-1, 0, -1); 2 -> listOf(1, 0, -1); else -> listOf(1, 0, 2) }

    /** Typing: slots whose word stays the same don't move at all; changed ones fade over in place. */
    private fun drawSugCross(c: Canvas, p: Float) {
        val h = stripH; val L = kbL
        val sw = (kbR - L - 2 * side) / 3f
        val on = sugOrder(suggestions.size); val off = sugOrder(oldSuggestions.size)
        for (i in 0 until 3) {
            val r = RectF(L + side + i * sw, 0f, L + side + (i + 1) * sw, h)
            val nw = on[i].let { if (it >= 0) suggestions.getOrNull(it) else null }
            val ow = off[i].let { if (it >= 0) oldSuggestions.getOrNull(it) else null }
            text.typeface = if (i == 1) gsfMed else gsf; text.textSize = dp(16f)
            fun word(s: String, a: Float) {
                if (a <= 0.01f) return
                text.color = t.text.mul(a); shadowFor(text)
                c.drawText(TextUtils.ellipsize(s, text, sw - dp(12f), TextUtils.TruncateAt.END).toString(), r.centerX(), h / 2 + dp(5.5f), text)
                text.clearShadowLayer()
            }
            if (nw != null) stripSlots += "s:$nw" to r
            if (nw != null && pressedSlot == "s:$nw") { fill.color = t.pressed; c.drawRoundRect(r.left + dp(4f), dp(6f), r.right - dp(4f), h - dp(6f), dp(20f), dp(20f), fill) }
            if (nw == ow) { if (nw != null) word(nw, 1f) }
            else {
                ow?.let { word(it, (1f - p) * (1f - p)) }
                nw?.let { word(it, p) }
            }
            if (i < 2) { fill.color = t.hint.alpha(60); c.drawRect(r.right - dp(0.5f), dp(14f), r.right + dp(0.5f), h - dp(14f), fill) }
        }
    }

    private fun drawSuggestions(c: Canvas, list: List<String>, a: Float, live: Boolean, leftX: Float = -1f) {
        if (a <= 0.01f) return
        val h = stripH; val w = kbR; val L = if (leftX >= 0f) leftX - side else kbL
        val order = when (list.size) { 1 -> listOf(-1, 0, -1); 2 -> listOf(1, 0, -1); else -> listOf(1, 0, 2) }
        val sw = (w - L - 2 * side) / 3f
        val dy = (1f - a) * dp(3f) * (if (live) 1f else -1f)
        order.forEachIndexed { i, si ->
            val r = RectF(L + side + i * sw, 0f, L + side + (i + 1) * sw, h)
            if (si >= 0 && si < list.size) {
                val s = list[si]
                if (live) stripSlots += "s:$s" to r
                text.typeface = if (i == 1) gsfMed else gsf; text.textSize = dp(16f); text.color = t.text.mul(a); shadowFor(text)
                val e = TextUtils.ellipsize(s, text, sw - dp(12f), TextUtils.TruncateAt.END).toString()
                if (live && pressedSlot == "s:$s") { fill.color = t.pressed; c.drawRoundRect(r.left + dp(4f), dp(6f), r.right - dp(4f), h - dp(6f), dp(20f), dp(20f), fill) }
                c.drawText(e, r.centerX(), h / 2 + dp(5.5f) + dy, text)
                text.clearShadowLayer()
            }
            if (i < 2) { fill.color = t.hint.alpha(60).mul(a); c.drawRect(r.right - dp(0.5f), dp(14f), r.right + dp(0.5f), h - dp(14f), fill) }
        }
    }

    private fun drawToolbar(c: Canvas, a: Float, live: Boolean) {
        if (a <= 0.01f) return
        val h = stripH; val w = kbR; val L = kbL; val sz = dp(44f)
        val slots = ArrayList<Pair<String, RectF>>()
        val hide = RectF(w - side - dp(4f) - sz, 0f, w - side - dp(4f), h)
        var startX = L + side + dp(4f)
        val rc = recent
        if (rc != null && mode != Mode.EMOJI) {
            val ip = ease(prog(recentAt, 320))
            if (ip < 1f) animating = true
            val label = rc.text?.replace('\n', ' ')?.trim()?.let { if (Clips.looksSecret(it)) "••••••••" else it } ?: "Skärmbild"
            text.typeface = gsfMed; text.textSize = dp(14f)
            val maxW = (hide.left - startX) * 0.58f
            val cw = min(maxW, text.measureText(label) + dp(if (rc.uri != null) 58f else 50f))
            val chip = RectF(startX, dp(7f) + (1f - ip) * dp(8f), startX + cw, h - dp(7f) + (1f - ip) * dp(8f))
            if (live) stripSlots += "r:chip" to chip
            fill.color = (if (live && pressedSlot == "r:chip") t.accent else t.mod).mul(a * ip)
            c.drawRoundRect(chip, chip.height() / 2, chip.height() / 2, fill)
            if (rc.uri != null) {
                val bmp = Shots.thumb(context, rc.uri) { invalidate() }
                val ir = RectF(chip.left + dp(5f), chip.top + dp(4f), chip.left + dp(5f) + chip.height() - dp(8f), chip.bottom - dp(4f))
                if (bmp != null) { c.save(); c.clipPath(Path().apply { addRoundRect(ir, dp(8f), dp(8f), Path.Direction.CW) })
                    c.drawBitmap(bmp, null, ir, null); c.restore() }
            } else icon(c, Ic.PASTE, chip.left + dp(20f), chip.centerY(), 18f, t.modText.mul(a * ip), false)
            text.textAlign = Paint.Align.LEFT; text.color = t.modText.mul(a * ip)
            val tx = chip.left + dp(if (rc.uri != null) 44f else 38f)
            c.drawText(TextUtils.ellipsize(label, text, chip.right - tx - dp(12f), TextUtils.TruncateAt.END).toString(), tx, chip.centerY() + dp(5f), text)
            text.textAlign = Paint.Align.CENTER
            startX = chip.right + dp(6f)
        }
        val fit = ((hide.left - startX) / sz).toInt()
        val list = Prefs.tools(context).filter { it != "gem" || showGemini }.take(fit.coerceAtLeast(0))
        list.forEachIndexed { i, id -> slots += "t:$id" to RectF(startX + i * sz, 0f, startX + (i + 1) * sz, h) }
        slots += "t:hide" to hide
        if (live) stripSlots += slots
        for ((id, r) in slots) {
            if (live && pressedSlot == id) { fill.color = t.pressed; c.drawCircle(r.centerX(), r.centerY(), dp(19f), fill) }
            toolIcon(c, id.substring(2), r.centerX(), r.centerY(), a)
        }
    }

    internal fun toolIcon(c: Canvas, id: String, cx: Float, cy: Float, a: Float) {
        val col = t.modText.alpha(220).mul(a)
        when (id) {
            "gem" -> sparkle(c, cx, cy, dp(22f), 0f, a)
            "mood" -> icon(c, Ic.MOOD, cx, cy, 22f, col, false)
            "clip" -> icon(c, Ic.PASTE, cx, cy, 22f, col, false)
            "vol" -> icon(c, if (Prefs.sound(context)) Ic.VOLUME else Ic.VOLUME_OFF, cx, cy, 22f, col, false)
            "pal" -> icon(c, Ic.PALETTE, cx, cy, 22f, col, false)
            "set" -> icon(c, Ic.SETTINGS, cx, cy, 22f, col, false)
            "hand" -> icon(c, Ic.HAND, cx, cy, 22f, col, false)
            "kbd" -> icon(c, Ic.KEYBOARD, cx, cy, 22f, col, false)
            "tr" -> icon(c, Ic.GLOBE, cx, cy, 22f, if (liveLang != null) t.accent.mul(a) else col, false)
            "hide" -> icon(c, Ic.HIDE, cx, cy, 22f, col, false)
        }
    }

    private fun drawCompose(c: Canvas, txt: String) {
        val h = stripH; val L = kbL + side + dp(4f); val R = kbR - side - dp(4f)
        val close = RectF(L, 0f, L + dp(40f), h)
        val send = RectF(R - dp(44f), dp(4f), R, h - dp(4f))
        val pill = RectF(close.right + dp(2f), dp(6f), send.left - dp(6f), h - dp(6f))
        stripSlots += "c:close" to close; stripSlots += "c:send" to send
        icon(c, Ic.CLOSE, close.centerX(), close.centerY(), 20f, t.modText, false)
        fill.color = t.mod; c.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, fill)
        Fx.glow(c, RectF(pill).apply { inset(-dp(1f), -dp(1f)) }, (now() % 600000) / 1000f, 0.55f, pill.height() / 2 + dp(1f), dp(5f))
        animating = true
        sparkle(c, pill.left + dp(18f), pill.centerY(), dp(16f), 0f)
        text.textAlign = Paint.Align.LEFT; text.typeface = gsf; text.textSize = dp(14.5f)
        val shown = if (txt.isEmpty()) "Beskriv vad Gemini ska skriva…" else txt
        text.color = if (txt.isEmpty()) t.hint else t.text
        val avail = pill.width() - dp(44f)
        // show the end of what you type, like a text field
        var disp = shown
        while (disp.length > 1 && text.measureText(disp) > avail) disp = disp.substring(1)
        c.drawText(disp, pill.left + dp(34f), pill.centerY() + dp(5f), text)
        if (txt.isNotEmpty() && (now() / 500) % 2 == 0L) {
            fill.color = t.accent; val cx = pill.left + dp(34f) + text.measureText(disp) + dp(2f)
            c.drawRect(cx, pill.centerY() - dp(9f), cx + dp(1.5f), pill.centerY() + dp(9f), fill)
        }
        text.textAlign = Paint.Align.CENTER
        fill.color = if (txt.isNotEmpty()) t.accent else t.mod
        c.drawCircle(send.centerX(), send.centerY(), dp(18f), fill)
        icon(c, Ic.SEND, send.centerX(), send.centerY(), 18f, if (txt.isNotEmpty()) t.accentText else t.hint, false)
    }

    private fun drawSoundPanel(c: Canvas) {
        val a = ease(prog(panelAt, 200))
        if (a < 1f) animating = true
        val h = stripH; val w = kbR
        val on = Prefs.sound(context)
        val mute = RectF(kbL + side + dp(2f), 0f, kbL + side + dp(46f), h)
        val done = RectF(w - side - dp(46f), 0f, w - side - dp(2f), h)
        text.typeface = gsfMed; text.textSize = dp(13.5f)
        val name = Sounds.styles[Prefs.soundStyle(context).coerceIn(0, Sounds.styles.size - 1)]
        val chipW = text.measureText(name) + dp(44f)
        val chip = RectF(done.left - dp(6f) - chipW, dp(7f), done.left - dp(6f), h - dp(7f))
        stripSlots += "i:mute" to mute; stripSlots += "i:style" to chip; stripSlots += "i:done" to done
        val dy = (1f - a) * dp(8f)
        icon(c, if (on) Ic.VOLUME else Ic.VOLUME_OFF, mute.centerX(), mute.centerY() + dy, 22f, t.modText.mul(a), on)
        // slider
        volTrack.set(mute.right + dp(10f), h / 2 - dp(3f) + dy, chip.left - dp(16f), h / 2 + dp(3f) + dy)
        val v = Prefs.soundVolume(context) / 100f
        val x = volTrack.left + volTrack.width() * v
        fill.color = t.mod.mul(a); c.drawRoundRect(volTrack, dp(3f), dp(3f), fill)
        fill.color = (if (on) t.accent else t.hint).mul(a)
        c.drawRoundRect(volTrack.left, volTrack.top, x, volTrack.bottom, dp(3f), dp(3f), fill)
        c.drawCircle(x, volTrack.centerY(), dp(if (volDrag) 11f else 9f), fill)
        // style chip
        fill.color = (if (pressedSlot == "i:style") t.accent else t.mod).mul(a)
        c.drawRoundRect(chip, chip.height() / 2, chip.height() / 2, fill)
        icon(c, Ic.EQ, chip.left + dp(16f), chip.centerY(), 16f, (if (pressedSlot == "i:style") t.accentText else t.modText).mul(a), false)
        text.typeface = gsfMed; text.textSize = dp(13.5f)
        text.color = (if (pressedSlot == "i:style") t.accentText else t.modText).mul(a)
        c.drawText(name, chip.centerX() + dp(10f), chip.centerY() + dp(4.5f), text)
        icon(c, Ic.CHECK, done.centerX(), done.centerY() + dy, 22f, t.modText.mul(a), false)
    }

    private fun drawSizePanel(c: Canvas) {
        val a = ease(prog(panelAt, 220)); if (a < 1f) animating = true
        val h = stripH; val L = kbL + side; val R = kbR - side
        val dy = (1f - a) * dp(8f)
        val more = RectF(R - dp(100f), dp(7f), R - dp(48f), h - dp(7f))
        val done = RectF(R - dp(44f), 0f, R, h)
        stripSlots += "z:more" to more; stripSlots += "z:done" to done
        text.typeface = gsfMed; text.textSize = dp(13f); text.textAlign = Paint.Align.LEFT; text.color = t.modText.mul(a)
        val lab = if (kbSize() < 0.33f) "Kompakt" else if (kbSize() < 0.66f) "Normal" else "Luftig"
        c.drawText(lab, L + dp(10f), h / 2 + dp(4.5f) + dy, text)
        text.textAlign = Paint.Align.CENTER
        sizeTrack.set(L + dp(84f), h / 2 - dp(3f) + dy, more.left - dp(18f), h / 2 + dp(3f) + dy)
        fill.color = t.mod.mul(a); c.drawRoundRect(sizeTrack, dp(3f), dp(3f), fill)
        for (k in 0..2) { fill.color = t.hint.alpha(110).mul(a); c.drawCircle(sizeTrack.left + sizeTrack.width() * k / 2f, sizeTrack.centerY(), dp(2.2f), fill) }
        val x = sizeTrack.left + sizeTrack.width() * kbSize()
        fill.color = t.accent.mul(a)
        c.drawRoundRect(sizeTrack.left, sizeTrack.top, x, sizeTrack.bottom, dp(3f), dp(3f), fill)
        c.drawCircle(x, sizeTrack.centerY(), dp(if (sizeSliding) 12f else 10f), fill)
        fill.color = (if (pressedSlot == "z:more") t.accent else t.mod).mul(a)
        c.drawRoundRect(more, more.height() / 2, more.height() / 2, fill)
        icon(c, Ic.SETTINGS, more.centerX(), more.centerY(), 18f, (if (pressedSlot == "z:more") t.accentText else t.modText).mul(a), false)
        icon(c, Ic.CHECK, done.centerX(), done.centerY() + dy, 22f, t.modText.mul(a), false)
    }

    private fun sizeSlideStart(x: Float) {
        sizeSliding = true; size0 = kbSize(); lastSizeTick = (size0 * 10).toInt()
        dragStartH = height
        sizeLive = 1f; dragWinH = contentH().toInt(); sizeLive = size0      // tall window while sliding: the app stays put
        l.onSizeDrag(true); requestLayout(); sizeSlideTo(x)
    }
    private fun sizeSlideTo(x: Float) {
        if (sizeTrack.width() <= 0f) return
        val ns = ((x - sizeTrack.left) / sizeTrack.width()).coerceIn(0f, 1f)
        if (abs(ns - sizeLive) > 0.002f) {
            sizeLive = ns
            val tick = (ns * 10).toInt(); if (tick != lastSizeTick) { lastSizeTick = tick; l.feedback() }
            relayout(); invalidate()
        }
    }
    private fun sizeSlideEnd() {
        sizeSliding = false; Prefs.setKbSize(context, kbSize())
        dragWinH = 0; dragStartH = 0
        l.onSizeDrag(false); requestLayout(); relayout(); invalidate()
    }

    private val sideHits = ArrayList<Pair<String, RectF>>()
    private var resizing = false
    private var pressedSide: String? = null

    /** The free strip beside the one-handed keyboard: swap side, back to full width, grip to resize. */
    private fun drawSidePanel(c: Canvas) {
        sideHits.clear()
        if (landscape() || oneP <= 0.01f) return
        val a = oneP.coerceIn(0f, 1f)
        val right = sideP >= 0.5f
        val pl = if (right) 0f else kbR; val pr = if (right) kbL else width.toFloat()
        if (pr - pl < dp(30f)) return
        val cx = (pl + pr) / 2
        val top = keysTop; val bottom = keysTop + keysH
        val cy = (top + bottom) / 2
        val bs = min(dp(44f), pr - pl - dp(8f))
        val items = listOf("swap" to (if (right) Ic.CHEV_L else Ic.CHEV_R), "full" to Ic.EXPAND, "pal" to Ic.PALETTE, "set" to Ic.SETTINGS)
        val gapY = dp(10f)
        val totalH = items.size * bs + (items.size - 1) * gapY
        items.forEachIndexed { i, (id, ic) ->
            val y = cy - totalH / 2 + i * (bs + gapY)
            val rr = RectF(cx - bs / 2, y, cx + bs / 2, y + bs)
            sideHits += id to rr
            fill.color = (if (pressedSide == id) t.accent else t.mod).mul(a)
            c.drawRoundRect(rr, bs / 2, bs / 2, fill)
            icon(c, ic, rr.centerX(), rr.centerY(), 20f, (if (pressedSide == id) t.accentText else t.modText).mul(a), false)
        }
        // grip on the keyboard's inner edge
        val gx = if (right) kbL else kbR
        fill.color = t.hint.alpha(if (resizing) 200 else 110).mul(a)
        c.drawRoundRect(gx - dp(2f), cy - dp(28f), gx + dp(2f), cy + dp(28f), dp(2f), dp(2f), fill)
    }

    /** Touch in the side panel: returns true if it was handled. */
    private fun sideTouch(e: MotionEvent): Boolean {
        if (!oneOn() || panelMode()) return false
        val right = sideP >= 0.5f
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (y < keysTop) return false
                val inPanel = if (right) x < kbL + dp(10f) else x > kbR - dp(10f)
                if (!inPanel) return false
                pressedSide = sideHits.firstOrNull { it.second.contains(x, y) }?.first
                if (pressedSide == null) resizing = true
                l.feedback(); invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (resizing) {
                    val w = if (right) width - x else x
                    oneScale = (w / width).coerceIn(0.6f, 0.92f); relayout(); return true
                }
                return pressedSide != null
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (resizing) { resizing = false; Prefs.setOneScale(context, oneScale); l.feedback(); invalidate(); return true }
                val id = pressedSide ?: return false
                pressedSide = null; invalidate()
                if (e.actionMasked == MotionEvent.ACTION_UP && sideHits.any { it.first == id && it.second.contains(x, y) }) when (id) {
                    "swap" -> animOne(1f, if (right) 0f else 1f)
                    "full" -> animOne(0f, sideP)
                    "pal" -> l.onCycleTheme()
                    "set" -> l.onSettings()
                }
                return true
            }
        }
        return false
    }

    private fun setVolumeAt(x: Float) {
        if (volTrack.width() <= 0f) return
        Prefs.setSoundVolume(context, (((x - volTrack.left) / volTrack.width()) * 100).toInt().coerceIn(0, 100))
        if (!Prefs.sound(context)) Prefs.setSound(context, true)
        invalidate()
    }

    private var pressedEmoji: String? = null
    private fun drawEmoji(c: Canvas) {
        // time-based physics: fling, glide to a tapped section, elastic ends
        val t1 = now(); val dt = (if (emLast == 0L) 16L else t1 - emLast).coerceIn(1L, 40L).toFloat(); emLast = t1
        val maxS = max(0f, emContentH - emArea.height())
        if (!emActive) {
            if (!emTarget.isNaN()) {
                emScroll += (emTarget - emScroll) * (1f - kotlin.math.exp(-dt / 70f))
                if (abs(emTarget - emScroll) < 0.5f) { emScroll = emTarget; emTarget = Float.NaN }
                animating = true
            } else if (abs(emVel) > 0.01f) { emScroll -= emVel * dt; emVel *= kotlin.math.exp(-dt / 330f); animating = true }
            if (emScroll < 0f) { emScroll += (0f - emScroll) * (1f - kotlin.math.exp(-dt / 80f)); emVel *= 0.6f; animating = true }
            if (emScroll > maxS) { emScroll += (maxS - emScroll) * (1f - kotlin.math.exp(-dt / 80f)); emVel *= 0.6f; animating = true }
        }
        val mp = ease(prog(modeAt, 300))
        if (mp < 1f) animating = true
        emojiPaint.textSize = min(emCellH * 0.64f, dp(29f))
        c.save(); c.clipRect(emArea)
        val top = emArea.top - emScroll
        for ((si, sec) in emSections.withIndex()) {
            val sy = top + emStart[si]
            val rows = if (sec.list.isEmpty()) 1 else (sec.list.size + emCols - 1) / emCols
            val ey = sy + emHeader + rows * emCellH
            if (ey < emArea.top || sy > emArea.bottom) continue
            text.textAlign = Paint.Align.LEFT; text.typeface = gsfMed; text.textSize = dp(13f); text.color = t.hint
            c.drawText(sec.name, emArea.left + dp(6f), sy + dp(20f), text)
            text.textAlign = Paint.Align.CENTER
            if (sec.list.isEmpty()) {
                text.typeface = gsf; text.textSize = dp(13f); text.color = t.hint
                c.drawText("Emojier du använder hamnar här", emArea.centerX(), sy + emHeader + emCellH * 0.6f, text)
                continue
            }
            val r0 = ((emArea.top - sy - emHeader) / emCellH).toInt().coerceAtLeast(0)
            val r1 = ((emArea.bottom - sy - emHeader) / emCellH).toInt().coerceAtMost(rows - 1)
            for (row in r0..r1) for (col in 0 until emCols) {
                val e = sec.list.getOrNull(row * emCols + col) ?: break
                val cx = emArea.left + (col + 0.5f) * emCell; val cy = sy + emHeader + (row + 0.5f) * emCellH
                if (pressedEmoji == e) { fill.color = t.pressed; c.drawCircle(cx, cy, min(emCell, emCellH) / 2 - dp(2f), fill) }
                val ip = if (mp >= 1f) 1f else ((mp * 1.8f) - col * 0.05f - row * 0.06f).coerceIn(0f, 1f)
                emojiPaint.alpha = (255 * ip).toInt()
                if (ip < 1f) { c.save(); val s = 0.7f + 0.3f * ip; c.scale(s, s, cx, cy) }
                c.drawText(e, cx, cy + emojiPaint.textSize * 0.36f, emojiPaint)
                if (ip < 1f) c.restore()
            }
        }
        emojiPaint.alpha = 255
        c.restore()
        // tabs with a gliding highlight on the section in view
        val cur = emStart.indexOfLast { it <= emScroll + dp(4f) }.coerceAtLeast(0)
        emojiCat = cur
        emojiTabs.getOrNull(cur)?.second?.let { tr ->
            val tx = tr.centerX()
            emTabX = if (emTabX.isNaN()) tx else emTabX + (tx - emTabX) * (1f - kotlin.math.exp(-dt / 60f))
            if (abs(tx - emTabX) > 0.5f) animating = true
            val hw = min(tr.width(), dp(40f)) / 2; val hh = (tr.height() - 2 * gapY) / 2
            fill.color = t.mod; c.drawRoundRect(emTabX - hw, tr.centerY() - hh, emTabX + hw, tr.centerY() + hh, hh, hh, fill)
        }
        for ((i, r) in emojiTabs) {
            icon(c, emSections[i].icon, r.centerX(), r.centerY(), 20f, if (i == cur) t.modText else t.hint, i == cur)
        }
    }

    // key preview bubble: grows out of the key on press, fades after release
    private var previewKR: KR? = null
    private var previewDown = 0L
    private var previewUp = 0L
    private fun drawPreview(c: Canvas) {
        val kr = previewKR ?: return
        if (popup != null) return
        val inP = ease(prog(previewDown, 70))
        val outP = if (previewUp != 0L) ease(prog(previewUp, 120)) else 0f
        if (outP >= 1f) { previewKR = null; return }
        animating = animating || inP < 1f || previewUp != 0L
        val a = inP * (1f - outP)
        val r = RectF(kr.r).apply { inset(gapX, gapY) }
        val bw = max(r.width() + dp(8f), dp(44f)); val bh = rowH * 1.05f
        val left = (r.centerX() - bw / 2).coerceIn(dp(2f), width - bw - dp(2f))
        val top = max(dp(2f), r.top - bh - dp(4f))
        val b = RectF(left, top, left + bw, top + bh)
        c.save()
        // grows out of the key, and on release shrinks back down into it (no fade in mid-air)
        val s = (0.75f + 0.25f * inP) * (1f - 0.45f * outP)
        c.translate(0f, (r.centerY() - b.centerY()) * 0.85f * outP)
        c.scale(s, s, b.centerX(), b.bottom)
        fill.color = t.popup.mul(a)
        fill.setShadowLayer(dp(6f), 0f, dp(2f), Color.BLACK.alpha((64 * a).toInt()))
        c.drawRoundRect(b, dp(12f), dp(12f), fill)
        fill.clearShadowLayer()
        if (t.glass == 2) liquidRim(c, b, dp(12f), false, a)
        text.typeface = gsf; text.textSize = dp(30f); text.color = t.popupText.mul(a)
        c.drawText(caseOf(kr.key.label), b.centerX(), b.centerY() + dp(10.5f), text)
        c.restore()
    }

    // long-press popup
    private class Popup(val items: List<String>, val rects: List<RectF>, val bg: RectF, var sel: Int, val at: Long)
    private var popup: Popup? = null

    private fun openPopup(kr: KR) {
        val items = kr.key.alts.map { caseOf(it) }
        if (items.isEmpty()) return
        val cw = max(dp(40f), kr.r.width() - 2 * gapX); val ch = rowH
        val total = cw * items.size
        val left = (kr.r.centerX() - cw / 2).coerceAtMost(width - total - dp(4f)).coerceAtLeast(dp(4f))
        val top = max(dp(2f), kr.r.top - ch - dp(2f))
        val rects = items.indices.map { RectF(left + it * cw, top, left + (it + 1) * cw, top + ch) }
        popup = Popup(items, rects, RectF(left - dp(4f), top - dp(4f), left + total + dp(4f), top + ch + dp(4f)), 0, now())
        l.feedback(true)
        invalidate()
    }

    private fun drawPopup(c: Canvas) {
        val p = popup ?: return
        val inP = ease(prog(p.at, 150))
        if (inP < 1f) animating = true
        c.save()
        c.scale(0.85f + 0.15f * inP, 0.85f + 0.15f * inP, p.rects[0].centerX(), p.bg.bottom)
        fill.color = t.popup.mul(inP)
        fill.setShadowLayer(dp(8f), 0f, dp(3f), Color.BLACK.alpha((72 * inP).toInt()))
        c.drawRoundRect(p.bg, dp(14f), dp(14f), fill)
        fill.clearShadowLayer()
        if (t.glass == 2) liquidRim(c, p.bg, dp(14f), false, inP)
        p.items.forEachIndexed { i, s ->
            val r = p.rects[i]
            if (i == p.sel) { fill.color = t.accent.mul(inP); c.drawRoundRect(RectF(r).apply { inset(dp(2f), dp(2f)) }, dp(10f), dp(10f), fill) }
            text.typeface = gsf; text.textSize = dp(if (s.length > 2) 15f else 22f)
            text.color = (if (i == p.sel) t.accentText else t.popupText).mul(inP)
            c.drawText(s, r.centerX(), r.centerY() + text.textSize * 0.35f, text)
        }
        c.restore()
    }

    // ---- panels --------------------------------------------------------------------------------
    internal val clip = ClipPanel(this)
    internal val tools = ToolsPanel(this)
    private fun panelMode() = mode == Mode.GEMINI || mode == Mode.CLIP || mode == Mode.TOOLS
    fun openClip() { l.refreshClips(); clip.open(); mode = Mode.CLIP }
    fun clipChanged() { if (mode == Mode.CLIP) clip.refresh() }
    fun openTools() { tools.open(); mode = Mode.TOOLS }
    private var fadePanel: Mode? = null
    private var fadePanelAt = 0L
    fun closePanel() { fadePanel = mode; fadePanelAt = now(); mode = Mode.LETTERS; l.onModeChanged() }

    // ---- Gemini panel ------------------------------------------------------------------------
    internal val gem = GeminiPanel(this)

    fun openGemini(sources: List<Pair<String, String>>) {
        gem.open(sources)
        mode = Mode.GEMINI
    }
    fun geminiResult(result: String?, error: String?) = gem.result(result, error)
    /** Shows Gemini working on a composed text, then its result with "Infoga". */
    fun geminiCompose(prompt: String) { gem.composeRun(prompt); mode = Mode.GEMINI }

    /** Live chat translation: target language while active, and the latest translation of what you typed. */
    var liveLang: String? = null
        set(v) { field = v; stripAt = now(); invalidate() }
    var livePreview = ""
        set(v) { if (field != v) { field = v; livePreviewAt = now(); invalidate() } }
    private var livePreviewAt = 0L
    var liveIsNote = false
    var calChip: DateFind.Hit? = null
        set(v) { if (field?.label != v?.label) { field = v; calAt = now(); invalidate() } }
    private var calAt = 0L
    fun geminiReplies(list: List<String>) = gem.replies(list)
    fun openGeminiLang() { gem.openChatLang(); mode = Mode.GEMINI }

    // ---- Översätt: their latest messages, translated, in a card right above the keyboard ----
    /** null = no card; empty = reading the chat. Pairs are (original, translated). */
    var transItems: List<Pair<String, String>>? = null
        set(v) { val was = field; field = v; if ((was == null) != (v == null)) { transAt = now(); requestLayout() } else if (v != null && was != null && was.isEmpty() && v.isNotEmpty()) { transAt = now(); requestLayout() }; invalidate() }
    var transNote: String? = null
        set(v) { field = v; requestLayout(); invalidate() }
    var transFrom: String? = null
    private var transAt = 0L
    private var transPressed: String? = null
    private val transHits = ArrayList<Pair<String, RectF>>()
    private val cardText = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val cardLayouts = HashMap<String, StaticLayout>()

    private fun cardLayout(s: String, size: Float, w: Int, lines: Int, tf: Typeface?): StaticLayout {
        val k = "$s|$size|$w|$lines"
        return cardLayouts.getOrPut(k) {
            if (cardLayouts.size > 40) cardLayouts.clear()
            cardText.textSize = dp(size); cardText.typeface = tf
            StaticLayout.Builder.obtain(s, 0, s.length, cardText, w.coerceAtLeast(10)).setMaxLines(lines)
                .setEllipsize(TextUtils.TruncateAt.END).build()
        }
    }

    var transPicking = false
        set(v) { field = v; requestLayout(); invalidate() }
    private var pickScroll = 0f
    private var pickMax = 0f
    private var pickAt = 0L
    private var pickDownY = 0f
    private var pickLastY = 0f
    private var pickDragged = false

    /** Their language, chosen right here in the card – no trip to another panel. */
    private fun drawPicker(c: Canvas, h: Float) {
        transHits.clear()
        val L = side + dp(4f); val R = width - side - dp(4f)
        text.textAlign = Paint.Align.LEFT; text.typeface = gsfMed; text.textSize = dp(13f); text.color = t.hint
        c.drawText("Vilket språk skriver de?", L + dp(6f), dp(25f), text)
        text.textAlign = Paint.Align.CENTER
        val cols = 3; val gap = dp(6f); val ch = dp(40f)
        val cw = (R - L - gap * (cols - 1)) / cols
        val list = Gemini.languages
        val top = dp(38f)
        pickMax = max(0f, ((list.size + cols - 1) / cols) * (ch + gap) - (h - top - dp(6f)))
        val sy = pickScroll.coerceIn(0f, pickMax)
        val cur = liveLang
        c.save(); c.clipRect(0f, top - dp(2f), width.toFloat(), h)
        list.forEachIndexed { i, l ->
            val p = ease(((now() - pickAt - min(i, 18) * 14).toFloat() / 240f).coerceIn(0f, 1f)); if (p < 1f) animating = true
            val x = L + (i % cols) * (cw + gap); val y = top + (i / cols) * (ch + gap) - sy + (1f - p) * dp(8f)
            if (y + ch < top || y > h) return@forEachIndexed
            val r = RectF(x, y, x + cw, y + ch)
            val sel = l == cur || transPressed == "p:$l"
            fill.color = (if (sel) t.accent else t.key).mul(p); c.drawRoundRect(r, ch / 2, ch / 2, fill)
            text.typeface = gsfMed; text.textSize = dp(14f); text.color = (if (sel) t.accentText else t.text).mul(p)
            c.drawText(TextUtils.ellipsize(l, text, cw - dp(10f), TextUtils.TruncateAt.END).toString(), r.centerX(), r.centerY() + dp(5f), text)
            transHits += "p:$l" to r
        }
        c.restore()
    }

    private fun cardContentH(): Float {
        if (transPicking) return dp(236f)
        val items = transItems ?: return 0f
        if (transNote != null) return dp(if (transNote!!.contains("Tillgänglighet")) 134f else 96f)
        if (items.isEmpty()) return dp(74f)
        val w = (width * 0.8f).toInt() - dp(28f).toInt()
        var h = dp(40f)
        for ((o, tr) in items) h += cardLayout(tr, 16f, w, 3, gsf).height + (if (o.trim().equals(tr.trim(), true)) 0 else cardLayout(o, 12.5f, w, 1, gsf).height) + dp(26f)
        return min(h + dp(6f), dp(300f))
    }

    /** Top band: the grip plus (when translating) the card. */
    private fun cardH(): Float {
        if (width == 0) return 0f
        return gripH + cardContentH()
    }

    private fun drawTransCard(c: Canvas, h: Float) {
        if (transPicking) { drawPicker(c, h); return }
        val items = transItems ?: return
        transHits.clear()
        val p = ease(prog(transAt, 360)); if (p < 1f) animating = true
        val L = side + dp(4f); val R = width - side - dp(4f)
        // header: what is happening, and "Hela skärmen" for the big view
        text.textAlign = Paint.Align.LEFT; text.typeface = gsfMed; text.textSize = dp(13f); text.color = t.hint
        val same = items.isNotEmpty() && items.all { it.first.trim().equals(it.second.trim(), true) }
        val head = when { transNote != null -> "Översätt"; items.isEmpty() -> "Läser chatten…"; same -> "Redan på svenska"; else -> "${transFrom ?: "Deras språk"} → svenska" }
        c.drawText(head, L + dp(6f), dp(25f), text)
        if (transNote == null) {
            text.textAlign = Paint.Align.RIGHT; text.color = t.accent
            val full = "Hela skärmen"; val fw = text.measureText(full)
            c.drawText(full, R - dp(6f), dp(25f), text)
            transHits += "full" to RectF(R - fw - dp(16f), 0f, R, dp(40f))
        }
        text.textAlign = Paint.Align.CENTER
        if (transNote != null) {
            val w = (R - L - dp(12f)).toInt()
            val sl = cardLayout(transNote!!, 14f, w, 3, gsf)
            cardText.color = t.text
            c.save(); c.translate(L + dp(6f), dp(36f)); sl.draw(c); c.restore()
            if (transNote!!.contains("Tillgänglighet")) {
                text.typeface = gsfMed; text.textSize = dp(14f)
                val bw = text.measureText("Slå på") + dp(36f)
                val br = RectF(R - bw - dp(6f), h - dp(42f), R - dp(6f), h - dp(8f))
                fill.color = if (transPressed == "a11y") t.pressed else t.accent
                c.drawRoundRect(br, br.height() / 2, br.height() / 2, fill)
                text.color = t.accentText; c.drawText("Slå på", br.centerX(), br.centerY() + dp(5f), text)
                transHits += "a11y" to br
            }
            return
        }
        if (items.isEmpty()) {
            // soft shimmer while the chat is read
            val sh = ((now() % 1400L) / 1400f)
            for (k in 0 until 2) {
                val y = dp(40f) + k * dp(18f)
                val wBar = (R - L) * (if (k == 0) 0.7f else 0.45f)
                fill.color = t.mod; c.drawRoundRect(L + dp(6f), y, L + dp(6f) + wBar, y + dp(10f), dp(5f), dp(5f), fill)
                fill.color = t.text.alpha(30)
                val sx = L + dp(6f) + (wBar + dp(60f)) * sh - dp(60f)
                c.save(); c.clipRect(L + dp(6f), y, L + dp(6f) + wBar, y + dp(10f)); c.drawRect(sx, y, sx + dp(60f), y + dp(10f), fill); c.restore()
            }
            animating = true
            return
        }
        // their messages, translated, popping in one by one (newest at the bottom, like the chat)
        val w = (width * 0.8f).toInt() - dp(28f).toInt()
        var y = dp(40f)
        items.forEachIndexed { i, (o, tr) ->
            val k = ((now() - transAt - i * 90).toFloat() / 380f).coerceIn(0f, 1f)
            val sp = if (k <= 0f) 0f else { val c1 = 0.9f; val x = k - 1f; 1f + (c1 + 1f) * x * x * x + c1 * x * x }
            if (k < 1f) animating = true
            val dup = o.trim().equals(tr.trim(), true)
            val sl = cardLayout(tr, 16f, w, 3, gsf); val so = cardLayout(if (dup) " " else o, 12.5f, w, 1, gsf)
            var mw = 0f; for (li in 0 until sl.lineCount) mw = max(mw, sl.getLineWidth(li))
            for (li in 0 until so.lineCount) mw = max(mw, so.getLineWidth(li))
            val bh = sl.height + (if (dup) 0 else so.height) + dp(18f)
            val r = RectF(L, y, L + mw + dp(28f), y + bh)
            if (r.bottom > h) return@forEachIndexed
            c.save(); c.scale(sp, sp, r.left, r.bottom)
            fill.color = if (transPressed == "m:$i") t.pressed else t.key
            c.drawRoundRect(r, dp(18f), dp(18f), fill)
            cardText.textSize = dp(16f); cardText.typeface = gsf; cardText.color = t.text
            c.save(); c.translate(r.left + dp(14f), r.top + dp(8f)); sl.draw(c); c.restore()
            cardText.textSize = dp(12.5f); cardText.color = t.hint
            if (!dup) { c.save(); c.translate(r.left + dp(14f), r.top + dp(10f) + sl.height); so.draw(c); c.restore() }
            c.restore()
            transHits += "m:$i" to r
            y += bh + dp(8f)
        }
    }

    private var gripping = false
    private fun gripTouch(e: MotionEvent) {
        when (e.actionMasked) {
            // full width always: dragging changes the key height and the space between keys
            MotionEvent.ACTION_DOWN -> {
                if (panelMode()) return
                gripping = true; pressedSlot = null
                removeCallbacks(longPress); removeCallbacks(repeat)
                size0 = kbSize(); dropRaw0 = e.rawY; sizeAt = now(); lastSizeTick = (size0 * 10).toInt()
                dragStartH = height
                sizeLive = 1f; dragWinH = contentH().toInt(); sizeLive = size0   // window at its tallest while you drag
                l.onSizeDrag(true); requestLayout(); l.feedback(); invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!gripping) return
                val ns = (size0 + (dropRaw0 - e.rawY) / dp(20f * letterRows())).coerceIn(0f, 1f)
                if (abs(ns - sizeLive) > 0.002f) {
                    sizeLive = ns
                    val tick = (ns * 10).toInt(); if (tick != lastSizeTick) { lastSizeTick = tick; l.feedback() }
                    relayout(); invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!gripping) return
                gripping = false; sizeAt = now()
                Prefs.setKbSize(context, kbSize())
                dragWinH = 0; dragStartH = 0
                l.onSizeDrag(false); requestLayout(); relayout(); invalidate()
            }
        }
    }

    /** Grip pill: grows and lights up while you hold it; shows how big the keyboard is. */
    private fun drawGrip(c: Canvas) {
        if (panelMode()) return
        val k = if (gripping) 1f else 1f - ease(prog(sizeAt, 300))
        if (!gripping && k > 0f) animating = true
        val w = dp(40f) + dp(28f) * k; val hh = dp(4f) + dp(2f) * k
        val cy = gripH / 2 + dp(2f)
        fill.color = if (k > 0.01f) lerpColor(t.hint.alpha(120), t.accent, k) else t.hint.alpha(120)
        c.drawRoundRect(width / 2f - w / 2, cy - hh / 2, width / 2f + w / 2, cy + hh / 2, hh / 2, hh / 2, fill)
        if (gripping) {
            val pct = if (kbSize() < 0.33f) "Kompakt" else if (kbSize() < 0.66f) "Normal" else "Luftig"
            text.typeface = gsfMed; text.textSize = dp(12f); text.color = t.accentText
            val lw = text.measureText(pct) + dp(20f)
            fill.color = t.accent
            c.drawRoundRect(width / 2f + w / 2 + dp(8f), cy - dp(11f), width / 2f + w / 2 + dp(8f) + lw, cy + dp(11f), dp(11f), dp(11f), fill)
            c.drawText(pct, width / 2f + w / 2 + dp(8f) + lw / 2, cy + dp(4.2f), text)
        }
    }

    private fun cardTouch(e: MotionEvent, off: Float) {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) gripping = false
        if (gripping || (e.actionMasked == MotionEvent.ACTION_DOWN && e.y - off < gripH + dp(6f))) { gripTouch(e); return }
        val x = e.x; val y = e.y - off - gripH
        if (transPicking) {   // the language list scrolls; a tap picks
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pickDownY = y; pickLastY = y; pickDragged = false; transPressed = transHits.lastOrNull { it.second.contains(x, y) }?.first; invalidate() }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(y - pickDownY) > dp(8f)) { pickDragged = true; transPressed = null }
                    if (pickDragged) { pickScroll = (pickScroll - (y - pickLastY)).coerceIn(0f, pickMax); invalidate() }
                    pickLastY = y
                }
                MotionEvent.ACTION_UP -> {
                    val p = transPressed; transPressed = null
                    if (!pickDragged && p != null && p.startsWith("p:")) { l.feedback(); l.setChatLang(p.substring(2)); transPicking = false }
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> { transPressed = null; invalidate() }
            }
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { transPressed = transHits.lastOrNull { it.second.contains(x, y) }?.first; invalidate() }
            MotionEvent.ACTION_UP -> {
                val p = transPressed; transPressed = null
                if (p != null && transHits.any { it.first == p && it.second.contains(x, y) }) {
                    l.feedback()
                    if (p == "full") l.fullScreenTranslate()
                    else if (p == "a11y") l.openA11y()
                    else if (p.startsWith("m:")) transItems?.getOrNull(p.substring(2).toInt())?.let { l.clipCopy(it.second) }
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { transPressed = null; invalidate() }
        }
    }

    /** Komponera: while set, the strip is a prompt field and typing goes into it. */
    var composeText: String? = null
        set(v) { field = v; stripAt = now(); invalidate() }
    fun closeGemini() { mode = Mode.LETTERS; l.onModeChanged() }
    internal fun requestFrame() = postInvalidateOnAnimation()
    internal val listener get() = l

    // ---- touch -------------------------------------------------------------------------------
    private class Ptr(val id: Int, var kr: KR?, val x0: Float, val y0: Float, var x: Float, var y: Float)
    private val ptrs = LinkedHashMap<Int, Ptr>()
    private var primary = -1
    private var spaceMoved = false
    private var spaceAnchor = 0f
    private var lastShiftTap = 0L
    private var splitting = false
    private var splitStartGap = 0f
    private var splitStartDist = 0f
    private var lastTickGap = 0f
    // ---- trackpad: hold or drag the space bar; a glass puck follows your thumb softly, the letters fade,
    // and the cursor glides in any direction. Let go and the puck springs back into the space bar.
    private var trackOn = false
    private var trackAt = 0L
    private var trackOffAt = 0L
    private var puckX = 0f; private var puckY = 0f; private var puckVX = 0f; private var puckVY = 0f
    private var fingerX = 0f; private var fingerY = 0f
    private var lastFX = 0f; private var lastFY = 0f; private var lastFT = 0L
    private var accX = 0f; private var accY = 0f
    private var lastPuckT = 0L
    private var labelFade = 1f

    private fun spaceCenter(): PointF = keys.firstOrNull { it.key.t == T.SPACE }?.let { PointF(it.r.centerX(), it.r.centerY()) }
        ?: PointF(width / 2f, keysTop + keysH - rowH / 2)

    private fun startTrack(p: Ptr) {
        if (trackOn) return
        trackOn = true; spaceMoved = true; trackAt = now()
        val sc = spaceCenter()
        if (trackOffAt == 0L || now() - trackOffAt > 400) { puckX = sc.x; puckY = sc.y; puckVX = 0f; puckVY = 0f }
        fingerX = p.x; fingerY = p.y; lastFX = p.x; lastFY = p.y; lastFT = now(); accX = 0f; accY = 0f
        lastPuckT = now()
        p.kr?.let { pressUp(it) }
        l.feedback(true)
        invalidate()
    }

    private fun moveTrack(x: Float, y: Float) {
        val t1 = now(); val dt = max(1L, t1 - lastFT).toFloat()
        val dx = x - lastFX; val dy = y - lastFY
        val speed = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat() / dt   // px per ms
        val gain = 1f + ((speed / d - 0.15f) / 0.5f).coerceIn(0f, 1.6f)              // faster flicks travel further
        accX += dx * gain; accY += dy
        val stepX = dp(8.5f); val stepY = rowH * 0.8f
        var n = 0
        while (abs(accX) >= stepX) { val s1 = if (accX > 0) 1 else -1; n += s1; accX -= s1 * stepX }
        if (n != 0) l.onCursor(n)
        var m = 0
        while (abs(accY) >= stepY) { val s1 = if (accY > 0) 1 else -1; m += s1; accY -= s1 * stepY }
        if (m != 0) l.onCursorV(m)
        fingerX = x; fingerY = y; lastFX = x; lastFY = y; lastFT = t1
        invalidate()
    }

    private fun endTrack() { trackOn = false; trackOffAt = now(); l.feedback(); invalidate() }

    /** 0..1 how far the keyboard has turned into a trackpad. */
    private fun trackLevel(): Float = when {
        trackOn -> ease(prog(trackAt, 180))
        trackOffAt != 0L -> 1f - ease(prog(trackOffAt, 280))
        else -> 0f
    }

    private fun drawPuck(c: Canvas, tl: Float) {
        // soft spring toward the finger (or home to the space bar after release)
        val t1 = now(); val dt = ((t1 - lastPuckT) / 1000f).coerceIn(0f, 0.033f); lastPuckT = t1
        val target = if (trackOn) PointF(fingerX, fingerY) else spaceCenter()
        val k = 210f; val damp = 21f
        puckVX += (k * (target.x - puckX) - damp * puckVX) * dt
        puckVY += (k * (target.y - puckY) - damp * puckVY) * dt
        puckX += puckVX * dt; puckY += puckVY * dt
        if (tl <= 0.01f) return
        animating = true
        val sp = kotlin.math.hypot(puckVX.toDouble(), puckVY.toDouble()).toFloat()
        val stretch = (sp / dp(2400f)).coerceIn(0f, 0.38f)
        val ang = Math.toDegrees(kotlin.math.atan2(puckVY.toDouble(), puckVX.toDouble())).toFloat()
        val rad = dp(25f) * (0.6f + 0.4f * tl)
        c.save()
        c.translate(puckX, puckY); c.rotate(ang); c.scale(1f + stretch, 1f - stretch * 0.55f)
        val rr = RectF(-rad, -rad, rad, rad)
        fill.color = Color.BLACK.alpha((60 * tl).toInt())
        c.drawOval(RectF(rr).apply { offset(0f, dp(3f)) }, fill)
        fill.color = (if (t.glass > 0) t.accent.alpha(110) else t.accent.alpha(205)).mul(tl)
        c.drawOval(rr, fill)
        liquidRim(c, rr, rad, true, tl)
        fill.color = Color.WHITE.alpha((230 * tl).toInt())
        c.drawCircle(0f, 0f, dp(4f), fill)
        c.restore()
    }

    private val toolsLong = Runnable {
        if (mode == Mode.LETTERS || mode == Mode.SYM || mode == Mode.SYM2 || mode == Mode.EMOJI) { pressedSlot = null; openTools() }
    }
    private val longPress = Runnable {
        val p = ptrs[primary] ?: return@Runnable
        val kr = p.kr ?: return@Runnable
        when (kr.key.t) {
            T.CHAR -> openPopup(kr)
            T.SPACE -> if (!spaceMoved) startTrack(p)
            else -> {}
        }
    }
    private val repeat = object : Runnable {
        var n = 0
        override fun run() {
            if (ptrs[primary]?.kr?.key?.t != T.DEL) return
            l.onDelete(); n++
            postDelayed(this, if (n > 12) 35L else 60L)
        }
    }

    private fun hit(x: Float, y: Float): KR? {
        keys.firstOrNull { it.depth < 0.35f && it.r.contains(x, y) }?.let { return it }
        if (y < keysTop - dp(4f)) return null
        return keys.filter { it.depth < 0.35f }.minByOrNull { k ->
            val dx = if (x < k.r.left) k.r.left - x else if (x > k.r.right) x - k.r.right else 0f
            val dy = if (y < k.r.top) k.r.top - y else if (y > k.r.bottom) y - k.r.bottom else 0f
            dx * dx + dy * dy * 4
        }?.takeIf { k -> val dx = max(k.r.left - x, x - k.r.right); dx < dp(14f) }
    }

    private fun cancelAll() {
        removeCallbacks(longPress); removeCallbacks(repeat)
        ptrs.values.forEach { p -> p.kr?.let { pressUp(it) } }
        ptrs.clear(); primary = -1; popup = null
        if (previewKR != null && previewUp == 0L) previewUp = now()
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val shift = height - contentH() + cardH()
        val offT = height - contentH()
        if (e.actionMasked == MotionEvent.ACTION_DOWN) cardTouching = e.y - offT < cardH()
        if (cardTouching) { cardTouch(e, offT); return true }
        if (shift != 0f) {
            val ev = MotionEvent.obtain(e); ev.offsetLocation(0f, -shift)
            val r = touchMapped(ev); ev.recycle(); return r
        }
        return touchMapped(e)
    }

    private var cardTouching = false

    private fun touchMapped(e: MotionEvent): Boolean {
        if (!panelMode() && handleDrop(e)) return true
        if (dropP > 0.001f && !panelMode()) {
            val ev = MotionEvent.obtain(e); ev.transform(dropInv)
            val res = touchInner(ev); ev.recycle(); return res
        }
        return touchInner(e)
    }

    private fun handleDrop(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dropDrag = false; lifting = false

                val pt = floatArrayOf(e.x, e.y)
                if (dropP > 0.001f) dropInv.mapPoints(pt)
                stripTouch = false
                stripDownY = e.y; dropStart = dropP; lastDragY = e.y; lastDragT = now()
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount > 1) return dropDrag
                if (false) {
                    if (!dropDrag) {
                        dropDrag = true; pressedSlot = null; dropSim = false; stripDownY = e.y; dropStart = dropP
                        // window at full size while you drag (the app keeps its place), fitted again when you let go
                        dragStartH = height; dropStartH = dropP; dragWinH = (contentH()).toInt(); dropRaw0 = e.rawY
                        l.onSizeDrag(true); requestLayout()
                    }
                    val t1 = now(); val dt = ((t1 - lastDragT) / 1000f).coerceAtLeast(0.001f)
                    val np = (dropStart + (e.rawY - dropRaw0) / dp(170f)).coerceIn(-0.05f, 1.05f)
                    dropV = ((np - dropP) / dt).coerceIn(-12f, 12f)
                    dropP = np; lastDragY = e.y; lastDragT = t1
                    invalidate(); return true
                }
                return dropDrag
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dropDrag || lifting
                // it stays exactly where you let go (a little push carries it a bit further)
                if (dropDrag) { val tg = (dropP + dropV * 0.06f).coerceIn(0f, 1f).let { if (it < 0.06f) 0f else it }; animateDrop(tg); Prefs.setDropLevel(context, tg) }
                else if (lifting) { animateDrop(0f); Prefs.setDropLevel(context, 0f) }
                dropDrag = false; lifting = false; stripTouch = false
                return was
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun touchInner(e: MotionEvent): Boolean {
        if (sizeTouch(e)) return true
        if (mode == Mode.GEMINI) { gem.touch(e); return true }
        if (mode == Mode.CLIP) { clip.touch(e); return true }
        if (mode == Mode.TOOLS) { tools.touch(e); return true }
        if (mode == Mode.EMOJI && (emActive || e.actionMasked == MotionEvent.ACTION_DOWN) && emojiTouch(e)) return true
        if ((resizing || pressedSide != null || e.actionMasked == MotionEvent.ACTION_DOWN) && sideTouch(e)) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) { splitting = false; ptrs.clear() }
                if (splitting) return true
                val i = e.actionIndex; val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                if (y < keysTop && soundPanel && x > volTrack.left - dp(12f) && x < volTrack.right + dp(12f)) {
                    volDrag = true; setVolumeAt(x); return true
                }
                if (y < keysTop && sizePanel && x > sizeTrack.left - dp(16f) && x < sizeTrack.right + dp(16f)) {
                    sizeSlideStart(x); return true
                }
                if (y < keysTop) {
                    pressedSlot = stripSlots.firstOrNull { it.second.contains(x, y) }?.first
                    if (pressedSlot != null) { l.feedback(); l.sound(Sounds.KEY); invalidate() }
                    if (!sizePanel && (pressedSlot?.startsWith("t:") == true || (pressedSlot == null && suggestions.isEmpty() && !soundPanel))) postDelayed(toolsLong, 600)
                    return true
                }
                val kr = hit(x, y)
                // an earlier finger keeps its key (committed on its own release), but loses long-press
                removeCallbacks(longPress); removeCallbacks(repeat)
                if (popup != null) return true
                // fast two-thumb typing: the letter under the earlier finger is typed now, in the order you touched
                if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                    ptrs.values.filter { it.kr?.key?.t == T.CHAR && !trackOn && !rolling }.toList().forEach { op ->
                        val okr = op.kr!!; ptrs.remove(op.id); pressUp(okr)
                        if (previewKR != null) previewUp = now()
                        commit(resolve(op, okr))
                    }
                }
                ptrs[id] = Ptr(id, kr, x, y, x, y)
                primary = id
                if (kr == null) return true
                spaceMoved = false; spaceAnchor = x
                pressDown(kr)
                l.feedback()
                l.sound(when (kr.key.t) { T.DEL -> Sounds.DEL; T.SPACE -> Sounds.SPACE; T.ENTER -> Sounds.ENTER; else -> Sounds.KEY })
                if (kr.key.t == T.CHAR && showPopups && mode != Mode.NUM && mode != Mode.PHONE && kr.key.label.length <= 2) {
                    previewKR = kr; previewDown = now(); previewUp = 0L
                }
                when (kr.key.t) {
                    T.DEL -> { if (now() - lastSampleAt < 1500) lastSample = null
                        l.onDelete(); repeat.n = 0; postDelayed(repeat, 400) }
                    T.SHIFT -> {
                        val t0 = now()
                        shift = when { t0 - lastShiftTap < 320 && shift == 1 -> 2; shift > 0 -> 0; else -> 1 }
                        lastShiftTap = t0
                    }
                    T.CHAR -> if (kr.key.alts.isNotEmpty()) postDelayed(longPress, 330)
                    T.SPACE -> postDelayed(longPress, 550)
                    else -> {}
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (volDrag) { setVolumeAt(e.x); return true }
                if (sizeSliding) { sizeSlideTo(e.x); return true }
                for (i in 0 until e.pointerCount) ptrs[e.getPointerId(i)]?.let { it.x = e.getX(i); it.y = e.getY(i) }
                if (checkSplit()) return true
                val p = ptrs[primary] ?: return true
                val kr = p.kr ?: return true
                val pop = popup
                if (pop != null) {
                    val s = pop.rects.indexOfFirst { p.x >= it.left && p.x < it.right }
                    val sel = if (s >= 0) s else if (p.x < pop.rects.first().left) 0 else pop.items.size - 1
                    if (sel != pop.sel) { pop.sel = sel; l.feedback(); invalidate() }
                } else if (rolling || (rollOn() && mode == Mode.LETTERS && kr.key.t == T.CHAR &&
                        abs(p.y - p.y0) > dp(22f) && abs(p.y - p.y0) > abs(p.x - p.x0) * 1.5f)) {
                    if (!rolling) {
                        rolling = true; rollAnim?.cancel(); rollStart = rollPos; rollY0 = p.y
                        removeCallbacks(longPress); pressUp(kr); previewKR = null
                    }
                    rollPos = (rollStart - (p.y - rollY0) / (keysH / 3f)).coerceIn(-0.15f, 1.15f)
                    relayout()
                } else if (kr.key.t == T.SPACE) {
                    if (!trackOn && kotlin.math.hypot((p.x - p.x0).toDouble(), (p.y - p.y0).toDouble()) > dp(12f)) { removeCallbacks(longPress); startTrack(p) }
                    if (trackOn) moveTrack(p.x, p.y)
                } else if (kr.key.t == T.CHAR && !kr.r.contains(p.x, p.y) &&
                    kotlin.math.hypot((p.x - p.x0).toDouble(), (p.y - p.y0).toDouble()) > kr.r.width() * 0.6) {
                    val nk = hit(p.x, p.y)
                    if (nk != null && nk !== kr && nk.key.t == T.CHAR) {
                        removeCallbacks(longPress); pressUp(kr); pressDown(nk); p.kr = nk
                        if (previewKR != null) { previewKR = nk; previewDown = now() - 70; previewUp = 0L }
                        if (nk.key.alts.isNotEmpty()) postDelayed(longPress, 330)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                if (volDrag) { volDrag = false; l.sound(Sounds.KEY); invalidate(); return true }
                if (sizeSliding) { sizeSlideEnd(); return true }
                if (splitting) {
                    ptrs.remove(id)
                    if (ptrs.isEmpty() || e.actionMasked == MotionEvent.ACTION_UP) endSplit()
                    return true
                }
                removeCallbacks(toolsLong)
                if (mode == Mode.TOOLS) return true
                pressedSlot?.let { s -> pressedSlot = null; invalidate(); stripTap(s); return true }
                val p = ptrs.remove(id) ?: return true
                if (trackOn && id == primary) { endTrack(); primary = -1; p.kr?.let { pressUp(it) }; return true }
                if (rolling && id == primary) { rolling = false; primary = -1; rollTo(if (rollPos > 0.5f) 1f else 0f); return true }
                val kr = p.kr ?: return true
                pressUp(kr)
                if (id == primary) {
                    removeCallbacks(longPress); removeCallbacks(repeat)
                    if (previewKR != null) previewUp = now()
                    val pop = popup
                    if (pop != null) { l.onText(pop.items[pop.sel]); popup = null; invalidate() }
                    else commit(resolve(p, kr))
                    primary = -1
                } else commit(resolve(p, kr))
            }
            MotionEvent.ACTION_CANCEL -> { if (sizeSliding) sizeSlideEnd(); volDrag = false; pressedSlot = null; pressedEmoji = null; if (splitting) endSplit() else cancelAll() }
        }
        return true
    }

    /** Two thumbs on the keys moving apart (or together) drag the two halves; they follow until released. */
    private fun checkSplit(): Boolean {
        if (!Prefs.arcGesture(context) || !splittable() || popup != null) return false
        if (!splitting) {
            if (ptrs.size != 2) return false
            val (a, b) = ptrs.values.toList().let { if (it[0].x0 <= it[1].x0) it[0] to it[1] else it[1] to it[0] }
            if (a.kr == null || b.kr == null) return false
            if (a.x0 > width * 0.62f || b.x0 < width * 0.38f) return false
            val da = a.x - a.x0; val db = b.x - b.x0
            val t = dp(18f)
            val opening = da < -t && db > t
            val closing = arcNow() > 0f && da > t && db < -t
            if (!opening && !closing) return false
            if (abs(a.y - a.y0) > abs(da) * 1.2f || abs(b.y - b.y0) > abs(db) * 1.2f) return false
            splitting = true
            removeCallbacks(longPress); removeCallbacks(repeat)
            ptrs.values.forEach { p -> p.kr?.let { pressUp(it) } }
            previewKR = null; popup = null
            splitStartGap = arcNow(); splitStartDist = b.x - a.x; lastTickGap = arcNow()
            l.feedback(true)
        }
        if (ptrs.size >= 2) {
            val (a, b) = ptrs.values.toList().let { if (it[0].x <= it[1].x) it[0] to it[1] else it[1] to it[0] }
            arc = (splitStartGap + ((b.x - a.x) - splitStartDist) / (width * 0.45f)).coerceIn(0f, 1f)
            if (abs(arc - lastTickGap) > 0.14f) { lastTickGap = arc; l.feedback() }
            relayout()
        }
        return true
    }

    private fun endSplit() {
        splitting = false
        ptrs.clear(); primary = -1
        val target = if (arc < 0.12f) 0f else arc
        // reserve the room for the bend first (one window resize), then spring the keys into place
        arcCommitted = maxOf(arcCommitted, target)
        requestLayout()
        ValueAnimator.ofFloat(arc, target).apply {
            duration = 380; interpolator = OvershootInterpolator(1.3f)
            addUpdateListener { arc = (it.animatedValue as Float).coerceIn(0f, 1f); relayout() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(an: android.animation.Animator) { arcCommitted = target; requestLayout(); relayout() }
            })
            start()
        }
        Prefs.setArc(context, target)
        l.feedback(true)
    }

    // ---- precision -------------------------------------------------------------------------------
    // Learnt touch offset (as a fraction of key size): where you actually hit relative to key centres.
    private var biasX = Float.NaN
    private var biasY = Float.NaN
    private var lastSample: FloatArray? = null
    private var lastSampleAt = 0L

    private fun loadBias() { if (biasX.isNaN()) { biasX = Prefs.biasX(context); biasY = Prefs.biasY(context) } }

    /**
     * Picks the key for a tap like Gboard does: where the finger landed (corrected by your personal
     * offset) combined with how likely each letter is to come next in the word. Only taps near a key
     * edge can be re-decided; a tap in the middle of a key always gives that key.
     */
    private fun resolve(p: Ptr, kr: KR): KR {
        if (kr.key.t != T.CHAR || mode != Mode.LETTERS || !Prefs.precision(context)) { sample(p, kr); return kr }
        loadBias()
        val kw = kr.r.width(); val kh = kr.r.height()
        val moved = kotlin.math.hypot((p.x - p.x0).toDouble(), (p.y - p.y0).toDouble()) > kw * 0.6
        val tx = (if (moved) p.x else p.x0) - biasX * kw
        val ty = (if (moved) p.y else p.y0) - biasY * kh
        val prior = l.prior()
        var best = kr; var bestScore = -1.0
        for (k in keys) {
            if (k.key.t != T.CHAR || k.key.label.length != 1 || !k.key.label[0].isLetter() || k.depth >= 0.35f) continue
            val dx = (tx - k.r.centerX()) / (kw * 0.55f); val dy = (ty - k.r.centerY()) / (kh * 0.6f)
            val d2 = (dx * dx + dy * dy).toDouble()
            if (d2 > 4.0) continue
            val spatial = kotlin.math.exp(-d2)
            val lang = if (prior == null) 1.0 else 0.25 + 4.0 * (prior[k.key.label[0]] ?: 0f)
            val sc = spatial * lang
            if (sc > bestScore) { bestScore = sc; best = k }
        }
        // a tap well inside a key is never overruled
        val inner = RectF(kr.r).apply { inset(kw * 0.22f, kh * 0.2f) }
        val pick = if (inner.contains(tx, ty)) kr else best
        sample(p, pick)
        return pick
    }

    /** Records where you hit the key you meant; a quick backspace afterwards throws the sample away. */
    private fun sample(p: Ptr, kr: KR) {
        if (kr.key.t != T.CHAR) return
        lastSample?.let { applySample(it) }
        lastSample = floatArrayOf((p.x0 - kr.r.centerX()) / kr.r.width(), (p.y0 - kr.r.centerY()) / kr.r.height(),
            ((kr.r.centerX() - kbL) / kbW()).coerceIn(0f, 1f))
        lastSampleAt = now()
    }

    private fun applySample(s: FloatArray) {
        loadBias()
        if (kotlin.math.abs(s[0]) > 0.6f || kotlin.math.abs(s[1]) > 0.6f) return
        biasX = (biasX * 0.97f + s[0] * 0.03f).coerceIn(-0.25f, 0.25f)
        biasY = (biasY * 0.97f + s[1] * 0.03f).coerceIn(-0.25f, 0.25f)
        // a thumb reaching far undershoots toward itself: that tells which hand is typing
        if (offL.isNaN()) { offL = Prefs.offL(context); offR = Prefs.offR(context) }
        if (s.size > 2) {
            if (s[2] < 0.3f) offL = (offL * 0.96f + s[0] * 0.04f).coerceIn(-0.3f, 0.3f)
            if (s[2] > 0.7f) offR = (offR * 0.96f + s[0] * 0.04f).coerceIn(-0.3f, 0.3f)
        }
    }

    fun saveBias() {
        if (!biasX.isNaN()) Prefs.setBias(context, biasX, biasY)
        if (!offL.isNaN()) Prefs.setHandOffsets(context, offL, offR)
    }

    private fun commit(kr: KR) {
        if (kr.key.t == T.DEL && now() - lastSampleAt < 1500) lastSample = null
        val k = kr.key
        when (k.t) {
            T.CHAR -> { l.onText(caseOf(k.text)); post { smartRoll() } }
            T.SPACE -> if (!spaceMoved) { l.onSpace(); if (rollOn() && Prefs.smartRoll(context)) rollTo(1f) }
            T.ENTER -> l.onEnter()
            T.SYM -> { mode = Mode.SYM; l.onModeChanged() }
            T.SYM2 -> { mode = Mode.SYM2; l.onModeChanged() }
            T.ABC -> { mode = Mode.LETTERS; l.onModeChanged() }
            T.EMOJI -> openEmoji()
            T.DEL, T.SHIFT -> {}
        }
    }

    private fun openEmoji() {
        emScroll = 0f; emVel = 0f; emTarget = Float.NaN; emTabX = Float.NaN
        mode = Mode.EMOJI; l.onModeChanged()
        if (Prefs.recents(context).isEmpty()) post { scrollToSection(1); emScroll = emTarget.takeIf { !it.isNaN() } ?: 0f; emTarget = Float.NaN }
    }

    private fun stripTap(s: String) {
        if (s == "c:send") { l.composeSend(); return }
        if (s == "tip") { tip = null; stripAt = now(); return }
        if (s == "live:stop") { l.liveTranslateToggle(); return }
        if (s == "live:apply") { l.liveApply(); return }
        if (s == "live:lang") { transPicking = !transPicking; pickScroll = 0f; pickAt = now(); requestLayout(); invalidate(); return }
        if (s == "cal") { calChip?.let { l.addToCalendar(it) }; calChip = null; return }
        if (s == "c:close") { l.composeCancel(); return }
        if (s.startsWith("s:")) { l.onSuggestion(s.substring(2)); return }
        if (s == "r:chip") {
            val rc = recent ?: return
            if (rc.uri != null) l.clipPasteImage(rc.uri) else l.clipPaste(rc.text ?: "")
            recent = null; return
        }
        if (s.startsWith("t:")) {
            when (s.substring(2)) {
                "gem" -> l.onGemini()
                "mood" -> openEmoji()
                "clip" -> openClip()
                "vol" -> { soundPanel = true; panelAt = now(); invalidate() }
                "pal" -> l.onCycleTheme()
                "set" -> { sizePanel = true; panelAt = now(); invalidate() }
                "hand" -> if (oneOn()) animOne(0f, sideP) else animOne(1f, Prefs.oneSide(context))
                "kbd" -> l.onPickIme()
                "tr" -> l.quickTranslate()
                "hide" -> playExit { l.onHide() }
            }
            return
        }
        when (s.substring(2)) {
            "gem" -> l.onGemini()
            Ic.MOOD -> openEmoji()
            Ic.PASTE -> l.onPaste()
            Ic.SETTINGS -> l.onSettings()
            Ic.PALETTE -> l.onCycleTheme()
            Ic.HIDE -> playExit { l.onHide() }
            "hand" -> animOne(1f, Prefs.oneSide(context))
            "vol" -> { soundPanel = true; panelAt = now(); invalidate() }
            "mute" -> { Prefs.setSound(context, !Prefs.sound(context)); if (Prefs.sound(context)) l.sound(Sounds.KEY); invalidate() }
            "style" -> { Prefs.setSoundStyle(context, (Prefs.soundStyle(context) + 1) % Sounds.styles.size)
                if (!Prefs.sound(context)) Prefs.setSound(context, true)
                l.sound(Sounds.KEY); postDelayed({ l.sound(Sounds.SPACE) }, 150); invalidate() }
            "done" -> { soundPanel = false; stripAt = now(); invalidate() }
        }
        if (s.startsWith("z:")) when (s.substring(2)) {
            "done" -> { sizePanel = false; stripAt = now(); invalidate() }
            "more" -> { sizePanel = false; l.onSettings() }
        }
    }
}

/**
 * Gemini panel inside the keyboard: a glowing animated border, a scan sweep over the captured
 * text, action chips that float in, a shimmering "thinking" state and a reveal of the result.
 */
internal class GeminiPanel(private val v: KeyboardView) {
    private enum class Phase { SCAN, CHOOSE, FIX, LANG, LOADING, RESULT, ERROR, REPLIES }
    private var langForScreen = false
    private var langForChat = false
    private var replyList: List<String> = emptyList()
    private var lenLevel = 0f
    private var lenDrag = false
    private val lenTrack = RectF()

    fun replies(list: List<String>) { if (phase == Phase.LOADING) { replyList = list; go(Phase.REPLIES) } }
    fun openChatLang() { sources = emptyList(); openAt = now(); langForScreen = false; langForChat = true; go(Phase.LANG) }
    private var phase = Phase.SCAN
    private var phaseAt = 0L
    private var openAt = 0L
    private var sources: List<Pair<String, String>> = emptyList()   // label to text
    private var src = 0
    private var action: Gemini.Action? = null
    private var result = ""
    private var error = ""
    private var scroll = 0f
    private val hits = ArrayList<Pair<String, RectF>>()
    private var pressed: String? = null
    private var downY = 0f
    private var lastY = 0f
    private var dragged = false
    private val body = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private fun now() = SystemClock.uptimeMillis()
    private fun prog(t0: Long, dur: Int) = ((now() - t0).toFloat() / dur).coerceIn(0f, 1f)
    private fun ease(f: Float) = 1f - (1f - f).pow(3)
    private fun dp(x: Float) = v.dp(x)

    fun open(s: List<Pair<String, String>>) {
        sources = s; src = 0; result = ""; error = ""; scroll = 0f; action = null
        tabPrev = tabSel; tabAt = 0L
        openAt = now(); go(Phase.CHOOSE)
    }

    private var backTo = Phase.CHOOSE
    private fun go(p: Phase) {
        if (p == Phase.LANG) backTo = if (phase == Phase.FIX || phase == Phase.RESULT) phase else Phase.CHOOSE
        phase = p; phaseAt = now(); scroll = 0f; v.invalidate()
    }
    private val canBack get() = phase != Phase.CHOOSE && phase != Phase.SCAN

    fun composeRun(prompt: String) {
        sources = listOf("Beskrivning" to prompt); src = 0; result = ""; error = ""; scroll = 0f
        openAt = SystemClock.uptimeMillis(); action = Gemini.compose; go(Phase.LOADING)
        v.listener.geminiRun(Gemini.compose, prompt)
    }

    fun result(r: String?, e: String?) {
        if (phase != Phase.LOADING) return
        if (r != null) { result = r; go(Phase.RESULT) }
        else { error = e ?: "Något gick fel"; go(Phase.ERROR) }
    }

    private val area get() = RectF(0f, 0f, v.width.toFloat(), v.keysTop + v.keysH)

    fun drawHeader(c: Canvas, t: KbTheme) {
        val h = v.stripH
        val spin = if (phase == Phase.LOADING || phase == Phase.SCAN) (now() % 2400) / 2400f * 360f else 0f
        // back arrow slides in where the sparkle sits whenever there is somewhere to go back to
        val bp = if (canBack) ease(prog(phaseAt, 260)) else 0f
        if (bp < 1f && canBack) v.requestFrame()
        val back = RectF(v.side + dp(2f), 0f, v.side + dp(50f), h)
        hits.removeAll { it.first == "hback" }
        if (canBack) {
            hits += "hback" to back
            if (pressed == "hback") { v.fill.color = t.pressed; c.drawCircle(back.centerX(), back.centerY(), dp(19f), v.fill) }
            v.icon(c, Ic.BACK, back.centerX() - (1f - bp) * dp(8f), h / 2, 22f, t.text.alpha((255 * bp).toInt()), false)
        } else v.sparkle(c, v.side + dp(26f), h / 2, dp(22f), spin)
        v.text.textAlign = Paint.Align.LEFT
        v.text.typeface = v.gsfMed; v.text.textSize = dp(17f); v.text.color = t.text
        val title = when (phase) {
            Phase.SCAN -> "Läser texten…"; Phase.LOADING -> action?.label ?: "Gemini"
            Phase.RESULT -> action?.label ?: "Gemini"; Phase.CHOOSE -> "Vad vill du göra?"
            Phase.FIX -> "Fixa din text"; Phase.LANG -> "Välj språk"; Phase.REPLIES -> "Välj ett svar"; else -> "Gemini"
        }
        c.drawText(title, v.side + dp(48f), h / 2 + dp(6f), v.text)
        v.text.textAlign = Paint.Align.CENTER
        val close = RectF(v.width - v.side - dp(48f), 0f, v.width - v.side - dp(4f), h)
        hits.removeAll { it.first == "close" || it.first == "title" }
        hits += "close" to close
        if (false) {   // the language chip is gone: translations go to Swedish, replies follow the chat
            val label = "Språk: " + Prefs.lastLang(v.context)
            v.text.typeface = v.gsfMed; v.text.textSize = dp(13f)
            val w = v.text.measureText(label) + dp(26f)
            val chip = RectF(close.left - w - dp(4f), dp(8f), close.left - dp(4f), h - dp(8f))
            v.fill.color = if (pressed == "title") t.accent else t.mod
            c.drawRoundRect(chip, chip.height() / 2, chip.height() / 2, v.fill)
            v.text.color = if (pressed == "title") t.accentText else t.modText
            c.drawText(label, chip.centerX(), chip.centerY() + dp(4.5f), v.text)
            hits += "title" to chip
        }
        if (pressed == "close") { v.fill.color = t.pressed; c.drawCircle(close.centerX(), close.centerY(), dp(19f), v.fill) }
        v.icon(c, Ic.CLOSE, close.centerX(), close.centerY(), 22f, t.modText, false)
    }

    fun draw(c: Canvas, t: KbTheme, alpha: Float) {
        hits.removeAll { it.first != "close" && it.first != "hback" && it.first != "title" }
        val a = area
        val openP = ease(prog(openAt, 450))
        glow(c, a, openP * alpha)
        val top = v.keysTop + dp(4f)
        val box = RectF(v.side + dp(8f), top, v.width - v.side - dp(8f), a.bottom - dp(10f))
        val pp = ease(prog(phaseAt, 260))
        when (phase) {
            Phase.SCAN -> {
                val txt = sources.getOrNull(src)?.second ?: ""
                card(c, t, box, pp)
                textBlock(c, t, txt, box, pp * 0.9f, 0f)
                val sp = prog(phaseAt, 1300)
                if (sp >= 1f) go(Phase.CHOOSE)
            }
            Phase.CHOOSE -> tiles(c, t, box)
            Phase.FIX -> chips(c, t, box)
            Phase.REPLIES -> bubbles(c, t, box)
            Phase.LANG -> langChips(c, t, box)
            Phase.LOADING -> {
                card(c, t, box, 1f)
                val shimmerX = (now() % 1300) / 1300f
                for (i in 0 until 4) {
                    val lw = box.width() - dp(32f) - (if (i == 3) box.width() * 0.35f else 0f)
                    val r = RectF(box.left + dp(16f), box.top + dp(22f) + i * dp(26f), box.left + dp(16f) + lw, box.top + dp(36f) + i * dp(26f))
                    v.fill.shader = LinearGradient(box.left + (shimmerX * 2 - 0.6f) * box.width(), 0f, box.left + (shimmerX * 2 - 0.1f) * box.width(), 0f,
                        intArrayOf(t.mod, 0xFF8AB4F8.toInt().alpha(170), 0xFFC58AF9.toInt().alpha(170), t.mod), null, Shader.TileMode.CLAMP)
                    c.drawRoundRect(r, dp(7f), dp(7f), v.fill)
                }
                v.fill.shader = null
            }
            Phase.RESULT -> {
                val btnH = dp(48f)
                val tb = RectF(box.left, box.top, box.right, box.bottom - btnH - dp(8f))
                card(c, t, tb, 1f)
                val reveal = ease(prog(phaseAt, 650))
                textBlock(c, t, result, tb, 1f, scroll, reveal)
                buttons(c, t, RectF(box.left, box.bottom - btnH, box.right, box.bottom), pp,
                    if (action?.insert == true || sources.getOrNull(src)?.first == "Urklipp")
                        listOf("insert" to "Infoga", "copy" to "Kopiera", "again" to "Igen")
                    else listOf("replace" to "Ersätt", "insert" to "Infoga", "copy" to "Kopiera", "again" to "Igen"))
            }
            Phase.ERROR -> {
                card(c, t, box, pp)
                val msg = when (error) {
                    "nokey" -> "Lägg in din gratis Gemini-nyckel i Glastangents inställningar för att använda Gemini här.\n\n" +
                        "Översätt skärmen och Kopiera text fungerar utan nyckel."
                    "screenoff" -> "För att Gemini ska kunna läsa skärmen: slå på \"Glastangent – glasbakgrund\" under Tillgänglighet. Den tar bara en bild när du ber om det."
                    else -> error
                }
                textBlock(c, t, msg, RectF(box.left, box.top, box.right, box.bottom - dp(56f)), pp, 0f)
                buttons(c, t, RectF(box.left, box.bottom - dp(48f), box.right, box.bottom), pp,
                    if (error == "nokey") listOf("settings" to "Inställningar", "back" to "Tillbaka")
                    else if (error == "screenoff") listOf("a11y" to "Slå på", "back" to "Tillbaka")
                    else listOf("again" to "Försök igen", "back" to "Tillbaka"))
            }
        }
        v.requestFrame()
    }

    /** Flowing Gemini glow along the panel edge (GPU shader), plus a light wash while reading. */
    private fun glow(c: Canvas, a: RectF, alpha: Float) {
        if (alpha <= 0f) return
        val time = (now() % 600000) / 1000f
        Fx.glow(c, a, time, alpha, dp(26f), dp(16f))
        if (phase == Phase.SCAN || phase == Phase.LOADING) Fx.wash(c, a, time, alpha)
    }

    private fun card(c: Canvas, t: KbTheme, r: RectF, a: Float) {
        v.fill.color = t.key.let { it.alpha(((it ushr 24) * a).toInt()) }
        c.drawRoundRect(r, dp(18f), dp(18f), v.fill)
        if (t.glass == 2) v.liquidRim(c, r, dp(18f), false, a)
    }

    private var lastLayout: StaticLayout? = null
    private fun textBlock(c: Canvas, t: KbTheme, s: String, r: RectF, a: Float, scrollY: Float, reveal: Float = 1f) {
        body.typeface = v.gsf; body.textSize = dp(16f); body.color = t.text.alpha((255 * a).toInt())
        val w = (r.width() - dp(32f)).toInt().coerceAtLeast(10)
        val sl = StaticLayout.Builder.obtain(s, 0, s.length, body, w).setAlignment(TextLayout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(dp(3f), 1f).build()
        lastLayout = sl
        maxScroll = max(0f, sl.height - (r.height() - dp(32f)))
        c.save()
        c.clipRect(r.left + dp(8f), r.top + dp(8f), r.right - dp(8f), r.bottom - dp(8f))
        c.translate(r.left + dp(16f), r.top + dp(16f) - scrollY.coerceIn(0f, maxScroll))
        sl.draw(c)
        c.restore()
        if (reveal < 1f) { // soft reveal: a fading curtain slides down off the text
            val y = r.top + r.height() * reveal
            v.fill.shader = LinearGradient(0f, y - dp(40f), 0f, y + dp(10f), Color.TRANSPARENT, t.key.alpha(255), Shader.TileMode.CLAMP)
            c.save(); c.clipRect(r.left + dp(2f), r.top, r.right - dp(2f), r.bottom - dp(2f))
            c.drawRect(r.left, y - dp(40f), r.right, r.bottom, v.fill); c.restore()
            v.fill.shader = null
        }
    }
    private var maxScroll = 0f

    // ---- the four big tiles, each with a tiny looping animation that shows what it does ----
    // ---- "Vad vill du göra?": three big categories; tap one and its choices unfold ----
    private var openCat: String? = null
    private var prevCat: String? = null
    private var catAt = 0L
    private val catH = FloatArray(3)
    private fun setCat(id: String?) { prevCat = openCat; openCat = id; catAt = now(); v.listener.feedback(); v.invalidate() }

    /** The one panel spring (F7): soft, a hint of settle, the same everywhere. */
    @Suppress("UNUSED_PARAMETER")
    private fun spring(f: Float, c1: Float = 0.9f): Float { if (f <= 0f) return 0f; val k = 0.9f; val x = f.coerceAtMost(1f) - 1f; return 1f + (k + 1f) * x * x * x + k * x * x }

    // ---- "Vad vill du göra?": three tabs on top, the active tab's choices as big rows below ----
    private var tabSel = 0
    private var tabPrev = 0
    private var tabAt = 0L
    private val tabX = FloatArray(3); private val tabW = FloatArray(3)

    private fun tiles(c: Canvas, t: KbTheme, box: RectF) {
        val hasText = sources.any { it.second.isNotBlank() }
        // translation has one home now: the globe. Gemini keeps writing and the screen.
        val tabs = listOf("Skriv", "Från skärmen")
        val rows = listOf(
            listOf(Triple("write", "Skriv åt mig", "Säg vad – Gemini skriver"),
                Triple("fix", "Fixa min text", if (hasText) "Rätta, korta, byt ton" else "Skriv text först"),
                Triple("reply", "Svarsförslag", "Tre svar på chatten")),
            listOf(Triple("scan", "Kopiera text", "Plocka text från skärmen"),
                Triple("summary", "Sammanfatta", "Skärmen i tre punkter"),
                Triple("ask", "Fråga Gemini", "Om det som syns")),
        )
        if (tabSel > 1) tabSel = 0
        if (tabPrev > 1) tabPrev = 0
        // tabs: pills with an indicator that glides to the chosen one
        val tabH = dp(40f)
        v.text.typeface = v.gsfMed; v.text.textSize = dp(15f)
        var x = box.left
        for (k in tabs.indices) { tabW[k] = v.text.measureText(tabs[k]) + dp(36f); tabX[k] = x; x += tabW[k] + dp(8f) }
        val tp = if (tabAt == 0L) 1f else spring(prog(tabAt, 380), 0.8f)
        if (tabAt != 0L && prog(tabAt, 380) < 1f) v.requestFrame()
        val ix = tabX[tabPrev] + (tabX[tabSel] - tabX[tabPrev]) * tp
        val iw = tabW[tabPrev] + (tabW[tabSel] - tabW[tabPrev]) * tp
        for (k in tabs.indices) {
            val r = RectF(tabX[k], box.top, tabX[k] + tabW[k], box.top + tabH)
            v.fill.color = if (pressed == "tab:$k") t.pressed else t.key.let { it.alpha(max(it ushr 24, 90)) }
            c.drawRoundRect(r, tabH / 2, tabH / 2, v.fill)
            hits += "tab:$k" to r
        }
        v.fill.color = t.accent
        c.drawRoundRect(ix, box.top, ix + iw, box.top + tabH, tabH / 2, tabH / 2, v.fill)
        for (k in tabs.indices) {
            val on = k == tabSel
            v.text.color = if (on) lerpColor(t.text, t.accentText, tp) else t.text
            c.drawText(tabs[k], tabX[k] + tabW[k] / 2, box.top + tabH / 2 + dp(5.5f), v.text)
        }
        // rows for the chosen tab: glide in from the side you came from
        val list = rows[tabSel]
        val top = box.top + tabH + dp(10f)
        val gap = dp(8f)
        val rh = min(dp(68f), (box.bottom - top - gap * 2) / 3f)
        val dir = if (tabSel >= tabPrev) 1f else -1f
        list.forEachIndexed { i, (id, title, sub) ->
            val k = if (tabAt == 0L) ((now() - phaseAt - i * 60).toFloat() / 480f).coerceIn(0f, 1f)
                    else ((now() - tabAt - i * 55).toFloat() / 420f).coerceIn(0f, 1f)
            val p = spring(k, 0.9f)
            if (k < 1f) v.requestFrame()
            val base = RectF(box.left, top + i * (rh + gap), box.right, top + i * (rh + gap) + rh)
            val dim = id == "fix" && !hasText
            val a = k.coerceIn(0f, 1f) * (if (dim) 0.55f else 1f)
            val pr = if (pressed == "tile:$id") 0.97f else 1f
            c.save()
            c.translate((1f - p) * dp(40f) * dir, 0f)
            c.scale(pr, pr, base.centerX(), base.centerY())
            val rad = min(dp(22f), rh / 2)
            v.fill.color = t.key.let { it.alpha(((max(it ushr 24, 90)) * a).toInt()) }
            c.drawRoundRect(base, rad, rad, v.fill)
            if (t.glass == 2) v.liquidRim(c, base, rad, false, a)
            val isz = rh - dp(14f)
            val ill = RectF(base.left + dp(8f), base.centerY() - isz / 2, base.left + dp(8f) + isz, base.centerY() + isz / 2)
            illustrate(c, t, when (id) { "quick" -> "translate"; "fullscreen" -> "summary"; else -> id }, ill, a)
            v.text.textAlign = Paint.Align.LEFT
            val tx = ill.right + dp(12f); val maxW = base.right - tx - dp(12f)
            v.text.typeface = v.gsfMed; v.text.textSize = dp(16f); v.text.color = t.text.alpha((255 * a).toInt())
            c.drawText(title, tx, base.centerY() - dp(3f), v.text)
            v.text.typeface = v.gsf; v.text.textSize = dp(13f); v.text.color = t.hint.alpha((((t.hint ushr 24) and 255) * a).toInt())
            c.drawText(android.text.TextUtils.ellipsize(sub, v.text, maxW, android.text.TextUtils.TruncateAt.END).toString(), tx, base.centerY() + dp(16f), v.text)
            v.text.textAlign = Paint.Align.CENTER
            c.restore()
            hits += "tile:$id" to base
        }
    }

    /** Reply suggestions as chat bubbles that pop in one by one; tap one to send it to the text field. */
    private fun bubbles(c: Canvas, t: KbTheme, box: RectF) {
        var y = box.top + dp(4f)
        replyList.forEachIndexed { i, s ->
            val k = ((now() - phaseAt - i * 110).toFloat() / 420f).coerceIn(0f, 1f)
            val p = if (k <= 0f) 0f else { val c1 = 0.9f; val x = k - 1f; 1f + (c1 + 1f) * x * x * x + c1 * x * x }
            body.typeface = v.gsf; body.textSize = dp(15f); body.color = t.text
            val maxW = (box.width() * 0.86f).toInt()
            val sl = StaticLayout.Builder.obtain(s, 0, s.length, body, maxW - dp(32f).toInt()).setMaxLines(3)
                .setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            val bw = min(maxW.toFloat(), sl.width.toFloat().let { var mw = 0f; for (li in 0 until sl.lineCount) mw = max(mw, sl.getLineWidth(li)); mw } + dp(32f))
            val bh = sl.height + dp(22f)
            val r = RectF(box.right - bw, y, box.right, y + bh)
            if (r.bottom > box.bottom + dp(2f)) return@forEachIndexed
            c.save(); c.scale(p, p, r.right, r.bottom)
            v.fill.color = if (pressed == "rep:$i") t.accent else t.accent.alpha(80)
            c.drawRoundRect(r, dp(20f), dp(20f), v.fill)
            c.drawRoundRect(r.right - dp(20f), r.bottom - dp(14f), r.right, r.bottom, dp(4f), dp(4f), v.fill)
            body.color = if (pressed == "rep:$i") t.accentText else t.text
            c.save(); c.translate(r.left + dp(16f), r.top + dp(11f)); sl.draw(c); c.restore()
            c.restore()
            hits += "rep:$i" to r
            y += bh + dp(8f)
        }
    }

    /** Little looping drawings that show what each tile does. */
    private fun illustrate(c: Canvas, t: KbTheme, id: String, r: RectF, a: Float) {
        val time = (now() % 100000) / 1000f
        val f = v.fill
        f.color = t.mod.let { it.alpha(((max(it ushr 24, 120)) * a).toInt()) }
        c.drawRoundRect(r, min(dp(14f), r.height() / 2), min(dp(14f), r.height() / 2), f)
        c.save(); c.clipRect(r)
        val ac = t.accent
        val u = r.height() / dp(54f)    // scale the little drawings to the tile size
        when (id) {
            "translate" -> {
                val words = listOf("Hej", "Hello", "Hola", "Ciao")
                val k = (time / 1.2f).toInt(); val ph = (time / 1.2f) % 1f
                val out = ((ph - 0.75f) / 0.25f).coerceIn(0f, 1f)
                val inn = (ph / 0.2f).coerceIn(0f, 1f)
                v.text.typeface = v.gsfMed; v.text.textSize = dp(14f)
                v.text.color = t.text.alpha((255 * a * inn * (1f - out)).toInt())
                c.drawText(words[k % words.size], r.centerX(), r.centerY() + dp(5f) + (1f - inn) * dp(8f) - out * dp(8f), v.text)
                // tiny globe swirl
                v.stroke.color = ac.alpha((200 * a).toInt()); v.stroke.strokeWidth = dp(2f); v.stroke.shader = null
                c.drawArc(RectF(r).apply { inset(dp(5f), dp(5f)) }, time * 120f % 360f, 80f, false, v.stroke)
            }
            "scan" -> {
                for (i in 0 until 3) {
                    val y = r.top + dp(14f) + i * dp(12f)
                    val w = r.width() * (if (i == 2) 0.45f else 0.7f)
                    val sy = r.top + ((time * 0.9f) % 1f) * r.height()
                    val lit = y < sy
                    f.color = (if (lit) ac else t.hint).alpha(((if (lit) 230 else 110) * a).toInt())
                    c.drawRoundRect(r.left + dp(8f), y, r.left + dp(8f) + w, y + dp(5f), dp(2.5f), dp(2.5f), f)
                }
                val sy = r.top + ((time * 0.9f) % 1f) * r.height()
                f.shader = LinearGradient(0f, sy - dp(10f), 0f, sy + dp(2f), Color.TRANSPARENT, ac.alpha((150 * a).toInt()), Shader.TileMode.CLAMP)
                c.drawRect(r.left, sy - dp(10f), r.right, sy + dp(2f), f); f.shader = null
            }
            "write" -> {
                val ph = (time / 2.4f) % 1f
                for (i in 0 until 3) {
                    val lp = ((ph * 3f - i) ).coerceIn(0f, 1f)
                    val y = r.top + dp(15f) + i * dp(12f)
                    val full = r.width() * (if (i == 2) 0.4f else 0.66f)
                    f.color = t.text.alpha((170 * a).toInt())
                    c.drawRoundRect(r.left + dp(8f), y, r.left + dp(8f) + full * lp, y + dp(5f), dp(2.5f), dp(2.5f), f)
                    if (lp in 0.01f..0.99f) v.sparkle(c, r.left + dp(10f) + full * lp, y + dp(2.5f), dp(11f), time * 200f, a)
                }
            }
            "reply" -> {   // three bubbles pop up one after another
                val ph = (time / 2.4f) % 1f
                for (i in 0 until 3) {
                    val k = ((ph * 4f - i * 0.6f)).coerceIn(0f, 1f)
                    val kk = if (k <= 0f) 0f else { val c1 = 1.6f; val x = k - 1f; 1f + (c1 + 1f) * x * x * x + c1 * x * x }
                    val bw = r.width() * (if (i == 1) 0.5f else 0.62f); val bh = r.height() * 0.2f
                    val bx = if (i % 2 == 0) r.left + dp(5f) else r.right - dp(5f) - bw
                    val by = r.top + r.height() * (0.12f + i * 0.28f)
                    c.save(); c.scale(kk, kk, bx + bw / 2, by + bh / 2)
                    f.color = (if (i == 1) ac else t.text).alpha(((if (i == 1) 230 else 150) * a).toInt())
                    c.drawRoundRect(bx, by, bx + bw, by + bh, bh / 2, bh / 2, f)
                    c.restore()
                }
            }
            "summary" -> {   // many lines fold into three bullets
                val ph = (time / 2.6f) % 1f
                val fold = ((ph - 0.3f) / 0.3f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
                val n = 5
                for (i in 0 until n) {
                    val keep = i < 3
                    val y0 = r.top + r.height() * (0.18f + i * 0.15f)
                    val y1 = r.top + r.height() * (0.25f + (if (keep) i else 2) * 0.22f)
                    val y = y0 + (y1 - y0) * fold
                    val alpha = if (keep) 1f else 1f - fold
                    f.color = t.text.alpha((150 * a * alpha).toInt())
                    val x0 = r.left + dp(8f) * u + (if (keep) fold * dp(7f) * u else 0f)
                    c.drawRoundRect(x0, y, r.right - dp(8f) * u, y + dp(3.5f) * u, dp(2f), dp(2f), f)
                    if (keep) { f.color = ac.alpha((255 * a * fold).toInt()); c.drawCircle(r.left + dp(9f) * u, y + dp(1.75f) * u, dp(2.2f) * u, f) }
                }
            }
            "chat" -> {   // a bubble whose word flips language as it travels
                val ph = (time / 2f) % 1f
                val x = r.left + r.width() * (0.12f + 0.3f * ph)
                val bw = r.width() * 0.55f; val bh = r.height() * 0.34f
                f.color = ac.alpha((220 * a).toInt())
                c.drawRoundRect(x, r.centerY() - bh / 2, x + bw, r.centerY() + bh / 2, bh / 2, bh / 2, f)
                v.text.typeface = v.gsfMed; v.text.textSize = dp(10.5f) * u; v.text.color = t.accentText.alpha((255 * a).toInt())
                c.drawText(if (ph < 0.5f) "hej" else "hi", x + bw / 2, r.centerY() + dp(3.5f) * u, v.text)
            }
            "ask" -> {   // a magnifier sweeping with a sparkle
                val ang = time * 2f
                val cx = r.centerX() + kotlin.math.cos(ang) * r.width() * 0.16f; val cy = r.centerY() + kotlin.math.sin(ang) * r.height() * 0.12f
                v.stroke.shader = null; v.stroke.color = t.text.alpha((200 * a).toInt()); v.stroke.strokeWidth = dp(2f) * u
                c.drawCircle(cx, cy, r.width() * 0.17f, v.stroke)
                c.drawLine(cx + r.width() * 0.12f, cy + r.width() * 0.12f, cx + r.width() * 0.24f, cy + r.width() * 0.24f, v.stroke)
                v.sparkle(c, cx, cy, r.width() * 0.16f, time * 90f, a)
            }
            "fix" -> {
                val ph = (time / 2f) % 1f
                v.text.typeface = v.gsfMed; v.text.textSize = dp(13f)
                val fixed = ph > 0.5f
                v.text.color = t.text.alpha((230 * a).toInt())
                c.drawText(if (fixed) "hej!" else "hje", r.centerX(), r.centerY() + dp(2f), v.text)
                val tw = v.text.measureText(if (fixed) "hej!" else "hje")
                if (!fixed) {   // red squiggle
                    val pth = Path(); var x = r.centerX() - tw / 2; pth.moveTo(x, r.centerY() + dp(8f))
                    while (x < r.centerX() + tw / 2) { pth.quadTo(x + dp(2f), r.centerY() + dp(5f), x + dp(4f), r.centerY() + dp(8f)); x += dp(4f) }
                    v.stroke.shader = null; v.stroke.color = 0xFFE5484D.toInt().alpha((230 * a).toInt()); v.stroke.strokeWidth = dp(1.6f)
                    c.drawPath(pth, v.stroke)
                } else {
                    val k = ((ph - 0.5f) / 0.2f).coerceIn(0f, 1f)
                    v.icon(c, Ic.CHECK, r.centerX(), r.centerY() + dp(16f), 16f * (0.6f + 0.4f * k), 0xFF34C759.toInt().alpha((255 * a * k).toInt()), false)
                }
            }
        }
        c.restore()
    }

    private fun chips(c: Canvas, t: KbTheme, box: RectF) {
        var y = box.top + dp(4f)
        val chipH = dp(36f)
        // length slider: drag between "kort" and "lång", let go to rewrite
        run {
            v.text.textAlign = Paint.Align.LEFT; v.text.typeface = v.gsfMed; v.text.textSize = dp(13f); v.text.color = t.hint
            c.drawText("Kort", box.left + dp(2f), y + dp(20f), v.text)
            v.text.textAlign = Paint.Align.RIGHT
            c.drawText("Lång", box.right - dp(2f), y + dp(20f), v.text)
            v.text.textAlign = Paint.Align.CENTER
            lenTrack.set(box.left + dp(42f), y + dp(13f), box.right - dp(42f), y + dp(19f))
            v.fill.color = t.mod; c.drawRoundRect(lenTrack, dp(3f), dp(3f), v.fill)
            for (k in 0..4) { val x = lenTrack.left + lenTrack.width() * k / 4f; v.fill.color = t.hint.alpha(120); c.drawCircle(x, lenTrack.centerY(), dp(2.5f), v.fill) }
            val tx = lenTrack.left + lenTrack.width() * (lenLevel + 2f) / 4f
            v.fill.color = t.accent; c.drawCircle(tx, lenTrack.centerY(), dp(if (lenDrag) 12f else 10f), v.fill)
            if (abs(lenLevel - Math.round(lenLevel)) > 0.01f && !lenDrag) { lenLevel += (Math.round(lenLevel) - lenLevel) * 0.3f; v.requestFrame() }
            y += dp(34f)
        }
        // source selector
        if (sources.size > 1) {
            var x = box.left
            v.text.typeface = v.gsfMed; v.text.textSize = dp(13f)
            sources.forEachIndexed { i, (label, _) ->
                val w = v.text.measureText(label) + dp(28f)
                val r = RectF(x, y, x + w, y + dp(32f))
                val sel = i == src
                v.fill.color = if (sel) t.accent else t.mod
                c.drawRoundRect(r, dp(16f), dp(16f), v.fill)
                v.text.color = if (sel) t.accentText else t.modText
                c.drawText(label, r.centerX(), r.centerY() + dp(4.5f), v.text)
                hits += "src:$i" to r
                x += w + dp(8f)
            }
            y += dp(42f)
        } else if (sources.isEmpty()) {
            v.text.typeface = v.gsf; v.text.textSize = dp(14f); v.text.color = t.hint
            v.text.textAlign = Paint.Align.LEFT
            c.drawText("Ingen text hittades – skriv, markera eller kopiera text först.", box.left + dp(4f), y + dp(18f), v.text)
            v.text.textAlign = Paint.Align.CENTER
            y += dp(32f)
        }
        val items = Gemini.actions.map { it.id to it.label } + listOf("tr" to "Översätt text…", "back" to "← Tillbaka")
        var x = box.left
        v.text.typeface = v.gsfMed; v.text.textSize = dp(13.5f)
        items.forEachIndexed { i, (id, label) ->
            val w = v.text.measureText(label) + dp(28f) + (if (id == "screen" || id == "screentr" || id == "compose") dp(20f) else 0f)
            if (x + w > box.right) { x = box.left; y += chipH + dp(8f) }
            if (y + chipH > box.bottom) return@forEachIndexed
            val p = ease(((now() - phaseAt - i * 35).toFloat() / 260f).coerceIn(0f, 1f))
            val r = RectF(x, y + (1f - p) * dp(14f), x + w, y + chipH + (1f - p) * dp(14f))
            v.fill.color = (if (pressed == "a:$id") t.accent else t.mod).let { it.alpha(((it ushr 24) * p).toInt()) }
            c.drawRoundRect(r, chipH / 2, chipH / 2, v.fill)
            if (t.glass == 2) v.liquidRim(c, r, chipH / 2, false, p)
            v.text.color = (if (pressed == "a:$id") t.accentText else t.modText).let { it.alpha(((it ushr 24) * p).toInt()) }
            if (id == "screen" || id == "screentr" || id == "compose") {
                v.sparkle(c, r.left + dp(18f), r.centerY(), dp(14f), 0f, p)
                c.drawText(label, r.centerX() + dp(10f), r.centerY() + dp(5f), v.text)
            } else c.drawText(label, r.centerX(), r.centerY() + dp(5f), v.text)
            hits += "a:$id" to r
            x += w + dp(8f)
        }
    }

    private fun langChips(c: Canvas, t: KbTheme, box: RectF) {
        v.text.textAlign = Paint.Align.LEFT
        v.text.typeface = v.gsf; v.text.textSize = dp(13.5f); v.text.color = t.hint
        c.drawText(if (langForChat) "Översätt det du skriver till:" else if (langForScreen) "Översätt hela skärmen till:" else "Översätt texten till:", box.left + dp(4f), box.top + dp(14f), v.text)
        v.text.textAlign = Paint.Align.CENTER
        val cols = 3; val gap = dp(6f); val ch = dp(40f)
        val cw = (box.width() - gap * (cols - 1)) / cols
        val last = if (langForChat) Prefs.chatLang(v.context) else Prefs.lastLang(v.context)
        // all languages; drag up and down to see them all
        val list = Gemini.languages
        val rowsN = (list.size + cols - 1) / cols
        maxScroll = max(0f, dp(24f) + rowsN * (ch + gap) - box.height())
        val sy = scroll.coerceIn(0f, maxScroll)
        c.save(); c.clipRect(box.left - dp(4f), box.top + dp(20f), box.right + dp(4f), box.bottom + dp(6f))
        list.forEachIndexed { i, l ->
            val p = ease(((now() - phaseAt - min(i, 24) * 14).toFloat() / 240f).coerceIn(0f, 1f))
            val x = box.left + (i % cols) * (cw + gap)
            val y = box.top + dp(24f) + (i / cols) * (ch + gap) + (1f - p) * dp(10f) - sy
            val r = RectF(x, y, x + cw, y + ch)
            if (r.bottom < box.top + dp(20f) || r.top > box.bottom + dp(6f)) return@forEachIndexed
            val sel = l == last || pressed == "l:$l"
            v.fill.color = (if (sel) t.accent else t.mod).let { it.alpha(((it ushr 24) * p).toInt()) }
            c.drawRoundRect(r, ch / 2, ch / 2, v.fill)
            v.text.typeface = v.gsfMed; v.text.textSize = dp(13.5f)
            v.text.color = (if (sel) t.accentText else t.modText).let { it.alpha(((it ushr 24) * p).toInt()) }
            c.drawText(android.text.TextUtils.ellipsize(l, v.text, cw - dp(10f), android.text.TextUtils.TruncateAt.END).toString(), r.centerX(), r.centerY() + dp(4.5f), v.text)
            hits += "l:$l" to r
        }
        c.restore()
    }

    private fun buttons(c: Canvas, t: KbTheme, r: RectF, a: Float, list: List<Pair<String, String>>) {
        val gap = dp(8f)
        val w = (r.width() - gap * (list.size - 1)) / list.size
        list.forEachIndexed { i, (id, label) ->
            val b = RectF(r.left + i * (w + gap), r.top, r.left + i * (w + gap) + w, r.bottom)
            val primary = i == 0
            v.fill.color = (if (pressed == "b:$id") t.pressed else if (primary) t.accent else t.mod).let { it.alpha(((it ushr 24) * a).toInt()) }
            c.drawRoundRect(b, b.height() / 2, b.height() / 2, v.fill)
            if (pressed == "b:$id") { v.fill.color = if (primary) t.accent else t.mod; c.drawRoundRect(b, b.height() / 2, b.height() / 2, v.fill) }
            v.text.typeface = v.gsfMed; v.text.textSize = dp(14.5f)
            v.text.color = (if (primary) t.accentText else t.modText).let { it.alpha(((it ushr 24) * a).toInt()) }
            c.drawText(label, b.centerX(), b.centerY() + dp(5f), v.text)
            hits += "b:$id" to b
        }
    }

    fun touch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; lastY = e.y; dragged = false
                if (phase == Phase.FIX && e.y in lenTrack.top - dp(18f)..lenTrack.bottom + dp(18f) && e.x in lenTrack.left - dp(16f)..lenTrack.right + dp(16f)) {
                    lenDrag = true; lenLevel = ((e.x - lenTrack.left) / lenTrack.width() * 4f - 2f).coerceIn(-2f, 2f); v.invalidate(); return
                }
                pressed = hits.lastOrNull { it.second.contains(e.x, e.y) }?.first
                if (pressed != null) v.listener.feedback()
                v.invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (lenDrag) {
                    val nl = ((e.x - lenTrack.left) / lenTrack.width() * 4f - 2f).coerceIn(-2f, 2f)
                    if (Math.round(nl) != Math.round(lenLevel)) v.listener.feedback()
                    lenLevel = nl; v.invalidate(); return
                }
                if (abs(e.y - downY) > dp(10f)) { dragged = true; if (phase == Phase.RESULT) pressed = null }
                if ((phase == Phase.RESULT || phase == Phase.LANG) && dragged) { scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll) }
                lastY = e.y
                v.invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (lenDrag) {
                    lenDrag = false
                    val lv = Math.round(lenLevel)
                    val txt = sources.getOrNull(src)?.second
                    if (lv != 0 && !txt.isNullOrBlank()) { action = Gemini.lengthAction(lv); go(Phase.LOADING); v.listener.geminiRun(action!!, txt) }
                    lenLevel = 0f; v.invalidate(); return
                }
                val p = pressed; pressed = null
                if (p != null && hits.any { it.first == p && it.second.contains(e.x, e.y) }) tap(p)
                v.invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = null; v.invalidate() }
        }
    }

    private fun tap(id: String) {
        val l = v.listener
        when {
            id == "close" || id == "b:back" && phase != Phase.ERROR -> v.playExit { v.closeGemini() }
            id == "b:back" -> go(Phase.CHOOSE)
            id == "title" && phase == Phase.CHOOSE -> { langForScreen = true; go(Phase.LANG) }
            id.startsWith("src:") -> { src = id.substring(4).toInt(); go(Phase.SCAN) }
            id == "a:screen" || id == "b:screen" -> { v.closeGemini(); l.geminiScreen() }
            id == "a:screentr" -> { langForScreen = true; go(Phase.LANG) }
            id == "tile:translate" -> { v.closeGemini(); l.geminiTranslateScreen(Prefs.lastLang(v.context)) }
            id == "tile:scan" -> { v.closeGemini(); l.geminiScanScreen() }
            id == "tile:write" -> { v.closeGemini(); l.composeStart() }
            id == "tile:fix" -> { if (sources.any { it.second.isNotBlank() }) go(Phase.FIX) else v.listener.feedback(true) }
            id == "tile:reply" -> { action = Gemini.Action("reply", "Läser chatten…", ""); go(Phase.LOADING); l.geminiScreenTask("reply") }
            id == "tile:summary" -> { action = Gemini.Action("ssum", "Läser skärmen…", "", insert = true); go(Phase.LOADING); l.geminiScreenTask("summary") }
            id == "tile:chat" -> { v.closeGemini(); l.liveTranslateToggle() }
            id == "tile:ask" -> { v.closeGemini(); l.geminiScreen() }
            id.startsWith("rep:") -> { val i = id.substring(4).toInt(); replyList.getOrNull(i)?.let { l.clipPaste(it) }; v.closeGemini() }
            id == "a:back" -> go(Phase.CHOOSE)
            id.startsWith("tab:") -> { val k = id.substring(4).toInt(); if (k != tabSel) { tabPrev = tabSel; tabSel = k; tabAt = now(); l.feedback() } }
            id == "tile:quick" -> { v.closeGemini(); l.quickTranslate() }
            id == "tile:fullscreen" -> { v.closeGemini(); l.geminiTranslateScreen("Svenska") }
            id.startsWith("cat:") -> {
                val cid = id.substring(4)
                if (cid == "understand") { v.closeGemini(); l.quickTranslate() }
                else setCat(if (openCat == cid) null else cid)
            }
            id == "hback" -> { langForChat = false; langForScreen = false; go(if (phase == Phase.LANG) backTo else Phase.CHOOSE) }
            id == "a:compose" -> { v.closeGemini(); l.composeStart() }
            id == "a:tr" -> { if (sources.getOrNull(src)?.second.isNullOrBlank()) return; langForScreen = false; go(Phase.LANG) }
            id.startsWith("l:") -> {
                val lang = id.substring(2)
                if (langForChat) { langForChat = false; l.setChatLang(lang); v.closeGemini(); return }
                Prefs.setLastLang(v.context, lang)
                if (langForScreen) { v.closeGemini(); l.geminiTranslateScreen(lang) }
                else {
                    val txt = sources.getOrNull(src)?.second ?: return
                    action = Gemini.translateAction(lang); go(Phase.LOADING); l.geminiRun(action!!, txt)
                }
            }
            id.startsWith("a:") -> {
                val a = Gemini.actions.first { it.id == id.substring(2) }
                val txt = sources.getOrNull(src)?.second
                if (txt.isNullOrBlank()) return
                action = a; go(Phase.LOADING)
                l.geminiRun(a, txt)
            }
            id == "b:replace" -> { l.geminiApply(result, true, src); v.closeGemini() }
            id == "b:insert" -> { l.geminiApply(result, false, src); v.closeGemini() }
            id == "b:copy" -> l.geminiCopy(result)
            id == "b:again" -> { val a = action; val txt = sources.getOrNull(src)?.second
                if (a != null && !txt.isNullOrBlank()) { go(Phase.LOADING); l.geminiRun(a, txt) } else go(Phase.CHOOSE) }
            id == "b:settings" -> { v.closeGemini(); l.onSettings() }
            id == "b:a11y" -> { v.closeGemini(); l.openA11y() }
        }
    }
}
