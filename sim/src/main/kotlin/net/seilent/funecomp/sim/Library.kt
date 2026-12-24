package net.seilent.funecomp.sim

import net.seilent.funecomp.proto.LibRow
import net.seilent.funecomp.proto.LibSection
import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funekit.core.ArtKey
import net.seilent.funekit.core.Section
import java.io.File
import java.text.Normalizer

class Track(
    val id: Long,
    val artist: String,
    val artists: List<String>,
    val album: String,
    val albumArtist: String,
    val title: String,
    val durationMs: Long,
    val folder: String,
    val file: String,
    val mbids: List<String> = artists.map { "" },
    val genre: String = "",
    val no: Int = 1,
    val service: String? = null,
    val serviceKey: Long? = null,
    val book: Boolean = false,
    val albumFixed: Boolean = false,
    val isrc: String? = null,
) {
    fun mbidOf(name: String): String? = ArtKey.fold(name).let { key -> mbids.getOrNull(artists.indexOfFirst { ArtKey.fold(it) == key }) }?.takeIf { it.isNotEmpty() }
}

private class Album(val artist: String, val album: String, val genre: String, val titles: List<String>)

class Artist(val name: String, val tracks: List<Track>)

class Playlist(val name: String, val source: String, val tracks: List<Long>)

class Library(val tracks: List<Track>, val services: List<Track> = emptyList(), playlists: List<Playlist> = emptyList(), val books: List<Track> = emptyList()) {
    val byId: Map<Long, Track> = (tracks + services + books).associateBy { it.id }
    val favorites = LinkedHashSet<Long>()
    val disliked = LinkedHashSet<Long>()
    var rev = 1L
    var snapRev = 1L
    private val lists = playlists.toMutableList()
    private val hidden = HashSet<String>()

    val playlists: List<Playlist> get() = lists.filter { it.source !in hidden }.sortedWith(LIST_ORDER)

    fun rename(source: String, to: String, name: String) {
        val i = lists.indexOfFirst { it.source == source }
        if (i >= 0) lists[i] = Playlist(name, to, lists[i].tracks)
        rev++
    }

    fun delete(source: String) {
        lists.removeAll { it.source == source }
        rev++
    }

    fun edit(source: String, tracks: List<Long>) {
        val i = lists.indexOfFirst { it.source == source }
        if (i >= 0) lists[i] = Playlist(lists[i].name, source, tracks)
        rev++
    }

    fun create(name: String, source: String, tracks: List<Long>) {
        lists += Playlist(name, source, tracks)
        rev++
    }

    fun append(source: String, tracks: List<Long>) {
        lists.firstOrNull { it.source == source }?.let { edit(source, it.tracks + tracks) }
    }

    fun favor(tracks: List<Long>): Int {
        val fresh = tracks.distinct().filter { it !in favorites }
        fresh.asReversed().forEach { favorites += it }
        if (fresh.isNotEmpty()) rev++
        return fresh.size
    }

    fun heart(track: Long): Int = if (track in favorites) Enums.Heart.favorite else if (track in disliked) Enums.Heart.disliked else Enums.Heart.none

    fun setHeart(track: Long, to: Int) {
        if (to == Enums.Heart.favorite) favorites += track else favorites -= track
        if (to == Enums.Heart.disliked) disliked += track
        if (to == Enums.Heart.none) disliked -= track
        rev++
    }

    fun settleHearts() {
        disliked -= favorites
        rev++
    }

    fun rowsOf(source: String?): List<Long>? = if (source == null) favorites.toList().reversed() else listTracks(source)

    fun setRows(source: String?, rows: List<Long>) {
        if (source != null) return edit(source, rows)
        favorites.clear()
        favorites += rows.asReversed()
        rev++
    }

    fun taken(name: String, source: String) = lists.any { listFold(it.name) == listFold(name) || listFold(it.source) == listFold(source) }

