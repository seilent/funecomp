package net.seilent.funecomp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funekit.screens.music.nowplaying.PhoneRepeat
import net.seilent.funekit.screens.music.nowplaying.PhoneTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitPhoneLyricsTest {
    private val sched = ManualScheduler()
    private val shown = MutableStateFlow(true)
    private val state = State(source = Enums.Source.phone, output = Enums.Output.phoneReceiver, track = 0, title = "Idol", artist = "YOASOBI", durationMs = 213_000)
    private lateinit var kit: KitPhoneLyrics
    private val phone = PhoneLyrics({ sched.execute(it); true }, { PhoneLyrics.Found.Copy(BODY, "lrclib") }, { kit.poke() })

    @Before
    fun setUp() {
        kit = KitPhoneLyrics(phone, { state }, shown, { sched.now }, sched)
    }

    private fun track(title: String = "Idol") = PhoneTrack("Pixel", title, "YOASOBI", "THE BOOK 3", true, false, 213_000, 0, 0, 1f, false, PhoneRepeat.Off, 3, 12, null)

    @Test
    fun theSettledCopyReadsUnshiftedWithItsOffsetAndAnOffsetChangeBumpsTheRevision() = runBlocking {
        kit.poke()
        sched.advance(PhoneLyrics.SETTLE_MS)
        val at = kit.revision.value
        assertTrue("premise: the settled copy bumps the revision", at > 0)
        assertEquals("the copy reads unshifted", LINES, kit.lyrics(track())?.lines())
        assertEquals(0, kit.offsetMs(track()))
        phone.offset(PhoneKey("Idol", "YOASOBI"), 500)
        kit.poke()
        sched.advance(0)
        assertEquals("an offset change bumps the revision once", at + 1, kit.revision.value)
        assertEquals("the copy stays unshifted, the kit shifts it", LINES, kit.lyrics(track())?.lines())
        assertEquals(500, kit.offsetMs(track()))
        assertNull("a track that is not the settled key reads nothing", kit.lyrics(track("Other")))
    }

    private companion object {
        const val BODY = "[00:01.00]one\n[00:03.00]two\n"
        val LINES = listOf("[00:01.00]one", "[00:03.00]two")
    }
}
