package se.rob.glastangent

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.*
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.SystemClock
import android.text.Layout as TextLayout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * "Översätt skärmen", Circle-to-Search style: the screen freezes and eases back into a rounded card
 * wrapped in a living Gemini glow, every line of text lights up with a shimmer while it is read,
 * and the translations dissolve in on top, one block after another.
 */
class ScreenTranslateActivity : Activity() {
    private lateinit var view: TranslateView
    private var lang = "Engelska"
    private var shot: Bitmap? = null
    private var found: List<Local.Found> = emptyList()
    private var run = 0
    private var copyMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lang = intent.getStringExtra("lang") ?: Prefs.lastLang(this)
        copyMode = intent.getStringExtra("mode") == "copy"
        view = TranslateView(this)
        view.copyMode = copyMode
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
        if (res != RESULT_OK || data == null) { finishQuiet(); return }
        CaptureService.onFrame = { b ->
            if (b == null) { Toast.makeText(this, "Kunde inte läsa skärmen", Toast.LENGTH_LONG).show(); finishQuiet() }
            else { shot = b; view.setShot(b); readAndTranslate() }
        }
        startForegroundService(Intent(this, CaptureService::class.java).putExtra("code", res).putExtra("data", data))
    }

    private fun readAndTranslate() {
        val b = shot ?: return
        view.status("Läser skärmen…")
        val sb = (resources.getDimensionPixelSize(resources.getIdentifier("status_bar_height", "dimen", "android")) * 1.1f).toInt()
        Local.read(b, sb) { list ->
            if (list == null) { view.fail("Kunde inte läsa texten på skärmen."); return@read }
            found = list
            if (list.isEmpty()) { view.fail("Hittade ingen text att översätta."); return@read }
            view.setFound(list)
            if (copyMode) view.status("Tryck eller dra över texten du vill ha") else translate()
        }
    }

    private fun translate() {
        val my = ++run
        val texts = found.map { it.text }
        view.startTranslating(lang)
        val useGemini = Prefs.geminiKey(this).isNotEmpty()
        val done: (List<String>?, String?) -> Unit = { out, err ->
            if (my == run) { if (out != null) view.setTranslations(out) else view.fail(err ?: "Något gick fel") }
        }
        if (theirLang == null) Local.detect(texts.joinToString(" ")) { l -> theirLang = l?.takeIf { it != lang }; view.invalidate() }
        if (useGemini) Gemini.translateList(this, texts, lang) { out, err ->
            if (out != null || !Local.supported(lang)) done(out, err)
            else Local.translate(texts, lang, { view.status(it) }, done)   // Gemini failed: fall back on-device
        }
        else if (Local.supported(lang)) Local.translate(texts, lang, { view.status(it) }, done)
        else done(null, "$lang kräver en Gemini-nyckel (finns inte offline).")
    }

    /** Their language, found after translating: offered as "Svara på …". */
    var theirLang: String? = null

    /** Starts the chat translation in the keyboard, in their language, and goes back to the chat. */
    fun replyInTheirs() {
        val l = theirLang ?: return
        Prefs.setChatLang(this, l)
        getSharedPreferences("glas", MODE_PRIVATE).edit().putLong("liveStart", System.currentTimeMillis()).apply()
        close()
    }

    fun pickLang(l: String) { lang = l; Prefs.setLastLang(this, l); if (found.isNotEmpty()) translate() }

    /** Copies the chosen text blocks (in reading order) and closes with a soft fade. */
    fun copyBlocks(idx: List<Int>) {
        val pick = (if (idx.isEmpty()) found.indices.toList() else idx).sortedWith(compareBy({ found[it].box.top / 24 }, { found[it].box.left }))
        val txt = pick.joinToString("\n") { found[it].text }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Text från skärmen", txt))
        Toast.makeText(this, if (idx.isEmpty()) "All text kopierad" else "Kopierat", Toast.LENGTH_SHORT).show()
        close()
    }

    fun copyAll(texts: List<String>) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Översättning", texts.joinToString("\n")))
        Toast.makeText(this, "Översättningen kopierad", Toast.LENGTH_SHORT).show()
    }

    fun close() = view.playOut { finishQuiet() }

    private fun finishQuiet() { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = close()
}

