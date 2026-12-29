package com.heab1920.ava

import org.junit.Assert.*
import org.junit.Test

class CorrectionTest {
    private fun ws(vararg t: String) = t.mapIndexed { i, s -> Word(s, i.toDouble(), i + 0.9) }

    @Test fun normalizeArabicLettersAndZwnj() {
        assertEquals(Correction.normalize("مي\u200cروم"), Correction.normalize("میروم"))
        assertEquals("کتاب", Correction.normalize("كتاب"))
    }

    @Test fun splitKeepsPunctuation() {
        assertEquals(Triple("«", "سلام", "»،"), Correction.split("«سلام»،"))
    }

    @Test fun similarCatchesNearMisses() {
        assertTrue(Correction.similar("آنژین", "انژین"))
        assertFalse(Correction.similar("دو", "دوست"))
    }

    @Test fun applyKeepsPunctuationAndTiming() {
        val out = Correction.apply(ws("انژین،", "و", "انژين"), listOf(0, 2), "آنژین")
        assertEquals("آنژین،", out[0].text)
        assertEquals("آنژین", out[2].text)
        assertEquals(2.0, out[2].start, 0.0)
    }

    @Test fun mergeJoinsSplitWord() {
        val words = ws("سلام", "دو", "سه", "عزیز", "دو", "سه")
        val clean = words.indices.toList()
        val runs = Correction.findSimilarRuns(words, 1, 2)
        assertEquals(listOf(4), runs)
        val out = Correction.mergeRuns(words, clean, listOf(1) + runs, 2, "دوست")
        assertEquals(listOf("سلام", "دوست", "عزیز", "دوست"), out.map { it.text })
        assertEquals(1.0, out[1].start, 0.0)
        assertEquals(2.9, out[1].end, 1e-9)
    }

    @Test fun mergeSkipsParagraphMarkers() {
        val words = listOf(Word("دو", 0.0, 0.5), Word("سه", 0.5, 1.0), Word("\n", 1.0, 1.0), Word("دو", 2.0, 2.5), Word("سه", 2.5, 3.0))
        val clean = words.indices.filter { !words[it].text.contains('\n') }
        val cleanWords = clean.map { words[it] }
        val runs = Correction.findSimilarRuns(cleanWords, 0, 1)
        val out = Correction.mergeRuns(words, clean, listOf(0) + runs, 2, "دوست")
        assertEquals(listOf("دوست", "\n", "دوست"), out.map { it.text })
    }
}
