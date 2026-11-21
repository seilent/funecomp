package net.seilent.funecomp

import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NavTest {
    @Test
    fun aHomeRootIsTheKitHomeUnderThePages() {
        val nav = Nav(listOf(Page.Home, Page.Settings, Page.ArtCredits))
        assertEquals(listOf(Page.Home, Page.Settings, Page.ArtCredits), nav.stack)
        assertEquals(listOf(Screen.Own(Page.Settings), Screen.Own(Page.ArtCredits)), nav.pages.pages.toList())
        assertEquals(Page.ArtCredits, nav.top)
    }

    @Test
    fun aGatedRootIsAPageOverTheKitHome() {
        val nav = Nav(listOf(Page.Connection))
        assertEquals(listOf(Page.Connection), nav.stack)
        assertEquals(listOf(Screen.Own(Page.Connection, root = true)), nav.pages.pages.toList())
        assertEquals(Page.Connection, nav.top)
    }
}