    private fun listTracks(parent: String): List<Long>? = playlists.firstOrNull { it.source == parent }?.tracks?.filter { it in byId }

    private fun listRow(p: Playlist): LibRow {
        val ts = p.tracks.filter { it in byId }
        return LibRow(p.name, ts.size.toLong(), ts.firstOrNull(), p.source)
    }

    private val albums: List<List<Track>> =
        tracks.groupBy { it.album to it.albumArtist }.values.toList()

    private val albumPos: Map<Long, Int> by lazy { albums.withIndex().flatMap { (i, a) -> a.map { it.id to i } }.toMap() }

    private val albumOrder: List<List<Track>> by lazy { keyOrder(albums, false, { it[0].album }) }

    private val songs: List<Track> by lazy { keyOrder(tracks, false, { it.title }) }

    private val byArtist: Map<String, Artist> by lazy {
        val m = LinkedHashMap<String, MutableList<Track>>()
        val spells = HashMap<String, HashMap<String, Int>>()
        fun link(name: String, ts: List<Track>) {
            val key = ArtKey.fold(name)
            m.getOrPut(key) { ArrayList() } += ts
            spells.getOrPut(key) { HashMap() }.merge(name, ts.size, Int::plus)
        }
        for (t in tracks) for (a in t.artists.distinctBy { ArtKey.fold(it) }) link(a, listOf(t))
        for (a in albums) if (credited(a)) link(a[0].albumArtist, a)
        m.mapValues { (key, ts) -> Artist(held(spells.getValue(key)), ts.sortedBy { albumPos.getValue(it.id) }) }
    }

    private val artistOrder: List<Artist> by lazy { keyOrder(byArtist.values.toList(), true, { it.name }) }

    private fun artistOf(name: String): Artist? = byArtist[ArtKey.fold(name)]

    private fun credited(a: List<Track>): Boolean {
        val key = ArtKey.fold(a[0].albumArtist)
        return a.any { it.albumFixed } && key != VARIOUS && key != UNKNOWN && a.none { t -> t.artists.any { ArtKey.fold(it) == key } }
    }

    private val byAlbumArtist: Map<String, Artist> by lazy {
        val m = LinkedHashMap<String, MutableList<Track>>()
        for (a in albums) for (key in heads(a)) m.getOrPut(key) { ArrayList() } += a
        m.mapValues { (key, ts) -> Artist(byArtist[key]?.name ?: VARIOUS, ts) }
    }

    private val albumArtistOrder: List<Artist> by lazy {
        val various = byAlbumArtist[VARIOUS]?.takeIf { VARIOUS !in byArtist }
        keyOrder(artistOrder.mapNotNull { byAlbumArtist[ArtKey.fold(it.name)] } + listOfNotNull(various), true, { it.name })
    }

    private fun heads(a: List<Track>): List<String> {
        val key = ArtKey.fold(a[0].albumArtist)
        return when {
            key in byArtist -> listOf(key)
            key == VARIOUS -> listOf(VARIOUS)
            else -> a.flatMap { t -> t.artists.map { ArtKey.fold(it) } }.distinct()
        }
    }

    private fun orderBy(byAlbum: Boolean) = if (byAlbum) albumArtistOrder else artistOrder

    private fun artistOf(name: String, byAlbum: Boolean): Artist? = (if (byAlbum) byAlbumArtist[ArtKey.fold(name)] else null) ?: artistOf(name)

    private fun heldBy(a: Artist, byAlbum: Boolean): Artist = (if (byAlbum) byAlbumArtist[ArtKey.fold(a.name)] else null) ?: a

    private fun albumOf(key: String): List<Track>? = key.toULongOrNull()?.toLong()?.let { albumPos[it] }?.let { albums[it] }

    fun withBook() = Library(tracks, services, lists, book()).also {
        it.favorites += favorites
        it.disliked += disliked
        it.hidden += hidden
        it.rev = rev
        it.snapRev = snapRev
    }

