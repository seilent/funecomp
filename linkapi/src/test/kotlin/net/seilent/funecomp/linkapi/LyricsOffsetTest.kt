package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.LyrOffsetReply
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsOffsetTest {
    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    @Test
    fun setsWhileOneIsInFlightGoOutAsOneSendOfTheLatest() = runTest {
        val r = started()
        val a = async { r.lyrics.setOffset(5, 100) }
        runCurrent()
        val b = async { r.lyrics.setOffset(5, 200) }
        val c = async { r.lyrics.setOffset(5, 300) }
        runCurrent()
        val first = r.port.one(Msg.LYR_OFFSET)
        assertEquals(100, first.body.int(Tags.LyrOffset.ms))
        first.ok(LyrOffsetReply(100).encode())
        runCurrent()
        val second = r.port.one(Msg.LYR_OFFSET)
        assertEquals(300, second.body.int(Tags.LyrOffset.ms))
        second.ok(LyrOffsetReply(300).encode())
        runCurrent()
        a.await()
        b.await()
        c.await()
        assertEquals(300, r.lyrics.offsetMs(5))
        assertEquals(2, r.port.asks.size)
    }

    @Test
    fun aReadAsksOnceAndAStateMoveWhileIdleAsksAgain() = runTest {
        val r = started()
        val read = async { r.lyrics.offsetMs(5) }
        runCurrent()
        val ask = r.port.one(Msg.LYR_OFFSET)
        assertNull(ask.body.int(Tags.LyrOffset.ms))
        ask.ok(LyrOffsetReply(-500).encode())
        runCurrent()
        assertEquals(-500, read.await())
        assertEquals(-500, r.lyrics.offsetMs(5))
        r.port.state(State(track = 5, lyrics = true, lyricsOffsetMs = 250))
        val again = async { r.lyrics.offsetMs(5) }
        runCurrent()
        r.port.one(Msg.LYR_OFFSET).ok(LyrOffsetReply(250).encode())
        runCurrent()
        assertEquals(250, again.await())
        assertEquals(2, r.port.asks.size)
    }
}
