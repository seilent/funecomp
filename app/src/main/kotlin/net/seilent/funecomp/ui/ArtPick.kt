package net.seilent.funecomp.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import net.seilent.funecomp.DriveSeam
import net.seilent.funecomp.art.Forward
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.push.ArtPusher
import net.seilent.funecomp.sources.YouTubeArt
import net.seilent.funekit.Roles as KitRoles
import net.seilent.funekit.Scale
import net.seilent.funekit.artist.BrowseFeed
import net.seilent.funekit.artist.Crop
import net.seilent.funekit.artist.Names
import net.seilent.funekit.artist.Rect
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.Edges
import net.seilent.funekit.kit.tileGlow
import net.seilent.funekit.kit.touch.idWord
import net.seilent.funekit.screens.host.IdleHold
import net.seilent.funekit.screens.host.LocalBleed
import net.seilent.funekit.screens.host.bleed
import net.seilent.funekit.screens.music.hub.HubGrid
import net.seilent.funekit.screens.music.overlay.ExtraSheet

const val PICK_IMAGE = "pick photo"
const val UNDO_PICK = "undo pick"
const val BLOCK_IMAGE = "block photo"
const val WRONG_ARTIST = "wrong artist"
const val KEEP_CARD_IMAGE = "keep card photo"
const val USE_PHONE_IMAGE = "use phone photo"
const val CARD_IMAGE_LINE = "a different photo on the card"
const val TRY_AGAIN = "try again"
const val PICKED = "picked"
const val NO_IMAGE = "no photo"
const val LINK_BROKEN = "broken link"
private const val PASTE_LINK = "paste link"
private const val BROWSE = "browse"
private const val BROWSE_HEAD_BASELINE = 35f
private const val BROWSE_TILE_DROP = 5f
private const val PICK = "pick"
private const val PICK_X = 75f
private const val PICK_GAP = 16f
private const val NEXT_IMAGE = "next photo"
private const val RESET = "reset"
private const val EXCLUDE_DP = 200f
private const val FROM_GALLERY = "from gallery"
private val PICKS = listOf(PASTE_LINK, BROWSE, FROM_GALLERY)
private const val NO_IMAGES = "no photos"
private const val YOUTUBE_UNAVAILABLE = "youtube search failed"
private const val CANCEL = "cancel"
private const val STATE_TAG = "pick.state"
private const val PREVIEW = "pick.preview"
private const val IME_KEY = "ime"
private const val YOUTUBE_SEARCH = YouTubeArt.SEARCH
private val LINK = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

internal var browseCols: (Scale) -> Int = { HubGrid(it).cols }

internal object ArtSheet

fun artistTargets(s: State): List<PickFor> =
    s.artists.withIndex().filter { (_, n) -> n.isNotBlank() && n.trim().lowercase() !in Forward.PLACEHOLDERS }.map { (i, n) -> PickFor(n, s.mbids.getOrNull(i), origin = ArtPusher.origin(s.source)) }

fun artistChooser(ctx: Ctx, owner: Any? = null) {
    val s = ctx.device.playback.state
    val artists = artistTargets(s)
    when (artists.size) {
        0 -> {}
        1 -> pickSheet(ctx, artists.single())
        else -> ctx.sheet.open(s.artist.orEmpty(), artists.map { it.name }, owner = owner, titleMixed = true, named = SheetNames(PHOTO_SHEET, items = true)) { pickSheet(ctx, artists[it]) }
    }
}

fun pickSheet(ctx: Ctx, target: PickFor, rise: Boolean = false) = ctx.sheet.open(target.name, PICKS, titleMixed = true, rise = rise, named = SheetNames(PHOTO_SHEET)) { pickAt(ctx, target, it) }

fun pickExtra(ctx: Ctx, target: PickFor) = ExtraSheet(target.name, PICKS) {
    ctx.nav.pages.cut()
    pickAt(ctx, target, it)
    false
}

