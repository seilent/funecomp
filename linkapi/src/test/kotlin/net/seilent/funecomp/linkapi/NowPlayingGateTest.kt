package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class NowPlayingGateTest {
    @Test
    fun theFavoritesReadWaitsUntilNowPlayingIsShown() = runTest {
        val r = Rig()
        r.shown.value = false
        r.port.hello(snap = 3, lib = 7)
        runCurrent()
        val has = async { r.favorites.has(11) }
        runCurrent()
        assertTrue("no read while now playing is hidden", r.port.asks.isEmpty())
        assertFalse(has.isCompleted)
        r.shown.value = true
        runCurrent()
        r.answer(r.lib(), listOf(Rig.track(10), Rig.track(11)))
        runCurrent()
        assertTrue(has.await())
    }

    @Test
    fun theLyricsReadWaitsUntilNowPlayingIsShown() = runTest {
        val r = Rig()
        r.shown.value = false
        r.port.hello(snap = 3, lib = 7)
        r.port.state(State(track = 11, lyrics = true, lyricsCrc = 1))
        runCurrent()
        val sent = CountDownLatch(1)
        r.port.asked = { sent.countDown() }
        val got = async { r.lyrics.lyrics(11) }
        runCurrent()
        assertEquals("the read waits at the gate", 1, r.shown.subscriptionCount.value)
        assertTrue("no read while now playing is hidden", r.port.asks.isEmpty())
        r.shown.value = true
        runCurrent()
        assertTrue("now playing shown sends the read", sent.await(10, TimeUnit.SECONDS))
        r.port.one(Msg.LYR_GET).fail(Err.notFound)
        assertNull(got.await())
    }
}
