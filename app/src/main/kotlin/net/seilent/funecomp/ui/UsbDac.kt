package net.seilent.funecomp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.screens.settings.SettingPivot
import net.seilent.funekit.screens.settings.SettingsRows

const val USB_DAC_HEADER = "usb dac"
internal const val USB_DAC_PIVOT = "settings"
internal const val USB_MODE_KEY = "usbMode"
internal const val USB_AUDIO = "audio"
internal val USB_DAC_TITLES = listOf("outputGain" to "gain", "usbFeedback" to "usb dac feedback", "usbOutput" to "output")
internal val USB_DAC_MOVED = setOf("usbFeedback", "usbOutput")

class UsbDacRows(private val rows: DeviceRows, private val device: () -> DeviceState) : SettingsRows by rows {
    override val pivots: State<List<SettingPivot>> = derivedStateOf { if (device().usbDac()) listOf(device().usbDacPivot()) else emptyList() }
}

internal class UsbDacOpen {
    var pending: String? = null
    var pendingRev = -1L
    var restore: String? = null
    var asks by mutableIntStateOf(0)
        private set
    var opened = 0

    fun open(back: String?) {
        restore = back
        asks++
    }

    fun picked(device: DeviceState, key: String, from: String?, to: String, refused: Boolean) {
        if (key != USB_MODE_KEY || !device.usbDac()) return
        when {
            refused || to != USB_AUDIO -> pending = null
            from == USB_AUDIO -> {
                pending = null
                open(null)
            }
            else -> {
                pending = from
                pendingRev = device.settings.rev
            }
        }
    }
}

internal fun DeviceState.usbDac(): Boolean = schema.rows.any { it.key in USB_DAC_MOVED }

@Composable
internal fun UsbDacEffects(ctx: Ctx, open: UsbDacOpen, rows: DeviceRows) {
    val mode = ctx.device.settings.values[USB_MODE_KEY]
    val rev = ctx.device.settings.rev
    val linked = ctx.device.hello != null
    val top = ctx.nav.top
    val shown = Page.UsbDac in ctx.nav.stack
    LaunchedEffect(top, linked) { if (top != Page.Settings || !linked) open.pending = null }
    LaunchedEffect(rev) {
        val from = open.pending ?: return@LaunchedEffect
        if (rev == open.pendingRev) return@LaunchedEffect
        open.pending = null
        if (mode == USB_AUDIO && ctx.device.usbDac()) open.open(from)
    }
    LaunchedEffect(open.asks) {
        if (open.asks == open.opened) return@LaunchedEffect
        open.opened = open.asks
        ctx.nav.push(Page.UsbDac)
    }
    LaunchedEffect(mode == USB_AUDIO && linked) {
        if ((mode == USB_AUDIO && linked) || Page.UsbDac !in ctx.nav.stack) return@LaunchedEffect
        open.restore = null
        if (ctx.nav.top == Page.UsbDac) ctx.nav.pop() else ctx.nav.reset(ctx.nav.stack.filter { it != Page.UsbDac })
    }
    LaunchedEffect(shown) {
        if (shown) return@LaunchedEffect
        val back = open.restore ?: return@LaunchedEffect
        open.restore = null
        rows.draft(USB_MODE_KEY, back)
    }
}