@SuppressLint("ViewConstructor")
class TranslateView(private val act: ScreenTranslateActivity) : View(act) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private fun now() = SystemClock.uptimeMillis()
    private fun ease(f: Float) = 1f - (1f - f).pow(3)
    /** Smooth spring-like ease with a hint of overshoot. */
    private fun easeBack(f: Float): Float { val c = 1.4f; val x = f - 1f; return 1f + (c + 1f) * x * x * x + c * x * x }
    private fun prog(t0: Long, dur: Int) = if (t0 == 0L) 0f else ((now() - t0).toFloat() / dur).coerceIn(0f, 1f)
    private val t0 = now()
    private fun time() = (now() - t0) / 1000f

    private var shot: Bitmap? = null
    private var shotAt = 0L
    private var outAt = 0L
    private var found: List<Local.Found> = emptyList()
    private var foundAt = 0L
    private var tr: List<String>? = null
    private var trAt = 0L
    private var workAt = 0L
    private var restAt = 0L
    private var busyFrom = 0f
    private var busyNow = 0f
    private var working = false
        set(v) { if (field != v) { field = v; if (v) workAt = now() else { restAt = now(); busyFrom = busyNow } } }
    private var statusText = ""
    private var error: String? = null
    private var lang = ""
    private var showOriginal = false
    var copyMode = false
    private val selected = LinkedHashSet<Int>()
    private val selAt = HashMap<Int, Long>()
    private val blockRects = ArrayList<RectF>()
    private var dragAdd: Boolean? = null
    private var origAt = 0L

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val gsf = ResourcesCompat.getFont(act, R.font.gsf_regular) ?: Typeface.DEFAULT
    private val gsfMed = ResourcesCompat.getFont(act, R.font.gsf_medium) ?: Typeface.DEFAULT_BOLD
    private val hits = ArrayList<Pair<String, RectF>>()
    private var pressed: String? = null
    private var langOpen = false
    private var langAt = 0L
    private val layouts = HashMap<Int, StaticLayout>()
    private val bgCols = HashMap<Int, Int>()

    fun setShot(b: Bitmap) { shot = b; shotAt = now(); working = true; invalidate() }
    fun status(s: String) { statusText = s; invalidate() }
    fun setFound(f: List<Local.Found>) { found = f; foundAt = now(); bgCols.clear(); if (copyMode) working = false; invalidate() }
    fun startTranslating(l: String) { lang = l; tr = null; error = null; working = true; layouts.clear(); langOpen = false; statusText = "Översätter till ${l.lowercase()}…"; invalidate() }
    fun setTranslations(t: List<String>) { tr = t; trAt = now(); working = false; layouts.clear(); invalidate() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); Raster.forget() }
    fun fail(e: String) { error = e; working = false; invalidate() }
    fun playOut(then: () -> Unit) { outAt = now(); invalidate(); postDelayed(then, 260) }

    /** Where the frozen screen sits: eases from full size into a slightly smaller rounded card. */
    private fun cardRect(w: Float, h: Float): RectF {
        val inP = easeBack(prog(shotAt, 520))
        val outP = ease(prog(outAt, 260))
        val k = (inP * (1f - outP)).coerceIn(0f, 1.05f)
        val s = 1f - 0.055f * k
        val cw = w * s; val ch = h * s
        val top = (h - ch) / 2 - dp(18f) * k
        return RectF((w - cw) / 2, top, (w + cw) / 2, top + ch)
    }

    override fun onDraw(c: Canvas) {
        hits.clear()
        val b = shot ?: return   // nothing drawn before the frame arrives, so the real screen is what gets captured
        val w = width.toFloat(); val h = height.toFloat()
        val k = ease(prog(shotAt, 420)) * (1f - ease(prog(outAt, 260)))
        // backdrop behind the shrinking card
        fill.color = Color.BLACK; fill.alpha = (235 * k).toInt(); c.drawRect(0f, 0f, w, h, fill); fill.alpha = 255

        val card = cardRect(w, h)
        val rad = dp(34f) * k
        val clip = Path().apply { addRoundRect(card, rad, rad, Path.Direction.CW) }
        // Gemini at work: the picture dims, its edge melts and waves of light pass; then it sharpens again
        val moving = Raster.moves()
        val busy = if (working) Raster.smooth(prog(workAt, 550)) else busyFrom * (1f - Raster.smooth(prog(restAt, 400)))
        busyNow = busy
        var front = 0f; var energy = 0f
        if (workAt != 0L && moving) {
            val el = now() - workAt; val n = el / Raster.CYCLE; val ms = el % Raster.CYCLE
            if (working || n * Raster.CYCLE + workAt <= restAt) { front = Raster.front(ms, n % 2 == 1L); energy = Raster.energy(ms) * k }
        }
        val since = now() - shotAt
        val open = if (outAt != 0L) Raster.bloom(now() - outAt, true) else if (since < Raster.OPEN) Raster.bloom(since, false) else 0f
        val done = if (!working && restAt != 0L && error == null) (now() - restAt) / 1400f else 1f
        val flash = if (done >= 1f) 0f else Raster.smooth(done / 0.16f) * (1f - Raster.smooth((done - 0.16f) / 0.84f))
        Raster.picture(c, b, card, rad, d, w, h, time() % 600f, busy * k, 1f - 0.34f * busy * k, front, energy, if (moving) open else 0f, max(flash, 0.45f * busy) * k)
        c.save(); c.clipPath(clip)
        val sx = card.width() / b.width; val sy = card.height() / b.height
        val m = Matrix().apply { setScale(sx, sy); postTranslate(card.left, card.top) }
        drawBlocks(c, b, m)
        c.restore()
        Light.error?.let { Crash.log(context, "shader", it); Light.error = null }
        drawBar(c, w, h, k)
        // at rest nothing is redrawn
        val last = maxOf(shotAt, restAt, outAt).let { maxOf(it, origAt, langAt) }
        val t1 = maxOf(maxOf(last, selAt.values.maxOrNull() ?: 0L) + 1500L, maxOf(foundAt, trAt) + 900L + 28L * found.size)
        if (working || now() < t1) postInvalidateOnAnimation()
    }

    private fun mapRect(m: Matrix, r: Rect) = RectF(r).also { m.mapRect(it) }

    private fun drawBlocks(c: Canvas, b: Bitmap, m: Matrix) {
        blockRects.clear()
        if (copyMode) { drawSelectable(c, m); return }
        val trList = tr
        val origP = if (showOriginal) ease(prog(origAt, 260)) else 1f - ease(prog(origAt, 260))
        found.forEachIndexed { i, f ->
            val r = mapRect(m, f.box).apply { inset(-dp(3f), -dp(2f)) }
            // 1) read: each block lights up in turn
            val appear = ease(((now() - foundAt - i * 22).toFloat() / 380f).coerceIn(0f, 1f))
            val revealed = if (trList != null) ease(((now() - trAt - i * 28).toFloat() / 420f).coerceIn(0f, 1f)) else 0f
            val shimmerA = appear * (1f - revealed)
            if (shimmerA > 0.01f) {
                fill.color = Color.WHITE.alpha((26 * shimmerA).toInt())
                c.drawRoundRect(r, dp(8f), dp(8f), fill)
                fill.alpha = 255
                stroke.strokeWidth = dp(1.2f); stroke.color = Color.WHITE; stroke.alpha = (120 * shimmerA).toInt()
                c.drawRoundRect(r, dp(8f), dp(8f), stroke); stroke.alpha = 255
            }
            // 2) translation dissolves in over the original text
            val tA = revealed * origP
            if (trList != null && tA > 0.01f) {
                val bg = bgCols.getOrPut(i) { sample(b, f.box) }
                val lum = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255
                c.save()
                val s = 0.97f + 0.03f * revealed
                c.scale(s, s, r.centerX(), r.centerY())
                fill.color = bg; fill.alpha = (255 * tA).toInt()
                c.drawRoundRect(r, dp(6f), dp(6f), fill); fill.alpha = 255
                val sl = layoutFor(i, trList.getOrElse(i) { f.text }, r, if (lum > 0.55) 0xFF141414.toInt() else Color.WHITE)
                c.clipRect(r)
                c.translate(r.left + dp(3f), r.top + max(0f, (r.height() - sl.height) / 2) + (1f - revealed) * dp(5f))
                sl.paint.alpha = (255 * tA).toInt()
                sl.draw(c)
                c.restore()
            }
        }
    }

    /** Copy mode: every text block gets a soft glowing outline; chosen ones fill in with a gentle pop. */
    private fun drawSelectable(c: Canvas, m: Matrix) {
        found.forEachIndexed { i, f ->
            val r = mapRect(m, f.box).apply { inset(-dp(4f), -dp(3f)) }
            blockRects += r
            val appear = ease(((now() - foundAt - i * 18).toFloat() / 360f).coerceIn(0f, 1f))
            if (appear <= 0f) return@forEachIndexed
            val sel = i in selected
            val sp = selAt[i]?.let { ease(((now() - it).toFloat() / 220f).coerceIn(0f, 1f)) } ?: 1f
            val k = if (sel) sp else 1f - sp
            c.save()
            val s = 1f + 0.04f * k * (1f - k) * 4f
            c.scale(s, s, r.centerX(), r.centerY())
            fill.color = 0xFF8AB4F8.toInt(); fill.alpha = (int(70 * k + 18 * (1f - k)) * appear).toInt()
            c.drawRoundRect(r, dp(8f), dp(8f), fill); fill.alpha = 255
            stroke.color = if (sel) 0xFF8AB4F8.toInt() else Color.WHITE
            stroke.alpha = ((if (sel) 255 else 150) * appear).toInt(); stroke.strokeWidth = dp(if (sel) 2f else 1.2f)
            c.drawRoundRect(r, dp(8f), dp(8f), stroke); stroke.alpha = 255
            c.restore()
        }
    }
    private fun int(f: Float) = f

    private fun layoutFor(i: Int, text: String, r: RectF, col: Int): StaticLayout {
        layouts[i]?.let { if (it.paint.color or (0xFF shl 24) == col or (0xFF shl 24)) return it }
        val maxW = (r.width() - dp(6f)).toInt().coerceAtLeast(10)
        var size = min(dp(24f), max(dp(10f), r.height() * 0.78f))
        var sl: StaticLayout
        while (true) {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = gsf; color = col }
            sl = StaticLayout.Builder.obtain(text, 0, text.length, p, maxW).setAlignment(TextLayout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false).build()
            if (sl.height <= r.height() + dp(2f) || size <= dp(8f)) break
            size *= 0.92f
        }
        layouts[i] = sl
        return sl
    }

    /** Background colour of a text block: the most common colour along its edge. */
    private fun sample(b: Bitmap, r: Rect): Int {
        val pts = ArrayList<Pair<Int, Int>>()
        for (k in 0..8) {
            val x = r.left + (r.width() * k / 8); pts += x to (r.top - 2); pts += x to (r.bottom + 2)
        }
        val cols = pts.map { (x, y) -> b.getPixel(x.coerceIn(0, b.width - 1), y.coerceIn(0, b.height - 1)) }
        return cols.groupBy { (Color.red(it) / 24) * 4096 + (Color.green(it) / 24) * 64 + Color.blue(it) / 24 }
            .maxByOrNull { it.value.size }!!.value.first()
    }

    private fun sparkle(c: Canvas, cx: Float, cy: Float, size: Float, spin: Float) {
        val p = Path(); val r = size / 2; val k = r * 0.18f
        p.moveTo(cx, cy - r); p.quadTo(cx + k, cy - k, cx + r, cy); p.quadTo(cx + k, cy + k, cx, cy + r)
        p.quadTo(cx - k, cy + k, cx - r, cy); p.quadTo(cx - k, cy - k, cx, cy - r); p.close()
        c.save(); c.rotate(spin, cx, cy)
        fill.shader = LinearGradient(cx - r, cy + r, cx + r, cy - r, intArrayOf(0xFF4285F4.toInt(), 0xFF9B72CB.toInt(), 0xFFD96570.toInt()), null, Shader.TileMode.CLAMP)
        c.drawPath(p, fill); fill.shader = null
        c.restore()
    }

    private fun drawBar(c: Canvas, w: Float, h: Float, k: Float) {
        if (k <= 0.01f) return
        val barH = dp(64f)
        val top = h - barH - dp(26f) + (1f - k) * dp(40f)
        val bar = RectF(dp(14f), top, w - dp(14f), top + barH)
        fill.color = Color.BLACK
        fill.shader = LinearGradient(0f, bar.top, 0f, bar.bottom, 0xFF1E1F24.toInt().alpha((246 * k).toInt()), 0xFF131418.toInt().alpha((246 * k).toInt()), Shader.TileMode.CLAMP)
        c.drawRoundRect(bar, barH / 2, barH / 2, fill); fill.shader = null
        stroke.color = Color.WHITE.alpha((22 * k).toInt()); stroke.strokeWidth = dp(1f)
        c.drawRoundRect(bar, barH / 2, barH / 2, stroke)
        val spin = if (working && Raster.moves()) (time() * 120f) % 360f else 0f
        sparkle(c, bar.left + dp(32f), bar.centerY(), dp(22f), spin)
        val btnW = dp(46f); val btns = if (copyMode) listOf("all", "copy", "close") else listOf("lang", "orig", "copy", "close")
        val btnLeft = bar.right - dp(6f) - btnW * btns.size
        tp.typeface = gsfMed; tp.textSize = dp(15f); tp.color = Color.WHITE; tp.alpha = (255 * k).toInt(); tp.textAlign = Paint.Align.LEFT
        val status = error ?: if (copyMode) (if (found.isEmpty()) statusText else if (selected.isEmpty()) "Tryck eller dra över texten" else "${selected.size} valda") else if (working) statusText else if (showOriginal) "Original" else lang
        val avail = btnLeft - (bar.left + dp(56f)) - dp(6f)
        c.drawText(TextUtils.ellipsize(status, tp, avail, TextUtils.TruncateAt.END).toString(), bar.left + dp(56f), bar.centerY() + dp(5.5f), tp)
        btns.forEachIndexed { i, id ->
            val r = RectF(btnLeft + i * btnW, bar.top + dp(8f), btnLeft + (i + 1) * btnW, bar.bottom - dp(8f))
            hits += id to r
            if (pressed == id) { fill.color = 0x33FFFFFF; c.drawCircle(r.centerX(), r.centerY(), dp(20f), fill) }
            icon(c, id, r.centerX(), r.centerY(), k)
        }
        // "Svara på thailändska": springs up once the translation is done
        val their = act.theirLang
        if (!copyMode && their != null && tr != null && !langOpen) {
            val p = easeBack(prog(trAt + 250, 520))
            tp.typeface = gsfMed; tp.textSize = dp(15f)
            val label = "Svara på " + their.lowercase()
            val pw = tp.measureText(label) + dp(62f)
            val pr = RectF(w / 2 - pw / 2, bar.top - dp(62f), w / 2 + pw / 2, bar.top - dp(14f))
            c.save(); c.scale(p, p, pr.centerX(), pr.bottom)
            fill.color = if (pressed == "reply") 0xFF3E68D6.toInt() else 0xFF2B55C4.toInt()   // the one main button
            c.drawRoundRect(pr, pr.height() / 2, pr.height() / 2, fill)
            val bx = pr.left + dp(26f); val by = pr.centerY()
            stroke.color = Color.WHITE; stroke.strokeWidth = dp(1.8f); stroke.strokeJoin = Paint.Join.ROUND
            c.drawPath(Path().apply {
                addRoundRect(RectF(bx - dp(9f), by - dp(8f), bx + dp(9f), by + dp(5f)), dp(4.5f), dp(4.5f), Path.Direction.CW)
                moveTo(bx - dp(4.5f), by + dp(5f)); lineTo(bx - dp(4.5f), by + dp(9f)); lineTo(bx, by + dp(5f))
            }, stroke)
            tp.color = Color.WHITE; tp.alpha = 255; tp.textAlign = Paint.Align.LEFT
            c.drawText(label, pr.left + dp(46f), pr.centerY() + dp(5.5f), tp)
            c.restore()
            hits += "reply" to pr
            tp.color = Color.WHITE
        }
        if (langOpen) drawLangSheet(c, w, bar.top - dp(12f))
    }

    private fun icon(c: Canvas, id: String, cx: Float, cy: Float, a: Float) {
        stroke.color = Color.WHITE; stroke.alpha = (255 * a).toInt(); stroke.strokeWidth = dp(1.8f)
        when (id) {
            "lang" -> { tp.textAlign = Paint.Align.CENTER; tp.textSize = dp(14f); c.drawText("文A", cx, cy + dp(5f), tp); tp.textAlign = Paint.Align.LEFT }
            "all" -> { tp.textAlign = Paint.Align.CENTER; tp.textSize = dp(13f); c.drawText("Allt", cx, cy + dp(5f), tp); tp.textAlign = Paint.Align.LEFT }
            "orig" -> { c.drawCircle(cx, cy, dp(8f), stroke); fill.color = Color.WHITE
                c.drawArc(RectF(cx - dp(8f), cy - dp(8f), cx + dp(8f), cy + dp(8f)), 90f, 180f, true, fill) }
            "copy" -> { c.drawRoundRect(RectF(cx - dp(4f), cy - dp(8f), cx + dp(8f), cy + dp(5f)), dp(2.5f), dp(2.5f), stroke)
                c.drawLine(cx - dp(8f), cy - dp(4f), cx - dp(8f), cy + dp(9f), stroke); c.drawLine(cx - dp(8f), cy + dp(9f), cx + dp(4f), cy + dp(9f), stroke) }
            "close" -> { c.drawLine(cx - dp(7f), cy - dp(7f), cx + dp(7f), cy + dp(7f), stroke); c.drawLine(cx + dp(7f), cy - dp(7f), cx - dp(7f), cy + dp(7f), stroke) }
        }
        stroke.alpha = 255
    }

    private fun drawLangSheet(c: Canvas, w: Float, bottom: Float) {
        val p = easeBack(prog(langAt, 320)).coerceAtMost(1.03f)
        val cols = 3; val ch = dp(44f); val gap = dp(8f)
        val rows = (Gemini.common.size + cols - 1) / cols
        val sheetH = rows * (ch + gap) + dp(16f)
        val sheet = RectF(dp(14f), bottom - sheetH, w - dp(14f), bottom)
        c.save()
        c.scale(0.94f + 0.06f * p, 0.94f + 0.06f * p, sheet.centerX(), sheet.bottom)
        fill.color = 0xFF1A1B20.toInt(); fill.alpha = (248 * p.coerceAtMost(1f)).toInt()
        c.drawRoundRect(sheet, dp(28f), dp(28f), fill); fill.alpha = 255
        val cw = (sheet.width() - dp(24f) - gap * (cols - 1)) / cols
        Gemini.common.forEachIndexed { i, l ->
            val ip = ease(((now() - langAt - i * 14).toFloat() / 260f).coerceIn(0f, 1f))
            val r = RectF(sheet.left + dp(12f) + (i % cols) * (cw + gap), sheet.top + dp(8f) + (i / cols) * (ch + gap) + (1f - ip) * dp(8f), 0f, 0f)
            r.right = r.left + cw; r.bottom = r.top + ch
            val sel = l == lang
            fill.color = if (sel) 0xFF45474F.toInt() else 0x1FFFFFFF; fill.alpha = ((if (sel) 255 else 31) * ip).toInt()
            c.drawRoundRect(r, ch / 2, ch / 2, fill); fill.alpha = 255
            tp.typeface = gsfMed; tp.textSize = dp(14f); tp.color = Color.WHITE; tp.alpha = (255 * ip).toInt()
            tp.textAlign = Paint.Align.CENTER; c.drawText(l, r.centerX(), r.centerY() + dp(5f), tp); tp.textAlign = Paint.Align.LEFT
            hits += "l:$l" to r
        }
        c.restore()
        tp.alpha = 255
    }

    private fun toggle(i: Int, add: Boolean) {
        if (add == (i in selected)) return
        if (add) selected += i else selected -= i
        selAt[i] = now()
        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        invalidate()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = hits.lastOrNull { it.second.contains(e.x, e.y) }?.first
                if (pressed == null && copyMode) {
                    val i = blockRects.indexOfFirst { it.contains(e.x, e.y) }
                    if (i >= 0) { dragAdd = i !in selected; toggle(i, dragAdd!!) }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val add = dragAdd
                if (add != null) { val i = blockRects.indexOfFirst { it.contains(e.x, e.y) }; if (i >= 0) toggle(i, add) }
            }
            MotionEvent.ACTION_UP -> {
                val p = pressed; pressed = null
                if (dragAdd != null) { dragAdd = null; return true }
                if (p == null || hits.none { it.first == p && it.second.contains(e.x, e.y) }) { langOpen = false; return true }
                when {
                    p == "close" -> act.close()
                    p == "reply" -> act.replyInTheirs()
                    p == "orig" -> { showOriginal = !showOriginal; origAt = now() }
                    p == "copy" && copyMode -> act.copyBlocks(selected.toList())
                    p == "all" -> { found.indices.forEach { toggle(it, true) } }
                    p == "copy" -> tr?.let { act.copyAll(it) }
                    p == "lang" -> { langOpen = !langOpen; langAt = now() }
                    p.startsWith("l:") -> { langOpen = false; act.pickLang(p.substring(2)) }
                }
            }
            MotionEvent.ACTION_CANCEL -> pressed = null
        }
        return true
    }
}
