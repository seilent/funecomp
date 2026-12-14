package net.seilent.funecomp

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.seilent.funecomp.linkapi.LinkLyrics
import net.seilent.funecomp.proto.LyrLine
import net.seilent.funecomp.proto.LyrRole
import net.seilent.funecomp.proto.LyrWord
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.sources.LyricSet
import net.seilent.funecomp.state.LyricsFetch
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.artist.LyricChain
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.core.Lrc
import net.seilent.funekit.core.cut
import net.seilent.funekit.core.write
import net.seilent.funekit.screens.music.nowplaying.PhoneLyrics as NpPhoneLyrics
import net.seilent.funekit.screens.music.nowplaying.PhoneTrack
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32

class PhoneLyrics(
    private val run: (() -> Unit) -> Boolean,
    private val chain: (Ask) -> Found,
    private val poke: () -> Unit,
    private val picks: () -> PhonePicks?,
    private val log: (String) -> Unit = {},
) {
    data class Ask(val key: PhoneKey, val durationMs: Long, val artists: List<String>)

    sealed interface Found {
        data class Copy(val text: String, val source: String) : Found
        data object Miss : Found
        data object Unavailable : Found
    }

    enum class Kind { Pending, Copy, Miss, Unavailable }

    data class Entry(
        val kind: Kind,
        val copy: Lrc.Parsed? = null,
        val crc: Long? = null,
        val source: String? = null,
        val askedMs: Long = 0,
        val reasks: Int = 0,
    ) {
        val has: Boolean get() = kind == Kind.Copy

        val follow: Boolean? get() = when (kind) {
            Kind.Pending -> null
            Kind.Copy -> copy?.have == Lrc.Have.Synced
            else -> false
        }
    }

    private val lock = Any()
    private val entries = lru<PhoneKey, Entry>(COPIES)
    private val offsets = lru<PhoneKey, Int>(OFFSETS)
    private var seen: PhoneKey? = null
    private var seenAt = 0L
    private var queued: Ask? = null
    private var posted = false
    private var gen = 0
    private var served: Triple<PhoneKey, Int, LyricsFetch.Copy>? = null

    private val _mode = MutableStateFlow(false)
    val modes: StateFlow<Boolean> = _mode.asStateFlow()
    var mode: Boolean
        get() = _mode.value
        set(on) {
            _mode.value = on
        }
    var settled: PhoneKey? = null
        get() = synchronized(lock) { field }
        private set

    fun entry(key: PhoneKey): Entry? = synchronized(lock) { entries[key] }

    fun offset(key: PhoneKey): Int = synchronized(lock) { offsets[key] ?: 0 }

    fun offset(key: PhoneKey, ms: Int) = synchronized(lock) {
        if (ms == 0) offsets.remove(key) else offsets[key] = ms
    }

    fun show(): LyricsFetch.Show = synchronized(lock) {
        val key = settled?.takeIf { it == seen } ?: return LyricsFetch.Show.Off
        val e = entries[key]
        LyricsFetch.Show.Phone(key, e?.follow, e?.takeIf { it.has }?.let { copy(key, it) })
    }

    private fun copy(key: PhoneKey, e: Entry): LyricsFetch.Copy {
        val shift = offsets[key] ?: 0
        served?.let { (k, o, c) -> if (k == key && o == shift && c.crc == e.crc) return c }
        val p = e.copy!!
        val c = if (p.have == Lrc.Have.Synced && syllables(p.lines)) {
            LyricsFetch.Copy(e.crc!!, Enums.LyricsKind.synced, Lrc.shift(p.lines, shift.toLong()).map { record(Lrc.cut(it)) })
        } else if (p.have == Lrc.Have.Synced) {
            LyricsFetch.Copy(e.crc!!, Enums.LyricsKind.synced, Lrc.shift(p.lines, shift.toLong()).map { LyrLine(it.ms, Lrc.cut(it.text)) })
        } else {
            LyricsFetch.Copy(e.crc!!, Enums.LyricsKind.plain, p.plain.map { LyrLine(null, Lrc.cut(it)) })
        }
        served = Triple(key, shift, c)
        return c
    }

    fun see(s: State, now: Long, shown: Boolean): Long? {
        val key = PhoneKey.of(s)
        val pick = key?.takeIf { shown }?.let { picks()?.get(it) }
        synchronized(lock) {
            if (key == null) {
                seen = null
                settled = null
                return null
            }
            if (key != seen) {
                seen = key
                seenAt = now
            }
            val wait = SETTLE_MS - (now - seenAt)
            if (wait > 0) return wait
            if (settled != key) {
                settled = key
                if (entries[key]?.kind == Kind.Unavailable) entries.remove(key)
            }
            if (shown) want(Ask(key, s.durationMs ?: 0, s.artists), pick)
            return null
        }
    }

    private fun want(a: Ask, pick: String?) {
        val e = entries[a.key]
        if (pick != null && e?.source != Lyrics.HAND) {
            entries[a.key] = stored(Found.Copy(pick, Lyrics.HAND), a, e)
            return
        }
        val again = e != null && e.kind == Kind.Miss && a.durationMs > 0 && a.durationMs != e.askedMs && e.reasks < REASKS
        if (e != null && !again) return
        queued?.let { entries.remove(it.key) }
        entries[a.key] = Entry(Kind.Pending, askedMs = a.durationMs, reasks = if (e == null) 0 else e.reasks + 1)
        queued = a
        if (posted) return
        posted = true
        if (!run { work() }) {
            posted = false
            queued = null
            entries[a.key] = Entry(Kind.Unavailable)
        }
    }

    private fun work() {
        val (a, g) = synchronized(lock) {
            posted = false
            (queued ?: return).also { queued = null } to gen
        }
        val got = try {
            chain(a)
        } catch (t: Throwable) {
            if (t is VirtualMachineError) throw t
            log("phone lyrics ${a.key.title}: $t")
            Found.Unavailable
        }
        val kept = synchronized(lock) {
            val prev = entries[a.key]
            if (g != gen) {
                if (prev?.kind == Kind.Pending && queued?.key != a.key) entries.remove(a.key)
                return@synchronized false
            }
            entries[a.key] = when (got) {
                is Found.Copy -> stored(got, a, prev)
                Found.Miss -> Entry(Kind.Miss, askedMs = a.durationMs, reasks = prev?.reasks ?: 0)
                Found.Unavailable -> Entry(Kind.Unavailable)
            }
            true
        }
        log("phone lyrics ${a.key.title} -> ${if (kept) entry(a.key)?.kind?.name?.lowercase() else "dropped"}")
        poke()
    }

    private fun stored(got: Found.Copy, a: Ask, prev: Entry?): Entry {
        val body = got.text.toByteArray(Charsets.UTF_8)
        val p = Lrc.parse(body)
        if (p.have == Lrc.Have.None) return Entry(Kind.Miss, askedMs = a.durationMs, reasks = prev?.reasks ?: 0)
        val parsed = if (syllables(p.lines) && Lrc.write(p.lines) == null) p.copy(lines = p.lines.map { Lrc.Line(it.ms, it.text) }) else p
        return Entry(Kind.Copy, parsed, CRC32().apply { update(body) }.value, got.source, a.durationMs, prev?.reasks ?: 0)
    }

    fun pick(key: PhoneKey, text: String) {
        synchronized(lock) {
            gen++
            if (queued?.key == key) queued = null
            val prev = entries[key]
            entries[key] = stored(Found.Copy(text, Lyrics.HAND), Ask(key, prev?.askedMs ?: 0, emptyList()), prev)
            offset(key, 0)
        }
        picks()?.put(key, text)
        poke()
    }

    fun retry() {
        synchronized(lock) { entries.values.removeAll { it.kind == Kind.Unavailable } }
        poke()
    }

    fun sources(off: String?) {
        synchronized(lock) {
            gen++
            entries.values.removeAll { it.kind == Kind.Miss || it.kind == Kind.Unavailable || (it.kind == Kind.Copy && it.source == off) }
        }
        poke()
    }

    internal fun clear() = synchronized(lock) {
        gen++
        entries.clear()
        offsets.clear()
        served = null
        mode = false
        seen = null
        settled = null
        queued = null
        posted = false
    }

    companion object {
        const val SETTLE_MS = 1500L
        const val COPIES = 16
        const val OFFSETS = 64
        const val REASKS = 2

        fun syllables(lines: List<Lrc.Line>) = lines.any { it.words.isNotEmpty() || it.roles.isNotEmpty() }

        private fun record(l: Lrc.Line) = LyrLine(l.ms, l.text, l.endMs.takeIf { it >= 0 }, words(l.words), l.roles.map { LyrRole(kind(it.kind), it.text, words(it.words)) })

        private fun kind(k: Lrc.RoleKind) = when (k) {
            Lrc.RoleKind.Translit -> Enums.LyrRole.translit
            Lrc.RoleKind.Translation -> Enums.LyrRole.translation
            Lrc.RoleKind.Background -> Enums.LyrRole.background
        }

        private fun words(w: List<Lrc.Word>) = w.map { LyrWord(it.byte, it.ms, it.end, it.joins) }

        private fun <K, V> lru(cap: Int) = object : LinkedHashMap<K, V>(cap, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>) = size > cap
        }

        fun ask(
            a: Ask,
            sources: LyricSources,
            lrclib: (Lrclib.Query) -> Lrclib.Found?,
            netease: (Lrclib.Query) -> Lrclib.Found?,
            plugins: Map<String, (Lrclib.Query) -> Lrclib.Found?>,
            open: (String) -> Boolean,
            result: (String, Boolean) -> Unit,
            log: (String) -> Unit = {},
        ): Found {
            if (sources.ordered.isEmpty() || sources.ordered.all(open)) return Found.Unavailable
            val known = a.durationMs.takeIf { it > 0 }
            val unknown = { id: String -> id == LyricSources.NETEASE && known == null }
            val fit = { f: Lrclib.Found? -> f?.takeIf { it.text.toByteArray(Charsets.UTF_8).size <= Lrc.CAP } }
            val c = LyricChain(sources, { fit(lrclib(it)) }, { fit(netease(it)) }, plugins.mapValues { (_, f) -> { q: Lrclib.Query -> fit(f(q)) } }, LyricSet.SYLLABLE, LrcForms.level(LrcForms.Caps.Cap)) { open(it) || unknown(it) }
                .get(Lrclib.Query(a.key.title, a.key.artist, null, known, a.artists))
            for ((id, o) in c.outcome) {
                when (o) {
                    LyricChain.Outcome.Answered -> result(id, false)
                    is LyricChain.Outcome.Failed -> {
                        log("phone lyrics $id ${a.key.title}: ${o.e}")
                        result(id, true)
                    }
                    else -> {}
                }
            }
            c.found?.let { return Found.Copy(it.text, it.source) }
            val asked = c.outcome.all { (id, o) -> o == LyricChain.Outcome.Answered || (o == LyricChain.Outcome.Skipped && unknown(id)) }
            return if (asked) Found.Miss else Found.Unavailable
        }
    }
}

