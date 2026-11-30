package net.seilent.funecomp

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.linkapi.Ids
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Err
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.sim.Library
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.PICK_IMAGE
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Row
import net.seilent.funekit.screens.music.MusicPage
import net.seilent.funekit.screens.music.overlay.ALBUM_NOT_DELETED
import net.seilent.funekit.screens.music.overlay.CARD_GONE
import net.seilent.funekit.screens.music.overlay.CUE_PART
import net.seilent.funekit.screens.music.overlay.DELETE
import net.seilent.funekit.screens.music.overlay.DELETE_ALBUM
import net.seilent.funekit.screens.music.overlay.DELETE_ALBUM_ASK
import net.seilent.funekit.screens.music.overlay.DELETE_SONG
import net.seilent.funekit.screens.music.overlay.KEEP_ALBUM
import net.seilent.funekit.screens.music.overlay.KEEP_SONG
import net.seilent.funekit.screens.music.overlay.READ_ONLY
import net.seilent.funekit.screens.music.overlay.SONG_NOT_DELETED
import net.seilent.funekit.screens.music.overlay.SheetFrom
import net.seilent.funekit.screens.music.overlay.SheetKind
import net.seilent.funekit.screens.music.overlay.SheetTarget
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.time.Duration
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class LibDeleteFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val lib = Library.synthetic()
    private val adan = lib.tracks.filter { it.album == "Windswept Adan" }
    private val song = adan[0]
    private val adanId = adan[0].id
    private val aobaId = Ids.id(Kind.Artist, "Ichiko Aoba")
    private val exitPages = listOf(Page.Home, Page.Music, Page.Kit(MusicPage.Artist(aobaId)), Page.Kit(MusicPage.Album(adanId)))
    private var t = 1_000L
    private var control by mutableStateOf<SimControl?>(null)
    private var shell by mutableStateOf(Shell())
    private var composed = false
    private val c: SimControl get() = control!!

    @Before
    fun setUp() = BindTokens.init(RuntimeEnvironment.getApplication(), JvmSeal(), Executor { it.run() })

    @After
    fun tearDown() = BindTokens.reset()

    private fun settle(ms: Long = 1000) {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun start(vararg faults: String, pages: List<Page> = listOf(Page.Home, Page.Music), minor: Int = 22, seed: Boolean = true): SimControl {
        BindTokens.get(SimControl.DELETE_KEY)?.let { BindTokens.drop(SimControl.DELETE_KEY, it) }
        val s = SimControl("ap80", lib, now = { t }, minor = minor, faults = (if (minor < 23) listOf("bind-window") else emptyList()) + faults)
        if (seed) s.sim.bindToken?.let { BindTokens.put(SimControl.DELETE_KEY, it) }
        shell = Shell(Nav(pages))
        control = s
        if (!composed) {
            composed = true
            rule.mainClock.autoAdvance = false
            rule.setContent {
                val sc = control ?: return@setContent
                key(sc, shell) { Box(Modifier.requiredSize(411.dp, 960.dp)) { App(sc.device, LinkView(Phase.LIVE), sc, shell) } }
            }
        }
        settle()
        rows(Listing.Artists)
        rows(Listing.Albums)
        return s
    }

    private fun rows(l: Listing): List<Row> = runBlocking {
        val v = c.music.library.view()
        v.page(l, 0, v.page(l, 0, 0).total).rows
    }

    private fun gen(): Long = c.music.library.generation.value

    private fun songTarget() = SheetTarget(SheetKind.Song, song.title, Listing.AlbumTracks(adanId), gen(), 0, song.id, Kind.Song, song.id, from = SheetFrom.Album, pinned = false)

    private fun albumTarget(id: Long = adanId) = rows(Listing.Albums).first { it.id == id }.let { r ->
        SheetTarget(SheetKind.Album, r.title, Listing.AlbumTracks(r.id), gen(), pin = Kind.Album, id = r.id, from = SheetFrom.Artist, pinned = false)
    }

    private fun artistTarget() = rows(Listing.Artists).first { it.id == aobaId }.let { r ->
        SheetTarget(SheetKind.Artist, r.title, Listing.ArtistTracks(r.id), gen(), pin = Kind.Artist, id = r.id, from = SheetFrom.Hub, pinned = false)
    }

    private fun sheet(target: SheetTarget) {
        assertTrue("premise: the sheet opens", rule.runOnIdle { checkNotNull(shell.host).openMusic(target) })
        settle()
    }

    private fun items(): List<String> = rule.runOnIdle { shell.menuHost.menu.items }

    private fun itemsOf(target: SheetTarget): List<String> {
        sheet(target)
        return items().also {
            rule.runOnIdle { shell.nav.pages.cut() }
            settle()
        }
    }

    private fun pick(word: String) {
        rule.runOnIdle {
            val i = shell.menuHost.menu.items.indexOf(word)
            check(i >= 0) { "$word not in ${shell.menuHost.menu.items}" }
            if (shell.menuHost.act(i)) shell.nav.pages.accept()
        }
        settle()
    }

    private fun confirm(target: SheetTarget) {
        sheet(target)
        pick(DELETE)
        pick(if (target.kind == SheetKind.Album) DELETE_ALBUM else DELETE_SONG)
    }

    private fun shown(): Boolean = rule.runOnIdle { shell.nav.pages.overlay != null }

    private fun sent() = c.deleteSent.map { it.first }

    private fun last(name: String): Node = c.deleteSent.last { it.first == name }.second

    private fun toast() = shell.hostToast.artist to shell.hostToast.title

    private fun snapMove() {
        rule.runOnUiThread {
            c.sim.rescan(null)
            c.push(Msg.STATE, c.sim.state())
        }
        settle()
    }

    private fun rescan() {
        t += 2_000
        rule.runOnUiThread { c.tick() }
        settle()
    }

    @Test
    fun deleteIsOnSongAndAlbumSheetsOnlyAndPickImageOnArtistsOnly() {
        start()
        assertEquals(DELETE, itemsOf(songTarget()).last())
        assertEquals(DELETE, itemsOf(albumTarget()).last())
        val artist = itemsOf(artistTarget())
        assertFalse(DELETE in artist)
        assertEquals(PICK_IMAGE, artist.last())
        assertFalse(PICK_IMAGE in itemsOf(songTarget()))
        assertFalse(PICK_IMAGE in itemsOf(albumTarget()))
        val genre = SheetTarget(SheetKind.Genre, "Folk", Listing.GenreTracks(Ids.id(Kind.Genre, "Folk")), gen(), id = Ids.id(Kind.Genre, "Folk"), from = SheetFrom.Hub, pinned = false)
        val genreItems = itemsOf(genre)
        assertFalse(DELETE in genreItems)
        assertFalse(PICK_IMAGE in genreItems)
    }

    @Test
    fun noDeleteAndAMinor17DapLeaveTheItemOut() {
        val first = lib.tracks[0].id
        start("no-delete=${java.lang.Long.toUnsignedString(first)}")
        assertFalse(DELETE in itemsOf(albumTarget(first)))
        assertEquals(DELETE, itemsOf(albumTarget()).last())
        start(minor = 17)
        assertFalse(DELETE in itemsOf(albumTarget()))
        assertFalse(DELETE in itemsOf(songTarget()))
    }

    @Test
    fun theConfirmsCountTheAlbumsSongsAndFocusKeep() {
        start()
        sheet(albumTarget())
        pick(DELETE)
        rule.runOnIdle {
            val m = shell.menuHost.menu
            assertEquals(DELETE_ALBUM_ASK, m.title)
            assertEquals(listOf("Windswept Adan", "4 songs", DELETE_ALBUM, KEEP_ALBUM), m.items)
            assertEquals(KEEP_ALBUM, m.items[m.focus.row])
        }
        pick(KEEP_ALBUM)
        sheet(songTarget())
        pick(DELETE)
        assertEquals(listOf(song.title, DELETE_SONG, KEEP_SONG), items())
        pick(KEEP_SONG)
        assertTrue(sent().isEmpty())
    }

    @Test
    fun aSeededTokenSendsTheSongAndAlbumTags() {
        start()
        confirm(songTarget())
        val s = last("LIB_DELETE")
        assertEquals(song.id, s.long(Tags.LibDelete.track))
        assertNull(s.long(Tags.LibDelete.album))
        assertNull(s.long(Tags.LibDelete.count))
        assertEquals(c.device.lib.snap, s.long(Tags.LibDelete.snapRev))
        assertArrayEquals(c.sim.bindToken, s.bytes(Tags.LibDelete.bindToken))
        assertEquals(c.device.hello!!.bootId, s.long(Tags.LibDelete.bootId))
        assertEquals(listOf("LIB_DELETE"), c.parkedNames)
        c.answer()
        settle()
        start()
        confirm(albumTarget())
        val a = last("LIB_DELETE")
        assertNull(a.long(Tags.LibDelete.track))
        assertEquals(adanId, a.long(Tags.LibDelete.album))
        assertEquals(4L, a.long(Tags.LibDelete.count))
        assertArrayEquals(c.sim.bindToken, a.bytes(Tags.LibDelete.bindToken))
        assertEquals(Proto.libDeleteMs + Proto.requestTimeoutMs.toLong(), c.deleteTimeouts.last())
    }

    @Test
    fun theDeleteAnswersToastInTheKitsWords() {
        val cases = listOf(
            listOf("del-failed=1") to ("1 $SONG_NOT_DELETED" to "Windswept Adan"),
            listOf("del-failed=4") to (ALBUM_NOT_DELETED to "Windswept Adan"),
            listOf("del-cue=${java.lang.Long.toUnsignedString(adan[1].id)}") to (ALBUM_NOT_DELETED to CUE_PART),
            listOf("del-readonly") to (ALBUM_NOT_DELETED to READ_ONLY),
            listOf("del-changed") to (ALBUM_NOT_DELETED to "Windswept Adan"),
            listOf("del-path") to (ALBUM_NOT_DELETED to "Windswept Adan"),
        )
        for ((faults, line) in cases) {
            start(*faults.toTypedArray())
            confirm(albumTarget())
            if (c.parkedNames.isNotEmpty()) c.answer()
            settle()
            assertEquals(faults.toString(), line, toast())
        }
        start("del-failed=1")
        confirm(songTarget())
        c.answer()
        settle()
        assertEquals(SONG_NOT_DELETED to song.title, toast())
    }

    @Test
    fun aDoneDeleteShowsNoNotDeletedLine() {
        start()
        confirm(songTarget())
        c.answer()
        settle()
        assertEquals(listOf("LIB_DELETE"), sent())
        assertFalse(toast().first.endsWith("not deleted"))
        assertFalse(c.deleteWaiting)
    }

    @Test
    fun aDownCardIsCardNotAvailableAndSendsNothing() {
        start()
        rule.runOnUiThread { c.push(Msg.STATE, c.device.playback.state.copy(card = Enums.Card.busy).encode()) }
        settle()
        confirm(songTarget())
        assertEquals(CARD_GONE to "", toast())
        assertTrue(sent().isEmpty())
    }

    @Test
    fun withNoTokenTheDapIsAskedAndTheAllowSendsOneDelete() {
        start(seed = false)
        confirm(songTarget())
        assertEquals("confirm on the dap" to song.title, toast())
        assertEquals(listOf("BIND_ASK"), sent())
        assertEquals(Proto.svcReplyMs + Proto.requestTimeoutMs.toLong(), c.deleteTimeouts.last())
        c.answer()
        settle()
        assertArrayEquals(c.sim.bindToken, BindTokens.get(SimControl.DELETE_KEY))
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent())
        c.answer()
        settle()
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent())
        assertFalse(c.deleteWaiting)
    }

    @Test
    fun atMinor23TheAskShowsNoConfirmToastAndItsTokenSendsTheDelete() {
        start(minor = 23, seed = false)
        val shows = shell.hostToast.shows
        confirm(songTarget())
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent())
        assertEquals(shows, shell.hostToast.shows)
        assertArrayEquals(c.sim.bindToken, BindTokens.get(SimControl.DELETE_KEY))
        assertEquals(listOf("LIB_DELETE"), c.parkedNames)
        c.answer()
        settle()
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent())
        assertFalse(c.deleteWaiting)
    }

    @Test
    fun aRefusedTokenIsDroppedAndOneAskSendsTheDelete() {
        start(seed = false)
        BindTokens.put(SimControl.DELETE_KEY, ByteArray(16) { 7 })
        confirm(songTarget())
        assertEquals(listOf("LIB_DELETE", "BIND_ASK"), sent())
        c.answer()
        settle()
        assertEquals(listOf("LIB_DELETE", "BIND_ASK", "LIB_DELETE"), sent())
        assertArrayEquals(c.sim.bindToken, last("LIB_DELETE").bytes(Tags.LibDelete.bindToken))
    }

    @Test
    fun theBindAskEndsToastTheirLinesAfterAPageChangeToo() {
        for ((fault, line) in listOf("bind=screen" to LibDeletes.WAKE, "bind=keep" to Apps.DECLINED, "bind=busy" to Apps.BUSY_STOP)) {
            start(fault, pages = exitPages, seed = false)
            confirm(songTarget())
            rule.runOnUiThread { shell.nav.pop() }
            settle()
            if (c.parkedNames.isNotEmpty()) c.answer()
            settle()
            assertEquals(fault, SONG_NOT_DELETED to line, toast())
            assertEquals(fault, listOf("BIND_ASK"), sent())
        }
        start(seed = false)
        confirm(songTarget())
        rule.runOnUiThread { c.unlink() }
        settle()
        assertEquals(SONG_NOT_DELETED to Apps.NO_ANSWER, toast())
        assertEquals(listOf("BIND_ASK"), sent())
    }

    @Test
    fun aDeleteWithNoAnswerToastsNoAnswerAndTheItemIsGoneWhileItWaits() {
        start()
        confirm(songTarget())
        assertEquals(listOf("LIB_DELETE"), sent())
        assertFalse(DELETE in itemsOf(albumTarget()))
        rule.runOnUiThread { c.unlink() }
        settle()
        assertEquals(SONG_NOT_DELETED to Apps.NO_ANSWER, toast())
        assertEquals(listOf("LIB_DELETE"), sent())
        assertFalse(c.deleteWaiting)
    }

    @Test
    fun aCaptureGoneStaleDuringTheWaitIsRefusedAndSendsNoDelete() {
        start(seed = false)
        confirm(songTarget())
        snapMove()
        c.answer()
        settle()
        assertEquals(listOf("BIND_ASK"), sent())
        assertEquals(SONG_NOT_DELETED to song.title, toast())
    }

    @Test
    fun aStopThenAllowSendsTheDeleteAndItsOutcomeShowsAfterTheStart() {
        start("del-failed=1", seed = false)
        confirm(songTarget())
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        c.answer()
        c.answer()
        assertEquals(listOf("BIND_ASK", "LIB_DELETE"), sent())
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
        assertEquals(SONG_NOT_DELETED to song.title, toast())
        assertFalse(c.deleteWaiting)
    }

    @Test
    fun aSnapMoveAHelloAndAnUnlinkCloseTheLibrarySheets() {
        start()
        sheet(songTarget())
        assertTrue(shown())
        snapMove()
        assertFalse(shown())
        sheet(songTarget())
        pick(DELETE)
        assertTrue(shown())
        rule.runOnUiThread { c.rehello() }
        settle()
        assertFalse(shown())
        sheet(songTarget())
        assertTrue(shown())
        rule.runOnUiThread { c.unlink() }
        settle()
        assertFalse(shown())
        assertTrue(sent().isEmpty())
    }

    @Test
    fun anAlbumDeleteThatEmptiesItsArtistLeavesTheAlbumAndTheArtistAtTheRescan() {
        start(pages = exitPages)
        confirm(albumTarget())
        c.answer()
        settle()
        assertEquals("the album is listed until the rescan", exitPages, shell.nav.stack)
        rescan()
        assertEquals(listOf(Page.Home, Page.Music), shell.nav.stack)
        assertFalse(c.deleteWaiting)
    }

    @Test
    fun aBusyExitReadStaysOwedAndLogsAndANewCardDropsIt() {
        start(pages = exitPages)
        confirm(albumTarget())
        c.answer()
        settle()
        c.fail(Msg.LIB_GET, Err.busy, FAILS)
        rescan()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Proto.backoffMs.first()))
        settle()
        assertEquals(exitPages, shell.nav.stack)
        assertTrue(ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("album $adanId exit read:") })
        rule.runOnUiThread {
            c.sim.restart()
            c.unlink()
            c.rehello()
        }
        settle()
        c.fail(Msg.LIB_GET, Err.busy, 0)
        snapMove()
        assertEquals("a new card drops the owed exits", exitPages, shell.nav.stack)
    }

    @Test
    fun anExitReadOnNoLibraryKeepsThePagesUntilTheNextGenerationReadsThem() {
        start(pages = exitPages)
        confirm(albumTarget())
        c.answer()
        settle()
        c.fail(Msg.LIB_GET, Err.noLibrary, FAILS)
        rescan()
        assertEquals("no library says nothing about the album", exitPages, shell.nav.stack)
        assertTrue(ShadowLog.getLogsForTag(Remote.TAG).any { it.msg.startsWith("album $adanId exit read:") })
        c.fail(Msg.LIB_GET, Err.noLibrary, 0)
        snapMove()
        assertEquals(listOf(Page.Home, Page.Music), shell.nav.stack)
    }

    private companion object {
        const val FAILS = 1000
    }
}
