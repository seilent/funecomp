package net.seilent.funecomp

import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.artist.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LinksTest {
    private val scope = CoroutineScope(Dispatchers.Main)

    @Before
    fun setUp() {
        Lyrics.init(RuntimeEnvironment.getApplication(), Http { _, _ -> Response(404, ByteArray(0)) })
    }

    @After
    fun tearDown() {
        scope.cancel()
        Lyrics.reset()
    }

    private fun fetch(on: Boolean) {
        scope.launch { Links.music.lyrics.setFetch(on) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun sources() = Lyrics.sources.let { it.lrclib to it.netease }

    @Test
    fun aFetchOffThenOnTurnsBothPhoneSourcesOn() {
        Lyrics.set(LyricSources.LRCLIB, true)
        Lyrics.set(LyricSources.NETEASE, false)
        assertEquals(true to false, sources())
        fetch(false)
        assertEquals(false to false, sources())
        fetch(true)
        assertEquals(true to true, sources())
    }
}
