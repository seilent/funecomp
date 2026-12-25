package net.seilent.funecomp.linkapi

import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.QpItem
import net.seilent.funecomp.proto.QueueItem
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Feature
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funekit.api.ArtRef
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.Row
import net.seilent.funekit.core.Section

internal sealed interface Src {
    data class At(val view: Int, val parent: String?, val live: Boolean = false) : Src {
        val key: String get() = parent.orEmpty()
    }

    data class Joined(val parts: List<At>) : Src

    data class Quick(val section: Int) : Src

    data object Queued : Src

    data object None : Src

    data object Shut : Src

    data object Off : Src
}

internal object Rows {
    private val V = Enums.View
    private const val ALBUM = "album"
    private const val SONG = "song"
    private const val ARTIST = "artist"
    val SEARCH = setOf(V.searchArtists, V.searchAlbums, V.searchSongs)
    val ALBUMS = setOf(V.albums, V.artistAlbums, V.searchAlbums)
    private val LETTERS = (0 until Section.count).associateBy { Section.letter(it) }

    fun unsigned(id: Long): String = java.lang.Long.toUnsignedString(id)

    fun src(core: LinkCore, listing: Listing, plays: Boolean = false): Src {
        val ids = core.ids
        return when (listing) {
            Listing.Artists -> Src.At(V.artists, null)
            Listing.Albums -> Src.At(V.albums, null)
            Listing.Songs -> Src.At(V.songs, null)
            Listing.Genres -> Src.At(V.genres, null)
            Listing.Playlists -> if (!core.listsOn.value) Src.Shut else Src.At(V.playlists, "", live = true)
            is Listing.ArtistAlbums -> ids.key(Kind.Artist, listing.artist)?.let { Src.At(V.artistAlbums, it) } ?: Src.None
            is Listing.ArtistTracks -> if (!core.has(Feature.artistSongs)) Src.Off else ids.key(Kind.Artist, listing.artist)?.let { Src.At(V.artistSongs, it) } ?: Src.None
            is Listing.AlbumTracks -> Src.At(V.albumTracks, unsigned(listing.album))
            is Listing.GenreAlbums -> Src.Off
            is Listing.GenreTracks -> ids.key(Kind.Genre, listing.genre)?.let { Src.At(V.genres, it) } ?: Src.None
            is Listing.PlaylistTracks -> if (!core.listsOn.value) Src.Shut else ids.key(Kind.Playlist, listing.playlist)?.let { Src.At(V.playlists, it, live = true) } ?: Src.None
            is Listing.Folder -> ids.key(Kind.Folder, listing.folder)?.let { Src.At(V.folders, it) } ?: Src.None
            is Listing.FolderTracks -> if (!plays) Src.Off else ids.key(Kind.Folder, listing.folder)?.let { Src.At(V.folders, it) } ?: Src.None
            is Listing.Search -> search(listing)
            Listing.Favorites -> Src.At(V.favorites, null, live = true)
            Listing.Pins -> Src.Quick(Enums.QpSection.pins)
            Listing.History -> Src.Quick(Enums.QpSection.history)
            Listing.NewAlbums -> Src.Quick(Enums.QpSection.newAlbums)
            Listing.Queue -> Src.Queued
            Listing.Books -> Src.None
        }
    }

    private fun search(s: Listing.Search): Src {
        val q = Req.cap(s.query, Proto.searchMaxBytes).orEmpty()
        return when (s.kind) {
            null -> Src.Joined(listOf(V.searchArtists, V.searchAlbums, V.searchSongs).map { Src.At(it, q) })
            Kind.Artist -> Src.At(V.searchArtists, q)
            Kind.Album -> Src.At(V.searchAlbums, q)
            Kind.Song -> Src.At(V.searchSongs, q)
            else -> Src.None
        }
    }

