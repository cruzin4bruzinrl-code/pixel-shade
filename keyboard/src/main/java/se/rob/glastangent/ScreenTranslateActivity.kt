package se.rob.glastangent

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.SystemClock
import android.text.Layout as TextLayout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * "Översätt skärmen": asks Android for one screen frame, freezes it under a glowing Gemini scan,
 * sends it to Gemini and paints the translation over every text block, Lens-style.
 */
class ScreenTranslateActivity : Activity() {
    private lateinit var view: TranslateView
    private var lang = "Engelska"
    private var shot: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lang = intent.getStringExtra("lang") ?: Prefs.lastLang(this)
        view = TranslateView(this)
        setContentView(view)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val i = try { mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) }
            catch (_: Throwable) { mpm.createScreenCaptureIntent() }
        startActivityForResult(i, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data == null) { finish(); return }
        CaptureService.onFrame = { b ->
            if (b == null) { Toast.makeText(this, "Kunde inte läsa skärmen", Toast.LENGTH_LONG).show(); finish() }
            else { shot = b; view.setShot(b); translate() }
        }
        startForegroundService(Intent(this, CaptureService::class.java).putExtra("code", res).putExtra("data", data))
    }

    private fun translate() {
        val b = shot ?: return
        view.startScan(lang)
        Gemini.translateScreen(this, b, lang) { blocks, err ->
            if (blocks != null) view.setBlocks(blocks)
            else view.setError(if (err == "nokey") "Lägg in din gratis Gemini-nyckel i Glastangent → Gemini." else err ?: "Något gick fel")
        }
    }

    fun pickLang(l: String) { lang = l; Prefs.setLastLang(this, l); translate() }

    fun copyAll(blocks: List<Gemini.Block>) {
        val txt = blocks.sortedWith(compareBy({ it.ymin }, { it.xmin })).joinToString("\n") { it.text }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Översättning", txt))
        Toast.makeText(this, "Översättningen kopierad", Toast.LENGTH_SHORT).show()
    }

    override fun finish() { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out) }
}

