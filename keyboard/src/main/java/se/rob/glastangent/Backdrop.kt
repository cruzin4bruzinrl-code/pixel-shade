package se.rob.glastangent

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent

/**
 * Only takes a screenshot when the keyboard asks for one (to blur what is behind it). It cannot read
 * text, buttons or any window content (canRetrieveWindowContent=false).
 */
class BackdropService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }
    override fun onUnbind(intent: android.content.Intent?): Boolean { if (instance === this) instance = null; return super.onUnbind(intent) }
    // When you land on the home screen, look at it once in a while: the keyboard takes its colour from what
    // the wallpaper really looks like right now (Samsung's dynamic wallpapers change without telling apps).
    private var lastHome = 0L
    private val homePkg by lazy {
        packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
    }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg != homePkg && !pkg.contains("launcher")) return
        // the launcher also hosts Recents (app cards with other apps' colours): only the real home screen counts
        val cls = e.className?.toString().orEmpty()
        if (cls.contains("Recents", true) || cls.contains("Overview", true) || cls.contains("TaskView", true)) return
        val now = System.currentTimeMillis()
        if (now - lastHome < 15_000) return
        lastHome = now
        val h = android.os.Handler(mainLooper)
        // two looks, a second apart: an animation or a passing app makes them disagree, and then we keep the old colour
        h.postDelayed({
            shot { a ->
                if (a == null) { getSharedPreferences("glas", MODE_PRIVATE).edit().putString("homeDiag", "Hemskärm: skärmbild nekades").apply(); return@shot }
                h.postDelayed({
                    shot { b -> if (b != null) Thread { Pal.homeSeen(this, a, b) }.start() }
                }, 1000)
            }
        }, 900)
    }
    override fun onInterrupt() {}


    fun shot(done: (Bitmap?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    val bmp = try {
                        Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    } catch (_: Throwable) { null } finally { try { r.hardwareBuffer.close() } catch (_: Throwable) { } }
                    done(bmp)
                }
                override fun onFailure(code: Int) { done(null) }
            })
        } catch (_: Throwable) { done(null) }
    }

    companion object { @Volatile var instance: BackdropService? = null }
}

/** What lies behind the keyboard: a softly blurred copy (liquid) and a heavily blurred one (frost). */
object Backdrop {
    @Volatile var clear: Bitmap? = null
    @Volatile var frost: Bitmap? = null
    @Volatile var screenW = 1
    @Volatile var screenH = 1
    @Volatile var version = 0
    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    fun available() = BackdropService.instance != null

    /** A plain screenshot (no blur) for reading the screen; null if the service is off or it failed. */
    fun fullShot(done: (Bitmap?) -> Unit) {
        val svc = BackdropService.instance ?: return done(null)
        svc.shot { b -> main.post { done(b) } }
    }

    @Volatile var brightness = -1f

    fun capture(done: () -> Unit) {
        val svc = BackdropService.instance ?: return
        if (busy) return
        busy = true
        svc.shot { bmp ->
            if (bmp == null) { busy = false; return@shot }
            Thread {
                try {
                    val c = Bitmap.createScaledBitmap(bmp, (bmp.width / 3).coerceAtLeast(8), (bmp.height / 3).coerceAtLeast(8), true)
                    blur(c, 2, 2)
                    val f = Bitmap.createScaledBitmap(bmp, (bmp.width / 14).coerceAtLeast(4), (bmp.height / 14).coerceAtLeast(4), true)
                    blur(f, 3, 3)
                    screenW = bmp.width; screenH = bmp.height
                    // how bright is the lower part of the screen (where the keyboard sits)?
                    var sum = 0.0; var n = 0
                    for (y in (f.height * 0.55f).toInt() until f.height) for (x in 0 until f.width) {
                        val p = f.getPixel(x, y)
                        sum += (0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)) / 255.0; n++
                    }
                    if (n > 0) brightness = (sum / n).toFloat()
                    clear = c; frost = f; version++
                    main.post { busy = false; done() }
                } catch (_: Throwable) { main.post { busy = false } }
            }.start()
        }
    }

    /** Fast separable box blur, repeated passes ≈ gaussian. */
    private fun blur(b: Bitmap, radius: Int, passes: Int) {
        val w = b.width; val h = b.height
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        repeat(passes) {
            pass(px, tmp, w, h, radius, true); pass(tmp, px, w, h, radius, false)
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val n = if (horiz) w else h; val lines = if (horiz) h else w
        val div = 2 * r + 1
        for (l in 0 until lines) {
            var ra = 0; var rr = 0; var rg = 0; var rb = 0
            fun at(i: Int): Int { val k = i.coerceIn(0, n - 1); return if (horiz) src[l * w + k] else src[k * w + l] }
            for (i in -r..r) { val c = at(i); ra += c ushr 24; rr += (c shr 16) and 255; rg += (c shr 8) and 255; rb += c and 255 }
            for (i in 0 until n) {
                val idx = if (horiz) l * w + i else i * w + l
                dst[idx] = ((ra / div) shl 24) or ((rr / div) shl 16) or ((rg / div) shl 8) or (rb / div)
                val o = at(i - r); val ni = at(i + r + 1)
                ra += (ni ushr 24) - (o ushr 24); rr += ((ni shr 16) and 255) - ((o shr 16) and 255)
                rg += ((ni shr 8) and 255) - ((o shr 8) and 255); rb += (ni and 255) - (o and 255)
            }
        }
    }
}
