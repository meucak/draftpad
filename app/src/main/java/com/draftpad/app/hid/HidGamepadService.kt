package com.draftpad.app.hid

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.draftpad.app.R
import com.draftpad.app.ui.MainActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class HidGamepadService : Service() {

    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        DISCONNECTING
    }

    data class StatusSnapshot(
        val bluetoothEnabled: Boolean = false,
        val hasPermission: Boolean = false,
        val isBroadcastActive: Boolean = false,
        val isProxyReady: Boolean = false,
        val isRegistered: Boolean = false,
        val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
        val connectedHostName: String? = null,
        val connectedHostAddress: String? = null,
        val txHz: Int = 0,
        val lastReportHex: String = "00 00 00 00 08 00 00 00 00 00 00 00 00"
    )

    inner class LocalBinder : Binder() {
        fun getService(): HidGamepadService = this@HidGamepadService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val btExecutor = Executors.newSingleThreadExecutor()

    val eventLog = HidEventLog()

    private val latestState = AtomicReference(GamepadState())
    private val loopRunning = AtomicBoolean(false)
    private var reportThread: Thread? = null

    private var bluetoothManager: BluetoothManager? = null
    private var bluetoothAdapter: BluetoothAdapter? = null
    @Volatile private var hidDevice: BluetoothHidDevice? = null
    @Volatile private var hostDevice: BluetoothDevice? = null

    @Volatile private var isBroadcastActive = false
    @Volatile private var isProxyReady = false
    @Volatile private var isRegistered = false
    @Volatile private var isRegistering = false
    @Volatile private var pendingReregister = false
    @Volatile private var recoveryAttempts = 0
    @Volatile private var connectionState = ConnectionState.DISCONNECTED
    @Volatile private var connectedHostName: String? = null
    @Volatile private var connectedHostAddress: String? = null
    @Volatile private var currentTxHz = 0
    @Volatile private var stickDeadzone = 0.06f
    @Volatile private var lastSentReport = ByteArray(HidDescriptor.REPORT_SIZE_BYTES).apply {
        this[4] = HidReportEncoder.HAT_NEUTRAL.toByte()
    }

    @Volatile private var statusListener: ((StatusSnapshot) -> Unit)? = null
    @Volatile private var bondedListListener: (() -> Unit)? = null
    private var receiverRegistered = false

    private val reregisterFallbackRunnable = Runnable {
        if (pendingReregister && isBroadcastActive && hidDevice != null) {
            pendingReregister = false
            eventLog.log("SDP", "Reregister fallback timer -> registering SDP")
            registerSdpApp()
        }
    }

    private val registerWatchdogRunnable = Runnable {
        if (isBroadcastActive && !isRegistered && recoveryAttempts < 2 && hidDevice != null) {
            recoveryAttempts++
            isRegistering = false
            eventLog.log("SDP", "Register watchdog ($recoveryAttempts/2) -> clearing stale btif_hd")
            forceUnregisterAndRetry()
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            hidDevice = proxy as BluetoothHidDevice
            isProxyReady = true
            eventLog.log("HID", "BluetoothHidDevice proxy connected")
            registerSdpApp()
            notifyStatus()
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            hidDevice = null
            hostDevice = null
            isProxyReady = false
            isRegistered = false
            isRegistering = false
            connectionState = ConnectionState.DISCONNECTED
            connectedHostName = null
            connectedHostAddress = null
            eventLog.log("HID", "BluetoothHidDevice proxy disconnected")
            notifyStatus()
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            mainHandler.removeCallbacks(registerWatchdogRunnable)
            isRegistering = false
            isRegistered = registered
            val pluggedName = safeDeviceName(pluggedDevice)
            eventLog.log("SDP", "App registered=$registered, plugged=${pluggedName ?: "none"}")
            if (!registered) {
                hostDevice = null
                connectionState = ConnectionState.DISCONNECTED
                connectedHostName = null
                connectedHostAddress = null
                if (pendingReregister && isBroadcastActive && hidDevice != null) {
                    pendingReregister = false
                    mainHandler.removeCallbacks(reregisterFallbackRunnable)
                    mainHandler.postDelayed({
                        if (isBroadcastActive && hidDevice != null) {
                            registerSdpApp()
                        }
                    }, 200L)
                }
            } else {
                pendingReregister = false
                recoveryAttempts = 0
                if (pluggedDevice != null && connectionState == ConnectionState.DISCONNECTED) {
                    eventLog.log("HID", "Plugged host detected: $pluggedName")
                }
            }
            updateNotification()
            notifyStatus()
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            val mapped = when (state) {
                BluetoothProfile.STATE_CONNECTED -> ConnectionState.CONNECTED
                BluetoothProfile.STATE_CONNECTING -> ConnectionState.CONNECTING
                BluetoothProfile.STATE_DISCONNECTING -> ConnectionState.DISCONNECTING
                else -> ConnectionState.DISCONNECTED
            }
            connectionState = mapped
            val devName = safeDeviceName(device) ?: device?.address ?: "Unknown"
            when (mapped) {
                ConnectionState.CONNECTED -> {
                    hostDevice = device
                    connectedHostName = devName
                    connectedHostAddress = device?.address
                    eventLog.log("CONN", "CONNECTED -> $devName (${device?.address})")
                    // Delay first neutral report by 60ms to avoid racing host UHID setup
                    mainHandler.postDelayed({
                        if (connectionState == ConnectionState.CONNECTED && hostDevice == device) {
                            sendNeutralReportImmediate()
                        }
                    }, 60L)
                }
                ConnectionState.CONNECTING -> {
                    connectedHostName = devName
                    connectedHostAddress = device?.address
                    eventLog.log("CONN", "CONNECTING -> $devName")
                }
                ConnectionState.DISCONNECTING -> {
                    eventLog.log("CONN", "DISCONNECTING -> $devName")
                }
                ConnectionState.DISCONNECTED -> {
                    hostDevice = null
                    connectedHostName = null
                    connectedHostAddress = null
                    currentTxHz = 0
                    eventLog.log("CONN", "DISCONNECTED <- $devName")
                }
            }
            updateNotification()
            notifyStatus()
        }

        @SuppressLint("MissingPermission")
        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val dev = device ?: return
            val hid = hidDevice ?: return
            val snapshot = lastSentReport.copyOf()
            if (hasConnectPermission()) {
                hid.replyReport(dev, type, id, snapshot)
            }
            eventLog.log("HID", "onGetReport(type=$type, id=$id, size=$bufferSize) -> replied")
        }

        @SuppressLint("MissingPermission")
        override fun onSetProtocol(device: BluetoothDevice?, protocol: Byte) {
            val dev = device ?: return
            val hid = hidDevice ?: return
            if (hasConnectPermission()) {
                hid.reportError(dev, BluetoothHidDevice.ERROR_RSP_SUCCESS)
            }
            eventLog.log("HID", "onSetProtocol($protocol) -> SUCCESS")
        }

        @SuppressLint("MissingPermission")
        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            val dev = device ?: return
            val hid = hidDevice ?: return
            if (hasConnectPermission()) {
                hid.reportError(dev, BluetoothHidDevice.ERROR_RSP_SUCCESS)
            }
            eventLog.log("HID", "onSetReport(type=$type, id=$id, len=${data?.size ?: 0}) -> SUCCESS")
        }

        override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {
            eventLog.log("HID", "onInterruptData(reportId=$reportId, len=${data?.size ?: 0})")
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val prevState = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                    val label = safeDeviceName(device) ?: device?.address ?: "unknown"
                    eventLog.log(
                        "BOND",
                        "$label: ${bondStateLabel(prevState)} -> ${bondStateLabel(bondState)}"
                    )
                    mainHandler.post { bondedListListener?.invoke() }

                    if (bondState == BluetoothDevice.BOND_BONDED &&
                        device != null &&
                        isRegistered &&
                        connectionState == ConnectionState.DISCONNECTED
                    ) {
                        mainHandler.postDelayed({
                            if (isRegistered && connectionState == ConnectionState.DISCONNECTED) {
                                eventLog.log("CONN", "Auto-connecting newly bonded host: $label")
                                connectHost(device)
                            }
                        }, 400L)
                    }
                }

                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    eventLog.log("BT", "Adapter state=${adapterStateLabel(state)}")
                    if (state == BluetoothAdapter.STATE_ON && !isProxyReady) {
                        ensureProxy()
                    } else if (state == BluetoothAdapter.STATE_OFF) {
                        isRegistered = false
                        isRegistering = false
                        hostDevice = null
                        connectionState = ConnectionState.DISCONNECTED
                        connectedHostName = null
                        connectedHostAddress = null
                    }
                    notifyStatus()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        bluetoothManager = getSystemService(BluetoothManager::class.java)
        bluetoothAdapter = bluetoothManager?.adapter
        createNotificationChannel()
        registerBtReceiver()
        startReportLoop()
        eventLog.log("SVC", "HidGamepadService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_BROADCAST) {
            stopAndShutdown()
            return START_NOT_STICKY
        }
        isBroadcastActive = true
        ensureForeground()
        startReportLoop()
        ensureProxy()
        notifyStatus()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        eventLog.log("SVC", "Task removed -> stopping HID broadcast")
        stopAndShutdown()
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        mainHandler.removeCallbacks(reregisterFallbackRunnable)
        mainHandler.removeCallbacks(registerWatchdogRunnable)
        stopReportLoop()
        unregisterBtReceiver()
        teardownHid(closeProxy = true)
        btExecutor.shutdownNow()
        eventLog.log("SVC", "HidGamepadService destroyed")
        super.onDestroy()
    }

    fun setStatusListener(listener: ((StatusSnapshot) -> Unit)?) {
        statusListener = listener
        notifyStatus()
    }

    fun setBondedListListener(listener: (() -> Unit)?) {
        bondedListListener = listener
    }

    fun setGamepadState(state: GamepadState) {
        latestState.set(state)
    }

    fun setStickDeadzone(deadzone: Float) {
        stickDeadzone = deadzone.coerceIn(0f, 0.24f)
    }

    fun getStatusSnapshot(): StatusSnapshot {
        val adapterOn = bluetoothAdapter?.isEnabled == true
        return StatusSnapshot(
            bluetoothEnabled = adapterOn,
            hasPermission = hasConnectPermission(),
            isBroadcastActive = isBroadcastActive,
            isProxyReady = isProxyReady,
            isRegistered = isRegistered,
            connectionState = connectionState,
            connectedHostName = connectedHostName,
            connectedHostAddress = connectedHostAddress,
            txHz = currentTxHz,
            lastReportHex = HidReportEncoder.formatHex(lastSentReport)
        )
    }

    @SuppressLint("MissingPermission")
    fun getBondedDevices(): List<BluetoothDevice> {
        if (!hasConnectPermission()) return emptyList()
        val bonded = bluetoothAdapter?.bondedDevices ?: return emptyList()
        return bonded.sortedBy { (it.name ?: it.address ?: "").lowercase() }
    }

    @SuppressLint("MissingPermission")
    fun ensureProxy() {
        if (!hasConnectPermission()) {
            eventLog.log("PERM", "Missing BLUETOOTH_CONNECT permission")
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null) {
            eventLog.log("BT", "No BluetoothAdapter on device")
            return
        }
        if (!adapter.isEnabled) {
            eventLog.log("BT", "Bluetooth adapter is OFF")
            return
        }
        if (hidDevice != null) {
            if (isBroadcastActive && !isRegistered && !isRegistering && !pendingReregister) {
                registerSdpApp()
            }
            return
        }
        val ok = adapter.getProfileProxy(this, profileListener, BluetoothProfile.HID_DEVICE)
        eventLog.log("HID", "getProfileProxy(HID_DEVICE) -> $ok")
    }

    @SuppressLint("MissingPermission")
    fun reregisterSdp() {
        val hid = hidDevice
        if (hid == null || !isBroadcastActive) {
            restartBroadcast()
            return
        }
        if (!hasConnectPermission()) {
            eventLog.log("PERM", "Missing BLUETOOTH_CONNECT permission")
            return
        }
        mainHandler.removeCallbacks(reregisterFallbackRunnable)
        mainHandler.removeCallbacks(registerWatchdogRunnable)
        isRegistering = false
        recoveryAttempts = 0
        pendingReregister = true
        try {
            // Unconditionally unregister to clear any stale native btif_hd state
            val unreg = hid.unregisterApp()
            isRegistered = false
            eventLog.log("SDP", "Unregister requested -> $unreg")
        } catch (t: Throwable) {
            eventLog.log("SDP", "unregisterApp warning: ${t.message}")
        }
        mainHandler.postDelayed(reregisterFallbackRunnable, 600L)
    }

    fun restartBroadcast() {
        eventLog.log("SVC", "Starting / restarting HID broadcast")
        isBroadcastActive = true
        recoveryAttempts = 0
        ensureForeground()
        startReportLoop()
        if (hidDevice != null && isRegistered) {
            updateNotification()
            notifyStatus()
            return
        }
        ensureProxy()
        notifyStatus()
    }

    @SuppressLint("MissingPermission")
    fun connectHost(device: BluetoothDevice) {
        val hid = hidDevice
        if (hid == null || !isRegistered) {
            eventLog.log("CONN", "Cannot connect: HID proxy/SDP not ready")
            return
        }
        if (!hasConnectPermission()) {
            eventLog.log("PERM", "Missing BLUETOOTH_CONNECT permission")
            return
        }
        val label = safeDeviceName(device) ?: device.address
        val ok = hid.connect(device)
        eventLog.log("CONN", "connect($label) -> $ok")
    }

    @SuppressLint("MissingPermission")
    fun disconnectHost() {
        val hid = hidDevice ?: return
        val dev = hostDevice ?: return
        if (!hasConnectPermission()) return
        val label = safeDeviceName(dev) ?: dev.address
        val ok = hid.disconnect(dev)
        eventLog.log("CONN", "disconnect($label) -> $ok")
    }

    fun stopAndShutdown() {
        eventLog.log("SVC", "Stopping HID broadcast & notification")
        isBroadcastActive = false
        pendingReregister = false
        recoveryAttempts = 0
        mainHandler.removeCallbacks(reregisterFallbackRunnable)
        mainHandler.removeCallbacks(registerWatchdogRunnable)
        sendNeutralReportImmediate()
        teardownHid(closeProxy = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
        notifyStatus()
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun registerSdpApp() {
        val hid = hidDevice ?: return
        if (!hasConnectPermission() || !isBroadcastActive) return
        if (isRegistered || isRegistering) return
        isRegistering = true
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "DraftPad HID",
            "DraftPad Bluetooth Gamepad",
            "DraftPad",
            BluetoothHidDevice.SUBCLASS2_GAMEPAD,
            HidDescriptor.GAMEPAD_DESCRIPTOR
        )
        val ok = hid.registerApp(sdp, null, null, btExecutor, hidCallback)
        eventLog.log("SDP", "registerApp(SUBCLASS2_GAMEPAD) -> $ok")
        // Some OEM BT stacks return false synchronously even when registration completes asynchronously;
        // let the 1500ms watchdog recover only if onAppStatusChanged(true) never arrives.
        mainHandler.removeCallbacks(registerWatchdogRunnable)
        mainHandler.postDelayed(registerWatchdogRunnable, 1500L)
    }

    @SuppressLint("MissingPermission")
    private fun forceUnregisterAndRetry() {
        val hid = hidDevice ?: return
        if (!hasConnectPermission()) return
        mainHandler.removeCallbacks(reregisterFallbackRunnable)
        pendingReregister = true
        isRegistered = false
        isRegistering = false
        try {
            val u = hid.unregisterApp()
            eventLog.log("SDP", "Recovery unregisterApp -> $u")
        } catch (t: Throwable) {
            eventLog.log("SDP", "Recovery unregisterApp warning: ${t.message}")
        }
        mainHandler.postDelayed(reregisterFallbackRunnable, 1800L)
    }

    @SuppressLint("MissingPermission")
    private fun teardownHid(closeProxy: Boolean) {
        val hid = hidDevice
        val adapter = bluetoothAdapter
        if (hid != null && hasConnectPermission()) {
            try {
                hostDevice?.let { hid.disconnect(it) }
            } catch (_: Throwable) {
            }
            try {
                hid.unregisterApp()
            } catch (_: Throwable) {
            }
            if (closeProxy) {
                try {
                    adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
                } catch (_: Throwable) {
                }
            }
        }
        if (closeProxy) {
            hidDevice = null
            isProxyReady = false
        }
        hostDevice = null
        isRegistered = false
        isRegistering = false
        connectionState = ConnectionState.DISCONNECTED
        connectedHostName = null
        connectedHostAddress = null
        currentTxHz = 0
    }

    @SuppressLint("MissingPermission")
    private fun sendNeutralReportImmediate() {
        val hid = hidDevice ?: return
        val dev = hostDevice ?: return
        if (!hasConnectPermission()) return
        val neutral = ByteArray(HidDescriptor.REPORT_SIZE_BYTES)
        HidReportEncoder.encode(GamepadState(), neutral)
        lastSentReport = neutral
        hid.sendReport(dev, HidDescriptor.REPORT_ID, neutral)
    }

    private fun startReportLoop() {
        if (!loopRunning.compareAndSet(false, true)) return
        val thread = Thread({
            val report = ByteArray(HidDescriptor.REPORT_SIZE_BYTES)
            val prevReport = ByteArray(HidDescriptor.REPORT_SIZE_BYTES)
            var lastSendMs = 0L
            var hzCounter = 0
            var hzWindowStartMs = System.currentTimeMillis()
            var hasSentOnce = false

            while (loopRunning.get()) {
                val frameStartMs = System.currentTimeMillis()
                val hid = hidDevice
                val dev = hostDevice
                val connected = connectionState == ConnectionState.CONNECTED && hid != null && dev != null && isRegistered

                if (connected && hasConnectPermission()) {
                    val state = latestState.get()
                    HidReportEncoder.encode(state, report, stickDeadzone)
                    val changed = !hasSentOnce || !report.contentEquals(prevReport)
                    val heartbeatDue = (frameStartMs - lastSendMs) >= 250L
                    if (changed || heartbeatDue) {
                        try {
                            @SuppressLint("MissingPermission")
                            val sent = hid!!.sendReport(dev!!, HidDescriptor.REPORT_ID, report)
                            if (sent) {
                                System.arraycopy(report, 0, prevReport, 0, HidDescriptor.REPORT_SIZE_BYTES)
                                lastSentReport = report.copyOf()
                                lastSendMs = frameStartMs
                                hasSentOnce = true
                                hzCounter++
                            }
                        } catch (_: Throwable) {
                        }
                    }
                } else {
                    hasSentOnce = false
                }

                val elapsedHzMs = frameStartMs - hzWindowStartMs
                if (elapsedHzMs >= 1000L) {
                    currentTxHz = ((hzCounter * 1000L) / elapsedHzMs).toInt()
                    hzCounter = 0
                    hzWindowStartMs = frameStartMs
                    notifyStatus()
                }

                val workMs = System.currentTimeMillis() - frameStartMs
                val sleepMs = (16L - workMs).coerceAtLeast(1L)
                try {
                    Thread.sleep(sleepMs)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "HidReportLoop")
        thread.priority = Thread.MAX_PRIORITY
        thread.start()
        reportThread = thread
    }

    private fun stopReportLoop() {
        loopRunning.set(false)
        reportThread?.interrupt()
        reportThread = null
    }

    private fun ensureForeground() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (hasConnectPermission()) {
                    startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                } else {
                    eventLog.log("SVC", "Deferred FGS startForeground until BLUETOOTH_CONNECT granted")
                }
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (t: Throwable) {
            eventLog.log("SVC", "startForeground warning: ${t.message}")
        }
    }

    private fun updateNotification() {
        if (!isBroadcastActive) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(): Notification {
        val tapIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingTap = PendingIntent.getActivity(
            this,
            0,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, HidGamepadService::class.java).apply {
            action = ACTION_STOP_BROADCAST
        }
        val pendingStop = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = when (connectionState) {
            ConnectionState.CONNECTED -> "HOST: ${connectedHostName ?: "CONNECTED"} (${currentTxHz}Hz)"
            ConnectionState.CONNECTING -> "CONNECTING: ${connectedHostName ?: "..."}"
            ConnectionState.DISCONNECTING -> "DISCONNECTING"
            ConnectionState.DISCONNECTED -> if (isRegistered) "HID READY - WAITING FOR HOST" else "HID INITIALIZING"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_gamepad)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingTap)
            .addAction(0, "DURDUR", pendingStop)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DraftPad HID Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Bluetooth HID Gamepad status"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun registerBtReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(this, btReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterBtReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(btReceiver)
        } catch (_: Throwable) {
        }
        receiverRegistered = false
    }

    fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?): String? {
        if (device == null) return null
        return if (hasConnectPermission()) {
            try {
                device.name ?: device.address
            } catch (_: SecurityException) {
                device.address
            }
        } else {
            device.address
        }
    }

    private fun notifyStatus() {
        val snap = getStatusSnapshot()
        mainHandler.post { statusListener?.invoke(snap) }
    }

    private fun bondStateLabel(state: Int): String = when (state) {
        BluetoothDevice.BOND_NONE -> "NONE"
        BluetoothDevice.BOND_BONDING -> "BONDING"
        BluetoothDevice.BOND_BONDED -> "BONDED"
        else -> "ERR($state)"
    }

    private fun adapterStateLabel(state: Int): String = when (state) {
        BluetoothAdapter.STATE_OFF -> "OFF"
        BluetoothAdapter.STATE_TURNING_ON -> "TURNING_ON"
        BluetoothAdapter.STATE_ON -> "ON"
        BluetoothAdapter.STATE_TURNING_OFF -> "TURNING_OFF"
        else -> "STATE($state)"
    }

    companion object {
        const val ACTION_START_BROADCAST = "com.draftpad.app.action.START_BROADCAST"
        const val ACTION_STOP_BROADCAST = "com.draftpad.app.action.STOP_BROADCAST"
        private const val CHANNEL_ID = "draftpad_hid_channel"
        private const val NOTIF_ID = 4101
    }
}
