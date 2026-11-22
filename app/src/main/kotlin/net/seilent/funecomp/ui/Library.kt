package net.seilent.funecomp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import net.seilent.funekit.gen.Tok
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibKey
import net.seilent.funecomp.state.LibList
import net.seilent.funecomp.state.ListLine

fun songs(n: Long) = "$n " + if (n == 1L) "song" else "songs"

@Composable
fun libList(device: DeviceState, control: Control, view: Int, parent: String): LibList? {
    val list = device.lib.pages[LibKey(view, parent)]
    LaunchedEffect(view, parent, device.lib.rev, list == null) {
        if (list == null && device.has("library")) control.libGet(view, parent, 0)
    }
    return list
}

class Ctx(val device: DeviceState, val control: Control, val nav: Nav, val sheet: SheetState, val toast: ToastState, val browse: BrowseSessions, val live: () -> DeviceState = { device })

@Composable
private fun LineRow(text: String, width: Float) {
    val ui = LocalUi.current
    Box(Modifier.enter().size(width.dp(), ui.px(Tok.rowHeight).dp()).testTag("line")) {
        RoleText(text, Roles.quickplayHint, Modifier.atBaseline(ui.px(Tok.hubEdge), ui.px(Tok.qpHintDrop)))
    }
}

internal fun playRefused(device: DeviceState, toast: ToastState): Boolean = refusal(device.playRefusal, toast)

private fun refusal(line: String?, toast: ToastState): Boolean {
    line ?: return false
    toast.show(line, "")
    return true
}

@Composable
fun Queue(ctx: Ctx) {
    val ui = LocalUi.current
    val s = ctx.device.playback.state
    val q = ctx.device.queue
    val total = (s.slots ?: q.total).toInt()
    val current = s.slot?.toInt() ?: -1
    val epoch = ctx.device.card.epoch
    LaunchedEffect(q.rev, s.queueRev, epoch) {
        if (ctx.device.has("queue") && q.items.isEmpty() && total > 0) ctx.control.queuePage(0)
    }
    var focus by rememberSaveable { mutableIntStateOf(current) }
    val visible = ((ui.h - ui.contentTop) / Tok.rowHeight).toInt().coerceAtLeast(1)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - visible + 1).coerceAtLeast(0))
    val count = "${if (total > 0 && current >= 0) current + 1 else 0} of $total"
    val line = ListLine.queue(s.card, s.slots)
    HubPage("queue", { ctx.nav.pop() }, count = count.takeIf { line == null }, status = ListLine.card(s.card)) {
        Rows(ui.contentTop, state) {
            if (line != null) item { LineRow(line, ui.px(ui.w)) }
            items(total) { i ->
                val item = q.items[i.toLong()]
                LaunchedEffect(item == null, i, epoch) {
                    if (item == null && ctx.device.has("queue")) ctx.control.queuePage(i / LIB_PAGE * LIB_PAGE)
                }
                val title = item?.title ?: ""
                ListRow(
                    title, Modifier.enter().testTag("queue.$i"), secondary = item?.artists?.joinToString(", ") ?: "", number = "${i + 1}", playing = i == current, focused = focus == i,
                    onTap = {
                        focus = i
                        if (!playRefused(ctx.live(), ctx.toast)) ctx.control.queueOp(Enums.QueueCmd.playAt, slot = i.toLong())
                    },
                    onLong = {
                        focus = i
                        val items = buildList {
                            add("remove" to { ctx.control.queueOp(Enums.QueueCmd.remove, slot = i.toLong()) })
                            if (i != current && i != current + 1 && item != null) {
                                val to = if (i < current) current else current + 1
                                add("play next" to { ctx.control.queueOp(Enums.QueueCmd.move, slot = i.toLong(), to = to.toLong()) })
                            }
                            if (i > 0) add("move up" to { ctx.control.queueOp(Enums.QueueCmd.move, slot = i.toLong(), to = i - 1L) })
                            if (i < total - 1) add("move down" to { ctx.control.queueOp(Enums.QueueCmd.move, slot = i.toLong(), to = i + 1L) })
                        }
                        ctx.sheet.open(title, items.map { it.first }) { items[it].second() }
                    },
                )
            }
        }
    }
}
