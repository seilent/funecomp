package net.seilent.funecomp.state

import net.seilent.funecomp.proto.AboutLine
import net.seilent.funecomp.proto.Eq
import net.seilent.funecomp.proto.EqName
import net.seilent.funecomp.proto.Graphic
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.Lib
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Live
import net.seilent.funecomp.proto.LrcReply
import net.seilent.funecomp.proto.Node
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.Queue
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.Row
import net.seilent.funecomp.proto.Schema
import net.seilent.funecomp.proto.Settings
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.SvcLogin
import net.seilent.funecomp.proto.SvcLoginEnd
import net.seilent.funecomp.proto.SvcState
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.listView

data class Playback(val state: State = State(), val receivedAt: Long = 0, val gateAt: Long? = null, val lateMs: Long = 0, val stoppedAt: Long? = null, val seen: Boolean = receivedAt != 0L)

data class SchemaMirror(
    val rev: Long? = null,
    val rows: List<Row> = emptyList(),
    val pendingRev: Long? = null,
    val pending: Map<Int, List<Row>> = emptyMap(),
)

fun keyLines(text: String): Map<String, String> = text.lines().mapNotNull { l ->
    val eq = l.indexOf('=')
    if (eq <= 0) null else l.substring(0, eq).trim() to l.substring(eq + 1).trim()
}.toMap()

data class SettingsMirror(val rev: Long = -1, val text: String = "", val floor: Long = -1) {
    val values: Map<String, String> by lazy { keyLines(text) }
}

data class LiveMirror(val rev: Long = -1, val text: String = "") {
    val values: Map<String, String> by lazy { keyLines(text) }
}

data class EqMirror(
    val key: String? = null,
    val ints: Profile? = null,
    val names: List<EqName> = emptyList(),
    val total: Long = 0,
    val complete: Boolean = false,
    val mode: Int? = null,
    val graphicKey: String? = null,
    val graphicNames: List<EqName> = emptyList(),
    val graphicTotal: Long = 0,
    val gains: Graphic? = null,
    val on: Boolean? = null,
    val target: Long? = null,
    val headset: String? = null,
    val origin: String? = null,
    val total10: Int? = null,
    val totalOff: String? = null,
    val peak10: Int? = null,
    val act: List<Int> = emptyList(),
    val heldOrigin: String? = null,
    val heldGraphicOrigin: String? = null,
) {
    val graphicComplete: Boolean get() = graphicTotal > 0 && graphicNames.size.toLong() >= graphicTotal

    val graphic: Boolean get() = mode == Enums.EqMode.graphic

    fun defaultForm(): EqDefault? = EqSlots.defaultForm((if (graphic) graphicNames else names).firstOrNull { it.key == EqSlots.DEFAULT }?.name)
}

data class QueueMirror(val rev: Long? = null, val total: Long = 0, val items: Map<Long, QueueItem> = emptyMap())

data class LibKey(val view: Int, val parent: String)

data class LibMirror(val rev: Long? = null, val pages: Map<LibKey, LibList> = emptyMap(), val snap: Long? = null, val byAlbum: Boolean? = null) {
    val dataRev: Long? get() = snap ?: rev

    fun keyed(view: Int?) = snap != null && !listView(view)

    fun libRev(view: Int?) = if (keyed(view)) null else rev

    fun snapRev(view: Int?) = if (keyed(view)) snap else null

    fun askKey(view: Int, parent: String, offset: Long) = "lib $view $parent $offset ${snapRev(view) ?: libRev(view)}"

    fun lists(libRev: Long) = copy(rev = libRev, pages = pages.filterKeys { !listView(it.view) })
}

data class LibList(val total: Long = 0, val rows: Map<Long, LibRow> = emptyMap()) {
    fun firstMissing(from: Long, to: Long): Long? = (from until to).firstOrNull { it !in rows }

    fun reAsk(offset: Long, count: Long): Long? = firstMissing(offset, minOf(offset + count, total))?.takeIf { it > offset }
}

data class CardView(val value: Int? = null, val seen: Boolean = false, val epoch: Int = 0) {
    val down: Boolean get() = value != null && value != Enums.Card.ready

    fun with(v: Int?): CardView = when {
        v == null -> this
        v != Enums.Card.ready -> CardView(v, false, epoch)
        seen -> copy(value = v)
        else -> CardView(v, true, epoch + 1)
    }

    fun refused(): CardView = copy(seen = false)

    companion object {
        const val REFUSED = "card not available"
    }
}

