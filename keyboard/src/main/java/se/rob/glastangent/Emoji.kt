package se.rob.glastangent

object Emoji {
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
}
