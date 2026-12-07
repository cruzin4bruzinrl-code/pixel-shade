package se.rob.glastangent

object Emoji {
    class Section(val name: String, val icon: String, val list: List<String>)

    @Volatile private var full: List<Section>? = null
    private val meta = listOf("smileys" to ("Smileys" to Ic.MOOD), "people" to ("Människor" to Ic.PEOPLE),
        "animals" to ("Djur & natur" to Ic.PETS), "food" to ("Mat & dryck" to Ic.FOOD), "travel" to ("Resor & platser" to Ic.TRAVEL),
        "activities" to ("Aktiviteter" to Ic.SPORTS), "objects" to ("Saker" to Ic.OBJECTS), "symbols" to ("Symboler" to Ic.SYMBOLS),
        "flags" to ("Flaggor" to Ic.FLAGS))

    /** Every emoji (Unicode 16), grouped like Gboard. */
    fun sections(ctx: android.content.Context): List<Section> {
        full?.let { return it }
        val map = HashMap<String, List<String>>()
        try {
            ctx.assets.open("emoji.txt").bufferedReader(Charsets.UTF_8).forEachLine { l ->
                val p = l.split('\t'); if (p.size == 2) map[p[0]] = p[1].split(' ').filter { it.isNotEmpty() }
            }
        } catch (_: Exception) { }
        val out = meta.map { (k, v) -> Section(v.first, v.second, map[k] ?: cats.getOrNull(meta.indexOfFirst { it.first == k })?.list ?: emptyList()) }
        full = out
        return out
    }

    /** Icon (Material Symbols code point) + emoji, at most 32 each (8 × 4 grid). */
    class Cat(val icon: String, val list: List<String>)

    private fun l(s: String) = s.split(' ').filter { it.isNotBlank() }

    val cats = listOf(
        Cat(Ic.MOOD, l("😀 😃 😄 😁 😆 😅 😂 🤣 🥲 😊 😇 🙂 😉 😌 😍 🥰 😘 😋 😜 🤪 😎 🤩 🥳 😏 😒 😔 😢 😭 😤 😡 🤯 😱")),
        Cat(Ic.PEOPLE, l("👍 👎 👌 ✌️ 🤞 🤟 🤘 🤙 👋 👏 🙌 🙏 💪 🤝 👊 ✊ 🫶 👀 🧠 👶 🧑 👨 👩 🧔 👴 👵 🙋 🤷 🤦 🙆 💁 🏃")),
        Cat(Ic.FAVORITE, l("❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💯 ✨ ⭐ 🌟 💫 🔥 💥 🎉 🎊 🎁 🏆 🥇 ✅ ❌")),
        Cat(Ic.PETS, l("🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🐦 🦆 🦅 🦉 🐴 🦄 🐝 🦋 🐢 🐍 🐙 🐬 🐳 🌲 🌸")),
        Cat(Ic.FOOD, l("🍎 🍌 🍉 🍇 🍓 🍒 🥑 🥦 🌽 🥕 🍞 🧀 🥚 🥓 🍔 🍟 🍕 🌭 🌮 🍝 🍣 🍜 🍰 🎂 🍪 🍫 🍿 ☕ 🍺 🍷 🥤 🧃")),
        Cat(Ic.SPORTS, l("⚽ 🏀 🏈 ⚾ 🎾 🏐 🏒 🏓 🏸 🥊 🥋 ⛳ 🎣 🏋️ 🚴 🏊 ⛷️ 🏂 🎮 🕹️ 🎲 🎯 🎳 🎸 🎧 🎬 🎨 🚗 🏎️ ✈️ 🚀 🏁")),
        Cat(Ic.OBJECTS, l("📱 💻 ⌚ 📷 🔋 💡 🔦 💰 💳 🔑 🔒 🛠️ 🔧 🔨 ⚙️ 🧲 💊 🩹 🛒 🎒 📦 ✏️ 📌 📎 📅 ⏰ 🏠 🌙 ☀️ ⛅ ❄️ 🌈")),
    )
}

object Ic {
    const val LIGHTBULB = "\uE90F"
    const val BACK = "\uE5C4"
    const val BACKSPACE = ""
    const val RETURN = ""
    const val SHIFT = ""
    const val SHIFT_LOCK = ""
    const val SETTINGS = ""
    const val MOOD = ""
    const val PASTE = ""
    const val SEARCH = ""
    const val SEND = ""
    const val GO = ""
    const val DONE = ""
    const val PALETTE = ""
    const val HIDE = ""
    const val RECENT = ""
    const val PETS = ""
    const val FOOD = ""
    const val SPORTS = ""
    const val OBJECTS = ""
    const val FAVORITE = ""
    const val PEOPLE = ""
    const val CLOSE = ""
    const val VOLUME = "\uE050"
    const val VOLUME_OFF = "\uE04F"
    const val EQ = "\uE1B8"
    const val CHECK = "\uE668"
    const val CHEV_L = "\uE5CB"
    const val CHEV_R = "\uE5CC"
    const val EXPAND = "\uF1CE"
    const val HAND = "\uE769"
    const val GRIP = "\uE945"
    const val PIN = "\uF10D"
    const val DELETE = "\uE92E"
    const val ADD = "\uE145"
    const val REMOVE = "\uE15B"
    const val KEYBOARD = "\uE312"
    const val TRAVEL = "\uEA1F"
    const val SYMBOLS = "\uEA1E"
    const val FLAGS = "\uF0C6"
    const val EVENT = "\uE878"
    const val GLOBE = "\uEA07"
}
