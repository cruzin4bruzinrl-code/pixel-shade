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
        "Ryska" to "ru", "Ukrainska" to "uk", "Kinesiska" to "zh", "Japanska" to "ja", "Somaliska" to "so",
        "Thailändska" to "th", "Indonesiska" to "id", "Portugisiska" to "pt", "Nederländska" to "nl", "Danska" to "da",
        "Norska" to "no", "Grekiska" to "el", "Rumänska" to "ro", "Ungerska" to "hu", "Tjeckiska" to "cs", "Kroatiska" to "hr",
        "Albanska" to "sq", "Hindi" to "hi", "Vietnamesiska" to "vi", "Koreanska" to "ko", "Tagalog" to "tl", "Malajiska" to "ms",
        // every other language the phone can translate offline
        "Afrikaans" to "af", "Bengali" to "bn", "Bulgariska" to "bg", "Esperanto" to "eo", "Estniska" to "et",
        "Galiciska" to "gl", "Georgiska" to "ka", "Gujarati" to "gu", "Haitiska" to "ht", "Hebreiska" to "he",
        "Iriska" to "ga", "Isländska" to "is", "Kannada" to "kn", "Katalanska" to "ca", "Lettiska" to "lv",
        "Litauiska" to "lt", "Makedonska" to "mk", "Maltesiska" to "mt", "Marathi" to "mr", "Slovakiska" to "sk",
        "Slovenska" to "sl", "Swahili" to "sw", "Tamil" to "ta", "Telugu" to "te", "Urdu" to "ur",
        "Vitryska" to "be", "Walesiska" to "cy")

    /** Which language the text is in, as a Swedish name ("Thailändska"), or null if unclear or Swedish. */
    fun detect(text: String, done: (String?) -> Unit) {
        LanguageIdentification.getClient().identifyLanguage(text.take(3000)).addOnCompleteListener { t ->
            val tag = t.result?.takeIf { t.isSuccessful && it != "und" && it != "sv" }
            done(tag?.let { tg -> codes.entries.firstOrNull { it.value == tg || it.value == tg.substringBefore('-') }?.key })
        }
    }

    fun supported(lang: String) = codes[lang]?.let { TranslateLanguage.fromLanguageTag(it) } != null

    private var fastKey = ""
    private var fastTr: com.google.mlkit.nl.translate.Translator? = null
    private var fastState = 0          // 0 idle, 1 downloading, 2 ready, 3 failed
    private var fastWaiting: (() -> Unit)? = null

    /**
     * Instant translation while you type. You write Swedish (the keyboard's language) unless the
     * text is long enough to clearly be something else. One cached on-device translator; while its
     * language pack downloads you get a note instead, and the newest text is translated as soon as it is ready.
     */
    fun fast(text: String, lang: String, done: (String?, String?) -> Unit) {
        val target = codes[lang]?.let { TranslateLanguage.fromLanguageTag(it) } ?: return done(null, "Språket stöds inte")
        fun go(src: String) {
            if (src == target) { done(text, null); return }
            val key = "$src>$target"
            if (key != fastKey || fastState == 3) {
                fastTr?.close(); fastKey = key; fastState = 1
                val tr = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(target).build())
                fastTr = tr
                tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
                    .addOnSuccessListener { if (fastTr === tr) { fastState = 2; fastWaiting?.invoke(); fastWaiting = null } }
                    .addOnFailureListener { if (fastTr === tr) { fastState = 3; fastWaiting = null; done(null, "Kunde inte hämta språkpaketet – kolla internet") } }
            }
            val tr = fastTr ?: return done(null, null)
            when (fastState) {
                2 -> tr.translate(text).addOnSuccessListener { done(it, null) }.addOnFailureListener { done(null, "Kunde inte översätta") }
                1 -> { fastWaiting = { tr.translate(text).addOnSuccessListener { done(it, null) } }; done(null, "Hämtar språkpaket (bara första gången)…") }
                else -> done(null, "Kunde inte hämta språkpaketet – kolla internet")
            }
        }
        val sv = TranslateLanguage.SWEDISH
        if (text.length < 20) { go(if (target == sv) TranslateLanguage.ENGLISH else sv); return }
        LanguageIdentification.getClient().identifyPossibleLanguages(text).addOnCompleteListener { t ->
            val best = t.result?.firstOrNull()?.takeIf { t.isSuccessful && it.languageTag != "und" && it.confidence >= 0.7f }
            val code = best?.languageTag?.let { TranslateLanguage.fromLanguageTag(it) }
            go(code ?: if (target == sv) TranslateLanguage.ENGLISH else sv)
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
        if (texts.isEmpty()) return done(emptyList(), null)
        // the page's main language first; short or unclear bits (buttons, names) just follow it
        ident.identifyLanguage(texts.joinToString(" ").take(2000)).addOnCompleteListener { pt ->
            val page = pt.result?.takeIf { pt.isSuccessful && it != "und" }?.let { TranslateLanguage.fromLanguageTag(it) } ?: TranslateLanguage.ENGLISH
            var left = texts.size
            texts.forEachIndexed { i, t ->
                if (t.length < 24) {
                    src[i] = page
                    if (--left == 0) translateGroups(texts, src.map { it!! }, target, out, progress, done)
                    return@forEachIndexed
                }
                ident.identifyPossibleLanguages(t).addOnCompleteListener { task ->
                    val best = task.result?.firstOrNull()?.takeIf { task.isSuccessful && it.languageTag != "und" && it.confidence >= 0.6f }
                    src[i] = best?.languageTag?.let { TranslateLanguage.fromLanguageTag(it) } ?: page
                    if (--left == 0) translateGroups(texts, src.map { it!! }, target, out, progress, done)
                }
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
