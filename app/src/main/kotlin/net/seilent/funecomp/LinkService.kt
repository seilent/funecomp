package net.seilent.funecomp

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.state.BatteryAlert
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.statusText

class LinkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var posted: String? = null
    private var cover: Bitmap? = null
    private var foreground = false
    private var slot = ID
    private var onMedia = false
    private var last: Notification? = null
    private var address: String? = null
    private var sinkToDap = false
    private val alert = BatteryAlert()
    private val media by lazy { MediaLink(this, Remote, Links.volume, { track, album ->
        Remote.wantArt(track, MediaLink.ART_PX, album)
        track?.let { Remote.mediaArt(it, MediaLink.ART_PX) }
    }, { open() }) { stop() } }

    private var a2dpProxy: BluetoothA2dp? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_OFF -> Remote.bluetooth(false)
                    BluetoothAdapter.STATE_ON -> Remote.bluetooth(true)
                }
                Intent.ACTION_SCREEN_ON -> {
                    Remote.kick("screen")
                    Checks.due()
                    Players.clock()
                }
                Intent.ACTION_TIME_CHANGED -> {
                    Remote.clockChanged("time")
                    Players.clock()
                }
                Intent.ACTION_TIMEZONE_CHANGED -> Remote.clockChanged("zone")
                ACTION_ALARM -> Remote.kick("alarm")
                ACTION_CHECK -> {
                    Checks.due()
                    timer()
                }
                BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED -> Remote.phoneAudio(intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothA2dp.STATE_PLAYING)
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> if (ours(intent)) {
                    sinkToDap = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED
                    refresh()
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> if (ours(intent) && intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR) == BluetoothDevice.BOND_BONDED && !Remote.boards.flight?.address.equals(address, ignoreCase = true)) {
                    Remote.userAction()
                    Remote.kick("bond")
                }
            }
        }
    }

    private fun ours(i: Intent): Boolean {
        val a = address ?: return false
        return IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address.equals(a, ignoreCase = true)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val stack = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_ALARM)
            addAction(ACTION_CHECK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, stack, ContextCompat.RECEIVER_EXPORTED)
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        Remote.onPhase = { main.post { refresh() } }
        Remote.onState = { main.post { refresh() } }
        Remote.onMediaArt { main.post { refresh() } }
        Remote.onDrop = {
            main.post {
                media.closed(Remote.device)
                post()
            }
        }
        Remote.onTail = { at -> main.post { arm(at) } }
        Firmwares.onNotice = { main.post { post() } }
        DriveSeam.media { media.token }
        a2dp()
    }

    private fun a2dp() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val p = proxy as? BluetoothA2dp ?: return
                a2dpProxy = p
                Remote.a2dp = p
            }

            override fun onServiceDisconnected(profile: Int) {
                a2dpProxy = null
                Remote.a2dp = null
            }
        }, BluetoothProfile.A2DP)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stop()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_MEDIA) {
            if (foreground) refresh() else stopSelf(startId)
            return START_NOT_STICKY
        }
        channels(this)
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(HIDDEN_CHANNEL) != null) nm.deleteNotificationChannel(HIDDEN_CHANNEL)
        try {
            front(slot, last ?: notification(text()))
            foreground = true
        } catch (e: RuntimeException) {
            Log.w(Remote.TAG, "startForeground: ${e.message}")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        Main.init(this)
        Checks.due()
        val spec = intent?.getStringExtra(Main.EXTRA_LINK)
        address = spec?.takeIf { it.startsWith(RFCOMM) }?.removePrefix(RFCOMM)
        address?.let { sink(it) }
        if (intent?.getBooleanExtra(EXTRA_UPDATED, false) == true) Log.i(Remote.TAG, "reconnect start")
        if (spec != Remote.linkSpec) media.off()
        if (spec == null || !Remote.start(this, spec)) {
            prefs().edit().remove(Main.WANTED).apply()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        prefs().edit().putBoolean(Main.WANTED, true).apply()
        timer()
        if (getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == false) Remote.bluetooth(false)
        posted = null
        post()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        foreground = false
        media.off()
        Remote.onPhase = null
        Remote.onTail = null
        Remote.onState = null
        Remote.onDrop = null
        Firmwares.onNotice = null
        DriveSeam.media { null }
        Remote.onMediaArt(null)
        unregisterReceiver(receiver)
        Remote.a2dp = null
        a2dpProxy?.let { getSystemService(BluetoothManager::class.java)?.adapter?.closeProfileProxy(BluetoothProfile.A2DP, it) }
        a2dpProxy = null
        getSystemService(AlarmManager::class.java)?.cancel(alarm())
        getSystemService(AlarmManager::class.java)?.cancel(checkAlarm())
        Remote.stop()
        super.onDestroy()
    }

    private fun text(): String {
        val phase = Remote.phase
        val send = Firmwares.clause(phase == Phase.LIVE)
        val base = when {
            phase == Phase.LIVE -> return LinkNotice.text(statusText(LinkView(phase, "", Remote.bye)), Remote.device.playback.state, LinkNotice.battery(this), LinkNotice.level(this), send)
            Remote.bluetoothOff -> "bluetooth off"
            getSystemService(ActivityManager::class.java)?.isBackgroundRestricted == true -> "background use restricted"
            else -> statusText(LinkView(phase, "", Remote.bye, rejoining = Remote.rejoining))
        }
        return if (send == null) base else "$base, $send"
    }

    private fun sink(a: String) {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val on = try {
                    proxy.connectedDevices.any { it.address.equals(a, ignoreCase = true) }
                } catch (_: SecurityException) {
                    false
                }
                adapter.closeProfileProxy(profile, proxy)
                main.post {
                    sinkToDap = on
                    refresh()
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
    }

    private fun stop() {
        Log.i(Remote.TAG, "service stop")
        prefs().edit().remove(Main.WANTED).apply()
        foreground = false
        media.off()
        Remote.stop()
        stopSelf()
    }

    private fun refresh() {
        when (Remote.phase) {
            Phase.LIVE -> {
                media.live(Remote.device, MediaLink.controls(this), sinkToDap)
                battery(Remote.device.playback.state)
            }
            Phase.DOWN, Phase.CONNECTING -> {}
            else -> media.off()
        }
        post()
    }

    private fun post() {
        if (!foreground) return
        val device = Remote.device
        val st = device.playback.state
        val send = Firmwares.clause(Remote.phase == Phase.LIVE) != null
        val shown = media.active && !send
        val t = if (shown) "media ${st.library} ${st.title} ${MediaLink.artist(st)}" else text()
        val image = if (shown) media.image else null
        if (t == posted && image === cover) return
        posted = t
        cover = image
        val m = if (shown) media.notification(MEDIA, open(), device) else null
        val n = m ?: notification(text())
        if (send && onMedia) front(if (slot == ID) ALT_ID else ID, n) else getSystemService(NotificationManager::class.java).notify(slot, n)
        onMedia = m != null
        last = n
    }

    private fun front(id: Int, n: Notification) {
        startForeground(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        slot = id
    }

    private fun battery(st: State) {
        val nm = getSystemService(NotificationManager::class.java)
        when (val e = alert.update(st.battery, st.charging)) {
            is BatteryAlert.Event.Low -> if (nm.areNotificationsEnabled()) {
                nm.notify(
                    ALERT_ID,
                    Notification.Builder(this, DAP)
                        .setSmallIcon(android.R.drawable.stat_sys_warning)
                        .setContentTitle("${Remote.board?.uppercase() ?: "DAP"} battery ${e.pct}%")
                        .setContentIntent(open())
                        .setAutoCancel(true)
                        .build(),
                )
            }
            BatteryAlert.Event.Clear -> nm.cancel(ALERT_ID)
            null -> {}
        }
    }

    private fun prefs() = getSharedPreferences(Main.PREFS, MODE_PRIVATE)

    private fun open() = PendingIntent.getActivity(
        this, 0,
        Intent(this, Main::class.java).setAction(Main.ACTION_OPEN),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun firmware() = PendingIntent.getActivity(
        this, 0,
        Main.firmware(this, unit = Remote.linkSpec),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notification(text: String): Notification {
        val open = if (Firmwares.clause(Remote.phase == Phase.LIVE) == null) open() else firmware()
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, LinkService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("funeCOMP")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "stop", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun alarm() = PendingIntent.getBroadcast(
        this, 0,
        Intent(ACTION_ALARM).setPackage(packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun arm(at: Long) {
        getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm())
    }

    private fun checkAlarm() = PendingIntent.getBroadcast(
        this, 0,
        Intent(ACTION_CHECK).setPackage(packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun timer() {
        getSystemService(AlarmManager::class.java)?.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + Checks.TIMER_MS, checkAlarm())
    }

    companion object {
        const val ACTION_STOP = "net.seilent.funecomp.STOP"
        const val ACTION_MEDIA = "net.seilent.funecomp.MEDIA"
        const val EXTRA_UPDATED = "updated"
        private const val MEDIA = "media"
        private const val DAP = "dap"
        private const val ALERT_ID = 2
        private const val RFCOMM = "rfcomm:"
        private const val ACTION_ALARM = "net.seilent.funecomp.ALARM"
        private const val ACTION_CHECK = "net.seilent.funecomp.CHECK"
        const val CHANNEL = "link"
        private const val HIDDEN_CHANNEL = "link_hidden"
        private const val ID = 1
        private const val ALT_ID = 6

        fun channels(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Connection", NotificationManager.IMPORTANCE_MIN))
            nm.createNotificationChannel(NotificationChannel(MEDIA, "Media controls", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(DAP, "DAP battery", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }
}
