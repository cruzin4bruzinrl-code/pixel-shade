package se.rob.glastangent

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.FileProvider
import java.io.File

/** Your screenshots, read from the phone's gallery (Pictures/Screenshots), for the clipboard history. */
object Shots {
    private val cache = LruCache<String, Bitmap>(40)
    private val loading = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())

    /** Full access only: with "selected photos" Android hides every new screenshot from us. */
    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
    fun partial(c: Context) = !allowed(c) &&
        c.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    private fun canRead(c: Context) = allowed(c) || partial(c)

    private fun hidden(c: Context) = c.getSharedPreferences("glas", Context.MODE_PRIVATE).getStringSet("hiddenShots", emptySet())!!
    fun hide(c: Context, uri: String) {
        val sp = c.getSharedPreferences("glas", Context.MODE_PRIVATE)
        sp.edit().putStringSet("hiddenShots", (hidden(c) + uri).toSet()).apply()
    }

    /** What the last lookup saw (shown in settings, to find out why screenshots are missing). */
    @Volatile var diag = "inte sökt än"

    fun recent(c: Context, limit: Int = 30): List<Clips.Clip> {
        if (!canRead(c)) { diag = "ingen behörighet till bilder"; return emptyList() }
        val out = ArrayList<Clips.Clip>()
        val hid = hidden(c)
        // newest images first, matched in code: screenshot folders and names differ between phones and languages
        val words = listOf("screenshot", "skärmbild", "skärmdump", "screen_shot", "screencap", "screen shot")
        var seen = 0; var firstName = ""
        try {
            c.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cur ->
                while (cur.moveToNext() && out.size < limit && seen < 400) {
                    seen++
                    val name = cur.getString(2).orEmpty(); val path = cur.getString(3).orEmpty(); val bucket = cur.getString(4).orEmpty()
                    if (seen == 1) firstName = "$path$name"
                    val hay = "$name|$path|$bucket".lowercase()
                    if (words.none { it in hay }) continue
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cur.getLong(0)).toString()
                    if (uri in hid) continue
                    out += Clips.Clip("", cur.getLong(1) * 1000, false, uri)
                }
            }
            diag = "bilder lästa: $seen, skärmbilder: ${out.size}, senaste bild: $firstName"
        } catch (e: Exception) { diag = "fel: ${e.message}" }
        return out
    }

    /** Thumbnail if cached; otherwise starts loading it and calls [ready] when done. */
    fun thumb(c: Context, uri: String, ready: () -> Unit): Bitmap? {
        cache.get(uri)?.let { return it }
        if (loading.add(uri)) Thread {
            val b = try { c.contentResolver.loadThumbnail(Uri.parse(uri), Size(420, 420), null) } catch (_: Exception) { null }
            main.post { loading.remove(uri); if (b != null) { cache.put(uri, b); ready() } }
        }.start()
        return null
    }

    /** A copy of the image the target app may read (our own FileProvider). */
    fun shareable(c: Context, uri: String): Uri? = try {
        val dir = File(c.cacheDir, "shots").apply { mkdirs() }
        val f = File(dir, "bild_${System.currentTimeMillis()}.png")
        c.contentResolver.openInputStream(Uri.parse(uri))?.use { ins -> f.outputStream().use { ins.copyTo(it) } }
        dir.listFiles()?.filter { it != f && System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        FileProvider.getUriForFile(c, "se.rob.glastangent.files", f)
    } catch (_: Exception) { null }
}
