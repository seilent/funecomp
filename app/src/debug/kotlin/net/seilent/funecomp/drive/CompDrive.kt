package net.seilent.funecomp.drive

import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import net.seilent.funecomp.sources.ArtSources
import net.seilent.funecomp.sources.LyricSet
import net.seilent.funecomp.ui.CONNECTION_DAP
import net.seilent.funecomp.ui.CONNECTION_SETTINGS
import net.seilent.funecomp.ui.DriveParts
import net.seilent.funecomp.ui.ONLINE_PIVOTS
import net.seilent.funecomp.ui.STREAMING
import net.seilent.funecomp.ui.Screen
import net.seilent.funecomp.ui.connectionUnitRows
import net.seilent.funecomp.ui.settingText
import net.seilent.funecomp.ui.statusText
import net.seilent.funekit.drive.Drive
import net.seilent.funekit.drive.DriveHost
import net.seilent.funekit.drive.DriveLine
import net.seilent.funekit.drive.DriveNode
import net.seilent.funekit.drive.DriveSheet
import net.seilent.funekit.drive.DriveWindow
import net.seilent.funekit.drive.HostKey
import net.seilent.funekit.drive.Tags
import net.seilent.funekit.drive.screenId
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.Menu
import net.seilent.funekit.kit.stack.InputOrder
import net.seilent.funekit.kit.stack.PageStack
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.screens.eq.EqKind
import net.seilent.funekit.screens.host.HomeState
import net.seilent.funekit.screens.host.IdleClock
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.host.listingKey
import net.seilent.funekit.screens.music.hub.statusWord

private const val HOME = "home"
private const val OWN = "own."
private const val KIT_PAGE = "own.kit"
private const val LINK_PHASE = "own.link/phase"
private const val LINK_STATUS = "own.link/status"
private const val LINK_CARD = "own.link/card"
private const val LINK_QUEUE = "own.link/queue"
private const val LINK_ORIGIN = "own.link/origin"
private const val LINK_RECEIVER = "own.link/receiver"
private const val ASKED = "asked"
private const val NONE = "none"
private const val UNIT = "own.unit/"
private const val KIT_TOAST = "own.kittoast"
private const val EQ = "own.eq/"
private const val NP_WHEN_IDLE = "nowPlayingWhenIdle"
private const val GROUND = "ground"
private const val ON = "on"
private const val OFF = "off"
private val LAYERS = setOf("sheet", "send", "toast")
private val PASSES = setOf("toast", "pick.focus")
private val KEYS = setOf(HostKey.MEDIA_NEXT, HostKey.MEDIA_FAST_FORWARD)
private val KEPT = (
    listOf("device", "status", "phoneapp", "byebtoff", "pairhint", "remedy", "pairpath", "btsettings", "receiver", "online", "background", "media", "notification", "reconnect", "npidle", "update", "disconnect").map { "conn.$it" } +
    listOf("pick", "send", "info").map { "apps.$it" } +
    listOf("check", "info", "release").map { "update.$it" } +
    listOf("check", "info", "card", "path", "need", "send", "release", "autoupdate", "pick", "auto", "pre", "player.line", "player").map { "fw.$it" } +
    listOf("state", "line", "pct", "mb", "stop").map { "send.$it" } +
    (listOf(CONNECTION_DAP, CONNECTION_SETTINGS) + ONLINE_PIVOTS + STREAMING).map { "pivot.$it" } +
    ArtSources.ORDER.map { "art.src.$it" } +
    LyricSet.ORDER.map { "lyr.src.$it" } +
    listOf("art.clear", "art.picked", "art.blocked", "art.credits", "lyrics.copyright")
).toSet()

private var generations = 0L

internal fun compDrive(parts: DriveParts): () -> Unit {
    generations++
    return Drive.attach(CompHost(parts, generations), CompWindow(parts))
}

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

    override fun keys(): Set<HostKey> = KEYS

    override fun own(): List<DriveNode> {
        val link = parts.link()
        val d = parts.ctx().live()
        val rows = d.schema.rows.filter { it.key != null }
        val twice = rows.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        val page = (parts.nav.pages.top as? Screen.Own)?.let(::ownId) ?: KIT_PAGE
        val library = parts.music()?.library?.state?.value
        val origin = parts.music()?.player?.state?.value?.origin
        return buildList {
            add(DriveNode(LINK_PHASE, "", link.phase.name.lowercase(), emptyMap(), null))
            add(DriveNode(LINK_STATUS, "", statusText(link), emptyMap(), null))
            add(DriveNode(LINK_CARD, library?.let { statusWord(it.card, it.down) }.orEmpty(), library?.card?.name?.lowercase() ?: NONE, emptyMap(), null))
            add(DriveNode(LINK_QUEUE, "", library?.cardQueue?.toString() ?: NONE, emptyMap(), null))
            add(DriveNode(LINK_ORIGIN, "", origin?.let(::listingKey) ?: NONE, emptyMap(), null))
            add(DriveNode(LINK_RECEIVER, if (parts.ctx().control.receiverAsked) ASKED else "", if (!d.receiverMode) NONE else if (d.receiving) ON else OFF, emptyMap(), null))
            for (r in rows) {
                val key = r.key ?: continue
                if (key in twice) continue
                add(DriveNode(UNIT + key, r.label ?: key, d.settingText(r, d.settings.values[key], 0), emptyMap(), null))
            }
            val toast = parts.shell.hostToast
            val said = parts.eq().mapNotNull { it.said }
            if (toast.visible(SystemClock.uptimeMillis()) && !toast.isTrack && (toast.artist to toast.title) in said) add(DriveNode(KIT_TOAST, toast.artist, toast.title, emptyMap(), null))
            for (p in parts.eq().flatMap { it.pivots.value }) {
                add(DriveNode("$EQ${p.slot}/total", "", p.levels?.preamp10?.toString().orEmpty(), emptyMap(), null))
                add(DriveNode("$EQ${p.slot}/off", "", p.levels?.totalOff.orEmpty(), emptyMap(), null))
                add(DriveNode("$EQ${p.slot}/peak", "", p.levels?.peak10?.toString().orEmpty(), emptyMap(), null))
                add(DriveNode("$EQ${p.slot}/update", "", p.rows.firstOrNull { it.kind == EqKind.UpdatePreset }?.value.orEmpty(), emptyMap(), null))
            }
            val units = connectionUnitRows(d).mapNotNull { it.key }.map { "conn.unit.$it" }.toSet()
            addAll(Tags.read(parts.view, page, LAYERS) { it in KEPT || it in units })
        }
    }

    override fun sheet(): DriveSheet? {
        if (!parts.shell.sheet.shown) return null
        val d = parts.shell.sheet.drawn ?: return null
        val n = d.names
        val items = if (n?.items == true) d.items.indices.map { "$it" } else d.items
        val lines = d.lines.map { if (n != null && it.at in n.lines) DriveLine("", it.mixed) else DriveLine(it.text, it.mixed, it.value) }
        return DriveSheet(true, n?.kind ?: d.title, items, lines, d.values, d.focus)
    }

    override fun toast(): List<String> {
        val t = parts.shell.toast
        return if (t.up) listOf(t.title.ifEmpty { t.artist }).filter { it.isNotEmpty() } else emptyList()
    }

    override fun settings(): Map<String, String> = mapOf(NP_WHEN_IDLE to if (parts.ctx().control.npWhenIdle()) ON else OFF, GROUND to Ink.scheme.name.lowercase())
}
