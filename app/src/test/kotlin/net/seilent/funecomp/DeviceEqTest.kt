package net.seilent.funecomp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.proto.EqSlot
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.state.EqStage
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.DeviceEq
import net.seilent.funecomp.ui.eqPivots
import net.seilent.funekit.screens.eq.EqKind
import net.seilent.funekit.screens.eq.EqOutcome
import net.seilent.funekit.screens.eq.EqPivot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceEqTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private class Held(private val c: SimControl) : Control by c {
        private val waiting = ArrayList<Pair<() -> Unit, (Int?) -> Unit>>()

        override fun eqSet(slot: String, key: String?, ints: Profile?, mode: Int?, graphicKey: String?, gains: List<GraphicBand>?, on: Boolean?, done: (Int?) -> Unit) {
            waiting += { c.eqSet(slot, key, ints, mode, graphicKey, gains, on, done) } to done
        }

        fun pass() = waiting.removeAt(0).first()

        fun answer(code: Int) = waiting.removeAt(0).second(code)
    }

    private class Answers(c: SimControl, private val code: Int?) : Control by c {
        override fun eqSet(slot: String, key: String?, ints: Profile?, mode: Int?, graphicKey: String?, gains: List<GraphicBand>?, on: Boolean?, done: (Int?) -> Unit) = done(code)

        override fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int?, gains: List<GraphicBand>?, done: (Int?, String?) -> Unit) = done(code, null)
    }

    private fun <T> later(block: suspend () -> T): Deferred<T> = scope.async(start = CoroutineStart.UNDISPATCHED) { block() }

    private fun <T> Deferred<T>.got(): T {
        assertTrue("the send answered", isCompleted)
        return runBlocking { await() }
    }

    private fun custom(): SimControl = SimControl("v1").also { it.eqSet(HP, key = CUSTOM) }

    private fun rows(c: SimControl, control: Control = c, stage: EqStage = EqStage.USER): DeviceEq = DeviceEq({ c.device }, control, stage, { false }) {}

    private fun pivot(eq: DeviceEq, slot: String): EqPivot = eq.pivots.value.first { it.slot == slot }

    private fun mirrored(c: SimControl): Int = c.device.eq.getValue(HP).ints!!.preamp10

    @Test
    fun anUnansweredSendShowsInThePivotsAndLeavesAtItsReply() {
        val c = custom()
        val held = Held(c)
        val eq = rows(c, held)
        val was = mirrored(c)
        val want = if (was == PREAMP) PREAMP - STEP else PREAMP
        val refused = later { eq.preamp(HP, want) }
        assertEquals("the unanswered send shows", want, pivot(eq, HP).preamp10)
        assertEquals("premise: the mirror holds the old value", was, mirrored(c))
        held.answer(Err.badValue)
        assertEquals(EqOutcome.Refused, refused.got())
        assertEquals("a refused send leaves and the mirror shows", was, pivot(eq, HP).preamp10)
        val done = later { eq.preamp(HP, want) }
        held.pass()
        assertEquals(EqOutcome.Done, done.got())
        assertEquals("premise: the device pushed the value before its reply", want, mirrored(c))
        assertEquals("a done send leaves with the mirror holding it", want, pivot(eq, HP).preamp10)
    }

    @Test
    fun aStaleReplyDropsTheSendAndAnswersStale() {
        val c = custom()
        val held = Held(c)
        val eq = rows(c, held)
        val was = mirrored(c)
        val stale = later { eq.preamp(HP, if (was == PREAMP) PREAMP - STEP else PREAMP) }
        held.answer(Err.staleRev)
        assertEquals(EqOutcome.Stale, stale.got())
        assertEquals("the rows come again from the mirror", was, pivot(eq, HP).preamp10)
    }

    @Test
    fun aSendForTheOldTargetNeverShowsOverTheNewOnesMirror() {
        val c = SimControl("v1").also { it.eqHeadset(HEADSET) }
        val held = Held(c)
        val eq = rows(c, held, EqStage.CORRECTION)
        fun on(): String = pivot(eq, EqSlots.EAR_BLUETOOTH).rows.first { it.kind == EqKind.On }.value
        val mirror = on()
        val sent = if (mirror == ON) OFF else ON
        later { eq.on(EqSlots.EAR_BLUETOOTH, sent == ON) }
        assertEquals("premise: the send shows over its own target", sent, on())
        c.eqHeadset(OTHER)
        assertEquals("the new target's mirror shows", mirror, on())
    }

    @Test
    fun twoLabelsAlikeTakeTheirSlotKeys() {
        val c = SimControl("v1")
        val d = c.device.copy(hello = c.device.hello!!.copy(eqSlots = listOf(EqSlot(USB_A, USB), EqSlot(USB_B, USB.uppercase()))))
        assertEquals(listOf(USB_A, USB_B), eqPivots(d, listOf(USB_A, USB_B)))
    }

    @Test
    fun aLabelEqualToAnotherSlotsKeyTakesItsOwnSlotKey() {
        val c = SimControl("v1")
        val d = c.device.copy(hello = c.device.hello!!.copy(eqSlots = listOf(EqSlot(USB_A, USB_B), EqSlot(USB_B, USB))))
        assertEquals(listOf(USB_A, USB), eqPivots(d, listOf(USB_A, USB_B)))
    }

    @Test
    fun eachCodeTakesItsOutcome() {
        val c = custom()
        fun set(code: Int?) = runBlocking { rows(c, Answers(c, code)).on(HP, false) }
        fun save(code: Int?) = runBlocking { rows(c, Answers(c, code)).save(HP) }.also { assertEquals("", it.name) }.outcome
        fun rename(code: Int?) = runBlocking { rows(c, Answers(c, code)).rename(HP, CUSTOM, NAME) }
        assertEquals(listOf(EqOutcome.Done, EqOutcome.Stale, EqOutcome.Refused, EqOutcome.Refused, EqOutcome.Refused), listOf(null, Err.staleRev, Err.noSpace, Err.badValue, -1).map(::set))
        assertEquals(listOf(EqOutcome.Done, EqOutcome.Stale, EqOutcome.NoSpace, EqOutcome.Failed, EqOutcome.Failed, EqOutcome.Failed), listOf(null, Err.staleRev, Err.noSpace, Err.exists, Err.badValue, -1).map(::save))
        assertEquals(listOf(EqOutcome.NameTaken, EqOutcome.NameNotAllowed, EqOutcome.Failed), listOf(Err.exists, Err.badValue, -1).map(::rename))
    }

    private companion object {
        const val HP = EqSlots.HEADPHONES
        const val CUSTOM = "custom"
        const val PREAMP = -30
        const val STEP = 10
        const val ON = "on"
        const val OFF = "off"
        const val HEADSET = "WH-1000XM4"
        const val OTHER = "HD 650"
        const val USB = "usb"
        const val USB_A = "usba"
        const val USB_B = "usbb"
        const val NAME = "warm"
    }
}
