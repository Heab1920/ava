package com.heab1920.ava

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ExportTest {
    @Test fun timecodesUseLatinDigitsOnPersianPhones() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale("fa", "IR"))
            assertEquals("01:05", Export.fmt(65.0))
            assertEquals("1:00:01", Export.fmt(3601.0))
            val srt = Export.srt(listOf(Word("سلام", 1.5, 2.25)))
            assertTrue(srt, srt.contains("00:00:01,500 --> 00:00:02,250"))
        } finally { Locale.setDefault(saved) }
    }
}