    fun lib(core: LinkCore, at: Src.At, r: LibRow, generation: Long): Row? {
        val ids = core.ids
        val name = r.name.orEmpty()
        val count = r.count?.toInt()
        return when (at.view) {
            V.artists, V.searchArtists -> Row(ids.of(Kind.Artist, r.key ?: name), Kind.Artist, name, "", null, count2 = count)
            in ALBUMS -> r.first?.let { Row(it, Kind.Album, name, r.artist.orEmpty(), art(core, it, ALBUM, name, r.artist, r.art?.takeIf { core.has(Feature.artId) } ?: 0L), count = count) }
            V.playlists -> if (at.key.isEmpty()) Row(ids.of(Kind.Playlist, r.key ?: name), Kind.Playlist, name, "", null, count = count, writable = r.writable == true) else song(core, at, r, generation)
            V.genres -> if (at.key.isEmpty()) Row(ids.of(Kind.Genre, r.key ?: name), Kind.Genre, name, "", null, count = count) else song(core, at, r, generation)
            V.folders -> if (r.first?.let { r.key == unsigned(it) } == true) song(core, at, r, generation) else Row(ids.of(Kind.Folder, r.key.orEmpty()), Kind.Folder, name, "", null, count = count)
            else -> song(core, at, r, generation)
        }?.also { if (it.kind == Kind.Artist || it.kind == Kind.Album) core.listed(generation, it.kind, it.id, r) }
    }

    private fun song(core: LinkCore, at: Src.At, r: LibRow, generation: Long): Row? {
        val id = r.first ?: return null
        val album = if (at.view == V.albumTracks) at.parent?.toULongOrNull()?.toLong() else r.albumKey?.toULongOrNull()?.toLong()
        val albumArtist = if (at.view == V.albumTracks) album?.let { core.listedRow(generation, Kind.Album, it)?.artist } else r.albumArtist
        core.know(id, album, r.artist, albumArtist)
        return Row(id, Kind.Song, r.name.orEmpty(), r.artist.orEmpty(), null, album = r.album)
    }

    fun queue(core: LinkCore, q: QueueItem, stamp: Long): Row {
        val art = q.track?.takeIf { core.has(Feature.art) }?.let { ArtRef.Track(it, stamp) }
        return Row(q.track ?: 0L, Kind.Song, q.title.orEmpty(), q.artists.joinToString(", "), art, durationMs = q.durationMs, album = q.album)
    }

    fun quick(core: LinkCore, q: QpItem): Row? {
        val name = q.name.orEmpty()
        val count = q.count?.toInt()
        return when (q.kind) {
            Enums.QpKind.song -> q.first?.let { Row(it, Kind.Song, name, q.artist.orEmpty(), art(core, it, SONG, name, q.artist)) }
            Enums.QpKind.album -> q.first?.let { Row(it, Kind.Album, name, q.artist.orEmpty(), art(core, it, ALBUM, name, q.artist), count = count) }
            Enums.QpKind.artist -> Row(core.ids.of(Kind.Artist, q.key ?: name), Kind.Artist, name, "", q.first?.let { art(core, it, ARTIST, name, null) }, count2 = count)
            else -> null
        }
    }

    private fun named(kind: String, title: String, artist: String): Long = Ids.fnv("$kind\n$title\n$artist") or Long.MIN_VALUE

    fun playing(core: LinkCore, track: Long): ArtRef? {
        val p = core.playing?.takeIf { it.track == track && core.has(Feature.art) } ?: return null
        return ArtRef.Track(track, named(SONG, p.title, p.artist))
    }

    private fun art(core: LinkCore, track: Long, kind: String, title: String, artist: String?, artId: Long = 0L): ArtRef? =
        if (core.has(Feature.art)) ArtRef.Track(track, named(kind, title, artist.orEmpty()), artId) else null

    fun sections(runs: List<LibSection>): ByteArray {
        val out = ArrayList<Byte>()
        for (r in runs) {
            val letter = (LETTERS[r.letter] ?: 0).toByte()
            repeat((r.rows ?: 0L).toInt()) { out += letter }
        }
        return out.toByteArray()
    }
}
