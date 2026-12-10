// English pet lines adapted from AntiGem via CodePlex, GPL-3.0. See PET-NOTICE.txt.
package com.spyou.watch_app.pet

internal class PetLines(
    private val nickname:String="",
    private val custom:Map<String,List<String>> = emptyMap(),
    private val kind:String="gemmy",
    private val axe:Boolean=true,
    private val packSpecial:String=""
) {
    private fun line(id:String, options:List<String>):String =
        custom[id]?.randomOrNull()?.replace("{name}",nickname) ?: options.random()
    private fun line(id:String, default:String)=line(id,listOf(default))
    private val drawn get()=original[kind].orEmpty()
    fun hello()=line("hello",listOf("Hi! 👋")+drawn["hello"].orEmpty())
    fun ouch()=line("ouch","Ouch! 💫")
    fun eat()=line("eat",listOf("Yum!")+drawn["eat"].orEmpty())
    fun wake()=line("wake","I'm awake! ☀️")
    fun work()=line("work",listOf("Thinking… 🤔")+drawn["work"].orEmpty())
    fun done()=line("done","Done! ✨")
    fun tap()=line("tap",drawn["tap"].orEmpty()+name())
    fun angry()=line("angry","Hey, stop!")
    fun dizzy()=line("dizzy","The room is spinning! 💫")
    fun grab()=line("grab","Woah! 😲")
    fun fling()=line("fling","Wheeee! 🚀")
    fun dance()=line("dance","Let's dance! 🎵")
    fun nap()=line("nap","Nap time 💤")
    fun name()=line("name",if(nickname.isBlank()) "Hello!" else "I’m $nickname!")
    fun special()=line("special",packSpecial.ifBlank {
        drawn[if(kind=="frost" && !axe) "noAxe" else "special"]?.firstOrNull() ?: "Watch this! ✨"
    })
    fun special2()=line("special2",drawn["special2"]?.firstOrNull() ?: "Ta-da!")
    fun bye()=line("bye","Bye! 👋")
    companion object {
        val EMPTY=PetLines()
        private val original: Map<String,Map<String,List<String>>> = mapOf(
            "gemmy" to mapOf("special" to listOf("Shine bright! ✨"), "eat" to listOf("Star cookie! ⭐"), "tap" to listOf("Hehe, that tickles! 😆", "Need a hand? ✨", "Let's build something cool 🚀", "Bugs? Where?! 🐛", "You're doing great! 🌟", "Coffee break? ☕")),
            "kitsu" to mapOf("hello" to listOf("Kon kon! 🦊"), "special" to listOf("Behold my tails! ✨"), "eat" to listOf("Inari! My favourite! 🦊"), "work" to listOf("Foxfire on, thinking… 🔥"), "tap" to listOf("My tails are fluffier than yours ✨", "Want to see a fox trick? 🦊", "Foxfire? Totally safe. Mostly. 🔥", "Ears are for pats! 🥰", "I'm sly, but I'm on your side 😏")),
            "frost" to mapOf("hello" to listOf("Hey. Chilly today, huh? ❄️"), "special" to listOf("Chop chop! 🪓"), "noAxe" to listOf("Snow stomp! ❄️"), "eat" to listOf("Fish! Fresh from the ice 🐟"), "work" to listOf("Chopping through it 🪓"), "tap" to listOf("Brr! Your hands are warm 🧣", "Need firewood? I've got this 🪓", "I'm not cuddly. …Okay, a little 🐻‍❄️", "Snow day! ❄️", "Bear hug? 🤗")),
            "beep" to mapOf("hello" to listOf("Beep boop! Hello, human 🤖"), "special" to listOf("Scanning… all systems great ✅"), "eat" to listOf("Battery charged! 🔋"), "work" to listOf("Processing… ⚙️"), "tap" to listOf("Input received ✅", "Calculating cuteness… 100% 📈", "My circuits tingle ⚡", "01001000 01101001! 👋", "Have you tried turning it off and on? 🔌")),
            "mochi" to mapOf("hello" to listOf("Mrrow? 🐱"), "special" to listOf("Stretchhh… purrr 😽"), "eat" to listOf("Milk! You're the best 🥛"), "work" to listOf("Watching the cursor 👀"), "tap" to listOf("Purr… keep going 😽", "Is that a laser dot?! 🔴", "I knocked your bug off the table 🐛", "Pets first, code later 🐾", "If it fits, I sit 📦")),
            "cinder" to mapOf("hello" to listOf("Rawr! (That means hi) 🐉"), "special" to listOf("Fwoosh! 🔥"), "eat" to listOf("Spicy! I love it 🌶️"), "work" to listOf("Warming up the engines 🔥"), "tap" to listOf("I'm a big scary dragon! …Almost 🐉", "Careful, I'm a little spicy 🌶️", "Guarding your code like treasure 💎", "My wings are still growing 🪽", "Cold hands? I can help 🔥")),
            "mist" to mapOf("hello" to listOf("Boo! …did I scare you? 👻"), "special" to listOf("Now you see me… 👻"), "eat" to listOf("Candy! Sweet 🍬"), "work" to listOf("Haunting the code 👻"), "special2" to listOf("Boo! 👻"), "tap" to listOf("Hehe, you can't catch me 👻", "I float, therefore I am ☁️", "Spooky, but friendly 💜", "Your bugs scare ME 🐛", "Shh… I'm being mysterious 🌙")),
            "lotl" to mapOf("hello" to listOf("Hiii! Blub blub 💗"), "special" to listOf("Bubble time! 🫧"), "eat" to listOf("Shrimp! Blub-licious 🦐"), "work" to listOf("Bubbling up ideas 🫧"), "special2" to listOf("Pop! 💥"), "tap" to listOf("I'm smiling. I'm always smiling 😊", "Blub! 🫧", "I can regrow anything. Even a bad day 💗", "Wiggle wiggle 🌊", "Water you doing? 💧")),
        )
    }
}
