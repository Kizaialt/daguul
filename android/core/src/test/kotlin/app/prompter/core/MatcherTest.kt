package app.prompter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the text should follow the reader, as tests. Speech arrives the way the phone delivers it: overlapping results. */
class MatcherTest {
    private val source = """
        # Эхлэл
        Сайн байна уу найзуудаа. Өнөөдөр би шинэ камерын тухай ярина.
        Энэ камер маш хөнгөн бөгөөд зургийн чанар гайхалтай. Үнэ нь 2500000₮ байгаа.
        Дэлгүүрээс очиж үзээрэй, худалдагч танд тайлбарлаж өгнө.
        # Төгсгөл
        Захиалга өгөхийг хүсвэл бидэнтэй холбогдоорой. Баяртай.
    """.trimIndent()
    private val script = ScriptParser.parse(source)
    private fun at(word: String) = script.tokens.first { it.word.raw == word }.index

    private inner class Reader(start: String? = null) {
        val m = AnchorMatcher(script).apply { start?.let { moveTo(at(it)) } }
        private var clock = 0.0
        private val window = ArrayDeque<String>()

        /** One more word per result, each result covering the last 8 words; then silence. */
        fun say(text: String): List<Move> {
            val words = text.split(' ')
            return words.mapIndexedNotNull { i, w ->
                clock += 0.45
                window.addLast(w)
                while (window.size > 8) window.removeFirst()
                m.onHeard(HeardText.words(window.joinToString(" ")), clock, final = i == words.lastIndex)
            }
        }

        fun pause(seconds: Double) { clock += seconds; if (seconds > 3) window.clear() }
    }

    @Test fun followsExactReadingWordByWord() {
        val r = Reader()
        val moves = r.say("сайн байна уу найзуудаа өнөөдөр би шинэ камерын тухай ярина")
        assertEquals(at("ярина") + 1, r.m.position)
        assertTrue("small words count too: $moves", moves.size >= 8)
        assertTrue(moves.zipWithNext().all { (a, b) -> b.position > a.position })
    }

    @Test fun smallWordsInOrderAreEnough() {
        val s = ScriptParser.parse("Эхэндээ их хэцүү байсан, гэхдээ та ч бас ийм зүйл хийж чадна.")
        val m = AnchorMatcher(s)
        m.onHeard(HeardText.words("эхэндээ их хэцүү байсан гэх"), 2.0, false)
        m.onHeard(HeardText.words("их хэцүү байсан гэхдээ та ч ба"), 2.5, false)
        assertEquals(s.tokens.first { it.word.raw == "ч" }.index + 1, m.position)
    }

    @Test fun holdsStillWhileImprovising() {
        val r = Reader()
        r.say("сайн байна уу найзуудаа")
        val p = r.m.position
        val moves = r.say("өчигдөр орой гэртээ хоол хийж байхдаа нэг инээдтэй явдал болсон юм тэгээд хүүхдүүд маань их инээсэн дараа нь бүгд унтсан")
        assertEquals(moves.toString(), p, r.m.position)
    }

    @Test fun jumpsToAnAnchorAfterImprovising() {
        val r = Reader()
        r.say("сайн байна уу найзуудаа")
        r.say("за юу ярих гэж байлаа даа энэ маань их гоё юм байна лээ")
        r.say("зургийн чанар гайхалтай")
        assertEquals(at("гайхалтай") + 1, r.m.position)
    }

    @Test fun oneDistinctiveWordIsEnoughToJump() {
        val r = Reader()
        r.say("сайн байна уу найзуудаа")
        r.say("тэгээд бөгөөд гээд зургийн гээд")
        assertEquals(at("зургийн") + 1, r.m.position)
    }

    @Test fun misheardWordsStillWork() {
        val r = Reader("Өнөөдөр")
        r.say("унуудур би шинэ камэрын тухаи ярьна")
        assertTrue(r.m.position > at("камерын"))
    }

    @Test fun numbersMatchWrittenAsDigitsOrWords() {
        for (said in listOf("үнэ нь хоёр сая таван зуун мянган төгрөг", "үнэ нь 2500000 төгрөг")) {
            val r = Reader("Үнэ")
            r.say(said)
            assertTrue(said, r.m.position > at("төгрөг"))
        }
    }

    @Test fun fillerWordsAloneNeverMove() {
        assertTrue(Reader("Өнөөдөр").say("энэ нь байна уу бас тэгээд байгаа").isEmpty())
    }

    @Test fun neverReachesPastTheWindow() {
        val r = Reader()                                  // "тайлбарлаж" is more than 15 words away
        assertTrue(at("тайлбарлаж") - r.m.position > 15)
        assertTrue(r.say("тайлбарлаж худалдагч танд тайлбарлаж өгнө").isEmpty())
    }

    @Test fun readingFlowsIntoTheNextSceneWithoutTouching() {
        val r = Reader("худалдагч")
        r.say("худалдагч танд тайлбарлаж өгнө")
        assertTrue(r.m.atSceneEnd)
        assertEquals(0, r.m.sceneIndex)
        r.pause(6.0)                                      // however long the break between scenes is
        assertTrue("improvising at the end waits", r.say("за ингээд бүгдийг нь хэлчихлээ шүү дээ").isEmpty())
        r.pause(6.0)
        r.say("захиалга өгөхийг хүсвэл")
        assertEquals(1, r.m.sceneIndex)
        assertEquals(at("хүсвэл") + 1, r.m.position)
        assertFalse(r.m.atSceneEnd)
    }

