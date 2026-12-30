package net.seilent.funecomp.push

import net.seilent.funecomp.proto.FwStatement
import net.seilent.funekit.artist.Clock
import net.seilent.funekit.artist.Fetch
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.HttpRun
import net.seilent.funekit.artist.HttpTooBig
import net.seilent.funekit.artist.J
import net.seilent.funekit.artist.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

class Asset(
    val name: String,
    val size: Long,
    val url: String,
    val digest: String?,
    val sha256Url: String?,
    val sigUrl: String? = null,
    val sigSize: Long? = null,
    val sigDigest: String? = null,
    val listed: Boolean = false,
)

class Sums(val md5: String, val sha256: String)

class Release(val tag: String, val prerelease: Boolean, val publishedAt: String, val asset: Asset)

class FirmwareRefused(message: String, val step: String? = null) : IOException(message)

class FirmwareOffline(cause: IOException) : IOException(cause)

object Releases {
    private val VERSION = Regex("^v?([0-9]+)\\.([0-9]+)\\.([0-9]+)(?:\\.([1-9][0-9]{0,2}))?(?:-([0-9]+)-g[0-9a-f]+)?$")
    private val HEX64 = Regex("\\b[0-9a-fA-F]{64}\\b")
    private val APP_VERSION = Regex("^v?[0-9]+\\.[0-9]+\\.[0-9]+")

    fun assetName(board: String?): String? = when (board) {
        "v1" -> "v1.upt"
        "ap80" -> "ap80.upt"
        "r1" -> "r1.upt"
        "a105" -> "a105.upt"
        "m500" -> "m500.upt"
        "a30" -> "a30.upg"
        "a40" -> "a40.upg"
        "a50" -> "a50.upg"
        else -> null
    }

    fun boardOf(name: String): String? = listOf("v1", "ap80", "r1", "a105", "m500", "a30", "a40", "a50").firstOrNull { assetName(it) == name }

    private fun digest(a: J) = a["digest"].str?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()

    private fun https(a: J?) = a?.get("browser_download_url")?.str?.takeIf { it.startsWith("https://") }

    private fun release(r: J, name: (String) -> String, prereleases: Boolean, signed: Boolean): Release? {
        if (r["draft"].bool == true) return null
        val pre = r["prerelease"].bool == true
        if (pre && !prereleases) return null
        val tag = r["tag_name"].str ?: return null
        val at = r["published_at"].str ?: return null
        val n = name(tag)
        val assets = r["assets"].list
        val a = assets.firstOrNull { it["name"].str == n } ?: return null
        val url = https(a) ?: return null
        val size = a["size"].long ?: return null
        val sha = https(assets.firstOrNull { it["name"].str == "$n.sha256" })
        val s = assets.firstOrNull { it["name"].str == "$n.sig" }
        val sigUrl = https(s)
        if (signed && sigUrl == null) return null
        return Release(tag, pre, at, Asset(n, size, url, digest(a), sha, sigUrl, s?.get("size")?.long, s?.let { digest(it) }))
    }

    fun pick(json: J, board: String?, prereleases: Boolean, signed: Boolean = false): Release? {
        val name = assetName(board) ?: return null
        return json.list.mapNotNull { release(it, { name }, prereleases, signed) }.maxByOrNull { it.publishedAt }
    }

    fun appAsset(tag: String) = "funecomp-$tag.apk"

    fun app(json: J): Release? = json.list.mapNotNull { r -> release(r, { appAsset(it) }, prereleases = true, signed = false)?.takeIf { version(it.tag) != null } }
        .reduceOrNull { a, b -> if (newer(b.tag, a.tag) == true) b else a }

    fun version(v: String?): List<Int>? {
        val m = VERSION.find(v?.trim() ?: return null) ?: return null
        return (1..5).map { m.groupValues[it].ifEmpty { "0" }.toInt() }
    }

