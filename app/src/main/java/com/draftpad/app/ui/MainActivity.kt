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
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.draftpad.app.BuildConfig
import com.draftpad.app.R
import com.draftpad.app.data.AppPrefs
import com.draftpad.app.data.ControlProfile
import com.draftpad.app.data.ProfileLayouts
import com.draftpad.app.hid.GyroSteerFilter
import com.draftpad.app.hid.HidDescriptor
import com.draftpad.app.hid.HidGamepadService
import com.draftpad.app.update.AppUpdater
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var prefs: AppPrefs
    private lateinit var controllerView: BlueprintControllerView
    private lateinit var topBar: LinearLayout
    private lateinit var editBar: LinearLayout
    private lateinit var tvHidStatus: TextView
    private lateinit var tvHostStatus: TextView
    private lateinit var tvTxHz: TextView
    private lateinit var tvProfileBadge: TextView
    private lateinit var tvEditTarget: TextView

    private lateinit var btnBt: Button
    private lateinit var btnEdit: Button
    private lateinit var btnMenu: Button

    private var hidService: HidGamepadService? = null
    private var serviceBound = false

    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private val gyroFilter = GyroSteerFilter()

    private var activeProfile: ControlProfile = ControlProfile.STANDARD
    private var hapticsEnabled = false
    private var volumeTriggersEnabled = true
    private var gyroEnabled = false
    private var showTelemetry = false
    private var stickDeadzone = 0.06f

    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var btDialog: AlertDialog? = null
    private var btDialogLogView: TextView? = null
    private var btDialogBondedContainer: LinearLayout? = null
    private var btDialogToggleBtn: Button? = null
    private var lastBtConnState: HidGamepadService.ConnectionState? = null

    private enum class MenuTab { SETTINGS, PROFILE, SYSTEM }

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
            svc.setStickDeadzone(stickDeadzone)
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

        prefs = AppPrefs(this)
        hapticsEnabled = prefs.hapticsEnabled
        volumeTriggersEnabled = prefs.volumeTriggersEnabled
        gyroEnabled = prefs.gyroEnabled
        showTelemetry = prefs.showTelemetry
        stickDeadzone = prefs.stickDeadzone
        activeProfile = prefs.activeProfile

        topBar = findViewById(R.id.topBar)
        editBar = findViewById(R.id.editBar)
        controllerView = findViewById(R.id.controllerView)
        tvHidStatus = findViewById(R.id.tvHidStatus)
        tvHostStatus = findViewById(R.id.tvHostStatus)
        tvTxHz = findViewById(R.id.tvTxHz)
        tvProfileBadge = findViewById(R.id.tvProfileBadge)
        tvEditTarget = findViewById(R.id.tvEditTarget)
        btnBt = findViewById(R.id.btnBt)
        btnEdit = findViewById(R.id.btnEdit)
        btnMenu = findViewById(R.id.btnMenu)

        applyCutoutInsets(topBar)
        applyCutoutInsets(editBar)

        sensorManager = getSystemService(SensorManager::class.java)
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        if (gyroEnabled && rotationSensor == null) {
            gyroEnabled = false
            prefs.gyroEnabled = false
        }

        controllerView.setHapticsEnabled(hapticsEnabled)
        controllerView.setShowTelemetry(showTelemetry)
        controllerView.setStickDeadzone(stickDeadzone)
        controllerView.applyProfile(activeProfile, prefs.getLayout(activeProfile))
        tvProfileBadge.text = activeProfile.code

        controllerView.onStateChanged = { state ->
            hidService?.setGamepadState(state)
        }
        controllerView.onGyroRecenterRequested = {
            gyroFilter.recenter()
            Toast.makeText(this, "Gyro sıfırlandı", Toast.LENGTH_SHORT).show()
        }
        controllerView.onEditSelectionChanged = { id, item ->
            if (id == null || item == null) {
                tvEditTarget.text = "DÜZENLE: SEÇ"
            } else {
                val label = ProfileLayouts.labelFor(activeProfile, id)
                tvEditTarget.text = String.format(
                    "%s B:%.2f E:%.2f",
                    label,
                    item.scale,
                    item.aspect
                )
            }
        }

        btnBt.setOnClickListener { openBluetoothDialog() }
        btnEdit.setOnClickListener { enterEditMode() }
        btnMenu.setOnClickListener { openMenuDialog() }

        findViewById<Button>(R.id.btnEditSmaller).setOnClickListener {
            controllerView.adjustSelectedScale(-0.10f)
        }
        findViewById<Button>(R.id.btnEditLarger).setOnClickListener {
            controllerView.adjustSelectedScale(0.10f)
        }
        findViewById<Button>(R.id.btnEditNarrow).setOnClickListener {
            controllerView.adjustSelectedAspect(-0.10f)
        }
        findViewById<Button>(R.id.btnEditWide).setOnClickListener {
            controllerView.adjustSelectedAspect(0.10f)
        }
        findViewById<Button>(R.id.btnEditPick).setOnClickListener {
            openControlPickerDialog()
        }
        findViewById<Button>(R.id.btnEditReset).setOnClickListener {
            val defaults = prefs.resetLayout(activeProfile)
            controllerView.applyProfile(activeProfile, defaults)
            Toast.makeText(this, "${activeProfile.code} yerleşimi sıfırlandı", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnEditSave).setOnClickListener {
            prefs.saveLayout(activeProfile, controllerView.getLayoutItems())
            exitEditMode()
            Toast.makeText(this, "Yerleşim kaydedildi", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnEditCancel).setOnClickListener {
            controllerView.applyProfile(activeProfile, prefs.getLayout(activeProfile))
            exitEditMode()
        }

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
        if (volumeTriggersEnabled && !controllerView.isEditMode()) {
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
        if (volumeTriggersEnabled && !controllerView.isEditMode()) {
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
        if (!gyroEnabled || controllerView.isEditMode() || event == null) return
        if (event.values.size < 4) return
        val steer = gyroFilter.updateFromQuaternion(
            event.values[0],
            event.values[1],
            event.values[2],
            event.values[3]
        )
        controllerView.setGyroState(true, steer)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun enterEditMode() {
        topBar.visibility = View.GONE
        editBar.visibility = View.VISIBLE
        controllerView.enterEditMode()
    }

    private fun exitEditMode() {
        controllerView.exitEditMode()
        editBar.visibility = View.GONE
        topBar.visibility = View.VISIBLE
    }

    private fun switchProfile(profile: ControlProfile) {
        activeProfile = profile
        prefs.activeProfile = profile
        tvProfileBadge.text = profile.code
        controllerView.applyProfile(profile, prefs.getLayout(profile))
    }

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

    private fun applyCutoutInsets(bar: View) {
        val baseLeft = bar.paddingLeft
        val baseTop = bar.paddingTop
        val baseRight = bar.paddingRight
        val baseBottom = bar.paddingBottom
        val extraRight = (40f * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            val sysAndCutout = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val rightInset = maxOf(cutout.right, sysAndCutout.right)
            v.setPadding(
                baseLeft + cutout.left,
                baseTop,
                baseRight + rightInset + if (rightInset > 0) extraRight else 0,
                baseBottom
            )
            insets
        }
    }

    private fun startAndBindHidService() {
        val intent = Intent(this, HidGamepadService::class.java).apply {
            action = HidGamepadService.ACTION_START_BROADCAST
        }
        ContextCompat.startForegroundService(this, intent)
        if (!serviceBound) {
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun openControlPickerDialog() {
        val items = controllerView.getLayoutItems()
        val labels = items.map { ProfileLayouts.labelFor(activeProfile, it.id) }.toTypedArray()
        val checked = items.map { it.visible }.toBooleanArray()
        AlertDialog.Builder(this, R.style.Theme_DraftPad_Dialog)
            .setTitle("KONTROLLER (${activeProfile.code})")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                controllerView.setControlVisibility(items[which].id, isChecked)
            }
            .setPositiveButton("TAMAM", null)
            .show()
    }

    private fun updateStatusBar(snapshot: HidGamepadService.StatusSnapshot) {
        val cyan = ContextCompat.getColor(this, R.color.bp_cyan)
        val amber = ContextCompat.getColor(this, R.color.bp_amber)
        val ink = ContextCompat.getColor(this, R.color.bp_ink)
        val muted = ContextCompat.getColor(this, R.color.bp_muted)

        if (!snapshot.isBroadcastActive) {
            tvHidStatus.text = "YAYIN: DURDU"
            tvHidStatus.setTextColor(muted)
        } else if (snapshot.isRegistered) {
            tvHidStatus.text = "HID: HAZIR"
            tvHidStatus.setTextColor(cyan)
        } else if (!snapshot.bluetoothEnabled) {
            tvHidStatus.text = "BT: KAPALI"
            tvHidStatus.setTextColor(amber)
        } else {
            tvHidStatus.text = "HID: YOK"
            tvHidStatus.setTextColor(amber)
        }

        btDialogToggleBtn?.apply {
            if (snapshot.isBroadcastActive) {
                text = "YAYINI DURDUR"
                setBackgroundResource(R.drawable.bg_bp_btn_amber)
            } else {
                text = "YAYINI BAŞLAT"
                setBackgroundResource(R.drawable.bg_bp_btn_accent)
            }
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

        if (lastBtConnState != snapshot.connectionState) {
            lastBtConnState = snapshot.connectionState
            if (btDialog?.isShowing == true) {
                refreshBondedDevicesUi()
            }
        }
    }

    private fun toggleGyro(enabled: Boolean) {
        if (enabled && rotationSensor == null) {
            Toast.makeText(this, "Cihazda rotasyon sensörü bulunamadı", Toast.LENGTH_SHORT).show()
            return
        }
        gyroEnabled = enabled
        prefs.gyroEnabled = enabled
        if (gyroEnabled) {
            gyroFilter.reset()
            registerGyroListener()
        } else {
            unregisterGyroListener()
            gyroFilter.reset()
            controllerView.setGyroState(false, 0f)
        }
    }

    private fun registerGyroListener() {
        val sensor = rotationSensor ?: return
        sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun unregisterGyroListener() {
        sensorManager?.unregisterListener(this)
    }

    // --- Multi-Tab Menu Dialog (AYARLAR / PROFİL / SİSTEM) ---

    private fun openMenuDialog() {
        val dp = resources.displayMetrics.density
        val pad = (10 * dp).toInt()
        val canvasColor = ContextCompat.getColor(this, R.color.bp_canvas)
        val panelColor = ContextCompat.getColor(this, R.color.bp_panel)
        val cyan = ContextCompat.getColor(this, R.color.bp_cyan)
        val amber = ContextCompat.getColor(this, R.color.bp_amber)
        val ink = ContextCompat.getColor(this, R.color.bp_ink)
        val muted = ContextCompat.getColor(this, R.color.bp_muted)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(canvasColor)
        }

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * dp).toInt())
        }

        fun makeTabBtn(title: String): Button = Button(this).apply {
            text = title
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ink)
            minHeight = 0
            minimumHeight = 0
            setPadding((8 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (4 * dp).toInt()
            }
        }

        val btnTabSettings = makeTabBtn("AYARLAR")
        val btnTabProfile = makeTabBtn("PROFİL")
        val btnTabSystem = makeTabBtn("SİSTEM").apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        }
        tabRow.addView(btnTabSettings)
        tabRow.addView(btnTabProfile)
        tabRow.addView(btnTabSystem)
        root.addView(tabRow)

        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val maxBodyHeight = minOf(
            (215 * dp).toInt(),
            (resources.displayMetrics.heightPixels * 0.56f).toInt()
        )
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isScrollbarFadingEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                maxBodyHeight
            )
            setBackgroundResource(R.drawable.bg_bp_panel)
            setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
            addView(bodyContainer)
        }
        root.addView(scroll)

        val dialog = AlertDialog.Builder(this, R.style.Theme_DraftPad_Dialog)
            .setTitle("DRAFTPAD // MENÜ")
            .setView(root)
            .setNegativeButton("KAPAT", null)
            .create()

        var currentTab = MenuTab.SETTINGS

        fun styleTabs() {
            val tabs = listOf(
                Pair(btnTabSettings, MenuTab.SETTINGS),
                Pair(btnTabProfile, MenuTab.PROFILE),
                Pair(btnTabSystem, MenuTab.SYSTEM)
            )
            for ((btn, tab) in tabs) {
                val active = (tab == currentTab)
                btn.setBackgroundResource(if (active) R.drawable.bg_bp_btn_accent else R.drawable.bg_bp_btn)
                btn.setTextColor(if (active) cyan else muted)
            }
        }

        fun makeMenuRowBtn(
            label: String,
            bgRes: Int = R.drawable.bg_bp_btn,
            textColor: Int = ink,
            onClick: () -> Unit
        ): Button = Button(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(textColor)
            setBackgroundResource(bgRes)
            minHeight = 0
            minimumHeight = 0
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (6 * dp).toInt()
            }
            setOnClickListener { onClick() }
        }

        fun renderTab() {
            styleTabs()
            bodyContainer.removeAllViews()

            when (currentTab) {
                MenuTab.SETTINGS -> {
                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = if (hapticsEnabled) "HAPTİK (TİTREŞİM): AÇIK" else "HAPTİK (TİTREŞİM): KAPALI",
                            bgRes = if (hapticsEnabled) R.drawable.bg_bp_btn_accent else R.drawable.bg_bp_btn,
                            textColor = if (hapticsEnabled) cyan else ink
                        ) {
                            hapticsEnabled = !hapticsEnabled
                            prefs.hapticsEnabled = hapticsEnabled
                            controllerView.setHapticsEnabled(hapticsEnabled)
                            renderTab()
                        }
                    )

                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = if (volumeTriggersEnabled) "SES TUŞU TETİK (L1/R1): AÇIK" else "SES TUŞU TETİK (L1/R1): KAPALI",
                            bgRes = if (volumeTriggersEnabled) R.drawable.bg_bp_btn_accent else R.drawable.bg_bp_btn,
                            textColor = if (volumeTriggersEnabled) cyan else ink
                        ) {
                            volumeTriggersEnabled = !volumeTriggersEnabled
                            prefs.volumeTriggersEnabled = volumeTriggersEnabled
                            renderTab()
                        }
                    )

                    val gyroRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            bottomMargin = (6 * dp).toInt()
                        }
                    }
                    val gyroToggleBtn = makeMenuRowBtn(
                        label = if (gyroEnabled) "JİROSKOP DİREKSİYON: AÇIK" else "JİROSKOP DİREKSİYON: KAPALI",
                        bgRes = if (gyroEnabled) R.drawable.bg_bp_btn_accent else R.drawable.bg_bp_btn,
                        textColor = if (gyroEnabled) cyan else ink
                    ) {
                        toggleGyro(!gyroEnabled)
                        renderTab()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = (5 * dp).toInt()
                        }
                    }
                    val gyroZeroBtn = Button(this).apply {
                        text = "SIFIRLA"
                        textSize = 10.5f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(amber)
                        setBackgroundResource(R.drawable.bg_bp_btn_amber)
                        minHeight = 0
                        minimumHeight = 0
                        isEnabled = gyroEnabled
                        alpha = if (gyroEnabled) 1f else 0.45f
                        setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                        setOnClickListener {
                            gyroFilter.recenter()
                            Toast.makeText(this@MainActivity, "Gyro sıfırlandı", Toast.LENGTH_SHORT).show()
                        }
                    }
                    gyroRow.addView(gyroToggleBtn)
                    gyroRow.addView(gyroZeroBtn)
                    bodyContainer.addView(gyroRow)

                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = if (showTelemetry) "TELEMETRİ KUTUSU: AÇIK" else "TELEMETRİ KUTUSU: KAPALI",
                            bgRes = if (showTelemetry) R.drawable.bg_bp_btn_accent else R.drawable.bg_bp_btn,
                            textColor = if (showTelemetry) cyan else ink
                        ) {
                            showTelemetry = !showTelemetry
                            prefs.showTelemetry = showTelemetry
                            controllerView.setShowTelemetry(showTelemetry)
                            renderTab()
                        }
                    )

                    val dzRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setBackgroundColor(panelColor)
                        setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
                    }
                    val dzLabel = TextView(this).apply {
                        text = String.format("ÖLÜ BÖLGE (DEADZONE): %d%%", (stickDeadzone * 100f).roundToInt())
                        setTextColor(ink)
                        textSize = 11f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val dzMinus = Button(this).apply {
                        text = "[-]"
                        textSize = 11f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(ink)
                        setBackgroundResource(R.drawable.bg_bp_btn)
                        minHeight = 0
                        minimumHeight = 0
                        setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = (4 * dp).toInt() }
                        setOnClickListener {
                            stickDeadzone = (stickDeadzone - 0.02f).coerceIn(0f, 0.24f)
                            prefs.stickDeadzone = stickDeadzone
                            controllerView.setStickDeadzone(stickDeadzone)
                            hidService?.setStickDeadzone(stickDeadzone)
                            renderTab()
                        }
                    }
                    val dzPlus = Button(this).apply {
                        text = "[+]"
                        textSize = 11f
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(ink)
                        setBackgroundResource(R.drawable.bg_bp_btn)
                        minHeight = 0
                        minimumHeight = 0
                        setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                        setOnClickListener {
                            stickDeadzone = (stickDeadzone + 0.02f).coerceIn(0f, 0.24f)
                            prefs.stickDeadzone = stickDeadzone
                            controllerView.setStickDeadzone(stickDeadzone)
                            hidService?.setStickDeadzone(stickDeadzone)
                            renderTab()
                        }
                    }
                    dzRow.addView(dzLabel)
                    dzRow.addView(dzMinus)
                    dzRow.addView(dzPlus)
                    bodyContainer.addView(dzRow)
                }

                MenuTab.PROFILE -> {
                    for (profile in ControlProfile.entries) {
                        val isActive = (profile == activeProfile)
                        val prefix = if (isActive) "● " else "○ "
                        val suffix = if (profile == ControlProfile.FLIGHT) " [LOCK THROTTLE]" else ""
                        bodyContainer.addView(
                            makeMenuRowBtn(
                                label = "$prefix${profile.label}$suffix",
                                bgRes = if (isActive) R.drawable.bg_bp_btn_accent else R.drawable.bg_bp_btn,
                                textColor = if (isActive) cyan else ink
                            ) {
                                switchProfile(profile)
                                renderTab()
                            }
                        )
                    }

                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = "YERLEŞİMİ DÜZENLE (TAŞI & BOYUTLANDIR)",
                            bgRes = R.drawable.bg_bp_btn_amber,
                            textColor = amber
                        ) {
                            dialog.dismiss()
                            enterEditMode()
                        }
                    )

                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = "BU PROFİLİN YERLEŞİMİNİ SIFIRLA",
                            bgRes = R.drawable.bg_bp_btn,
                            textColor = muted
                        ) {
                            val defaults = prefs.resetLayout(activeProfile)
                            controllerView.applyProfile(activeProfile, defaults)
                            Toast.makeText(this@MainActivity, "${activeProfile.code} sıfırlandı", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                MenuTab.SYSTEM -> {
                    val verInfo = TextView(this).apply {
                        text = "SÜRÜM: DraftPad v${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE})\nPROFİL: ${activeProfile.label}"
                        setTextColor(muted)
                        textSize = 11f
                        typeface = Typeface.MONOSPACE
                        setPadding(0, 0, 0, (10 * dp).toInt())
                    }
                    bodyContainer.addView(verInfo)

                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = "GÜNCELLEME KONTROL ET (DRIVE)",
                            bgRes = R.drawable.bg_bp_btn_amber,
                            textColor = amber
                        ) {
                            dialog.dismiss()
                            openUpdateDialog()
                        }
                    )

                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = "GOOGLE DRIVE KLASÖRÜ",
                            bgRes = R.drawable.bg_bp_btn_accent,
                            textColor = cyan
                        ) {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.DRIVE_FOLDER_URL)))
                        }
                    )

                    val activeNow = hidService?.getStatusSnapshot()?.isBroadcastActive == true
                    bodyContainer.addView(
                        makeMenuRowBtn(
                            label = if (activeNow) "YAYINI DURDUR (HID KAPAT)" else "YAYINI BAŞLAT (HID AÇ)",
                            bgRes = if (activeNow) R.drawable.bg_bp_btn else R.drawable.bg_bp_btn_accent,
                            textColor = if (activeNow) amber else cyan
                        ) {
                            if (activeNow) {
                                hidService?.stopAndShutdown()
                            } else {
                                startAndBindHidService()
                            }
                            dialog.dismiss()
                        }
                    )
                }
            }
        }

        btnTabSettings.setOnClickListener { currentTab = MenuTab.SETTINGS; renderTab() }
        btnTabProfile.setOnClickListener { currentTab = MenuTab.PROFILE; renderTab() }
        btnTabSystem.setOnClickListener { currentTab = MenuTab.SYSTEM; renderTab() }

        renderTab()
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.78f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
    }

    // --- Scrollable 2-Column Bluetooth & Diagnostics Dialog ---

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
        val pad = (10 * dp).toInt()
        val canvasColor = ContextCompat.getColor(this, R.color.bp_canvas)
        val cyan = ContextCompat.getColor(this, R.color.bp_cyan)
        val amber = ContextCompat.getColor(this, R.color.bp_amber)
        val ink = ContextCompat.getColor(this, R.color.bp_ink)

        val boundedHeight = minOf(
            (225 * dp).toInt(),
            (resources.displayMetrics.heightPixels * 0.62f).toInt()
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(canvasColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                boundedHeight
            )
        }

        // Left Column (56%): Guide + Discoverable/SDP buttons + Scrollable Bonded Device List
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, boundedHeight - pad * 2, 0.56f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }

        val guide = TextView(this).apply {
            text = "HID: HAZIR iken 'GÖRÜNÜR YAP'a basıp tabletten bağlanın. Eski eşleşme varsa tablette 'Unut' yapın."
            setTextColor(amber)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        leftCol.addView(guide)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        val btnDiscoverable = Button(this).apply {
            text = "GÖRÜNÜR"
            textSize = 9.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ink)
            setBackgroundResource(R.drawable.bg_bp_btn_accent)
            minHeight = 0
            minimumHeight = 0
            setPadding((5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                marginEnd = (4 * dp).toInt()
            }
            setOnClickListener {
                if (hidService?.getStatusSnapshot()?.isBroadcastActive != true) {
                    startAndBindHidService()
                }
                requestDiscoverable()
            }
        }
        val btnSdp = Button(this).apply {
            text = "SDP YENİLE"
            textSize = 9.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ink)
            setBackgroundResource(R.drawable.bg_bp_btn)
            minHeight = 0
            minimumHeight = 0
            setPadding((5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f).apply {
                marginEnd = (4 * dp).toInt()
            }
            setOnClickListener {
                val svc = hidService
                if (svc == null || !svc.getStatusSnapshot().isBroadcastActive) {
                    startAndBindHidService()
                } else {
                    svc.reregisterSdp()
                }
            }
        }
        val isBroadcastOn = hidService?.getStatusSnapshot()?.isBroadcastActive == true
        val btnToggleBroadcast = Button(this).apply {
            text = if (isBroadcastOn) "YAYINI DURDUR" else "YAYINI BAŞLAT"
            textSize = 9.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ink)
            setBackgroundResource(if (isBroadcastOn) R.drawable.bg_bp_btn_amber else R.drawable.bg_bp_btn_accent)
            minHeight = 0
            minimumHeight = 0
            setPadding((5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f)
            setOnClickListener {
                val svc = hidService
                if (svc != null && svc.getStatusSnapshot().isBroadcastActive) {
                    svc.stopAndShutdown()
                } else {
                    startAndBindHidService()
                }
            }
        }
        btDialogToggleBtn = btnToggleBroadcast
        actionRow.addView(btnDiscoverable)
        actionRow.addView(btnSdp)
        actionRow.addView(btnToggleBroadcast)
        leftCol.addView(actionRow)

        val bondedLabel = TextView(this).apply {
            text = "EŞLİ CİHAZLAR (AŞAĞI KAYDIR):"
            setTextColor(cyan)
            textSize = 10.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, 0, 0, (4 * dp).toInt())
        }
        leftCol.addView(bondedLabel)

        val bondedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
        }
        btDialogBondedContainer = bondedContainer

        val bondedScroll = ScrollView(this).apply {
            isFillViewport = true
            isScrollbarFadingEnabled = false
            setBackgroundResource(R.drawable.bg_bp_panel)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(bondedContainer)
        }
        leftCol.addView(bondedScroll)
        root.addView(leftCol)

        // Right Column (44%): Live BT/HID Log
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, boundedHeight - pad * 2, 0.44f)
        }

        val logLabel = TextView(this).apply {
            text = "BT / HID LOG:"
            setTextColor(cyan)
            textSize = 10.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, 0, 0, (4 * dp).toInt())
        }
        rightCol.addView(logLabel)

        val logText = TextView(this).apply {
            text = hidService?.eventLog?.snapshotText() ?: "Servis bekleniyor..."
            setTextColor(ink)
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
        }
        btDialogLogView = logText

        val logScroll = ScrollView(this).apply {
            isFillViewport = true
            isScrollbarFadingEnabled = false
            setBackgroundResource(R.drawable.bg_bp_panel)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(logText)
        }
        rightCol.addView(logScroll)
        root.addView(rightCol)

        refreshBondedDevicesUi()

        val dialog = AlertDialog.Builder(this, R.style.Theme_DraftPad_Dialog)
            .setTitle("BLUETOOTH HID // BAĞLANTI")
            .setView(root)
            .setNegativeButton("KAPAT", null)
            .create()
        dialog.setOnDismissListener {
            btDialog = null
            btDialogLogView = null
            btDialogBondedContainer = null
            btDialogToggleBtn = null
        }
        btDialog = dialog
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.88f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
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
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (3 * dp).toInt(), 0, (3 * dp).toInt())
            }
            val label = TextView(this).apply {
                val devName = dev.name ?: dev.address
                text = if (isConnected) "● $devName [BAĞLI]" else "○ $devName"
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isConnected) R.color.bp_cyan else R.color.bp_ink
                    )
                )
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (6 * dp).toInt()
                }
            }
            val btn = Button(this).apply {
                text = if (isConnected) "KES" else "BAĞLAN"
                textSize = 10f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bp_ink))
                setBackgroundResource(if (isConnected) R.drawable.bg_bp_btn_amber else R.drawable.bg_bp_btn_accent)
                minHeight = 0
                minimumHeight = 0
                setPadding((9 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (4 * dp).toInt())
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