    fun albumKey(track: Long): String? = albumPos[track]?.let { java.lang.Long.toUnsignedString(albums[it][0].id) }

    fun albumAt(first: Long): List<Track>? = albums.firstOrNull { it[0].id == first }

    fun albumNamed(album: String, artist: String): List<Track>? = albums.firstOrNull { it[0].album == album && it[0].albumArtist == artist }

    fun newest(n: Int): List<List<Track>> = albums.asReversed().take(n)

    fun artistTracks(name: String, byAlbum: Boolean = false): List<Track>? = artistOf(name, byAlbum)?.tracks

    fun artistName(name: String, byAlbum: Boolean = false): String? = artistOf(name, byAlbum)?.name

    fun without(gone: Set<Long>): Library = Library(tracks.filter { it.id !in gone }, services, lists.toList(), books).also { it.hidden += hidden }

    private fun albumRow(a: List<Track>) = LibRow(a[0].album, a.size.toLong(), a[0].id, java.lang.Long.toUnsignedString(a[0].id), artist = a[0].albumArtist.ifEmpty { null })

    private fun trackRow(t: Track, artist: Boolean = false, album: Boolean = false) = LibRow(
        t.title, 1, t.id, java.lang.Long.toUnsignedString(t.id), artist = t.artists.joinToString(", ").takeIf { artist && it.isNotEmpty() },
        album = t.album.takeIf { album }, albumKey = albumKey(t.id).takeIf { album }, albumArtist = t.albumArtist.takeIf { album },
    )

    private fun artistRow(a: Artist) = LibRow(a.name, a.tracks.size.toLong(), a.tracks[0].id, a.name, a.tracks[0].mbidOf(a.name))

    fun rows(view: Int, parent: String, artist: Boolean = false, album: Boolean = false, byAlbum: Boolean = false): List<LibRow>? = when (view) {
        Enums.View.artists -> orderBy(byAlbum).map { artistRow(it) }
        Enums.View.albums -> albumOrder.map { albumRow(it) }
        Enums.View.songs -> songs.map { trackRow(it, artist, album) }
        Enums.View.artistAlbums -> artistOf(parent, byAlbum)?.tracks?.map { albumPos.getValue(it.id) }?.distinct()?.map { albumRow(albums[it]) }
        Enums.View.artistSongs -> artistOf(parent, byAlbum)?.tracks?.map { trackRow(it, artist, album) }
        Enums.View.albumTracks -> albumOf(parent)?.map { trackRow(it, artist) }
        Enums.View.playlists -> if (parent.isEmpty()) playlists.map { listRow(it) } else listTracks(parent)?.map { trackRow(byId.getValue(it), artist, album) }
        Enums.View.folders -> {
            val under = under(parent)
            if (parent.isNotEmpty() && under.isEmpty()) {
                null
            } else {
                subfolders(parent).map { path ->
                    LibRow(path.substringAfterLast('/'), under(path).size.toLong(), own(leaf(path))[0].id, path)
                } + own(parent).map { trackRow(it, artist, album) }
            }
        }
        Enums.View.favorites -> favorites.toList().reversed().mapNotNull { byId[it] }.map { trackRow(it, artist, album) }
        Enums.View.disliked -> disliked.toList().reversed().mapNotNull { byId[it] }.map { trackRow(it, artist, album) }
        Enums.View.genres -> if (parent.isEmpty()) {
            genres().map { g ->
                val ts = byGenre.getValue(ArtKey.fold(g))
                LibRow(g, ts.size.toLong(), ts[0].id, g)
            }
        } else {
            byGenre[ArtKey.fold(parent)]?.map { trackRow(it, artist, album) }
        }
        Enums.View.searchArtists -> search(parent).artists.map { artistRow(heldBy(it, byAlbum)) }
        Enums.View.searchAlbums -> search(parent).albums.map { albumRow(it) }
        Enums.View.searchSongs -> search(parent).songs.map { trackRow(it, artist, album) }
        else -> null
    }

