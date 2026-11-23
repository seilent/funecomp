package net.seilent.funecomp

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import net.seilent.funecomp.sim.Board
import net.seilent.funecomp.sim.Faults
import net.seilent.funecomp.sim.Options
import net.seilent.funecomp.sim.Sim
import net.seilent.funecomp.ui.NOTICE_KEY
import net.seilent.funecomp.ui.NotificationRows
import net.seilent.funecomp.ui.Phase
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class NotificationMainTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private val built = Built()
    private val sims = ArrayList<Sim>()

    @Before
    fun setUp() {
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
        scrobblesOff(app)
        MediaLink.controls(app, false)
        Remote.artist(app, Http { _, _ -> Response(404, ByteArray(0)) })
        Lyrics.init(app, Http { _, _ -> Response(404, ByteArray(0)) })
    }

    @After
    fun tearDown() {
        built.destroy()
        Remote.stop()
        Lyrics.reset()
        sims.forEach { it.stop() }
        scrobblesReset()
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    private fun main(): ActivityController<Main> {
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create().start().resume().visible()
        idle()
        while (shadowOf(app).nextStartedService != null) Unit
        return a
    }

    private fun link() = app.getSharedPreferences(Main.PREFS, Context.MODE_PRIVATE)

    private fun started() = shadowOf(app).nextStartedService?.action

    @Test
    fun aChangeRepostsARunningLinkAndStartsNothingWithoutOne() {
        val control = main().get().control
        assertEquals(Phase.NONE, Remote.phase)
        control.notifyBattery(LinkNotice.OFF)
        control.notifyLevel(30)
        assertEquals(LinkNotice.OFF, link().getString(LinkNotice.BATTERY, null))
        assertEquals(30, link().getInt(LinkNotice.BATTERY_LEVEL, 0))
        assertNull(started())
        val s = Sim(Options(Board.of("v1"), Faults(emptyList()))).also { sims += it }
        assertTrue("premise: the link starts", Remote.start(app, "tcp:127.0.0.1:${s.listen(0)}"))
        control.notifyBattery(LinkNotice.ALWAYS)
        assertEquals(LinkNotice.ALWAYS, link().getString(LinkNotice.BATTERY, null))
        assertEquals(LinkService.ACTION_MEDIA, started())
        control.notifyLevel(20)
        assertEquals(20, link().getInt(LinkNotice.BATTERY_LEVEL, 0))
        assertEquals(LinkService.ACTION_MEDIA, started())
        assertNull(started())
    }

    @Test
    fun theLevelStaysAcrossAlwaysAndARestart() {
        val control = main().get().control
        control.notifyLevel(30)
        control.notifyBattery(LinkNotice.ALWAYS)
        control.notifyBattery(LinkNotice.BELOW)
        assertEquals(30, control.notifyLevel())
        assertEquals(30, LinkNotice.level(app))
        built.destroy()
        val again = main().get().control
        assertEquals(LinkNotice.BELOW, again.notifyBattery())
        assertEquals(30, again.notifyLevel())
    }

    @Test
    fun theLinkNoticeRowOpensTheLinkChannelSettingsAndChangesNoSetting() {
        val m = main().get()
        val nm = m.getSystemService(NotificationManager::class.java)
        assertNull("premise: no link service made the channel", nm.getNotificationChannel("link"))
        val before = link().all
        shadowOf(app).clearNextStartedActivities()
        NotificationRows(m.control).action(NOTICE_KEY)
        assertNotNull(nm.getNotificationChannel("link"))
        val sent = checkNotNull(shadowOf(app).nextStartedActivity) { "the row started no activity" }
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, sent.action)
        assertEquals(app.packageName, sent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals("link", sent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(started())
        assertEquals(before, link().all)
    }
}
