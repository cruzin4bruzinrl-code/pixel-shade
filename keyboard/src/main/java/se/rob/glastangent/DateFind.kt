package se.rob.glastangent

import java.util.Calendar

/** Finds a Swedish date/time in text ("fredag kl 18", "imorgon 15.30", "12/12 19:00", "3 januari") for the calendar chip. */
object DateFind {
    class Hit(val start: Calendar, val label: String, val hasTime: Boolean)

    private val days = listOf("måndag", "tisdag", "onsdag", "torsdag", "fredag", "lördag", "söndag")
    private val months = listOf("januari", "februari", "mars", "april", "maj", "juni", "juli", "augusti", "september", "oktober", "november", "december")
    private val shortDays = listOf("mån", "tis", "ons", "tors", "fre", "lör", "sön")

    fun find(text: String): Hit? {
        val s = text.lowercase()
        val now = Calendar.getInstance()
        val c = Calendar.getInstance()
        var dayFound = false
        when {
            Regex("\\bi övermorgon\\b").containsMatchIn(s) -> { c.add(Calendar.DAY_OF_YEAR, 2); dayFound = true }
            Regex("\\bimorgon\\b|\\bi morgon\\b").containsMatchIn(s) -> { c.add(Calendar.DAY_OF_YEAR, 1); dayFound = true }
            Regex("\\bidag\\b|\\bi dag\\b|\\bikväll\\b|\\bi kväll\\b").containsMatchIn(s) -> dayFound = true
        }
        if (!dayFound) days.forEachIndexed { i, d ->
            if (!dayFound && Regex("\\b(på )?${d}(en)?\\b").containsMatchIn(s)) {
                val target = (i + 1) % 7 + 1   // Calendar: SUNDAY=1, MONDAY=2 …
                var add = (target - c.get(Calendar.DAY_OF_WEEK) + 7) % 7
                if (add == 0) add = 7
                c.add(Calendar.DAY_OF_YEAR, add); dayFound = true
            }
        }
        if (!dayFound) Regex("\\b(\\d{1,2})[/.](\\d{1,2})\\b(?![:.]\\d)").find(s)?.let { m ->
            val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt()
            if (d in 1..31 && mo in 1..12) { c.set(Calendar.MONTH, mo - 1); c.set(Calendar.DAY_OF_MONTH, d); dayFound = true }
        }
        if (!dayFound) months.forEachIndexed { i, mo ->
            if (!dayFound) Regex("\\b(\\d{1,2}):?e? ${mo}\\b").find(s)?.let { m ->
                c.set(Calendar.MONTH, i); c.set(Calendar.DAY_OF_MONTH, m.groupValues[1].toInt()); dayFound = true
            }
        }
        if (dayFound && c.before(now) && c.get(Calendar.DAY_OF_YEAR) != now.get(Calendar.DAY_OF_YEAR)) c.add(Calendar.YEAR, 1)
        // time: "kl 18", "kl. 18.30", "18:00"
        var hasTime = false
        val tm = Regex("\\bkl\\.? ?(\\d{1,2})(?:[:.](\\d{2}))?\\b").find(s) ?: Regex("\\b(\\d{1,2})[:.](\\d{2})\\b").find(s)
        if (tm != null) {
            val h = tm.groupValues[1].toInt(); val mi = tm.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
            if (h in 0..23 && mi in 0..59) { c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, mi); hasTime = true }
        }
        if (!dayFound && !hasTime) return null
        if (!hasTime) { c.set(Calendar.HOUR_OF_DAY, 9); c.set(Calendar.MINUTE, 0) }
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (!dayFound && c.before(now)) c.add(Calendar.DAY_OF_YEAR, 1)
        val label = shortDays[(c.get(Calendar.DAY_OF_WEEK) + 5) % 7] + " " + c.get(Calendar.DAY_OF_MONTH) + "/" + (c.get(Calendar.MONTH) + 1) +
            (if (hasTime) String.format(" %02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)) else "")
        return Hit(c, label, hasTime)
    }
}
