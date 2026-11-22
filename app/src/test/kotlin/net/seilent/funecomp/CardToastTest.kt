package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.state.CardView
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class CardToastTest {
    @get:Rule
    val rule = createComposeRule()

    private val calls = ArrayList<String>()
    private lateinit var c: SimControl
    private lateinit var shell: Shell

    private fun start(card: Int? = null, phone: Boolean = false) {
        c = SimControl("v1")
        c.queuePage(0)
        val s = c.device.playback.state
        c.push(Msg.STATE, s.copy(card = card ?: s.card, source = if (phone) Enums.Source.phone else s.source).encode())
        val control = object : Control by c {
            override fun queueOp(cmd: Int, slot: Long?, to: Long?, tracks: List<Long>) {
                calls += "queue ${Enums.QueueCmd.names[cmd]}"
            }

            override fun action(cmd: Int, track: Long?, done: (Int?, String?) -> Unit) {
                calls += "action ${Enums.ActionCmd.names[cmd]}"
            }
        }
        shell = Shell(Nav(listOf(Page.Home)))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), control, shell) }
        }
        settle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
    }

    private fun open(vararg pages: Page) {
        rule.runOnIdle { shell.nav.reset(listOf(Page.Home)) }
        settle()
        rule.runOnIdle { shell.nav.reset(listOf(Page.Home) + pages) }
        settle()
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        settle()
    }

    private class Entry(val name: String, val prep: () -> Unit, val act: () -> Unit)

    private val entries = listOf(
        Entry("home ring", { open() }) { tap("home.ring") },
        Entry("queue page tap", { open(Page.NowPlaying, Page.Queue) }) { tap("queue.1") },
    )

    private fun nodes(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun refused(e: Entry, line: String) {
        e.prep()
        val top = shell.nav.top
        val shows = shell.toast.shows
        e.act()
        assertEquals(e.name, emptyList<String>(), calls)
        assertEquals(e.name, shows + 1, shell.toast.shows)
        assertEquals(e.name, line, shell.toast.artist)
        assertEquals(e.name, "", shell.toast.title)
        assertEquals(e.name, top, shell.nav.top)
    }

    private fun refusedEverywhere(line: String, at: (Entry) -> Boolean = { true }) {
        for (e in entries.filter(at)) refused(e, line)
    }

    @Test
    fun aCardRunToastsAtEveryPlayEntryAndSendsNothing() {
        start(card = Enums.Card.busy)
        refusedEverywhere(CardView.REFUSED)
    }

    @Test
    fun noCardDrawsItsLineInPlaceOfTheQueueRowsAndTheRingToasts() {
        start(card = Enums.Card.out)
        open(Page.NowPlaying, Page.Queue)
        assertEquals(1, nodes("status"))
        assertEquals(0, nodes("queue.1"))
        refused(entries.single { it.name == "home ring" }, CardView.REFUSED)
    }

    @Test
    fun aPhoneStreamToastsTheReceiverAtEveryPlayEntryAndSendsNothing() {
        start(phone = true)
        refusedEverywhere(DeviceState.RECEIVER)
    }

    @Test
    fun aReadyCardSendsAtEveryPlayEntry() {
        start(card = Enums.Card.ready)
        val sent = listOf("action shuffleLibrary", "queue playAt")
        for ((i, e) in entries.withIndex()) {
            e.prep()
            calls.clear()
            e.act()
            assertEquals(e.name, listOf(sent[i]), calls)
        }
    }
}
