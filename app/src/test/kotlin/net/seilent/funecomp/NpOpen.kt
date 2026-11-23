package net.seilent.funecomp

import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.kit.stack.Turn
import net.seilent.funekit.screens.music.MusicPage

internal const val NP_FRAMES = 4

internal val KIT_NP = listOf(Page.Home, Page.Kit(MusicPage.NowPlaying))

internal fun firstTurn(shell: Shell, frames: Int = NP_FRAMES, frame: () -> Unit): Turn<Screen>? {
    repeat(frames) {
        frame()
        shell.nav.pages.turn?.let { return it }
    }
    return null
}

internal fun Shell.kitNp(s: Screen?): Boolean = (s != null) && checkNotNull(host).isNp(s)
