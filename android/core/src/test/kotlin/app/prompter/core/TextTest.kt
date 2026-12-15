package app.prompter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    private fun sim(a: String, b: String) = Normalizer.similarity(Word(a), Word(b))
    private fun spoken(s: String) = SpokenWords.of(s).joinToString(" ") { it.text }
    private fun heard(s: String) = HeardText.words(s).joinToString(" ") { it.raw }

    @Test fun foldingMakesCommonSlipsEqual() {
        assertEquals("онодор", Normalizer.fold("Өнөөдөр"))
        assertEquals(Normalizer.fold("сүүлийн"), Normalizer.fold("суулийн"))
        assertEquals("сони", Normalizer.fold("Sony"))
        assertEquals("нтр", Word("өнөөдөр").skeleton)
    }

    @Test fun endingsStillMatch() {
        assertTrue(sim("сургуульд", "сургуулиас") >= 0.9)
        assertTrue(sim("хуваалцсан", "хуваалцъя") >= 0.75)
        assertTrue(sim("камер", "машин") < 0.5)
        assertTrue(Word("байна").isStop && Word("ГЭХДЭЭ").isStop && !Word("камер").isStop)
    }

    @Test fun numbersAreReadTheMongolianWay() {
        assertEquals("хоёр мянга хорин зургаа", spoken("2026"))
        assertEquals("нэг зуун наян есөн мянган төгрөг", spoken("189,000₮"))
        assertEquals("хорин хувь", spoken("20%"))
        assertEquals("таван хүн", spoken("5 хүн"))
        assertEquals("тав нь", spoken("5 нь"))
        assertEquals("гуравдугаар сар", spoken("3-р сар"))
        assertEquals("таван доллар", spoken("$5"))
        assertEquals("гучин метр", spoken("30 м"))
        assertEquals("хоёр зуун наян есөн сая төгрөг", spoken("289 сая₮"))
    }

    @Test fun loopsAndJunkAreCut() {
        assertEquals("цагдаагийн хэлснээр зурагч", heard("Цагдаагийн хэлснээр зурагч цагдаагийн хэлснээр зурагч цагдаагийн хэлснээр"))
        assertEquals("үнэс хэн", heard("үнэс хэн хугацацацацацацацаца"))
        assertEquals("дажин", heard("дажин дажин дажин дажин дажин"))
        assertEquals("маш маш сайн", heard("маш маш сайн"))
        assertEquals("", heard("Thank you for watching"))
        assertEquals("", heard("Баярлалаа."))
        assertTrue(HeardText.words((1..40).joinToString(" ") { "үг${"абвгдежзик"[it % 10]}${"лмнопр"[it % 6]}" }).size <= HeardText.MAX_WORDS)
    }

    @Test fun scriptFormat() {
        val s = ScriptParser.parse("# Танилцуулга\nСайн байна уу. Өнөөдөр Sony камер.\n((үнийн тухай ярь))\n\nДахиад 2024 он!\n# Төгсгөл\nБаяртай")
        assertEquals(listOf("Танилцуулга", "Төгсгөл"), s.scenes.map { it.title })
        assertFalse(s.display.contains("(("))
        assertTrue(s.display.contains("үнийн тухай ярь"))
        assertTrue("notes are never matched", s.tokens.none { it.word.raw == "үнийн" })
        assertEquals(listOf("Сайн", "Өнөөдөр", "Дахиад", "Баяртай"), s.sentenceStarts.map { s.tokens[it].word.raw })
        assertEquals("2024 is four spoken words", 4, s.tokens.count { s.display.substring(it.start, it.end) == "2024" })
        assertTrue(s.tokens.first { it.word.raw == "Sony" }.isName)
        for (t in s.tokens) assertTrue(t.start < t.end && t.end <= s.display.length)
        assertEquals(s.tokens.first { it.word.raw == "Баяртай" }.index, s.scenes[1].first)
    }

    @Test fun oddScriptsDoNotCrash() {
        for (src in listOf("", "\n\n", "# Хоосон", "# А\n# Б\nүг", "((зөвхөн тэмдэглэл", "!!! ... ???", "3.5 \$ - 99999999999999999")) {
            val s = ScriptParser.parse(src)
            val m = AnchorMatcher(s)
            m.onHeard(HeardText.words("сайн байна уу найзууд"), 1.0, false)
            m.nextSentence(); m.previousSentence(); m.nextScene(); m.previousScene()
        }
    }
}
