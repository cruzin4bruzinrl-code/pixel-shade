package se.rob.glastangent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager

/** Takes ONE frame of the screen after you approved Android's screen-share dialog, then stops at once. */
class CaptureService : Service() {
    companion object { @Volatile var onFrame: ((Bitmap?) -> Unit)? = null }

    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val thread = HandlerThread("glas-capture").apply { start() }
    private val h = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private var delivered = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cap", "Skärmöversättning", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "cap").setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Glastangent läser skärmen").build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = intent?.getParcelableExtra("data", Intent::class.java)
        if (data == null) { deliver(null); return START_NOT_STICKY }
        try {
            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            mp = p
            p.registerCallback(object : MediaProjection.Callback() { override fun onStop() {} }, h)
            val b = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            val w = b.width(); val ht = b.height()
            val r = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 2)
            reader = r
            vd = p.createVirtualDisplay("glastangent", w, ht, resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, h)
            grab(0)
        } catch (_: Exception) { deliver(null) }
        return START_NOT_STICKY
    }

    private fun grab(n: Int) {
        h.postDelayed({
            val img = try { reader?.acquireLatestImage() } catch (_: Exception) { null }
            if (img == null) { if (n < 12) grab(n + 1) else deliver(null); return@postDelayed }
            val bmp = try {
                val pl = img.planes[0]
                val rowPad = pl.rowStride - pl.pixelStride * img.width
                val full = Bitmap.createBitmap(img.width + rowPad / pl.pixelStride, img.height, Bitmap.Config.ARGB_8888)
                full.copyPixelsFromBuffer(pl.buffer)
                Bitmap.createBitmap(full, 0, 0, img.width, img.height)
            } catch (_: Exception) { null } finally { img.close() }
            deliver(bmp)
        }, if (n == 0) 420L else 120L)
    }

    private fun deliver(b: Bitmap?) {
        if (delivered) return
        delivered = true
        try { vd?.release() } catch (_: Exception) { }
        try { mp?.stop() } catch (_: Exception) { }
        try { reader?.close() } catch (_: Exception) { }
        main.post { onFrame?.invoke(b); onFrame = null }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { thread.quitSafely(); super.onDestroy() }
}
