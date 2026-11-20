package net.seilent.funecomp.linkapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.Groups
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Listing
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class SimTimerTest {
    private val timers = Channel<Pair<Long, () -> Unit>>(Channel.UNLIMITED)
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }
    private val logs = CopyOnWriteArrayList<String>()
    private var port: SimPort? = null

    @After
    fun tearDown() {
        port?.stop()
        inbox.shutdownNow()
    }

    private fun open(vararg faults: String, config: Session.Config = Session.Config(SimPort.APP, features = Groups.all)): LinkCore {
        val sim = Sim(Options(Board.of("v1"), Faults(faults.toList())), Library.main())
        val p = SimPort(sim, { System.nanoTime() / 1_000_000 }, { ms, block -> timers.trySend(ms to block) }, config).also { port = it }
        val core = LinkCore(p, inbox) { logs += it }
        p.start()
        runBlocking { withTimeout(WAIT_MS) { core.live.first { it != 0L } } }
        return core
    }

    @Test(timeout = 30_000)
    fun aBusyReadAsksAgainOnlyWhenItsBackoffFires() = runBlocking {
        val core = open("busy=LIB_GET:1")
        val read = async(Dispatchers.Default) { LinkView(core, core.generation.value).page(Listing.Songs, 0, 5) }
        val (ms, fire) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(Proto.backoffMs[0].toLong(), ms)
        assertEquals(1, port!!.asked(Msg.LIB_GET))
        assertFalse(read.isCompleted)
        fire()
        assertEquals(5, withTimeout(WAIT_MS) { read.await() }.rows.size)
        assertEquals(2, port!!.asked(Msg.LIB_GET))
    }

    @Test(timeout = 30_000)
    fun aMutedReplyTimesOutAsDisconnectedAndTheNextReadAnswers() = runBlocking {
        val core = open("mute=LIB_GET:1", config = Session.Config(SimPort.APP, requestTimeoutMs = TIMEOUT_MS, features = Groups.all))
        val view = LinkView(core, core.generation.value)
        val failed = withTimeout(WAIT_MS) { runCatching { view.page(Listing.Songs, 0, 5) }.exceptionOrNull() }
        assertTrue("$failed", failed is Disconnected)
        assertEquals(5, withTimeout(WAIT_MS) { view.page(Listing.Songs, 0, 5) }.rows.size)
    }

    @Test(timeout = 30_000)
    fun aPlaySeekWithNoStateResumesWhenItsBoundFiresAndLogsIt() = runBlocking {
        val core = open("no-state=TRANSPORT")
        val player = LinkPlayer(core)
        val ids = withTimeout(WAIT_MS) { LinkView(core, core.generation.value).page(Listing.Songs, 0, 2) }.rows.map { it.id }
        val play = async(Dispatchers.Default) { player.play(ids, 0, SEEK_MS) }
        val (ms, fire) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(Proto.pushGateMs.toLong(), ms)
        assertFalse(play.isCompleted)
        assertTrue(logs.isEmpty())
        fire()
        withTimeout(WAIT_MS) { play.await() }
        assertEquals(1, logs.count { it.startsWith("seek $SEEK_MS") })
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val TIMEOUT_MS = 300L
        const val SEEK_MS = 1_000L
    }
}
