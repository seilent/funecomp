package net.seilent.funecomp.linkapi

import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.proto.gen.Tok
import kotlin.math.roundToInt

class LinkVolume(private val core: LinkCore) {
    @Volatile private var last: State? = null
    private val lock = Any()
    private var open = 0
    private var aim: Int? = null

    init {
        core.watches += object : LinkCore.Watch {
            override fun state(s: State) {
                last = s
            }
        }
    }

    fun percent(): Int {
        val s = last ?: return 0
        return s.volumePct ?: ((s.volume ?: 0) * 100f / RAW_MAX).roundToInt()
    }

    fun stepPct(): Int = last?.volumeStepPct ?: Tok.volume_stepDefault.toInt()

    fun maxPct(): Int? = last?.maxVolumePct

    private fun target(): Int? = synchronized(lock) { if (open == 0) percent() else aim }

    suspend fun step(detents: Int) {
        if (detents == 0) return
        val at = target()
        if (at != null && ((detents > 0 && at >= (maxPct() ?: 100)) || (detents < 0 && at <= 0))) return
        send(null, Req.volume(step = detents), "step $detents")
    }

    suspend fun set(pct: Int) {
        if (pct == target()) return
        send(pct, Req.volume(percent = pct), "set $pct")
    }

    private suspend fun send(to: Int?, payload: ByteArray, asked: String) {
        synchronized(lock) {
            open++
            aim = to
        }
        try {
            core.edit(Msg.VOLUME, payload) { core.log("volume $asked: no state in ${Proto.pushGateMs} ms, percent ${percent()}") }
        } finally {
            synchronized(lock) { open-- }
        }
    }

    private companion object {
        const val RAW_MAX = 255f
    }
}
