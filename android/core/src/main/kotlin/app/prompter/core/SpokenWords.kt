package app.prompter.core

/** One spoken word and the characters it was written with. "2024" gives four words sharing one range. */
data class SpokenWord(val text: String, val start: Int, val end: Int)

/**
 * Splits text into the words a person says, reading numbers the Mongolian way (189,000₮ -> нэг зуун наян есөн мянган
 * төгрөг). Used for scripts AND for recognised text, because some models write digits and others write words.
 */
object SpokenWords {
    private val unit = listOf("", "нэг", "хоёр", "гурав", "дөрөв", "тав", "зургаа", "долоо", "найм", "ес")
    private val unitA = listOf("", "нэг", "хоёр", "гурван", "дөрвөн", "таван", "зургаан", "долоон", "найман", "есөн")
    private val ten = listOf("", "арав", "хорь", "гуч", "дөч", "тавь", "жар", "дал", "ная", "ер")
    private val tenA = listOf("", "арван", "хорин", "гучин", "дөчин", "тавин", "жаран", "далан", "наян", "ерэн")
    private val particles = setOf("нь", "ч", "л", "бол", "юм", "байна", "гэж", "гэх", "ба", "болон", "орчим", "гаруй", "шахам", "хүртэл")
    private val symbols = mapOf("₮" to "төгрөг", "%" to "хувь", "$" to "доллар")
    private val units = mapOf(
        "м²" to "метр квадрат", "м2" to "метр квадрат", "мкв" to "метр квадрат", "км" to "километр", "кг" to "килограмм",
        "см" to "сантиметр", "мм" to "миллиметр", "м" to "метр",
    )
    private val unitRe = units.keys.sortedByDescending { it.length }.joinToString("|")

    // Groups: 1 $ before · 2 number · 3 -suffix · 4 scale word · 5 symbol · 6 unit · 7 ordinary word
    private val pattern = Regex(
        "(\\$\\s?)?(\\d{1,3}(?:[ , ]\\d{3})+(?!\\d)|\\d+)" +
            "(?:-([\\p{L}]+)|(?:\\s+(тэрбум|сая|мянган|мянга))?\\s?([₮%$])|\\s?($unitRe)(?![\\p{L}\\d]))?" +
            "|([\\p{L}\\p{M}]+)",
    )

    fun of(text: String): List<SpokenWord> {
        val out = ArrayList<SpokenWord>()
        for (m in pattern.findAll(text)) {
            val start = m.range.first
            val end = m.range.last + 1
            val g = m.groupValues
            if (g[7].isNotEmpty()) {
                out += SpokenWord(g[7], start, end)
                continue
            }
            val n = g[2].filter(Char::isDigit).take(12).toLongOrNull() ?: continue
            val spoken = when {
                g[3] == "р" || g[3] == "дугаар" || g[3] == "дүгээр" -> ordinal(n)
                g[3].isNotEmpty() -> number(n, g[3] in setOf("нд", "д", "т")) + if (g[3] in setOf("нд", "д", "т")) "д" else g[3]
                g[6].isNotEmpty() -> number(n, true) + " " + units.getValue(g[6])
                g[5].isNotEmpty() || g[1].isNotEmpty() -> listOf(
                    number(n, true), if (g[4] == "мянга") "мянган" else g[4], symbols.getValue(g[5].ifEmpty { "$" }),
                ).filter { it.isNotEmpty() }.joinToString(" ")
                else -> {
                    val next = Regex("^\\s*([\\p{L}]+)").find(text.substring(end))?.groupValues?.get(1)?.lowercase()
                    number(n, next != null && next !in particles)
                }
            }
            spoken.split(' ').forEach { out += SpokenWord(it, start, end) }
        }
        return out
    }

    fun number(value: Long, attributive: Boolean = false): String {
        if (value == 0L) return "тэг"
        var n = value
        val out = ArrayList<String>()
        for ((size, word, wordA) in listOf(
            Triple(1_000_000_000L, "тэрбум", "тэрбум"), Triple(1_000_000L, "сая", "сая"), Triple(1000L, "мянга", "мянган"),
        )) {
            val g = n / size
            n %= size
            if (g > 0) {
                out += below1000(g.toInt(), true)
                out += if (attributive && n == 0L) wordA else word
            }
        }
        if (n > 0) out += below1000(n.toInt(), attributive)
        return out.joinToString(" ")
    }

    private fun below1000(n: Int, attr: Boolean): List<String> {
        val h = n / 100
        val t = n / 10 % 10
        val u = n % 10
        val out = ArrayList<String>()
        if (h > 0) {
            out += unitA[h]
            out += if (t > 0 || u > 0 || attr) "зуун" else "зуу"
        }
        if (t > 0) out += if (u > 0 || attr) tenA[t] else ten[t]
        if (u > 0) out += if (attr) unitA[u] else unit[u]
        return out
    }

    private fun ordinal(n: Long): String {
        val words = number(n)
        val back = words.substringAfterLast(' ').any { it in "аоуяёы" }
        return words + if (back) "дугаар" else "дүгээр"
    }
}
