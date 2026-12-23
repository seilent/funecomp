package net.seilent.funecomp.ui

import android.view.View
import androidx.lifecycle.Lifecycle
import net.seilent.funekit.kit.touch.Arbiter
import net.seilent.funekit.screens.host.HomeState
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.music.MusicSource

internal class DriveParts(
    val arbiter: Arbiter,
    val nav: Nav,
    val host: MusicHost<Screen>,
    val home: HomeState,
    val shell: Shell,
    val view: View,
    val lifecycle: Lifecycle,
    val ctx: () -> Ctx,
    val link: () -> LinkView,
    val music: () -> MusicSource?,
    val eq: () -> List<DeviceEq>,
)
