package net.seilent.funecomp

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitOffsetStopTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val built = Built()

    @Before
    fun setUp() {
        scrobblesOff(app)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        MediaLink.controls(app, false)
        app.getSharedPreferences(Main.DEVICE_PREFS, Context.MODE_PRIVATE).edit().putBoolean("batteryAsked", true).commit()
    }

    @After
    fun tearDown() {
        built.destroy()
        Remote.stop()
        scrobblesReset()
    }

    @Test
    fun theStopEndsTheKitOffsetEditThroughTheFrameHook() {
        val a = built.main(Robolectric.buildActivity(Main::class.java, Intent(app, Main::class.java).setAction(Intent.ACTION_MAIN))).create().start().resume().visible()
        a.pause()
        var ends = 0
        a.get().shell.offsetEnd = { ends++ }
        a.stop()
        assertEquals("the stop ends the kit offset edit through the hook MusicFrame publishes", 1, ends)
    }
}
