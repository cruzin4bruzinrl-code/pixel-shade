package se.rob.glastangent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Clipboard history: everything you copy, kept on the phone only. Pinned items never expire. */
object Clips {
    class Clip(val text: String, var time: Long, var pinned: Boolean, val uri: String? = null)

    private var list: MutableList<Clip>? = null
    private fun file(c: Context) = File(c.filesDir, "clips.json")

    private fun load(c: Context): MutableList<Clip> {
        list?.let { return it }
        val out = ArrayList<Clip>()
        try {
            val a = JSONArray(file(c).readText())
            val now = System.currentTimeMillis()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                // earlier versions could stamp old copies far in the future ("nyss" forever): send those back a day
                val d = o.getLong("d").let { if (it > now + 60_000) now - 86_400_000 else it }
                out += Clip(o.getString("t"), d, o.optBoolean("p"), o.optString("u").ifEmpty { null })
            }
        } catch (_: Exception) { }
        list = out
        return out
    }

    private fun save(c: Context) {
        val a = JSONArray()
        load(c).forEach { a.put(JSONObject().put("t", it.text).put("d", it.time).put("p", it.pinned).put("u", it.uri ?: "")) }
        val s = a.toString()
        Thread { try { file(c).writeText(s) } catch (_: Exception) { } }.start()
    }

    /** Copied text plus your screenshots, pinned first, newest first. */
    fun all(c: Context): List<Clip> {
        val own = load(c)
        val pinnedUris = own.mapNotNull { it.uri }.toSet()
        val shots = Shots.recent(c).filter { it.uri !in pinnedUris }
        // newest first, always: a new screenshot or copy lands at the very top; pinned ones keep their pin but follow time
        return (own + shots).sortedByDescending { it.time }
    }

    fun latestText(c: Context): Clip? = load(c).filter { it.uri == null }.maxByOrNull { it.time }

    /** Pinning a screenshot keeps it in the history even if it is deleted from the gallery list. */
    fun pinImage(c: Context, clip: Clip) {
        val l = load(c)
        val own = l.firstOrNull { it.uri == clip.uri }
        if (own != null) own.pinned = !own.pinned else l += Clip("", clip.time, true, clip.uri)
        save(c)
    }

    /** Keys, tokens and passwords: one long "word" mixing letters and digits. Shown masked. */
    fun looksSecret(s: String): Boolean {
        val t = s.trim()
        if (t.length < 16 || t.any { it.isWhitespace() }) return false
        if (t.startsWith("http")) return false
        return t.any { it.isDigit() } && t.any { it.isLetter() } && t.count { it.isUpperCase() } >= 2
    }

    fun add(c: Context, text: String, time: Long = System.currentTimeMillis()) {
        val t = text.take(5000)
        if (t.isBlank()) return
        val l = load(c)
        val old = l.firstOrNull { it.text == t }
        if (old != null) { if (time > old.time) old.time = time } else l += Clip(t, time, false)
        // keep the 60 newest unpinned
        val unpinned = l.filter { !it.pinned }.sortedByDescending { it.time }
        if (unpinned.size > 60) l.removeAll(unpinned.drop(60).toSet())
        save(c)
    }

    fun remove(c: Context, clip: Clip) {
        if (clip.uri != null) { Shots.hide(c, clip.uri); load(c).removeAll { it.uri == clip.uri }; save(c); return }
        load(c).remove(clip); save(c)
    }
    fun togglePin(c: Context, clip: Clip) { clip.pinned = !clip.pinned; save(c) }
    fun clearUnpinned(c: Context) { load(c).removeAll { !it.pinned }; save(c) }
    fun clearAll(c: Context) { load(c).clear(); save(c) }

    fun ago(t: Long): String {
        val s = (System.currentTimeMillis() - t) / 1000
        return when {
            s < 60 -> "nyss"; s < 3600 -> "${s / 60} min"; s < 86400 -> "${s / 3600} h"; else -> "${s / 86400} d"
        }
    }
}
