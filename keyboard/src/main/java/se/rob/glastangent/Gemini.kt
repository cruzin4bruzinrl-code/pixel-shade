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
    class Action(val id: String, val label: String, val prompt: String, val insert: Boolean = false)

    val actions = listOf(
        Action("better", "Förbättra", "Förbättra texten: tydligare, bättre flyt och korrekt grammatik. Behåll språk, ton och betydelse."),
        Action("spell", "Rätta stavning", "Rätta bara stavning, grammatik och skiljetecken. Ändra inget annat."),
        Action("short", "Kortare", "Gör texten kortare och mer koncis utan att tappa det viktiga. Behåll språket."),
        Action("formal", "Mer formell", "Skriv om texten i en mer formell och professionell ton. Behåll språket."),
        Action("warm", "Vänligare", "Skriv om texten så att den låter varmare och vänligare. Behåll språket."),
        Action("emoji", "Lägg till emojis", "Lägg till några passande emojis i texten utan att ändra orden."),
        Action("en", "Till engelska", "Översätt texten till naturlig engelska."),
        Action("sv", "Till svenska", "Översätt texten till naturlig svenska."),
        Action("reply", "Föreslå svar", "Texten är ett meddelande jag har fått. Skriv ett kort, naturligt svar på samma språk som meddelandet.", insert = true),
        Action("sum", "Sammanfatta", "Sammanfatta texten kort, i punktform, på samma språk som texten.", insert = true),
    )

    private const val SYSTEM = "Du är en skrivassistent inbyggd i ett tangentbord. Svara ENBART med den färdiga texten – " +
        "inga förklaringar, rubriker, alternativ eller citattecken runt texten."

    private val main = Handler(Looper.getMainLooper())

    fun run(ctx: Context, a: Action, text: String, done: (result: String?, error: String?) -> Unit) {
        val key = Prefs.geminiKey(ctx)
        if (key.isEmpty()) { done(null, "nokey"); return }
        val models = listOf(Prefs.geminiModel(ctx), "gemini-3.5-flash-lite", "gemini-2.5-flash-lite").distinct()
        Thread {
            var err = "Något gick fel"
            for (m in models) {
                try {
                    val res = call(key, m, a.prompt + "\n\nTEXT:\n" + text)
                    main.post { done(res.trim().removeSurrounding("\"").trim(), null) }
                    return@Thread
                } catch (e: HttpError) {
                    err = when (e.code) {
                        400, 401, 403 -> "Nyckeln fungerar inte. Kontrollera den i Glastangents inställningar."
                        429 -> "För många förfrågningar just nu. Vänta en stund och försök igen."
                        404 -> { continue }
                        else -> "Gemini svarade med fel ${e.code}."
                    }
                    break
                } catch (_: java.io.IOException) {
                    err = "Ingen internetanslutning."; break
                } catch (_: Exception) {
                    err = "Kunde inte läsa svaret från Gemini."; break
                }
            }
            main.post { done(null, err) }
        }.start()
    }

    private class HttpError(val code: Int) : Exception()

    private fun call(key: String, model: String, prompt: String): String {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15000; c.readTimeout = 45000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.setRequestProperty("x-goog-api-key", key)
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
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
