package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.Req
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funekit.api.Kind
import net.seilent.funekit.api.Library
import net.seilent.funekit.api.LibraryCaps
import net.seilent.funekit.api.LibraryState
import net.seilent.funekit.api.LibraryView
import net.seilent.funekit.api.Listing
import net.seilent.funekit.api.ScanProgress
import net.seilent.funekit.api.engine.Root

class LinkLibrary(private val core: LinkCore) : Library {
    override val generation: StateFlow<Long> = core.generation
    override val roots: StateFlow<List<Root>> = MutableStateFlow<List<Root>>(emptyList()).asStateFlow()
    override val scan: StateFlow<ScanProgress> = core.scan.asStateFlow()
    override val caps: LibraryCaps get() = CAPS
    override val state: StateFlow<LibraryState> = core.cardState.asStateFlow()
    override val artRevision: StateFlow<Long> = core.artRevision.asStateFlow()

    override fun view(): LibraryView = LinkView(core, core.generation.value)

    override fun view(generation: Long): LibraryView = LinkView(core, generation)

    override suspend fun addRoot(treeUri: String) {
        throw UnsupportedOperationException("roots")
    }

    override suspend fun removeRoot(treeUri: String) {
        throw UnsupportedOperationException("roots")
    }

    override suspend fun rescan() {
        core.edit(Msg.ACTION, Req.action(Enums.ActionCmd.rescan))
    }

    fun row(generation: Long, kind: Kind, id: Long): LibRow? = core.listedRow(generation, kind, id)

    fun albumArtist(generation: Long, album: Long): Long? = row(generation, Kind.Album, album)?.artist?.let { core.ids.of(Kind.Artist, it) }

    companion object {
        val CAPS = LibraryCaps(genreAlbums = false, folderTracks = false, trackSetIds = false, unindexed = setOf(Listing.Songs::class, Listing.Search::class))
    }
}
