package se.rob.glastangent

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini API (generateContent). Only called when you press an action in the Gemini panel; the key
 * is your own and stays in the app's private storage.
 */
object Gemini {
    class Action(val id: String, val label: String, val prompt: String, val insert: Boolean = false, val lang: String? = null)

    val actions = listOf(
        Action("proof", "Korrekturläs", "Rätta stavning, grammatik och skiljetecken. Ändra inget annat."),
        Action("better", "Förbättra", "Förbättra texten: tydligare, bättre flyt och korrekt grammatik. Behåll språk, ton och betydelse."),
        Action("short", "Kortare", "Gör texten kortare och mer koncis utan att tappa det viktiga. Behåll språket."),
        Action("long", "Längre", "Utveckla texten lite med mer detaljer, behåll ton och språk."),
        Action("pro", "Professionell", "Skriv om texten i en professionell ton. Behåll språket."),
        Action("casual", "Avslappnad", "Skriv om texten i en avslappnad, vardaglig ton. Behåll språket."),
        Action("polite", "Artig", "Skriv om texten så att den blir artig och vänlig. Behåll språket."),
        Action("social", "Sociala medier", "Skriv om texten som ett engagerande inlägg för sociala medier med några passande hashtags. Behåll språket."),
        Action("emoji", "Emojis", "Lägg till passande emojis i texten utan att ändra orden."),
        Action("sum", "Sammanfatta", "Sammanfatta texten kort på samma språk som texten.", insert = true),
        Action("bullets", "Punktlista", "Gör om texten till en tydlig punktlista på samma språk."),
        Action("reply", "Föreslå svar", "Texten är ett meddelande jag har fått. Skriv ett kort, naturligt svar på samma språk som meddelandet.", insert = true),
    )
    val summary = Action("ssum", "Sammanfattning", "Texten kommer från en skärmdump av en mobilskärm. Sammanfatta det viktigaste i högst tre korta punkter på svenska. Ignorera menyer och knappar.", insert = true)
    fun lengthAction(level: Int) = Action("len$level", listOf("Mycket kort", "Kortare", "", "Längre", "Mycket längre")[level + 2],
        when (level) {
            -2 -> "Korta ner texten kraftigt till det absolut viktigaste, högst en mening."
            -1 -> "Gör texten kortare och mer koncis."
            1 -> "Gör texten längre och lite mer utvecklad."
            else -> "Gör texten betydligt längre och mer detaljerad."
        } + " Behåll språk och ton.")