private fun pickAt(ctx: Ctx, target: PickFor, i: Int) {
    when (i) {
        0 -> pasteLink(ctx, target)
        1 -> ctx.nav.push(Page.Browse(target))
        else -> resolving(ctx, target) { done -> ctx.control.pickGallery(done) }
    }
}

private fun pasteLink(ctx: Ctx, target: PickFor) = ctx.sheet.openEntry(PASTE_LINK) {
    Entry("", keyboard = KeyboardType.Uri) { text ->
        resolving(ctx, target) { done -> ctx.control.pickLink(text, target.name, done) }
    }
}

private fun resolving(ctx: Ctx, target: PickFor, fromBrowse: Boolean = false, start: ((Previewed) -> Unit) -> () -> Unit) {
    val token = Any()
    var cancel: () -> Unit = {}
    if (!ctx.sheet.open(target.name, listOf(CANCEL), info = listOf(LOADING), onDismiss = { cancel() }, owner = token, titleMixed = true, named = SheetNames(PHOTO_SHEET)) { cancel() }) return
    cancel = start { p ->
        if (!ctx.sheet.owns(token)) return@start
        ctx.sheet.closeIf(token)
        when (p) {
            is Previewed.Ok -> ctx.nav.push(Page.PickPreview(target, p.previews, fromBrowse))
            is Previewed.Refused -> ctx.toast.show(target.name, p.reason)
            Previewed.Closed -> {}
        }
    }
}

