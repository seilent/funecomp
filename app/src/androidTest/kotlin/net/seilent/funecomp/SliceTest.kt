package net.seilent.funecomp

import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.ui.Shell
import net.seilent.funekit.gen.Tok
import net.seilent.funekit.kit.motion.OverKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SliceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun text(tag: String): String {
        val nodes = compose.onAllNodesWithTag(tag).fetchSemanticsNodes()
        return nodes.firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } ?: ""
    }

    @After
    fun clearLink() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun volume() = Remote.device.playback.state.volume

    private fun shell(s: ActivityScenario<Main>): Shell {
        var shell: Shell? = null
        s.onActivity { shell = it.shell }
        return checkNotNull(shell)
    }

    private fun plate(s: ActivityScenario<Main>) = shell(s).nav.pages.overlay?.kind == OverKind.Volume

    private fun next(s: ActivityScenario<Main>): Offset {
        val shell = shell(s)
        val scale = checkNotNull(shell.sides?.fits).np.scale
        val board = checkNotNull(shell.host).hud.board
        val np = compose.onNodeWithTag("np").fetchSemanticsNode().boundsInRoot
        return Offset(np.left + (Tok.canvasW / 2 + Tok.vol_skipX) * scale.ppu, np.top + board.vol_ringY * scale.ppu)
    }

    @Test
    fun nextAndVolumeStep() {
        val link = InstrumentationRegistry.getArguments().getString("link") ?: "tcp:127.0.0.1:7700"
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, Main::class.java).putExtra(Main.EXTRA_LINK, link)
        ActivityScenario.launch<Main>(intent).use { s ->
            compose.waitUntil(15000) { text("np.title").isNotEmpty() }
            val first = text("np.title")
            val v0 = volume() ?: error("no volume")
            val p0 = Links.volume.percent()
            Log.i(TAG, "connected board=${Remote.device.hello?.board} title=$first volume=$v0")

            val max = Remote.device.playback.state.maxVolume ?: error("no max")
            val pct = Remote.device.settings.values["volumeStep"]?.toIntOrNull() ?: 5
            val dir = if (detent(detent(v0, 1, pct), 1, pct) <= minOf(max, SAFE)) 1 else -1
            val v1 = detent(v0, dir, pct)
            val v2 = detent(v1, dir, pct)
            var failed = false
            try {
                val key = if (dir > 0) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(key)
                compose.waitUntil(5000) { plate(s) }
                assertEquals(v0, volume())
                Log.i(TAG, "volume key opened the plate")

                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(key)
                compose.waitUntil(5000) { volume() == v1 }
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(key)
                compose.waitUntil(5000) { volume() == v2 }
                Log.i(TAG, "volume keys ${volume()}")

                val at = next(s)
                compose.onRoot().performTouchInput { click(at) }
                compose.waitUntil(5000) { text("np.title") != first }
                Log.i(TAG, "next title=${text("np.title")}")

                assertEquals(v2, volume())
            } catch (t: Throwable) {
                failed = true
                throw t
            } finally {
                try {
                    runBlocking { Links.volume.set(p0) }
                    compose.waitUntil(5000) { Links.volume.percent() == p0 }
                } catch (t: Throwable) {
                    if (!failed) throw t
                    Log.w(TAG, "volume restore: $t")
                }
            }
        }
    }

    private fun detent(v: Int, d: Int, pct: Int): Int {
        val p = ((v.coerceIn(0, FULL) * 100 + FULL / 2) / FULL + d * pct).coerceIn(0, 100)
        var n = (p * FULL + 50) / 100
        if (d > 0 && n <= v) n = v + 1
        if (d < 0 && n >= v) n = v - 1
        return n.coerceIn(0, FULL)
    }

    private companion object {
        const val TAG = "FunecompTest"
        const val FULL = 255
        const val SAFE = 120
    }
}
