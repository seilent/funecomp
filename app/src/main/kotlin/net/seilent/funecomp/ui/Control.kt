package net.seilent.funecomp.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.seilent.funecomp.KitPhoneLyrics
import net.seilent.funecomp.LinkNotice
import net.seilent.funecomp.Lyrics
import net.seilent.funecomp.link.Session
import net.seilent.funecomp.proto.GraphicBand
import net.seilent.funecomp.proto.Profile
import net.seilent.funecomp.proto.SvcKey
import net.seilent.funecomp.Tap
import net.seilent.funecomp.state.DeleteAsk
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funecomp.state.SvcOpens
import net.seilent.funekit.artist.Accounts
import net.seilent.funekit.artist.ArtBlocks
import net.seilent.funekit.artist.ArtCache
import net.seilent.funekit.artist.ArtPicks
import net.seilent.funekit.artist.AutoEqIndex
import net.seilent.funekit.artist.AutoEqList
import net.seilent.funekit.artist.BrowseFeed
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.artist.Offer
import net.seilent.funekit.artist.Tile
import net.seilent.funekit.screens.host.VolumeLevel
import net.seilent.funekit.screens.music.MusicSource
import net.seilent.funekit.screens.music.overlay.DeleteDone

enum class Phase { NONE, CONNECTING, LIVE, DOWN, STOPPED }

enum class Battery(val word: String) { UNRESTRICTED("unrestricted"), OPTIMIZED("optimized"), RESTRICTED("restricted") }

@Immutable
data class LinkView(
    val phase: Phase = Phase.NONE,
    val device: String? = null,
    val bye: Int? = null,
    val permission: Boolean = true,
    val everLive: Boolean = false,
    val board: String? = null,
    val battery: Battery? = null,
    val askBattery: Boolean = false,
    val mediaControls: Boolean = true,
    val lyrics: LyricSources = Lyrics.DEFAULT,
    val reconnect: Boolean = false,
    val askReconnect: Boolean = false,
    val bluetoothOff: Boolean = false,
    val installing: Boolean = false,
    val rejoining: Boolean = false,
    val address: String? = null,
)

@Immutable
data class PickFor(val name: String, val mbid: String? = null, val library: Boolean = false, val origin: Int? = null)

@Immutable
data class UnitPhoto(val name: String, val mbid: String?, val drawn: Boolean, val artist: PickFor)

data class Conflict(val name: String, val mbid: String?, val chosen: Boolean)

class BrowseTile(val tile: Tile, val image: ImageBitmap)

class Preview(val offer: Offer, val image: ImageBitmap?, val source: ImageBitmap? = null, val window: IntRect? = null, val faceY: Double? = null)

sealed interface Previewed {
    class Ok(val previews: List<Preview>) : Previewed
    class Refused(val reason: String) : Previewed
    data object Closed : Previewed
}

@Immutable
data class SvcAsk(val service: String, val name: String, val seq: Long, val host: String, val link: String, val page: Boolean = false, val armed: Boolean = false)

@Immutable
data class SvcLine(val title: String, val line: String, val id: Int)

@Immutable
data class SvcView(val ask: SvcAsk? = null, val line: SvcLine? = null, val held: Set<String> = emptySet(), val reopen: String? = null)

@Immutable
data class Bonded(val name: String, val address: String, val companion: Boolean = false)

@Immutable
data class Detected(val name: String, val address: String)

@Immutable
data class Flight(val name: String, val address: String, val paired: Boolean = false)