@Composable
fun PickPreviewPage(ctx: Ctx, page: Page.PickPreview) {
    val ui = LocalUi.current
    IdleHold(ctx.idle, ctx.nav.top == page, LocalUptime.current)
    var at by remember(page) { mutableIntStateOf(0) }
    val windows = remember(page) { mutableStateMapOf<Int, Offset>() }
    val own = LocalOwn.current
    SideEffect {
        own.focus = at
        own.rows = { listOf(previewRow(ui, page, at, windows[at])) }
    }
    val shown = page.previews[at.coerceIn(0, page.previews.lastIndex)]
    val two = page.previews.size > 1
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = textStyle(Roles.dialogItem, white(Roles.dialogItem.alpha))
    val pick = measurer.measure(shown(PICK, Roles.dialogItem.case), style)
    val next = measurer.measure(shown(NEXT_IMAGE, Roles.dialogItem.case), style)
    val x = ui.px(PICK_X)
    val baseline = ui.px(ui.h - Tok.edge)
    val top = if (two) baseline - ui.px(Tok.settingsPitch) else baseline
    val photoH = (top - pick.firstBaseline - ui.px(Tok.edge)).coerceAtLeast(0f)
    val frameW = ui.px(ui.w)
    val src = shown.source
    val win = shown.window
    val home = win?.let { Offset(it.left.toFloat(), it.top.toFloat()) }
    val moved = home != null && windows[at]?.let { (it - home).getDistance() > 0.5f } == true
    Box(Modifier.fillMaxSize().testTag("pick.page")) {
        Box(Modifier.fillMaxSize().bleed(LocalBleed.current).background(Black))
        if (src != null && win != null && home != null) {
            val band = minOf(EXCLUDE_DP * density.density, photoH)
            val bandTop = (photoH - band) / 2
            val scale = minOf(frameW / win.width, photoH / win.height)
            val dw = win.width * scale
            val dh = win.height * scale
            val across = win.width < src.width
            val down = win.height < src.height
            val shownAt = at
            Box(
                Modifier.size(frameW.dp(), photoH.dp()).testTag(PREVIEW).pointerInput(page, shownAt, across, down, scale) {
                    if (!across && !down) return@pointerInput
                    val move = { d: Float ->
                        if (ctx.nav.top == page && !ctx.nav.pages.moving) {
                            val o = windows[shownAt] ?: home
                            windows[shownAt] = if (across) Offset((o.x - d / scale).coerceIn(0f, (src.width - win.width).toFloat()), o.y) else Offset(o.x, (o.y - d / scale).coerceIn(0f, (src.height - win.height).toFloat()))
                        }
                    }
                    if (across) detectHorizontalDragGestures(onDragStart = { DriveSeam.hit(PREVIEW) }) { c, d -> c.consume(); move(d) } else detectVerticalDragGestures(onDragStart = { DriveSeam.hit(PREVIEW) }) { c, d -> c.consume(); move(d) }
                }.drawBehind {
                    val o = windows[shownAt] ?: home
                    drawImage(src, IntOffset(o.x.roundToInt(), o.y.roundToInt()), IntSize(win.width, win.height), IntOffset(((frameW - dw) / 2).roundToInt(), ((photoH - dh) / 2).roundToInt()), IntSize(dw.roundToInt(), dh.roundToInt()))
                },
            )
            Box(Modifier.at(0f, bandTop).size((frameW / 2).dp(), band.dp()).systemGestureExclusion().testTag("pick.exclude"))
            Box(Modifier.at(frameW / 2, bandTop).size((frameW / 2).dp(), band.dp()).systemGestureExclusion().testTag("pick.exclude"))
        } else {
            shown.image?.let { Image(it, null, Modifier.size(frameW.dp(), photoH.dp()).testTag(PREVIEW), contentScale = ContentScale.Fit) }
        }
        BackRing { ctx.nav.pop() }
        val pickPress = rememberPress()
        val nextPress = rememberPress()
        val resetPress = rememberPress()
        RoleText(
            PICK,
            Roles.dialogItem,
            Modifier.atBaseline(x, baseline).press({
                if (ctx.nav.top != page || ctx.nav.pages.moving) return@press
                val o = windows[at]
                val point = if (src != null && win != null && moved && o != null) Crop.point(src.width, src.height, Rect(o.x.roundToInt(), o.y.roundToInt(), win.width, win.height), shown.faceY) else null
                ctx.control.pick(page.target, shown.offer, point)
                val under = ctx.nav.stack.getOrNull(ctx.nav.stack.size - 2)
                ctx.nav.pop()
                if (page.fromBrowse && under == Page.Browse(page.target)) ctx.nav.pop()
            }, press = pickPress, tag = "pick.label"),
            glow = pickPress.word,
        )
        if (two) {
            RoleText(shown.offer.label, Roles.dialogItem, Modifier.atBaseline(x, top).testTag("pick.source"), alpha = Roles.dialogItem.dim)
            RoleText(NEXT_IMAGE, Roles.dialogItem, Modifier.atBaseline(x + pick.size.width + ui.px(PICK_GAP), baseline).press({ at = (at + 1) % page.previews.size }, press = nextPress, tag = "pick.next"), glow = nextPress.word)
        }
        if (moved) {
            val rx = x + pick.size.width + ui.px(PICK_GAP) + if (two) next.size.width + ui.px(PICK_GAP) else 0f
            RoleText(RESET, Roles.dialogItem, Modifier.atBaseline(rx, baseline).press({ windows.remove(at) }, press = resetPress, tag = "pick.reset"), glow = resetPress.word)
        }
    }
}

enum class SearchState { Tiles, NoResults, Unavailable }

@Stable
class BrowseSession {
    var query by mutableStateOf("")
    var draft by mutableStateOf("")
    var sections by mutableStateOf<List<String>>(emptyList())
    val tiles = mutableStateMapOf<String, SnapshotStateList<BrowseTile>>()
    var search by mutableStateOf<SearchState?>(null)
    var ended by mutableStateOf<Boolean?>(null)
    var engaged by mutableStateOf(false)
    var focus by mutableStateOf<Pair<String, Int>?>(null)
    val list = LazyListState(0, 0)
    internal var drawn = 0
    internal var anchor: Pair<Any, Int>? = null
    internal val shown = HashSet<String>()
    var live by mutableStateOf(true)
        private set
    internal var cancel: () -> Unit = {}
    internal var begin: (BrowseSession) -> () -> Unit = { {} }

