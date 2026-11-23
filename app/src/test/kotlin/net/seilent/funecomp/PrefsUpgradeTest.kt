package net.seilent.funecomp

import android.content.Context
import net.seilent.funecomp.sources.ArtSources
import net.seilent.funecomp.sources.NeMix
import net.seilent.funecomp.sources.YouTubeArt
import net.seilent.funekit.artist.Accounts
import net.seilent.funekit.artist.LyricSources
import net.seilent.funekit.artist.Size
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.artist.Targets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrefsUpgradeTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private val files = listOf(Main.PREFS, Main.ART_PREFS, "media", "firmware", "lyrics", "scrobble", "pick")

    @After
    fun clear() {
        Lyrics.reset()
        Firmwares.reset()
    }

    private val upgraded = Sources(
        theAudioDb = false,
        discogs = false,
        fanartTv = false,
        fanartTvKey = "fixturekey",
        deezer = false,
        order = listOf("deezer", "youtube", "discogs", "fanarttv", "theaudiodb", "commons"),
        commons = true,
        plugins = mapOf(YouTubeArt.SOURCE to false),
    )

    private fun art() = app.getSharedPreferences(Main.ART_PREFS, Context.MODE_PRIVATE)

    private fun load(resource: String) {
        val xml = javaClass.getResourceAsStream(resource)?.use { String(it.readBytes()) } ?: throw FileNotFoundException(resource)
        val e = art().edit().clear()
        Regex("<boolean name=\"([^\"]+)\" value=\"([^\"]+)\" />").findAll(xml).forEach { e.putBoolean(it.groupValues[1], it.groupValues[2].toBoolean()) }
        Regex("<int name=\"([^\"]+)\" value=\"([^\"]+)\" />").findAll(xml).forEach { e.putInt(it.groupValues[1], it.groupValues[2].toInt()) }
        Regex("<string name=\"([^\"]+)\">([^<]*)</string>").findAll(xml).forEach { e.putString(it.groupValues[1], it.groupValues[2]) }
        e.commit()
    }

    private fun anOldFullWriteReadsAsTheNewDefaults() {
        load("/srcdefaults/v1/art.xml")
        assertEquals(ArtSources.DEFAULT, Main.sources(app))
        assertEquals(mapOf("defaults" to 2, "fanarttvKey" to ""), art().all)
        val file = File(app.dataDir, "shared_prefs/${Main.ART_PREFS}.xml").readText()
        assertTrue(file, file.contains("<int name=\"defaults\" value=\"2\" />"))
        for (k in listOf("theaudiodb", "discogs", "\"fanarttv\"", "deezer", "youtube", "order")) assertFalse(k, file.contains(k))
        assertEquals(ArtSources.DEFAULT, Main.sources(app))
    }

    private fun anUpgradedStoreReadsBackAsStored() {
        load("/uirework/shared_prefs/art.xml")
        assertEquals(upgraded, Main.sources(app))
        assertEquals(false, art().getBoolean("deezer", true))
    }

    @Test
    fun commonsReadsOnWhenAbsentAndAStoredOffStays() {
        art().edit().clear().commit()
        assertTrue(Main.sources(app).commons)
        Main.writeSources(app, Main.sources(app), Main.sources(app).copy(commons = false))
        assertFalse(art().getBoolean("commons", true))
        assertFalse(Main.sources(app).commons)
        art().edit().clear().putBoolean("commons", false).putBoolean("deezer", false).commit()
        assertEquals(ArtSources.DEFAULT.copy(deezer = true, commons = false), Main.sources(app))
        art().edit().clear().putInt("defaults", 2).putBoolean("commons", false).commit()
        assertEquals(ArtSources.DEFAULT.copy(commons = false), Main.sources(app))
    }

    @Test
    fun anOldInstallThenAnUpgradedOne() {
        anOldFullWriteReadsAsTheNewDefaults()
        anUpgradedStoreReadsBackAsStored()
    }

    @Test
    fun anUpgradedInstallThenAnOldOne() {
        anUpgradedStoreReadsBackAsStored()
        anOldFullWriteReadsAsTheNewDefaults()
    }

    @Test
    fun aLyricsStoreWithOnlyTheLrclibKeyReadsNeteaseOnInTheDefaultOrder() {
        app.getSharedPreferences("lyrics", Context.MODE_PRIVATE).edit().clear().putBoolean("lrclib", false).commit()
        Lyrics.reset()
        Lyrics.init(app)
        assertEquals(LyricSources(lrclib = false, netease = true, order = LyricSources.ORDER), Lyrics.sources)
        assertTrue(Lyrics.on)
    }

    private fun drain() {
        val l = CountDownLatch(1)
        assertTrue(Lyrics.phone { l.countDown() })
        assertTrue(l.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun theNemixSweepRunsOnceOnAFreshOrOldStoreAndAgainBelowItsVersion() {
        val p = app.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
        p.edit().clear().commit()
        Lyrics.reset()
        Lyrics.init(app)
        drain()
        assertEquals(mapOf("nemix" to NeMix.VERSION), p.all)
        p.edit().clear().putBoolean("lrclib", true).putBoolean("netease", false).putString("order", "netease,lrclib").commit()
        val dir = File(app.filesDir, "lyrics").apply { mkdirs() }
        val mixed = "rule=1\n" + (1..5).joinToString("\n") { "[00:0$it.00]あめが 视る$it" }
        dir.resolve("a.ne.lrc").writeText(mixed)
        Lyrics.reset()
        Lyrics.init(app)
        drain()
        assertEquals(LyricSources(true, false, listOf("netease", "lrclib")), Lyrics.sources)
        assertEquals(NeMix.VERSION, p.getInt("nemix", 0))
        assertTrue(dir.resolve("a.ne.bad").isFile)
        dir.resolve("b.ne.lrc").writeText(mixed)
        Lyrics.reset()
        Lyrics.init(app)
        drain()
        assertTrue(dir.resolve("b.ne.lrc").isFile)
        p.edit().putInt("nemix", NeMix.VERSION - 1).commit()
        Lyrics.reset()
        Lyrics.init(app)
        drain()
        assertFalse(dir.resolve("b.ne.lrc").exists())
        assertTrue(dir.resolve("b.ne.bad").isFile)
        assertEquals(NeMix.VERSION, p.getInt("nemix", 0))
    }

    @Test
    fun aToggleOnAFreshInstallWritesOnlyThatKey() {
        val fresh = Main.sources(app)
        assertEquals(ArtSources.DEFAULT, fresh)
        assertEquals(mapOf("defaults" to 2), art().all)
        Main.writeSources(app, fresh, fresh.copy(discogs = false))
        assertEquals(mapOf("defaults" to 2, "discogs" to false), art().all)
        assertEquals(fresh.copy(discogs = false), Main.sources(app))
        Main.writeSources(app, fresh.copy(discogs = false), fresh.copy(discogs = false).moved("deezer", -1))
        assertEquals(setOf("defaults", "discogs", "order"), art().all.keys)
    }

    @Test
    fun aFreshInstallOrdersYouTubeThirdAndOn() {
        val s = Main.sources(app)
        assertEquals(listOf("theaudiodb", "fanarttv", "youtube", "discogs", "commons", "deezer"), s.order)
        assertTrue(YouTubeArt.on(s))
        assertEquals(listOf("theaudiodb", "youtube", "discogs", "commons", "deezer"), s.ordered)
    }

    @Test
    fun theYouTubeFlagIsWrittenUnderItsKey() {
        val fresh = Main.sources(app)
        Main.writeSources(app, fresh, YouTubeArt.with(fresh, false))
        assertEquals(mapOf("defaults" to 2, "youtube" to false), art().all)
        assertFalse(YouTubeArt.on(Main.sources(app)))
        assertEquals(YouTubeArt.with(fresh, false), Main.sources(app))
        Main.writeSources(app, YouTubeArt.with(fresh, false), fresh)
        assertEquals(mapOf("defaults" to 2, "youtube" to true), art().all)
    }

    @Test
    fun anInstalledArtMapReadsAsTheReleaseRead() {
        art().edit().clear()
            .putInt("defaults", 2)
            .putBoolean("theaudiodb", false)
            .putBoolean("discogs", true)
            .putBoolean("fanarttv", true)
            .putString("fanarttvKey", "fixturekey")
            .putBoolean("deezer", true)
            .putBoolean("youtube", false)
            .putBoolean("commons", true)
            .putString("order", "deezer,commons,theaudiodb")
            .putString("phoneTarget", "1080x2520")
            .putString("deviceTargets", "v1=480x640")
            .putInt("sweep", 2)
            .putBoolean("barescan", true)
            .commit()
        val before = art().all
        val s = Main.sources(app)
        val release = ArtSources.DEFAULT.copy(theAudioDb = false, fanartTvKey = "fixturekey", order = listOf("deezer", "commons", "theaudiodb", "fanarttv", "youtube", "discogs"))
        assertEquals(YouTubeArt.with(release, false), s)
        assertEquals(listOf("deezer", "commons", "fanarttv", "discogs"), s.ordered)
        assertEquals(before, art().all)
        val t = Targets.of(art().getString("phoneTarget", null), art().getString("deviceTargets", null))
        assertEquals(Size(1080, 2520), t.phone)
        assertEquals(listOf(Size(480, 640)), t.devices)
    }

    @Test
    fun everyStoredSettingReadsBackThroughItsReader() {
        val dir = File(app.dataDir, "shared_prefs").apply { mkdirs() }
        for (name in files) {
            val src = javaClass.getResourceAsStream("/uirework/shared_prefs/$name.xml") ?: error("no fixture $name")
            src.use { i -> File(dir, "$name.xml").outputStream().use { i.copyTo(it) } }
        }
        for (name in files) assertEquals("fixture $name", app.getSharedPreferences(name, Context.MODE_PRIVATE).getString("uireworkSentinel", null))
        assertEquals(upgraded, Main.sources(app))
        assertEquals(Accounts(true, "fixtureapikey", "fixturesecret", "fixtureuser", "fixturesession", true, "fixturetoken", "fixturelbuser"), Scrobbles.accounts(app))
        assertFalse(MediaLink.controls(app))
        assertEquals(LinkNotice.BELOW, LinkNotice.battery(app))
        assertEquals(LinkNotice.LEVEL, LinkNotice.level(app))
        Lyrics.reset()
        Lyrics.init(app)
        assertEquals(LyricSources(false, false, listOf("netease", "lrclib")), Lyrics.sources)
        assertFalse(Lyrics.on)
        Firmwares.reset()
        Firmwares.init(app)
        assertTrue(Firmwares.view.checkDaily)
        assertFalse(Firmwares.view.prereleases)
    }

    @Test
    fun theNotificationSettingsReadTheirDefaultsUntilSetInTheLinkStore() {
        val link = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)
        link.edit().clear().putBoolean(Main.RECONNECT, true).putString("linkNotice", "hidden").commit()
        assertEquals(LinkNotice.BELOW, LinkNotice.battery(app))
        assertEquals(LinkNotice.LEVEL, LinkNotice.level(app))
        assertEquals(setOf(Main.RECONNECT, "linkNotice"), link.all.keys)
        LinkNotice.level(app, 30)
        LinkNotice.battery(app, LinkNotice.ALWAYS)
        assertEquals(LinkNotice.ALWAYS, LinkNotice.battery(app))
        assertEquals(30, LinkNotice.level(app))
        assertEquals(mapOf(Main.RECONNECT to true, "linkNotice" to "hidden", LinkNotice.BATTERY to LinkNotice.ALWAYS, LinkNotice.BATTERY_LEVEL to 30), link.all)
        LinkNotice.battery(app, LinkNotice.BELOW)
        assertEquals(LinkNotice.BELOW, LinkNotice.battery(app))
        assertEquals(30, LinkNotice.level(app))
    }

    private fun excludes(id: Int): List<String> {
        val x = app.resources.getXml(id)
        val out = ArrayList<String>()
        var section = ""
        while (x.next() != XmlPullParser.END_DOCUMENT) {
            if (x.eventType != XmlPullParser.START_TAG) continue
            if (x.name == "exclude") out += "$section ${x.getAttributeValue(null, "domain")} ${x.getAttributeValue(null, "path")}" else section = x.name
        }
        return out
    }

    @Test
    fun theLyricsModeReadsOffUntilSetAndStaysInTheBackup() {
        assertFalse(LyricsMode.on(app))
        LyricsMode.on(app, true)
        assertTrue(LyricsMode.on(app))
        assertEquals(mapOf("mode" to true), app.getSharedPreferences(LyricsMode.PREFS, Context.MODE_PRIVATE).all)
        Lyrics.init(app)
        assertEquals(Lyrics.DEFAULT, Lyrics.sources)
        val rules = excludes(R.xml.backup_rules) + excludes(R.xml.data_extraction_rules)
        for (section in listOf("full-backup-content", "cloud-backup", "device-transfer")) assertTrue(section, rules.contains("$section sharedpref art.xml"))
        assertTrue(rules.toString(), rules.none { it.endsWith(" ${LyricsMode.PREFS}.xml") })
    }
}
