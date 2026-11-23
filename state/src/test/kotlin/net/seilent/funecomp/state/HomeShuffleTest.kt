package net.seilent.funecomp.state

import net.seilent.funecomp.proto.gen.Err
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeShuffleTest {
    private val h = HomeShuffle()

    @Test
    fun anOkReplyThenTheLandingOpens() {
        val t = h.tap()
        assertFalse(h.replied(t, null))
        assertTrue(h.landed(t, true))
    }

    @Test
    fun theLandingThenAnOkReplyOpensOnTheReply() {
        val t = h.tap()
        assertFalse(h.landed(t, true))
        assertTrue(h.replied(t, null))
    }

    @Test
    fun aFailedLandingEndsAndALaterLandingDoesNotOpen() {
        val t = h.tap()
        assertFalse(h.replied(t, null))
        assertFalse(h.landed(t, false))
        assertFalse(h.landed(t, true))
    }

    @Test
    fun aCodedReplyEnds() {
        val t = h.tap()
        assertFalse(h.replied(t, Err.refused))
        assertFalse(h.landed(t, true))
        assertFalse(h.replied(t, null))
    }

    @Test
    fun endEnds() {
        val t = h.tap()
        assertFalse(h.replied(t, null))
        h.end()
        assertFalse(h.landed(t, true))
    }

    @Test
    fun opensOnce() {
        val t = h.tap()
        assertFalse(h.replied(t, null))
        assertTrue(h.landed(t, true))
        assertFalse(h.replied(t, null))
        assertFalse(h.landed(t, true))
    }

    @Test
    fun notArmedNeverOpens() {
        assertFalse(h.landed(HomeShuffle.Tap(), true))
        assertFalse(h.replied(HomeShuffle.Tap(), null))
    }

    @Test
    fun aStaleReplyOfAFirstTapNeitherOpensNorEndsASecondTap() {
        val first = h.tap()
        val second = h.tap()
        assertFalse(h.replied(first, null))
        assertFalse(h.landed(second, true))
        assertFalse(h.replied(first, Err.refused))
        assertTrue(h.replied(second, null))
    }

    @Test
    fun aDueTapReportsTrueOnceAtTheReplyAndTheLanding() {
        val done = ArrayList<Boolean>()
        val t = h.tap { done += it }
        assertFalse(h.landed(t, true))
        assertEquals(emptyList<Boolean>(), done)
        assertTrue(h.replied(t, null))
        assertFalse(h.landed(t, true))
        assertEquals(listOf(true), done)
    }

    @Test
    fun anEndedCodedOrFailedLandingTapReportsFalse() {
        val ended = ArrayList<Boolean>()
        h.tap { ended += it }
        h.end()
        val coded = ArrayList<Boolean>()
        h.replied(h.tap { coded += it }, Err.refused)
        val failed = ArrayList<Boolean>()
        val t = h.tap { failed += it }
        assertFalse(h.replied(t, null))
        assertFalse(h.landed(t, false))
        assertEquals(listOf(listOf(false), listOf(false), listOf(false)), listOf(ended, coded, failed))
    }

    @Test
    fun aNewTapReportsFalseForTheOneItReplaces() {
        val first = ArrayList<Boolean>()
        h.tap { first += it }
        val t = h.tap()
        assertEquals(listOf(false), first)
        assertFalse(h.replied(t, null))
        assertTrue(h.landed(t, true))
    }
}