    fun add(section: String, t: BrowseTile) {
        tiles.getOrPut(section) { mutableStateListOf() } += t
    }

    fun searched(outcome: BrowseFeed.Search) {
        search = when (outcome) {
            is BrowseFeed.Search.Matches -> SearchState.Tiles
            BrowseFeed.Search.NoResults -> SearchState.NoResults
            is BrowseFeed.Search.Unavailable -> SearchState.Unavailable
        }
    }

    fun end(ok: Boolean) {
        if (!ok && search == null && YOUTUBE_SEARCH in sections) search = SearchState.Unavailable
        ended = ok
    }

    fun stop() {
        if (!live) return
        live = false
        cancel()
    }
}

@Stable
class BrowseSessions {
    private val map = mutableStateMapOf<String, BrowseSession>()

    operator fun get(key: String): BrowseSession? = map[key]

    fun start(key: String, query: String, begin: (BrowseSession) -> () -> Unit) {
        val old = map[key]
        old?.stop()
        val s = BrowseSession()
        s.query = query
        s.draft = old?.draft ?: query
        s.begin = begin
        map[key] = s
        s.cancel = begin(s)
        if (!s.live) s.cancel()
    }

    fun sync(stack: List<Page>, keep: Set<String>) {
        val on = stack.indices.filter { runs(stack, it) }.map { "$it/${stack[it]}" }.toSet()
        for ((k, s) in map.toList()) {
            if (k !in on) s.stop() else if (!s.live) start(k, s.query, s.begin)
            if (k !in keep) map.remove(k)
        }
    }

    fun stopAll() {
        map.values.forEach { it.stop() }
        map.clear()
    }

    companion object {
        fun runs(stack: List<Page>, i: Int): Boolean {
            val p = stack.getOrNull(i) as? Page.Browse ?: return false
            if (i == stack.lastIndex) return true
            val over = stack.getOrNull(i + 1) as? Page.PickPreview ?: return false
            return i + 1 == stack.lastIndex && over.fromBrowse && over.target == p.target
        }
    }
}

private sealed interface BrowseItem {
    val key: String

    class Head(val section: String) : BrowseItem {
        override val key = "h:$section"
    }

    class Gap(val section: String) : BrowseItem {
        override val key = "g:$section"
    }

    class Row(val section: String, val row: Int, val tiles: List<BrowseTile>) : BrowseItem {
        override val key = "$section:$row"
    }

    class Line(val text: String) : BrowseItem {
        override val key = "l:$text"
    }
}

private fun BrowseItem.height(g: HubGrid) = when (this) {
    is BrowseItem.Head -> BROWSE_HEAD_BASELINE + BROWSE_TILE_DROP
    is BrowseItem.Gap -> Tok.qpSectionGap - BROWSE_HEAD_BASELINE - (g.pitch - g.cellH) / g.s.stdPpu
    is BrowseItem.Row -> g.pitch / g.s.stdPpu
    is BrowseItem.Line -> Tok.rowHeight
}

internal fun browseRows(s: BrowseSession?, cols: Int, g: HubGrid): List<OwnRow> {
    val items = s?.let { browseItems(it, cols) } ?: emptyList()
    if (s == null || items.none { it is BrowseItem.Row }) {
        return listOf(OwnRow.State(if (s?.ended == null) LOADING else if (s.search == SearchState.Unavailable) YOUTUBE_UNAVAILABLE else NO_IMAGES))
    }
    return items.map { item ->
        when (item) {
            is BrowseItem.Head -> OwnRow.Head(Sources.label(item.section), item.height(g), BROWSE_HEAD_BASELINE)
            is BrowseItem.Gap -> OwnRow.Space(item.height(g))
            is BrowseItem.Row -> OwnRow.Tiles(item.tiles, item.tiles.indices.firstOrNull { s.focus == item.section to item.row * cols + it } ?: -1, item.height(g))
            is BrowseItem.Line -> OwnRow.State(item.text)
        }
    }
}

