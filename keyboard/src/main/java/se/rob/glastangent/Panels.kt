package se.rob.glastangent

import android.graphics.*
import android.os.SystemClock
import android.text.Layout as TextLayout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Toolbar tools that can be ordered, added and removed. */
object Tools {
    val all = listOf("gem", "tr", "mood", "clip", "vol", "pal", "set", "hand", "kbd")
    val names = mapOf("gem" to "Gemini", "tr" to "Översätt", "mood" to "Emoji", "clip" to "Urklipp", "vol" to "Ljud", "pal" to "Tema",
        "set" to "Inställningar", "hand" to "Enhand", "kbd" to "Byt tangentbord")
}

/**
 * Clipboard history as a flowing wall of glass cards: they pop in one after another, reflow
 * smoothly, can be flicked away sideways, pinned with a long press (pinned cards get a living
 * colour edge) and fly up into the text when tapped.
 */
internal class ClipPanel(private val v: KeyboardView) {
    private class Card(val clip: Clips.Clip) {
        var x = Float.NaN; var y = 0f; var w = 0f; var h = 0f
        var tx = 0f; var ty = 0f
        var swipe = 0f; var flyAt = 0L; var outAt = 0L; var outDir = 1f; var bounceAt = 0L
        var layout: StaticLayout? = null
        var press = 0f
    }
    private var lastFrame = 0L
    private var cards = ArrayList<Card>()
    private var openAt = 0L
    private var scroll = 0f
    private var vel = 0f
    private var contentH = 0f
    private var pressed: Card? = null
    private var x0 = 0f; private var y0 = 0f; private var lastY = 0f; private var lastT = 0L
    private var swiping = false; private var scrolling = false; private var longFired = false
    private var headerPressed: String? = null
    private val headerHits = ArrayList<Pair<String, RectF>>()
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private fun now() = SystemClock.uptimeMillis()
    private fun dp(x: Float) = v.dp(x)
    private fun ease(f: Float) = 1f - (1f - f).pow(3)
    private fun prog(t0: Long, d: Int) = ((now() - t0).toFloat() / d).coerceIn(0f, 1f)

    private val longRun = Runnable {
        val c = pressed ?: return@Runnable
        if (swiping || scrolling) return@Runnable
        longFired = true
        if (c.clip.uri != null) Clips.pinImage(v.context, c.clip) else Clips.togglePin(v.context, c.clip)
        c.bounceAt = now()
        v.listener.feedback(true)
        reload(keepPositions = true)
    }

    fun open() { openAt = now(); scroll = 0f; vel = 0f; reload(false) }
    /** New copy or screenshot while the history is open: it slides in on top. */
    fun refresh() { reload(true) }

    private fun reload(keepPositions: Boolean) {
        val old = cards.associateBy { it.clip }
        cards = ArrayList(Clips.all(v.context).map { cl -> (if (keepPositions) old[cl] else null) ?: Card(cl) })
        v.invalidate()
    }

    private val area get() = RectF(v.side, v.keysTop, v.width - v.side, v.keysTop + v.keysH)

    fun drawHeader(c: Canvas, t: KbTheme) {
        headerHits.clear()
        val h = v.stripH
        v.text.textAlign = Paint.Align.LEFT
        v.text.typeface = v.gsfMed; v.text.textSize = dp(17f); v.text.color = t.text
        v.icon(c, Ic.PASTE, v.side + dp(24f), h / 2, 22f, t.text, true)
        c.drawText("Urklipp", v.side + dp(46f), h / 2 + dp(6f), v.text)
        v.text.textAlign = Paint.Align.CENTER
        val close = RectF(v.width - v.side - dp(48f), 0f, v.width - v.side - dp(4f), h)
        v.text.textSize = dp(14f)
        val cw = v.text.measureText("Rensa") + dp(28f)
        val clear = RectF(close.left - cw - dp(4f), dp(8f), close.left - dp(4f), h - dp(8f))
        headerHits += "close" to close; headerHits += "clear" to clear
        v.fill.color = if (headerPressed == "clear") t.accent else t.mod
        c.drawRoundRect(clear, clear.height() / 2, clear.height() / 2, v.fill)
        v.text.color = if (headerPressed == "clear") t.accentText else t.modText
        c.drawText("Rensa", clear.centerX(), clear.centerY() + dp(5f), v.text)
        if (headerPressed == "close") { v.fill.color = t.pressed; c.drawCircle(close.centerX(), close.centerY(), dp(19f), v.fill) }
        v.icon(c, Ic.CLOSE, close.centerX(), close.centerY(), 22f, t.modText, false)
    }

