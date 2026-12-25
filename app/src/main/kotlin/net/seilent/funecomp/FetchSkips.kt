package net.seilent.funecomp

import net.seilent.funecomp.linkapi.Ids
import net.seilent.funecomp.sources.NetEase
import net.seilent.funekit.artist.Api
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.LyricNames
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.artist.Response

class FetchSkips(private val http: Http) : Http by http {
    class Want(val reqs: Set<Long>) {
        val run = HttpRun()
        val sent = HashSet<String>()
        val held = HashMap<String, Int>()
    }

    @Volatile var want: Want? = null

    override fun get(url: String, headers: Map<String, String>, run: HttpRun?): Response =
        if (held(LyricSources.LRCLIB, run, "GET $url\n")) Response(404, ByteArray(0)) else http.get(url, headers, run)

    override fun post(url: String, headers: Map<String, String>, body: ByteArray, run: HttpRun?): Response =
        if (held(LyricSources.NETEASE, run, if (url == NetEase.SEARCH) "POST $url\n${body.decodeToString()}" else null)) Response(200, NO_SONGS.toByteArray()) else http.post(url, headers, body, run)

    private fun held(source: String, run: HttpRun?, request: String?): Boolean {
        val w = want?.takeIf { it.run === run } ?: return false
        if (request == null || Ids.fnv(request) !in w.reqs) {
            w.sent += source
            return false
        }
        w.held[source] = (w.held[source] ?: 0) + 1
        return true
    }

    companion object {
        private const val SEARCH = "https://lrclib.net/api/search"
        private const val NO_SONGS = "{\"code\":200}"

        fun lrclibSearch(title: String, artist: String): Long = Ids.fnv("GET $SEARCH?track_name=${Api.enc(LyricNames.tails(title))}&artist_name=${Api.enc(artist)}\n")
    }
}