internal fun previewModel(ui: Ui, page: Page.PickPreview, st: OwnState) = OwnModel("", st.rows?.invoke() ?: listOf(previewRow(ui, page, 0, null)), top = 0f)

internal fun previewRow(ui: Ui, page: Page.PickPreview, at: Int, window: Offset?) = OwnRow.Paint(ui.h) { ink ->
    val shown = page.previews[at.coerceIn(0, page.previews.lastIndex)]
    val two = page.previews.size > 1
    val pick = ink.text(shown(PICK, Roles.dialogItem.case), KitRoles.dialogItem)
    val next = ink.text(shown(NEXT_IMAGE, Roles.dialogItem.case), KitRoles.dialogItem)
    val x = ui.px(PICK_X)
    val baseline = ui.px(ui.h - Tok.edge)
    val top = if (two) baseline - ui.px(Tok.settingsPitch) else baseline
    val photoH = (top - pick.firstBaseline - ui.px(Tok.edge)).coerceAtLeast(0f)
    val frameW = ui.px(ui.w)
    val drop = ui.scale.headerDrop.toFloat()
    drawRect(Black, Offset(0f, -drop), Size(size.width, size.height + drop))
    val src = shown.source
    val win = shown.window
    if (src != null && win != null) {
        val o = window ?: Offset(win.left.toFloat(), win.top.toFloat())
        val scale = minOf(frameW / win.width, photoH / win.height)
        val dw = win.width * scale
        val dh = win.height * scale
        drawImage(src, IntOffset(o.x.roundToInt(), o.y.roundToInt()), IntSize(win.width, win.height), IntOffset(((frameW - dw) / 2).roundToInt(), ((photoH - dh) / 2).roundToInt()), IntSize(dw.roundToInt(), dh.roundToInt()))
    } else {
        shown.image?.let { img ->
            val scale = minOf(frameW / img.width, photoH / img.height)
            val dw = img.width * scale
            val dh = img.height * scale
            drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset(((frameW - dw) / 2).roundToInt(), ((photoH - dh) / 2).roundToInt()), IntSize(dw.roundToInt(), dh.roundToInt()))
        }
    }
    drawText(pick, Color.White, Offset(x, baseline - pick.firstBaseline), Roles.dialogItem.alpha)
    if (two) {
        val source = ink.text(shown(shown.offer.label, Roles.dialogItem.case), KitRoles.dialogItem)
        drawText(source, Color.White, Offset(x, top - source.firstBaseline), Roles.dialogItem.dim)
        drawText(next, Color.White, Offset(x + pick.size.width + ui.px(PICK_GAP), baseline - next.firstBaseline), Roles.dialogItem.alpha)
    }
    if (window != null && win != null && (window - Offset(win.left.toFloat(), win.top.toFloat())).getDistance() > 0.5f) {
        val reset = ink.text(shown(RESET, Roles.dialogItem.case), KitRoles.dialogItem)
        val rx = x + pick.size.width + ui.px(PICK_GAP) + if (two) next.size.width + ui.px(PICK_GAP) else 0f
        drawText(reset, Color.White, Offset(rx, baseline - reset.firstBaseline), Roles.dialogItem.alpha)
    }
}

internal fun browseModel(page: Page.Browse, st: OwnState) = OwnModel(page.target.name, st.rows?.invoke() ?: listOf(OwnRow.State(LOADING)))

