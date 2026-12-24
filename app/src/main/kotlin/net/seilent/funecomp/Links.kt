package net.seilent.funecomp

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import net.seilent.funecomp.linkapi.LinkCore
import net.seilent.funecomp.linkapi.LinkFavorites
import net.seilent.funecomp.linkapi.LinkLibrary
import net.seilent.funecomp.linkapi.LinkLyrics
import net.seilent.funecomp.linkapi.LinkPlayer
import net.seilent.funecomp.linkapi.LinkPlaylists
import net.seilent.funecomp.linkapi.LinkQuickplay
import net.seilent.funecomp.linkapi.LinkVolume
import net.seilent.funecomp.sources.LyricSet
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.music.MusicSource
import kotlin.coroutines.CoroutineContext

object Links {
    val core: LinkCore by lazy { LinkCore(Remote, log = { Log.i(Remote.TAG, it) }) }
    val volume: VolumeLevel by lazy { volume(core) }
    val lyricsFetch = MutableStateFlow(true)
    val npShown = MutableStateFlow(false)
    val historyOn = MutableStateFlow(true)
    val music: MusicSource by lazy { music(core) }

    fun volume(core: LinkCore): VolumeLevel = Level(LinkVolume(core))

    fun music(core: LinkCore, work: CoroutineContext = Dispatchers.IO): MusicSource =
        MusicSource(LinkLibrary(core), LinkPlayer(core), LinkQuickplay(core, historyOn.asStateFlow()), LinkFavorites(core, npShown.asStateFlow()), LinkPlaylists(core), LinkLyrics(core, lyricsFetch.asStateFlow(), npShown.asStateFlow(), work, LyricPicks::dap) { on -> withContext(Dispatchers.Main) { LyricSet.ORDER.forEach { Lyrics.set(it, on) } } })
}

private class Level(private val v: LinkVolume) : VolumeLevel {
    override fun percent(): Int = v.percent()

    override fun stepPct(): Int = v.stepPct()

    override suspend fun step(detents: Int) = v.step(detents)

    override suspend fun set(pct: Int) = v.set(pct)

    override fun maxPct(): Int? = v.maxPct()
}
