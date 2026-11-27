package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.QueueOpReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddCountTest {
    private fun TestScope.started(): Rig = Rig().also {
        it.port.hello(snap = 3, lib = 7)
        runCurrent()
    }

    private fun TestScope.added(r: Rig, cmd: Int, add: suspend () -> Int, answer: (FakePort.Ask) -> Unit): Int {
        val done = async { add() }
        runCurrent()
        val ask = r.port.one(Msg.QUEUE_OP)
        assertEquals(cmd, ask.body.int(Tags.QueueOp.cmd))
        answer(ask)
        runCurrent()
        check(done.isCompleted) { "no answer" }
        return done.getCompleted()
    }

    @Test
    fun anAddAnswersTheReplysCountAReplyWithNoCountTheIdsSentAndARefusalNothing() = runTest {
        val r = started()
        val ids = listOf(10L, 11L, 12L)
        assertEquals(2, added(r, Enums.QueueCmd.add, { r.player.enqueue(ids) }) { it.ok(QueueOpReply(2, 4).encode()) })
        assertEquals(3, added(r, Enums.QueueCmd.playNext, { r.player.playNext(ids) }) { it.ok() })
        assertEquals(0, added(r, Enums.QueueCmd.add, { r.player.enqueue(ids) }) { it.fail(Err.badValue) })
    }
}