    class Hits(val artists: List<Artist>, val albums: List<List<Track>>, val songs: List<Track>)

    fun search(query: String): Hits {
        val terms = terms(query)
        if (terms.isEmpty()) return Hits(emptyList(), emptyList(), emptyList())
        fun on(text: String) = searchFold(text).let { f -> terms.map { found(f, it) } }
        val artistOn = byArtist.mapValues { on(it.value.name) }
        val albumOn = albums.map { a -> on(a[0].album).zip(on(a[0].albumArtist)) { x, y -> x || y } }
        val hits = songs.filter { t ->
            val title = on(t.title)
            val al = albumPos[t.id]?.let { albumOn[it] }
            val ar = t.artists.map { artistOn.getValue(ArtKey.fold(it)) }
            terms.indices.all { i -> title[i] || al?.get(i) == true || ar.any { it[i] } }
        }
        return Hits(artistOrder.filter { a -> artistOn.getValue(ArtKey.fold(a.name)).all { it } }, albumOrder.filter { a -> albumOn[albumPos.getValue(a[0].id)].all { it } }, hits)
    }

    fun sections(view: Int, parent: String, byAlbum: Boolean = false): List<LibSection>? {
        val names = when (view) {
            Enums.View.artists -> orderBy(byAlbum).map { it.name }
            Enums.View.albums -> albumOrder.map { it[0].album }
            Enums.View.songs -> songs.map { it.title }
            Enums.View.folders -> subfolders(parent).map { it.substringAfterLast('/') }
            Enums.View.searchArtists -> search(parent).artists.map { it.name }
            Enums.View.searchAlbums -> search(parent).albums.map { it[0].album }
            Enums.View.searchSongs -> search(parent).songs.map { it.title }
            else -> return emptyList()
        }
        val the = view == Enums.View.artists || view == Enums.View.searchArtists
        val runs = ArrayList<LibSection>()
        for (n in names) {
            val letter = Section.letter(Section.key(n, the).letter)
            val last = runs.lastOrNull()
            if (last?.letter == letter) runs[runs.lastIndex] = last.copy(rows = (last.rows ?: 0L) + 1) else runs += LibSection(letter, 1)
        }
        return runs.takeIf { it.size <= Section.count }
    }

    private val byGenre: Map<String, List<Track>> by lazy { songs.filter { it.genre.isNotEmpty() }.groupBy { ArtKey.fold(it.genre) } }

    private fun genres(): List<String> = keyOrder(byGenre.values.map { ts -> held(ts.groupingBy { it.genre }.eachCount()) }, false, { it }) { a, b -> Section.compare(a, b) }

    private fun under(parent: String): List<Track> {
        val prefix = if (parent.isEmpty()) "" else "$parent/"
        return tracks.filter { parent.isEmpty() || it.folder == parent || it.folder.startsWith(prefix) }
    }

    private fun subfolders(parent: String): List<String> {
        val prefix = if (parent.isEmpty()) "" else "$parent/"
        val paths = under(parent).filter { it.folder != parent }.map { prefix + it.folder.removePrefix(prefix).substringBefore('/') }.distinct()
        return keyOrder(paths, false, { it.substringAfterLast('/') }) { a, b -> folderCompare(a.substringAfterLast('/'), b.substringAfterLast('/')) }
    }

    private fun own(parent: String) = tracks.filter { it.folder == parent }.sortedWith { a, b -> folderCompare(a.file, b.file) }

    private fun leaf(path: String): String = subfolders(path).firstOrNull()?.let { leaf(it) } ?: path

    private fun folderOrder(parent: String): List<Track> = subfolders(parent).flatMap { folderOrder(it) } + own(parent)

