package net.seilent.funecomp.linkapi

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funekit.api.Disconnected
import net.seilent.funekit.api.Refused
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class LinkVolumeTest {
    private val timers = Channel<Pair<Long, () -> Unit>>(Channel.UNLIMITED)
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "linkapi").apply { isDaemon = true } }
    private val logs = CopyOnWriteArrayList<String>()
    private var held: SimPort? = null
    private val port: SimPort get() = checkNotNull(held)
    private lateinit var core: LinkCore
    private lateinit var volume: LinkVolume

    @After
    fun tearDown() {
        held?.stop()
        inbox.shutdownNow()
    }

    private fun open(vararg faults: String) {
        val sim = Sim(Options(Board.of("v1"), Faults(faults.toList())), Library.main())
        held = SimPort(sim, { System.nanoTime() / 1_000_000 }, { ms, block -> timers.trySend(ms to block) })
        core = LinkCore(port, inbox) { logs += it }
        volume = LinkVolume(core)
        port.start()
        runBlocking {
            withTimeout(WAIT_MS) { core.revs.first { it.queue != 0L } }
            drained()
        }
    }

    private fun unit(): Int = State.from(Node.decode("STATE", port.sim.device.state())).volumePct!!

    private suspend fun drained() {
        val done = CompletableDeferred<Unit>()
        core.post { done.complete(Unit) }
        withTimeout(WAIT_MS) { done.await() }
    }

    @Test(timeout = 30_000)
    fun aStepResumesWithTheUnitsNewPercent() = runBlocking {
        open()
        val before = volume.percent()
        withTimeout(WAIT_MS) { volume.step(1) }
        assertEquals(before + volume.stepPct(), volume.percent())
        assertEquals(unit(), volume.percent())
    }

    @Test(timeout = 30_000)
    fun aSetResumesWithTheUnitsNewPercent() = runBlocking {
        open()
        val want = volume.percent() + 10
        withTimeout(WAIT_MS) { volume.set(want) }
        assertEquals(want, volume.percent())
        assertEquals(unit(), volume.percent())
    }

    @Test(timeout = 30_000)
    fun aStepWhoseStateNeverComesResumesAtTheBoundWithALogLine() = runBlocking {
        open("no-state=VOLUME")
        val before = volume.percent()
        val step = async(Dispatchers.Default) { volume.step(1) }
        val (ms, fire) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(Proto.pushGateMs.toLong(), ms)
        assertFalse(step.isCompleted)
        fire()
        withTimeout(WAIT_MS) { step.await() }
        assertEquals(listOf("volume step 1: no state in ${Proto.pushGateMs} ms, percent $before"), logs.toList())
    }

    @Test(timeout = 30_000)
    fun aSetWhoseStateNeverComesResumesAtTheBoundWithALogLine() = runBlocking {
        open("no-state=VOLUME")
        val before = volume.percent()
        val set = async(Dispatchers.Default) { volume.set(before + 10) }
        val (ms, fire) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(Proto.pushGateMs.toLong(), ms)
        assertFalse(set.isCompleted)
        fire()
        withTimeout(WAIT_MS) { set.await() }
        assertEquals(listOf("volume set ${before + 10}: no state in ${Proto.pushGateMs} ms, percent $before"), logs.toList())
    }

    @Test(timeout = 30_000)
    fun aStepThatCannotMoveAndASetOfTheCurrentPercentSendNothing() = runBlocking {
        open()
        withTimeout(WAIT_MS) { volume.set(100) }
        val sent = port.asked(Msg.VOLUME)
        volume.step(1)
        volume.set(100)
        withTimeout(WAIT_MS) { volume.set(0) }
        volume.step(-1)
        volume.set(0)
        assertEquals(sent + 1, port.asked(Msg.VOLUME))
        assertEquals(0, volume.percent())
        assertTrue(logs.isEmpty())
    }

    @Test(timeout = 30_000)
    fun aSetBackToTheShownPercentWhileItsOwnSetWaitsIsSent() = runBlocking {
        open("no-state=VOLUME")
        val start = volume.percent()
        val sent = port.asked(Msg.VOLUME)
        val up = async(Dispatchers.Default) { volume.set(start + 10) }
        val (_, first) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals("premise: the shown percent waits for the set's state", start, volume.percent())
        val back = async(Dispatchers.Default) { volume.set(start) }
        val (_, second) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(sent + 2, port.asked(Msg.VOLUME))
        assertEquals(start, unit())
        withTimeout(WAIT_MS) { volume.set(start) }
        assertEquals("a set of the value it asked for last sends nothing", sent + 2, port.asked(Msg.VOLUME))
        first()
        second()
        withTimeout(WAIT_MS) {
            up.await()
            back.await()
        }
    }

    @Test(timeout = 30_000)
    fun aStepCountsAgainstItsOwnWaitingSetNotTheShownPercent() = runBlocking {
        open("no-state=VOLUME")
        val start = volume.percent()
        assertTrue("premise: the unit starts above 0", start > 0)
        val sent = port.asked(Msg.VOLUME)
        val down = async(Dispatchers.Default) { volume.set(0) }
        val (_, first) = withTimeout(WAIT_MS) { timers.receive() }
        withTimeout(WAIT_MS) { volume.step(-1) }
        assertEquals("a step down under a waiting set of 0 sends nothing", sent + 1, port.asked(Msg.VOLUME))
        val up = async(Dispatchers.Default) { volume.step(1) }
        val (_, second) = withTimeout(WAIT_MS) { timers.receive() }
        assertEquals(sent + 2, port.asked(Msg.VOLUME))
        first()
        second()
        withTimeout(WAIT_MS) {
            down.await()
            up.await()
        }
        assertEquals(start, volume.percent())
    }

    @Test(timeout = 30_000)
    fun aRefusalThrows() = runBlocking {
        open("refuse=VOLUME")
        val step = runCatching { withTimeout(WAIT_MS) { volume.step(1) } }.exceptionOrNull()
        assertTrue("$step", step is Refused)
        val set = runCatching { withTimeout(WAIT_MS) { volume.set(volume.percent() + 10) } }.exceptionOrNull()
        assertTrue("$set", set is Refused)
    }

    @Test(timeout = 30_000)
    fun aCloseWhileAStepWaitsForTheStateThrows() = runBlocking {
        open("no-state=VOLUME")
        closing { volume.step(1) }
    }

    @Test(timeout = 30_000)
    fun aCloseWhileASetWaitsForTheStateThrows() = runBlocking {
        open("no-state=VOLUME")
        closing { volume.set(volume.percent() + 10) }
    }

    @Test(timeout = 30_000)
    fun aCancelRemovesAStepsWaiter() = runBlocking {
        open("no-state=VOLUME")
        cancelling { volume.step(1) }
    }

    @Test(timeout = 30_000)
    fun aCancelRemovesASetsWaiter() = runBlocking {
        open("no-state=VOLUME")
        cancelling { volume.set(volume.percent() + 10) }
    }

    private suspend fun closing(call: suspend () -> Unit) = coroutineScope {
        val waiting = async(Dispatchers.Default) { runCatching { call() }.exceptionOrNull() }
        withTimeout(WAIT_MS) { timers.receive() }
        port.sim.current!!.close("gone")
        val e = withTimeout(WAIT_MS) { waiting.await() }
        assertTrue("$e", e is Disconnected)
    }

    private suspend fun cancelling(call: suspend () -> Unit) = coroutineScope {
        val waiting = async(Dispatchers.Default) { call() }
        val (_, fire) = withTimeout(WAIT_MS) { timers.receive() }
        waiting.cancel()
        fire()
        drained()
        assertTrue(waiting.isCancelled)
        assertTrue(logs.isEmpty())
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
