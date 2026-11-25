package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h1000dp-420dpi")
class ListLinesShots {
    @get:Rule
    val rule = createComposeRule()

    private var size by mutableStateOf<Size?>(null)
    private var gen by mutableIntStateOf(0)
    private var shell by mutableStateOf(Shell())
    private var link by mutableStateOf(LIVE)
    private lateinit var c: SimControl
    private val kit = KitSettings(rule, { rule.frameOrigin(checkNotNull(size).bars) }) { shell }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun load(sz: Size, pages: List<Page>, lib: Library = Library.synthetic(), faults: List<String> = emptyList(), link: LinkView = LIVE, prep: (SimControl) -> Unit = {}) {
        this.link = link
        c = SimControl("v1", lib, faults = faults, stateNow = SHOT_CLOCK).also {
            shotClock(it)
            prep(it)
        }
        shell = Shell(Nav(pages))
        size = sz
        gen++
        settle(1000)
    }

    private fun shoot(dir: File, name: String) {
        rule.onNodeWithTag("frame").captureRoboImage(File(dir, "$name-${size!!.name}.png").path)
        System.gc()
    }

    private fun shots(set: String, body: (File) -> Unit) {
        assumeTrue(System.getProperty("shots.run") == "true")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val sz = size ?: return@setContent
            key(gen) {
                Box(Modifier.requiredSize(sz.w.dp, sz.h.dp).testTag("frame")) {
                    App(c.device, link, c, shell, insets = sz.bars, ime = WindowInsets(0.dp))
                }
            }
        }
        body(File(System.getProperty("shots.dir") ?: "build/shots", "lines/$set").apply { mkdirs() })
    }

    private fun playing(c: SimControl) = c.transport(Enums.TransportCmd.next)

    @Test
    fun toast() = shots("toast") { dir ->
        for (sz in SHAPES) {
            load(sz, HOME, prep = ::playing)
            shell.toast.show(DeviceState.USB_DAC, "")
            settle(600)
            shoot(dir, "usbdac-home")
            load(sz, HOME + Page.NowPlaying, prep = ::playing)
            shell.toast.show(DeviceState.USB_DAC, "")
            settle(600)
            shoot(dir, "usbdac-nowplaying")
            load(sz, HOME + Page.Settings, faults = listOf("draftpending"))
            kit.pivot("connect")
            settle(1000)
            kit.tap("usbMode")
            settle(600)
            kit.pick(2)
            settle(600)
            shoot(dir, "pending")
        }
    }

    @Test
    fun queue() = shots("queue") { dir ->
        for (sz in SHAPES) {
            load(sz, HOME + Page.NowPlaying + Page.Queue, QUEUE_LIB)
            shoot(dir, "rows")
        }
    }

    @Test
    fun lines() = shots("lines") { dir ->
        val empty = Library(emptyList())
        for (sz in SHAPES) {
            load(sz, HOME + Page.NowPlaying + Page.Queue, faults = OUT)
            shoot(dir, "queue-out")
            load(sz, HOME + Page.NowPlaying + Page.Queue, empty)
            shoot(dir, "queue-empty")
        }
    }

    private fun phoneAppOn(s: SimControl) {
        val d = s.device
        s.device = d.copy(settings = d.settings.copy(text = d.settings.text + "\ncompanion=on\n"))
    }

    @Test
    fun readonly() = shots("readonly") { dir ->
        for (sz in SHAPES) {
            load(sz, HOME + Page.Settings, prep = ::phoneAppOn)
            kit.pivot("connect")
            settle(1000)
            kit.show("usbDebug")
            settle(600)
            shoot(dir, "connect-usbdebug")
            kit.pivot("system")
            settle(1000)
            kit.show("companion")
            settle(600)
            shoot(dir, "system-phoneapp")
        }
    }

    @Test
    fun held() = shots("held") { dir ->
        for (sz in SHAPES) {
            for ((name, pages) in listOf(
                "home" to HOME,
                "music" to HOME + Page.Music,
                "settings" to HOME + Page.Settings,
                "queue" to HOME + Page.NowPlaying + Page.Queue,
                "connection" to HOME + Page.Connection,
                "nowplaying" to HOME + Page.NowPlaying,
            )) {
                load(sz, pages, link = DOWN, prep = ::playing)
                shoot(dir, name)
            }
            load(sz, HOME + Page.NowPlaying + Page.Queue, link = DOWN, prep = ::playing)
            rule.onNodeWithTag("queue.1").performTouchInput { longClick() }
            settle(600)
            shoot(dir, "sheet-open")
            rule.runOnIdle { shell.sheet.close() }
            settle(600)
            shoot(dir, "sheet-closed")
            load(sz, HOME, link = DOWN, prep = ::playing)
            rule.onNodeWithTag("home.column").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
            settle(1000)
            shoot(dir, "home-end")
            load(sz, HOME + Page.Connection, link = LinkView(Phase.DOWN, "V1", everLive = true, bluetoothOff = true), prep = ::playing)
            shoot(dir, "connection-bluetoothoff")
            load(sz, HOME + Page.Connection, link = LinkView(Phase.STOPPED, "V1", bye = Enums.ByeReason.companionOff, everLive = true), prep = ::playing)
            shoot(dir, "connection-phoneappoff")
        }
    }

    private companion object {
        val SHAPES = listOf("411x960", "sn411x438", "wm361x343", "flip960x411").map { n -> SIZES.single { it.name == n } }
        val HOME = listOf(Page.Home)
        val LIVE = LinkView(Phase.LIVE, "V1", everLive = true)
        val DOWN = LinkView(Phase.CONNECTING, "V1", everLive = true)
        val OUT = listOf("card-seq=out")
    }
}