    fun draw(c: Canvas, t: KbTheme) {
        val a = area
        // time-based physics: fling with friction, elastic edges
        val t1 = now(); val dt = (if (lastFrame == 0L) 16L else (t1 - lastFrame)).coerceIn(1L, 40L).toFloat(); lastFrame = t1
        val follow = 1f - kotlin.math.exp(-dt / 70f)        // smooth follow, same feel at any frame rate
        val maxS = max(0f, contentH - a.height())
        if (pressed == null || !scrolling) {
            if (abs(vel) > 0.01f) { scroll -= vel * dt; vel *= kotlin.math.exp(-dt / 320f) }
            if (scroll < 0f) { scroll += (0f - scroll) * (1f - kotlin.math.exp(-dt / 90f)); vel *= 0.7f }
            if (scroll > maxS) { scroll += (maxS - scroll) * (1f - kotlin.math.exp(-dt / 90f)); vel *= 0.7f }
        }
        // masonry layout targets
        val gap = dp(8f); val colW = (a.width() - gap) / 2f
        val y0 = if (Shots.allowed(v.context)) 0f else dp(56f)
        val colY = floatArrayOf(y0, y0)
        tp.typeface = v.gsf; tp.textSize = dp(14.5f)
        for (cd in cards) {
            if (cd.clip.uri != null && (cd.layout == null || cd.w != colW)) {
                cd.layout = StaticLayout.Builder.obtain("", 0, 0, tp, 10).build(); cd.w = colW
                cd.h = colW * 1.25f
            } else if (cd.layout == null || cd.w != colW) {
                tp.color = t.text
                val sl = StaticLayout.Builder.obtain(cd.clip.text, 0, cd.clip.text.length, tp, (colW - dp(28f)).toInt().coerceAtLeast(10))
                    .setAlignment(TextLayout.Alignment.ALIGN_NORMAL).setMaxLines(5).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
                cd.layout = sl; cd.w = colW
                cd.h = sl.height + dp(48f)
            }
            if (cd.outAt != 0L) continue
            val col = if (colY[0] <= colY[1]) 0 else 1
            cd.tx = a.left + col * (colW + gap); cd.ty = colY[col]
            colY[col] += cd.h + gap
        }
        contentH = max(colY[0], colY[1])
        cards.removeAll { it.outAt != 0L && prog(it.outAt, 340) >= 1f }
        c.save(); c.clipRect(a.left - dp(4f), a.top, a.right + dp(4f), a.bottom)
        if (!Shots.allowed(v.context)) {   // one tap to let the history show all your screenshots
            val br = RectF(a.left, a.top + dp(4f) - scroll, a.right, a.top + dp(48f) - scroll)
            headerHits += "perm" to br
            v.fill.color = t.accent.alpha(60); c.drawRoundRect(br, dp(22f), dp(22f), v.fill)
            v.text.typeface = v.gsfMed; v.text.textSize = dp(14f); v.text.color = t.text
            c.drawText(if (Shots.partial(v.context)) "Visa alla skärmbilder – välj \"Tillåt alla\"" else "Visa mina skärmbilder här – tryck för att tillåta",
                br.centerX(), br.centerY() + dp(5f), v.text)
        }
        if (cards.isEmpty()) {
            v.text.typeface = v.gsfMed; v.text.textSize = dp(16f); v.text.color = t.text
            c.drawText("Inget kopierat än", a.centerX(), a.centerY() - dp(8f), v.text)
            v.text.typeface = v.gsf; v.text.textSize = dp(13.5f); v.text.color = t.hint
            c.drawText("Allt du kopierar samlas här. Håll på ett kort för att fästa det.", a.centerX(), a.centerY() + dp(16f), v.text)

        }
        cards.forEachIndexed { i, cd ->
            if (cd.x.isNaN()) { cd.x = cd.tx; cd.y = cd.ty }
            cd.x += (cd.tx - cd.x) * follow; cd.y += (cd.ty - cd.y) * follow
            val pt = if (pressed === cd && !swiping && !scrolling) 1f else 0f
            cd.press += (pt - cd.press) * (1f - kotlin.math.exp(-dt / 60f))
            val enter = ease(((now() - openAt - min(i, 10) * 45).toFloat() / 460f).coerceIn(0f, 1f))
            var alpha = enter
            var sx = 0.9f + 0.1f * enter
            var dx = cd.swipe; var dyy = (1f - enter) * dp(26f)
            var rot = cd.swipe * 0.04f
            if (cd.outAt != 0L) { val p = ease(prog(cd.outAt, 340)); dx = cd.swipe + cd.outDir * a.width() * 0.9f * p; alpha *= 1f - p; rot = dx * 0.035f }
            if (cd.flyAt != 0L) { val p = ease(prog(cd.flyAt, 320)); sx *= 1f - 0.5f * p; dyy -= (cd.y - scroll + dp(90f)) * p; alpha *= 1f - p * p }
            if (cd.bounceAt != 0L) { val p = prog(cd.bounceAt, 420); sx *= 1f + 0.06f * sin(p * Math.PI.toFloat() * 3f) * (1f - p) }
            sx *= 1f - 0.035f * cd.press
            val r = RectF(cd.x + dx, a.top + cd.y - scroll + dyy, cd.x + dx + cd.w, a.top + cd.y - scroll + dyy + cd.h)
            if (r.bottom < a.top - dp(40f) || r.top > a.bottom + dp(40f)) return@forEachIndexed
            c.save()
            c.rotate(rot, r.centerX(), r.bottom)
            c.scale(sx, sx, r.centerX(), r.centerY())
            val rad = dp(18f)
            v.fill.color = t.key.alpha(((t.key ushr 24) * alpha).toInt().coerceAtLeast((40 * alpha).toInt()))
            val keep = v.fill.color
            v.fill.color = Color.BLACK.alpha((26 * alpha).toInt())
            c.drawRoundRect(r.left, r.top + dp(3f), r.right, r.bottom + dp(3f), rad, rad, v.fill)
            v.fill.color = keep
            c.drawRoundRect(r, rad, rad, v.fill)
            if (cd.press > 0.01f) { v.fill.color = t.pressed.alpha(((t.pressed ushr 24) * cd.press).toInt()); c.drawRoundRect(r, rad, rad, v.fill) }
            if (t.glass == 2) v.liquidRim(c, r, rad, false, alpha)
            if (cd.clip.pinned) { // living colour edge on pinned cards
                val ang = (now() % 4000) / 4000f * 360f
                val sg = SweepGradient(r.centerX(), r.centerY(), intArrayOf(0xFF4285F4.toInt(), 0xFF9B72CB.toInt(), 0xFFD96570.toInt(), 0xFFF2A93B.toInt(), 0xFF4285F4.toInt()), null)
                sg.setLocalMatrix(Matrix().apply { setRotate(ang, r.centerX(), r.centerY()) })
                v.stroke.shader = sg; v.stroke.strokeWidth = dp(2f); v.stroke.alpha = (255 * alpha).toInt()
                c.drawRoundRect(RectF(r).apply { inset(dp(1f), dp(1f)) }, rad, rad, v.stroke)
                v.stroke.shader = null; v.stroke.alpha = 255
            }
            val uri = cd.clip.uri
            if (uri != null) {
                val bmp = Shots.thumb(v.context, uri) { v.invalidate() }
                val ir = RectF(r).apply { inset(dp(5f), dp(5f)); bottom -= dp(20f) }
                c.save()
                c.clipPath(Path().apply { addRoundRect(ir, rad - dp(4f), rad - dp(4f), Path.Direction.CW) })
                if (bmp != null) {
                    val sc = max(ir.width() / bmp.width, ir.height() / bmp.height)
                    val bw = bmp.width * sc; val bh = bmp.height * sc
                    imgPaint.alpha = (255 * alpha).toInt()
                    c.drawBitmap(bmp, null, RectF(ir.centerX() - bw / 2, ir.top, ir.centerX() + bw / 2, ir.top + bh), imgPaint)
                } else { v.fill.color = t.mod; c.drawRect(ir, v.fill) }
                c.restore()
            } else {
                c.save(); c.translate(r.left + dp(14f), r.top + dp(12f))
                cd.layout?.paint?.color = t.text; cd.layout?.paint?.alpha = (255 * alpha).toInt()
                cd.layout?.draw(c); c.restore()
            }
            v.text.textAlign = Paint.Align.LEFT; v.text.typeface = v.gsf; v.text.textSize = dp(11.5f)
            v.text.color = t.hint.alpha((((t.hint ushr 24) and 255) * alpha).toInt())
            c.drawText((if (uri != null) "Skärmbild · " else "") + Clips.ago(cd.clip.time), r.left + dp(14f), r.bottom - dp(9f), v.text)
            v.text.textAlign = Paint.Align.CENTER
            if (cd.clip.pinned) v.icon(c, Ic.PIN, r.right - dp(18f), r.bottom - dp(17f), 16f, t.accent.alpha((255 * alpha).toInt()), true)
            c.restore()
        }
        c.restore()
        // soft fades at the top and bottom edge of the scroll area
        v.requestFrame()
    }

