package se.rob.glastangent

enum class T { CHAR, SHIFT, DEL, SYM, SYM2, ABC, SPACE, ENTER, EMOJI }

class Key(
    val label: String, val t: T = T.CHAR, val w: Float = 1f,
    val text: String = label, val alts: List<String> = emptyList(), val hint: String = "",
)

class Layout(val rows: List<List<Key>>, val units: Float)

object Layouts {
    private val accents = mapOf(
        "a" to "à á â ã æ ā", "e" to "é è ê ë ē", "i" to "í ì î ï", "o" to "ó ò ô õ ø œ",
        "u" to "ú ù û ü", "y" to "ý ÿ", "c" to "ç ć č", "n" to "ñ ń", "s" to "ß ś š", "z" to "ž ź ż",
        "ö" to "ø œ", "ä" to "æ", "l" to "ł", "d" to "ð", "t" to "þ", "r" to "ř", "g" to "ğ",
    )
    private const val TOP = "qwertyuiopå"
    private val digits = "1234567890"
    val punct = listOf("?", "!", ",", "'", "\"", ":", ";", "-", "/", "@", "(", ")", "…")

    private fun ch(c: Char, hint: String = ""): Key {
        val s = c.toString()
        val alts = (if (hint.isNotEmpty()) listOf(hint) else emptyList()) + (accents[s]?.split(' ') ?: emptyList())
        return Key(s, alts = alts, hint = hint)
    }

    private fun bottom(abc: Boolean, email: Boolean, url: Boolean, enter: String): List<Key> = listOf(
        if (abc) Key("ABC", T.ABC, 1.5f) else Key("?123", T.SYM, 1.5f),
        when { email -> Key("@"); url -> Key("/"); else -> Key(",", alts = listOf(";", ":", "'", "\"")) },
        Key("", T.EMOJI),
        Key("Svenska", T.SPACE, if (abc) 4f else 5f),
        Key(".", alts = if (url) listOf(".com", ".se", ".nu", ".org") else punct),
        Key(enter, T.ENTER, 1.5f),
    )

    fun letters(numberRow: Boolean, email: Boolean, url: Boolean, enter: String): Layout {
        val rows = ArrayList<List<Key>>()
        if (numberRow) rows += digits.map { Key(it.toString(), w = 1.1f) }
        rows += TOP.mapIndexed { i, c -> ch(c, if (!numberRow && i < 10) digits[i].toString() else "") }
        rows += "asdfghjklöä".map { ch(it) }
        rows += listOf(Key("", T.SHIFT, 2f)) + "zxcvbnm".map { ch(it) } + Key("", T.DEL, 2f)
        rows += bottom(false, email, url, enter)
        return Layout(rows, 11f)
    }

    fun symbols(enter: String): Layout = Layout(listOf(
        digits.map { Key(it.toString(), alts = altsDigit(it)) },
        listOf("@", "#", "kr", "_", "&", "-", "+", "(", ")", "/").map { Key(it, alts = altsSym(it)) },
        listOf(Key("=\\<", T.SYM2, 1.5f)) + listOf("*", "\"", "'", ":", ";", "!", "?").map { Key(it, alts = altsSym(it)) } + Key("", T.DEL, 1.5f),
        bottom(true, false, false, enter),
    ), 10f)

    fun symbols2(enter: String): Layout = Layout(listOf(
        listOf("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆").map { Key(it) },
        listOf("£", "€", "$", "¢", "^", "°", "=", "{", "}", "\\").map { Key(it) },
        listOf(Key("?123", T.SYM, 1.5f)) + listOf("%", "©", "®", "™", "✓", "[", "]").map { Key(it) } + Key("", T.DEL, 1.5f),
        bottom(true, false, false, enter),
    ), 10f)

    fun numpad(phone: Boolean, enter: String): Layout = Layout(listOf(
        listOf(Key("1"), Key("2"), Key("3"), Key(if (phone) "+" else "-")),
        listOf(Key("4"), Key("5"), Key("6"), Key(if (phone) " " else ",", if (phone) T.SPACE else T.CHAR)),
        listOf(Key("7"), Key("8"), Key("9"), Key("", T.DEL)),
        listOf(Key(if (phone) "*" else "."), Key("0"), Key(if (phone) "#" else ","), Key(enter, T.ENTER)),
    ), 4f)

    private fun altsDigit(c: Char) = when (c) {
        '1' -> listOf("¹", "½", "⅓", "¼"); '2' -> listOf("²", "⅔"); '3' -> listOf("³", "¾"); '0' -> listOf("ⁿ", "∅"); else -> emptyList()
    }
    private fun altsSym(s: String) = when (s) {
        "kr" -> listOf("€", "$", "£", "¥", "¢"); "-" -> listOf("–", "—", "·"); "+" -> listOf("±")
        "(" -> listOf("<", "{", "["); ")" -> listOf(">", "}", "]"); "\"" -> listOf("„", "“", "”", "«", "»")
        "'" -> listOf("‚", "‘", "’", "‹", "›"); "!" -> listOf("¡"); "?" -> listOf("¿"); "*" -> listOf("†", "★", "‡")
        "&" -> listOf("§"); "_" -> listOf("|"); else -> emptyList()
    }
}
