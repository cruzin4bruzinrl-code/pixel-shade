package se.rob.glastangent

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent

/**
 * Only takes a screenshot when the keyboard asks for one (to read the screen for you, or the home screen's colour). It cannot read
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

/** A picture of the screen, only when you ask Gemini or the translator to read it. */
object Backdrop {
    private val main = Handler(Looper.getMainLooper())
    fun available() = BackdropService.instance != null

    /** A plain screenshot for reading the screen; null if the service is off or it failed. */
    fun fullShot(done: (Bitmap?) -> Unit) {
        val svc = BackdropService.instance ?: return done(null)
        svc.shot { b -> main.post { done(b) } }
    }
}