    @Test fun endingASceneInOwnWordsStillReachesTheNext() {
        val r = Reader("очиж")                            // never reads "худалдагч танд тайлбарлаж өгнө"
        r.say("очиж үзээрэй")
        r.say("тэнд бүгдийг хэлээд өгнө өө захиалга өгөхийг хүсвэл бидэнтэй холбогдоорой")
        assertEquals(1, r.m.sceneIndex)
    }

    @Test fun oneWordDoesNotLeaveASceneEarly() {
        val r = Reader("очиж")
        r.say("очиж үзээрэй")
        r.say("манай захиалга их байдаг")                 // "захиалга" opens the next scene
        assertEquals(0, r.m.sceneIndex)
    }

    @Test fun goesBackAtMostOneSentenceAndOnlyForAClearPhrase() {
        val r = Reader("Үнэ")
        r.pause(10.0)
        assertTrue("one word is not enough", r.say("хөнгөн").isEmpty())
        r.pause(10.0)
        r.say("энэ камер маш хөнгөн бөгөөд")
        assertEquals(at("бөгөөд") + 1, r.m.position)
        val far = Reader("худалдагч")
        far.pause(10.0)
        assertTrue("three sentences back is out of reach", far.say("өнөөдөр би шинэ камерын тухай ярина").isEmpty())
    }

    @Test fun rereadingJustAfterwardsDoesNotShakeTheText() {
        val r = Reader()
        r.say("сайн байна уу найзуудаа өнөөдөр би шинэ камерын")
        val p = r.m.position
        r.say("шинэ камерын")                             // stumbled and repeated two words
        assertEquals(p, r.m.position)
    }

    @Test fun handsWinOverVoice() {
        val r = Reader()
        r.m.nextScene(); assertEquals(1, r.m.sceneIndex)
        r.say("захиалга өгөхийг хүсвэл")
        r.m.previousScene(); assertEquals(at("Захиалга"), r.m.position)     // first back to the scene start
        r.m.previousScene(); assertEquals(0, r.m.position)                  // then the scene before
        r.m.nextSentence(); assertEquals(at("Өнөөдөр"), r.m.position)
        r.m.previousSentence(); assertEquals(0, r.m.position)
    }
}

/** The whole path from raw results to moves, as the app uses it. */
class FollowerTest {
    private val script = ScriptParser.parse("Өнөөдөр би та нартай шинэ камерын тухай ярина. Энэ камер маш хөнгөн бөгөөд зургийн чанар гайхалтай сайхан гардаг.")
    private fun at(word: String) = script.tokens.first { it.word.raw == word }.index

    @Test fun expectedNextWordCountsAtOnce() {
        val f = Follower(script)
        f.onText("өнөөдөр", 1.0, false)                    // only word, maybe cut off, but just what comes next
        assertEquals(at("би"), f.matcher.position)
    }

    @Test fun inventedEndingIsIgnored() {
        val f = Follower(script)
        f.onText("өнөөдөр би та нартай хөнгөн", 2.0, false) // "хөнгөн" is further down: wait for confirmation
        assertEquals(at("шинэ"), f.matcher.position)
    }

    @Test fun repeatedWordIsNotCountedTwice() {
        val f = Follower(ScriptParser.parse("Гайхалтай камер байна. Тэгээд дахиад нэг гайхалтай зүйл хэлье."))
        f.onText("гайхалтай", 1.0, false)
        f.onText("гайхалтай ка", 1.4, false)               // the same spoken word again, from the next result
        f.onText("гайхалтай", 2.0, true)
        assertTrue(f.matcher.position <= 2)
    }

    @Test fun glidesAtTheReadersSpeedAndStopsWithThem() {
        val f = Follower(script)
        f.onText("өнөөдөр би", 1.0, false)
        f.onText("өнөөдөр би та нартай шинэ", 2.0, false)
        f.onText("нартай шинэ камерын тухай ярина", 3.0, false)
        val at3 = f.matcher.position.toDouble()
        assertTrue("keeps moving: ${f.saying(3.5)}", f.saying(3.5) in at3 + 0.5..at3 + 2.0)
        assertTrue("but never runs away", f.saying(30.0) <= at3 + 2.5)
    }

    @Test fun pausesWithTheVoiceAndGoesOnWithIt() {
        val f = Follower(script)
        f.onText("өнөөдөр би та нартай шинэ", 2.0, false)
        f.onVoice(false, 2.4)
        val quiet = f.saying(2.4)
        assertEquals("silence: stand still", quiet, f.saying(6.0), 0.01)
        f.onVoice(true, 6.0)
        assertTrue("speaking again: go on", f.saying(6.5) > quiet + 0.5)
    }

    @Test fun standsStillWhenTheReaderLeavesTheScript() {
        val f = Follower(script)
        f.onText("өнөөдөр би та нартай шинэ камерын", 2.0, false)
        f.onText("за юу гэх гээд байлаа даа", 2.4, false)
        f.onText("өчигдөр хүүхдүүд маань инээгээд", 2.8, false)
        val stopped = f.saying(3.0)
        assertEquals("no drifting", stopped, f.saying(20.0), 0.01)
        assertTrue(stopped >= f.matcher.position)
    }

    @Test fun neverSlipsBackByItself() {
        val f = Follower(script)
        f.onText("өнөөдөр би та нартай", 1.0, false)
        val ahead = f.saying(2.2)
        f.onVoice(false, 2.2)
        f.onText("би та нартай шинэ", 2.3, true)                 // stopped a little before the estimate
        assertTrue(f.saying(2.4) >= ahead)
        f.matcher.moveTo(0); f.onManualMove()                    // by hand it may
        assertEquals(0.0, f.saying(3.0), 0.01)
    }

    @Test fun expectsTheWordsAroundTheReader() {
        val f = Follower(script)
        assertTrue(f.expected().startsWith("өнөөдөр би та нартай шинэ камерын"))
    }
}