private fun browseItems(s: BrowseSession, cols: Int): List<BrowseItem> = buildList {
    for (section in s.sections) {
        val tiles = s.tiles[section].orEmpty()
        val search = section == YOUTUBE_SEARCH
        val head = if (search) null else if (section == YouTubeArt.SOURCE) YouTubeArt.SOURCE else section
        val group = if (section == YouTubeArt.SOURCE) tiles.isNotEmpty() || s.tiles[YOUTUBE_SEARCH].orEmpty().isNotEmpty() || s.search == SearchState.Unavailable else tiles.isNotEmpty()
        if (head != null && group) {
            if (isNotEmpty()) add(BrowseItem.Gap(head))
            add(BrowseItem.Head(head))
        }
        tiles.chunked(cols).forEachIndexed { r, row -> add(BrowseItem.Row(section, r, row)) }
        if (search && s.search == SearchState.Unavailable && tiles.isEmpty()) add(BrowseItem.Line(YOUTUBE_UNAVAILABLE))
    }
    if (s.ended == null && isNotEmpty()) add(BrowseItem.Line(LOADING))
}

private fun browseSearch(ctx: Ctx, key: String, target: PickFor, begin: (BrowseSession) -> () -> Unit) {
    val s = ctx.browse[key] ?: return
    val text = s.draft.trim()
    if (text.isEmpty()) return
    LINK.find(text)?.let { link ->
        resolving(ctx, target, fromBrowse = true) { done -> ctx.control.pickLink(link.value, target.name, done) }
        return
    }
    val same = Names.fold(text) == Names.fold(s.query)
    if (same && (s.ended == null && s.live || s.ended == true && s.search != SearchState.Unavailable)) return
    ctx.browse.start(key, text, begin)
}

@Composable
fun BrowsePage(ctx: Ctx, page: Page.Browse, ime: WindowInsets) {
    val ui = LocalUi.current
    val grid = remember(ui.scale) { HubGrid(ui.scale) }
    val cols = browseCols(ui.scale)
    val target = page.target
    val key = LocalEntry.current
    val runs = BrowseSessions.runs(ctx.nav.stack, key.substringBefore('/').toIntOrNull() ?: -1)
    val s = ctx.browse[key]
    val px = grid.tile
    val begin: (BrowseSession) -> () -> Unit = { b ->
        val mbid = if (Names.fold(b.query) == Names.fold(target.name)) target.mbid else null
        ctx.control.browse(b.query, mbid, px, { if (b.live) b.sections = it }, { section, t -> if (b.live) b.add(section, t) }, {}, { if (b.live) b.searched(it) }) { if (b.live) b.end(it) }
    }
    DisposableEffect(key, runs, s) {
        if (runs && ctx.browse[key] == null) ctx.browse.start(key, target.name, begin)
        onDispose {}
    }
    val own = LocalOwn.current
    SideEffect { own.rows = { browseRows(s, cols, grid) } }
    s?.let { OwnList(it.list) }
    HubPage(target.name, { ctx.nav.pop() }, headerEnd = ui.headerEndAbove(Roles.listPrimary)) {
        val items = s?.let { browseItems(it, cols) } ?: emptyList()
        if (s == null || items.none { it is BrowseItem.Row }) {
            StateLine(
                when {
                    s?.ended == null -> LOADING
                    s.search == SearchState.Unavailable -> YOUTUBE_UNAVAILABLE
                    else -> NO_IMAGES
                },
                STATE_TAG,
            )
        } else {
            val heads = items.count { it is BrowseItem.Head }
            if (heads != s.drawn) {
                val held = s.anchor?.takeIf { s.engaged }?.let { (k, off) -> items.indexOfFirst { it.key == k }.takeIf { it >= 0 }?.to(off) }
                if (held != null) s.list.requestScrollToItem(held.first, held.second) else if (!s.engaged) s.list.requestScrollToItem(0)
                s.drawn = heads
            }
            LaunchedEffect(s) {
                snapshotFlow { s.list.layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.key to s.list.firstVisibleItemScrollOffset } }.collect { s.anchor = it }
            }
            LaunchedEffect(s) {
                snapshotFlow { s.list.isScrollInProgress }.collect { if (it) s.engaged = true }
            }
            SideEffect {
                items.filterIsInstance<BrowseItem.Head>().forEach { h -> if (s.shown.add(h.section)) ctx.control.browseShown(h.section) }
            }
            val engage = Modifier.pointerInput(s) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.changes.any { it.pressed }) s.engaged = true
                    }
                }
            }
            Box(engage) {
                Rows(ui.contentTop, state = s.list, size = { ui.px(items[it].height(grid)) }, tail = 1, under = ime) {
                    items(items, key = { it.key }) { item ->
                        when (item) {
                            is BrowseItem.Head -> BrowseHead(item.section, grid)
                            is BrowseItem.Gap -> Box(Modifier.size(ui.px(ui.w).dp(), ui.px(item.height(grid)).dp()))
                            is BrowseItem.Row -> Box(Modifier.enter().size(ui.px(ui.w).dp(), ui.px(item.height(grid)).dp())) {
                                item.tiles.forEachIndexed { c, b ->
                                    val n = item.row * cols + c
                                    val at = item.section to n
                                    ArtTile(b, grid, s.focus == at, Modifier.at(grid.x(c).toFloat(), 0f), tag = "pick.tile.${idWord(item.section)}.$n") {
                                        s.focus = at
                                        resolving(ctx, target, fromBrowse = true) { done -> ctx.control.takeTile(b.tile, done) }
                                    }
                                }
                            }
                            is BrowseItem.Line -> StateRow(item.text, STATE_TAG)
                        }
                    }
                    item(IME_KEY, IME_KEY) { Spacer(Modifier.windowInsetsBottomHeight(ime)) }
                }
            }
        }
        SearchField(s?.draft ?: target.name, { s?.draft = it }, "browse.field", ImeAction.Search, idle = ctx.idle, top = ctx.nav.top == page) { browseSearch(ctx, key, target, begin) }
    }
}

