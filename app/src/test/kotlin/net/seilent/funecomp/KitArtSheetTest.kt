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
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.sim.Out
import net.seilent.funecomp.state.SettingsMirror
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.BackdropArt
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickFor
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.UnitPhoto
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.Credit
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.fxU
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.np.NpLayout
import net.seilent.funekit.px
import net.seilent.funekit.screens.music.nowplaying.LyricTable
import net.seilent.funekit.screens.music.nowplaying.NowPlayingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.CRC32
import javax.imageio.ImageIO

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class KitArtSheetTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private lateinit var c: SimControl
    private var art by mutableStateOf<BackdropArt?>(null)
    private var picks by mutableStateOf<List<ArtPicks.Pick>>(emptyList())
    private val calls = ArrayList<String>()
    private val asks = ArrayList<(UnitPhoto?) -> Unit>()
    private val sink = object : Out {
        override fun push(type: Int, payload: ByteArray) {}
    }
    private val tsuki = ArtCache.Entry("name:tsuki", "TSUKI", null, Sources.DEEZER, Credit("Ann", "CC BY 4.0", "https://example.org/p", "https://example.org/l"), "u", 1)
    private val rejection = UnitPhoto("rejection", null, true, PickFor("REJECTION"))

    @After
    fun tearDown() {
        Links.npShown.value = false
    }

    private fun start(lyrics: Boolean = false, cover: Boolean = true) {
        val lib = Library.synthetic()
        val covers = tmp.newFolder("covers")
        c = SimControl("v1", lib, now = { SystemClock.elapsedRealtime() }, artDir = covers)
        if (cover) paint(covers, lib, checkNotNull(c.device.playback.state.library))
        if (lyrics) put(BODY)
        val ctl = object : Control by c {
            override fun blockArt(e: ArtCache.Entry) {
                calls += "block ${e.name}"
            }

            override fun wrongArtist(e: ArtCache.Entry) {
                calls += "wrong ${e.name}"
            }

            override fun undoPick(p: ArtPicks.Pick) {
                calls += "undo ${p.name}"
            }

            override fun unitPhoto(done: (UnitPhoto?) -> Unit) {
                asks += done
            }

            override fun blockUnit(name: String, mbid: String?) {
                calls += "unit $name"
            }
        }
        shell = Shell(Nav(listOf(Page.Home)))
        shell.music.np.workContext = Dispatchers.Unconfined
        rule.mainClock.autoAdvance = false
        rule.setUptimeContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), ctl, shell, art = art, picks = picks) }
        }
        settle(1000)
        assertTrue("premise: the kit now playing opens", rule.runOnIdle { host().openNowPlaying() })
        settle(2000)
        assertTrue("premise: the kit now playing is on top", shell.nav.pages.top?.let(host()::isNp) == true)
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun paint(dir: File, lib: Library, track: Long) {
        val img = BufferedImage(COVER, COVER, BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply {
            color = java.awt.Color(200, 120, 40)
            fillRect(0, 0, COVER, COVER)
            dispose()
        }
        ImageIO.write(img, "jpg", File(dir, "${lib.albumKey(track)}.jpg"))
    }

    private fun put(text: String) {
        val b = text.toByteArray()
        val s = c.device.playback.state
        c.sim.request(Msg.LRC_PUT, Node.decode("LRC_PUT", Req.lrcPut(s.track!!, s.libRev, b, CRC32().apply { update(b) }.value)), sink)
        c.push(Msg.STATE, c.sim.state())
    }

    private fun np(): NowPlayingModel = shell.music.np

    private fun host() = checkNotNull(shell.host)

    private fun scale() = checkNotNull(shell.sides?.fits).np.scale

    private fun g() = NpLayout(scale())

    private fun at(x: Int, y: Int) = Offset((scale().left + x).toFloat(), y.toFloat())

    private fun backdropAt() = g().let { at(it.markX, it.artY + it.artSide / 4) }

    private fun squareAt() = g().let { at(it.artX + it.artSide / 2, it.artY + it.artSide / 2) }

    private fun markAt() = g().let { at(it.markX, it.markY) }

    private fun titleAt() = g().let { at(it.artX + it.artSide / 2, ((it.titleTopU + it.titleBottomU) / 2 * it.p).toInt()) }

    private fun ringAt(i: Int) = g().let { at(it.ringCx(i), it.ringCy) }

    private fun aboveColumnAt() = g().let { at(scale().widthPx / 2, ((fxU(LyricTable.of(scale()).top) - ABOVE_U) * it.p).toInt()) }

    private fun bandAt() = at(g().artX + g().artSide / 2, scale().heightPx - px(Tok.gesture_bottom / 2, scale().ppu))

    private fun hold(at: Offset, backdrop: Boolean = true, during: () -> Unit = {}) {
        rule.onRoot().performTouchInput { down(at) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        assertEquals("premise: the down at $at is on the backdrop: $backdrop", backdrop, rule.runOnIdle { np().artHit(g(), true) })
        during()
        rule.mainClock.advanceTimeBy(Tok.input_keyHoldMs.toLong() + HOLD_PAST)
        rule.waitForIdle()
        rule.onRoot().performTouchInput { up() }
        settle(500)
    }

    private fun answer(p: UnitPhoto?) {
        assertEquals("premise: one relist asked", 1, asks.size)
        val done = asks.removeAt(0)
        rule.runOnIdle { done(p) }
        settle(500)
    }

    private fun item(i: Int) {
        rule.onNodeWithTag("sheet.item.$i").performTouchInput { click() }
        settle(500)
    }

    private fun photo(e: ArtCache.Entry = tsuki, wrong: Boolean = false) {
        art = BackdropArt(ImageBitmap(8, 8), null, e, wrong)
        settle(500)
    }

    private fun artists(vararg names: String) {
        val p = c.device.playback
        c.device = c.device.copy(playback = p.copy(state = p.state.copy(artist = names.joinToString(", "), artists = names.toList(), mbids = emptyList())))
        settle(500)
    }

    private fun phoneVariant() {
        c.push(
            Msg.STATE,
            State(
                source = Enums.Source.phone, output = Enums.Output.phoneReceiver, track = 0, title = "Idol", artist = "YOASOBI", artists = listOf("YOASOBI"),
                album = "THE BOOK 3", durationMs = 213_000, positionMs = 25_000, playing = true, receiver = true, phoneName = "Pixel", phoneTrackNo = 3, phoneTracks = 12,
            ).encode(),
        )
        settle(1000)
        assertTrue("premise: the phone variant shows", np().variant)
    }

    private fun lyricsUp() {
        rule.runOnIdle { host().showLyrics(true) }
        settle(1000)
        assertTrue("premise: the kit now playing holds the lines", np().lyrics.has(checkNotNull(c.device.playback.state.library)))
        assertEquals("premise: the song art shows", 1, shell.songArts)
    }

    @Test
    fun aPhonePhotoHoldOpensItsSheetWithTheStoredSourceAndItsBlockIsRecorded() {
        start()
        photo()
        hold(backdropAt())
        assertEquals("TSUKI", shell.sheet.title)
        assertEquals(listOf("${Sources.label(Sources.DEEZER)}, Ann"), shell.sheet.info)
        assertEquals(listOf("block image", "pick image"), shell.sheet.items)
        assertTrue("a photo on screen asks no relist", asks.isEmpty())
        item(0)
        assertEquals(listOf("block TSUKI"), calls)
    }

    @Test
    fun aPhonePhotoOfferedAsAWrongArtistListsWrongArtist() {
        start()
        photo(wrong = true)
        hold(backdropAt())
        assertEquals(listOf("block image", "wrong artist", "pick image"), shell.sheet.items)
        item(1)
        assertEquals(listOf("wrong TSUKI"), calls)
    }

    @Test
    fun aPickedPhotoOffersPickAndUndoAndTheUndoReachesTheControl() {
        start()
        val p = ArtPicks.Pick("name:tsuki", null, "TSUKI", ArtPicks.IMAGE, Sources.DEEZER, "https://example.org/a=s900", "https://example.org/a", "", null, null, 1, null)
        picks = listOf(p)
        photo(ArtCache.Entry(p.cacheKey, "TSUKI", null, Sources.DEEZER, null, "u", 1))
        hold(backdropAt())
        assertEquals(listOf("pick image", "undo pick"), shell.sheet.items)
        item(1)
        assertEquals(listOf("undo TSUKI"), calls)
    }

    @Test
    fun aUnitPhotoOpensAfterTheRelistWithBlockAndPickAndNoLine() {
        start()
        artists("REJECTION")
        hold(backdropAt())
        assertFalse("the sheet waits for the relist", shell.sheet.shown)
        answer(rejection)
        assertEquals("the photo's name as the unit stores it", "rejection", shell.sheet.title)
        assertEquals(listOf("block image", "pick image"), shell.sheet.items)
        assertTrue("IMG_LIST carries no source", shell.sheet.info.isEmpty())
        item(0)
        assertEquals(listOf("unit rejection"), calls)
    }

    @Test
    fun anUndrawnUnitPhotoOffersPickImageOnlyForTheTagArtist() {
        start()
        artists("REJECTION")
        hold(backdropAt())
        answer(rejection.copy(drawn = false))
        assertEquals(listOf("pick image"), shell.sheet.items)
        item(0)
        assertEquals("REJECTION", shell.sheet.title)
        assertEquals(listOf("paste link", "browse", "from gallery"), shell.sheet.items)
    }

    @Test
    fun withNoPhotoAnywhereOneArtistOpensThePickSheetAndTwoTheArtistsSheet() {
        start()
        artists("TSUKI")
        hold(backdropAt())
        answer(null)
        assertEquals("TSUKI", shell.sheet.title)
        assertEquals(listOf("paste link", "browse", "from gallery"), shell.sheet.items)
        rule.runOnIdle { shell.sheet.close() }
        settle(1000)
        artists("TSUKI", "Other")
        hold(backdropAt())
        answer(null)
        assertEquals("the track's artist tag", "TSUKI, Other", shell.sheet.title)
        assertEquals(listOf("TSUKI", "Other"), shell.sheet.items)
    }

    @Test
    fun theUnitPhotoAndArtistsSheetsTitleTheArtistInItsOwnCase() {
        start()
        artists("REJECTION")
        hold(backdropAt())
        answer(rejection)
        assertEquals("rejection", shell.sheet.title)
        assertTrue("the unit photo sheet keeps the stored name's case", shell.sheet.titleMixed)
        rule.runOnIdle { shell.sheet.close() }
        settle(1000)
        artists("TSUKI", "Kagura Nana")
        hold(backdropAt())
        answer(null)
        assertEquals("TSUKI, Kagura Nana", shell.sheet.title)
        assertTrue("the artists sheet keeps the tag's case", shell.sheet.titleMixed)
    }

    @Test
    fun withArtistPhotoOffNoSheetOpensAndTheArtSquareReleaseOpensTheControls() {
        start()
        photo()
        c.device = c.device.copy(settings = SettingsMirror(1, "artistPhoto=off\n"))
        settle(500)
        hold(squareAt())
        assertFalse(shell.sheet.shown)
        assertTrue("the release is the art tap", shell.plate())
    }

    @Test
    fun withNoRealArtistNoSheetOpensAndTheArtSquareReleaseOpensTheControls() {
        start()
        artists("Unknown Artist")
        hold(squareAt())
        assertTrue(asks.isEmpty())
        assertFalse(shell.sheet.shown)
        assertTrue("the release is the art tap", shell.plate())
    }

    @Test
    fun aTitleHoldIsTrackInfoAndARingHoldOpensNothing() {
        start()
        artists("TSUKI")
        val t = titleAt()
        assertTrue("premise: $t is the title", g().let { it.titleHit((t.x - scale().left) / it.p, t.y / it.p) })
        hold(t, backdrop = false)
        assertTrue(asks.isEmpty())
        assertFalse(shell.sheet.shown)
        assertEquals("the title hold is track info", np().shown.title, shell.menuHost.menu.title)
        rule.runOnIdle { shell.nav.pages.close() }
        settle(1000)
        hold(ringAt(1), backdrop = false) { assertEquals("premise: the down reached ring 1 of the composed layer", 1, rule.runOnIdle { np().ring }) }
        assertTrue(asks.isEmpty())
        assertFalse(shell.sheet.shown)
        assertNull(shell.nav.pages.overlay)
    }

    @Test
    fun inLyricsModeAHoldOnTheSongArtOpensNothingAndItsReleaseIsTheLyricsTap() {
        start(lyrics = true)
        lyricsUp()
        hold(aboveColumnAt())
        assertTrue(asks.isEmpty())
        assertFalse(shell.sheet.shown)
        assertNotNull("the release is the lyrics tap", host().fieldSheet)
    }

    @Test
    fun theLyricsMarkHoldIsTheBackdropHold() {
        start(lyrics = true)
        photo()
        assertTrue("premise: the lyrics mark shows", np().mark)
        hold(markAt())
        assertEquals("TSUKI", shell.sheet.title)
    }

    @Test
    fun theSongArtLandingClosesTheArtSheet() {
        start(lyrics = true)
        photo()
        hold(backdropAt())
        assertTrue("premise: the sheet is open", shell.sheet.shown)
        lyricsUp()
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun theSongArtLandingClosesTheArtistsSheet() {
        start(lyrics = true)
        artists("TSUKI", "Other")
        hold(backdropAt())
        answer(null)
        assertEquals("premise: the artists sheet is open", listOf("TSUKI", "Other"), shell.sheet.items)
        lyricsUp()
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun theSongArtLandingLeavesThePickSheetOpen() {
        start(lyrics = true)
        photo()
        hold(backdropAt())
        item(1)
        assertEquals("premise: the pick sheet is open", listOf("paste link", "browse", "from gallery"), shell.sheet.items)
        lyricsUp()
        assertTrue("the pick sheet stays", shell.sheet.shown)
        assertEquals("TSUKI", shell.sheet.title)
        assertEquals(listOf("paste link", "browse", "from gallery"), shell.sheet.items)
    }

    @Test
    fun anAnswerAfterTheSongArtLandedOpensNothing() {
        start(lyrics = true)
        artists("REJECTION")
        hold(backdropAt())
        lyricsUp()
        answer(rejection)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun anAnswerAfterTheArtistsChangedOpensNothing() {
        start()
        artists("REJECTION")
        hold(backdropAt())
        artists("Other")
        answer(rejection)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun anAnswerWhileAKitSheetIsUpOpensNothing() {
        start(lyrics = true, cover = false)
        artists("REJECTION")
        rule.runOnIdle { host().showLyrics(true) }
        settle(1000)
        assertEquals("premise: no song art shows", 0, shell.songArts)
        hold(aboveColumnAt())
        rule.runOnIdle { host().openOffset() }
        settle(1000)
        assertNotNull("premise: the kit offset sheet is up", host().fieldSheet)
        answer(rejection)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun anAnswerWhileAPhoneSheetIsUpLeavesThatSheet() {
        start()
        artists("REJECTION")
        hold(backdropAt())
        assertTrue("premise: a phone sheet opens", rule.runOnIdle { shell.sheet.open("Other Sheet", listOf("one")) {} })
        settle(500)
        answer(rejection)
        assertTrue(shell.sheet.shown)
        assertEquals("Other Sheet", shell.sheet.title)
    }

    @Test
    fun anAnswerAfterTheNowPlayingLeftOpensNothing() {
        start()
        artists("REJECTION")
        hold(backdropAt())
        rule.runOnIdle { host().back() }
        settle(1000)
        assertFalse("premise: the now playing left", shell.nav.pages.top?.let(host()::isNp) == true)
        answer(rejection)
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun thePhoneVariantWithAPhonePhotoOpensItsSheet() {
        start()
        phoneVariant()
        photo(ArtCache.Entry("name:yoasobi", "YOASOBI", null, Sources.DEEZER, null, "u", 1))
        hold(squareAt())
        assertTrue("a photo on screen asks no relist", asks.isEmpty())
        assertEquals("YOASOBI", shell.sheet.title)
        assertEquals(listOf("block image", "pick image"), shell.sheet.items)
        item(0)
        assertEquals(listOf("block YOASOBI"), calls)
    }

    @Test
    fun thePhoneVariantTakesTheSheetForThePhonesArtist() {
        start()
        phoneVariant()
        hold(squareAt())
        answer(null)
        assertEquals("YOASOBI", shell.sheet.title)
        item(1)
        assertEquals(Page.Browse(PickFor("YOASOBI", origin = ArtPusher.origin(Enums.Source.phone))), shell.nav.top)
    }

    @Test
    fun aHoldWhileThePlateTakesTheSlotAsksNothing() {
        start()
        artists("TSUKI")
        hold(backdropAt()) {
            checkNotNull(shell.volumeKey)(1)
            rule.waitForIdle()
            assertTrue("premise: the plate holds the slot at the hold time", shell.nav.pages.taken)
        }
        assertTrue(asks.isEmpty())
        assertFalse(shell.sheet.shown)
    }

    @Test
    fun aHoldWhoseDownDismissedThePlateReachesTheHook() {
        start()
        artists("TSUKI")
        checkNotNull(shell.volumeKey)(1)
        settle(400)
        assertTrue("premise: the plate is up", shell.plate())
        val at = bandAt()
        assertTrue("premise: the down is in the plate's gesture band", at.y / scale().ppu >= shell.hud.h - Tok.gesture_bottom)
        hold(at)
        assertFalse("the down dismissed the plate", shell.plate())
        assertEquals("the hold reached the hook", 1, asks.size)
    }

    private companion object {
        const val BODY = "[00:01.00]one\n[00:03.00]two\n"
        const val HOLD_PAST = 100L
        const val ABOVE_U = 20f
        const val COVER = 600
    }
}