interface Control {
    fun transport(cmd: Int, seekMs: Long? = null, on: Boolean? = null, repeat: Int? = null)
    fun receiverMode(on: Boolean, done: (String?) -> Unit) {}
    val receiverAsked: Boolean get() = false
    fun libGet(view: Int, parent: String, offset: Long)
    fun set(key: String, value: String, done: (Int?) -> Unit = {}) = set(listOf(key to value), done)
    fun set(values: List<Pair<String, String>>, done: (Int?) -> Unit = {})
    fun draft(kind: Int, value: String? = null, role: Int? = null, minutes: Long? = null, unixS: Long? = null, zoneS: Int? = null, pending: () -> Unit = {}, done: (Int?, String?) -> Unit = { _, _ -> })
    fun endOfTrack(done: (Int?, String?) -> Unit = { _, _ -> }) = done(-1, null)
    fun eqSet(slot: String, key: String? = null, ints: Profile? = null, mode: Int? = null, graphicKey: String? = null, gains: List<GraphicBand>? = null, on: Boolean? = null, done: (Int?) -> Unit = {})
    fun eqPreset(op: Int, slot: String?, key: String?, name: String?, ints: Profile?, replace: Boolean, mode: Int? = null, gains: List<GraphicBand>? = null, done: (Int?, String?) -> Unit) {}
    fun eqExport(slot: String, key: String, mode: Int?, done: (Session.Result) -> Unit) {}
    fun action(cmd: Int, track: Long? = null, done: (Int?, String?) -> Unit = { _, _ -> })
    fun refusals(show: ((String, String) -> Unit)?, owner: ((String, String) -> Unit)? = null) {}
    val music: MusicSource? get() = null
    val level: VolumeLevel? get() = null
    fun bonded(): List<Bonded> = emptyList()
    fun choose(address: String) {}
    fun askPermission() {}
    fun retry() {}
    fun openBluetoothSettings() {}
    fun pairBoard(address: String) {}
    fun cancelBoard(address: String) {}
    fun laterBoard(address: String) {}
    fun connectionShown() {}
    val boardRev: Int get() = 0
    val flight: Flight? get() = null
    val picking: Boolean get() = false
    fun detectedBoards(): List<Detected> = emptyList()
    fun pairDevice() {}
    fun disconnect() {}
    fun allowBackground() {}
    fun backgroundLater() {}
    fun scrobble(accounts: Accounts) {}
    fun lastFmSignIn() {}
    fun signOut(service: String) {}
    fun openListenBrainzToken() {}
    fun listenBrainzToken(token: String) {}
    fun eqFile(done: (String, String?) -> Unit) {}
    fun autoEqList(done: (AutoEqList?) -> Unit) {}
    suspend fun autoEqView(list: AutoEqList, query: String): AutoEqList.View = withContext(Dispatchers.Default) { list.view(query) }
    fun autoEqProfile(entry: AutoEqIndex.Entry, done: (String?) -> Unit) {}
    fun mediaControls(on: Boolean) {}
    fun notifyBattery(): String = LinkNotice.BELOW
    fun notifyBattery(value: String) {}
    fun notifyLevel(): Int = LinkNotice.LEVEL
    fun notifyLevel(value: Int) {}
    fun openLinkNotice() {}
    fun lyricsMode(): Boolean
    fun lyricsMode(on: Boolean)
    fun lyricSource(id: String, on: Boolean) {}
    fun lyricMove(id: String, by: Int) {}
    fun lyricsOffset(track: Long, ms: Int?, done: (Int?, Int?) -> Unit) = done(-1, null)
    fun lyricsOffsetEdit(edit: OffsetEdit?) {}
    fun phoneOffset(key: PhoneKey, ms: Int?, done: (Int?, Int?) -> Unit) = done(-1, null)
    fun phoneCover(crc: Long): ImageBitmap? = null
    val phoneKit: KitPhoneLyrics? get() = null
    fun reconnect(on: Boolean) {}
    fun npWhenIdle(): Boolean = false
    fun npWhenIdle(on: Boolean) {}
    fun firmwareCheck() {}
    fun firmwareOpened() {}
    fun firmwareDownload() {}
    fun firmwareCancel() {}
    fun firmwareDelete() {}
    fun firmwareFile(done: (PickedFile) -> Unit) {}
    fun firmwareSettings(checkDaily: Boolean, prereleases: Boolean) {}
    fun firmwareSend(picked: Boolean) {}
    fun firmwareStopSend() {}
    fun firmwarePage(url: String) {}
    fun playerSend(version: String) {}
    fun playerDelete() {}
    fun playerCancel() {}
    fun autoUpdateDue(): String? = null
    fun autoUpdateOpened(unit: String) {}
    fun autoUpdateAsking(on: Boolean) {}
    fun appFile() {}
    fun appSend() {}
    fun appStop() {}
    fun updateCheck() {}
    fun updateInstall() {}
    fun updateCancel() {}
    fun blockArt(e: ArtCache.Entry) {}
    fun wrongArtist(e: ArtCache.Entry) {}
    fun unitPhoto(done: (UnitPhoto?) -> Unit) = done(null)
    fun blockUnit(name: String, mbid: String?) {}
    fun conflict(name: String, mbid: String?, shown: ArtCache.Entry?, done: (Conflict?) -> Unit) = done(null)
    fun keepCard(name: String, mbid: String?) {}
    fun usePhone(target: PickFor, shown: ArtCache.Entry?) {}
    fun unblock(r: ArtBlocks.Record) {}
    fun clearArt(source: String?) {}
    fun artUsage(done: (Map<String?, ArtCache.Usage>) -> Unit) {}
    fun backdropRead(): BackdropRead? = null
    fun backdropOf(image: ImageBitmap): List<String>? = null
    fun pickLink(text: String, name: String, done: (Previewed) -> Unit): () -> Unit = {}
    fun pickGallery(done: (Previewed) -> Unit): () -> Unit = {}
    fun browse(name: String, mbid: String?, px: Int, sections: (List<String>) -> Unit, tile: (String, BrowseTile) -> Unit, sectionDone: (String) -> Unit, search: (BrowseFeed.Search) -> Unit, done: (Boolean) -> Unit): () -> Unit = {}
    fun takeTile(t: Tile, done: (Previewed) -> Unit): () -> Unit = {}
    fun browseShown(section: String) {}
    fun pick(target: PickFor, offer: Offer, point: Pair<Int, Int>? = null) {}
    fun undoPick(p: ArtPicks.Pick) {}
    fun tryAgain(p: ArtPicks.Pick) {}
    fun pickHandled(name: String) {}
    fun svcSeen(service: String, seq: Long) {}
    fun svcSheet() {}
    fun svcLineShown(id: Int) {}
    fun svcOpen(service: String, seq: Long) {}
    fun svcContinue() {}
    fun svcTake(service: String, seq: Long, link: String, host: String?, listed: Boolean): SvcOpens.Verdict = SvcOpens.Verdict.ASK
    fun svcKnown(service: String, host: String) {}
    fun svcCancel() {}
    fun svcKeys(service: String, keys: List<SvcKey>, done: (String) -> Unit) {}
    fun svcStart(service: String, done: (String?) -> Unit) {}
    fun svcStartCancel(service: String) {}
    fun svcLogout(service: String, account: String, downloads: Long?, done: (String?) -> Unit) {}
    fun svcReopened() {}
    fun secure(on: Boolean) {}
    fun deleteTarget(): Pair<String, Any?>? = null
    val deleteWaiting: Boolean get() = false
    suspend fun libDelete(ask: DeleteAsk, tap: Tap, asking: () -> Unit): DeleteDone = DeleteDone.Refused
    fun scrobAllow(tap: Tap, done: (String?) -> Unit) {}
    fun scrobShown() {}
}

const val LIB_PAGE = 100L
