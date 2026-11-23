package net.seilent.funecomp

import net.seilent.funecomp.state.EqSlots
import net.seilent.funecomp.ui.ONLINE_LYRICS
import net.seilent.funecomp.ui.ONLINE_SCROBBLING
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.PickFor
import net.seilent.funecomp.ui.debugPages
import net.seilent.funekit.screens.music.MusicPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugPagesTest {
    private val home = listOf(Page.Home)

    @Test
    fun everyNameMapsToItsStack() {
        val want = mapOf(
            "home" to home,
            "nowplaying" to home + Page.Kit(MusicPage.NowPlaying),
            "queue" to home + Page.Kit(MusicPage.NowPlaying) + Page.Queue,
            "music" to home + Page.Music,
            "playlists" to home + Page.Playlists,
            "settings" to home + Page.Settings,
            "eq" to home + Page.Settings + Page.Eq(HEADPHONES_PIVOT),
            "autoeq" to home + Page.Settings + Page.Eq(HEADPHONES_PIVOT) + Page.AutoEq(EqSlots.HEADPHONES),
            "connection" to home + Page.Connection,
            "art" to home + Page.Online(),
            "artpicked" to home + Page.Online() + Page.ArtPicked,
            "artblocked" to home + Page.Online() + Page.ArtBlocked,
            "artcredits" to home + Page.Online() + Page.ArtCredits,
            "scrobbling" to home + Page.Online(ONLINE_SCROBBLING),
            "firmware" to home + Page.Settings + Page.Firmware,
            "lyrics" to home + Page.Online(ONLINE_LYRICS),
            "online" to home + Page.Online(),
            "browse:TSUKI" to home + Page.Online() + Page.Browse(PickFor("TSUKI")),
        )
        want.forEach { (name, pages) -> assertEquals(name, pages, debugPages(name)) }
    }

    @Test
    fun anUnknownNameIsNull() {
        assertNull(debugPages("nowhere"))
        assertNull(debugPages(""))
    }
}
