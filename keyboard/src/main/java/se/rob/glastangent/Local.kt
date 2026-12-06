package se.rob.glastangent

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * On-device text reading and translation (Google ML Kit): works without any key. Language packs
 * (~30 MB each) download once, the first time a language is used.
 */
object Local {
    class Found(val box: Rect, val text: String)

    val codes = mapOf("Svenska" to "sv", "Engelska" to "en", "Spanska" to "es", "Tyska" to "de", "Franska" to "fr",
        "Italienska" to "it", "Polska" to "pl", "Finska" to "fi", "Arabiska" to "ar", "Persiska" to "fa", "Turkiska" to "tr",
        "Ryska" to "ru", "Ukrainska" to "uk", "Kinesiska" to "zh", "Japanska" to "ja", "Somaliska" to "so")

    fun supported(lang: String) = codes[lang]?.let { TranslateLanguage.fromLanguageTag(it) } != null

    private var fastKey = ""
    private var fastTr: com.google.mlkit.nl.translate.Translator? = null
    private var fastReady = false
    private var srcCache: String? = null

    /**
     * Instant translation while you type: one cached on-device translator, source language detected
     * once and remembered. Calls back with null if the language pack is still downloading.
     */
    fun fast(text: String, lang: String, done: (String?) -> Unit) {
        val target = codes[lang]?.let { TranslateLanguage.fromLanguageTag(it) } ?: return done(null)
        fun go(src: String) {
            if (src == target) { done(text); return }
            val key = "$src>$target"
            if (key != fastKey) {
                fastTr?.close(); fastReady = false; fastKey = key
                fastTr = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(target).build())
                fastTr!!.downloadModelIfNeeded(DownloadConditions.Builder().build()).addOnSuccessListener { fastReady = true }
            }
            val tr = fastTr ?: return done(null)
            if (!fastReady) { tr.downloadModelIfNeeded().addOnSuccessListener { fastReady = true; tr.translate(text).addOnSuccessListener { done(it) } }; return }
            tr.translate(text).addOnSuccessListener { done(it) }.addOnFailureListener { done(null) }
        }
        val s0 = srcCache
        if (s0 != null && text.length < 25) go(s0)
        else LanguageIdentification.getClient().identifyLanguage(text).addOnCompleteListener { t ->
            val code = t.result?.takeIf { t.isSuccessful && it != "und" }?.let { TranslateLanguage.fromLanguageTag(it) }
            val src = code ?: s0 ?: TranslateLanguage.SWEDISH
            srcCache = src
            go(src)
        }
    }

    /** OCR: text blocks with their position on the bitmap. */
    fun read(bmp: Bitmap, minTop: Int, done: (List<Found>?) -> Unit) {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { res ->
                done(res.textBlocks.mapNotNull { b ->
                    val r = b.boundingBox ?: return@mapNotNull null
                    if (r.bottom < minTop) return@mapNotNull null
                    val t = b.lines.joinToString(" ") { it.text }.trim()
                    if (t.length < 2 || t.none { it.isLetter() }) null else Found(r, t)
                })
            }
            .addOnFailureListener { done(null) }
    }

    /** Translates each text to [lang]; texts already in that language come back unchanged. */
    fun translate(texts: List<String>, lang: String, progress: (String) -> Unit, done: (List<String>?, String?) -> Unit) {
        val target = codes[lang]?.let { TranslateLanguage.fromLanguageTag(it) } ?: return done(null, "Språket stöds inte offline – lägg in en Gemini-nyckel.")
        val ident = LanguageIdentification.getClient()
        val out = arrayOfNulls<String>(texts.size)
        val src = arrayOfNulls<String>(texts.size)
        var left = texts.size
        if (left == 0) return done(emptyList(), null)
        texts.forEachIndexed { i, t ->
            ident.identifyLanguage(t).addOnCompleteListener { task ->
                val code = task.result?.takeIf { task.isSuccessful && it != "und" }
                src[i] = code?.let { TranslateLanguage.fromLanguageTag(it) } ?: TranslateLanguage.ENGLISH
                if (--left == 0) translateGroups(texts, src.map { it!! }, target, out, progress, done)
            }
        }
    }

    private fun translateGroups(texts: List<String>, src: List<String>, target: String, out: Array<String?>,
                                progress: (String) -> Unit, done: (List<String>?, String?) -> Unit) {
        val groups = texts.indices.groupBy { src[it] }
        var pending = groups.size
        var failed = false
        fun finish() { if (--pending == 0) { if (failed && out.all { it == null }) done(null, "Kunde inte översätta (behöver internet första gången för språkpaketet).")
            else done(texts.indices.map { out[it] ?: texts[it] }, null) } }
        for ((lang, idx) in groups) {
            if (lang == target) { idx.forEach { out[it] = texts[it] }; finish(); continue }
            val tr = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(lang).setTargetLanguage(target).build())
            progress("Hämtar språkpaket (bara första gången)…")
            tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    progress("Översätter…")
                    var n = idx.size
                    idx.forEach { i ->
                        tr.translate(texts[i]).addOnCompleteListener { t ->
                            if (t.isSuccessful) out[i] = t.result
                            if (--n == 0) { tr.close(); finish() }
                        }
                    }
                }
                .addOnFailureListener { failed = true; tr.close(); finish() }
        }
    }
}
