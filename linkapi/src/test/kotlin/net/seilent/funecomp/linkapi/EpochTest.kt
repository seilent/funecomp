package net.seilent.funecomp.linkapi

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funekit.api.Expired
import net.seilent.funekit.api.Listing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class EpochTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file: File get() = File(tmp.root, Epoch.FILE)

    @Test
    fun aProcessStartSteps() {
        val first = Epoch(file)
        assertTrue(first.hello("dap", 7))
        assertEquals(1, first.value)
        val next = Epoch(file)
        assertTrue(next.hello("dap", 7))
        assertEquals(2, next.value)
    }

    @Test
    fun aReconnectToTheSameDapAndBootKeepsTheEpoch() {
        val e = Epoch(file)
        e.hello("dap", 7)
        assertFalse(e.hello("dap", 7))
        assertEquals(1, e.value)
    }

    @Test
    fun anotherStoreKeyOrBootSteps() {
        val e = Epoch(file)
        e.hello("dap", 7)
        assertTrue(e.hello("other", 7))
        assertEquals(2, e.value)
        assertTrue(e.hello("other", 8))
        assertEquals(3, e.value)
    }

    @Test
    fun aHelloWithNoBootIdStepsEveryTime() {
        val e = Epoch(file)
        e.hello("dap", null)
        assertTrue(e.hello("dap", null))
        assertEquals(2, e.value)
    }

    @Test
    fun theStepIsWrittenBeforeItIsUsed() {
        val e = Epoch(file)
        e.hello("dap", 7)
        assertEquals("1", file.readText())
        assertTrue(tmp.root.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun theGenerationCarriesTheEpochAndDeadMarksClearAtAStep() = runTest {
        val r = Rig(tmp.root)
        r.port.hello(snap = 4)
        val g = r.library.generation.value
        assertEquals(Rig.gen(1, 4), g)
        val view = r.library.view()
        val p = async { runCatching { view.page(Listing.Albums, 0, 5) } }
        runCurrent()
        r.lib().fail(Err.staleRev)
        runCurrent()
        val probe = r.lib()
        assertEquals(0L, probe.body.long(Tags.LibGet.count))
        probe.fail(Err.staleRev)
        runCurrent()
        assertEquals(g, r.core.dead)
        r.port.state(State(snapRev = 5))
        runCurrent()
        assertEquals(g, (p.await().exceptionOrNull() as Expired).generation)
        r.port.close()
        r.port.hello(snap = 5, boot = 2)
        runCurrent()
        assertEquals(0L, r.core.dead)
        assertEquals(Rig.gen(2, 5), r.library.generation.value)
        r.port.close()
        r.port.hello(snap = 5, boot = 2)
        runCurrent()
        assertEquals(Rig.gen(2, 5), r.library.generation.value)
    }
}