    fun touch(e: MotionEvent) {
        val a = area
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; lastY = e.y; lastT = now(); vel = 0f
                swiping = false; scrolling = false; longFired = false
                headerHits.firstOrNull { it.first == "perm" && it.second.contains(e.x, e.y) }?.let { headerPressed = "perm"; v.invalidate(); return }
                if (e.y < v.keysTop) { headerPressed = headerHits.firstOrNull { it.second.contains(e.x, e.y) }?.first; v.invalidate(); return }
                pressed = cards.firstOrNull { cd ->
                    cd.outAt == 0L && RectF(cd.x, a.top + cd.y - scroll, cd.x + cd.w, a.top + cd.y - scroll + cd.h).contains(e.x, e.y)
                }
                if (pressed != null) { v.listener.feedback(); v.postDelayed(longRun, 450) }
                v.invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (headerPressed != null) return
                val dx = e.x - x0; val dy = e.y - y0
                if (!swiping && !scrolling) {
                    if (abs(dx) > dp(12f) && abs(dx) > abs(dy) && pressed != null) swiping = true
                    else if (abs(dy) > dp(10f)) scrolling = true
                    if (swiping || scrolling) v.removeCallbacks(longRun)
                }
                if (swiping) pressed?.swipe = dx
                if (scrolling) {
                    val t1 = now(); val inst = (e.y - lastY) / max(1L, t1 - lastT).toFloat()
                    vel = vel * 0.6f + inst * 0.4f
                    val maxS = max(0f, contentH - a.height())
                    val over = scroll < 0f || scroll > maxS
                    scroll -= (e.y - lastY) * (if (over) 0.4f else 1f)      // rubber band past the ends
                    lastY = e.y; lastT = t1
                }
                v.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.removeCallbacks(longRun)
                headerPressed?.let { id -> headerPressed = null
                    if (e.actionMasked == MotionEvent.ACTION_UP && headerHits.any { it.first == id && it.second.contains(e.x, e.y) }) when (id) {
                        "close" -> v.playExit { v.closePanel() }
                        "perm" -> { v.closePanel(); v.listener.onSettings(true) }
                        "clear" -> { cards.filter { !it.clip.pinned }.forEachIndexed { i, cd -> cd.outAt = now() + i * 25; cd.outDir = if (i % 2 == 0) -1f else 1f }
                            Clips.clearUnpinned(v.context); v.listener.feedback(true) }
                    }
                    v.invalidate(); return
                }
                val cd = pressed; pressed = null
                if (cd != null) {
                    if (swiping) {
                        if (abs(cd.swipe) > cd.w * 0.35f) { cd.outAt = now(); cd.outDir = if (cd.swipe > 0) 1f else -1f; Clips.remove(v.context, cd.clip); v.listener.feedback(true) }
                        else springBack(cd)
                    } else if (!scrolling && !longFired && e.actionMasked == MotionEvent.ACTION_UP) {
                        cd.flyAt = now(); v.listener.feedback()
                        v.postDelayed({
                            val u = cd.clip.uri
                            if (u != null) v.listener.clipPasteImage(u) else v.listener.clipPaste(cd.clip.text)
                            v.closePanel()
                        }, 300)
                    }
                }
                if (!scrolling) vel = 0f
                swiping = false; scrolling = false
                v.invalidate()
            }
        }
    }

    private fun springBack(cd: Card) {
        val from = cd.swipe
        android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 420; interpolator = android.view.animation.OvershootInterpolator(1.6f)
            addUpdateListener { cd.swipe = from * (it.animatedValue as Float); v.invalidate() }
            start()
        }
    }
}

