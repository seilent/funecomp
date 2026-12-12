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
import net.seilent.funekit.drive.Tags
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
private const val KIT_PAGE = "own.kit"
private const val LINK_PHASE = "own.link/phase"
private const val LINK_STATUS = "own.link/status"
private const val UNIT = "own.unit/"
private const val NP_WHEN_IDLE = "nowPlayingWhenIdle"
private const val ON = "on"
private const val OFF = "off"
private val LAYERS = setOf("sheet", "send", "toast")
private val PASSES = setOf("toast", "pick.focus")
private val KEPT = setOf("art.clear", "art.picked", "art.blocked", "art.credits", "lyrics.copyright")
private val KEPT_UNDER = listOf("conn.", "apps.", "update.", "fw.", "art.src.", "lyr.src.", "send.", "pivot.")

private var generations = 0L

internal fun compDrive(parts: DriveParts): () -> Unit {
    generations++
    return Drive.attach(CompHost(parts, generations), CompWindow(parts))
}

private fun kept(tag: String): Boolean = tag in KEPT || KEPT_UNDER.any { tag.startsWith(it) }

private fun ownId(top: Screen.Own): String = OWN + top.page::class.simpleName.orEmpty().lowercase()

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
        is Screen.Own -> ownId(top)
        else -> null
    }

    override fun ownTop(): Boolean = parts.nav.pages.top is Screen.Own

    override fun hostOverlay(): Boolean = parts.shell.sheet.shown || parts.shell.sendHeld?.let { it.revision != 0 } == true

    override fun passes(): Set<String> = PASSES

    override fun own(): List<DriveNode> {
        val link = parts.link()
        val d = parts.ctx().live()
        val rows = d.schema.rows.filter { it.key != null }
        val twice = rows.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        val page = (parts.nav.pages.top as? Screen.Own)?.let(::ownId) ?: KIT_PAGE
        return buildList {
            add(DriveNode(LINK_PHASE, "", link.phase.name.lowercase(), emptyMap(), null))
            add(DriveNode(LINK_STATUS, "", statusText(link), emptyMap(), null))
            for (r in rows) {
                val key = r.key ?: continue
                if (key in twice) continue
                add(DriveNode(UNIT + key, r.label ?: key, d.settingText(r, d.settings.values[key], 0), emptyMap(), null))
            }
            addAll(Tags.read(parts.view, page, LAYERS, ::kept))
        }
    }

    override fun sheet(): DriveSheet? {
        if (!parts.shell.sheet.shown) return null
        val d = parts.shell.sheet.drawn ?: return null
        return DriveSheet(true, d.title, d.items, d.lines.map { DriveLine(it.text, it.mixed, it.value) }, d.values, d.focus)
    }

    override fun toast(): List<String> {
        val t = parts.shell.toast
        return if (t.up && t.title.isNotEmpty()) listOf(t.title) else emptyList()
    }

    override fun settings(): Map<String, String> = mapOf(NP_WHEN_IDLE to if (parts.ctx().control.npWhenIdle()) ON else OFF)
}
