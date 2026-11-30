package net.seilent.funecomp

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.BindAskReply
import net.seilent.funecomp.proto.ErrorReply
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.LibDeleteReply
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibDelete
import net.seilent.funekit.screens.music.overlay.ALBUM_NOT_DELETED
import net.seilent.funekit.screens.music.overlay.DeleteDone
import net.seilent.funekit.screens.music.overlay.SONG_NOT_DELETED
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executor

class LibDeletesTest {
    private class Sent(val session: Any?, val type: Int, val payload: ByteArray, val timeoutMs: Long, val done: (Session.Result) -> Unit) {
        val name: String get() = Msg.info.getValue(type).name
    }

    private val key = "rfcomm:AA:BB:CC:00:00:01"
    private val session = Any()
    private val token = ByteArray(16) { (it + 3).toByte() }
    private var now = 1_000L
    private val sent = ArrayList<Sent>()
    private var asked = 0
    private var device = DeviceState().withHello(hello(), Groups.all)
    private val request = BindAsk.Request { s, type, payload, timeoutMs, done -> sent += Sent(s, type, payload, timeoutMs, done) }
    private val deletes = LibDeletes(Executor { it.run() }, request, BindAsk(request), { device }, { it() })

    private fun hello(snap: Long = 4, minor: Int = 18) = HelloReply(1, minor, "v1", "t", 240, 320, 240, 320, 16384, 30_000, 5_000, Groups.all, 1, 1, snap, bootId = 77)

    private fun song() = LibDelete.ask(device, LibRow("Raspberry Beret", 1, 201, "201"), false, key, session)!!

    private fun album() = LibDelete.ask(device, LibRow("Windswept Adan", 4, 301, "301", artist = "Ichiko Aoba"), true, key, session)!!

    private fun tap() = Tap(now) { now }

    private fun LibDeletes.act(ask: DeleteAsk): Deferred<DeleteDone> = delete(ask, tap()) { asked++ }

    private fun Deferred<DeleteDone>.ended(): DeleteDone {
        assertTrue("the act ended", isCompleted)
        return runBlocking { await() }
    }

    private fun ok(type: String, body: ByteArray) = Session.Result.Ok(Node.decode("$type.reply", body))

    private fun fail(code: Int, text: String) = Session.Result.Failed(ErrorReply(code, text))

    private fun snapTo(snap: Long) {
        device = device.withState(State(snapRev = snap, libRev = 1), now)
    }

    @Before
    fun setUp() = BindTokens.reset()

    @After
    fun tearDown() = BindTokens.reset()

    @Test
    fun bothMessagesWaitTheDeleteBoundAndASessionTimeout() {
        val d = deletes.act(song())
        assertEquals("BIND_ASK", sent.single().name)
        assertEquals(100_000L, sent.single().timeoutMs)
        sent.single().done(ok("BIND_ASK", BindAskReply(token).encode()))
        assertEquals("LIB_DELETE", sent[1].name)
        assertEquals(100_000L, sent[1].timeoutMs)
        assertTrue(sent.all { it.session === session })
        assertFalse(d.isCompleted)
        sent[1].done(ok("LIB_DELETE", LibDeleteReply(1, 0).encode()))
        assertEquals(DeleteDone.Done, d.ended())
    }

    @Test
    fun aBindAskShowsTheConfirmToastBelowMinor23AndNoneFromIt() {
        for ((minor, toasts) in listOf(22 to 1, 23 to 0)) {
            device = DeviceState().withHello(hello(minor = minor), Groups.all)
            asked = 0
            val d = deletes.act(song())
            assertEquals("BIND_ASK", sent.last().name)
            assertEquals("$minor", toasts, asked)
            sent.last().done(fail(Err.busy, "busy"))
            assertEquals(DeleteDone.Words(SONG_NOT_DELETED, Apps.BUSY_STOP), d.ended())
        }
    }

    @Test
    fun oneDeleteAtATimeAndTheSecondIsRefused() {
        BindTokens.put(key, token)
        val first = deletes.act(song())
        val second = deletes.act(album())
        assertEquals(listOf("LIB_DELETE"), sent.map { it.name })
        assertTrue(deletes.waiting)
        assertFalse(first.isCompleted)
        assertEquals(DeleteDone.Refused, second.ended())
    }