/**
 * Toolbar editor: the tools wiggle (like rearranging icons on a home screen), drag one sideways to
 * move it, tap the small minus to remove it, and tap a tool in the tray below to add it.
 */
internal class ToolsPanel(private val v: KeyboardView) {
    private var order = ArrayList<String>()
    private val curX = HashMap<String, Float>()
    private var dragId: String? = null
    private var dragX = 0f
    private var downX = 0f
    private var openAt = 0L
    private val hits = ArrayList<Pair<String, RectF>>()
    private var pressed: String? = null
    private fun now() = SystemClock.uptimeMillis()
    private fun dp(x: Float) = v.dp(x)
    private fun ease(f: Float) = 1f - (1f - f).pow(3)

    fun open() { order = ArrayList(Prefs.tools(v.context)); curX.clear(); openAt = now(); v.listener.feedback(true) }

    private fun slot(i: Int) = v.side + dp(4f) + i * dp(48f) + dp(24f)

    fun drawHeader(c: Canvas, t: KbTheme) {
        hits.removeAll { it.first.startsWith("s:") || it.first == "done" || it.first.startsWith("rm:") }
        val h = v.stripH
        order.forEachIndexed { i, id ->
            val target = slot(i)
            val cx = if (id == dragId) dragX else (curX[id] ?: target).let { it + (target - it) * 0.25f }.also { curX[id] = it }
            val wig = if (id == dragId) 0f else sin((now() + i * 137) / 90.0).toFloat() * 3f
            c.save(); c.rotate(wig, cx, h / 2)
            val r = RectF(cx - dp(21f), h / 2 - dp(19f), cx + dp(21f), h / 2 + dp(19f))
            v.fill.color = if (id == dragId) t.accent.alpha(120) else t.mod
            c.drawRoundRect(r, dp(14f), dp(14f), v.fill)
            v.toolIcon(c, id, cx, h / 2, 1f)
            // remove badge
            val b = RectF(r.right - dp(10f), r.top - dp(4f), r.right + dp(6f), r.top + dp(12f))
            v.fill.color = 0xFFE5484D.toInt(); c.drawOval(b, v.fill)
            v.icon(c, Ic.REMOVE, b.centerX(), b.centerY(), 13f, Color.WHITE, false)
            c.restore()
            hits += "s:$id" to r
            hits += "rm:$id" to RectF(b).apply { inset(-dp(6f), -dp(6f)) }
        }
        val done = RectF(v.width - v.side - dp(48f), 0f, v.width - v.side - dp(4f), h)
        hits += "done" to done
        v.fill.color = t.accent; c.drawCircle(done.centerX(), done.centerY(), dp(19f), v.fill)
        v.icon(c, Ic.CHECK, done.centerX(), done.centerY(), 22f, t.accentText, false)
        v.requestFrame()
    }

