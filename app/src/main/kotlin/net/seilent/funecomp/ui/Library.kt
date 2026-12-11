package net.seilent.funecomp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import net.seilent.funecomp.state.DeviceState
import net.seilent.funecomp.state.LibKey
import net.seilent.funecomp.state.LibList
import net.seilent.funekit.screens.host.IdleClock

@Composable
fun libList(device: DeviceState, control: Control, view: Int, parent: String): LibList? {
    val list = device.lib.pages[LibKey(view, parent)]
    LaunchedEffect(view, parent, device.lib.rev, list == null) {
        if (list == null && device.has("library")) control.libGet(view, parent, 0)
    }
    return list
}

class Ctx(val device: DeviceState, val control: Control, val nav: Nav, val sheet: SheetState, val toast: ToastState, val browse: BrowseSessions, val idle: IdleClock? = null, val live: () -> DeviceState = { device })

internal fun playRefused(device: DeviceState, toast: ToastState): Boolean = refusal(device.playRefusal, toast)

private fun refusal(line: String?, toast: ToastState): Boolean {
    line ?: return false
    toast.show(line, "")
    return true
}