    fun tracksOf(view: Int, parent: String, byAlbum: Boolean = false): List<Long>? = when (view) {
        Enums.View.artists -> orderBy(byAlbum).flatMap { a -> a.tracks.map { it.id } }
        Enums.View.albums -> albumOrder.flatMap { a -> a.map { it.id } }
        Enums.View.songs -> songs.map { it.id }
        Enums.View.artistAlbums, Enums.View.artistSongs -> artistOf(parent, byAlbum)?.tracks?.map { it.id }
        Enums.View.albumTracks -> albumOf(parent)?.map { it.id }
        Enums.View.folders -> folderOrder(parent).map { it.id }.takeIf { parent.isEmpty() || it.isNotEmpty() }
        Enums.View.favorites -> favorites.toList().reversed()
        Enums.View.playlists -> if (parent.isEmpty()) emptyList() else listTracks(parent)
        Enums.View.genres -> if (parent.isEmpty()) emptyList() else byGenre[ArtKey.fold(parent)]?.map { it.id }
        Enums.View.searchArtists -> search(parent).artists.flatMap { a -> heldBy(a, byAlbum).tracks.map { it.id } }
        Enums.View.searchAlbums -> search(parent).albums.flatMap { a -> a.map { it.id } }
        Enums.View.searchSongs -> search(parent).songs.map { it.id }
        else -> null
    }

