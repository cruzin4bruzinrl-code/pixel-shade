package se.rob.glastangent

import android.content.Context
import java.io.File

/**
 * Word suggestions: 40 000 Swedish words ranked by frequency (bundled, offline) plus the words
 * you pick or type, counted locally in the app's own files. Nothing is sent anywhere.
 */
class Dict private constructor(private val ctx: Context) {
    @Volatile private var sorted: Array<String> = emptyArray()
    @Volatile private var rankOf: IntArray = IntArray(0)
    private val user = HashMap<String, Int>()
    private var dirty = false
    private val userFile = File(ctx.filesDir, "words_user.txt")

    init {
        Thread {
            try {
                val words = ctx.assets.open("words.txt").bufferedReader().readLines().filter { it.isNotBlank() }
                val idx = words.indices.sortedBy { words[it] }
                sorted = Array(idx.size) { words[idx[it]] }
                rankOf = IntArray(idx.size) { idx[it] }
            } catch (_: Exception) { }
            try {
                if (userFile.exists()) userFile.readLines().forEach { l ->
                    val p = l.split('\t'); if (p.size == 2) synchronized(user) { user[p[0]] = p[1].toIntOrNull() ?: 1 }
                }
            } catch (_: Exception) { }
        }.start()
    }

    private fun score(w: String, rank: Int): Int = rank - 8000 * (synchronized(user) { user[w] } ?: 0)

    fun suggest(prefix: String, n: Int = 3): List<String> {
        val p = prefix.lowercase()
        if (p.isEmpty()) return emptyList()
        val s = sorted; val r = rankOf
        val cand = HashMap<String, Int>()
        var lo = 0; var hi = s.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (s[m] < p) lo = m + 1 else hi = m }
        var i = lo; var seen = 0
        while (i < s.size && s[i].startsWith(p) && seen < 5000) { cand[s[i]] = score(s[i], r[i]); i++; seen++ }
        synchronized(user) { user.forEach { (w, c) -> if (w.startsWith(p)) cand[w] = minOf(cand[w] ?: 60000, 60000 - 8000 * c) } }
        // Nothing starts like this: offer close spellings (one letter wrong, missing or extra).
        if (cand.size < n && p.length >= 3) {
            var found = 0
            for (k in s.indices) {
                val w = s[k]
                if (kotlin.math.abs(w.length - p.length) > 1 || w[0] != p[0]) continue
                if (near(p, w)) { cand.putIfAbsent(w, score(w, r[k]) + 20000); if (++found > 40) break }
            }
        }
        return cand.entries.sortedBy { it.value }.take(n).map { it.key }
    }

    fun known(w: String): Boolean {
        val p = w.lowercase(); val s = sorted
        var lo = 0; var hi = s.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (s[m] < p) lo = m + 1 else hi = m }
        return (lo < s.size && s[lo] == p) || synchronized(user) { user.containsKey(p) }
    }

    /** One edit apart (substitution, insertion or deletion). */
    private fun near(a: String, b: String): Boolean {
        if (a == b) return false
        if (a.length == b.length) return a.indices.count { a[it] != b[it] } == 1
        val (s, l) = if (a.length < b.length) a to b else b to a
        var i = 0; var j = 0; var diff = 0
        while (i < s.length && j < l.length) {
            if (s[i] == l[j]) { i++; j++ } else { if (++diff > 1) return false; j++ }
        }
        return true
    }

    fun learn(word: String) {
        val w = word.lowercase()
        if (w.length < 2 || w.length > 30 || !w.all { it.isLetter() || it == '\'' || it == '-' }) return
        synchronized(user) { user[w] = (user[w] ?: 0) + 1 }
        dirty = true
    }

    fun save() {
        if (!dirty) return
        dirty = false
        val snap = synchronized(user) { user.entries.sortedByDescending { it.value }.take(5000).joinToString("\n") { "${it.key}\t${it.value}" } }
        Thread { try { userFile.writeText(snap) } catch (_: Exception) { } }.start()
    }

    fun clearLearned() { synchronized(user) { user.clear() }; userFile.delete() }

    companion object {
        @Volatile private var inst: Dict? = null
        fun get(c: Context): Dict = inst ?: synchronized(this) { inst ?: Dict(c.applicationContext).also { inst = it } }
    }
}