    fun appVersion(name: String?): String? = APP_VERSION.find(name?.trim() ?: return null)?.value

    fun order(tag: String, device: String?): Int? {
        val t = version(tag) ?: return null
        val d = version(device) ?: return null
        for (i in t.indices) if (t[i] != d[i]) return t[i].compareTo(d[i])
        return 0
    }

    fun newer(tag: String, device: String?): Boolean? = order(tag, device)?.let { it > 0 }

    fun sha256Line(text: String): String? = HEX64.find(text)?.value?.lowercase()
}

class Firmware(
    private val dir: File,
    private val http: Http,
    version: String,
    private val url: String = URL,
) {
    sealed interface Check {
        data class Found(val release: Release, val order: Int?) : Check {
            val newer get() = order?.let { it > 0 }
        }
        data object NoAsset : Check
        data object OnlyPre : Check
        data object NoPublic : Check
        data class RateLimited(val until: Long) : Check
        data object Unsigned : Check
    }

    private val ua = "funecomp/$version (https://github.com/seilent/funecomp)"
    private val site = "funecomp/$version"
    private val pair = Any()

    private fun headers(a: Asset) = mapOf("User-Agent" to if (a.listed) site else ua)

    private fun fetch(a: Asset) = Fetch(redirects = !a.listed)

    private inline fun releases(refused: (Check) -> Nothing): J {
        val body = File(dir, RELEASES)
        val etag = File(dir, ETAG)
        val headers = HashMap(mapOf("User-Agent" to ua, "Accept" to "application/vnd.github+json"))
        if (body.isFile && etag.isFile) headers["If-None-Match"] = etag.readText().trim()
        val r = try {
            http.get(url, headers, null)
        } catch (e: HttpTooBig) {
            throw FirmwareRefused(CHECK_FAILED, "list size")
        } catch (e: IOException) {
            throw FirmwareOffline(e)
        }
        if (r.body.size > MAX_LIST) throw FirmwareRefused(CHECK_FAILED, "list size")
        val text = when {
            r.code == 200 -> r.text.also {
                save(body, r.body)
                r.headers["etag"]?.let { e -> save(etag, e.toByteArray()) } ?: etag.delete()
            }
            r.code == 304 && body.isFile -> body.readText()
            r.code == 404 -> refused(Check.NoPublic)
            r.code == 403 || r.code == 429 -> refused(Check.RateLimited(reset(r.headers)))
            r.code in 500..599 -> throw FirmwareRefused(LATER, "http ${r.code}")
            else -> throw IOException("http ${r.code}: $url")
        }
        return try {
            J.parse(text)
        } catch (e: IllegalArgumentException) {
            throw FirmwareRefused(CHECK_FAILED, "json ${e.message}")
        }
    }

    private fun reset(h: Map<String, String>): Long {
        val now = System.currentTimeMillis()
        val wait = h["retry-after"]?.trim()?.toLongOrNull() ?: h["x-ratelimit-reset"]?.trim()?.toLongOrNull()?.let { at ->
            val server = h["date"]?.let { d -> runCatching { ZonedDateTime.parse(d, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() }.getOrNull() }
            at - (server ?: (now / 1000))
        } ?: return now + HOUR_MS
        return now + wait.coerceIn(0, HOUR_MS / 1000) * 1000
    }

    @Synchronized
    fun check(board: String?, device: String?, prereleases: Boolean, signed: Boolean = false): Check {
        val json = releases { return it }
        val rel = Releases.pick(json, board, prereleases, signed) ?: return when {
            !prereleases && Releases.pick(json, board, true, signed) != null -> Check.OnlyPre
            signed && Releases.pick(json, board, true) != null -> Check.Unsigned
            !prereleases && Releases.pick(json, board, true) != null -> Check.OnlyPre
            else -> Check.NoAsset
        }
        return Check.Found(rel, Releases.order(rel.tag, device))
    }

    @Synchronized
    fun app(installed: String?): Check {
        val json = releases { return it }
        val rel = Releases.app(json) ?: return Check.NoAsset
        return Check.Found(rel, Releases.order(rel.tag, Releases.appVersion(installed)))
    }

    private fun fetchList(u: String, max: Int, step: String, run: HttpRun?): ByteArray {
        val r = try {
            http.get(u, mapOf("User-Agent" to site), Fetch(max, redirects = false), run)
        } catch (e: HttpTooBig) {
            throw FirmwareRefused(CHECK_FAILED, step)
        } catch (e: IOException) {
            throw FirmwareOffline(e)
        }
        return when (r.code) {
            200 -> r.body
            404 -> throw FirmwareRefused(CHECK_FAILED, "http 404")
            429, in 500..599 -> throw FirmwareRefused(LATER, "http ${r.code}")
            else -> throw IOException("http ${r.code}: $u")
        }
    }

    @Synchronized
    fun <T> list(parse: (ByteArray) -> T, run: HttpRun?, verify: (ByteArray, ByteArray) -> FirmwareRefused?): T {
        val body = fetchList(url, MAX_INDEX, "list size", run)
        val sig = fetchList(url + SIG, MAX_INDEX, "feed sig", run)
        verify(body, sig)?.let { throw it }
        val listed = parse(body)
        synchronized(pair) {
            save(File(dir, INDEX + SIG), sig)
            save(File(dir, INDEX), body)
        }
        return listed
    }

    fun <T> stored(parse: (ByteArray) -> T, verify: (ByteArray, ByteArray) -> FirmwareRefused?): T? {
        synchronized(pair) {
            val f = File(dir, INDEX)
            val s = File(dir, INDEX + SIG)
            if (!f.isFile || !s.isFile) {
                f.delete()
                s.delete()
                return null
            }
            return try {
                val body = f.readBytes()
                verify(body, s.readBytes())?.let { throw it }
                parse(body)
            } catch (e: FirmwareRefused) {
                f.delete()
                s.delete()
                throw e
            }
        }
    }

    fun sweep(listed: Set<String>, keep: (File) -> Boolean) {
        dir.listFiles()?.forEach { if (it.isDirectory && it.name !in listed && !keep(it)) it.deleteRecursively() }
    }

    fun file(rel: Release) = File(dir, "${rel.tag}/${rel.asset.name}")

    fun sigFile(rel: Release) = File(file(rel).path + SIG)

    private fun sumsFile(rel: Release) = File(file(rel).path + SUMS)

    fun complete(rel: Release) = file(rel).let { it.isFile && it.length() == rel.asset.size }

    fun sums(rel: Release): Sums? {
        val f = sumsFile(rel)
        if (!f.isFile || !complete(rel)) return null
        val p = f.readText().trim().split(' ')
        return if (p.size == 2) Sums(p[0], p[1]) else null
    }

    fun signature(rel: Release): ByteArray? {
        val f = sigFile(rel)
        if (!f.isFile) return null
        val b = f.readBytes()
        if (FwStatement.parse(b) == null) return null
        if (rel.asset.sigDigest != null && sha256(b) != rel.asset.sigDigest) return null
        return b
    }

    fun downloaded(rel: Release): Long = File(file(rel).path + PART).length()

    fun sha256(a: Asset, run: HttpRun?): String {
        val listed = a.sha256Url?.let { u ->
            val r = patient(run) { http.get(u, mapOf("User-Agent" to ua), run) }
            if (r.code != 200) throw IOException("http ${r.code}: $u")
            Releases.sha256Line(r.text) ?: throw FirmwareRefused(DAMAGED)
        }
        if (listed != null && a.digest != null && listed != a.digest) throw FirmwareRefused(DAMAGED)
        return listed ?: a.digest ?: throw FirmwareRefused("not verified")
    }

    private fun patient(run: HttpRun?, call: () -> Response): Response {
        repeat(TRIES - 1) { attempt ->
            val r = call()
            if (r.code != 503 && r.code != 429) return r
            val after = r.headers["retry-after"]?.trim()?.toLongOrNull()?.coerceAtLeast(0)
            if (after != null && after > MAX_RETRY_AFTER_S) return r
            val clock = Clock.SYSTEM
            clock.condition().await(run, clock.now() + (after?.times(1000) ?: (BACKOFF_MS shl attempt))) { false }
        }
        return call()
    }

    fun download(rel: Release, accept: ((File) -> FirmwareRefused?)? = null, run: HttpRun?, progress: (Long, Long) -> Unit = { _, _ -> }): File {
        val a = rel.asset
        val f = file(rel)
        val size = a.size
        val want = if (a.listed) {
            val d = a.digest ?: throw FirmwareRefused(CHECK_FAILED, "entry")
            if (sums(rel)?.sha256 == d) return f
            f.delete()
            sumsFile(rel).delete()
            d
        } else {
            if (f.isFile && f.length() == size) {
                if (sums(rel) == null) writeSums(rel, sums(f))
                return f
            }
            sha256(a, run)
        }
        f.parentFile.mkdirs()
        val part = File(f.path + PART)
        if (part.length() > size) part.delete()
        val from = part.length()
        var over = false
        if (from < size) {
            val headers = HashMap(headers(a))
            if (from > 0) headers["Range"] = "bytes=$from-"
            var out: FileOutputStream? = null
            var have = from
            try {
                val r = patient(run) {
                    http.download(a.url, headers, fetch(a), run) { code, buf, n ->
                        val o = out ?: FileOutputStream(part, code == 206).also {
                            out = it
                            if (code != 206) have = 0
                        }
                        over = n > size - have
                        if (!over) {
                            o.write(buf, 0, n)
                            have += n
                            progress(have, size)
                        }
                        !over
                    }
                }
                if (r.code == 416) part.delete()
                if (a.listed && (r.code == 404 || r.code == 410)) throw FirmwareRefused(CHECK_FAILED, "http ${r.code}")
                if (r.code != 200 && r.code != 206) throw IOException("http ${r.code}: ${a.url}")
            } finally {
                out?.close()
            }
        }
        if (over) {
            part.delete()
            throw IOException("download over size $size: ${a.url}")
        }
        val n = part.length()
        if (n != size) throw IOException("short download $n of $size")
        val got = sums(part)
        if (got.sha256 != want) {
            part.delete()
            throw FirmwareRefused(DAMAGED, "whole sha")
        }
        accept?.invoke(part)?.let {
            part.delete()
            throw it
        }
        if (!part.renameTo(f)) throw IOException("rename ${f.name}")
        writeSums(rel, got)
        return f
    }

    fun downloadSigned(rel: Release, run: HttpRun?, progress: (Long, Long) -> Unit = { _, _ -> }): File {
        val f = download(rel, run = run, progress = progress)
        val a = rel.asset
        if (a.sigUrl != null) {
            val have = sigFile(rel).takeIf { it.isFile }?.readBytes()
            if (have == null || (a.sigDigest != null && sha256(have) != a.sigDigest)) {
                val sha = sums(rel)?.sha256 ?: throw IOException("no sums ${f.name}")
                fetchSig(rel, run) { b ->
                    val st = FwStatement.parse(b)
                    if (st == null || st.board != Releases.boardOf(a.name) || st.size != a.size || a.size > 0xFFFFFFFFL || st.sha256 != sha) FirmwareRefused(DAMAGED, SIG_STEP) else null
                }
            }
        }
        return f
    }

    private fun badSig(rel: Release, step: String): Nothing = refuseSig(rel, FirmwareRefused(DAMAGED, if (rel.asset.listed) step else SIG_STEP))

    private fun badEntry(rel: Release, step: String): Nothing = refuseSig(rel, FirmwareRefused(CHECK_FAILED, step))

    private fun refuseSig(rel: Release, e: FirmwareRefused): Nothing {
        sigFile(rel).delete()
        throw e
    }

    fun fetchSig(rel: Release, run: HttpRun?, check: (ByteArray) -> FirmwareRefused?) {
        val a = rel.asset
        val url = a.sigUrl ?: if (a.listed) badEntry(rel, "sig size") else return
        if (a.listed && (a.sigSize == null || a.sigDigest == null)) badEntry(rel, "sig size")
        if ((a.sigSize ?: 0) > FwStatement.MAX) if (a.listed) badEntry(rel, "sig size") else badSig(rel, "sig size")
        val got = ByteArrayOutputStream()
        val r = patient(run) {
            http.download(url, headers(a), fetch(a), run) { _, buf, n ->
                got.write(buf, 0, minOf(n, FwStatement.MAX + 1 - got.size()))
                got.size() <= FwStatement.MAX
            }
        }
        if (a.listed && (r.code == 404 || r.code == 410)) badEntry(rel, "http ${r.code}")
        if (r.code != 200) throw IOException("http ${r.code}: $url")
        val b = got.toByteArray()
        if (b.size > FwStatement.MAX || (a.listed && b.size.toLong() != a.sigSize)) badSig(rel, "sig size")
        if (a.sigDigest != null && sha256(b) != a.sigDigest) badSig(rel, "sig sha")
        check(b)?.let { refuseSig(rel, it) }
        val f = sigFile(rel)
        f.parentFile.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(b)
        if (!tmp.renameTo(f)) throw IOException("rename ${f.name}")
    }

    private fun writeSums(rel: Release, s: Sums) {
        val f = sumsFile(rel)
        val tmp = File(f.path + ".tmp")
        tmp.writeText("${s.md5} ${s.sha256}\n")
        if (!tmp.renameTo(f)) throw IOException("rename ${f.name}")
    }

    fun clear(rel: Release) {
        val f = file(rel)
        for (s in listOf("", PART, SIG, SUMS, "$SIG.tmp", "$SUMS.tmp")) File(f.path + s).delete()
        f.parentFile?.delete()
    }

    private fun save(f: File, b: ByteArray) {
        dir.mkdirs()
        syncedWrite(f, b, dir)
    }

    companion object {
        const val URL = "https://api.github.com/repos/seilent/funeos/releases?per_page=10"
        const val APP_URL = "https://api.github.com/repos/seilent/funecomp/releases?per_page=10"
        const val RELEASES = "releases.json"
        const val ETAG = "releases.etag"
        const val INDEX = "index.json"
        const val PART = ".part"
        const val SIG = ".sig"
        const val SUMS = ".sums"
        const val MAX_LIST = 2 shl 20
        const val MAX_INDEX = 64 shl 10
        const val DAMAGED = "file damaged"
        const val SIG_STEP = "sig"
        const val HOUR_MS = 60L * 60 * 1000
        private const val TRIES = 4
        private const val BACKOFF_MS = 2000L
        private const val MAX_RETRY_AFTER_S = 60L
        const val LATER = "busy"
        const val OFFLINE = "no network"
        const val CHECK_FAILED = "check failed"

        fun failure(e: Throwable) = when (e) {
            is FirmwareOffline -> OFFLINE
            is FirmwareRefused -> e.message ?: CHECK_FAILED
            else -> CHECK_FAILED
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

        fun sha256(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))

        fun sums(f: File): Sums = f.inputStream().use { sums(it) }

        fun sums(input: InputStream): Sums {
            val md5 = MessageDigest.getInstance("MD5")
            val sha = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md5.update(buf, 0, n)
                sha.update(buf, 0, n)
            }
            return Sums(hex(md5.digest()), hex(sha.digest()))
        }
    }
}
