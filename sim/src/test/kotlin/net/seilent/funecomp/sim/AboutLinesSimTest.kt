package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.AboutLine
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutLinesSimTest {
    private class Sink : Out {
        override fun push(type: Int, payload: ByteArray) {}
    }

    private val noBit = Groups.all and (1L shl Feature.about).inv()
    private val card = AboutLine("card", "165.9 gb free of 244.8 gb", false)

    private fun device(vararg faults: String, board: String = "v1", minor: Int = Proto.minor) = Device(Options(Board.of(board), Faults(faults.toList()), minor = minor), Library.synthetic()) { 1000L }

    private fun link(d: Device, features: Long = Groups.all) = Sink().also { d.linked(it, features, "phone") }

    private fun state(d: Device, out: Out) = State.from(Node.decode("STATE", d.state(out = out)))

    @Test
    fun aBit54PeerGetsTheFixedLinesInTheHelloAndTheLiveLinesAndTheWordInEveryState() {
        val d = device()
        val out = link(d)
        assertEquals(listOf(AboutLine("fune sim.v1", "", true), AboutLine("seilent", "", true), AboutLine("/usr/bin/funeos", "", true)), d.helloReply(out).aboutLines)
        val s = state(d, out)
        assertEquals(listOf(card), s.aboutLines)
        assertEquals("no apps", s.appsWord)
    }

    @Test
    fun aPeerWithoutBit54AndAnOlderUnitGetNone() {
        val d = device("adb-off", "apps=TIDAL")
        val plain = link(d, noBit)
        assertTrue(d.helloReply(plain).aboutLines.isEmpty())
        assertTrue(state(d, plain).aboutLines.isEmpty())
        assertNull(state(d, plain).appsWord)
        for (minor in listOf(22, 21)) {
            val old = device("adb-off", "apps=TIDAL", minor = minor)
            val out = link(old)
            assertEquals(0L, old.helloReply(out).features and (1L shl Feature.about))
            assertTrue(old.helloReply(out).aboutLines.isEmpty())
            assertTrue(state(old, out).aboutLines.isEmpty())
            assertNull(state(old, out).appsWord)
        }
    }

    @Test
    fun outputShowsOnlyWhilePlayingAndAdbAndGpuOnlyUnderTheirFaults() {
        val d = device()
        val out = link(d)
        assertEquals(listOf("card"), state(d, out).aboutLines.map { it.title })
        assertTrue(d.request(Msg.TRANSPORT, Node.decode("TRANSPORT", Req.transport(Enums.TransportCmd.play)), out) is Answer.Ok)
        assertEquals(listOf(card, AboutLine("output", "44100 S16_LE", false)), state(d, out).aboutLines)
        val faulted = device("gpu-off", "adb-off")
        assertEquals(listOf(card, AboutLine("gpu", "off", false), AboutLine("adb", "off", false)), state(faulted, link(faulted)).aboutLines)
    }

    @Test
    fun theAppsWordNamesTheInstalledAppsInLowerCaseInTheirOrderAndNoneOnAUnitWithoutWifi() {
        val d = device("apps=TIDAL+Qobuz")
        assertEquals("tidal qobuz", state(d, link(d)).appsWord)
        val ap80 = device("apps=TIDAL", board = "ap80")
        val out = link(ap80)
        assertNull(state(ap80, out).appsWord)
        assertEquals(0L, ap80.helloReply(out).features and Groups.mask("appPkg"))
        assertEquals(Groups.mask("appPkg"), d.helloReply(link(d)).features and Groups.mask("appPkg"))
        assertEquals(listOf(card), state(ap80, out).aboutLines)
    }
}