    @Test
    fun theAnswersEndTheActInTheirOutcomes() {
        val cases = listOf(
            song() to ok("LIB_DELETE", LibDeleteReply(1, 0).encode()) to DeleteDone.Done,
            album() to ok("LIB_DELETE", LibDeleteReply(4, 0).encode()) to DeleteDone.Done,
            album() to ok("LIB_DELETE", LibDeleteReply(3, 1).encode()) to DeleteDone.Partly(1),
            album() to ok("LIB_DELETE", LibDeleteReply(0, 4).encode()) to DeleteDone.Refused,
            song() to ok("LIB_DELETE", LibDeleteReply(0, 1).encode()) to DeleteDone.Refused,
            album() to fail(Err.refused, "part of a cue image") to DeleteDone.Cue,
            album() to fail(Err.readOnly, "card is read only") to DeleteDone.ReadOnly,
            song() to fail(Err.noCard, "card not available") to DeleteDone.NoCard,
            song() to Session.Result.Timeout to DeleteDone.Words(SONG_NOT_DELETED, Apps.NO_ANSWER),
            album() to Session.Result.Closed to DeleteDone.Words(ALBUM_NOT_DELETED, Apps.NO_ANSWER),
        )
        for ((pair, want) in cases) {
            val (ask, r) = pair
            BindTokens.put(key, token)
            val d = deletes.act(ask)
            sent.last().done(r)
            assertEquals("$r", want, d.ended())
            assertFalse(deletes.waiting)
        }
        assertEquals(cases.size, sent.count { it.name == "LIB_DELETE" })
        assertEquals(0, asked)
    }

    @Test
    fun theOtherAnswersAreRefused() {
        BindTokens.put(key, token)
        val refused = listOf(
            fail(Err.refused, "refused"), fail(Err.staleRev, "library changed"), fail(Err.busy, "delete waiting"), fail(Err.notFound, "not found"),
            fail(Err.badValue, "bad value"), fail(Err.noLibrary, "no library"), fail(Err.unknown, "unknown"), Session.Result.NotReady, Session.Result.Unsupported,
        )
        for (r in refused) {
            val d = deletes.act(song())
            sent.last().done(r)
            assertEquals("$r", DeleteDone.Refused, d.ended())
        }
        assertEquals(refused.size, sent.count { it.name == "LIB_DELETE" })
    }

    @Test
    fun aNotAllowedDropsTheTokenAsksOnceAndASecondOneIsRefusedWithNoMoreAsks() {
        BindTokens.put(key, token)
        val d = deletes.act(song())
        sent.last().done(fail(Err.refused, "not allowed"))
        assertNull(BindTokens.get(key))
        assertEquals("BIND_ASK", sent.last().name)
        assertEquals(1, asked)
        assertFalse("a not allowed is no end", d.isCompleted)
        val fresh = ByteArray(16) { (it + 9).toByte() }
        sent.last().done(ok("BIND_ASK", BindAskReply(fresh).encode()))
        assertEquals("LIB_DELETE", sent.last().name)
        assertTrue(fresh.contentEquals(Node.decode("LIB_DELETE", sent.last().payload).bytes(Tags.LibDelete.bindToken)))
        sent.last().done(fail(Err.refused, "not allowed"))
        assertEquals(listOf("LIB_DELETE", "BIND_ASK", "LIB_DELETE"), sent.map { it.name })
        assertEquals(DeleteDone.Refused, d.ended())
        assertEquals(1, asked)
        assertFalse(deletes.waiting)
    }

    @Test
    fun theBindAskEndsAreWordsWithTheirLines() {
        val cases = listOf(
            fail(Err.busy, "screen off") to LibDeletes.WAKE,
            fail(Err.refused, "declined") to Apps.DECLINED,
            fail(Err.busy, "busy") to Apps.BUSY_STOP,
            Session.Result.Timeout to Apps.NO_ANSWER,
            Session.Result.Closed to Apps.NO_ANSWER,
        )
        for ((r, line) in cases) {
            sent.clear()
            val d = deletes.act(song())
            assertEquals("BIND_ASK", sent.single().name)
            sent.single().done(r)
            assertEquals("$r", DeleteDone.Words(SONG_NOT_DELETED, line), d.ended())
            assertEquals(listOf("BIND_ASK"), sent.map { it.name })
        }
        assertEquals(cases.size, asked)
    }

