package net.seilent.funecomp

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.IntentSender
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import net.seilent.funecomp.art.GalleryRead
import net.seilent.funecomp.proto.gen.Proto
import net.seilent.funecomp.sources.ArtSources
import net.seilent.funecomp.sources.YouTubeArt
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Battery
import net.seilent.funecomp.ui.REMEDY
import net.seilent.funecomp.ui.Bonded
import net.seilent.funecomp.ui.Control
import net.seilent.funecomp.ui.Detected
import net.seilent.funecomp.ui.Flight
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.PickFor
import net.seilent.funecomp.ui.PickedFile
import net.seilent.funecomp.ui.Previewed
import net.seilent.funecomp.ui.Shell
import net.seilent.funecomp.ui.debugPages
import net.seilent.funekit.Platform
import net.seilent.funekit.artist.Accounts
import net.seilent.funekit.artist.AppPair
import net.seilent.funekit.artist.AutoEqIndex
import net.seilent.funekit.artist.AutoEqList
import net.seilent.funekit.artist.Sources
import net.seilent.funekit.artist.Wikimedia
import net.seilent.funekit.kit.Ink
import net.seilent.funekit.kit.hostGround
import net.seilent.funekit.kit.stack.InputGate
import net.seilent.funekit.screens.host.IdleClock
import net.seilent.funekit.screens.music.MusicPage
import java.util.UUID
import java.util.regex.Pattern

