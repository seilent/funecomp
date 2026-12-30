package net.seilent.funecomp.state

import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums

class MediaGate {
    enum class Mode { OFF, ACTIVE, HELD }

    var mode = Mode.OFF
        private set

    fun live(s: State, setting: Boolean, sinkToDap: Boolean): Mode {
        mode = if (wanted(s, setting, sinkToDap)) Mode.ACTIVE else Mode.OFF
        return mode
    }

    fun closed(): Mode {
        mode = if (mode == Mode.ACTIVE) Mode.HELD else Mode.OFF
        return mode
    }

    fun off(): Mode {
        mode = Mode.OFF
        return mode
    }

    companion object {
        fun wanted(s: State, setting: Boolean, sinkToDap: Boolean) =
            setting && !sinkToDap && s.source == Enums.Source.local && Playing.of(s) != Playing.None
    }
}

object RemoteVolume {
    data class Spec(val absolute: Boolean, val max: Int, val current: Int)

    private const val FULL = 255
    private const val PERCENT = 100

    fun spec(s: State): Spec {
        val step = s.volumeStepPct?.takeIf { it > 0 }
        val cap = s.maxVolumePct
        val pct = s.volumePct
        if (step != null && cap != null && pct != null) return Spec(true, ceil(cap, step), ceil(pct.coerceAtMost(cap), step))
        return Spec(false, PERCENT, ((s.volume ?: 0) * PERCENT + FULL / 2) / FULL)
    }

    fun percent(v: Int, s: State): Int? {
        val step = s.volumeStepPct?.takeIf { it > 0 } ?: return null
        val cap = s.maxVolumePct ?: return null
        val max = ceil(cap, step)
        return if (v >= max) cap else (v.coerceAtLeast(0) * step).coerceAtMost(cap)
    }

    private fun ceil(a: Int, b: Int) = (a + b - 1) / b
}

class PanelGuard {
    private var place: List<Int?>? = null
    private var kept = false
    private var upAt: Long? = null
    private var asked: Int? = null
    private var askedAt = 0L
    private var carried = false

    fun state(s: State, now: Long, uptime: Long): Boolean {
        stood(now)
        val at = listOf(s.output, s.volumeStepPct)
        if (at == place) return false
        kept = false
        carried = place != null && recent(uptime)
        upAt = null
        place = at
        return true
    }

    fun level(shown: Int, now: Long) {
        upAt = if (shown > 0) upAt ?: now else null
    }

    fun key(uptime: Long) {
        askedAt = uptime
    }

    fun set(v: Int, shown: Int, now: Long, uptime: Long): Int {
        stood(now)
        val recent = recent(uptime)
        if (!recent) carried = false
        val cut = !kept && (shown == 0 || carried || recent && (asked == 0 || v == asked))
        asked = v
        askedAt = uptime
        return if (cut) v.coerceAtMost(1) else v
    }

    private fun recent(uptime: Long) = uptime - askedAt < PANEL_MS

    private fun stood(now: Long) {
        if (upAt?.let { now - it >= KEPT_MS } == true) kept = true
    }

    private companion object {
        const val PANEL_MS = 1500L
        const val KEPT_MS = 10_000L
    }
}
