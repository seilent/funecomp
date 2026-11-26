package net.seilent.funecomp.linkapi

import kotlinx.coroutines.flow.MutableStateFlow
import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.gen.Msg
import net.seilent.funecomp.proto.gen.Tags
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class Rig(dir: File? = null, store: String? = "dap") {
    val port = FakePort(store, dir)
    val logs = CopyOnWriteArrayList<String>()
    val core = LinkCore(port, FakePort.direct) { logs += it }
    val library = LinkLibrary(core)
    val player = LinkPlayer(core)
    val shown = MutableStateFlow(true)
    val favorites = LinkFavorites(core, shown)
    val playlists = LinkPlaylists(core)
    val quickplay = LinkQuickplay(core)
    val lyrics = LinkLyrics(core, MutableStateFlow(true), shown) {}

    fun lib(): FakePort.Ask = port.one(Msg.LIB_GET)

    fun answer(ask: FakePort.Ask, rows: List<LibRow>, total: Long = (ask.body.long(Tags.LibGet.offset) ?: 0) + rows.size, snap: Long? = ask.body.long(Tags.LibGet.snapRev) ?: 1, libRev: Long = ask.body.long(Tags.LibGet.libRev) ?: 1, sections: List<LibSection> = emptyList()) {
        port.lib(ask.body.int(Tags.LibGet.view)!!, ask.body.str(Tags.LibGet.parent) ?: "", rows, ask.body.long(Tags.LibGet.offset) ?: 0, total, snap, libRev, sections)
        ask.ok()
    }

    companion object {
        fun track(id: Long, name: String = "t$id", artist: String = "A") = LibRow(name, 1, id, id.toString(), artist = artist)

        fun album(id: Long, name: String = "al$id") = LibRow(name, 3, id, id.toString(), artist = "A")

        fun artist(name: String) = LibRow(name, 5, 1, name)

        fun list(name: String, source: String, count: Long = 3) = LibRow(name, count, null, source)

        fun gen(epoch: Long, snap: Long) = (epoch shl 32) or snap
    }
}