class Main : ComponentActivity() {
    private var launch = false
    private var asked = 0
    private var battery by mutableStateOf<Battery?>(null)
    private var batteryAsked by mutableStateOf(false)
    private var reconnect by mutableStateOf(false)
    private var reconnectAsk by mutableStateOf(false)
    private var granted by mutableStateOf(true)
    private var mediaControls by mutableStateOf(true)
    private var notifyBattery by mutableStateOf(LinkNotice.BELOW)
    private var notifyLevel by mutableStateOf(LinkNotice.LEVEL)
    private var lyricsMode by mutableStateOf(false)
    private var npWhenIdle by mutableStateOf(false)
    private var spec by mutableStateOf<String?>(null)
    private var sources by mutableStateOf(ArtSources.DEFAULT)
    private var bar by mutableIntStateOf(0)
    private val gate = InputGate()
    private val idle = IdleClock(SystemClock.uptimeMillis())
    private val screens = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_DREAMING_STARTED) {
                shell.saverLand?.invoke()
                return
            }
            idle.screen(intent.action == Intent.ACTION_SCREEN_ON, SystemClock.uptimeMillis())
            if (intent.action == Intent.ACTION_SCREEN_OFF) screenOffPass()
        }
    }
    internal var shell by mutableStateOf(Shell(Nav(listOf(Page.Connection), gate), gated = true, front = false, idle = idle))
        private set
    private var name by mutableStateOf<String?>(null)
    private var firmwareTap by mutableStateOf<FirmwareTap?>(null)
    private val companionUuid = UUID.fromString(Proto.uuid)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = linkAllowed()
        name = deviceName(spec)
        if (granted && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startLink()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) scan.start()
    }

    private var scanAsk = false
    private val scanPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) scan.start()
    }
    private val associate: ActivityResultLauncher<IntentSenderRequest> = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { associated(it) }
    internal val scan: BoardScan by lazy {
        Remote.apps.onToast = { id, line -> runOnUiThread { shell.toast.show(id, line) } }
        BoardScan(this, Remote.boards, { spec?.removePrefix("rfcomm:") }, { Remote.bulkSending() || "art" in Remote.wakeHeld || Remote.phoneA2dp() }, { name, line -> shell.toast.show(name, line) }, { control.choose(it) })
    }

    private var picked: ((String, String?) -> Unit)? = null
    private val eqPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = picked ?: return@registerForActivityResult
        picked = null
        if (uri != null) AutoEqs.read(uri, done)
    }

    private val appPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && Remote.device.installer != false) Remote.apps.read(this, uri, displayName(uri))
    }

    private fun displayName(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: SecurityException) {
        null
    } ?: uri.lastPathSegment.orEmpty()

    private var firmwarePicked: ((PickedFile) -> Unit)? = null
    private val firmwarePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val done = firmwarePicked ?: return@registerForActivityResult
        firmwarePicked = null
        if (uris.isNotEmpty()) Firmwares.read(uris, done)
    }

    private var galleryPicked: ((Previewed) -> Unit)? = null
    private val galleryPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val done = galleryPicked ?: return@registerForActivityResult
        galleryPicked = null
        if (uri == null) done(Previewed.Closed) else Remote.galleryPicked({ GalleryRead.read(contentResolver, uri) }, done)
    }

    internal val control = object : Control by Remote {
        override fun bonded(): List<Bonded> {
            if (!linkAllowed()) return emptyList()
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
            return try {
                adapter.bondedDevices.map { d -> Bonded(d.name ?: d.address, d.address, d.uuids?.any { it.uuid == companionUuid } == true) }.sortedBy { it.name }
            } catch (_: SecurityException) {
                emptyList()
            }
        }

        override fun choose(address: String) {
            store("rfcomm:$address")
            Remote.userAction()
            startLink()
            Remote.boards.bump()
        }

        override fun retry() {
            Remote.userAction()
            startLink()
        }

        override fun openBluetoothSettings() {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }

        override fun pairBoard(address: String) = scan.pair(address, Remote.boards.detected().firstOrNull { it.address == address }?.name ?: address)

        override fun cancelBoard(address: String) = Remote.boards.cancel(address)

        override fun laterBoard(address: String) = Remote.boards.later(address, SystemClock.elapsedRealtime())

        override fun connectionShown() = scan.connectionOpened()

        override val boardRev: Int get() = Remote.boards.rev

        override val flight: Flight? get() = Remote.boards.flight

        override val picking: Boolean get() = Remote.boards.picking

        override fun detectedBoards(): List<Detected> = Remote.boards.detected()

        override fun pairDevice() {
            val cdm = getSystemService(CompanionDeviceManager::class.java) ?: return pickerFailed()
            val filter = BluetoothDeviceFilter.Builder().setNamePattern(Pattern.compile(BOARD_NAME)).build()
            val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
            Remote.boards.picking = true
            scan.cancel()
            try {
                cdm.associate(request, object : CompanionDeviceManager.Callback() {
                    private var shown = false
                    private var ended = false

                    @Suppress("OVERRIDE_DEPRECATION")
                    override fun onDeviceFound(sender: IntentSender) {
                        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            ended = true
                            Remote.boards.picking = false
                            return
                        }
                        try {
                            associate.launch(IntentSenderRequest.Builder(sender).build())
                            shown = true
                        } catch (_: IllegalStateException) {
                            ended = true
                            Remote.boards.picking = false
                        }
                    }

                    override fun onFailure(error: CharSequence?) = failed(null)

                    override fun onFailure(errorCode: Int, error: CharSequence?) = failed(errorCode)

                    private fun failed(code: Int?) {
                        if (ended) return
                        ended = true
                        when {
                            code == CompanionDeviceManager.RESULT_DISCOVERY_TIMEOUT -> {
                                Remote.boards.picking = false
                                shell.toast.show(PAIR_A_DEVICE, REMEDY)
                            }
                            shown || code == CompanionDeviceManager.RESULT_USER_REJECTED || code == CompanionDeviceManager.RESULT_CANCELED -> Remote.boards.picking = false
                            else -> pickerFailed()
                        }
                    }
                }, null)
            } catch (_: RuntimeException) {
                pickerFailed()
            }
        }

        override fun disconnect() {
            startService(Intent(this@Main, LinkService::class.java).setAction(LinkService.ACTION_STOP))
        }

        override fun allowBackground() {
            backgroundLater()
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            val request = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            try {
                startActivity(if (battery == Battery.OPTIMIZED) request else details)
            } catch (_: ActivityNotFoundException) {
                startActivity(details)
            }
        }

        override fun backgroundLater() {
            getSharedPreferences(DEVICE_PREFS, MODE_PRIVATE).edit().putBoolean(BATTERY_ASKED, true).apply()
            batteryAsked = true
        }

        override fun scrobble(accounts: Accounts) = Scrobbles.set(accounts)

        override fun lastFmSignIn() = Scrobbles.lastFmStart()

        override fun signOut(service: String) = Scrobbles.signOut(service)

        override fun openListenBrainzToken() = Scrobbles.listenBrainzOpen()

        override fun listenBrainzToken(token: String) = Scrobbles.listenBrainzToken(token)

        override fun eqFile(done: (String, String?) -> Unit) {
            picked = done
            try {
                eqPicker.launch(arrayOf("text/*"))
            } catch (_: ActivityNotFoundException) {
                picked = null
            }
        }

        override fun pickGallery(done: (Previewed) -> Unit): () -> Unit {
            galleryPicked = done
            try {
                galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: ActivityNotFoundException) {
                galleryPicked = null
                done(Previewed.Closed)
            }
            return {
                galleryPicked = null
                Remote.cancelPick()
            }
        }

        override fun autoEqList(done: (AutoEqList?) -> Unit) = AutoEqs.list(done)

        override fun autoEqProfile(entry: AutoEqIndex.Entry, done: (String?) -> Unit) = AutoEqs.profile(entry, done)

        override fun mediaControls(on: Boolean) {
            MediaLink.controls(this@Main, on)
            mediaControls = on
            repost()
        }

        override fun notifyBattery() = notifyBattery

        override fun notifyBattery(value: String) {
            LinkNotice.battery(this@Main, value)
            notifyBattery = value
            repost()
        }

        override fun notifyLevel() = notifyLevel

        override fun notifyLevel(value: Int) {
            LinkNotice.level(this@Main, value)
            notifyLevel = value
            repost()
        }

        override fun openLinkNotice() {
            LinkService.channels(this@Main)
            try {
                startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, LinkService.CHANNEL))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun lyricsMode() = lyricsMode

        override fun lyricsMode(on: Boolean) {
            LyricsMode.on(this@Main, on)
            lyricsMode = on
        }

        override fun lyricSource(id: String, on: Boolean) = Lyrics.set(id, on)

        override fun lyricMove(id: String, by: Int) = Lyrics.move(id, by)

        override fun reconnect(on: Boolean) {
            prefs().edit().putBoolean(RECONNECT, on).remove(RECONNECT_ASK).apply()
            reconnect = on
            reconnectAsk = false
        }

        override fun npWhenIdle() = npWhenIdle

        override fun npWhenIdle(on: Boolean) {
            prefs().edit().putBoolean(NOW_PLAYING_WHEN_IDLE, on).apply()
            npWhenIdle = on
        }

        override fun firmwareCheck() {
            Firmwares.check()
            Players.check()
        }

        override fun firmwareOpened() = Firmwares.opened()

        override fun firmwareDownload() = Firmwares.download()

        override fun firmwareCancel() = Firmwares.cancel()

        override fun firmwareDelete() = Firmwares.delete()

        override fun appFile() {
            try {
                appPicker.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun appSend() = Remote.apps.send()

        override fun appStop() = Remote.apps.stop()

        override fun updateCheck() = Updates.check()

        override fun updateInstall() {
            if (packageManager.canRequestPackageInstalls()) return Updates.install()
            Updates.allow()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun updateCancel() = Updates.cancel()

        override fun firmwareFile(done: (PickedFile) -> Unit) {
            firmwarePicked = done
            try {
                firmwarePicker.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                firmwarePicked = null
            }
        }

        override fun firmwareSettings(checkDaily: Boolean, prereleases: Boolean) = Firmwares.settings(checkDaily, prereleases)

        override fun firmwareSend(picked: Boolean) = Firmwares.send(picked)

        override fun firmwareStopSend() = Firmwares.stopSend()

        override fun firmwarePage(url: String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: ActivityNotFoundException) {
            }
        }

        override fun playerSend(version: String) = Players.send(version)

        override fun playerDelete() = Players.delete()

        override fun playerCancel() = Players.cancel()

        override fun autoUpdateDue() = AutoUpdate.due(this@Main, Remote.device)

        override fun autoUpdateOpened(unit: String) = AutoUpdate.opened(this@Main, unit)

        override fun autoUpdateAsking(on: Boolean) = AutoUpdate.asking(on)

        override fun svcOpen(service: String, seq: Long) {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            val l = Remote.device.logins.open[service]?.takeIf { it.seq == seq && it.ok } ?: return
            if (!browse(l.uri ?: return)) Log.i(Remote.TAG, "svc login no browser")
        }

        override fun svcContinue() {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
            val t = Svc.begin() ?: return
            startActivity(Grounds.pass(Intent(this@Main, SvcLogin::class.java).putExtra(Svc.EXTRA_TOKEN, t)))
        }

        override fun secure(on: Boolean) {
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        override fun askPermission() {
            if (asked >= 2) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                return
            }
            asked++
            permissions.launch(missing().toTypedArray())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Platform.hostWindow(this)
        super.onCreate(savedInstanceState)
        window.callback = gated(window.callback, gate, idle) { shell.saverKey?.invoke(it) == true }
        ContextCompat.registerReceiver(this, screens, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_DREAMING_STARTED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        idle.screen(getSystemService(PowerManager::class.java)?.isInteractive != false, SystemClock.uptimeMillis())
        bar = statusBar()
        sources = sources(this)
        init(this)
        windowManager.maximumWindowMetrics.bounds.let { Remote.window(this, it.width(), it.height()) }
        batteryAsked = batteryAsked(this)
        mediaControls = MediaLink.controls(this)
        notifyBattery = LinkNotice.battery(this)
        notifyLevel = LinkNotice.level(this)
        lyricsMode = LyricsMode.on(this)
        npWhenIdle = prefs().getBoolean(NOW_PLAYING_WHEN_IDLE, false)
        remember(intent)
        Ink.scheme = Grounds.wanted(Remote.device.settings)
        launch = opens(intent, Remote.debuggable(this), Remote.phase != Phase.NONE)
        if (launch) {
            pickFrom(intent)
            svcFrom(intent)
            updateFrom(intent)
            firmwareFrom(intent)
        }
        setContent {
            val tap = firmwareTap
            LaunchedEffect(tap, Remote.phase, Remote.device.hello, Firmwares.view.holds, Updates.view.holds, shell.sheet.shown, shell.nav.pages.taken) {
                if (tap?.linked() != true || Firmwares.view.holds || Updates.view.holds || shell.sheet.shown || shell.nav.pages.taken) return@LaunchedEffect
                firmwareTap = null
                openFirmware()
            }
            Box(Modifier.fillMaxSize().hostGround()) {
                val b = battery
                val link = LinkView(Remote.phase, name, Remote.bye, granted, Remote.everLive, Remote.board, b, askBattery(), mediaControls, Lyrics.sources, reconnect, reconnectAsk, Remote.bluetoothOff, Remote.installing, Remote.rejoining, address = spec?.takeIf { it.startsWith("rfcomm:") }?.removePrefix("rfcomm:"))
                key(shell) {
                    App(Remote.device, link, control, shell, sources, { saveSources(it) }, Remote.backdrop, Remote.credits, { e ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.credit?.page ?: return@App)))
                        } catch (_: ActivityNotFoundException) {
                        }
                    }, Scrobbles.view, Firmwares.view, Remote.blocked, Remote.picks, galleryMissing = Remote.galleryMissing, svc = Svc.view, apps = Remote.apps.view, headerDrop = bar, liveDevice = { Remote.device }, detected = Remote.boards.prompt, update = Updates.view, player = Players.view)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bar = statusBar()
        windowManager.maximumWindowMetrics.bounds.let { Remote.window(this, it.width(), it.height()) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        idle.stamp(SystemClock.uptimeMillis())
        val paged = remember(intent)
        val open = opens(intent, Remote.debuggable(this), Remote.phase != Phase.NONE)
        Log.i(Remote.TAG, "onNewIntent action=${intent.action} open=$open")
        if (!open) return
        if (!shell.gated && !paged) {
            val signIn = intent.action == ACTION_SIGN_IN
            if (!signIn) Remote.cancelPick()
            shell.sheet.close(dismissed = false)
            if (!signIn && !Firmwares.view.holds && !Updates.view.holds) {
                shell.offsetEnd?.invoke()
                val np = Page.Kit(MusicPage.NowPlaying)
                when {
                    intent.action == ACTION_FIRMWARE && shell.nav.top == Page.Firmware && tapped(intent).linked() -> {}
                    intent.action == ACTION_UPDATE || intent.action == ACTION_FIRMWARE -> shell.nav.reset(listOf(Page.Home))
                    np in shell.nav.stack -> shell.nav.reset(listOf(Page.Home, np))
                    else -> {
                        shell.nav.reset(listOf(Page.Home))
                        shell.npOpens++
                    }
                }
            }
        }
        pickFrom(intent)
        svcFrom(intent)
        updateFrom(intent)
        firmwareFrom(intent)
        launch = true
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) launched()
    }

    override fun onStart() {
        super.onStart()
        granted = linkAllowed()
        reconnect = prefs().getBoolean(RECONNECT, false)
        reconnectAsk = prefs().getBoolean(RECONNECT_ASK, false)
        Remote.shown(true)
        Remote.pickAsk = { target ->
            (!shell.gated && !shell.sheet.shown && shell.pick == null && !askBattery() && !reconnectAsk).also { if (it) shell.pick = target }
        }
        Remote.svcShown = { shell.front }
        Firmwares.onToast = { title, line -> runOnUiThread { if (shell.front) shell.toast.show(title, line, holds = true) } }
        Firmwares.shown()
        Updates.shown { title, line -> runOnUiThread { shell.toast.show(title, line, holds = true) } }
        Remote.svcFront = { startActivity(Grounds.pass(Intent(this, SvcLogin::class.java).putExtra(Svc.EXTRA_TOKEN, it).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))) }
        Scrobbles.opener = { browse(it) }
        scanAsk = checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED && !prefs().getBoolean(SCAN_ASKED, false)
        if (scanAsk) prefs().edit().putBoolean(SCAN_ASKED, true).apply()
        launched()
        Checks.due()
        if (deferred) startLink()
        if (scanAsk) {
            scanAsk = false
            scanPermission.launch(Manifest.permission.BLUETOOTH_SCAN)
        }
        scan.start()
    }

    override fun onResume() {
        super.onResume()
        idle.resumed(true, SystemClock.uptimeMillis())
        battery = readBattery()
        Scrobbles.resumed()
        shell.front = true
        Updates.front = {
            try {
                startActivity(it)
            } catch (_: ActivityNotFoundException) {
            }
        }
        Updates.resumed(packageManager.canRequestPackageInstalls())
    }

    override fun onPause() {
        idle.resumed(false, SystemClock.uptimeMillis())
        shell.saverLand?.invoke()
        super.onPause()
        shell.front = false
        Updates.front = null
        Remote.svcAway()
    }

    override fun onStop() {
        super.onStop()
        Remote.pickAsk = null
        Remote.svcShown = null
        Firmwares.onToast = null
        Updates.left()
        Remote.svcFront = null
        Scrobbles.opener = null
        scan.stop()
        if (!isChangingConfigurations) {
            if (getSystemService(PowerManager::class.java)?.isInteractive != false) firmwareTap = null else screenOffPass()
            Remote.boards.away()
            shell.offsetEnd?.invoke()
            Remote.shown(false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(screens)
        gate.dispose()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        idle.focus(hasFocus, SystemClock.uptimeMillis())
    }

    private fun screenOffPass() {
        shell.sheet.screenOff()
        shell.toast.hide()
        shell.screenOff?.invoke()
        shell.saverLand?.invoke()
    }

    private fun ride(): List<String> {
        if (!scanAsk) return emptyList()
        scanAsk = false
        return listOf(Manifest.permission.BLUETOOTH_SCAN)
    }

    private fun pickerFailed() {
        Remote.boards.picking = false
        control.openBluetoothSettings()
        shell.toast.show(PAIR_A_DEVICE, REMEDY)
    }

    private fun associated(r: ActivityResult) {
        Remote.boards.picking = false
        if (r.resultCode != RESULT_OK) return
        val data = r.data ?: return
        val info = if (Build.VERSION.SDK_INT >= 33) IntentCompat.getParcelableExtra(data, CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java) else null
        val mac = if (Build.VERSION.SDK_INT >= 33) info?.deviceMacAddress?.toString()?.uppercase() else null
        val id = if (Build.VERSION.SDK_INT >= 33) info?.id else null
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        @Suppress("DEPRECATION")
        val d = IntentCompat.getParcelableExtra(data, CompanionDeviceManager.EXTRA_DEVICE, BluetoothDevice::class.java)
            ?: mac?.let { adapter?.getRemoteDevice(it) } ?: return run { if (id != null) forget(null, id) }
        val name = try {
            d.name
        } catch (_: SecurityException) {
            null
        } ?: d.address
        scan.pair(d.address, name) { forget(d.address, id) }
    }

    private fun forget(address: String?, id: Int?) {
        val cdm = getSystemService(CompanionDeviceManager::class.java) ?: return
        try {
            if (id != null && Build.VERSION.SDK_INT >= 33) cdm.disassociate(id) else if (address != null) @Suppress("DEPRECATION") cdm.disassociate(address)
        } catch (_: RuntimeException) {
        }
    }

    private fun launched() {
        if (!launch) return
        launch = false
        startLink()
    }

    private fun browse(url: String): Boolean = try {
        CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(url))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private fun readBattery(): Battery = when {
        getSystemService(ActivityManager::class.java)?.isBackgroundRestricted == true -> Battery.RESTRICTED
        getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true -> Battery.UNRESTRICTED
        else -> Battery.OPTIMIZED
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val detents = detents(keyCode) ?: return super.onKeyDown(keyCode, event)
        shell.volumeKey?.invoke(detents, event.repeatCount > 0)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (detents(keyCode) != null) true else super.onKeyUp(keyCode, event)

    private fun detents(keyCode: Int): Int? {
        if (Remote.device.hello == null) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> null
        }
    }

    private fun prefs() = getSharedPreferences(PREFS, MODE_PRIVATE)

    private fun repost() {
        if (Remote.phase != Phase.NONE) startService(Intent(this, LinkService::class.java).setAction(LinkService.ACTION_MEDIA))
    }

    private fun store(value: String) {
        prefs().edit().putString(EXTRA_LINK, value).apply()
        spec = value
        name = deviceName(value)
        Grounds.load(this, value)
    }

    private fun remember(intent: Intent?): Boolean {
        spec = prefs().getString(EXTRA_LINK, null)
        name = deviceName(spec)
        Grounds.load(this, spec)
        if (!Remote.debuggable(this)) return false
        intent?.getStringExtra(EXTRA_LINK)?.let { store(it) }
        val pages = intent?.getStringExtra(EXTRA_PAGE)?.let { debugPages(it) } ?: return false
        Remote.cancelPick()
        shell = Shell(Nav(pages, gate), front = false, idle = idle)
        return true
    }

    private fun askBattery() = battery.let { it != null && it != Battery.UNRESTRICTED } && !batteryAsked

    private fun pickFrom(intent: Intent?) {
        if (intent?.action != ACTION_PICK_ART || !PickNotice.take(this, intent.getStringExtra(EXTRA_PICK_NONCE))) return
        val name = intent.getStringExtra(EXTRA_PICK_NAME)?.takeIf { it.isNotBlank() } ?: return
        shell.pick = PickFor(name, intent.getStringExtra(EXTRA_PICK_MBID), origin = intent.getIntExtra(EXTRA_PICK_ORIGIN, -1).takeIf { it >= 0 })
    }

    private fun updateFrom(intent: Intent?) {
        if (intent?.action != ACTION_UPDATE || Firmwares.view.holds || (Updates.view.holds && shell.nav.top == Page.Update)) return
        if (shell.gated) {
            shell.sheet.close(dismissed = false)
            shell.nav.reset(listOf(Page.Connection))
        }
        shell.nav.push(Page.Update)
    }

    private fun firmwareFrom(intent: Intent?) {
        firmwareTap = null
        if (intent?.action != ACTION_FIRMWARE || Firmwares.view.holds || Updates.view.holds) return
        val t = tapped(intent)
        if (t.linked()) openFirmware() else firmwareTap = t
    }

    private fun tapped(intent: Intent) = FirmwareTap(intent.getStringExtra(EXTRA_FIRMWARE_BOARD), intent.getStringExtra(EXTRA_FIRMWARE_UNIT))

    private fun openFirmware() {
        if (Remote.device.updater == false || shell.nav.top == Page.Firmware) return
        shell.sheet.close(dismissed = false)
        shell.nav.reset(listOf(if (shell.gated) Page.Connection else Page.Home, Page.Settings))
        shell.nav.push(Page.Firmware)
    }

    private fun svcFrom(intent: Intent?) {
        if (intent?.action != ACTION_SIGN_IN || !SvcNotice.take(this, intent.getStringExtra(EXTRA_SIGN_IN_NONCE))) return
        Remote.svcUnseen()
        Svc.tapped()
    }

    private fun deviceName(spec: String?): String? {
        val s = spec ?: return null
        if (!s.startsWith("rfcomm:")) return s
        val addr = s.removePrefix("rfcomm:")
        return control.bonded().firstOrNull { it.address.equals(addr, ignoreCase = true) }?.name ?: addr
    }

    private fun saveSources(s: Sources) {
        val reordered = s.order != sources.order
        writeSources(this, sources, s)
        sources = s
        if (reordered) Remote.reordered() else Remote.sourcesChanged()
    }

    private fun missing() = buildList {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun linkAllowed() = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun startLink() {
        deferred = false
        val spec = prefs().getString(EXTRA_LINK, null) ?: return
        if (!linkAllowed()) {
            val need = missing()
            if (asked == 0 && need.isNotEmpty()) {
                asked = 1
                permissions.launch((need + ride()).toTypedArray())
            }
            return
        }
        try {
            linkStart(this, Intent(this, LinkService::class.java).putExtra(EXTRA_LINK, spec))
        } catch (e: IllegalStateException) {
            deferred = true
            Log.i(Remote.TAG, "link start deferred ${e.javaClass.simpleName}")
        }
    }

    private class FirmwareTap(val board: String?, val unit: String?) {
        fun linked(): Boolean {
            val h = Remote.device.hello ?: return false
            return Remote.phase == Phase.LIVE && (board == null || h.board == board) && (unit == null || unit == Remote.linkSpec)
        }
    }

    companion object {
        internal val FOREGROUND: (Context, Intent) -> Unit = { c, i -> c.startForegroundService(i) }
        internal var linkStart = FOREGROUND
        @Volatile internal var deferred = false
        const val EXTRA_LINK = "link"
        const val SCAN_ASKED = "scanAsked"
        const val BOARD_NAME = "^fune "
        const val PAIR_A_DEVICE = "pair a dap"
        const val EXTRA_PAGE = "page"
        const val ACTION_OPEN = "net.seilent.funecomp.OPEN"
        const val ACTION_PICK_ART = "net.seilent.funecomp.PICK_ART"
        const val EXTRA_PICK_NAME = "pickName"
        const val EXTRA_PICK_MBID = "pickMbid"
        const val EXTRA_PICK_NONCE = "pickNonce"
        const val EXTRA_PICK_ORIGIN = "pickOrigin"
        const val ACTION_SIGN_IN = "net.seilent.funecomp.SIGN_IN"
        const val EXTRA_SIGN_IN_NONCE = "signInNonce"
        const val ACTION_UPDATE = "net.seilent.funecomp.UPDATE"
        const val ACTION_FIRMWARE = "net.seilent.funecomp.FIRMWARE"
        const val EXTRA_FIRMWARE_BOARD = "firmwareBoard"
        const val EXTRA_FIRMWARE_UNIT = "firmwareUnit"
        private const val BATTERY_ASKED = "batteryAsked"
        const val PREFS = "link"
        const val DEVICE_PREFS = "device"
        const val WANTED = "wanted"
        const val RECONNECT = "reconnect"
        const val RECONNECT_ASK = "reconnectAsk"
        private const val NOW_PLAYING_WHEN_IDLE = "nowPlayingWhenIdle"
        const val ART_PREFS = "art"
        private const val FANART_KEY = "fanarttvKey"
        private const val ORDER = "order"
        private val upgrade = Any()

        fun mainProcess(c: Context) = Application.getProcessName() == c.packageName

        fun firmware(c: Context, board: String? = null, unit: String? = null): Intent =
            Intent(c, Main::class.java).setAction(ACTION_FIRMWARE).setIdentifier(unit ?: board).putExtra(EXTRA_FIRMWARE_BOARD, board).putExtra(EXTRA_FIRMWARE_UNIT, unit)

        fun init(c: Context) {
            if (!mainProcess(c)) return
            Remote.artist(c)
            Scrobbles.init(c, AppPair(BuildConfig.LASTFM_KEY, BuildConfig.LASTFM_SECRET))
            Lyrics.init(c)
            AutoEqs.init(c)
            Firmwares.init(c)
            Players.init(c)
            Remote.apps.init(c)
            Updates.init(c)
            Remote.logExit(c)
        }

        internal fun batteryAsked(c: Context): Boolean {
            val link = c.getSharedPreferences(PREFS, MODE_PRIVATE)
            val device = c.getSharedPreferences(DEVICE_PREFS, MODE_PRIVATE)
            if (link.contains(BATTERY_ASKED)) {
                if (upgraded(c) && !device.contains(BATTERY_ASKED)) device.edit().putBoolean(BATTERY_ASKED, link.getBoolean(BATTERY_ASKED, false)).commit()
                link.edit().remove(BATTERY_ASKED).commit()
            }
            return device.getBoolean(BATTERY_ASKED, false)
        }

        private fun upgraded(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime }

        fun opens(intent: Intent?, debuggable: Boolean, linked: Boolean = false): Boolean {
            if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
            return intent.action == Intent.ACTION_MAIN || intent.action == ACTION_OPEN || intent.action == ACTION_UPDATE || intent.action == ACTION_FIRMWARE || (linked && (intent.action == ACTION_PICK_ART || intent.action == ACTION_SIGN_IN)) || (debuggable && intent.hasExtra(EXTRA_LINK))
        }

        internal fun writeSources(context: Context, was: Sources, s: Sources) {
            val e = context.getSharedPreferences(ART_PREFS, MODE_PRIVATE).edit()
            if (s.theAudioDb != was.theAudioDb) e.putBoolean(Sources.THE_AUDIO_DB, s.theAudioDb)
            if (s.discogs != was.discogs) e.putBoolean(Sources.DISCOGS, s.discogs)
            if (s.fanartTv != was.fanartTv) e.putBoolean(Sources.FANART_TV, s.fanartTv)
            if (s.fanartTvKey != was.fanartTvKey) e.putString(FANART_KEY, s.fanartTvKey)
            if (s.deezer != was.deezer) e.putBoolean(Sources.DEEZER, s.deezer)
            if (YouTubeArt.on(s) != YouTubeArt.on(was)) e.putBoolean(YouTubeArt.SOURCE, YouTubeArt.on(s))
            if (s.commons != was.commons) e.putBoolean(Wikimedia.SOURCE, s.commons)
            if (s.order != was.order) e.putString(ORDER, s.order.joinToString(","))
            e.apply()
        }

        fun sources(context: Context): Sources {
            val p = context.getSharedPreferences(ART_PREFS, MODE_PRIVATE)
            if (p.getInt(ArtSources.DEFAULTS, 0) < ArtSources.DEFAULTS_REV) synchronized(upgrade) {
                val edit = ArtSources.upgrade(p.all)
                if (edit.write) p.edit().apply { edit.remove.forEach { remove(it) } }.putInt(ArtSources.DEFAULTS, ArtSources.DEFAULTS_REV).commit()
            }
            return Sources(
                theAudioDb = p.getBoolean(Sources.THE_AUDIO_DB, true),
                discogs = p.getBoolean(Sources.DISCOGS, true),
                fanartTv = p.getBoolean(Sources.FANART_TV, true),
                fanartTvKey = p.getString(FANART_KEY, "") ?: "",
                deezer = p.getBoolean(Sources.DEEZER, true),
                order = ArtSources.order(p.getString(ORDER, null)),
                commons = p.getBoolean(Wikimedia.SOURCE, true),
                plugins = mapOf(YouTubeArt.SOURCE to p.getBoolean(YouTubeArt.SOURCE, true)),
            )
        }
    }
}
