package net.seilent.funecomp

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.proto.HelloReply
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.push.Firmware
import net.seilent.funecomp.push.FirmwareOffline
import net.seilent.funecomp.push.FirmwareRefused
import net.seilent.funecomp.push.FwSeq
import net.seilent.funecomp.push.PlEntry
import net.seilent.funecomp.push.PlIndex
import net.seilent.funecomp.push.Player
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PlayerView
import net.seilent.funecomp.ui.sizeText
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.UrlHttp
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object Players {
    private const val PREFS = "player"
    private const val BUILT = "built."
    private const val FETCHED = "fetched"
    private const val REFUSED = "refused."
    private const val PUSHED = "pushed."
    private const val NOTIFIED = "playerNotified."
    private const val BACK = "back."
    private const val KEPT = "kept."
    internal const val ON = "on"
    internal const val OFF = "off"
    internal const val GO = "go"
    private const val DROP = "drop"
    private const val DROP_GO = "dropgo"
    private const val RELEASED = "released"
    private const val NEWER = "newer"
    private const val DOWNLOADED = "downloaded"
    private const val SKIPPED = "skipped"
    private const val SENDING = "sending"
    private const val ASKED = "asked"
    private const val UNREADABLE = "file unreadable"
    private const val CHANGED = "the file changed since it was picked"
    private const val NOT_STARTED = "the install did not start"
    private const val TOO_LONG = "the check took too long"
    private const val INSTALL_BUSY = "another install was running"
    private const val CARD_BUSY = "card busy"
    private const val DEV_BINARY = "remove the dev binary first"
    private const val CUT_OFF = "install cut off"
    private const val NOT_PLAYER = "not a player update"
    internal const val NO_ROOM = "not enough room on the dap"
    private const val NOT_FIRMWARE = "not for this firmware"
    private const val OLDER = "older than installed"
    private const val NOT_MODEL = "not for this model"
    private const val STOPPED = "the install stopped"
    private const val NOT_KEPT = "the old version could not be kept"
    private const val RESCUE_BOARD = "a105"
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "player").apply { isDaemon = true } }
    private val net = Executors.newSingleThreadExecutor { Thread(it, "player-net").apply { isDaemon = true } }
    private val checking = AtomicBoolean()
    private var context: Context? = null
    private var appVersion = ""
    @Volatile private var player: Player? = null
    @Volatile private var target: Player.Target? = null
    @Volatile private var disarmed: Player.Target? = null
    @Volatile private var unit: String? = null
    @Volatile private var turned: String? = null
    @Volatile private var first: Boolean? = null
    @Volatile private var offered = false
    @Volatile private var run: Run? = null
    private var index: PlIndex? = null
    private var listLine = ""
    private var listOffline = false
    @Volatile private var cur: Cur? = null
    private val go = AtomicReference<Go?>()
    private val declined = HashSet<String>()
    private val waits = HashMap<String, String>()
    private val since = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())
    private val floorEnd = Runnable { clock() }

    @Volatile var asking = false
        set(v) {
            field = v
            if (!v) repick()
        }

    private class Run(val offer: Player.Offer, val http: HttpRun) {
        @Volatile var drop = false
    }

    private class Cur(val offer: Player.Offer, val ready: Boolean, val sendOnly: Boolean)

    private class Go(val unit: String?, val version: String, val armed: Boolean)

    private class Record(val version: String, val sha256: String, val state: String, val switch: String, val build: String, val released: Boolean, val line: String) {
        override fun toString() = "$version $sha256 $state $switch $build ${if (released) RELEASED else "-"} $line"

        val word get() = state.substringBefore('@')

        val tap get() = state.substringAfter('@', "").toLongOrNull()

        val open get() = word == SENDING || word == ASKED

        companion object {
            fun parse(s: String?): Record? {
                val p = s?.split(' ', limit = 7) ?: return null
                return if (p.size == 7) Record(p[0], p[1], p[2], p[3], p[4], p[5] == RELEASED, p[6]) else null
            }
        }
    }

    private class Refused(val app: String, val sha256: String, val sigSha256: String, val step: String, val line: String) {
        override fun toString() = "${app.replace(' ', '_')} $sha256 $sigSha256 ${step.replace(' ', '_')} $line"

        companion object {
            fun parse(s: String?): Refused? {
                val p = s?.split(' ', limit = 5) ?: return null
                return if (p.size == 5 && p[0] == appVersion.replace(' ', '_')) Refused(p[0], p[1], p[2], p[3], p[4]) else null
            }
        }
    }

    var view by mutableStateOf(PlayerView())
        private set

    private fun set(f: (PlayerView) -> PlayerView) = synchronized(this) { view = f(view) }

    private fun show(v: PlayerView, armed: Boolean = false, failed: Boolean = false, sent: Boolean = false) {
        synchronized(this) { view = v }
        Firmwares.playerShown(v.version, armed, failed, sent)
    }

    private fun on(e: ExecutorService, what: String, block: () -> Unit) = e.execute {
        try {
            block()
        } catch (x: Exception) {
            Log.w(Remote.TAG, "$what: $x")
        }
    }

    private fun key(o: Player.Offer) = "${o.entry.version} ${o.board} ${o.file.sha256}"

    fun init(c: Context) {
        val app = c.applicationContext
        if (context === app) return
        context = app
        val v = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
        appVersion = v
        val p = Player(File(app.filesDir, "player"), UrlHttp(timeoutMs = 30_000), v, PlayerSeam.keys, PlayerSeam.feedKeys, PlayerSeam.base) { Log.i(Remote.TAG, it) }
        player = p
        on(exec, "player") {
            val l = try {
                p.stored()
            } catch (e: FirmwareRefused) {
                Log.i(Remote.TAG, "player list refused ${e.step}")
                null
            }
            if (l != null) taken(app, p, l.index)
            floor(app)
            pick()
        }
    }

    fun hello(h: HelloReply, spec: String?) {
        val t = Player.target(h.has("playerPkg"), h.board, h.imageBuild, h.version, h.pkgMinSeq, h.pkgArmed, h.pkgGoMin, h.has("pkgGo"), h.pkgPrompt, h.pkgWent, h.minor)
        target = t
        unit = spec
        turned = null
        first = null
        go.set(null)
        offered = t != null
        Firmwares.playerArmed(h.pkgArmed)
        run?.let { r -> if (r.offer.board != t?.board) r.http.cancel() }
        on(exec, "player") {
            since.clear()
            val c = context ?: return@on
            if (t != null && spec != null) seen(c, spec, t)
            pick()
            if (t != null && Firmwares.packagePending() && !fresh(c) && Checks.take(c, Checks.PLAYER)) check(push = true)
        }
    }

    fun dropped() {
        target = null
        repick()
    }

    fun state() {
        if (target != null) on(exec, "player") { settle() }
    }

    fun settings() {
        val s = switch()
        val f = first ?: s?.let { (it == ON).also { v -> first = v } } ?: false
        val u = unit
        turned = u.takeIf { s == ON }
        if (s == OFF) {
            if (f) disarmed = target
            val g = go.get()
            if (g == null || g.unit != u) Firmwares.autoUpdateOff()
            if (u != null) on(exec, "player") {
                val c = context ?: return@on
                Record.parse(prefs(c).getString(PUSHED + u, null))?.takeIf { it.state == Firmwares.Pushed.Sent.word && it.switch == ON }?.let { drop(c, u, it) }
            }
        }
        if (target != null) repick()
    }

    fun due() {
        val c = context ?: return
        if (!offered || !Firmwares.view.checkDaily) return
        if (Checks.take(c, Checks.PLAYER)) check(background = true)
    }

    fun check(background: Boolean = false, push: Boolean = false) {
        val c = context ?: return
        val p = player ?: return
        if (!offered) return
        if (!background && !push) {
            Checks.mark(c, Checks.PLAYER)
            on(exec, "player") { declined.clear() }
        }
        if (!checking.compareAndSet(false, true)) return
        on(net, "player net") {
            try {
                val http = HttpRun()
                val got = try {
                    p.check({ id -> prefs(c).getLong(BUILT + id, Long.MIN_VALUE) }, run = http)
                } catch (e: FirmwareRefused) {
                    Log.i(Remote.TAG, "player list refused ${e.step}")
                    on(exec, "player") { refused(e.message ?: Firmware.CHECK_FAILED) }
                    null
                } catch (e: IOException) {
                    Log.w(Remote.TAG, "player net: $e")
                    if (!background) on(exec, "player") { refused(Firmware.failure(e), e is FirmwareOffline && !push) }
                    null
                }
                if (got != null) on(exec, "player") {
                    val pr = prefs(c)
                    val e = pr.edit().putLong(FETCHED, System.currentTimeMillis())
                    if (got.index.builtAt > pr.getLong(BUILT + got.keyId, Long.MIN_VALUE)) e.putLong(BUILT + got.keyId, got.index.builtAt)
                    e.apply()
                    floor(c)
                    listLine = ""
                    listOffline = false
                    taken(c, p, got.index)
                    pick(background)
                }
            } finally {
                checking.set(false)
            }
        }
    }

    private fun refused(line: String, offline: Boolean = false) {
        listLine = line
        listOffline = offline
        pick()
    }

    private fun taken(c: Context, p: Player, i: PlIndex) {
        index = i
        waits.clear()
        p.take(i)
        val pr = prefs(c)
        val e = pr.edit()
        for ((k, v) in pr.all) {
            if (!k.startsWith(REFUSED)) continue
            val r = Refused.parse(v as? String)
            val (version, board) = k.removePrefix(REFUSED).let { it.substringBeforeLast('.') to it.substringAfterLast('.') }
            val f = p.entry(i, version)?.boards?.get(board)
            if (r == null || f == null || f.sha256 != r.sha256 || f.sigSha256 != r.sigSha256) e.remove(k)
        }
        e.apply()
        val d = c.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE)
        for ((k, v) in d.all) {
            if (!k.startsWith(NOTIFIED) || v !is String || p.entry(i, v) != null) continue
            UpdateNotice.clearPlayer(c, k.removePrefix(NOTIFIED))
            d.edit().remove(k).apply()
        }
        Firmwares.stopPackage { version, sha -> p.entry(i, version)?.boards?.values?.any { it.sha256 == sha } == true }
    }

    private fun aim(c: Context): Player.Target? {
        val t = target ?: return null
        val kept = unit?.let { Record.parse(prefs(c).getString(PUSHED + it, null)) }?.takeIf { it.word == ASKED && !Firmwares.packagePending() || it.state == Firmwares.Pushed.Sent.word && (it.switch == GO || it.switch == DROP_GO) }?.version
        val armed = go.get()?.takeIf { it.armed && it.unit == unit }?.version ?: t.armed?.takeIf { t !== disarmed || t.go && it == kept }
        return if (armed == t.armed) t else t.arm(armed)
    }

    fun clock() {
        val c = context ?: return
        on(exec, "player") {
            floor(c)
            pick()
        }
    }

    private fun floor(c: Context) {
        val left = prefs(c).getLong(FETCHED, 0) + Checks.FLOOR_MS - System.currentTimeMillis()
        main.removeCallbacks(floorEnd)
        if (left in 1..Checks.FLOOR_MS) main.postDelayed(floorEnd, left)
    }

    private fun fresh(c: Context): Boolean {
        val at = prefs(c).getLong(FETCHED, 0)
        val now = System.currentTimeMillis()
        return now >= at && now - at < Checks.FLOOR_MS
    }

    private fun seen(c: Context, u: String, t: Player.Target) {
        val running = FwSeq.device(t.version).seq
        val pr = prefs(c)
        Record.parse(pr.getString(PUSHED + u, null))?.let { r ->
            val seq = FwSeq.seq(r.version)
            if (running >= seq || (t.goMin > seq && r.state != Firmwares.Pushed.Failed.word) || t.imageBuild != r.build) pr.edit().remove(PUSHED + u).commit()
            else r.takeIf { it.state == Firmwares.Pushed.Sent.word && (it.switch == ON || it.switch == GO) && t.armed != it.version }?.let { drop(c, u, it) }
        }
        val w = t.went
        if (w != null && w.why == Enums.PkgWhy.back) pr.edit().putString(BACK + u, "${w.version} ${w.seq}").commit()
        else wentBack(c, u)?.takeIf { running >= it.seq || w?.version == it.version }?.let { pr.edit().remove(BACK + u).commit() }
        wentKept(c, u)?.takeIf { running >= it.seq || w != null && w.version == it.version && w.why != Enums.PkgWhy.kept }?.let { pr.edit().remove(KEPT + u).commit() }
        val gone = wentBack(c, u)
        val mine = Record.parse(pr.getString(PUSHED + u, null))?.version
        val kept = listOfNotNull(w?.takeIf { it.why == Enums.PkgWhy.kept }, wentKept(c, u)).map { it.version }.filter { it != mine }
        Checks.noticed(c, NOTIFIED + u)?.let { v ->
            val seq = FwSeq.seq(v)
            if (running >= seq || t.minSeq > seq || v == gone?.version || v in kept) {
                UpdateNotice.clearPlayer(c, u)
                Checks.notified(c, NOTIFIED + u, "")
            }
        }
    }

    private fun held(c: Context, u: String, key: String, why: Int): Player.Went? {
        val p = prefs(c).getString(key + u, null)?.split(' ') ?: return null
        val seq = p.getOrNull(1)?.toLongOrNull() ?: return null
        return if (p.size == 2) Player.Went(p[0], seq, why) else null
    }

    private fun wentBack(c: Context, u: String) = held(c, u, BACK, Enums.PkgWhy.back)

    private fun wentKept(c: Context, u: String) = held(c, u, KEPT, Enums.PkgWhy.kept)

    private fun keptHeld(c: Context, u: String, o: Player.Offer) = went(o)?.why == Enums.PkgWhy.kept && Record.parse(prefs(c).getString(PUSHED + u, null))?.let { it.version == o.entry.version && it.sha256 == o.file.sha256 } != true

    private fun asked(c: Context, u: String?, o: Player.Offer) = u?.let { Record.parse(prefs(c).getString(PUSHED + it, null)) }?.let { it.version == o.entry.version && it.sha256 == o.file.sha256 && it.word == ASKED } == true

    private fun halt(c: Context, u: String, o: Player.Offer) {
        val r = Record.parse(prefs(c).getString(PUSHED + u, null))?.takeIf { it.version == o.entry.version && it.sha256 == o.file.sha256 && it.word == SENDING } ?: return
        prefs(c).edit().putString(PUSHED + u, Record(r.version, r.sha256, Firmwares.Pushed.Stopped.word, r.switch, r.build, r.released, r.line).toString()).commit()
    }

    private fun drop(c: Context, u: String, r: Record) = prefs(c).edit().putString(PUSHED + u, Record(r.version, r.sha256, r.state, if (r.switch == GO) DROP_GO else DROP, r.build, r.released, r.line).toString()).commit()

    fun repick() {
        on(exec, "player") { pick() }
    }

    private fun pick(background: Boolean = false) {
        val c = context ?: return
        val p = player ?: return
        val t = aim(c)
        val i = index
        cur = null
        if (t == null) {
            show(PlayerView())
            return
        }
        val built = i?.built.orEmpty()
        if (i == null) {
            show(PlayerView(line = listLine, built = built))
            return
        }
        val u = unit
        val k = p.pick(i, t, Firmwares.view.prereleases)
        val found = (k as? Player.Pick.Found)?.offer
        val backOffer = found?.takeIf { went(it)?.why == Enums.PkgWhy.back && !asked(c, u, it) }
        val want = found?.takeIf { it !== backOffer }
        Firmwares.stopPackage { version, sha -> want != null && want.entry.version == version && want.file.sha256 == sha }
        if (backOffer != null && u != null) halt(c, u, backOffer)
        when (k) {
            is Player.Pick.Line -> show(PlayerView(line = listLine.ifEmpty { k.text }, built = built))
            is Player.Pick.Armed -> {
                val e = p.entry(i, k.version)
                show(row(e, k.version, t.board, Firmwares.INSTALLS, built, page = e?.let { "${PlayerSeam.base}/player/${it.version}/" }.orEmpty()), armed = true)
            }
            is Player.Pick.Under -> {
                val o = k.offer
                val pr = prefs(c)
                val refusal = Refused.parse(pr.getString(REFUSED + o.entry.version + "." + o.board, null))?.takeIf { it.sha256 == o.file.sha256 && it.sigSha256 == o.file.sigSha256 }
                val mine = u?.let { Record.parse(pr.getString(PUSHED + it, null)) }?.takeIf { it.version == o.entry.version && it.sha256 == o.file.sha256 }
                val failed = mine?.takeIf { it.state == Firmwares.Pushed.Failed.word }
                val dap = went(o)?.takeIf { it.why != Enums.PkgWhy.back && mine?.open != true }?.let { wentText(it, o.board) }
                show(row(o.entry, o.entry.version, t.board, refusal?.line ?: dap ?: failed?.line ?: SKIPPED, built, page = o.page), failed = refusal == null && dap == null && failed != null)
            }
            is Player.Pick.Found -> {
                val o = k.offer
                val pr = prefs(c)
                val name = REFUSED + o.entry.version + "." + o.board
                val refusal = Refused.parse(pr.getString(name, null))?.takeIf { it.sha256 == o.file.sha256 && it.sigSha256 == o.file.sigSha256 }
                    ?: p.readyRefusal(o)?.let { e -> refuse(c, o, e) }
                if (refusal != null) {
                    show(row(o.entry, o.entry.version, o.board, refusal.line, built, page = o.page))
                    return
                }
                if (u != null && wentBack(c, u)?.let { o.entry.seq > it.seq } == true) pr.edit().remove(BACK + u).commit()
                if (u != null) {
                    val said = t.went?.takeIf { it.why == Enums.PkgWhy.kept && it.version == o.entry.version && it.seq == o.entry.seq }
                    val had = wentKept(c, u)
                    if (said != null && had?.version != said.version) pr.edit().putString(KEPT + u, "${said.version} ${said.seq}").commit()
                    else if (said == null && had != null && o.entry.seq > had.seq) pr.edit().remove(KEPT + u).commit()
                }
                var record = u?.let { Record.parse(pr.getString(PUSHED + it, null)) }
                if (record != null && (record.version == o.entry.version && record.sha256 != o.file.sha256 || record.version != o.entry.version && FwSeq.seq(record.version) < o.entry.seq)) {
                    pr.edit().remove(PUSHED + u).commit()
                    record = null
                }
                val mine = record?.takeIf { it.version == o.entry.version && it.sha256 == o.file.sha256 }
                val held = mine?.takeIf { !it.open }
                val shown = held?.takeIf { it.switch != DROP && it.switch != DROP_GO }
                val dap = went(o)?.takeIf { mine?.open != true }?.let { wentText(it, o.board) }
                val kept = u != null && keptHeld(c, u, o)
                val ready = p.ready(o)
                cur = Cur(o, ready, k.sendOnly)
                if (!ready && run == null && key(o) !in declined && key(o) !in waits) download(o)
                val loading = run?.offer?.let { key(it) == key(o) } == true
                val have = p.downloaded(o)
                val value = when {
                    shown != null && key(o) in since -> pushedText(shown)
                    dap != null -> dap
                    shown != null && !(t.prompts && shown.state == Firmwares.Pushed.Sent.word && shown.switch == OFF) -> pushedText(shown)
                    loading -> Firmwares.percent(have, o.file.size)
                    !waits[key(o)].isNullOrEmpty() -> waits.getValue(key(o))
                    !ready && have > 0 -> "paused ${Firmwares.percent(have, o.file.size)}"
                    ready -> DOWNLOADED
                    else -> NEWER
                }
                show(
                    row(o.entry, o.entry.version, o.board, value, built, page = o.page).copy(
                        send = ready && (k.sendOnly || held?.released == false || held == null && !fresh(c) || dap != null || kept),
                        delete = (ready || have > 0) && !loading && Firmwares.view.send.isEmpty(),
                        cancelDownload = loading,
                    ),
                    failed = held?.state == Firmwares.Pushed.Failed.word,
                    sent = held?.state == Firmwares.Pushed.Sent.word,
                )
                if (background && u != null && switch() != ON && !k.sendOnly) notify(c, u, o)
                settle()
            }
        }
    }

    private fun pushedText(r: Record) = when (r.state) {
        Firmwares.Pushed.Failed.word -> r.line
        Firmwares.Pushed.Sent.word -> Firmwares.INSTALLS
        else -> r.state
    }

    private fun went(o: Player.Offer) = listOfNotNull(target?.went, context?.let { c -> unit?.let { wentBack(c, it) } }, context?.let { c -> unit?.let { wentKept(c, it) } }).firstOrNull { it.version == o.entry.version && it.seq == o.entry.seq }

    private fun wentText(w: Player.Went, board: String) = when (w.why) {
        Enums.PkgWhy.file, Enums.PkgWhy.other -> UNREADABLE
        Enums.PkgWhy.changed -> CHANGED
        Enums.PkgWhy.fit, Enums.PkgWhy.handoff -> NOT_STARTED
        Enums.PkgWhy.bound -> TOO_LONG
        Enums.PkgWhy.battery -> Firmwares.dapFloor()
        Enums.PkgWhy.busy -> INSTALL_BUSY
        Enums.PkgWhy.card -> CARD_BUSY
        Enums.PkgWhy.dev -> DEV_BINARY
        Enums.PkgWhy.cut -> CUT_OFF
        Enums.PkgWhy.notSigned, Enums.PkgWhy.firmware -> NOT_PLAYER
        Enums.PkgWhy.signature, Enums.PkgWhy.size -> Firmware.DAMAGED
        Enums.PkgWhy.space -> NO_ROOM
        Enums.PkgWhy.trust, Enums.PkgWhy.pin -> NOT_FIRMWARE
        Enums.PkgWhy.older -> OLDER
        Enums.PkgWhy.board -> NOT_MODEL
        Enums.PkgWhy.key -> Player.UNKNOWN_KEY
        Enums.PkgWhy.rescue -> if (board == RESCUE_BOARD) STOPPED else NOT_STARTED
        Enums.PkgWhy.keep -> NOT_KEPT
        Enums.PkgWhy.back -> SKIPPED
        else -> null
    }

    private fun row(e: PlEntry?, version: String, board: String, value: String, built: String, page: String = "") = PlayerView(
        version = version,
        title = "$version, player update",
        line = listLine.takeIf { !listOffline }.orEmpty(),
        value = value,
        info = e?.let { listOfNotNull(if (it.early) "early release" else null, sizeText(it.boards[board]?.size ?: -1), "for $board") + it.notes }.orEmpty(),
        notes = e?.notes?.size ?: 0,
        page = page,
        built = built,
    )

    private fun notify(c: Context, u: String, o: Player.Offer) {
        if (Checks.noticed(c, NOTIFIED + u) == o.entry.version || went(o)?.why == Enums.PkgWhy.back || keptHeld(c, u, o)) return
        if (UpdateNotice.player(c, u, o.entry.version, o.board)) Checks.notified(c, NOTIFIED + u, o.entry.version)
    }

    private fun refuse(c: Context, o: Player.Offer, e: FirmwareRefused): Refused? {
        if (e.step == "http 404" || e.step == "http 410") return null
        val r = Refused(appVersion, o.file.sha256, o.file.sigSha256, e.step ?: "-", e.message ?: Firmware.DAMAGED)
        prefs(c).edit().putString(REFUSED + o.entry.version + "." + o.board, r.toString()).apply()
        return r
    }

    private fun switch() = Remote.device.settings.values[Firmwares.AUTO_UPDATE]

    internal fun goSent(u: String?, version: String) = go.set(Go(u, version, false))

    internal fun goDone() {
        go.updateAndGet { it?.let { g -> Go(g.unit, g.version, true) } }
    }

    internal fun goFailed() = go.set(null)

    internal fun goHeld(u: String?, version: String) {
        go.set(Go(u, version, true))
        repick()
    }

    internal fun goOpen(u: String?, version: String) = go.get()?.let { !it.armed && it.unit == u && it.version == version } == true

    internal fun installs(u: String?): Boolean {
        if (u != null && go.get()?.unit == u) return true
        val c = context ?: return false
        val r = u?.let { Record.parse(prefs(c).getString(PUSHED + it, null)) } ?: return false
        return r.state == Firmwares.Pushed.Sent.word && (r.switch == ON || r.switch == GO)
    }

    private fun settle() {
        val c = context ?: return
        val k = cur ?: return
        val o = k.offer
        val u = unit ?: return
        if (!k.ready) return
        if (asking || Remote.phase != Phase.LIVE || !Grounds.known(Remote.device) || Remote.apps.bulk || !Firmwares.free()) return
        val n = Firmwares.pkgStops()
        val pr = prefs(c)
        val record = Record.parse(pr.getString(PUSHED + u, null))?.takeIf { it.version == o.entry.version && it.sha256 == o.file.sha256 }
        if (k.sendOnly && record?.word != ASKED) return
        if (record?.word != ASKED && went(o)?.why == Enums.PkgWhy.back) return
        val kept = keptHeld(c, u, o)
        if (kept && turned != u) return
        if (record != null && !record.open && !record.released && (record.state != Firmwares.Pushed.Sent.word || record.switch != OFF && record.switch != DROP || turned != u)) return
        if (!fresh(c)) {
            if (Checks.take(c, Checks.PLAYER)) check(push = true)
            return
        }
        if (record != null && record.open) {
            push(o, u, n, record.released, record.word == ASKED, record.switch, record.tap)
            return
        }
        if (record != null && !record.released) {
            pr.edit().putString(PUSHED + u, Record(record.version, record.sha256, record.state, record.switch, record.build, true, record.line).toString()).commit()
            Log.i(Remote.TAG, "player pushed ${record.version} released at the unit's auto update on")
        }
        if (kept) Log.i(Remote.TAG, "player kept ${o.entry.version} released at the unit's auto update on")
        push(o, u, n, record != null || kept)
    }

    private fun push(o: Player.Offer, u: String, n: Int, released: Boolean = false, asked: Boolean = false, was: String? = null, tap: Long? = null) {
        val c = context ?: return
        val p = player ?: return
        val build = target?.imageBuild ?: return
        if (Firmwares.pkgStops() != n) return
        val sw = was ?: if (released) ON else switch() ?: OFF
        val state = if (!asked) SENDING else tap?.let { "$ASKED@$it" } ?: ASKED
        prefs(c).edit().putString(PUSHED + u, Record(o.entry.version, o.file.sha256, state, sw, build, released, "-").toString()).commit()
        Firmwares.pkg(p, o, u, auto = !asked, onDap = sw == ON, tap = tap, stopsAt = n) { pushed, line, outcome ->
            val r = Record(o.entry.version, o.file.sha256, pushed.word, outcome ?: sw, build, false, line.ifEmpty { "-" }).toString()
            prefs(c).edit().putString(PUSHED + u, r).apply()
            on(exec, "player") {
                since += key(o)
                prefs(c).let { pr -> if (pr.getString(PUSHED + u, null) == r) pr.edit().putString(PUSHED + u, r).commit() }
            }
            repick()
        }
    }

    private fun download(o: Player.Offer) {
        val c = context ?: return
        val p = player ?: return
        if (run != null) return
        val r = Run(o, HttpRun())
        run = r
        on(net, "player net") {
            try {
                p.download(o, r.http) { have, size ->
                    val t = Firmwares.percent(have, size)
                    if (run === r && t != view.value && cur?.offer?.let { key(it) == key(o) } == true) set { it.copy(value = t) }
                }
            } catch (e: FirmwareRefused) {
                on(exec, "player") {
                    if (refuse(c, o, e) == null) {
                        waits[key(o)] = e.message ?: Firmware.DAMAGED
                    }
                }
            } catch (e: IOException) {
                Log.w(Remote.TAG, "player net: $e")
                on(exec, "player") {
                    if (r.drop) {
                        p.clear(o.rel)
                    } else {
                        waits[key(o)] = ""
                    }
                }
            } catch (e: Exception) {
                Log.w(Remote.TAG, "player net: $e")
                on(exec, "player") {
                    waits[key(o)] = ""
                }
            } finally {
                if (run === r) run = null
                repick()
            }
        }
    }

    fun cancel() {
        val r = run ?: return
        on(exec, "player") { declined += key(r.offer) }
        r.drop = true
        r.http.cancel()
    }

    fun delete() {
        val p = player ?: return
        on(exec, "player") {
            val o = cur?.offer ?: return@on
            declined += key(o)
            p.clear(o.rel)
            pick()
        }
    }

    fun send(version: String) {
        on(exec, "player") {
            val o = cur?.takeIf { it.ready && it.offer.entry.version == version }?.offer ?: return@on
            val u = unit ?: return@on
            val c = context ?: return@on
            push(o, u, Firmwares.pkgStops(), asked = true, tap = System.currentTimeMillis())
            if (!fresh(c) && Checks.take(c, Checks.PLAYER)) check(push = true)
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
