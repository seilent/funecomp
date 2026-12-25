package net.seilent.funecomp.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.gen.Tok

internal const val PIN_LEAD_MS = 200L
val LocalUptime = staticCompositionLocalOf<() -> Long> { SystemClock::uptimeMillis }

class BackdropArt(val image: ImageBitmap, val face: Pair<Double, Double>? = null, val entry: ArtCache.Entry? = null, val wrongArtist: Boolean = false, val point: Pair<Int, Int>? = null, val artists: List<String> = emptyList())

data class BackdropRead(val artists: List<String>, val found: Boolean)

@Composable
fun BackRing(ring: Float = Tok.backRing, stroke: Float? = null, x: Float = Tok.backRingX, y: Float = Tok.backRingY, glyph: Float = ring / 2, onBack: () -> Unit) {
    val ui = LocalUi.current
    val press = rememberPress()
    Box(
        Modifier.size(ui.px(x + ring).dp(), ui.px(y + ring).dp()).drawWithContent { clipRect(0f, -ui.scale.headerDrop.toFloat(), ui.px(ui.w), ui.px(ui.h)) { this@drawWithContent.drawContent() } }
            .press({ onBack() }, press = press, tag = "back"),
    ) {
        Box(Modifier.at(ui.px(x), ui.px(y), unbounded = true)) { Ring(ring, GlyphName.BACK, Look.Focus(true), press = press, tag = "back", stroke = stroke, glyphSize = glyph) }
    }
}
