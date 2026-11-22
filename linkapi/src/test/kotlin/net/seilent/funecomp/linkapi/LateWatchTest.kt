package net.seilent.funecomp.linkapi

import net.seilent.funecomp.proto.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LateWatchTest {
    private val port = FakePort()
    private val core = LinkCore(port, FakePort.direct)

    @Test
    fun aPlayerAndAVolumeMadeAfterTheStateHearIt() {
        port.hello()
        port.state(State(track = 11, playing = false, volumePct = 40))
        val player = LinkPlayer(core)
        val volume = LinkVolume(core)
        assertEquals(11L, player.state.value.track)
        assertEquals(40, volume.percent())
    }

    @Test
    fun aPlayerMadeAfterACloseHearsNoStateOfTheClosedSession() {
        port.hello()
        port.state(State(track = 11, playing = false))
        port.close()
        assertNull(LinkPlayer(core).state.value.track)
    }

    @Test
    fun aPlayerMadeAfterANewHelloHearsNoStateOfTheOldSession() {
        port.hello()
        port.state(State(track = 11, playing = false))
        port.hello()
        assertNull(LinkPlayer(core).state.value.track)
    }
}
