package com.spyou.watch_app

/** Roman display for native Hindi results; the original transcript reaches the brain. */
internal object YukiRomanInput {
    private val common=mapOf("मुझे" to "mujhe","मूवी" to "movie","मुवी" to "movie","फिल्म" to "film","फ़िल्म" to "film","प्ले" to "play","चलाओ" to "chalao","चलो" to "chalo","चला" to "chala","देखना" to "dekhna","देखनी" to "dekhni","है" to "hai","हैं" to "hain","कर" to "kar","दो" to "do","करो" to "karo","धुरंधर" to "Dhurandhar","सावी" to "Savi","टॉक्सिक" to "Toxic","टोक्सिक" to "Toxic","यूकी" to "Yuki","युकी" to "Yuki","कोई" to "koi","एक" to "ek","नाम" to "naam","क्या" to "kya","नहीं" to "nahi","हाँ" to "haan")
    private val consonants=mapOf('क' to "k",'ख' to "kh",'ग' to "g",'घ' to "gh",'ङ' to "ng",'च' to "ch",'छ' to "chh",'ज' to "j",'झ' to "jh",'ञ' to "ny",'ट' to "t",'ठ' to "th",'ड' to "d",'ढ' to "dh",'ण' to "n",'त' to "t",'थ' to "th",'द' to "d",'ध' to "dh",'न' to "n",'प' to "p",'फ' to "ph",'ब' to "b",'भ' to "bh",'म' to "m",'य' to "y",'र' to "r",'ल' to "l",'व' to "v",'श' to "sh",'ष' to "sh",'स' to "s",'ह' to "h")
    private val marks=mapOf('ा' to "aa",'ि' to "i",'ी' to "i",'ु' to "u",'ू' to "oo",'ृ' to "ri",'े' to "e",'ै' to "ai",'ो' to "o",'ौ' to "au",'ॉ' to "o",'ॅ' to "e")
    private val vowels=mapOf('अ' to "a",'आ' to "aa",'इ' to "i",'ई' to "i",'उ' to "u",'ऊ' to "oo",'ऋ' to "ri",'ए' to "e",'ऐ' to "ai",'ओ' to "o",'औ' to "au",'ऑ' to "o")
    fun convert(value:String):String = Regex("[\\u0900-\\u097f]+").replace(value) { match ->
        val word=match.value
        common[word] ?: buildString {
            var i=0
            while(i<word.length) {
                val c=word[i]
                val sound=consonants[c]
                if(sound!=null) {
                    append(sound)
                    if(word.getOrNull(i+1)=='़') i++
                    val next=word.getOrNull(i+1)
                    if(next=='्') i++ else if(next!=null && marks.containsKey(next)) { append(marks.getValue(next));i++ }
                    else if(i<word.lastIndex || length==sound.length) append('a')
                } else when(c) {
                    'ं','ँ' -> append('n')
                    'ः' -> append('h')
                    '।','॥' -> append('.')
                    '़','्' -> Unit
                    in '०'..'९' -> append(c-'०')
                    else -> append(vowels[c] ?: marks[c] ?: c.toString())
                }
                i++
            }
        }
    }
}