    companion object {
        private fun lower(b: Byte): Int = (b.toInt() and 0xFF).let { if (it in 'A'.code..'Z'.code) it + 32 else it }

        private fun bytes(a: String, b: String) = java.util.Arrays.compareUnsigned(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

        fun listFold(s: String) = buildString { for (c in s) append(if (c in 'A'..'Z') c + 32 else c) }

        private val LIST_ORDER = Comparator<Playlist> { a, b -> bytes(listFold(a.name), listFold(b.name)).takeIf { it != 0 } ?: bytes(a.source, b.source) }

        private const val VARIOUS = "various artists"

        private const val UNKNOWN = "unknown artist"

        private fun held(spells: Map<String, Int>): String = spells.entries.minWith { a, b -> (b.value - a.value).takeIf { it != 0 } ?: bytes(a.key, b.key) }.key

        private fun <T> keyOrder(items: List<T>, the: Boolean, name: (T) -> String, tie: (T, T) -> Int = { _, _ -> 0 }): List<T> {
            val keys = items.map { Section.key(name(it), the).sort }
            return items.indices.sortedWith { a, b -> Section.compare(keys[a], keys[b]).takeIf { it != 0 } ?: tie(items[a], items[b]) }.map { items[it] }
        }

        private fun alnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        private fun wordy(c: Char) = alnum(c) || c.code >= 0x80

        private fun punct(c: Char) = c > ' ' && c.code < 0x7f && !alnum(c)

        private fun han(c: Char) = c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' || c in '\uf900'..'\ufaff' || c == '\u3005' || c == '\u3007'

        fun searchFold(s: String): String {
            val v = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase().map { c ->
                when (c) {
                    in '\u30a1'..'\u30f6' -> c - 0x60
                    in '\u00c0'..'\u017f' -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0]
                    else -> c
                }
            }
            val out = StringBuilder()
            var space = false
            for ((i, c) in v.withIndex()) {
                if ((c == '\'' || c == '-') && i > 0 && i + 1 < v.size && wordy(v[i - 1]) && wordy(v[i + 1])) continue
                if (c <= ' ' || punct(c)) {
                    space = out.isNotEmpty()
                    continue
                }
                if (space) out.append(' ')
                space = false
                out.append(c)
            }
            return out.toString()
        }

        private fun terms(query: String): List<String> {
            val q = Normalizer.normalize(query, Normalizer.Form.NFKC)
            val words = arrayListOf(StringBuilder())
            for ((i, c) in q.withIndex()) {
                val joined = i > 0 && i + 1 < q.length && wordy(q[i - 1]) && wordy(q[i + 1])
                if (c <= ' ' || c in "!\"%&()+;<>{}" || ((c == '\'' || c == '-') && !joined)) {
                    if (words.last().isNotEmpty()) words += StringBuilder()
                    continue
                }
                words.last().append(c)
            }
            return words.map { searchFold(it.toString()) }.filter { it.isNotEmpty() }
        }

        private fun found(text: String, w: String): Boolean {
            val anywhere = w[0] in '\u3041'..'\u30ff' || han(w[0])
            var at = text.indexOf(w)
            while (at >= 0) {
                val end = at + w.length
                if (anywhere || ((at == 0 || !alnum(text[at - 1])) && (w.length > 1 || end >= text.length || !alnum(text[end])))) return true
                at = text.indexOf(w, at + 1)
            }
            return false
        }

        fun folderCompare(a: String, b: String): Int {
            val x = a.toByteArray(Charsets.UTF_8)
            val y = b.toByteArray(Charsets.UTF_8)
            for (i in 0 until minOf(x.size, y.size)) {
                val c = lower(x[i]) - lower(y[i])
                if (c != 0) return c
            }
            if (x.size != y.size) return x.size - y.size
            return java.util.Arrays.compareUnsigned(x, y)
        }

        fun hash64(s: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (b in s.toByteArray(Charsets.UTF_8)) {
                h = h xor (b.toLong() and 0xFF)
                h *= 0x100000001b3L
            }
            return h
        }

        fun split(raw: String, albumArtist: String): List<String> {
            val text = raw.trim { it <= ' ' }
            if (text.isEmpty()) return emptyList()
            if (albumArtist.isNotEmpty() && listFold(text) == listFold(albumArtist)) return listOf(text)
            val s = StringBuilder()
            var i = 0
            while (i < text.length) {
                val sep = if (text.startsWith(" / ", i)) 3 else if (text.startsWith(", ", i)) 2 else 0
                if (sep > 0) s.append("; ") else s.append(text[i])
                i += maxOf(sep, 1)
            }
            return s.split("; ").map { it.trim { c -> c <= ' ' } }.filter { it.isNotEmpty() }.distinct()
        }

        fun track(artist: String, album: String, title: String, no: Int, durationMs: Long, albumTag: String = "", mbids: List<String> = emptyList(), genre: String = "", service: String? = null, serviceKey: Long? = null, path: String? = null, isrc: String? = null): Track {
            val albumArtist = albumTag.ifEmpty { artist }
            val folder = path?.substringBeforeLast('/', "") ?: "${albumArtist.trim()}/${album.trim()}"
            val file = path?.substringAfterLast('/') ?: "%02d %s.flac".format(no, title)
            val names = split(artist, albumTag).ifEmpty { if (service == null) listOf(albumTag.takeIf { it.isNotEmpty() && ArtKey.fold(it) != VARIOUS } ?: UNKNOWN) else emptyList() }
            val id = if (service == null) hash64("$folder/$file") else hash64("$service:${java.lang.Long.toUnsignedString(serviceKey ?: 0)}")
            return Track(id, artist, names, album, albumArtist, title, durationMs, folder, file, names.indices.map { mbids.getOrElse(it) { "" }.trim() }, genre.trim(), no, service, serviceKey, albumFixed = albumTag.isNotEmpty(), isrc = isrc)
        }

        const val BOOK_FIRST = 399L

        fun book(): List<Track> = (1..5).map { n ->
            val title = "Chapter $n"
            Track(BOOK_FIRST + n - 1, "Natsume Soseki", listOf("Natsume Soseki"), "Kokoro", "Natsume Soseki", title, 1_800_000, "Natsume Soseki/Kokoro", "%02d %s.m4b".format(n, title), no = n, book = true)
        }

        fun load(f: File): Library {
            val no = HashMap<Pair<String, String>, Int>()
            val paths = HashMap<String, String>()
            val tracks = f.readLines().filter { it.isNotBlank() }.map { line ->
                val p = line.split('\t')
                require(p.size >= 4) { "${f.name}: needs artist, album, title, duration ms: $line" }
                val albumTag = p.getOrElse(4) { "" }.trim { it <= ' ' }
                val n = no.merge(albumTag.ifEmpty { p[0].trim() } to p[1].trim(), 1, Int::plus)!!
                val service = p.getOrNull(7)?.trim()?.ifEmpty { null }
                val key = p.getOrNull(8)?.trim()?.ifEmpty { null }?.toULong()?.toLong()
                require(service == null || key != null) { "${f.name}: a service row needs a service key: $line" }
                val path = p.getOrNull(9)?.trim()?.ifEmpty { null }
                require(path == null || service == null) { "${f.name}: a service row takes no path: $line" }
                track(p[0], p[1], p[2], n, p[3].toLong(), albumTag, p.getOrNull(5)?.split(';').orEmpty(), p.getOrElse(6) { "" }, service, key, path, p.getOrNull(10)?.trim()?.ifEmpty { null }).also { t ->
                    if (service == null) {
                        val at = path ?: "${t.folder}/${t.file}"
                        require(path == null || !path.startsWith('/')) { "${f.name}: the path $path starts with /, a card path is relative to its root: $line" }
                        require(!t.folder.startsWith('/')) { "${f.name}: with no path the folder is <album artist or artist>/<album>, here ${t.folder}, which starts with /: $line" }
                        val first = paths.putIfAbsent(at, line)
                        require(first == null) { "${f.name}: the path $at is also the path of $first: $line" }
                    }
                }
            }
            return Library(tracks.filter { it.service == null }, tracks.filter { it.service != null })
        }

        fun synthetic(): Library {
            val albums = listOf(
                Album("Utada Hikaru", "First Love", "J-Pop", listOf("Automatic", "Movin' on without you", "In My Room", "First Love", "Never Let Go")),
                Album("Utada Hikaru", "BADモード", "J-Pop", listOf("BADモード", "君に夢中", "One Last Kiss", "PINK BLOOD")),
                Album("宇多田ヒカル", "初恋", "J-pop", listOf("Play A Love Song", "あなた", "初恋", "誓い")),
                Album("Ichiko Aoba", "Windswept Adan", "Folk", listOf("Prologue", "Porcelain", "Pilgrimage", "Sagu Palm's Song")),
                Album("きのこ帝国", "フェイクワールドワンダーランド", "Rock", listOf("東京", "クロノスタシス", "ラストデイ")),
                Album("Sigur Rós", "Ágætis byrjun", "Post-Rock", listOf("Svefn-g-englar", "Starálfur", "Flugufrelsarinn", "Ný batterí")),
                Album("Yorushika", "だから僕は音楽を辞めた", "Rock", listOf("八月、某、月明かり", "藍二乗", "爆弾魔")),
                Album("坂本龍一", "async", "Contemporary Classical and Electronic Ambient", listOf("andata", "disintegration", "solari", "ZURE")),
            )
            val out = ArrayList<Track>()
            var n = 0
            for (a in albums) {
                a.titles.forEachIndexed { i, t -> out += track(a.artist, a.album, t, i + 1, 180_000L + 17_000L * ((n++ * 7) % 11), genre = a.genre) }
            }
            out += track("Utada Hikaru, Skrillex", "Hikari", "Face My Fears", 1, 220_000, "Utada Hikaru", genre = "J-Pop")
            out += track("Yorushika / n-buna", "盗作", "春ひさぎ", 1, 240_000, "Yorushika", genre = "Rock")
            out += track("Kendrick Lamar; SZA", "Black Panther", "All The Stars", 1, 232_000, "Various Artists", genre = "Hip-Hop")
            return Library(out)
        }
    }
}
