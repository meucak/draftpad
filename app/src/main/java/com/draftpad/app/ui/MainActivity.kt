package com.draftpad.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.draftpad.app.BuildConfig
import com.draftpad.app.R
import com.draftpad.app.hid.GyroSteerFilter
import com.draftpad.app.hid.HidDescriptor
import com.draftpad.app.hid.HidGamepadService
import com.draftpad.app.update.AppUpdater
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var controllerView: BlueprintControllerView
    private lateinit var tvHidStatus: TextView
    private lateinit var tvHostStatus: TextView
    private lateinit var tvTxHz: TextView
    private lateinit var btnBt: Button
    private lateinit var btnGyro: Button
    private lateinit var btnUpdate: Button

    private var hidService: HidGamepadService? = null
    private var serviceBound = false

    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private val gyroFilter = GyroSteerFilter()
    private var gyroEnabled = false
    private var volumeTriggersEnabled = true

    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var btDialog: AlertDialog? = null
    private var btDialogLogView: TextView? = null
    private var btDialogBondedContainer: LinearLayout? = null
    private var btDialogVolBtn: Button? = null

    private val logListener: () -> Unit = {
        runOnUiThread {
            btDialogLogView?.text = hidService?.eventLog?.snapshotText() ?: ""
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val grantedAll = results.values.all { it }
        if (grantedAll) {
            startAndBindHidService()
            hidService?.ensureProxy()
        } else {
            Toast.makeText(this, "Bluetooth izinleri gerekli", Toast.LENGTH_LONG).show()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as HidGamepadService.LocalBinder
            val svc = binder.getService()
            hidService = svc
            serviceBound = true

            svc.setStatusListener { snapshot -> updateStatusBar(snapshot) }
            svc.setBondedListListener { refreshBondedDevicesUi() }
            svc.eventLog.addListener(logListener)
            svc.setGamepadState(controllerView.getCurrentState())
            updateStatusBar(svc.getStatusSnapshot())
            refreshBondedDevicesUi()
            btDialogLogView?.text = svc.eventLog.snapshotText()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            hidService?.eventLog?.removeListener(logListener)
            hidService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        enableImmersiveFullscreen()

        controllerView = findViewById(R.id.controllerView)
        tvHidStatus = findViewById(R.id.tvHidStatus)
        tvHostStatus = findViewById(R.id.tvHostStatus)
        tvTxHz = findViewById(R.id.tvTxHz)
        btnBt = findViewById(R.id.btnBt)
        btnGyro = findViewById(R.id.btnGyro)
        btnUpdate = findViewById(R.id.btnUpdate)

        controllerView.onStateChanged = { state ->
            hidService?.setGamepadState(state)
        }
        controllerView.onGyroRecenterRequested = {
            gyroFilter.recenter()
            Toast.makeText(this, "Gyro sıfırlandı", Toast.LENGTH_SHORT).show()
        }

        btnBt.setOnClickListener { openBluetoothDialog() }
        btnGyro.setOnClickListener { toggleGyro() }
        btnUpdate.setOnClickListener { openUpdateDialog() }

        sensorManager = getSystemService(SensorManager::class.java)
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        ensurePermissionsAndStartService()
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveFullscreen()
        if (gyroEnabled) registerGyroListener()
    }

    override fun onPause() {
        super.onPause()
        unregisterGyroListener()
    }

    override fun onDestroy() {
        hidService?.setStatusListener(null)
        hidService?.setBondedListListener(null)
        hidService?.eventLog?.removeListener(logListener)
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeTriggersEnabled) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                controllerView.setExternalButton(HidDescriptor.BTN_R1, true)
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                controllerView.setExternalButton(HidDescriptor.BTN_L1, true)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeTriggersEnabled) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                controllerView.setExternalButton(HidDescriptor.BTN_R1, false)
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                controllerView.setExternalButton(HidDescriptor.BTN_L1, false)
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!gyroEnabled || event == null) return
        if (event.values.size < 4) return
        val qx = event.values[0]
        val qy = event.values[1]
        val qz = event.values[2]
        val qw = event.values[3]
        val steer = gyroFilter.updateFromQuaternion(qx, qy, qz, qw)
        controllerView.setGyroState(true, steer)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun enableImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun requiredPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
            list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            list.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    private fun hasAllBtPermissions(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun ensurePermissionsAndStartService() {
        val missing = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            startAndBindHidService()
        }
    }

    private fun startAndBindHidService() {
        val intent = Intent(this, HidGamepadService::class.java)
        ContextCompat.startForegroundService(this, intent)
        if (!serviceBound) {
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun updateStatusBar(snapshot: HidGamepadService.StatusSnapshot) {
        val cyan = ContextCompat.getColor(this, R.color.bp_cyan)
        val amber = ContextCompat.getColor(this, R.color.bp_amber)
        val ink = ContextCompat.getColor(this, R.color.bp_ink)
        val muted = ContextCompat.getColor(this, R.color.bp_muted)

        if (snapshot.isRegistered) {
            tvHidStatus.text = "HID: HAZIR"
            tvHidStatus.setTextColor(cyan)
        } else if (!snapshot.bluetoothEnabled) {
            tvHidStatus.text = "BT: KAPALI"
            tvHidStatus.setTextColor(amber)
        } else {
            tvHidStatus.text = "HID: YOK"
            tvHidStatus.setTextColor(amber)
        }

        when (snapshot.connectionState) {
            HidGamepadService.ConnectionState.CONNECTED -> {
                tvHostStatus.text = "HOST: ${snapshot.connectedHostName ?: "BAĞLI"}"
                tvHostStatus.setTextColor(cyan)
            }
            HidGamepadService.ConnectionState.CONNECTING -> {
                tvHostStatus.text = "HOST: BAĞLANIYOR..."
                tvHostStatus.setTextColor(amber)
            }
            HidGamepadService.ConnectionState.DISCONNECTING -> {
                tvHostStatus.text = "HOST: KESİLİYOR..."
                tvHostStatus.setTextColor(amber)
            }
            HidGamepadService.ConnectionState.DISCONNECTED -> {
                tvHostStatus.text = "HOST: BAĞLI DEĞİL"
                tvHostStatus.setTextColor(ink)
            }
        }

        tvTxHz.text = String.format("TX: %02dHz", snapshot.txHz)
        tvTxHz.setTextColor(if (snapshot.txHz > 0) cyan else muted)
    }

    private fun toggleGyro() {
        if (rotationSensor == null) {
            Toast.makeText(this, "Cihazda rotasyon sensörü bulunamadı", Toast.LENGTH_SHORT).show()
            return
        }
        gyroEnabled = !gyroEnabled
        val cyan = ContextCompat.getColor(this, R.color.bp_cyan)
        val muted = ContextCompat.getColor(this, R.color.bp_muted)
        if (gyroEnabled) {
            gyroFilter.reset()
            registerGyroListener()
            btnGyro.text = "GYRO:ON"
            btnGyro.setTextColor(cyan)
            btnGyro.setBackgroundResource(R.drawable.bg_bp_btn_accent)
        } else {
            unregisterGyroListener()
            gyroFilter.reset()
            controllerView.setGyroState(false, 0f)
            btnGyro.text = "GYRO:OFF"
            btnGyro.setTextColor(muted)
            btnGyro.setBackgroundResource(R.drawable.bg_bp_btn)
        }
    }

    private fun registerGyroListener() {
        val sensor = rotationSensor ?: return
        sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun unregisterGyroListener() {
        sensorManager?.unregisterListener(this)
    }

    @SuppressLint("MissingPermission")
    private fun openBluetoothDialog() {
        if (!hasAllBtPermissions()) {
            ensurePermissionsAndStartService()
            return
        }
        if (hidService == null) {
            startAndBindHidService()
        }

        val dp = resources.displayMetrics.density
        val pad = (12 * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bp_canvas))
        }

        val guide = TextView(this).apply {
            text = "EŞLEŞME REHBERİ: HID: HAZIR iken 'GÖRÜNÜR YAP'a basıp tabletten bağlanın. Tablet önceden bu telefonla eşliyse önce tablette 'Unut' deyip tekrar eşleştirin."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_amber))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        root.addView(guide)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        fun makeActionBtn(title: String, bgRes: Int, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = title
                textSize = 10.5f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_ink))
                setBackgroundResource(bgRes)
                minHeight = 0
                minimumHeight = 0
                setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (4 * dp).toInt()
                }
                layoutParams = lp
                setOnClickListener { onClick() }
            }
        }

        actionRow.addView(makeActionBtn("GÖRÜNÜR YAP", R.drawable.bg_bp_btn_accent) {
            requestDiscoverable()
        })
        actionRow.addView(makeActionBtn("SDP YENİLE", R.drawable.bg_bp_btn) {
            hidService?.reregisterSdp()
        })
        val volBtn = makeActionBtn(
            if (volumeTriggersEnabled) "SES:TETİK" else "SES:KAPALI",
            R.drawable.bg_bp_btn
        ) {
            volumeTriggersEnabled = !volumeTriggersEnabled
            btDialogVolBtn?.text = if (volumeTriggersEnabled) "SES:TETİK" else "SES:KAPALI"
        }
        btDialogVolBtn = volBtn
        actionRow.addView(volBtn)
        actionRow.addView(makeActionBtn("DURDUR", R.drawable.bg_bp_btn_amber) {
            hidService?.stopAndShutdown()
            btDialog?.dismiss()
        })
        root.addView(actionRow)

        val bondedLabel = TextView(this).apply {
            text = "EŞLİ CİHAZLAR (TEK DOKUNUŞ BAĞLAN):"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_cyan))
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(bondedLabel)

        val bondedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        btDialogBondedContainer = bondedContainer
        root.addView(bondedContainer)

        val logLabel = TextView(this).apply {
            text = "CANLI BT / HID DIAGNOSTIC LOG:"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_cyan))
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(logLabel)

        val logText = TextView(this).apply {
            text = hidService?.eventLog?.snapshotText() ?: "Servis bekleniyor..."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_ink))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            setBackgroundResource(R.drawable.bg_bp_panel)
        }
        btDialogLogView = logText

        val logScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (110 * dp).toInt()
            )
            addView(logText)
        }
        root.addView(logScroll)

        refreshBondedDevicesUi()

        val dialog = AlertDialog.Builder(this, R.style.Theme_DraftPad_Dialog)
            .setTitle("BLUETOOTH HID // KONTROL")
            .setView(root)
            .setNegativeButton("KAPAT", null)
            .create()
        dialog.setOnDismissListener {
            btDialog = null
            btDialogLogView = null
            btDialogBondedContainer = null
            btDialogVolBtn = null
        }
        btDialog = dialog
        dialog.show()
    }

    @SuppressLint("MissingPermission")
    private fun refreshBondedDevicesUi() {
        val container = btDialogBondedContainer ?: return
        val svc = hidService ?: return
        container.removeAllViews()
        val dp = resources.displayMetrics.density
        val devices: List<BluetoothDevice> = svc.getBondedDevices()
        val snap = svc.getStatusSnapshot()

        if (devices.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Eşleşmiş cihaz yok. 'GÖRÜNÜR YAP' ile tabletten eşleştirin."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_muted))
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
            }
            container.addView(empty)
            return
        }

        for (dev in devices) {
            val isConnected = snap.connectionState == HidGamepadService.ConnectionState.CONNECTED &&
                snap.connectedHostAddress == dev.address
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (3 * dp).toInt(), 0, (3 * dp).toInt())
            }
            val label = TextView(this).apply {
                val devName = dev.name ?: dev.address
                text = if (isConnected) "● $devName [BAĞLI]" else "○ $devName (${dev.address})"
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isConnected) R.color.bp_cyan else R.color.bp_ink
                    )
                )
                textSize = 11f
                typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btn = Button(this).apply {
                text = if (isConnected) "KES" else "BAĞLAN"
                textSize = 10f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_ink))
                setBackgroundResource(if (isConnected) R.drawable.bg_bp_btn_amber else R.drawable.bg_bp_btn_accent)
                minHeight = 0
                minimumHeight = 0
                setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                setOnClickListener {
                    if (isConnected) {
                        svc.disconnectHost()
                    } else {
                        svc.connectHost(dev)
                    }
                }
            }
            row.addView(label)
            row.addView(btn)
            container.addView(row)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestDiscoverable() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth bulunamadı", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        }
        startActivity(intent)
    }

    private fun openUpdateDialog() {
        val dp = resources.displayMetrics.density
        val pad = (14 * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bp_canvas))
        }

        val statusView = TextView(this).apply {
            text = "Mevcut sürüm: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nGoogle Drive kontrol ediliyor..."
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_ink))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
        }
        root.addView(statusView)

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10 * dp).toInt()
            }
            layoutParams = lp
        }
        root.addView(progressBar)

        val dialog = AlertDialog.Builder(this, R.style.Theme_DraftPad_Dialog)
            .setTitle("DRIVE GÜNCELLEME")
            .setView(root)
            .setPositiveButton("İNDİR VE KUR", null)
            .setNeutralButton("DRIVE KLASÖRÜ") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.DRIVE_FOLDER_URL)))
            }
            .setNegativeButton("KAPAT", null)
            .create()

        dialog.show()
        val positiveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        positiveBtn.isEnabled = false

        var latestRelease: AppUpdater.RemoteRelease? = null

        fun startDownloadAndInstall(release: AppUpdater.RemoteRelease) {
            if (!AppUpdater.canRequestPackageInstalls(this)) {
                Toast.makeText(this, "APK kurulum izni verip tekrar deneyin", Toast.LENGTH_LONG).show()
                startActivity(AppUpdater.createInstallPermissionIntent(this))
                return
            }
            positiveBtn.isEnabled = false
            progressBar.visibility = View.VISIBLE
            progressBar.progress = 0
            statusView.text = "İndiriliyor: v${release.versionName}..."
            ioExecutor.execute {
                try {
                    val dest = AppUpdater.getUpdateApkFile(this)
                    AppUpdater.downloadApk(this, release.apkUrl, dest) { pct ->
                        runOnUiThread {
                            if (pct >= 0) progressBar.progress = pct
                        }
                    }
                    runOnUiThread {
                        progressBar.progress = 100
                        statusView.text = "İndirme tamamlandı. Kurulum başlatılıyor..."
                        dialog.dismiss()
                        AppUpdater.launchApkInstaller(this, dest)
                    }
                } catch (t: Throwable) {
                    runOnUiThread {
                        progressBar.visibility = View.GONE
                        positiveBtn.isEnabled = true
                        statusView.text = "İndirme hatası: ${t.message}"
                    }
                }
            }
        }

        ioExecutor.execute {
            try {
                val remote = AppUpdater.checkLatestRelease()
                runOnUiThread {
                    if (remote == null) {
                        statusView.text = "Mevcut: v${BuildConfig.VERSION_NAME}\nManifest okunamadı."
                        return@runOnUiThread
                    }
                    latestRelease = remote
                    val hasUpdate = AppUpdater.isUpdateAvailable(remote.versionCode, BuildConfig.VERSION_CODE)
                    if (hasUpdate) {
                        statusView.text = "YENİ SÜRÜM BULUNDU: v${remote.versionName} (${remote.versionCode})\n\nNotlar: ${remote.notes}"
                        positiveBtn.text = "İNDİR VE KUR"
                    } else {
                        statusView.text = "Sürüm güncel: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nDrive'daki sürüm: v${remote.versionName} (${remote.versionCode})\n\nNotlar: ${remote.notes}"
                        positiveBtn.text = "ZORLA YENİDEN KUR"
                    }
                    positiveBtn.isEnabled = true
                    positiveBtn.setOnClickListener {
                        latestRelease?.let { startDownloadAndInstall(it) }
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    statusView.text = "Mevcut: v${BuildConfig.VERSION_NAME}\nBağlantı hatası: ${t.message}"
                }
            }
        }
    }
}