@Composable
private fun BrowseHead(section: String, g: HubGrid) {
    val ui = LocalUi.current
    Box(Modifier.enter().size(ui.px(ui.w).dp(), ui.px(BrowseItem.Head(section).height(g)).dp()).testTag("pick.head.$section")) {
        RoleText(Sources.label(section), Roles.quickplayHeader, Modifier.atBaseline(ui.px(Tok.hubEdge), ui.px(BROWSE_HEAD_BASELINE)))
    }
}

@Composable
fun ArtTile(b: BrowseTile, g: HubGrid, focused: Boolean, modifier: Modifier = Modifier, tag: String? = null, onTap: () -> Unit) {
    val ui = LocalUi.current
    val side = g.tile.toFloat()
    val edge = ui.px(Tok.focus_border)
    val c by animateColorAsState(white(if (focused) Tok.alpha_full else Roles.gridCaption.alpha), tween(Tok.motion_focusAlpha.toInt()), label = "caption")
    val press = rememberPress()
    Pressable({ onTap() }, modifier.size(side.dp(), g.cellH.toFloat().dp()), press = press, tag = tag) {
        Box(Modifier.size(side.dp()).background(Color(Tok.color_tile))) {
            Image(b.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Canvas(Modifier.size(side.dp()).testTag("pick.glow")) {
            val tile = Edges(0, 0, side.roundToInt(), side.roundToInt())
            tileGlow(tile, box = false, holes = listOf(tile), if (press.framing > 0f) press.lit else 0f, ui.scale)
        }
        if (focused) Box(Modifier.at(-edge, -edge, unbounded = true).size((side + 2 * edge).dp()).border(edge.dp(), white(Tok.alpha_full)).testTag("pick.focus"))
        Box(Modifier.at(0f, side).size(side.dp(), ui.px(ui.board.tileCaptionBand).dp()).clipToBounds()) {
            RoleText(b.tile.caption, Roles.gridCaption, Modifier.atBaseline(0f, ui.px(Tok.tileCaptionDrop), side), color = c)
        }
    }
}
