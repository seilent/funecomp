package net.seilent.funecomp

import androidx.compose.ui.geometry.Offset
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.OverKind
import net.seilent.funekit.kit.overlay.VolumeHud

internal val OVERLAY_REST = (Tok.motion_volumeOpenEnd + Tok.motion_volumeRestHold).toLong()

internal val OVERLAY_OUT = OVERLAY_REST + Tok.motion_volumeRestSlow.toLong()

internal val OVERLAY_SPAN = OVERLAY_OUT + Tok.motion_volumeScrimOut.toLong()

internal fun Shell.plate() = nav.pages.overlay?.kind == OverKind.Volume

internal val Shell.hud: VolumeHud get() = checkNotNull(host).hud

internal fun Shell.platePx(x: Float, y: Float, frame: Offset = Offset.Zero): Offset {
    val s = checkNotNull(sides?.fits).np.scale
    return Offset(frame.x + s.left + x * s.ppu, frame.y + y * s.ppu)
}

internal fun Shell.plateAt(p: Offset, frame: Offset = Offset.Zero): VolumeHud.Hit {
    val s = checkNotNull(sides?.fits).np.scale
    return hud.hit((p.x - frame.x - s.left) / s.ppu, (p.y - frame.y) / s.ppu)
}
