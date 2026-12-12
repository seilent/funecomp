package net.seilent.funecomp.drive

import android.view.View
import androidx.lifecycle.Lifecycle
import net.seilent.funecomp.ui.DriveParts
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.settingText
import net.seilent.funecomp.ui.statusText
import net.seilent.funekit.drive.Drive
import net.seilent.funekit.drive.DriveHost
import net.seilent.funekit.drive.DriveLine
import net.seilent.funekit.drive.DriveNode
import net.seilent.funekit.drive.DriveSheet
import net.seilent.funekit.drive.DriveWindow
import net.seilent.funekit.drive.screenId
import net.seilent.funekit.kit.Menu
import net.seilent.funekit.kit.stack.InputOrder
import net.seilent.funekit.kit.stack.PageStack
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.screens.host.HomeState
import net.seilent.funekit.screens.host.IdleClock
import net.seilent.funekit.screens.host.MusicHost

private const val HOME = "home"
private const val OWN = "own."
private const val LINK_PHASE = "own.link/phase"
private const val LINK_STATUS = "own.link/status"
private const val UNIT = "own.unit/"
private const val NP_WHEN_IDLE = "nowPlayingWhenIdle"
private const val ON = "on"
private const val OFF = "off"

private var generations = 0L

internal fun compDrive(parts: DriveParts): () -> Unit {
    generations++
    return Drive.attach(CompHost(parts, generations), CompWindow(parts))
}

private class CompWindow(private val parts: DriveParts) : DriveWindow {
    override val root: View get() = parts.view
    override val resumed: Boolean get() = parts.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
}

private class CompHost(private val parts: DriveParts, override val generation: Long) : DriveHost {
    override val arbiter: Arbiter get() = parts.arbiter
    override val stack: PageStack<*> get() = parts.nav.pages
    override val gate: InputOrder get() = parts.nav.gate
    override val music: MusicHost<*> get() = parts.host
    override val home: HomeState get() = parts.home
    override val menu: Menu get() = parts.shell.menuHost.menu
    override val idle: IdleClock? get() = parts.shell.idle

    override fun screen(top: Any?): String? = when (top) {
        null -> HOME
        is Screen.Music -> screenId(top.music.page)
        is Screen.Settings -> screenId(top.id)
        is Screen.Eq -> screenId(top.id)
        is Screen.Own -> OWN + top.page::class.simpleName.orEmpty().lowercase()
        else -> null
    }

    override fun own(): List<DriveNode> {
        val link = parts.link()
        val d = parts.ctx().live()
        return buildList {
            add(DriveNode(LINK_PHASE, "", link.phase.name.lowercase(), emptyMap(), null))
            add(DriveNode(LINK_STATUS, "", statusText(link), emptyMap(), null))
            for (r in d.schema.rows) {
                val key = r.key ?: continue
                add(DriveNode(UNIT + key, r.label ?: key, d.settingText(r, d.settings.values[key], 0), emptyMap(), null))
            }
        }
    }

    override fun sheet(): DriveSheet? {
        val s = parts.shell.sheet
        if (!s.shown) return null
        val drawn = s.drawn ?: return null
        return DriveSheet(true, s.title, s.items, drawn.map { DriveLine(it.text, it.mixed) }, s.itemValues, s.focus)
    }

    override fun toast(): List<String> {
        val t = parts.shell.toast
        return if (t.up) listOf(t.artist, t.title).filter { it.isNotEmpty() } else emptyList()
    }

    override fun settings(): Map<String, String> = mapOf(NP_WHEN_IDLE to if (parts.ctx().control.npWhenIdle()) ON else OFF)
}
