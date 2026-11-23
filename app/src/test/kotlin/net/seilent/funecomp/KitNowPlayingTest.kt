package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.sim.Out
import net.seilent.funecomp.state.OffsetSend
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funecomp.state.SettingsMirror
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.BackdropArt
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.np.NpLayout
import net.seilent.funekit.kit.touch.Swipe
import net.seilent.funekit.px
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import net.seilent.funekit.screens.music.nowplaying.NpFocus
import net.seilent.funekit.screens.music.nowplaying.OffsetSheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class KitNowPlayingTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private lateinit var c: SimControl
    private var art by mutableStateOf<BackdropArt?>(null)
    private val sink = object : Out {
        override fun push(type: Int, payload: ByteArray) {}
    }

    @After
    fun tearDown() {
        Links.npShown.value = false
    }

    private fun start(pages: List<Page> = listOf(Page.Home), lyrics: String? = BODY, control: (SimControl) -> Control = { it }) {
        c = SimControl("v1", now = { SystemClock.elapsedRealtime() })
        lyrics?.let { put(it) }
        val ctl = control(c)
        shell = Shell(Nav(pages))
        shell.music.np.workContext = Dispatchers.Unconfined
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), ctl, shell, art = art) }
        }
        settle(1000)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun put(text: String) {
        val b = text.toByteArray()
        val s = c.device.playback.state
        c.sim.request(Msg.LRC_PUT, Node.decode("LRC_PUT", Req.lrcPut(s.track!!, s.libRev, b, CRC32().apply { update(b) }.value)), sink)
        c.push(Msg.STATE, c.sim.state())
    }

    private fun np(): NowPlayingModel = shell.music.np

    private fun host() = checkNotNull(shell.host)

    private fun track() = checkNotNull(c.device.playback.state.library)

    private fun open() {
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { host().openNowPlaying() })
        settle(2000)
        assertTrue("premise: the kit now playing is on top", shell.nav.pages.top?.let(host()::isNp) == true)
    }

    private fun lyricsUp() {
        open()
        rule.runOnIdle { host().showLyrics(true) }
        settle(1000)
        assertTrue("premise: the kit now playing holds the lines", np().lyrics.has(track()))
    }

    private fun sheet(): OffsetSheet {
        rule.runOnIdle { host().openOffset() }
        settle(1000)
        assertEquals("premise: the kit offset sheet is up", OverKind.Sheet, shell.nav.pages.overlay?.kind)
        return host().fieldSheet as OffsetSheet
    }

    private fun begin(s: OffsetSheet) {
        rule.runOnIdle { shell.menuHost.act(0) }
        settle(1000)
        assertTrue("premise: the edit runs", s.edit.editing)
    }

    private fun phone(playing: Boolean = true, shuffle: Boolean = false, repeat: Int = Enums.Repeat.off) = c.push(
        Msg.STATE,
        State(
            source = Enums.Source.phone, output = Enums.Output.phoneReceiver, track = 0, title = "Idol", artist = "YOASOBI", artists = listOf("YOASOBI"),
            album = "THE BOOK 3", durationMs = 213_000, positionMs = 25_000, playing = playing, shuffle = shuffle, repeat = repeat, receiver = true,
            phoneName = "Pixel", phoneTrackNo = 3, phoneTracks = 12,
        ).encode(),
    )

    private fun ring(i: Int) {
        val f = checkNotNull(shell.sides?.fits)
        val g = NpLayout(f.np.scale)
        rule.onRoot().performTouchInput { down(Offset(f.page.scale.left + g.ringCx(i).toFloat(), g.ringCy.toFloat())) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up() }
        settle(500)
    }

    private fun variant() {
        open()
        phone()
        settle(1000)
        assertTrue("premise: the phone variant shows on the kit now playing, from a hand-built phone STATE with no library (unverified on a unit)", np().variant)
    }

    @Test
    fun aPhoneShuffleRefusedKeepsTheRingAsStateSaysWithNoToast() {
        start(lyrics = null)
        variant()
        assertFalse("premise: STATE says shuffle off", np().on(1))
        val shows = shell.hostToast.shows
        c.fail(Msg.TRANSPORT, Err.refused, 1)
        ring(1)
        assertEquals("the shuffle ring sends the shuffle; SimControl.transport drops the answer, so this pins FrameApp's send, not Remote's toast path", Enums.TransportCmd.shuffle, c.transports.lastOrNull())
        assertTrue("premise: the unit refused it", Err.refused in c.failed)
        assertFalse("the ring keeps what STATE says", np().on(1))
        assertEquals("no toast for the refusal", shows, shell.hostToast.shows)
    }

    @Test
    fun aPhoneRepeatRefusedKeepsTheRingAsStateSaysWithNoToast() {
        start(lyrics = null)
        variant()
        assertFalse("premise: STATE says repeat off", np().on(2))
        val shows = shell.hostToast.shows
        c.fail(Msg.TRANSPORT, Err.refused, 1)
        ring(2)
        assertEquals("the repeat ring sends the repeat; SimControl.transport drops the answer, so this pins FrameApp's send, not Remote's toast path", Enums.TransportCmd.repeat, c.transports.lastOrNull())
        assertTrue("premise: the unit refused it", Err.refused in c.failed)
        assertFalse("the ring keeps what STATE says", np().on(2))
        assertEquals("no toast for the refusal", shows, shell.hostToast.shows)
    }

    @Test
    fun aPhoneSourceShowsTheVariantOverTheLastOwnTrack() {
        start(lyrics = null)
        c.push(Msg.STATE, State(source = Enums.Source.local, track = 0, playing = false, slots = 0).encode())
        settle(1000)
        assertNull("a local source has no phone session", np().phone)
        assertFalse("a local source shows no variant", np().variant)
        c.push(Msg.STATE, c.sim.state())
        settle(1000)
        assertFalse("premise: the own track shows", np().variant)
        phone()
        settle(1000)
        assertTrue("the phone source shows the variant over the last own track, from a hand-built phone STATE with no library (unverified on a unit)", np().variant)
        assertEquals("Idol", np().phone?.title)
        assertEquals("Pixel", np().phone?.app)
    }

    @Test
    fun aPhoneNextAndPrevSendTransportNextAndPrev() {
        start(lyrics = null)
        variant()
        rule.runOnIdle { host().skip(Swipe.Left) }
        settle(500)
        assertEquals("a swipe ahead is next", Enums.TransportCmd.next, c.transports.lastOrNull())
        phone()
        settle(1000)
        rule.runOnIdle { host().skip(Swipe.Right) }
        settle(500)
        assertEquals("a swipe back is prev", Enums.TransportCmd.prev, c.transports.lastOrNull())
        assertTrue("no book skip goes out", c.skips.isEmpty())
    }

    @Test
    fun theBackdropIsFunecompsArtistArt() {
        start(lyrics = null)
        val image = ImageBitmap(8, 8)
        art = BackdropArt(image, face = 0.5 to 0.25)
        settle(1000)
        val shown = checkNotNull(checkNotNull(shell.frame).backdrop.value) { "the artist art is the backdrop" }
        assertSame(image, shown.image)
        assertEquals("the face sets the focus", NpFocus(0.5f, 0.25f), shown.focus)
        art = BackdropArt(image, point = 250 to 750)
        settle(1000)
        assertEquals("a picked point sets the focus", NpFocus(0.25f, 0.75f), checkNotNull(shell.frame).backdrop.value?.focus)
        c.device = c.device.copy(settings = SettingsMirror(1, "artistPhoto=off\n"))
        settle(1000)
        assertNull("the artist photo setting off hides it", checkNotNull(shell.frame).backdrop.value)
    }

    @Test
    fun theStatusOnNowPlayingShowsThePlayState() {
        start(lyrics = null)
        open()
        val scale = checkNotNull(shell.sides?.fits).np.scale
        val rows = px(Tok.npStatusTop, scale.ppu) until px(Tok.npStatusTop + Tok.npStatusHeight, scale.ppu)
        fun status() = rule.onRoot().pixels().also { System.gc() }.let { img -> rows.flatMap { y -> (0 until img.width).map { x -> img.getRGB(x, y) } } }
        rule.runOnIdle { c.transport(Enums.TransportCmd.play) }
        settle(1000)
        assertTrue("premise: the unit plays", c.device.playback.state.playing == true)
        assertTrue("premise: the idle fade is done", np().idleDone(rule.mainClock.currentTime))
        val faded = np().idleAlpha(rule.mainClock.currentTime)
        val playing = status()
        rule.runOnIdle { c.transport(Enums.TransportCmd.pause) }
        settle(1000)
        assertTrue("premise: the unit is paused", c.device.playback.state.playing == false)
        assertTrue("premise: both captures come before the idle time", rule.mainClock.currentTime < np().idleWake())
        assertTrue("premise: the idle fade is done", np().idleDone(rule.mainClock.currentTime))
        assertEquals("premise: both captures share the idle alpha", faded, np().idleAlpha(rule.mainClock.currentTime), 0f)
        assertNotEquals("the status draws the play state", playing, status())
    }

    @Test
    fun theLyricsReadWaitsUntilTheKitNowPlayingShows() {
        start(listOf(Page.Home, Page.Music))
        settle(1000)
        assertFalse("premise: the gate is shut on the hub", Links.npShown.value)
        assertFalse("no lyrics read off now playing", "LYR_GET" in c.sent)
        open()
        assertTrue("now playing shown reads the lyrics", "LYR_GET" in c.sent)
        assertTrue("the kit now playing holds the lines", np().lyrics.has(track()))
    }

    @Test
    fun theLyricsCutByALinkDropAreReadAgainAfterTheReconnect() {
        start(lyrics = (0 until PAGED).joinToString("") { "[%02d:%02d.00]%s\n".format(it / 60, it % 60, "x$it".padEnd(64, '.')) })
        c.cutLyrics = true
        open()
        assertFalse("premise: the cut came on a later page", c.cutLyrics)
        assertFalse("premise: the cut read shows no lines", np().lyrics.has(track()))
        rule.runOnIdle { c.unlink() }
        settle(1000)
        rule.runOnIdle { c.rehello() }
        settle(2000)
        assertTrue("after the hello the kit now playing shows the lines", np().lyrics.has(track()))
        assertEquals(PAGED, np().lyrics.lines.size)
    }

    private fun offset(ms: Int) {
        c.sim.request(Msg.LYR_OFFSET, Node.decode("LYR_OFFSET", Req.lyrOffset(track(), ms)), sink)
        c.push(Msg.STATE, c.sim.state())
    }

    @Test
    fun aSetOffsetShowsTheLinesAtTheUnitsTimesOnTheKitNowPlaying() {
        start()
        offset(1500)
        settle(500)
        assertEquals("premise: the unit holds the offset", 1500, c.device.playback.state.lyricsOffsetMs)
        lyricsUp()
        assertEquals("the kit shows the lines at the unit's times", listOf(0L, 1500L), np().lyrics.lines.map { it.ms })
        assertEquals("the lines carry the unit's offset", 1500, np().lyrics.offsetMs)
    }

    @Test
    fun aPhoneOffsetSheetOpensAtThePhoneCopysOffset() {
        val sched = ManualScheduler()
        lateinit var kit: KitPhoneLyrics
        val phone = PhoneLyrics({ sched.execute(it); true }, { PhoneLyrics.Found.Copy(BODY, "lrclib") }, { kit.poke() })
        phone.mode = true
        start(lyrics = null) { s ->
            kit = KitPhoneLyrics(phone, { s.device.playback.state }, Links.npShown, { sched.now }, sched)
            object : Control by s {
                override val phoneKit: KitPhoneLyrics get() = kit
            }
        }
        variant()
        val key = checkNotNull(PhoneKey.of(c.device.playback.state)) { "premise: the phone STATE keys a copy" }
        phone.offset(key, 500)
        c.phoneOffsets[key] = 500
        kit.poke()
        sched.advance(PhoneLyrics.SETTLE_MS)
        settle(1000)
        assertTrue("premise: the kit shows the phone lyrics view", np().lyricsShown())
        val before = np().lyrics.lines.map { it.ms }
        assertEquals("premise: the kit shifts the phone copy by its offset", listOf(500L, 2500L), before)
        val s = sheet()
        assertEquals("the sheet opens at the phone copy's offset", 500, s.edit.shownMs)
        assertEquals("the lines stay where the copy's offset puts them", before, np().lyrics.lines.map { it.ms })
    }

    @Test
    fun aTypedOffsetReturnsToTheKitSheetWithItsValue() {
        start()
        lyricsUp()
        val s = sheet()
        assertTrue(rule.runOnIdle { checkNotNull(shell.menuHost.hold)(0) })
        settle(1000)
        assertTrue("the row hold opens the entry", shell.sheet.shown && shell.sheet.title == OffsetSend.TITLE)
        rule.onNodeWithTag("entry").performTextReplacement("1500")
        rule.onNodeWithTag("entry").performImeAction()
        settle(1000)
        assertFalse("the entry closes", shell.sheet.shown)
        assertEquals("the kit sheet reopens", OverKind.Sheet, shell.nav.pages.overlay?.kind)
        assertSame("the same kit run returns", s, host().fieldSheet)
        assertEquals("the unit reads the typed value", 1500, c.offsets.last())
        assertEquals(1500, s.edit.shownMs)
        begin(s)
        assertTrue("premise: the offset hud shows", s.hud.shown)
        val f = checkNotNull(shell.sides?.fits).page.scale
        rule.onRoot().pixels().also { System.gc() }
        rule.onRoot().performTouchInput { down(Offset(f.left + px(Tok.edge, f.stdPpu) + 2f, px(f.board.overlayRingY, f.stdPpu) - 2f)) }
        var n = 0
        while (s.hud.shown && n++ < HOLD_FRAMES) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
        }
        assertFalse("premise: the number is held after the hud has drawn it (a capture draws it here, AdjustLayer's frame loop every frame on a device), so the hold takes it", s.hud.shown)
        rule.onRoot().performTouchInput { up() }
        settle(1000)
        assertTrue("the number hold opens the entry", shell.sheet.shown && shell.sheet.title == OffsetSend.TITLE)
        rule.onNodeWithTag("entry").performTextReplacement("2500")
        rule.onNodeWithTag("entry").performImeAction()
        settle(1000)
        assertFalse("the entry closes", shell.sheet.shown)
        assertEquals("the kit sheet reopens", OverKind.Sheet, shell.nav.pages.overlay?.kind)
        assertSame("the same kit run returns", s, host().fieldSheet)
        assertTrue("the adjust return reopens the hud", s.hud.shown)
        assertEquals("the unit reads the typed value", 2500, c.offsets.last())
    }

    @Test
    fun aRefusedOffsetToastsAndAStaleRevClosesTheKitSheet() {
        start()
        lyricsUp()
        val s = sheet()
        begin(s)
        c.offsetFaultAfter = c.offsets.size
        c.offsetFault = Err.refused
        rule.runOnIdle { s.edit.step(1) }
        settle(500)
        assertEquals("a refusal toasts on the host toast", OffsetSend.TITLE to OffsetSend.toast(Err.refused), shell.hostToast.artist to shell.hostToast.title)
        assertSame("a refusal keeps the kit sheet", s, host().fieldSheet)
        c.offsetFault = Err.staleRev
        rule.runOnIdle { s.edit.step(1) }
        settle(1000)
        assertEquals(OffsetSend.TITLE to OffsetSend.toast(Err.staleRev), shell.hostToast.artist to shell.hostToast.title)
        assertNull("a stale rev ends the kit run", host().fieldSheet)
        assertNull("and closes the kit sheet", shell.nav.pages.overlay)
    }

    @Test
    fun anEditAcrossAnOkPutEndsWithoutARestore() {
        start()
        lyricsUp()
        val s = sheet()
        begin(s)
        rule.runOnIdle {
            s.edit.step(1)
            s.edit.step(1)
        }
        settle(500)
        assertEquals("premise: the steps went out", 2 * OffsetSend.STEP, c.offsets.last())
        put("[00:02.00]new\n")
        rule.runOnIdle { checkNotNull(c.edit).replaced(track()) }
        settle(500)
        assertEquals("the put reads the offset again", null, c.offsets.last())
        assertFalse("the put ends the edit", s.edit.editing)
        assertEquals(0, s.edit.shownMs)
        val sent = c.offsets.size
        rule.runOnIdle { host().fieldEnd() }
        settle(1000)
        assertEquals("the end sends no restore", sent, c.offsets.size)
        assertNull(host().fieldSheet)
    }

    @Test
    fun anEditOpenAtStopIsPutBackOnTheUnit() {
        start()
        lyricsUp()
        val s = sheet()
        begin(s)
        rule.runOnIdle { s.edit.step(1) }
        settle(500)
        assertEquals("premise: the step went out", OffsetSend.STEP, c.offsets.last())
        rule.runOnIdle { checkNotNull(shell.offsetEnd)() }
        settle(1000)
        assertEquals("an unkept edit is put back at the stop", 0, c.offsets.last())
        assertNull("the stop ends the kit run", host().fieldSheet)
        val kept = sheet()
        begin(kept)
        rule.runOnIdle {
            kept.edit.step(1)
            kept.edit.keep()
        }
        settle(500)
        val sent = c.offsets.size
        rule.runOnIdle { checkNotNull(shell.offsetEnd)() }
        settle(1000)
        assertEquals("a kept edit sends nothing more at the stop", sent, c.offsets.size)
        val down = sheet()
        begin(down)
        rule.runOnIdle { down.edit.step(1) }
        settle(500)
        val before = c.offsets.size
        rule.runOnIdle { c.unlink() }
        settle(500)
        rule.runOnIdle { checkNotNull(shell.offsetEnd)() }
        settle(1000)
        assertEquals("with the session down the stop sends nothing", before, c.offsets.size)
    }

    @Test
    fun aVolumeKeyDuringAnEditMovesTheOffsetByTheCoarseStepWithNoVolume() {
        start()
        lyricsUp()
        val s = sheet()
        begin(s)
        assertTrue("premise: the offset hud shows", s.hud.shown)
        val shows = shell.plateShows
        rule.runOnIdle { checkNotNull(shell.volumeKey)(1) }
        settle(500)
        assertEquals("the key moves the offset by the coarse step", OffsetSend.COARSE, c.offsets.last())
        assertEquals("no volume goes out", 0, c.volumes.size)
        assertEquals("no plate opens", shows, shell.plateShows)
    }

    private fun gets() = c.sent.count { it == "LYR_GET" }

    private fun times() = np().lyrics.lines.map { it.ms }

    @Test
    fun anOffsetStepDuringAnEditKeepsTheShownCopyUntilTheUnitsLinesLand() {
        start()
        lyricsUp()
        assertEquals("premise: the lines at the unit's times", listOf(1000L, 3000L), times())
        val s = sheet()
        begin(s)
        val reads = gets()
        rule.runOnIdle { s.edit.step(1) }
        settle(500)
        assertEquals("the kit previews the step", listOf(900L, 2900L), times())
        rule.runOnIdle { s.edit.step(1) }
        settle(500)
        assertEquals("premise: the unit holds both steps", 2 * OffsetSend.STEP, c.device.playback.state.lyricsOffsetMs)
        assertEquals("the kit previews the edit", listOf(800L, 2800L), times())
        assertEquals("the shown copy is kept with no read while the edit runs", reads, gets())
        rule.runOnIdle {
            s.edit.keep()
            host().fieldEnd()
        }
        settle(1000)
        assertEquals("the end reads the unit's copy once", reads + 1, gets())
        assertEquals("the landed lines are the unit's", listOf(800L, 2800L), times())
        assertEquals(2 * OffsetSend.STEP, np().lyrics.offsetMs)
    }

    private fun texts() = np().lyrics.lines.map { it.text }

    @Test
    fun aPutDuringAnEditShowsTheNewLinesBeforeTheEditEnds() {
        start()
        lyricsUp()
        val s = sheet()
        begin(s)
        rule.runOnIdle { s.edit.step(1) }
        settle(500)
        assertEquals("premise: the step went out", OffsetSend.STEP, c.offsets.last())
        val b = "[00:02.00]new\n".toByteArray()
        val st = c.device.playback.state
        c.sim.request(Msg.LRC_PUT, Node.decode("LRC_PUT", Req.lrcPut(st.track!!, st.libRev, b, CRC32().apply { update(b) }.value)), sink)
        rule.runOnIdle { checkNotNull(c.edit).replaced(track()) }
        settle(500)
        assertSame("premise: the kit run stays", s, host().fieldSheet)
        assertEquals("the reply before its STATE keeps the shown lines", listOf("one", "two"), texts())
        c.push(Msg.STATE, c.sim.state())
        settle(500)
        assertEquals("the put's lines show while the sheet is up", listOf("new"), texts())
    }

    @Test
    fun theOffsetSheetOpensAtTheOffsetTheShownLinesCarry() {
        start()
        offset(1500)
        lyricsUp()
        c.push(Msg.STATE, State.from(Node.decode("STATE", c.sim.state())).copy(lyricsOffsetMs = 700).encode())
        settle(500)
        assertEquals("premise: STATE names another offset than the lines carry", 700, c.device.playback.state.lyricsOffsetMs)
        val before = times()
        assertEquals("premise: the lines carry the unit's offset", listOf(0L, 1500L), before)
        val s = sheet()
        assertEquals("the sheet opens at the offset the shown lines carry", 1500, s.edit.shownMs)
        assertEquals("the lines stay", before, times())
    }

    private companion object {
        const val BODY = "[00:01.00]one\n[00:03.00]two\n"
        const val PAGED = 200
        const val HOLD_FRAMES = 120
    }
}