    /** Three reply suggestions (short, kind, fun) for the chat that is visible on the screen. */
    fun replies(ctx: Context, chat: String, done: (List<String>?, String?) -> Unit) {
        val key = Prefs.geminiKey(ctx)
        if (key.isEmpty()) { done(null, "nokey"); return }
        Thread {
            val prompt = "Här är texten som syns på en mobilskärm i en chatt (läst med OCR, kan vara rörig). Lista ut vad det senaste " +
                "meddelandet från den andra personen är och föreslå tre svar på samma språk som chatten: ett kort, ett vänligt och ett roligt. " +
                "Svara ENBART med en JSON-lista med tre strängar.\n\n" + chat.take(6000)
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            val r = withModels(ctx, key) { m -> call(key, m, parts, json = true, system = null) }
            val list = try { r.first?.let { val a = JSONArray(it.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
                List(a.length()) { i -> a.getString(i) }.filter { it.isNotBlank() }.take(3) } } catch (_: Exception) { null }
            main.post { if (!list.isNullOrEmpty()) done(list, null) else done(null, r.second ?: "Kunde inte läsa svaret från Gemini.") }
        }.start()
    }

    val compose = Action("compose", "Komponera", "Skriv en färdig text enligt beskrivningen nedan, på samma språk som beskrivningen om inget annat anges.", insert = true)

    /** The most used first, then every other language in alphabetical order. */
    val common = listOf("Svenska", "Engelska", "Spanska", "Tyska", "Franska", "Arabiska", "Finska", "Norska", "Danska",
        "Polska", "Turkiska", "Persiska", "Ryska", "Ukrainska", "Italienska", "Portugisiska", "Thailändska", "Indonesiska",
        "Kinesiska", "Japanska", "Koreanska", "Hindi", "Vietnamesiska", "Somaliska")
    val languages = common + Local.codes.keys.filter { it !in common }.sorted()

    fun translateAction(lang: String) = Action("tr", "Till " + lang.lowercase(), "Översätt texten till naturlig ${lang.lowercase()}.", lang = lang)

    class Block(val ymin: Float, val xmin: Float, val ymax: Float, val xmax: Float, val text: String)

    /** Screenshot → translated text blocks with positions (0..1 of the image). */
    fun translateScreen(ctx: Context, shot: android.graphics.Bitmap, lang: String, done: (List<Block>?, String?) -> Unit) {
        val key = Prefs.geminiKey(ctx)
        if (key.isEmpty()) { done(null, "nokey"); return }
        Thread {
            val scale = minOf(1f, 1400f / maxOf(shot.width, shot.height))
            val small = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(shot, (shot.width * scale).toInt(), (shot.height * scale).toInt(), true) else shot
            val bos = java.io.ByteArrayOutputStream()
            small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, bos)
            val b64 = android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP)
            val l = lang.lowercase()
            val prompt = "Det här är en skärmdump från en mobil. Hitta all läsbar text (rubriker, stycken, knappar, menyer, etiketter) " +
                "och översätt den till naturlig $l. Rader som hör ihop slår du ihop till ett block. Hoppa över text som redan är på $l, " +
                "klockslag, siffror och statusfältet. Svara ENBART med JSON: en lista av objekt " +
                "{\"box_2d\":[ymin,xmin,ymax,xmax],\"text\":\"översättningen\"} där koordinaterna är normaliserade 0–1000."
            val parts = JSONArray()
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
                .put(JSONObject().put("text", prompt))
            val r = withModels(ctx, key) { m -> call(key, m, parts, json = true, system = null) }
            val res = r.first
            if (res == null) { main.post { done(null, r.second) }; return@Thread }
            try {
                val clean = res.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val arr = JSONArray(clean)
                val out = ArrayList<Block>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val b = o.getJSONArray("box_2d")
                    val t = o.optString("text").trim()
                    if (t.isEmpty() || b.length() < 4) continue
                    out += Block(b.getDouble(0).toFloat() / 1000f, b.getDouble(1).toFloat() / 1000f, b.getDouble(2).toFloat() / 1000f, b.getDouble(3).toFloat() / 1000f, t)
                }
                main.post { done(out, null) }
            } catch (_: Exception) { main.post { done(null, "Kunde inte läsa svaret från Gemini.") } }
        }.start()
    }

    /** Translates a list of texts in one request; returns the same number of strings. */
    fun translateList(ctx: Context, texts: List<String>, lang: String, done: (List<String>?, String?) -> Unit) {
        val key = Prefs.geminiKey(ctx)
        if (key.isEmpty()) { done(null, "nokey"); return }
        Thread {
            val arr = JSONArray(); texts.forEach { arr.put(it) }
            val prompt = "Översätt varje sträng i JSON-listan till naturlig ${lang.lowercase()}. Text som redan är på ${lang.lowercase()} " +
                "lämnar du oförändrad. Svara ENBART med en JSON-lista med exakt ${texts.size} strängar i samma ordning.\n\n" + arr.toString()
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            val r = withModels(ctx, key) { m -> call(key, m, parts, json = true, system = null) }
            val res = r.first
            val list = try {
                res?.let { val a = JSONArray(it.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim())
                    List(texts.size) { i -> a.optString(i, texts[i]).ifBlank { texts[i] } } }
            } catch (_: Exception) { null }
            main.post { if (list != null) done(list, null) else done(null, r.second ?: "Kunde inte läsa svaret från Gemini.") }
        }.start()
    }

    private const val SYSTEM = "Du är en skrivassistent inbyggd i ett tangentbord. Svara ENBART med den färdiga texten – " +
        "inga förklaringar, rubriker, alternativ eller citattecken runt texten."

    private val main = Handler(Looper.getMainLooper())

    fun run(ctx: Context, a: Action, text: String, done: (result: String?, error: String?) -> Unit) {
        val key = Prefs.geminiKey(ctx)
        if (key.isEmpty()) { done(null, "nokey"); return }
        Thread {
            val parts = JSONArray().put(JSONObject().put("text", a.prompt + "\n\nTEXT:\n" + text))
            val r = withModels(ctx, key) { m -> call(key, m, parts, json = false, system = SYSTEM) }
            main.post { done(r.first?.trim()?.removeSurrounding("\"")?.trim(), r.second) }
        }.start()
    }

    /** Tries the chosen model, then fallbacks if it does not exist. Returns result or Swedish error. */
    private fun withModels(ctx: Context, key: String, f: (String) -> String): Pair<String?, String?> {
        val models = listOf(Prefs.geminiModel(ctx), "gemini-flash-latest", "gemini-3.5-flash-lite", "gemini-2.5-flash").distinct()
        var err = "Något gick fel"
        for (m in models) {
            try { return f(m) to null }
            catch (e: HttpError) {
                err = when (e.code) {
                    400, 401, 403 -> "Nyckeln fungerar inte. Kontrollera den i Glastangents inställningar."
                    429 -> "För många förfrågningar just nu. Vänta en stund och försök igen."
                    404 -> continue
                    else -> "Gemini svarade med fel ${e.code}."
                }
                return null to err
            } catch (_: java.io.IOException) { return null to "Ingen internetanslutning." }
            catch (_: Exception) { return null to "Kunde inte läsa svaret från Gemini." }
        }
        return null to err
    }

    private class HttpError(val code: Int) : Exception()

    private fun call(key: String, model: String, parts: JSONArray, json: Boolean, system: String?): String {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15000; c.readTimeout = 90000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.setRequestProperty("x-goog-api-key", key)
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        if (system != null) body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        if (json) body.put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        if (code !in 200..299) { try { c.errorStream?.close() } catch (_: Exception) { }; throw HttpError(code) }
        val json = JSONObject(c.inputStream.bufferedReader().readText())
        val parts = json.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (!p.optBoolean("thought", false)) sb.append(p.optString("text"))
        }
        if (sb.isBlank()) throw IllegalStateException("empty")
        return sb.toString()
    }
}
