package net.seilent.funecomp.ui

import android.os.SystemClock
import net.seilent.funecomp.Tap
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funekit.screens.music.overlay.DeleteDone

internal class KitConfirm(private val control: Control, private val ask: DeleteAsk, private val asking: () -> Unit) {
    suspend fun press(at: Long): DeleteDone = control.libDelete(ask, Tap(SystemClock.elapsedRealtime()), asking)
}
