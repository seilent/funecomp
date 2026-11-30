package net.seilent.funecomp.state

import net.seilent.funecomp.proto.FrameReader
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.ScrobAuth as AuthRecord
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Tags
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScrobAuthTest {
    private val token = ByteArray(16) { (0xa0 + it).toByte() }
    private val lastFm = ScrobLogin(Enums.ScrobService.lastfm, "u", "sk", "k", "s")
    private val listenBrainz = ScrobLogin(Enums.ScrobService.listenbrainz, "v", "t")
    private val both = ScrobWanted(3, listOf(lastFm, listenBrainz))
    private val none = ScrobWanted(0, emptyList())

    private fun hello(minor: Int, features: Long = Groups.all) = HelloReply(1, minor, "v1", "t", 240, 320, 240, 320, 16384, 30_000, 5_000, features, 1, 1, 4)

    private fun device(minor: Int = 22, unit: Long = Groups.all, app: Long = Groups.all, held: Long? = null, refused: Int? = null, parked: Int? = null, word: String? = null) =
        DeviceState().withHello(hello(minor, unit), app).withState(State(scrobAuthRev = held, scrobRefused = refused, scrobParked = parked, scrobWord = word), 0)

    private fun body(vec: String): ByteArray {
        val hex = File("../third_party/funeos/vectors.txt").readLines().filter { it.startsWith("hex $vec ") }.joinToString("") { it.substringAfter("hex $vec ") }
        val b = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return FrameReader().feed(b, 0, b.size).single().payload
    }

    private fun sent(f: ScrobAuth.Form, rev: Long = 5, w: ScrobWanted = both) = Node.decode("SCROB_AUTH", ScrobAuth.request(f, rev, w, token))

    private fun row(w: ScrobWanted = both, held: Long = 5, refused: Int = 0, rev: Long = 5, r: ScrobAuth.Run = ScrobAuth.Run(), flying: ScrobAuth.Form? = null, parked: Int = 0, bonds: Boolean = false, bond: ScrobAuth.Bond? = null) =
        ScrobAuth.row(w, held, refused, parked, rev, r, flying, bonds, bond)

    private fun ran(vararg answers: ScrobAuth.Answer?) = ScrobAuth.Run().also { r -> answers.forEach { ScrobAuth.apply(r, it) } }

    @Test
    fun theFullFormIsTheVectorsFrameAndTheClearCarriesEnabledZero() {
        assertArrayEquals(body("scrob_auth"), ScrobAuth.request(ScrobAuth.Form.FULL, 5, both, token))
        val full = sent(ScrobAuth.Form.FULL)
        assertEquals(listOf(Enums.ScrobService.lastfm, Enums.ScrobService.listenbrainz), full.nodes(Tags.ScrobAuthMsg.auth).map { AuthRecord.from(it).service })
        val clear = sent(ScrobAuth.Form.CLEAR, 9, none)
        assertEquals(9L, clear.long(Tags.ScrobAuthMsg.rev))
        assertEquals(0, clear.int(Tags.ScrobAuthMsg.enabled))
        assertTrue(clear.nodes(Tags.ScrobAuthMsg.auth).isEmpty())
        assertArrayEquals(token, clear.bytes(Tags.ScrobAuthMsg.bindToken))
        val confirm = sent(ScrobAuth.Form.CONFIRM)
        assertEquals(5L, confirm.long(Tags.ScrobAuthMsg.rev))
        assertNull(confirm.int(Tags.ScrobAuthMsg.enabled))
        assertTrue(confirm.nodes(Tags.ScrobAuthMsg.auth).isEmpty())
        assertArrayEquals(token, confirm.bytes(Tags.ScrobAuthMsg.bindToken))
    }

    @Test
    fun theWantedSetAndTheHeldRevPickTheForm() {
        val r = ScrobAuth.Run()
        assertNull(ScrobAuth.form(none, 0, 5, r))
        assertEquals(ScrobAuth.Form.CLEAR, ScrobAuth.form(none, 3, 5, r))
        assertEquals(ScrobAuth.Form.CONFIRM, ScrobAuth.form(both, 5, 5, r))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 4, 5, r))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 0, 5, r))
        ScrobAuth.apply(r, ScrobAuth.Answer.OK)
        assertNull(ScrobAuth.form(both, 5, 5, r))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 4, 5, r))
    }

    @Test
    fun aFullPushAnsweredOkSendsNoConfirmAfterItAndAStaleConfirmOneFullPush() {
        val r = ScrobAuth.Run()
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 0, 5, r))
        ScrobAuth.apply(r, ScrobAuth.Answer.OK)
        assertNull(ScrobAuth.form(both, 5, 5, r))
        val s = ScrobAuth.Run()
        assertEquals(ScrobAuth.Form.CONFIRM, ScrobAuth.form(both, 5, 5, s))
        ScrobAuth.apply(s, ScrobAuth.answer(ScrobAuth.Form.CONFIRM, Err.staleRev, "stale rev"))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 5, 5, s))
        ScrobAuth.apply(s, ScrobAuth.Answer.OK)
        assertNull(ScrobAuth.form(both, 5, 5, s))
    }

    @Test
    fun theUnitsAnswersMapByCodeAndText() {
        assertEquals(ScrobAuth.Answer.STALE, ScrobAuth.answer(ScrobAuth.Form.CONFIRM, Err.staleRev, "stale rev"))
        assertEquals(ScrobAuth.Answer.NOT_SENT, ScrobAuth.answer(ScrobAuth.Form.FULL, Err.staleRev, "stale rev"))
        assertEquals(ScrobAuth.Answer.NOT_ALLOWED, ScrobAuth.answer(ScrobAuth.Form.FULL, Err.refused, LibDelete.NOT_ALLOWED))
        assertEquals(ScrobAuth.Answer.REFUSED, ScrobAuth.answer(ScrobAuth.Form.FULL, Err.refused, "refused"))
        assertEquals(ScrobAuth.Answer.BUSY, ScrobAuth.answer(ScrobAuth.Form.CLEAR, Err.busy, "busy"))
        assertEquals(ScrobAuth.Answer.NOT_SENT, ScrobAuth.answer(ScrobAuth.Form.FULL, Err.unknown, "unknown"))
        assertEquals(ScrobAuth.Answer.NOT_SENT, ScrobAuth.answer(ScrobAuth.Form.FULL, Err.badValue, "bad value"))
        assertTrue(LibDelete.notAllowed(Err.refused, LibDelete.NOT_ALLOWED))
        assertFalse(LibDelete.notAllowed(Err.busy, LibDelete.NOT_ALLOWED))
    }

    @Test
    fun theFirstStateAChangeOf54AndOneStateAfterABusyEachRunOnce() {
        val r = ScrobAuth.Run()
        assertTrue(ScrobAuth.stated(r, 0))
        assertFalse(ScrobAuth.stated(r, 0))
        assertTrue(ScrobAuth.stated(r, 7))
        assertFalse(ScrobAuth.stated(r, 7))
        ScrobAuth.apply(r, ScrobAuth.Answer.BUSY)
        assertTrue(ScrobAuth.stated(r, 7))
        assertFalse(ScrobAuth.stated(r, 7))
        assertEquals(ScrobAuth.WAITING, row(held = 7, r = r))
    }

    @Test
    fun aBusyFullThatLandsLateSendsTheSessionsConfirm() {
        val r = ScrobAuth.Run()
        assertTrue(ScrobAuth.stated(r, 0))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 0, 5, r))
        ScrobAuth.apply(r, ScrobAuth.Answer.BUSY)
        assertEquals(ScrobAuth.WAITING, row(held = 0, r = r))
        assertTrue(ScrobAuth.stated(r, 5))
        assertEquals(ScrobAuth.Form.CONFIRM, ScrobAuth.form(both, 5, 5, r))
        assertEquals(ScrobAuth.WAITING, row(r = r))
        ScrobAuth.apply(r, ScrobAuth.Answer.OK)
        assertNull(ScrobAuth.form(both, 5, 5, r))
        assertEquals(ScrobAuth.ON_THE_DAP, row(r = r))
        val notStored = ScrobAuth.Run()
        ScrobAuth.stated(notStored, 0)
        ScrobAuth.apply(notStored, ScrobAuth.Answer.BUSY)
        assertTrue(ScrobAuth.stated(notStored, 0))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 0, 5, notStored))
    }

    @Test
    fun notSentRefusedATimeoutAndACloseStopTheSendsUntilTheNextHello() {
        for (a in listOf(ScrobAuth.Answer.NOT_SENT, ScrobAuth.Answer.REFUSED)) {
            val r = ran(a)
            assertNull(ScrobAuth.form(both, 0, 5, r))
            assertNull(ScrobAuth.form(none, 3, 5, r))
            assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(both, 0, 5, ScrobAuth.Run()))
        }
        assertEquals(ScrobAuth.NOT_SENT, row(held = 0, r = ran(ScrobAuth.Answer.NOT_SENT)))
        assertEquals(ScrobAuth.NOT_PAIRED, row(held = 0, r = ran(ScrobAuth.Answer.REFUSED)))
        val gone = ran(null)
        assertNull(ScrobAuth.form(both, 0, 5, gone))
        assertNull(gone.last)
    }

    @Test
    fun atMinor23TheRowReadsTheBondAndNeverAllow() {
        val noToken = ScrobAuth.Run().apply { this.noToken = true }
        assertEquals(ScrobAuth.ALLOW, row(held = 0, r = noToken))
        assertEquals(ScrobAuth.WAITING, row(held = 0, r = noToken, bonds = true, bond = ScrobAuth.Bond.ASKING))
        assertEquals(ScrobAuth.WAITING, row(held = 0, bonds = true, bond = ScrobAuth.Bond.PENDING))
        assertEquals(ScrobAuth.NOT_PAIRED, row(held = 0, r = noToken, bonds = true, bond = ScrobAuth.Bond.REFUSED))
        assertEquals(ScrobAuth.NOT_SENT, row(held = 0, r = noToken, bonds = true, bond = ScrobAuth.Bond.UNANSWERED))
        assertEquals(ScrobAuth.NOT_SENT, row(held = 0, r = noToken, bonds = true))
        assertEquals(ScrobAuth.NOT_SENT, row(r = ran(ScrobAuth.Answer.NOT_ALLOWED), bonds = true))
        assertEquals(ScrobAuth.NOT_PAIRED, row(held = 0, r = ran(ScrobAuth.Answer.REFUSED), bonds = true, bond = ScrobAuth.Bond.PENDING))
        assertEquals(ScrobAuth.ON_THE_DAP, row(bonds = true))
    }

    @Test
    fun theRowTakesTheFirstRuleThatHolds() {
        val noToken = ScrobAuth.Run().apply { this.noToken = true }
        assertEquals(ScrobAuth.NOT_IN_THIS_BUILD, row(ScrobWanted(3, listOf(listenBrainz), heldBack = true), r = noToken))
        assertEquals(ScrobAuth.OFF, row(none, held = 0, r = noToken))
        assertEquals(ScrobAuth.NOT_PAIRED, row(r = ran(ScrobAuth.Answer.REFUSED).apply { this.noToken = true }))
        assertEquals(ScrobAuth.NOT_PAIRED, row(none, held = 5, r = ran(ScrobAuth.Answer.REFUSED)))
        assertEquals(ScrobAuth.ALLOW, row(held = 0, r = noToken))
        assertEquals(ScrobAuth.ALLOW, row(none, held = 5, r = noToken))
        assertEquals(ScrobAuth.ALLOW, row(r = ran(ScrobAuth.Answer.NOT_ALLOWED)))
        assertEquals(ScrobAuth.CLEARING, row(none, held = 5, flying = ScrobAuth.Form.CLEAR))
        assertEquals(ScrobAuth.CLEARING, row(none, held = 5, r = ran(ScrobAuth.Answer.BUSY)))
        assertEquals(ScrobAuth.NOT_SENT, row(none, held = 5, r = ran(ScrobAuth.Answer.NOT_SENT)))
        assertEquals(ScrobAuth.CLEARING, row(none, held = 5, r = ran(null)))
        assertEquals(ScrobAuth.WAITING, row(held = 0, flying = ScrobAuth.Form.FULL))
        assertEquals(ScrobAuth.WAITING, row(r = ran(ScrobAuth.Answer.STALE)))
        assertEquals(ScrobAuth.NOT_SENT, row(r = ran(ScrobAuth.Answer.NOT_SENT)))
        assertEquals(ScrobAuth.ON_THE_DAP, row())
    }

    @Test
    fun aSetTheUnitDoesNotHoldReadsWaitingAndNoLoginsWhileTheUnitHoldsOneReadsClearingOrAllowWithNoToken() {
        assertEquals(ScrobAuth.WAITING, row(held = 4))
        assertEquals(ScrobAuth.WAITING, row(held = 0))
        assertEquals(ScrobAuth.WAITING, row(held = 0, rev = 0))
        assertEquals(ScrobAuth.CLEARING, row(none, held = 4))
        assertEquals(ScrobAuth.CLEARING, row(none, held = 4, r = ran(null)))
        assertEquals(ScrobAuth.ALLOW, row(none, held = 4, r = ScrobAuth.Run().apply { noToken = true }))
    }

    @Test
    fun aRefusedBitOrAServiceWithNoRecordReadsPhoneSendsForTheWholeSet() {
        assertEquals(ScrobAuth.PHONE_SENDS, row(refused = 1))
        assertEquals(ScrobAuth.PHONE_SENDS, row(refused = 2))
        assertEquals(ScrobAuth.PHONE_SENDS, row(ScrobWanted(3, listOf(lastFm))))
        assertEquals(ScrobAuth.PHONE_SENDS, row(ScrobWanted(3, listOf(listenBrainz))))
        assertEquals(ScrobAuth.ON_THE_DAP, row(ScrobWanted(2, listOf(listenBrainz))))
        assertEquals(2, ScrobAuth.shownRefused(5, 2, 5))
        assertEquals(0, ScrobAuth.shownRefused(4, 2, 5))
        assertEquals(0, ScrobAuth.shownRefused(0, 2, 0))
    }

    @Test
    fun aParkedBitFromABit54UnitReadsPhoneSendsWithItsWordAndFromAnyOtherUnitNeitherIsRead() {
        val about = Groups.mask("about")
        assertEquals(ScrobAuth.PHONE_SENDS, row(parked = 1))
        assertEquals(ScrobAuth.PHONE_SENDS, row(parked = 2))
        assertEquals(ScrobAuth.WAITING, row(held = 4, parked = 1))
        val unit = device(23, unit = Groups.all or about, app = Groups.all or about, held = 5, parked = 1, word = "on (stopped)")
        assertEquals(1, ScrobAuth.parked(unit))
        assertEquals("on (stopped)", unit.scrobWord)
        val noBit = device(23, unit = Groups.all and about.inv(), app = Groups.all or about, held = 5, parked = 1, word = "on (stopped)")
        val noClaim = device(23, unit = Groups.all or about, app = Groups.all and about.inv(), held = 5, parked = 1, word = "on (stopped)")
        for (d in listOf(noBit, noClaim)) {
            assertEquals(0, ScrobAuth.parked(d))
            assertNull(d.scrobWord)
        }
    }

    @Test
    fun signingOutOfOneSendsAFullSetWithoutItAndOfBothTheClear() {
        val lbOut = ScrobWanted(3, listOf(lastFm))
        assertNotEquals(both.sum, lbOut.sum)
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(lbOut, 5, 6, ScrobAuth.Run()))
        val f = sent(ScrobAuth.Form.FULL, 6, lbOut)
        assertEquals(3, f.int(Tags.ScrobAuthMsg.enabled))
        assertEquals(listOf(Enums.ScrobService.lastfm), f.nodes(Tags.ScrobAuthMsg.auth).map { AuthRecord.from(it).service })
        val out = ScrobWanted(3, emptyList())
        assertTrue(out.empty)
        assertEquals(ScrobAuth.Form.CLEAR, ScrobAuth.form(out, 6, 7, ScrobAuth.Run()))
    }

    @Test
    fun aHeldBackSetSendsNothingNotEvenTheClear() {
        val held = ScrobWanted(3, listOf(listenBrainz), heldBack = true)
        assertNull(ScrobAuth.form(held, 0, 5, ScrobAuth.Run()))
        assertNull(ScrobAuth.form(ScrobWanted(1, emptyList(), heldBack = true), 5, 6, ScrobAuth.Run()))
        assertEquals(ScrobAuth.Form.FULL, ScrobAuth.form(ScrobWanted(2, listOf(listenBrainz)), 0, 5, ScrobAuth.Run()))
    }

    @Test
    fun theGateIsMinor22AndBit43OnBothSides() {
        val bit = Groups.mask("scrobWifi")
        assertFalse(ScrobAuth.gate(device(21)))
        assertTrue(ScrobAuth.gate(device(22)))
        assertTrue(ScrobAuth.gate(device(23)))
        assertFalse(ScrobAuth.gate(device(22, unit = Groups.all and bit.inv())))
        assertFalse(ScrobAuth.gate(device(22, app = Groups.all and bit.inv())))
        assertFalse(ScrobAuth.gate(DeviceState()))
        assertEquals(7L, ScrobAuth.held(device(held = 7)))
        assertEquals(0L, ScrobAuth.held(device()))
        assertEquals(2, ScrobAuth.refused(device(refused = 2)))
    }

    @Test
    fun aRevIsNeverZeroAndWrapsPastU32() {
        val rolls = ArrayDeque(listOf(0L, 1L shl 32, -1L))
        assertEquals(0xFFFFFFFFL, ScrobAuth.next(0) { rolls.removeFirst() })
        assertEquals(6L, ScrobAuth.next(5) { error("no roll") })
        assertEquals(1L, ScrobAuth.next(0xFFFFFFFFL) { error("no roll") })
    }

    @Test
    fun theSumMovesWithEitherRecordOrTheMaskAndHoldsForTheSameSet() {
        assertEquals(both.sum, ScrobWanted(3, listOf(ScrobLogin(Enums.ScrobService.lastfm, "u", "sk", "k", "s"), ScrobLogin(Enums.ScrobService.listenbrainz, "v", "t"))).sum)
        assertNotEquals(both.sum, ScrobWanted(3, listOf(lastFm, ScrobLogin(Enums.ScrobService.listenbrainz, "v", "t2"))).sum)
        assertNotEquals(both.sum, ScrobWanted(3, listOf(ScrobLogin(Enums.ScrobService.lastfm, "u", "sk2", "k", "s"), listenBrainz)).sum)
        assertNotEquals(both.sum, ScrobWanted(3, listOf(ScrobLogin(Enums.ScrobService.lastfm, "u", "sk", "k2", "s"), listenBrainz)).sum)
        assertNotEquals(ScrobWanted(3, emptyList()).sum, none.sum)
        assertEquals(64, none.sum.length)
    }

    @Test
    fun aLoginAndASetPrintNoUserKeyOrToken() {
        assertEquals("ScrobLogin(service=1)", lastFm.toString())
        assertEquals("ScrobLogin(service=2)", listenBrainz.toString())
        assertEquals("ScrobWanted(enabled=3, logins=2)", both.toString())
    }
}
