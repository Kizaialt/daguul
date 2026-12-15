package app.prompter.core

/** Cleans one raw recognition result before matching. */
object HeardText {
    /** Nobody says more than this many words in one 3-second window; anything longer is a repetition loop. */
    const val MAX_WORDS = 16

    private val junkPhrases = setOf("баярлалаа", "хадмал", "хадмал орчуулга", "дэлгэрэнгүй", "субтитр")
    private val stutter = Regex("(.{1,6}?)\\1{3,}")

    fun words(raw: String): List<Word> {
        val text = raw.replace('�', ' ').lowercase()
        val letters = text.count(Char::isLetter)
        if (letters == 0) return emptyList()
        // Latin output from a Cyrillic model is made up
        if (text.count { it in 'a'..'z' } > letters * 0.3) return emptyList()
        if (text.filter { it.isLetter() || it == ' ' }.trim() in junkPhrases) return emptyList()
        val out = ArrayList<Word>()
        for (w in SpokenWords.of(text)) {
            if (w.text.length > 24 || stutter.containsMatchIn(w.text)) break   // "цацацаца…": the loop starts here
            val word = Word(w.text)
            if (word.folded.isNotEmpty()) out += word
        }
        return cutLoop(out).take(MAX_WORDS)
    }

    /** Whisper sometimes repeats itself after the real speech ends. Keep the first round only. */
    fun cutLoop(words: List<Word>): List<Word> {
        for (start in words.indices) {
            for (period in 1..(words.size - start) / 2) {
                val rounds = if (period <= 2) 3 else 2     // "маш маш" can be real; three times is a loop
                if (start + period * rounds > words.size) continue
                val loops = (0 until period * (rounds - 1)).all {
                    Normalizer.similarity(words[start + it], words[start + it + period]) >= 0.8
                }
                if (loops) return words.subList(0, start + period)
            }
        }
        return words
    }
}
