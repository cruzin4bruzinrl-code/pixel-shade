package se.rob.glastangent

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The whole keyboard in one view: suggestion strip / toolbar on top, keys below, plus the key
 * preview bubble and the long-press accent popup drawn on top. Drawing everything ourselves keeps
 * typing fast and lets every theme (solid, frosted, liquid glass) style the keys freely.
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
        fun onCycleTheme()
        fun onHide()
        fun onPickIme()
        fun onModeChanged()
        fun feedback(strong: Boolean = false)
    }

    enum class Mode { LETTERS, SYM, SYM2, NUM, PHONE, EMOJI }

    // ---- state set by the IME --------------------------------------------------------------
    var theme: KbTheme = Themes.get(ctx)
        set(v) { field = v; invalidate() }
    var mode = Mode.LETTERS
        set(v) { field = v; relayout() }
    /** 0 off, 1 once, 2 caps lock */
    var shift = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    var enterIcon = Ic.RETURN
        set(v) { field = v; relayout() }
    var email = false
    var url = false
    var suggestions: List<String> = emptyList()
        set(v) { if (field != v) { field = v; invalidate() } }
    var hasClip = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var navInset = 0
        set(v) { if (field != v) { field = v; requestLayout() } }
    var showPopups = true

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    // ---- paints ------------------------------------------------------------------------------
    private val gsf = ResourcesCompat.getFont(ctx, R.font.gsf_regular) ?: Typeface.DEFAULT
    private val gsfMed = ResourcesCompat.getFont(ctx, R.font.gsf_medium) ?: Typeface.DEFAULT_BOLD
    private val symO = ResourcesCompat.getFont(ctx, R.font.sym_outline) ?: Typeface.DEFAULT
    private val symF = ResourcesCompat.getFont(ctx, R.font.sym_filled) ?: Typeface.DEFAULT
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val emojiPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val tmp = RectF()

    // ---- geometry ----------------------------------------------------------------------------
    private class KR(val key: Key, val r: RectF)
    private val keys = ArrayList<KR>()
    private var layout: Layout = Layouts.letters(false, false, false, Ic.RETURN)
    private val stripH get() = dp(46f)
    private val rowH get() = dp(floatArrayOf(50f, 56f, 62f)[Prefs.height(context).coerceIn(0, 2)])
    private val side get() = dp(4f)
    private val gapX get() = dp(3f)
    private val gapY get() = dp(4.5f)
    private fun letterRows() = if (Prefs.numberRow(context)) 5 else 4
    private val keysTop get() = stripH
    private val keysH get() = letterRows() * rowH

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = (stripH + keysH + dp(6f) + navInset).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = relayout()

    fun relayout() {
        val enter = enterIcon
        layout = when (mode) {
            Mode.LETTERS -> Layouts.letters(Prefs.numberRow(context), email, url, enter)
            Mode.SYM -> Layouts.symbols(enter)
            Mode.SYM2 -> Layouts.symbols2(enter)
            Mode.NUM -> Layouts.numpad(false, enter)
            Mode.PHONE -> Layouts.numpad(true, enter)
            Mode.EMOJI -> Layouts.letters(false, false, false, enter)
        }
        keys.clear()
        if (width == 0) return
        if (mode == Mode.EMOJI) { layoutEmoji(); invalidate(); return }
        val rows = layout.rows
        val rh = keysH / rows.size
        val unit = (width - 2 * side) / layout.units
        rows.forEachIndexed { ri, row ->
            val units = row.sumOf { it.w.toDouble() }.toFloat()
            var x = side + (layout.units - units) / 2f * unit
            val top = keysTop + ri * rh
            row.forEach { k ->
                keys += KR(k, RectF(x, top, x + k.w * unit, top + rh))
                x += k.w * unit
            }
        }
        invalidate()
    }

    // ---- emoji page --------------------------------------------------------------------------
    private var emojiCat = 1
    private val emojiCells = ArrayList<Pair<String, RectF>>()
    private val emojiTabs = ArrayList<Pair<Int, RectF>>()
    private fun emojiList(i: Int) = if (i == 0) Prefs.recents(context) else Emoji.cats[i - 1].list
    private fun layoutEmoji() {
        emojiCells.clear(); emojiTabs.clear()
        val bottomH = rowH
        val gridTop = keysTop; val gridH = keysH - bottomH
        val cols = 8; val rowsN = 4
        val cw = (width - 2 * side) / cols; val ch = gridH / rowsN
        emojiList(emojiCat).take(cols * rowsN).forEachIndexed { i, e ->
            val c = i % cols; val r = i / cols
            emojiCells += e to RectF(side + c * cw, gridTop + r * ch, side + (c + 1) * cw, gridTop + (r + 1) * ch)
        }
        // bottom: ABC (1.5) · 8 categories · ⌫ (1.5) = 11 units
        val unit = (width - 2 * side) / 11f
        val top = keysTop + keysH - bottomH
        keys += KR(Key("ABC", T.ABC, 1.5f), RectF(side, top, side + 1.5f * unit, top + bottomH))
        for (i in 0..Emoji.cats.size) {
            val x = side + (1.5f + i) * unit
            emojiTabs += i to RectF(x, top, x + unit, top + bottomH)
        }
        keys += KR(Key("", T.DEL, 1.5f), RectF(width - side - 1.5f * unit, top, width - side, top + bottomH))
    }

    // ---- drawing -----------------------------------------------------------------------------
    override fun onDraw(c: Canvas) {
        val t = theme
        c.drawColor(t.bg)
        if (t.glass == 2) liquidSheet(c)
        drawStrip(c)
        if (mode == Mode.EMOJI) drawEmoji(c)
        for (kr in keys) drawKey(c, kr, kr === down)
        val dk = down
        if (popup != null) drawPopup(c)
        else if (dk != null && showPopups && dk.key.t == T.CHAR && dk.key.label.length <= 2 && mode != Mode.NUM && mode != Mode.PHONE) drawPreview(c, dk)
    }

    /** Liquid glass: a faint light band along the top edge of the whole sheet, like the lip of a lens. */
    private fun liquidSheet(c: Canvas) {
        fill.shader = LinearGradient(0f, 0f, 0f, dp(24f), Color.WHITE.alpha(if (theme.dark) 40 else 90), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), dp(24f), fill)
        fill.shader = null
        stroke.shader = LinearGradient(0f, 0f, width.toFloat(), 0f,
            intArrayOf(Color.WHITE.alpha(40), Color.WHITE.alpha(200), Color.WHITE.alpha(60), Color.WHITE.alpha(170), Color.WHITE.alpha(40)),
            null, Shader.TileMode.CLAMP)
        stroke.strokeWidth = dp(1f)
        c.drawLine(0f, dp(0.5f), width.toFloat(), dp(0.5f), stroke)
        stroke.shader = null
    }

    private fun keyFill(k: Key, pressed: Boolean): Int {
        val t = theme
        return when (k.t) {
            T.CHAR -> if (mode == Mode.EMOJI) t.mod else t.key
            T.SPACE -> t.key
            T.ENTER -> t.accent
            T.SHIFT -> if (shift > 0) t.accent.alpha(if (t.glass > 0) 150 else 255).let { if (t.glass == 0) blend(t.mod, t.accent, 0.35f) else it } else t.mod
            else -> t.mod
        }
    }

    private fun blend(a: Int, b: Int, f: Float): Int {
        fun ch(s: Int) = ((a shr s and 255) * (1 - f) + (b shr s and 255) * f).toInt() shl s
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    private fun drawKey(c: Canvas, kr: KR, pressed: Boolean) {
        val t = theme; val k = kr.key
        val r = tmp.apply { set(kr.r); inset(gapX, gapY) }
        if (k.t == T.CHAR && k.label == " ") return
        val liquidPop = pressed && t.glass == 2
        c.save()
        if (liquidPop) { val s = 1.07f; c.scale(s, s, r.centerX(), r.centerY()) }
        val rad = min(dp(t.radiusDp), r.height() / 2)
        // Liquid glass: soft shadow so the clear keys lift off the background
        if (t.glass == 2) {
            fill.color = Color.BLACK.alpha(if (t.dark) 40 else 18)
            c.drawRoundRect(r.left, r.top + dp(1.5f), r.right, r.bottom + dp(1.5f), rad, rad, fill)
        }
        fill.color = keyFill(k, pressed)
        c.drawRoundRect(r, rad, rad, fill)
        if (pressed && !liquidPop) { fill.color = t.pressed; c.drawRoundRect(r, rad, rad, fill) }
        if (liquidPop) { fill.color = Color.WHITE.alpha(if (t.dark) 30 else 60); c.drawRoundRect(r, rad, rad, fill) }
        when (t.glass) {
            1 -> { // frosted: hairline edge, brighter on top
                stroke.strokeWidth = dp(1f)
                stroke.shader = LinearGradient(0f, r.top, 0f, r.bottom, Color.WHITE.alpha(if (t.dark) 70 else 200),
                    Color.WHITE.alpha(if (t.dark) 15 else 60), Shader.TileMode.CLAMP)
                tmp2.set(r); tmp2.inset(dp(0.5f), dp(0.5f))
                c.drawRoundRect(tmp2, rad, rad, stroke)
                stroke.shader = null
            }
            2 -> liquidRim(c, r, rad, k.t == T.ENTER)
        }
        drawLabel(c, k, r)
        c.restore()
    }

    private val tmp2 = RectF()

    /** Specular rim + inner sheen + a faint prism line: light bending through the edge of the key. */
    private fun liquidRim(c: Canvas, r: RectF, rad: Float, accent: Boolean) {
        val dk = theme.dark
        fill.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.6f,
            Color.WHITE.alpha(if (accent) 50 else if (dk) 45 else 90), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        tmp2.set(r); tmp2.inset(dp(1f), dp(1f))
        c.drawRoundRect(tmp2, rad, rad, fill)
        fill.shader = null
        stroke.strokeWidth = dp(1.4f)
        stroke.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
            intArrayOf(Color.WHITE.alpha(235), Color.WHITE.alpha(50), Color.WHITE.alpha(25), Color.WHITE.alpha(160)),
            floatArrayOf(0f, 0.38f, 0.62f, 1f), Shader.TileMode.CLAMP)
        tmp2.set(r); tmp2.inset(dp(0.7f), dp(0.7f))
        c.drawRoundRect(tmp2, rad, rad, stroke)
        stroke.strokeWidth = dp(1f)
        stroke.shader = LinearGradient(r.left, r.bottom, r.right, r.top,
            intArrayOf(0x5560E0FF, Color.TRANSPARENT, 0x45FF70D0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        tmp2.set(r); tmp2.inset(dp(2.2f), dp(2.2f))
        c.drawRoundRect(tmp2, max(0f, rad - dp(1.5f)), max(0f, rad - dp(1.5f)), stroke)
        stroke.shader = null
    }

    private fun textColor(k: Key) = when (k.t) {
        T.ENTER -> theme.accentText
        T.CHAR, T.SPACE -> theme.text
        T.SHIFT -> if (shift > 0 && theme.glass > 0) theme.accentText else theme.modText
        else -> theme.modText
    }

    private fun shadowFor(p: Paint) {
        if (theme.glass == 2) p.setShadowLayer(dp(2f), 0f, dp(0.5f), if (theme.dark) 0x66000000 else 0x55FFFFFF)
        else p.clearShadowLayer()
    }

    private fun drawLabel(c: Canvas, k: Key, r: RectF) {
        val col = textColor(k)
        when (k.t) {
            T.DEL -> icon(c, Ic.BACKSPACE, r.centerX(), r.centerY(), 24f, col, false)
            T.SHIFT -> icon(c, if (shift == 2) Ic.SHIFT_LOCK else Ic.SHIFT, r.centerX(), r.centerY(), 24f, col, shift > 0)
            T.ENTER -> icon(c, k.label, r.centerX(), r.centerY(), 24f, col, false)
            T.EMOJI -> icon(c, Ic.MOOD, r.centerX(), r.centerY(), 22f, col, false)
            T.SPACE -> if (mode == Mode.LETTERS) {
                text.typeface = gsf; text.textSize = dp(13f); text.color = theme.hint; shadowFor(text)
                c.drawText(k.label, r.centerX(), r.centerY() + dp(4.5f), text)
            }
            T.SYM, T.SYM2, T.ABC -> {
                text.typeface = gsfMed; text.textSize = dp(15f); text.color = col; shadowFor(text)
                c.drawText(k.label, r.centerX(), r.centerY() + dp(5f), text)
            }
            T.CHAR -> {
                val lbl = caseOf(k.label)
                text.typeface = gsf; text.color = col; shadowFor(text)
                text.textSize = dp(if (lbl.length > 1) 17f else if (mode == Mode.NUM || mode == Mode.PHONE) 26f else 23f)
                c.drawText(lbl, r.centerX(), r.centerY() + text.textSize * 0.35f, text)
                if (k.hint.isNotEmpty()) {
                    text.textSize = dp(11f); text.color = theme.hint
                    c.drawText(k.hint, r.right - dp(9f), r.top + dp(14f), text)
                }
            }
        }
        text.clearShadowLayer()
    }

    private fun caseOf(s: String) = if (mode == Mode.LETTERS && shift > 0 && s.length == 1) s.uppercase() else s

    private fun icon(c: Canvas, sym: String, cx: Float, cy: Float, sizeDp: Float, color: Int, filled: Boolean) {
        text.typeface = if (filled) symF else symO
        text.textSize = dp(sizeDp); text.color = color; shadowFor(text)
        val fm = text.fontMetrics
        c.drawText(sym, cx, cy - (fm.ascent + fm.descent) / 2, text)
        text.clearShadowLayer()
    }

    // strip slots: suggestions (3) or toolbar icons
    private val stripSlots = ArrayList<Pair<String, RectF>>()
    private fun drawStrip(c: Canvas) {
        stripSlots.clear()
        val t = theme; val h = stripH; val w = width.toFloat()
        if (mode != Mode.EMOJI && suggestions.isNotEmpty()) {
            val order = when (suggestions.size) { 1 -> listOf(-1, 0, -1); 2 -> listOf(1, 0, -1); else -> listOf(1, 0, 2) }
            val sw = (w - 2 * side) / 3f
            order.forEachIndexed { i, si ->
                val r = RectF(side + i * sw, 0f, side + (i + 1) * sw, h)
                if (si >= 0 && si < suggestions.size) {
                    val s = suggestions[si]
                    stripSlots += "s:$s" to r
                    text.typeface = if (i == 1) gsfMed else gsf; text.textSize = dp(16f); text.color = t.text; shadowFor(text)
                    val e = TextUtils.ellipsize(s, text, sw - dp(12f), TextUtils.TruncateAt.END).toString()
                    if (pressedSlot == "s:$s") { fill.color = t.pressed; c.drawRoundRect(r.left + dp(4f), dp(6f), r.right - dp(4f), h - dp(6f), dp(20f), dp(20f), fill) }
                    c.drawText(e, r.centerX(), h / 2 + dp(5.5f), text)
                    text.clearShadowLayer()
                }
                if (i < 2) { fill.color = t.hint.alpha(60); c.drawRect(r.right - dp(0.5f), dp(14f), r.right + dp(0.5f), h - dp(14f), fill) }
            }
            return
        }
        // toolbar
        val sz = dp(44f)
        val leftIcons = if (mode == Mode.EMOJI) listOf<String>() else listOfNotNull(Ic.MOOD, if (hasClip) Ic.PASTE else null)
        leftIcons.forEachIndexed { i, ic -> stripSlots += "i:$ic" to RectF(side + dp(4f) + i * sz, 0f, side + dp(4f) + (i + 1) * sz, h) }
        listOf(Ic.HIDE, Ic.SETTINGS, Ic.PALETTE).forEachIndexed { i, ic ->
            stripSlots += "i:$ic" to RectF(w - side - dp(4f) - (i + 1) * sz, 0f, w - side - dp(4f) - i * sz, h)
        }
        for ((id, r) in stripSlots) {
            if (pressedSlot == id) { fill.color = t.pressed; c.drawCircle(r.centerX(), r.centerY(), dp(19f), fill) }
            icon(c, id.substring(2), r.centerX(), r.centerY(), 22f, t.modText.alpha(220), false)
        }
    }

    private fun drawEmoji(c: Canvas) {
        emojiPaint.textSize = dp(27f)
        for ((e, r) in emojiCells) {
            if (pressedEmoji == e) { fill.color = theme.pressed; c.drawCircle(r.centerX(), r.centerY(), min(r.width(), r.height()) / 2 - dp(2f), fill) }
            c.drawText(e, r.centerX(), r.centerY() + dp(9.5f), emojiPaint)
        }
        if (emojiCells.isEmpty()) {
            text.typeface = gsf; text.textSize = dp(14f); text.color = theme.hint
            c.drawText("Inga senaste emojier än", width / 2f, keysTop + (keysH - rowH) / 2, text)
        }
        for ((i, r) in emojiTabs) {
            val tr = RectF(r).apply { inset(gapX, gapY) }
            if (i == emojiCat) { fill.color = theme.mod; c.drawRoundRect(tr, tr.height() / 2, tr.height() / 2, fill) }
            icon(c, if (i == 0) Ic.RECENT else Emoji.cats[i - 1].icon, r.centerX(), r.centerY(), 21f,
                if (i == emojiCat) theme.modText else theme.hint, i == emojiCat)
        }
    }

    private fun drawPreview(c: Canvas, kr: KR) {
        val t = theme
        val r = RectF(kr.r).apply { inset(gapX, gapY) }
        val bw = max(r.width() + dp(8f), dp(44f)); val bh = rowH * 1.05f
        val left = (r.centerX() - bw / 2).coerceIn(dp(2f), width - bw - dp(2f))
        val top = max(dp(2f), r.top - bh - dp(4f))
        val b = RectF(left, top, left + bw, top + bh)
        fill.color = t.popup
        fill.setShadowLayer(dp(6f), 0f, dp(2f), 0x40000000)
        c.drawRoundRect(b, dp(12f), dp(12f), fill)
        fill.clearShadowLayer()
        if (t.glass == 2) liquidRim(c, b, dp(12f), false)
        text.typeface = gsf; text.textSize = dp(30f); text.color = t.popupText
        c.drawText(caseOf(kr.key.label), b.centerX(), b.centerY() + dp(10.5f), text)
    }

    // long-press popup
    private class Popup(val items: List<String>, val rects: List<RectF>, val bg: RectF, var sel: Int)
    private var popup: Popup? = null

    private fun openPopup(kr: KR) {
        val items = kr.key.alts.map { caseOf(it) }
        if (items.isEmpty()) return
        val cw = max(dp(40f), kr.r.width() - 2 * gapX); val ch = rowH
        val total = cw * items.size
        val left = (kr.r.centerX() - cw / 2).coerceAtMost(width - total - dp(4f)).coerceAtLeast(dp(4f))
        val top = max(dp(2f), kr.r.top - ch - dp(2f))
        val rects = items.indices.map { RectF(left + it * cw, top, left + (it + 1) * cw, top + ch) }
        popup = Popup(items, rects, RectF(left - dp(4f), top - dp(4f), left + total + dp(4f), top + ch + dp(4f)), 0)
        l.feedback(true)
        invalidate()
    }

    private fun drawPopup(c: Canvas) {
        val p = popup ?: return; val t = theme
        fill.color = t.popup
        fill.setShadowLayer(dp(8f), 0f, dp(3f), 0x48000000)
        c.drawRoundRect(p.bg, dp(14f), dp(14f), fill)
        fill.clearShadowLayer()
        if (t.glass == 2) liquidRim(c, p.bg, dp(14f), false)
        p.items.forEachIndexed { i, s ->
            val r = p.rects[i]
            if (i == p.sel) { fill.color = t.accent; c.drawRoundRect(RectF(r).apply { inset(dp(2f), dp(2f)) }, dp(10f), dp(10f), fill) }
            text.typeface = gsf; text.textSize = dp(if (s.length > 2) 15f else 22f)
            text.color = if (i == p.sel) t.accentText else t.popupText
            c.drawText(s, r.centerX(), r.centerY() + text.textSize * 0.35f, text)
        }
    }

    // ---- touch -------------------------------------------------------------------------------
    private var down: KR? = null
    private var downId = -1
    private var downX = 0f
    private var spaceMoved = false
    private var spaceAnchor = 0f
    private var pressedSlot: String? = null
    private var pressedEmoji: String? = null
    private var lastShiftTap = 0L
    private val longPress = Runnable {
        val kr = down ?: return@Runnable
        when (kr.key.t) {
            T.CHAR -> openPopup(kr)
            T.SPACE -> if (!spaceMoved) { l.feedback(true); release(); l.onPickIme() }
            else -> {}
        }
    }
    private val repeat = object : Runnable {
        var n = 0
        override fun run() {
            if (down?.key?.t != T.DEL) return
            l.onDelete(); n++
            postDelayed(this, if (n > 12) 35L else 60L)
        }
    }

    private fun hit(x: Float, y: Float): KR? {
        keys.firstOrNull { it.r.contains(x, y) }?.let { return it }
        // gaps and edges: nearest key in the row
        return keys.minByOrNull { k ->
            val dx = if (x < k.r.left) k.r.left - x else if (x > k.r.right) x - k.r.right else 0f
            val dy = if (y < k.r.top) k.r.top - y else if (y > k.r.bottom) y - k.r.bottom else 0f
            dx * dx + dy * dy * 4
        }?.takeIf { y >= keysTop - dp(4f) }
    }

    private fun release() {
        removeCallbacks(longPress); removeCallbacks(repeat)
        down = null; downId = -1; popup = null; invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val x = e.getX(i); val y = e.getY(i)
                // Fast typing: a second finger lands before the first lifts – commit the first now.
                down?.let { prev -> if (popup == null) commit(prev) ; release() }
                if (y < keysTop) { stripDown(x, y); return true }
                if (mode == Mode.EMOJI) {
                    emojiCells.firstOrNull { it.second.contains(x, y) }?.let { pressedEmoji = it.first; l.feedback(); invalidate(); return true }
                    emojiTabs.firstOrNull { it.second.contains(x, y) }?.let { emojiCat = it.first; l.feedback(); relayout(); return true }
                }
                val kr = hit(x, y) ?: return true
                down = kr; downId = e.getPointerId(i); downX = x; spaceMoved = false; spaceAnchor = x
                l.feedback()
                when (kr.key.t) {
                    T.DEL -> { l.onDelete(); repeat.n = 0; postDelayed(repeat, 400) }
                    T.SHIFT -> {
                        val now = System.currentTimeMillis()
                        shift = when { now - lastShiftTap < 320 && shift == 1 -> 2; shift > 0 -> 0; else -> 1 }
                        lastShiftTap = now
                    }
                    T.CHAR -> if (kr.key.alts.isNotEmpty()) postDelayed(longPress, 330)
                    T.SPACE -> postDelayed(longPress, 550)
                    else -> {}
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = e.findPointerIndex(downId)
                val kr = down
                if (idx >= 0 && kr != null) {
                    val x = e.getX(idx)
                    val p = popup
                    if (p != null) {
                        val s = p.rects.indexOfFirst { x >= it.left && x < it.right }
                        val sel = if (s >= 0) s else if (x < p.rects.first().left) 0 else p.items.size - 1
                        if (sel != p.sel) { p.sel = sel; invalidate() }
                    } else if (kr.key.t == T.SPACE) {
                        val step = dp(14f)
                        if (!spaceMoved && abs(x - downX) > dp(16f)) { spaceMoved = true; removeCallbacks(longPress); spaceAnchor = x }
                        if (spaceMoved) {
                            val n = ((x - spaceAnchor) / step).toInt()
                            if (n != 0) { l.onCursor(n); spaceAnchor += n * step }
                        }
                    } else if (kr.key.t == T.CHAR && !kr.r.contains(x, e.getY(idx))) {
                        // slid off: follow the finger to the new key (like Gboard)
                        val nk = hit(x, e.getY(idx))
                        if (nk != null && nk !== kr && nk.key.t == T.CHAR) {
                            removeCallbacks(longPress); down = nk
                            if (nk.key.alts.isNotEmpty()) postDelayed(longPress, 330)
                            invalidate()
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                pressedEmoji?.let { em -> pressedEmoji = null; l.onEmoji(em); invalidate(); return true }
                pressedSlot?.let { s -> pressedSlot = null; invalidate(); stripTap(s); return true }
                val kr = down
                if (kr != null && id == downId) {
                    val p = popup
                    if (p != null) { l.onText(p.items[p.sel]); release() }
                    else { removeCallbacks(longPress); removeCallbacks(repeat); commit(kr); down = null; downId = -1; invalidate() }
                }
            }
            MotionEvent.ACTION_CANCEL -> { pressedSlot = null; pressedEmoji = null; release() }
        }
        return true
    }

    private fun commit(kr: KR) {
        val k = kr.key
        when (k.t) {
            T.CHAR -> l.onText(caseOf(k.text))
            T.SPACE -> if (!spaceMoved) l.onSpace()
            T.ENTER -> l.onEnter()
            T.SYM -> { mode = Mode.SYM; l.onModeChanged() }
            T.SYM2 -> { mode = Mode.SYM2; l.onModeChanged() }
            T.ABC -> { mode = Mode.LETTERS; l.onModeChanged() }
            T.EMOJI -> { emojiCat = if (Prefs.recents(context).isEmpty()) 1 else 0; mode = Mode.EMOJI; l.onModeChanged() }
            T.DEL, T.SHIFT -> {}
        }
    }

    private fun stripDown(x: Float, y: Float) {
        pressedSlot = stripSlots.firstOrNull { it.second.contains(x, y) }?.first
        if (pressedSlot != null) { l.feedback(); invalidate() }
    }

    private fun stripTap(s: String) {
        if (s.startsWith("s:")) { l.onSuggestion(s.substring(2)); return }
        when (s.substring(2)) {
            Ic.MOOD -> commit(KR(Key("", T.EMOJI), RectF()))
            Ic.PASTE -> l.onPaste()
            Ic.SETTINGS -> l.onSettings()
            Ic.PALETTE -> l.onCycleTheme()
            Ic.HIDE -> l.onHide()
        }
    }

    /** Liquid glass key press: the key swells a little, then settles (spring-like). */
    @Suppress("unused")
    private fun settle() {
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 160; interpolator = DecelerateInterpolator(); addUpdateListener { invalidate() }; start() }
    }
}
