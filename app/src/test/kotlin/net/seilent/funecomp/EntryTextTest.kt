package net.seilent.funecomp

import net.seilent.funecomp.ui.entryText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntryTextTest {
    @Test
    fun aNumberEntryKeepsOnlyDigitsAndItsExtras() {
        assertEquals("-1.5", entryText("-1.5", GAIN, 1, MAX))
        assertNull(entryText("1a", GAIN, 1, MAX))
        assertNull(entryText("-1", Q, 2, MAX))
        assertNull(entryText("+1", GAIN, 1, MAX))
        assertEquals("", entryText("", GAIN, 1, MAX))
        assertEquals("-", entryText("-", GAIN, 1, MAX))
    }

    @Test
    fun aNumberEntryTakesItsMinusOnlyFirst() {
        assertEquals("-1", entryText("-1", GAIN, 1, MAX))
        assertNull(entryText("1-", GAIN, 1, MAX))
        assertNull(entryText("--", GAIN, 1, MAX))
    }

    @Test
    fun aNumberEntryTakesOnePoint() {
        assertEquals("1.2", entryText("1.2", Q, 2, MAX))
        assertNull(entryText("1.2.", Q, 2, MAX))
        assertNull(entryText("..", Q, 2, MAX))
    }

    @Test
    fun aNumberEntryKeepsAtMostItsDecimals() {
        assertEquals("1.25", entryText("1.25", Q, 2, MAX))
        assertEquals("1.", entryText("1.", GAIN, 1, MAX))
        assertNull(entryText("1.255", Q, 2, MAX))
        assertNull(entryText("-6.15", GAIN, 1, MAX))
    }

    @Test
    fun aNumberEntryReadsACommaAsTheDecimalPoint() {
        assertEquals("3.5", entryText("3,5", GAIN, 1, MAX))
        assertEquals("0.25", entryText("0,25", Q, 2, MAX))
    }

    @Test
    fun aNumberEntryKeepsAtMostItsMax() {
        assertEquals("12345678", entryText("12345678", FREQUENCY, 0, MAX))
        assertNull(entryText("123456789", FREQUENCY, 0, MAX))
    }

    private companion object {
        const val GAIN = "-."
        const val Q = "."
        const val FREQUENCY = ""
        const val MAX = 8
    }
}
