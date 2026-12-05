package se.rob.glastangent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Clipboard history: everything you copy, kept on the phone only. Pinned items never expire. */
object Clips {
    class Clip(val text: String, var time: Long, var pinned: Boolean)

    private var list: MutableList<Clip>? = null
    private fun file(c: Context) = File(c.filesDir, "clips.json")

    private fun load(c: Context): MutableList<Clip> {
        list?.let { return it }
        val out = ArrayList<Clip>()
        try {
            val a = JSONArray(file(c).readText())
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); out += Clip(o.getString("t"), o.getLong("d"), o.optBoolean("p")) }
        } catch (_: Exception) { }
        list = out
        return out
    }

    private fun save(c: Context) {
        val a = JSONArray()
        load(c).forEach { a.put(JSONObject().put("t", it.text).put("d", it.time).put("p", it.pinned)) }
        val s = a.toString()
        Thread { try { file(c).writeText(s) } catch (_: Exception) { } }.start()
    }

    fun all(c: Context): List<Clip> = load(c).sortedWith(compareByDescending<Clip> { it.pinned }.thenByDescending { it.time })

    fun add(c: Context, text: String) {
        val t = text.take(5000)
        if (t.isBlank()) return
        val l = load(c)
        val old = l.firstOrNull { it.text == t }
        if (old != null) old.time = System.currentTimeMillis() else l += Clip(t, System.currentTimeMillis(), false)
        // keep the 60 newest unpinned
        val unpinned = l.filter { !it.pinned }.sortedByDescending { it.time }
        if (unpinned.size > 60) l.removeAll(unpinned.drop(60).toSet())
        save(c)
    }

    fun remove(c: Context, clip: Clip) { load(c).remove(clip); save(c) }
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