data class DeviceState(
    val hello: HelloReply? = null,
    val playback: Playback = Playback(),
    val rttMs: Long? = null,
    val schema: SchemaMirror = SchemaMirror(),
    val settings: SettingsMirror = SettingsMirror(),
    val liveRows: LiveMirror = LiveMirror(),
    val eq: Map<String, EqMirror> = emptyMap(),
    val queue: QueueMirror = QueueMirror(),
    val lib: LibMirror = LibMirror(),
    val clock: DeviceClock = DeviceClock(),
    val card: CardView = CardView(),
    val logins: SvcLogins = SvcLogins(),
    val accounts: Map<String, SvcAccount>? = null,
    val appFeatures: Long = 0,
    val updater: Boolean? = null,
    val installer: Boolean? = null,
    val eqListed: Boolean = false,
    val eqHosted: Boolean = false,
    val playlistsOff: Boolean = false,
    val historyOff: Boolean = false,
) {
    val cardDown: Boolean get() = card.down

    val playing: Playing get() = Playing.of(playback.state)

    val loaded: Boolean get() = playing != Playing.None || (playback.state.slots ?: 0L) > 0L

    val playRefusal: String? get() = when {
        cardDown -> CardView.REFUSED
        playback.state.source == Enums.Source.phone -> RECEIVER_MODE
        else -> null
    }

    fun transportRefusal(cmd: Int): String? {
        val s = playback.state
        if (s.source == Enums.Source.phone) return null
        val playing = s.playing == true
        val receiver = s.receiver == true
        val queued = s.cardQueue ?: !cardDown
        return when (cmd) {
            Enums.TransportCmd.toggle, Enums.TransportCmd.play -> CardView.REFUSED.takeUnless { queued || playing || receiver }
            Enums.TransportCmd.next, Enums.TransportCmd.prev -> CardView.REFUSED.takeUnless { queued || receiver && !playing }
            Enums.TransportCmd.seek -> CardView.REFUSED.takeUnless { queued }
            Enums.TransportCmd.shuffle, Enums.TransportCmd.skip, Enums.TransportCmd.speed -> CardView.REFUSED.takeIf { cardDown }
            else -> null
        }
    }

    fun has(group: String) = hello?.has(group) ?: false

    fun liveWord(key: String?): String? = key?.let { liveRows.values[it] }

    fun positionMs(now: Long): Long = Position.at(playback, rttMs, now)

    fun sleepLeftMs(now: Long): Long = SleepLeft.leftMs(playback, rttMs, now)

    fun reduce(type: Int, body: Node, now: Long): DeviceState = when (type) {
        Msg.STATE -> withState(State.from(body), now)
        Msg.SCHEMA -> withSchema(Schema.from(body))
        Msg.SETTINGS -> withSettings(Settings.from(body))
        Msg.LIVE -> withLive(Live.from(body))
        Msg.EQ -> withEq(Eq.from(body))
        Msg.QUEUE -> withQueue(Queue.from(body))
        Msg.LIB -> withLib(Lib.from(body))
        Msg.SVC_LOGIN -> if (has(SVC)) copy(logins = logins.login(SvcLogin.from(body))) else this
        Msg.SVC_LOGIN_END -> if (has(SVC)) copy(logins = logins.end(SvcLoginEnd.from(body))) else this
        Msg.SVC_STATE -> if (has(SVC) && has(ACCOUNT)) copy(accounts = SvcAccount.of(SvcState.from(body))) else this
        else -> this
    }

    fun withHello(h: HelloReply, app: Long = 0) = DeviceState(hello = h, lib = LibMirror(h.libRev, snap = h.snapRev), appFeatures = app, updater = h.has("update") || h.has("playerPkg"), installer = if (h.minor >= APP_MINOR) h.has(APP) else null, playlistsOff = h.playlistsOff == true, historyOff = historyOff)

    fun unlinked() = copy(hello = null, logins = SvcLogins(), accounts = null)

    private fun both(bit: Int) = hello?.let { (it.features ushr bit) and 1L == 1L } == true && (appFeatures ushr bit) and 1L == 1L

    val receiverMode: Boolean get() = has("receiverMode")

    val receiving: Boolean get() = playback.state.receiver == true

    val books: Boolean get() = both(Feature.books)

    val lyricsSyl: Boolean get() = both(Feature.lyricsSyl)

    val fetchShare: Boolean get() = both(Feature.fetchShare)

    val quickplay: Boolean get() = both(Feature.quickplay)

    val rowPages: Boolean get() = both(Feature.rowPages)

    val scrobParked: Int get() = if (both(Feature.about)) playback.state.scrobParked ?: 0 else 0

    val scrobWord: String? get() = playback.state.scrobWord.takeIf { both(Feature.about) }

    val scrobWifi: Boolean get() = both(Feature.scrobWifi)

    val libDelete: Boolean get() = both(Feature.libDelete)

    val about: Boolean get() = both(Feature.about)

    val appsWord: String? get() = playback.state.appsWord.takeIf { about || hello == null }

    val aboutLines: List<AboutLine> get() = if (about) hello?.aboutLines.orEmpty() + playback.state.aboutLines else emptyList()

    val albumArtists: Boolean? get() = lib.byAlbum

    private val artistsSet: Boolean? get() = if (settings.rev < 0) null else settings.values[ARTISTS] == BY_ALBUM

    val eqForm: EqForm get() {
        val n = hello?.eqSlots?.size ?: 0
        return when {
            !both(Feature.eqSlots) || n < 2 -> EqForm.OUTPUT
            both(Feature.eqStages) && n >= 4 -> EqForm.STAGES
            else -> EqForm.SLOTS
        }
    }

    val eqSlots: List<String> get() = when (eqForm) {
        EqForm.OUTPUT -> listOf(EqSlots.HEADPHONES, EqSlots.BLUETOOTH)
        EqForm.SLOTS -> hello!!.eqSlots.take(2).mapNotNull { it.key }
        EqForm.STAGES -> hello!!.eqSlots.mapNotNull { it.key }
    }

    val playingEqOutput: Int get() = if (playback.state.output == Enums.Output.btHeadset) Enums.EqOutput.bt else Enums.EqOutput.wired

    fun playingEqSlot(stage: EqStage): String? {
        val s = playback.state
        return when {
            stage == EqStage.CORRECTION -> if (eqForm == EqForm.STAGES) s.eqEarSlot ?: EqSlots.of(stage, playingEqOutput) else null
            eqForm == EqForm.OUTPUT -> EqSlots.of(stage, playingEqOutput)
            else -> s.eqSlot ?: EqSlots.of(stage, playingEqOutput)
        }
    }

    fun withRtt(ms: Long) = copy(rttMs = rttMs?.let { minOf(it, ms) } ?: ms)

    fun withState(s: State, now: Long): DeviceState {
        val old = playback.state
        val started = s.playing == true && old.playing != true
        val gateAt = if (started || (old.output != null && s.output != old.output)) now else playback.gateAt
        val stoppedAt = if (s.playing == true) null else if (old.playing == true || playback.stoppedAt == null) now else playback.stoppedAt
        val swapped = old.snapRev != null && s.snapRev != null && s.snapRev != old.snapRev
        val q = when {
            swapped -> QueueMirror(s.queueRev ?: queue.rev)
            s.queueRev != null && s.queueRev != queue.rev -> QueueMirror(s.queueRev)
            else -> queue
        }
        val rev = s.libRev
        val l = when {
            s.snapRev != null && s.snapRev != lib.snap -> LibMirror(rev ?: lib.rev, snap = s.snapRev, byAlbum = artistsSet)
            rev == null || rev == lib.rev -> lib
            lib.snap != null -> lib.lists(rev)
            else -> LibMirror(rev, byAlbum = artistsSet)
        }
        val sent = s.sentMs?.takeIf { s.sampleMs != null && has("stateClock") }
        val c = sent?.let { clock.add(now, now - it) } ?: clock
        val late = sent?.let { now - it - (c.offset ?: 0) } ?: 0
        return copy(playback = Playback(s, now, gateAt, late, stoppedAt, seen = true), queue = q, lib = l, clock = c, card = card.with(s.card))
    }

    fun withSchema(s: Schema): DeviceState {
        val rev = s.rev ?: return this
        if (rev == schema.rev) return this
        val base = if (schema.pendingRev == rev) schema.pending else emptyMap()
        val index = s.pivotIndex ?: 0
        val have = if (s.page.offset == 0L) emptyList() else base[index].orEmpty()
        val pending = base + (index to have + s.rows)
        if (!s.last) return copy(schema = schema.copy(pendingRev = rev, pending = pending))
        val rows = pending.toSortedMap().values.flatten().map { Rows.effective(it) }
        return copy(schema = SchemaMirror(rev, rows))
    }

    fun withSettings(s: Settings): DeviceState {
        if (s.rev < settings.floor || s.rev < settings.rev) return this
        val next = settings.copy(rev = s.rev, text = s.text).let { copy(settings = it, historyOff = it.values[HISTORY] == "off") }
        return if (lib.byAlbum == null) next.copy(lib = lib.copy(byAlbum = next.artistsSet)) else next
    }

    fun withLive(l: Live) = if (l.rev <= liveRows.rev) this else copy(liveRows = LiveMirror(l.rev, l.text))

    fun withSetReply(rev: Long) = copy(settings = settings.copy(floor = maxOf(settings.floor, rev)))

    fun withEq(e: Eq): DeviceState {
        val slot = e.slot ?: EqSlots.ofOutput(e.output) ?: return this
        val first = e.page.offset == 0L
        val cur = eq[slot] ?: EqMirror()
        val old = if (first) EqMirror() else cur
        val graphicNames = when (e.graphicOffset) {
            null -> cur.graphicNames
            0L -> e.graphicNames
            else -> cur.graphicNames + e.graphicNames
        }
        val graphic = e.mode == Enums.EqMode.graphic
        val listed = eqListed || e.act.isNotEmpty() || (e.names + e.graphicNames).any { EqSlots.source(it.key) }
        val hosted = eqHosted || EqSlots.exports(this) && Enums.EqPresetOp.remove in e.act && Enums.EqPresetOp.rename in e.act && Enums.EqPresetOp.exportPreset !in e.act
        return copy(
            eqListed = listed,
            eqHosted = hosted,
            eq = eq + (
                slot to EqMirror(
                    e.key ?: old.key,
                    e.ints ?: old.ints,
                    if (first) e.names else old.names + e.names,
                    e.page.total,
                    !e.page.more,
                    e.mode ?: old.mode,
                    e.graphicKey ?: old.graphicKey,
                    graphicNames,
                    e.graphicTotal ?: cur.graphicTotal,
                    e.gains ?: old.gains,
                    e.on ?: old.on,
                    e.target ?: old.target,
                    e.headset ?: old.headset,
                    e.origin,
                    e.total10,
                    e.totalOff,
                    e.peak10,
                    e.act,
                    if (!graphic && e.key == EqSlots.CUSTOM) e.origin else cur.heldOrigin,
                    if (graphic && e.graphicKey == EqSlots.CUSTOM) e.origin else cur.heldGraphicOrigin,
                )
                ),
        )
    }

    fun withQueue(q: Queue): DeviceState {
        val base = if (q.rev == queue.rev) queue.items else emptyMap()
        val items = base + q.items.mapIndexed { i, it -> q.page.offset + i to it }
        return copy(queue = QueueMirror(q.rev, q.page.total, items.filterKeys { it < q.page.total }))
    }

    fun withLyrics(track: Long, r: LrcReply): DeviceState {
        if (r.lyrics == null && r.lyricsPlain == null) return this
        val s = playback.state
        val p = if (s.library == track) playback.copy(state = s.copy(lyrics = r.lyrics, lyricsPlain = r.lyricsPlain, lyricsSyl = r.lyricsSyl, lyricsFrom = null)) else playback
        val items = queue.items.mapValues { (_, q) -> if (q.library == track) q.copy(lyrics = r.lyrics, lyricsPlain = r.lyricsPlain, lyricsSyl = r.lyricsSyl, lyricsFrom = null) else q }
        return copy(playback = p, queue = queue.copy(items = items))
    }

    fun withLib(l: Lib): DeviceState {
        val base = when {
            l.snapRev != lib.snap -> LibMirror(l.libRev, snap = l.snapRev, byAlbum = artistsSet)
            l.libRev == lib.rev -> lib
            lib.snap == null -> LibMirror(l.libRev, byAlbum = artistsSet)
            listView(l.view) -> lib.lists(l.libRev)
            else -> lib
        }
        val key = LibKey(l.view, l.parent ?: "")
        val old = base.pages[key] ?: LibList()
        val rows = old.rows + l.rows.mapIndexed { i, r -> l.page.offset + i to r }
        return copy(lib = base.copy(pages = base.pages + (key to LibList(l.page.total, rows))))
    }

    companion object {
        const val RECEIVER = "bluetooth receiver"
        const val USB_DAC = "usb dac"
        const val RECEIVER_MODE = "in receiver mode"
        const val USB_DAC_MODE = "in usb dac mode"
        const val CONFIRM = "confirm on the dap"
        const val SVC = "svcLogin"
        const val ACCOUNT = "svcAccount"
        const val APP = "appPkg"
        const val APP_MINOR = 17
        private const val HISTORY = "history"
        const val ARTISTS = "artists"
        const val BY_ALBUM = "album"
    }
}

object Rows {
    fun known(r: Row): Boolean = r.kind != null && Enums.RowKind.names.containsKey(r.kind)

    fun effective(r: Row): Row = if (known(r)) r else r.copy(
        kind = Enums.RowKind.info,
        flags = (r.flags + Enums.RowFlag.readOnly).distinct(),
    )

    fun readOnly(r: Row) = Enums.RowFlag.readOnly in r.flags
}
