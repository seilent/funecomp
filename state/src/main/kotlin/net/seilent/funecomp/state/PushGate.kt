package net.seilent.funecomp.state

import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Proto

object PushGate {
    enum class PhoneArtRule { Any, PausedOnly }

    val PHONE_ART_RULE = PhoneArtRule.Any

    const val BLUETOOTH = "dap on bluetooth"

    const val SETTLE = "waiting for playback to settle"

    private val RADIO_FREE = setOf(Enums.Output.wired, Enums.Output.speaker, Enums.Output.usbDac)

    fun radioFree(d: DeviceState): Boolean = d.playback.state.output.let { it != null && it in RADIO_FREE }

    fun held(d: DeviceState): Boolean = d.playback.state.output != null && !radioFree(d) && !receiver(d)

    fun open(d: DeviceState, now: Long): Boolean {
        val p = d.playback
        if (!radioFree(d)) return false
        val start = p.gateAt ?: return true
        return now - start >= Proto.pushGateMs
    }

    fun bulk(d: DeviceState, now: Long): Boolean = open(d, now) || receiver(d)

    fun receiver(d: DeviceState): Boolean {
        val s = d.playback.state
        return s.source == Enums.Source.phone && s.output == Enums.Output.phoneReceiver
    }

    fun phoneArt(d: DeviceState, rule: PhoneArtRule = PHONE_ART_RULE): Boolean {
        if (!receiver(d)) return false
        return when (rule) {
            PhoneArtRule.Any -> true
            PhoneArtRule.PausedOnly -> d.playback.state.playing != true
        }
    }

    fun artKey(d: DeviceState, rule: PhoneArtRule = PHONE_ART_RULE): List<Any?> {
        val s = d.playback.state
        return listOf(s.artists, s.output, s.queueRev, s.slot, phoneArt(d, rule))
    }

    fun card(d: DeviceState): Boolean = d.cardDown

    fun rearm(d: DeviceState): Boolean = !d.cardDown && d.playback.state.imgHold != true

    fun refetch(d: DeviceState, now: Long): Boolean {
        if (!rearm(d)) return false
        if (open(d, now)) return true
        val at = d.playback.stoppedAt ?: return false
        return now - at >= Proto.imgRefetchIdleMs
    }

    fun bluetooth(d: DeviceState): Boolean {
        val s = d.playback.state
        return s.playing == true && (s.output == Enums.Output.btHeadset || s.output == Enums.Output.phoneReceiver)
    }
}
