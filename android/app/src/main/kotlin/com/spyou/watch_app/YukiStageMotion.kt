package com.spyou.watch_app

/** A bounded local command vocabulary, not arbitrary model-generated JavaScript. */
internal object YukiStageMotion {
    private val commands = mapOf(
        "wave" to "wave", "wave karo" to "wave", "हाथ हिलाओ" to "wave", "haath hilao" to "wave",
        "smile" to "smile", "smile karo" to "smile", "मुस्कुराओ" to "smile", "muskurao" to "smile",
        "laugh" to "laugh", "हँसो" to "laugh", "हंसो" to "laugh", "hanso" to "laugh",
        "dance" to "dance", "dance karo" to "dance", "डांस करो" to "dance", "नाचो" to "dance",
        "sleep" to "sleep", "so jao" to "sleep", "सो जाओ" to "sleep",
        "nod" to "nod", "सिर हिलाओ" to "nod", "sir hilao" to "nod",
        "turn left" to "turnLeft", "बाईं तरफ घूमो" to "turnLeft", "left ghoomo" to "turnLeft",
        "turn right" to "turnRight", "दाईं तरफ घूमो" to "turnRight", "right ghoomo" to "turnRight",
        "spin" to "spin", "360 घूमो" to "spin", "पूरा घूमो" to "spin", "spin karo" to "spin",
        "think" to "think", "सोचो" to "think"
    )
    fun parse(text: String): String? {
        val cleaned = text.lowercase(java.util.Locale.ROOT).trim().trimEnd('.', '!', '?', '।')
            .replace(Regex("\\s+"), " ").replace(Regex("^(yuki|यूकी|युकी)[ ,:]+"), "")
        return commands[cleaned]
    }
}