class KitPhoneLyrics(
    private val phone: PhoneLyrics,
    private val state: () -> State,
    private val shown: StateFlow<Boolean>,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val exec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { Thread(it, "phonelyrics").apply { isDaemon = true } },
) : NpPhoneLyrics {
    private val _revision = MutableStateFlow(0L)
    override val mode: StateFlow<Boolean> = phone.modes
    override val revision: StateFlow<Long> = _revision.asStateFlow()
    private var settle: ScheduledFuture<*>? = null
    private var show: LyricsFetch.Show = LyricsFetch.Show.Off

    override fun setMode(on: Boolean) {
        phone.mode = on
    }

    fun poke() = exec.execute { pump() }

    internal fun idle() {
        exec.submit {}.get()
    }

    private fun pump() {
        phone.see(state(), clock(), shown.value)?.let { wait ->
            settle?.cancel(false)
            settle = exec.schedule({ pump() }, wait, TimeUnit.MILLISECONDS)
        }
        val now = phone.show()
        if (now == show) return
        show = now
        _revision.value++
    }

    fun key(): PhoneKey? = phone.settled?.takeIf { it == PhoneKey.of(state()) }

    override suspend fun lyrics(t: PhoneTrack): String? {
        val key = key()?.takeIf { it.title == t.title && it.artist == t.artist } ?: return null
        val p = phone.entry(key)?.takeIf { it.has }?.copy ?: return null
        if (p.have == Lrc.Have.Synced && PhoneLyrics.syllables(p.lines)) return Lrc.write(p.lines.map { Lrc.cut(it) }) ?: LinkLyrics.text(p.lines.map { LyrLine(it.ms, Lrc.cut(it.text)) })
        return LinkLyrics.text(if (p.have == Lrc.Have.Synced) p.lines.map { LyrLine(it.ms, Lrc.cut(it.text)) } else p.plain.map { LyrLine(null, Lrc.cut(it)) })
    }

    override fun offsetMs(t: PhoneTrack): Int = key()?.let { phone.offset(it) } ?: 0
}