@SuppressLint("ViewConstructor")
class TranslateView(private val act: ScreenTranslateActivity) : View(act) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private fun now() = SystemClock.uptimeMillis()
    private fun ease(f: Float) = 1f - (1f - f).pow(3)
    private fun prog(t0: Long, dur: Int) = if (t0 == 0L) 0f else ((now() - t0).toFloat() / dur).coerceIn(0f, 1f)

    private var shot: Bitmap? = null
    private var shotAt = 0L
    private var scanAt = 0L
    private var lang = ""
    private var blocks: List<Gemini.Block> = emptyList()
    private var blocksAt = 0L
    private var error: String? = null
    private var showOriginal = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val gsf = ResourcesCompat.getFont(act, R.font.gsf_regular) ?: Typeface.DEFAULT
    private val gsfMed = ResourcesCompat.getFont(act, R.font.gsf_medium) ?: Typeface.DEFAULT_BOLD
    private val hits = ArrayList<Pair<String, RectF>>()
    private var pressed: String? = null
    private var langOpen = false
    private var langAt = 0L
    private val layouts = HashMap<Gemini.Block, Pair<StaticLayout, Int>>()

    fun setShot(b: Bitmap) { shot = b; shotAt = now(); invalidate() }
    fun startScan(l: String) { lang = l; scanAt = now(); blocks = emptyList(); error = null; layouts.clear(); langOpen = false; invalidate() }
    fun setBlocks(b: List<Gemini.Block>) { blocks = b; blocksAt = now(); scanAt = 0L; invalidate()
        if (b.isEmpty()) error = "Hittade ingen text att översätta." }
    fun setError(e: String) { error = e; scanAt = 0L; invalidate() }

    override fun onDraw(c: Canvas) {
        hits.clear()
        val b = shot ?: return   // before the frame arrives: fully transparent, so the real screen is captured
        val w = width.toFloat(); val h = height.toFloat()
        c.drawBitmap(b, null, RectF(0f, 0f, w, h), null)
        // dim slightly while scanning
        val scanning = scanAt != 0L
        val dimA = if (scanning) ease(prog(scanAt, 400)) * 0.25f else (1f - ease(prog(blocksAt, 400))) * 0.25f
        if (dimA > 0f) { fill.color = Color.BLACK; fill.alpha = (255 * dimA).toInt(); c.drawRect(0f, 0f, w, h, fill); fill.alpha = 255 }

        if (!showOriginal) drawBlocks(c, b, w, h)
        if (scanning) drawScan(c, w, h)
        glow(c, w, h, if (scanning) 1f else 1f - ease(prog(blocksAt.takeIf { it != 0L } ?: now(), 700)))
        drawBar(c, w, h)
        postInvalidateOnAnimation()
    }

    /** Glowing Gemini edge around the whole screen. */
    private fun glow(c: Canvas, w: Float, h: Float, a: Float) {
        if (a <= 0.01f) return
        val ang = (now() % 3000) / 3000f * 360f
        val sg = SweepGradient(w / 2, h / 2, intArrayOf(0xFF4285F4.toInt(), 0xFF9B72CB.toInt(), 0xFFD96570.toInt(), 0xFFF2A93B.toInt(), 0xFF4285F4.toInt()), null)
        sg.setLocalMatrix(Matrix().apply { setRotate(ang, w / 2, h / 2) })
        stroke.shader = sg
        val r = RectF(0f, 0f, w, h)
        for ((sw, al) in listOf(dp(26f) to 50, dp(14f) to 90, dp(5f) to 230)) {
            stroke.strokeWidth = sw; stroke.alpha = (al * a).toInt()
            c.drawRoundRect(r, dp(40f), dp(40f), stroke)
        }
        stroke.alpha = 255; stroke.shader = null
    }

    /** A soft band of colour sweeping down the frozen screen while Gemini reads it. */
    private fun drawScan(c: Canvas, w: Float, h: Float) {
        val t = ((now() - scanAt) % 1800) / 1800f
        val y = -h * 0.15f + t * h * 1.3f
        fill.shader = LinearGradient(0f, y - dp(120f), 0f, y + dp(40f),
            intArrayOf(Color.TRANSPARENT, 0x334285F4, 0x669B72CB, 0x88D96570.toInt(), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, y - dp(120f), w, y + dp(40f), fill)
        fill.shader = null
        fill.color = Color.WHITE; fill.alpha = 200
        c.drawRect(0f, y + dp(18f), w, y + dp(19.5f), fill); fill.alpha = 255
        // sparkles dotted along the line
        for (i in 0 until 6) {
            val x = ((i * 0.19f + t * 0.7f) % 1f) * w
            sparkle(c, x, y + dp(19f), dp(10f + (i % 3) * 4f), 1f)
        }
    }

    private fun sparkle(c: Canvas, cx: Float, cy: Float, size: Float, a: Float) {
        val p = Path(); val r = size / 2; val k = r * 0.18f
        p.moveTo(cx, cy - r); p.quadTo(cx + k, cy - k, cx + r, cy); p.quadTo(cx + k, cy + k, cx, cy + r)
        p.quadTo(cx - k, cy + k, cx - r, cy); p.quadTo(cx - k, cy - k, cx, cy - r); p.close()
        fill.shader = LinearGradient(cx - r, cy + r, cx + r, cy - r, intArrayOf(0xFF4285F4.toInt(), 0xFF9B72CB.toInt(), 0xFFD96570.toInt()), null, Shader.TileMode.CLAMP)
        fill.alpha = (255 * a).toInt(); c.drawPath(p, fill); fill.shader = null; fill.alpha = 255
    }

    private fun drawBlocks(c: Canvas, b: Bitmap, w: Float, h: Float) {
        blocks.forEachIndexed { i, bl ->
            val p = ease(((now() - blocksAt - i * 30).toFloat() / 320f).coerceIn(0f, 1f))
            if (p <= 0f) return@forEachIndexed
            val r = RectF(bl.xmin * w, bl.ymin * h, bl.xmax * w, bl.ymax * h)
            r.inset(-dp(3f), -dp(2f))
            if (r.width() < dp(8f) || r.height() < dp(6f)) return@forEachIndexed
            val bg = sample(b, r, w, h)
            val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255
            fill.color = bg; fill.alpha = (255 * p).toInt()
            c.drawRoundRect(r, dp(5f), dp(5f), fill); fill.alpha = 255
            val (sl, col) = layoutFor(bl, r, if (lum > 0.55) 0xFF141414.toInt() else Color.WHITE)
            tp.color = col
            c.save(); c.clipRect(r)
            c.translate(r.left + dp(2f), r.top + max(0f, (r.height() - sl.height) / 2) + (1f - p) * dp(6f))
            tp.alpha = (255 * p).toInt()
            sl.paint.alpha = tp.alpha
            sl.draw(c)
            c.restore()
        }
    }

    private fun layoutFor(bl: Gemini.Block, r: RectF, col: Int): Pair<StaticLayout, Int> {
        layouts[bl]?.let { if (it.second == col) return it }
        val maxW = (r.width() - dp(4f)).toInt().coerceAtLeast(10)
        var size = min(dp(22f), max(dp(9f), r.height() * 0.8f))
        var sl: StaticLayout
        while (true) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = gsf; color = col }
            sl = StaticLayout.Builder.obtain(bl.text, 0, bl.text.length, p, maxW).setAlignment(TextLayout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false).setLineSpacing(0f, 1f).build()
            if (sl.height <= r.height() + dp(2f) || size <= dp(8f)) break
            size *= 0.9f
        }
        return (sl to col).also { layouts[bl] = it }
    }

    /** Background colour of a text block: the most common edge colour around it. */
    private fun sample(b: Bitmap, r: RectF, w: Float, h: Float): Int {
        val sx = b.width / w; val sy = b.height / h
        val pts = listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom,
            r.centerX() to r.top, r.centerX() to r.bottom, r.left to r.centerY(), r.right to r.centerY())
        val cols = pts.map { (x, y) -> b.getPixel((x * sx).toInt().coerceIn(0, b.width - 1), (y * sy).toInt().coerceIn(0, b.height - 1)) }
        return cols.groupBy { (Color.red(it) / 16) * 256 + (Color.green(it) / 16) * 16 + Color.blue(it) / 16 }
            .maxByOrNull { it.value.size }!!.value.first()
    }

    private fun drawBar(c: Canvas, w: Float, h: Float) {
        val barH = dp(64f)
        val top = h - barH - dp(28f)
        val bar = RectF(dp(16f), top, w - dp(16f), top + barH)
        fill.color = 0xEE1F1F23.toInt()
        fill.setShadowLayer(dp(12f), 0f, dp(4f), 0x66000000)
        c.drawRoundRect(bar, barH / 2, barH / 2, fill); fill.clearShadowLayer()
        sparkle(c, bar.left + dp(32f), bar.centerY(), dp(22f), 1f)
        tp.typeface = gsfMed; tp.textSize = dp(15f); tp.color = Color.WHITE; tp.alpha = 255
        val status = when {
            error != null -> error!!
            scanAt != 0L -> "Översätter till ${lang.lowercase()}…"
            else -> if (showOriginal) "Original" else lang
        }
        val avail = bar.width() - dp(56f) - dp(3 * 48f)
        val s = android.text.TextUtils.ellipsize(status, tp, avail, android.text.TextUtils.TruncateAt.END).toString()
        c.drawText(s, bar.left + dp(54f), bar.centerY() + dp(5f), tp)
        // buttons: language, original/translation, copy, close
        val ids = listOf("lang" to "A", "orig" to "", "copy" to "", "close" to "")
        val bw = dp(48f)
        var x = bar.right - dp(8f) - bw * 4
        for ((id, _) in ids) {
            val r = RectF(x, bar.top + dp(8f), x + bw, bar.bottom - dp(8f))
            hits += id to r
            if (pressed == id) { fill.color = 0x33FFFFFF; c.drawCircle(r.centerX(), r.centerY(), dp(20f), fill) }
            drawIcon(c, id, r.centerX(), r.centerY())
            x += bw
        }
        if (langOpen) drawLangSheet(c, w, bar.top - dp(12f))
    }

    private fun drawIcon(c: Canvas, id: String, cx: Float, cy: Float) {
        stroke.shader = null; stroke.color = Color.WHITE; stroke.strokeWidth = dp(2f); stroke.alpha = 255
        stroke.strokeCap = Paint.Cap.ROUND
        when (id) {
            "lang" -> { tp.typeface = gsfMed; tp.textSize = dp(13f); tp.color = Color.WHITE
                tp.textAlign = Paint.Align.CENTER; c.drawText("文A", cx, cy + dp(5f), tp); tp.textAlign = Paint.Align.LEFT }
            "orig" -> { c.drawCircle(cx, cy, dp(8f), stroke); fill.color = Color.WHITE
                c.drawArc(RectF(cx - dp(8f), cy - dp(8f), cx + dp(8f), cy + dp(8f)), 90f, 180f, true, fill) }
            "copy" -> { c.drawRoundRect(RectF(cx - dp(5f), cy - dp(8f), cx + dp(8f), cy + dp(6f)), dp(2f), dp(2f), stroke)
                c.drawLine(cx - dp(8f), cy - dp(4f), cx - dp(8f), cy + dp(9f), stroke); c.drawLine(cx - dp(8f), cy + dp(9f), cx + dp(4f), cy + dp(9f), stroke) }
            "close" -> { c.drawLine(cx - dp(7f), cy - dp(7f), cx + dp(7f), cy + dp(7f), stroke); c.drawLine(cx + dp(7f), cy - dp(7f), cx - dp(7f), cy + dp(7f), stroke) }
        }
    }

    private fun drawLangSheet(c: Canvas, w: Float, bottom: Float) {
        val p = ease(prog(langAt, 220))
        val cols = 3; val ch = dp(44f); val gap = dp(8f)
        val rows = (Gemini.languages.size + cols - 1) / cols
        val sheetH = rows * (ch + gap) + dp(24f)
        val sheet = RectF(dp(16f), bottom - sheetH + (1f - p) * dp(20f), w - dp(16f), bottom + (1f - p) * dp(20f))
        fill.color = 0xF21F1F23.toInt(); fill.alpha = (242 * p).toInt()
        c.drawRoundRect(sheet, dp(28f), dp(28f), fill); fill.alpha = 255
        val cw = (sheet.width() - dp(24f) - gap * (cols - 1)) / cols
        Gemini.languages.forEachIndexed { i, l ->
            val r = RectF(sheet.left + dp(12f) + (i % cols) * (cw + gap), sheet.top + dp(12f) + (i / cols) * (ch + gap), 0f, 0f)
            r.right = r.left + cw; r.bottom = r.top + ch
            fill.color = if (l == lang) 0xFF8AB4F8.toInt() else 0x22FFFFFF; fill.alpha = ((if (l == lang) 255 else 34) * p).toInt()
            c.drawRoundRect(r, ch / 2, ch / 2, fill); fill.alpha = 255
            tp.typeface = gsfMed; tp.textSize = dp(14f); tp.color = if (l == lang) 0xFF0B1A33.toInt() else Color.WHITE; tp.alpha = (255 * p).toInt()
            tp.textAlign = Paint.Align.CENTER; c.drawText(l, r.centerX(), r.centerY() + dp(5f), tp); tp.textAlign = Paint.Align.LEFT
            hits += "l:$l" to r
        }
        tp.alpha = 255
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = hits.lastOrNull { it.second.contains(e.x, e.y) }?.first }
            MotionEvent.ACTION_UP -> {
                val p = pressed; pressed = null
                if (p == null || hits.none { it.first == p && it.second.contains(e.x, e.y) }) {
                    if (langOpen) langOpen = false
                    return true
                }
                when {
                    p == "close" -> act.finish()
                    p == "orig" -> showOriginal = !showOriginal
                    p == "copy" -> if (blocks.isNotEmpty()) act.copyAll(blocks)
                    p == "lang" -> { langOpen = !langOpen; langAt = now() }
                    p.startsWith("l:") -> { langOpen = false; act.pickLang(p.substring(2)) }
                }
            }
            MotionEvent.ACTION_CANCEL -> pressed = null
        }
        return true
    }

    @Suppress("unused") private val ctx: Context = act
}