    @Test
    fun aBindReplyWithAShortTokenIsRefusedAndSendsNoDelete() {
        val d = deletes.act(song())
        sent.last().done(ok("BIND_ASK", BindAskReply(ByteArray(15)).encode()))
        assertEquals(listOf("BIND_ASK"), sent.map { it.name })
        assertEquals(DeleteDone.Refused, d.ended())
        assertFalse(deletes.waiting)
    }

    @Test
    fun aDeleteGoneStaleOnTheQueueIsRefusedAndSendsNothing() {
        val queued = ArrayList<Runnable>()
        val d = LibDeletes({ queued += it }, request, BindAsk(request), { device }, { it() })
        BindTokens.put(key, token)
        val done = d.act(song())
        snapTo(5)
        queued.forEach { it.run() }
        assertTrue(sent.isEmpty())
        assertEquals(DeleteDone.Refused, done.ended())
        assertFalse(d.waiting)
    }

    @Test
    fun aDownCardAtThePickIsNoCardAndSendsNothing() {
        BindTokens.put(key, token)
        device = device.withState(State(snapRev = 4, libRev = 1, card = Enums.Card.busy), now)
        val d = deletes.act(song())
        assertTrue(sent.isEmpty())
        assertEquals(DeleteDone.NoCard, d.ended())
    }

    @Test
    fun anAllowSendsTheDeleteAndItsAnswerEndsTheAct() {
        val d = deletes.act(song())
        assertEquals(1, asked)
        sent.last().done(ok("BIND_ASK", BindAskReply(token).encode()))
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent.map { it.name })
        assertFalse(d.isCompleted)
        sent.last().done(ok("LIB_DELETE", LibDeleteReply(0, 1).encode()))
        assertEquals(DeleteDone.Refused, d.ended())
        assertEquals(1, asked)
        assertFalse(deletes.waiting)
    }

    @Test
    fun aSendThatThrowsIsRefusedClearsTheMarkAndAsksNothing() {
        val throwing = BindAsk.Request { _, type, _, _, _ -> if (type == Msg.LIB_DELETE) throw IllegalStateException("closed") }
        val d = LibDeletes(Executor { it.run() }, throwing, BindAsk(throwing), { device }, { it() })
        BindTokens.put(key, token)
        val done = d.act(song())
        assertFalse(d.waiting)
        assertEquals(DeleteDone.Refused, done.ended())
        assertEquals(0, asked)
        assertTrue(token.contentEquals(BindTokens.get(key)))
    }

    @Test
    fun anAllowWhileAnotherDeleteIsInFlightIsRefusedAndSendsNoSecond() {
        val first = deletes.act(song())
        assertEquals("BIND_ASK", sent.single().name)
        BindTokens.put(key, token)
        val second = deletes.act(album())
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent.map { it.name })
        sent[0].done(ok("BIND_ASK", BindAskReply(token).encode()))
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent.map { it.name })
        assertEquals(DeleteDone.Refused, first.ended())
        assertFalse(second.isCompleted)
        assertTrue(deletes.waiting)
    }

    @Test
    fun anAllowWhoseTokenIsGoneByTheSendIsRefusedAndSendsNothing() {
        val queued = ArrayList<Runnable>()
        val d = LibDeletes({ queued += it }, request, BindAsk(request), { device }, { it() })
        fun drain() = queued.toList().also { queued.clear() }.forEach { it.run() }
        val done = d.act(song())
        drain()
        assertEquals("BIND_ASK", sent.single().name)
        sent.single().done(ok("BIND_ASK", BindAskReply(token).encode()))
        BindTokens.drop(key, BindTokens.get(key)!!)
        drain()
        assertEquals(listOf("BIND_ASK"), sent.map { it.name })
        assertEquals(DeleteDone.Refused, done.ended())
        assertFalse(d.waiting)
    }

    @Test
    fun aCaptureGoneStaleIsRefusedAndSendsNothing() {
        for (seeded in listOf(true, false)) {
            BindTokens.reset()
            if (seeded) BindTokens.put(key, token)
            device = DeviceState().withHello(hello(), Groups.all)
            val ask = song()
            snapTo(5)
            val d = deletes.act(ask)
            assertTrue("seeded $seeded", sent.isEmpty())
            assertEquals("seeded $seeded", DeleteDone.Refused, d.ended())
            assertFalse("seeded $seeded", deletes.waiting)
        }
        assertEquals(0, asked)
    }
}
