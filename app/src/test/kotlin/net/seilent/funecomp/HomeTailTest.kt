package net.seilent.funecomp

import net.seilent.funecomp.ui.InkBox
import net.seilent.funecomp.ui.tailUnder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTailTest {
    private val sub = InkBox(1f, 60f, -6f, 0f)

    @Test
    fun aGlyphReachingUnderTheSubtitlesInkColumnsIsATail() {
        assertTrue(tailUnder(listOf(InkBox(0f, 20f, -30f, 10f)), sub, 11f, 9f))
        assertTrue(tailUnder(listOf(InkBox(-5f, 2f, -30f, 0f), InkBox(70f, 80f, -30f, 3.5f)), sub, 11f, 9f))
    }

    @Test
    fun aGlyphLeftOrRightOfTheColumnsOrAboveTheSubtitlesInkTopIsNone() {
        assertFalse(tailUnder(listOf(InkBox(0f, 12f, -30f, 10f)), sub, 11f, 9f))
        assertFalse(tailUnder(listOf(InkBox(71f, 90f, -30f, 10f)), sub, 11f, 9f))
        assertFalse(tailUnder(listOf(InkBox(0f, 20f, -30f, 3f)), sub, 11f, 9f))
        assertFalse(tailUnder(emptyList(), sub, 11f, 9f))
    }
}
