package app.prompter.core

import kotlin.math.max
import kotlin.math.min

/** A word in comparable form. Script words and heard words go through exactly the same steps. */
class Word(val raw: String) {
    val folded: String = Normalizer.fold(raw)
    val skeleton: String = Normalizer.skeleton(folded)
    val isStop: Boolean = folded in Normalizer.stopwords

    override fun toString() = raw
}

object Normalizer {
    private val digraphs = listOf(
        "sh" to "ш", "ch" to "ч", "kh" to "х", "ts" to "ц", "zh" to "ж", "ya" to "я", "yu" to "ю", "ye" to "е",
    )

    // Latin names are recognised phonetically in Cyrillic (Sony -> сони), so Latin letters are mapped the same way.
    private val letters: Map<Char, String> = mapOf(
        'a' to "а", 'b' to "б", 'c' to "к", 'd' to "д", 'e' to "е", 'f' to "ф", 'g' to "г", 'h' to "х", 'i' to "и",
        'j' to "ж", 'k' to "к", 'l' to "л", 'm' to "м", 'n' to "н", 'o' to "о", 'p' to "п", 'q' to "к", 'r' to "р",
        's' to "с", 't' to "т", 'u' to "у", 'v' to "в", 'w' to "в", 'x' to "кс", 'y' to "и", 'z' to "з",
        'ө' to "о", 'ѳ' to "о", 'ү' to "у", 'ё' to "е", 'й' to "и", 'ы' to "и", 'э' to "е", 'ъ' to "", 'ь' to "",
        'щ' to "ш", 'ұ' to "у", 'қ' to "к", 'ғ' to "г", 'ң' to "н", 'і' to "и", 'ә' to "а", 'һ' to "х",
    )

    private val soundClass: Map<Char, Char> = mapOf(
        'б' to 'п', 'п' to 'п', 'в' to 'в', 'ф' to 'в', 'г' to 'к', 'к' to 'к', 'х' to 'к', 'д' to 'т', 'т' to 'т',
        'з' to 'с', 'с' to 'с', 'ц' to 'с', 'ж' to 'ш', 'ш' to 'ш', 'ч' to 'ш', 'л' to 'л', 'м' to 'м', 'н' to 'н',
        'р' to 'р',
    )

    fun fold(raw: String): String {
        var s = raw.lowercase()
        if (s.any { it in 'a'..'z' }) for ((from, to) in digraphs) s = s.replace(from, to)
        val out = StringBuilder(s.length)
        for (c in s) {
            val mapped = letters[c] ?: if (c.isLetterOrDigit()) c.toString() else ""
            for (m in mapped) if (out.isEmpty() || out.last() != m) out.append(m)   // long vowels: аа -> а
        }
        return out.toString()
    }

    fun skeleton(folded: String): String {
        val out = StringBuilder()
        for (c in folded) {
            val k = soundClass[c] ?: continue
            if (out.isEmpty() || out.last() != k) out.append(k)
        }
        return out.toString()
    }

    val stopwords: Set<String> = (
        "ба бол нь юм энэ тэр гэж гэх гэсэн гээд байна байгаа байсан байх бий л ч болон мөн би чи бид та нар ийм " +
            "тийм гэхдээ харин учир учраас хэрэв юу яаж одоо дээр доор их бас за тэгээд тэгвэл яг нөгөө шүү даа дээ " +
            "бэ вэ уу үү өө аан ммм юмаа энд тэнд миний таны түүний бидний надад танд"
        ).split(' ').map(::fold).toSet()

    /** Long enough to look distinctive, but heard in almost any speech: they need a second word to back them up. */
    val everyday: Set<String> = (
        "хамгийн өнөөдөр маргааш өчигдөр үнэхээр зүгээр байвал байдаг болсон болно болох хүмүүс бүгдээрээ ерөнхийдөө " +
            "магадгүй жишээлбэл тухайн ингээд тэгэхээр яагаад хэрэгтэй боломжтой"
        ).split(' ').map(::fold).toSet()

    /** 0..1. stem: how many leading letters must agree for "same word, different ending" (Mongolian adds suffixes). */
    fun similarity(a: Word, b: Word, stem: Int = 5): Double {
        val x = a.folded
        val y = b.folded
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        val shorter = min(x.length, y.length)
        val prefix = commonPrefix(x, y)
        // Short words: one different letter is a different word (бага / бараа), so only endings may differ.
        val longer = max(x.length, y.length)
        if (shorter <= 4) return when {
            prefix < shorter -> 0.0
            shorter == 4 && longer <= 9 -> 0.9
            shorter == 3 && longer <= 6 -> 0.7          // жил / жилийн, but not хэр / хэрэглэж
            else -> 0.0
        }
        val letters = ratio(x, y)
        var best = letters
        if (prefix >= min(stem, shorter)) best = max(best, 0.9)
        // Consonants only help when the whole words already look alike (not үнэхээр / анхаараарай).
        if (letters >= 0.5 && a.skeleton.length >= 3 && b.skeleton.length >= 3) {
            best = max(best, 0.85 * ratio(a.skeleton, b.skeleton))
        }
        return best
    }

    private fun commonPrefix(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return i
    }

    /** 1 - editDistance / longer length */
    fun ratio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val sub = prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(sub, min(prev[j], cur[j - 1]) + 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - prev[b.length].toDouble() / max(a.length, b.length)
    }
}