    fun draw(c: Canvas, t: KbTheme) {
        hits.removeAll { it.first.startsWith("a:") }
        val top = v.keysTop + dp(8f)
        v.text.textAlign = Paint.Align.LEFT
        v.text.typeface = v.gsf; v.text.textSize = dp(13.5f); v.text.color = t.hint
        c.drawText(android.text.TextUtils.ellipsize("Dra för att flytta · minus tar bort · plus lägger till", v.text,
            v.width - 2 * v.side - dp(16f), android.text.TextUtils.TruncateAt.END).toString(), v.side + dp(8f), top + dp(14f), v.text)
        v.text.textAlign = Paint.Align.CENTER
        val avail = Tools.all.filter { it !in order }
        var x = v.side + dp(8f); var y = top + dp(30f)
        val ch = dp(46f)
        avail.forEachIndexed { i, id ->
            val name = Tools.names[id] ?: id
            v.text.typeface = v.gsfMed; v.text.textSize = dp(14f)
            val w = v.text.measureText(name) + dp(64f)
            if (x + w > v.width - v.side) { x = v.side + dp(8f); y += ch + dp(10f) }
            val p = ease(((now() - openAt - i * 40).toFloat() / 300f).coerceIn(0f, 1f))
            val r = RectF(x, y + (1f - p) * dp(12f), x + w, y + ch + (1f - p) * dp(12f))
            v.fill.color = (if (pressed == "a:$id") t.accent else t.key).let { it.alpha(((it ushr 24) * p).toInt()) }
            c.drawRoundRect(r, ch / 2, ch / 2, v.fill)
            if (t.glass == 2) v.liquidRim(c, r, ch / 2, false, p)
            v.toolIcon(c, id, r.left + dp(24f), r.centerY(), p)
            v.text.typeface = v.gsfMed; v.text.textSize = dp(14f)
            v.text.color = t.text.alpha((255 * p).toInt())
            v.text.textAlign = Paint.Align.LEFT
            c.drawText(name, r.left + dp(44f), r.centerY() + dp(5f), v.text)
            v.icon(c, Ic.ADD, r.right - dp(18f), r.centerY(), 18f, t.accent.alpha((255 * p).toInt()), false)
            v.text.textAlign = Paint.Align.CENTER
            hits += "a:$id" to r
            x += w + dp(8f)
        }
        if (avail.isEmpty()) { v.text.typeface = v.gsf; v.text.textSize = dp(14f); v.text.color = t.hint
            c.drawText("Alla verktyg finns redan i raden", v.width / 2f, top + dp(60f), v.text) }
    }

