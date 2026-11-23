package net.seilent.funecomp.linkapi

import net.seilent.funecomp.proto.State
import net.seilent.funekit.api.Anchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerStopTest {
    private val port = FakePort()
    private val core = LinkCore(port, FakePort.direct)
    private val player = LinkPlayer(core)

    private fun playing() {
        port.hello()
        port.state(State(track = 11, playing = true, positionMs = 5_000, durationMs = 200_000, queueRev = 3, slot = 1, slots = 4))
        assertEquals("premise: the session plays a track", 11L, player.state.value.track)
        assertTrue("premise: its position runs", player.state.value.anchor.running)
    }

    private fun cleared() {
        val s = player.state.value
        assertNull("no track", s.track)
        assertFalse("not playing", s.playing)
        assertEquals("no position", Anchor.NONE, s.anchor)
        assertEquals("no queue view", -1 to 0, s.index to s.queueSize)
    }

    @Test
    fun aStopWhileLiveClearsTheTrackTheQueueAndThePosition() {
        playing()
        port.stop()
        cleared()
    }

    @Test
    fun aStopAfterADropClearsWhatTheDropKept() {
        playing()
        port.close()
        assertEquals("premise: the drop keeps the track", 11L, player.state.value.track)
        port.stop()
        cleared()
    }

    @Test
    fun aDropAndReconnectKeepTheTrackPlayingAndTheRunningPositionUntilTheNextState() {
        playing()
        val held = player.state.value
        port.close()
        assertEquals("the drop keeps the player as the own model's unlinked() keeps playback", held, player.state.value)
        port.hello()
        assertEquals("the reconnect keeps it until its STATE", held, player.state.value)
        port.state(State(track = 12, playing = false, positionMs = 0, durationMs = 180_000, queueRev = 4, slot = 2, slots = 4))
        assertEquals("the reconnect's STATE restores the player", 12L, player.state.value.track)
        assertFalse(player.state.value.playing)
    }
}
