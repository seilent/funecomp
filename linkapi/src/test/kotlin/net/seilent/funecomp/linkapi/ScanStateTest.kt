package net.seilent.funecomp.linkapi

import net.seilent.funecomp.proto.Live
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.api.ScanProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanStateTest {
    @Test
    fun theFirstIndexLastsWhileTheStatesCarryTheirFoundCount() {
        val r = Rig()
        r.port.hello()
        r.port.push(Msg.LIVE, Live(1, "rescan=SCANNING\n").encode())
        assertFalse(r.library.state.value.first)
        r.port.state(State(scanFound = 0))
        assertTrue(r.library.state.value.first)
        r.port.state(State(scanFound = 40))
        assertEquals(ScanProgress(true, 40, false), r.library.scan.value)
        r.port.state(State(snapRev = 2))
        assertFalse(r.library.state.value.first)
        assertTrue(r.library.scan.value.running)
    }
}