    fun touch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = hits.firstOrNull { it.first.startsWith("rm:") && it.second.contains(e.x, e.y) }?.first
                    ?: hits.firstOrNull { it.second.contains(e.x, e.y) }?.first
                downX = e.x
                if (pressed?.startsWith("s:") == true) { dragId = pressed!!.substring(2); dragX = curX[dragId!!] ?: e.x }
                v.listener.feedback(); v.invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val id = dragId ?: return
                dragX = (curX[id] ?: downX) + (e.x - downX)
                val ni = ((dragX - v.side - dp(28f)) / dp(48f)).toInt().coerceIn(0, order.size - 1)
                val oi = order.indexOf(id)
                if (ni != oi) { order.removeAt(oi); order.add(ni, id); v.listener.feedback() }
                v.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val id = dragId
                if (id != null) { curX[id] = dragX; dragId = null; Prefs.setTools(v.context, order) }
                val p = pressed; pressed = null
                if (p != null && e.actionMasked == MotionEvent.ACTION_UP && abs(e.x - downX) < dp(10f)) when {
                    p == "done" -> { Prefs.setTools(v.context, order); v.closePanel() }
                    p.startsWith("rm:") -> { order.remove(p.substring(3)); Prefs.setTools(v.context, order); v.listener.feedback(true) }
                    p.startsWith("a:") -> { order.add(p.substring(2)); Prefs.setTools(v.context, order); v.listener.feedback(true) }
                }
                v.invalidate()
            }
        }
    }
}
