package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueSimTest {
    private class Sink : Out {
        val frames = ArrayList<Pair<Int, ByteArray>>()
        override fun push(type: Int, payload: ByteArray) {
            frames += type to payload
        }
    }

    private var t = 1000L

    private fun device() = Device(Options(Board.of("v1")), Library.main()) { t }

    private fun link(d: Device) = Sink().also { d.linked(it, Groups.all, "phone") }

    private fun req(d: Device, out: Out, type: Int, payload: ByteArray) = d.request(type, Node.decode(Msg.info.getValue(type).name, payload), out)

    private fun state(d: Device, out: Out) = State.from(Node.decode("STATE", d.state(out = out)))

    private fun code(a: Answer) = (a as? Answer.Fail)?.code

    private fun queue(d: Device, out: Sink): List<Long> {
        out.frames.clear()
        assertTrue(req(d, out, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.page, offset = 0, count = 500)) is Answer.Ok)
        return out.frames.filter { it.first == Msg.QUEUE }.flatMap { Queue.from(Node.decode("QUEUE", it.second)).items.mapNotNull { i -> i.track } }
    }

    private fun play(d: Device, out: Sink, ids: List<Long>, start: Long) = assertTrue(req(d, out, Msg.PLAY, Req.play(start = start, tracks = ids)) is Answer.Ok)

    private fun op(d: Device, out: Sink, cmd: Int, slot: Long? = null, to: Long? = null) = req(d, out, Msg.QUEUE_OP, Req.queueOp(cmd, state(d, out).queueRev, slot = slot, to = to))

    private fun shuffle(d: Device, out: Sink, on: Boolean) = assertTrue(req(d, out, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.shuffle, on = on)) is Answer.Ok)

    private fun transport(d: Device, out: Sink, cmd: Int) = assertTrue(req(d, out, Msg.TRANSPORT, Req.transport(cmd)) is Answer.Ok)

    private fun toTheEnd(d: Device, out: Sink, tracks: List<Track>) {
        play(d, out, tracks.map { it.id }, tracks.size - 1L)
        t += tracks.last().durationMs + 1
        d.tick(out)
        assertFalse(state(d, out).playing!!)
        assertEquals(tracks.size - 1L, state(d, out).slot)
    }

    @Test
    fun aPlayNextOfAQueuedSlotMovesItRightAfterTheCurrentOne() {
        val d = device()
        val out = link(d)
        val ids = d.lib.tracks.take(8).map { it.id }
        play(d, out, ids, 3)
        val rev = state(d, out).queueRev
        assertTrue(op(d, out, Enums.QueueCmd.playNext, slot = 6) is Answer.Ok)
        val first = queue(d, out)
        assertEquals(ids[6], first[4])
        assertEquals(3L, state(d, out).slot)
        assertEquals(rev!! + 1, state(d, out).queueRev)
        assertTrue(op(d, out, Enums.QueueCmd.playNext, slot = 1) is Answer.Ok)
        val second = queue(d, out)
        assertEquals(first[1], second[3])
        assertEquals(2L, state(d, out).slot)
        assertEquals(ids[3], state(d, out).library)
        val before = state(d, out).queueRev
        assertEquals(Err.badValue, code(op(d, out, Enums.QueueCmd.playNext, slot = 2)))
        assertEquals(Err.badValue, code(op(d, out, Enums.QueueCmd.playNext, slot = 3)))
        assertEquals(Err.badValue, code(op(d, out, Enums.QueueCmd.playNext, slot = 8)))
        assertEquals(second, queue(d, out))
        assertEquals(before, state(d, out).queueRev)
    }

    @Test
    fun aPlayAtKeepsTheQueueRev() {
        val d = device()
        val out = link(d)
        val ids = d.lib.tracks.take(4).map { it.id }
        play(d, out, ids, 0)
        val rev = state(d, out).queueRev
        assertTrue(op(d, out, Enums.QueueCmd.playAt, slot = 2) is Answer.Ok)
        assertEquals(2L, state(d, out).slot)
        assertEquals(rev, state(d, out).queueRev)
    }

    @Test
    fun aSeekAfterTheQueueEndedLeavesThePositionAtTheStart() {
        val d = device()
        val out = link(d)
        val track = d.lib.tracks.first()
        play(d, out, listOf(track.id), 0)
        t += track.durationMs + 1
        d.tick(out)
        assertFalse(state(d, out).playing!!)
        assertEquals(0L, state(d, out).positionMs)
        assertTrue(req(d, out, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.seek, seekMs = 10_000)) is Answer.Ok)
        assertEquals(0L, state(d, out).positionMs)
        assertTrue(req(d, out, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.play)) is Answer.Ok)
        assertTrue(req(d, out, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.seek, seekMs = 10_000)) is Answer.Ok)
        assertEquals(10_000L, state(d, out).positionMs)
    }

    @Test
    fun aPrevAfterTheQueueEndedPlaysTheTrackBefore() {
        val d = device()
        val out = link(d)
        toTheEnd(d, out, d.lib.tracks.take(3))
        transport(d, out, Enums.TransportCmd.pause)
        transport(d, out, Enums.TransportCmd.prev)
        val s = state(d, out)
        assertEquals(1L, s.slot)
        assertEquals(0L, s.positionMs)
        assertTrue(s.playing!!)
    }

    @Test
    fun aNextAfterTheQueueEndedDoesNothingOnRepeatOffAndPlaysTheFirstTrackOnRepeatAll() {
        val d = device()
        val out = link(d)
        toTheEnd(d, out, d.lib.tracks.take(3))
        transport(d, out, Enums.TransportCmd.next)
        assertEquals(2L, state(d, out).slot)
        assertFalse(state(d, out).playing!!)
        assertTrue(req(d, out, Msg.TRANSPORT, Req.transport(Enums.TransportCmd.repeat, repeat = Enums.Repeat.all)) is Answer.Ok)
        transport(d, out, Enums.TransportCmd.next)
        assertEquals(0L, state(d, out).slot)
        assertEquals(0L, state(d, out).positionMs)
        assertTrue(state(d, out).playing!!)
    }

    @Test
    fun aPlayNextAfterTheQueueEndedStartsANewQueuePausedAtItsFirstRow() {
        val d = device()
        val out = link(d)
        val tracks = d.lib.tracks.take(5)
        toTheEnd(d, out, tracks.take(3))
        val ids = tracks.drop(3).map { it.id }
        assertTrue(req(d, out, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.playNext, state(d, out).queueRev, tracks = ids)) is Answer.Ok)
        assertEquals(ids, queue(d, out))
        val s = state(d, out)
        assertEquals(0L, s.slot)
        assertEquals(0L, s.positionMs)
        assertFalse(s.playing!!)
        transport(d, out, Enums.TransportCmd.next)
        assertEquals(1L, state(d, out).slot)
        assertFalse(state(d, out).playing!!)
    }

    @Test
    fun aPlayNextIntoAClearedQueueStartsANewQueueAndNoQueueEnd() {
        val d = device()
        val out = link(d)
        play(d, out, d.lib.tracks.take(3).map { it.id }, 0)
        assertTrue(op(d, out, Enums.QueueCmd.clear) is Answer.Ok)
        val ids = d.lib.tracks.drop(3).take(2).map { it.id }
        assertTrue(req(d, out, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.playNext, state(d, out).queueRev, tracks = ids)) is Answer.Ok)
        assertEquals(ids, queue(d, out))
        transport(d, out, Enums.TransportCmd.next)
        assertEquals(1L, state(d, out).slot)
        assertFalse(state(d, out).playing!!)
    }

    @Test
    fun aNextOrAPrevOnAPausedQueueMovesAndStaysPaused() {
        val d = device()
        val out = link(d)
        play(d, out, d.lib.tracks.take(3).map { it.id }, 1)
        transport(d, out, Enums.TransportCmd.pause)
        transport(d, out, Enums.TransportCmd.next)
        assertEquals(2L, state(d, out).slot)
        assertFalse(state(d, out).playing!!)
        transport(d, out, Enums.TransportCmd.prev)
        assertEquals(1L, state(d, out).slot)
        assertFalse(state(d, out).playing!!)
    }

    @Test
    fun aLibraryShuffleAfterAClearPlaysSoAPausedNextStaysPaused() {
        val d = device()
        val out = link(d)
        play(d, out, d.lib.tracks.take(3).map { it.id }, 0)
        assertTrue(op(d, out, Enums.QueueCmd.clear) is Answer.Ok)
        assertTrue(req(d, out, Msg.ACTION, Req.action(Enums.ActionCmd.shuffleLibrary)) is Answer.Ok)
        assertTrue(state(d, out).playing!!)
        transport(d, out, Enums.TransportCmd.pause)
        transport(d, out, Enums.TransportCmd.next)
        assertEquals(1L, state(d, out).slot)
        assertFalse(state(d, out).playing!!)
    }

    @Test
    fun shuffleOnPutsTheCurrentFirstAndOffRestoresItsRow() {
        val d = device()
        val out = link(d)
        val ids = d.lib.tracks.take(8).map { it.id }
        play(d, out, ids, 2)
        val rev = state(d, out).queueRev!!
        shuffle(d, out, true)
        val on = queue(d, out)
        assertEquals(ids[2], on[0])
        assertEquals(ids.sorted(), on.sorted())
        assertEquals(0L to rev + 1, state(d, out).slot to state(d, out).queueRev)
        shuffle(d, out, true)
        assertEquals(rev + 1, state(d, out).queueRev)
        shuffle(d, out, false)
        assertEquals(ids, queue(d, out))
        assertEquals(2L to rev + 2, state(d, out).slot to state(d, out).queueRev)
    }

    @Test
    fun editsUnderShuffleKeepTheRowsTheOffRestores() {
        val d = device()
        val out = link(d)
        val ids = d.lib.tracks.take(6).map { it.id }
        val extra = d.lib.tracks[10].id
        play(d, out, ids, 1)
        shuffle(d, out, true)
        val on = queue(d, out)
        assertTrue(op(d, out, Enums.QueueCmd.remove, slot = 3) is Answer.Ok)
        assertTrue(req(d, out, Msg.QUEUE_OP, Req.queueOp(Enums.QueueCmd.playNext, state(d, out).queueRev, tracks = listOf(extra))) is Answer.Ok)
        assertEquals(listOf(ids[1], extra), queue(d, out).take(2))
        shuffle(d, out, false)
        val rows = ids.filter { it != on[3] }.toMutableList().apply { add(indexOf(ids[1]) + 1, extra) }
        assertEquals(rows, queue(d, out))
        assertEquals(ids[1], state(d, out).library)
    }

    @Test
    fun clearTurnsShuffleOff() {
        val d = device()
        val out = link(d)
        play(d, out, d.lib.tracks.take(4).map { it.id }, 0)
        shuffle(d, out, true)
        assertTrue(op(d, out, Enums.QueueCmd.clear) is Answer.Ok)
        assertFalse(state(d, out).shuffle!!)
        assertEquals(0L, state(d, out).slots)
    }
}
