package com.draftpad.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.draftpad.app.BuildConfig
import com.draftpad.app.data.ControlId
import com.draftpad.app.data.ControlLayoutItem
import com.draftpad.app.data.ControlProfile
import com.draftpad.app.data.ProfileLayouts
import com.draftpad.app.hid.GamepadState
import com.draftpad.app.hid.HidDescriptor
import com.draftpad.app.hid.HidReportEncoder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class BlueprintControllerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onStateChanged: ((GamepadState) -> Unit)? = null
    var onGyroRecenterRequested: (() -> Unit)? = null
    var onEditSelectionChanged: ((ControlId?, ControlLayoutItem?) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    // S12 Cyanotype Blueprint Colors
    private val colCanvas = 0xFF0B1F3A.toInt()
    private val colPanel = 0xFF0F294D.toInt()
    private val colInk = 0xFFEAF4FC.toInt()
    private val colMuted = 0xFF8FB6D9.toInt()
    private val colCyan = 0xFF38BDF8.toInt()
    private val colAmber = 0xFFF59E0B.toInt()
    private val colGridFine = 0x14BAE1FF
    private val colGridMajor = 0x2EBAE1FF
    private val colPressedFill = 0x2438BDF8
    private val colPressedAmber = 0x29F59E0B

    // Pre-allocated Paints
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pStrokeFine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.6f)
    }
    private val pStrokeStd = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val pStrokeHeavy = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
    }
    private val pDash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        fontFeatureSettings = "tnum"
    }
    private val pTextBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }

    private var activeProfile: ControlProfile = ControlProfile.STANDARD
    private val layoutItems = LinkedHashMap<ControlId, ControlLayoutItem>(ControlId.entries.size)

    private val sheetRect = RectF()
    private val rTelemetry = RectF()
    private val rTitleBlock = RectF()
    private val rGyroZero = RectF()

    private val controlRects = LinkedHashMap<ControlId, RectF>(ControlId.entries.size)
    private val cLeftStick = PointF()
    private var rLeftStick = 0f
    private val cRightStick = PointF()
    private var rRightStick = 0f
    private val cDpad = PointF()
    private var rDpad = 0f

    private val tempRect = RectF()
    private val hatchPath = Path()

    private sealed class TouchTarget {
        data class Control(val id: ControlId, val anchorX: Float, val anchorY: Float) : TouchTarget()
        data object GyroZero : TouchTarget()
    }

    private val activePointers = HashMap<Int, TouchTarget>(10)

    private var hapticsEnabled = false
    private var showTelemetry = false
    private var stickDeadzone = 0.06f

    private var editMode = false
    private var selectedControl: ControlId? = null
    private var editDragPointerId = -1
    private var editDragOffsetX = 0f
    private var editDragOffsetY = 0f

    // Touch-derived control state
    private var touchLx = 0f
    private var touchLy = 0f
    private var touchRx = 0f
    private var touchRy = 0f
    private var rudderVal = 0f
    private var throttleVal = 0f
    private var ltVal = 0f
    private var rtVal = 0f
    private var dpadUp = false
    private var dpadDown = false
    private var dpadLeft = false
    private var dpadRight = false
    private var touchButtonsMask = 0

    // External overrides (Gyro & Volume keys)
    private var gyroEnabled = false
    private var gyroSteerValue = 0f
    private var externalButtonsMask = 0

    private var currentState = GamepadState()
    private val reportBuf = ByteArray(HidDescriptor.REPORT_SIZE_BYTES)
    private var reportHex = "00 00 00 00 08 00 00 00 00 00 00 00 00"

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        applyProfile(ControlProfile.STANDARD, ProfileLayouts.defaultLayout(ControlProfile.STANDARD))
    }

    fun applyProfile(profile: ControlProfile, items: List<ControlLayoutItem>) {
        activeProfile = profile
        layoutItems.clear()
        for (item in items) {
            layoutItems[item.id] = item.clamped()
        }
        activePointers.clear()
        throttleVal = 0f
        rudderVal = 0f
        ltVal = 0f
        rtVal = 0f
        touchLx = 0f
        touchLy = 0f
        touchRx = 0f
        touchRy = 0f
        dpadUp = false
        dpadDown = false
        dpadLeft = false
        dpadRight = false
        touchButtonsMask = 0
        recomputeAllGeometry()
        rebuildAndEmitState()
        invalidate()
    }

    fun setHapticsEnabled(enabled: Boolean) {
        hapticsEnabled = enabled
    }

    fun setShowTelemetry(show: Boolean) {
        if (showTelemetry != show) {
            showTelemetry = show
            invalidate()
        }
    }

    fun setStickDeadzone(deadzone: Float) {
        stickDeadzone = deadzone.coerceIn(0f, 0.24f)
        rebuildAndEmitState()
        invalidate()
    }

    fun setGyroState(enabled: Boolean, steerValue: Float) {
        val changed = (gyroEnabled != enabled) || (abs(gyroSteerValue - steerValue) > 0.002f)
        gyroEnabled = enabled
        gyroSteerValue = steerValue.coerceIn(-1f, 1f)
        if (changed) {
            rebuildAndEmitState()
            invalidate()
        }
    }

    fun setExternalButton(bit: Int, pressed: Boolean) {
        if (editMode) return
        val next = if (pressed) externalButtonsMask or (1 shl bit) else externalButtonsMask and (1 shl bit).inv()
        if (next != externalButtonsMask) {
            externalButtonsMask = next
            rebuildAndEmitState()
            invalidate()
        }
    }

    fun getCurrentState(): GamepadState = currentState

    // --- Edit Mode API ---

    fun isEditMode(): Boolean = editMode

    fun enterEditMode() {
        if (editMode) return
        editMode = true
        selectedControl = null
        editDragPointerId = -1
        activePointers.clear()
        touchLx = 0f
        touchLy = 0f
        touchRx = 0f
        touchRy = 0f
        rudderVal = 0f
        throttleVal = 0f
        ltVal = 0f
        rtVal = 0f
        dpadUp = false
        dpadDown = false
        dpadLeft = false
        dpadRight = false
        touchButtonsMask = 0
        externalButtonsMask = 0
        val neutral = GamepadState()
        currentState = neutral
        HidReportEncoder.encode(neutral, reportBuf, stickDeadzone)
        reportHex = HidReportEncoder.formatHex(reportBuf)
        onStateChanged?.invoke(neutral)
        onEditSelectionChanged?.invoke(null, null)
        invalidate()
    }

    fun exitEditMode() {
        if (!editMode) return
        editMode = false
        selectedControl = null
        editDragPointerId = -1
        onEditSelectionChanged?.invoke(null, null)
        invalidate()
    }

    fun adjustSelectedScale(delta: Float) {
        val id = selectedControl ?: return
        val item = layoutItems[id] ?: return
        val updated = item.copy(scale = (item.scale + delta).coerceIn(0.55f, 1.80f))
        layoutItems[id] = updated
        recomputeAllGeometry()
        onEditSelectionChanged?.invoke(id, updated)
        invalidate()
    }

    fun adjustSelectedAspect(delta: Float) {
        val id = selectedControl ?: return
        val item = layoutItems[id] ?: return
        val updated = item.copy(aspect = (item.aspect + delta).coerceIn(0.60f, 1.80f))
        layoutItems[id] = updated
        recomputeAllGeometry()
        onEditSelectionChanged?.invoke(id, updated)
        invalidate()
    }

    fun setControlVisibility(id: ControlId, visible: Boolean) {
        val item = layoutItems[id] ?: return
        val updated = item.copy(visible = visible)
        layoutItems[id] = updated
        if (!visible && selectedControl == id) {
            selectedControl = null
            onEditSelectionChanged?.invoke(null, null)
        }
        recomputeAllGeometry()
        invalidate()
    }

    fun getLayoutItems(): List<ControlLayoutItem> = layoutItems.values.toList()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeAllGeometry()
    }

    private fun recomputeAllGeometry() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val pad = dp(12f)
        val fw = w.toFloat()
        val fh = h.toFloat()
        sheetRect.set(pad, pad, fw - pad * 0.5f, fh - pad * 0.5f)

        val sw = sheetRect.width()
        val sh = sheetRect.height()
        val ox = sheetRect.left
        val oy = sheetRect.top

        val telW = minOf(sw * 0.19f, dp(186f))
        val telCx = ox + sw * 0.50f
        rTelemetry.set(telCx - telW * 0.5f, oy + sh * 0.19f, telCx + telW * 0.5f, oy + sh * 0.72f)

        val tbW = minOf(sw * 0.22f, dp(196f))
        val tbH = dp(32f)
        rTitleBlock.set(telCx - tbW * 0.5f, sheetRect.bottom - tbH - dp(5f), telCx + tbW * 0.5f, sheetRect.bottom - dp(5f))
        rGyroZero.set(telCx - dp(68f), rTitleBlock.top - dp(25f), telCx + dp(68f), rTitleBlock.top - dp(4f))

        for (id in ControlId.entries) {
            val item = layoutItems[id] ?: continue
            val cx = ox + sw * item.cx
            val cy = oy + sh * item.cy
            val s = item.scale
            val a = item.aspect
            val rect = controlRects.getOrPut(id) { RectF() }

            when (id) {
                ControlId.L1, ControlId.R1 -> {
                    val halfW = minOf(sw * 0.050f, dp(52f)) * s * a
                    val halfH = minOf(sh * 0.080f, dp(34f)) * s
                    rect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                }

                ControlId.L2, ControlId.R2, ControlId.THROTTLE -> {
                    val halfW = minOf(sw * 0.050f, dp(52f)) * s * a
                    val halfH = minOf(sh * 0.34f, dp(128f)) * s
                    rect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                }

                ControlId.RUDDER -> {
                    val halfW = minOf(sw * 0.15f, dp(135f)) * s * a
                    val halfH = minOf(sh * 0.085f, dp(34f)) * s
                    rect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                }

                ControlId.LEFT_STICK -> {
                    rLeftStick = minOf(sw * 0.095f, sh * 0.27f) * s
                    cLeftStick.set(cx, cy)
                    rect.set(cx - rLeftStick, cy - rLeftStick, cx + rLeftStick, cy + rLeftStick)
                }

                ControlId.RIGHT_STICK -> {
                    rRightStick = minOf(sw * 0.075f, sh * 0.21f) * s
                    cRightStick.set(cx, cy)
                    rect.set(cx - rRightStick, cy - rRightStick, cx + rRightStick, cy + rRightStick)
                }

                ControlId.DPAD -> {
                    rDpad = minOf(sw * 0.068f, sh * 0.20f) * s
                    cDpad.set(cx, cy)
                    rect.set(cx - rDpad, cy - rDpad, cx + rDpad, cy + rDpad)
                }

                ControlId.BTN_A, ControlId.BTN_B, ControlId.BTN_X, ControlId.BTN_Y -> {
                    val halfW = minOf(sw * 0.036f, sh * 0.105f) * s * a
                    val halfH = minOf(sw * 0.036f, sh * 0.105f) * s
                    rect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                }

                ControlId.BTN_SELECT, ControlId.BTN_START,
                ControlId.BTN_L3, ControlId.BTN_R3,
                ControlId.AUX_1, ControlId.AUX_2, ControlId.AUX_3,
                ControlId.AUX_4, ControlId.AUX_5, ControlId.AUX_6 -> {
                    val halfW = minOf(sw * 0.042f, dp(46f)) * s * a
                    val halfH = minOf(sh * 0.066f, dp(25f)) * s
                    rect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (editMode) return handleEditTouch(event)
        return handlePlayTouch(event)
    }

    private fun handleEditTouch(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)
                val hit = hitTestVisibleControl(x, y, padScale = 1.15f)
                selectedControl = hit
                if (hit != null) {
                    val rect = controlRects[hit]
                    if (rect != null) {
                        editDragPointerId = pid
                        editDragOffsetX = rect.centerX() - x
                        editDragOffsetY = rect.centerY() - y
                    }
                    onEditSelectionChanged?.invoke(hit, layoutItems[hit])
                } else {
                    editDragPointerId = -1
                    onEditSelectionChanged?.invoke(null, null)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val id = selectedControl ?: return true
                if (editDragPointerId == -1) return true
                val pIndex = event.findPointerIndex(editDragPointerId)
                if (pIndex < 0) return true
                val sw = sheetRect.width().coerceAtLeast(1f)
                val sh = sheetRect.height().coerceAtLeast(1f)
                val newCenterX = event.getX(pIndex) + editDragOffsetX
                val newCenterY = event.getY(pIndex) + editDragOffsetY
                val normX = ((newCenterX - sheetRect.left) / sw).coerceIn(0.05f, 0.95f)
                val normY = ((newCenterY - sheetRect.top) / sh).coerceIn(0.05f, 0.95f)
                val existing = layoutItems[id] ?: return true
                val updated = existing.copy(cx = normX, cy = normY)
                layoutItems[id] = updated
                recomputeAllGeometry()
                onEditSelectionChanged?.invoke(id, updated)
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pid == editDragPointerId || action == MotionEvent.ACTION_CANCEL) {
                    editDragPointerId = -1
                }
                return true
            }
        }
        return true
    }

    private fun handlePlayTouch(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (gyroEnabled && rGyroZero.contains(x, y)) {
                    activePointers[pid] = TouchTarget.GyroZero
                    tickHaptic()
                    onGyroRecenterRequested?.invoke()
                    return true
                }
                val hit = hitTestVisibleControl(x, y, padScale = 1.22f)
                if (hit != null) {
                    val anchorX = when (hit) {
                        ControlId.LEFT_STICK -> cLeftStick.x
                        ControlId.RIGHT_STICK -> cRightStick.x
                        else -> x
                    }
                    val anchorY = when (hit) {
                        ControlId.LEFT_STICK -> cLeftStick.y
                        ControlId.RIGHT_STICK -> cRightStick.y
                        else -> y
                    }
                    activePointers[pid] = TouchTarget.Control(hit, anchorX, anchorY)
                    tickHaptic()
                    recomputeTouchInputs(event)
                    return true
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (activePointers.isNotEmpty()) {
                    recomputeTouchInputs(event)
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val removed = activePointers.remove(pid)
                if (action == MotionEvent.ACTION_CANCEL) {
                    activePointers.clear()
                }
                if (removed != null) {
                    if (removed is TouchTarget.Control && isButtonControl(removed.id)) {
                        tickHaptic()
                    }
                    recomputeTouchInputs(event, skipPointerId = pid)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun buttonBitFor(id: ControlId): Int? = when (id) {
        ControlId.L1 -> HidDescriptor.BTN_L1
        ControlId.R1 -> HidDescriptor.BTN_R1
        ControlId.BTN_A -> HidDescriptor.BTN_A
        ControlId.BTN_B -> HidDescriptor.BTN_B
        ControlId.BTN_X -> HidDescriptor.BTN_X
        ControlId.BTN_Y -> HidDescriptor.BTN_Y
        ControlId.BTN_SELECT -> HidDescriptor.BTN_SELECT
        ControlId.BTN_START -> HidDescriptor.BTN_START
        ControlId.BTN_L3 -> HidDescriptor.BTN_L3
        ControlId.BTN_R3 -> HidDescriptor.BTN_R3
        ControlId.AUX_1 -> HidDescriptor.BTN_AUX1
        ControlId.AUX_2 -> HidDescriptor.BTN_AUX2
        ControlId.AUX_3 -> HidDescriptor.BTN_AUX3
        ControlId.AUX_4 -> HidDescriptor.BTN_AUX4
        ControlId.AUX_5 -> HidDescriptor.BTN_AUX5
        ControlId.AUX_6 -> HidDescriptor.BTN_AUX6
        else -> null
    }

    private fun isButtonControl(id: ControlId): Boolean = buttonBitFor(id) != null

    private fun hitTestVisibleControl(x: Float, y: Float, padScale: Float): ControlId? {
        val rectFirst = arrayOf(
            ControlId.L1, ControlId.R1,
            ControlId.L2, ControlId.R2,
            ControlId.THROTTLE, ControlId.RUDDER,
            ControlId.BTN_SELECT, ControlId.BTN_START,
            ControlId.BTN_L3, ControlId.BTN_R3,
            ControlId.BTN_A, ControlId.BTN_B, ControlId.BTN_X, ControlId.BTN_Y,
            ControlId.AUX_1, ControlId.AUX_2, ControlId.AUX_3,
            ControlId.AUX_4, ControlId.AUX_5, ControlId.AUX_6
        )
        for (id in rectFirst) {
            val item = layoutItems[id] ?: continue
            if (!item.visible) continue
            val r = controlRects[id] ?: continue
            if (r.contains(x, y)) return id
        }

        if (layoutItems[ControlId.LEFT_STICK]?.visible == true &&
            hypot(x - cLeftStick.x, y - cLeftStick.y) <= rLeftStick * padScale
        ) {
            return ControlId.LEFT_STICK
        }
        if (layoutItems[ControlId.RIGHT_STICK]?.visible == true &&
            hypot(x - cRightStick.x, y - cRightStick.y) <= rRightStick * padScale
        ) {
            return ControlId.RIGHT_STICK
        }
        if (layoutItems[ControlId.DPAD]?.visible == true &&
            hypot(x - cDpad.x, y - cDpad.y) <= rDpad * padScale
        ) {
            return ControlId.DPAD
        }
        return null
    }

    private fun recomputeTouchInputs(event: MotionEvent, skipPointerId: Int = -1) {
        var nextLx = 0f
        var nextLy = 0f
        var nextRx = 0f
        var nextRy = 0f
        var nextRudder = 0f
        var nextThrottle = throttleVal // Persistent / sticky throttle!
        var nextLt = 0f
        var nextRt = 0f
        var nextUp = false
        var nextDown = false
        var nextLeft = false
        var nextRight = false
        var nextMask = 0

        for (i in 0 until event.pointerCount) {
            val pid = event.getPointerId(i)
            if (pid == skipPointerId) continue
            val target = activePointers[pid] as? TouchTarget.Control ?: continue
            val x = event.getX(i)
            val y = event.getY(i)

            val bit = buttonBitFor(target.id)
            if (bit != null) {
                nextMask = nextMask or (1 shl bit)
                continue
            }

            when (target.id) {
                ControlId.THROTTLE -> {
                    val rect = controlRects[ControlId.THROTTLE] ?: continue
                    val raw = ((rect.bottom - y) / rect.height()).coerceIn(0f, 1f)
                    nextThrottle = if (raw < 0.04f) 0f else raw
                }

                ControlId.RUDDER -> {
                    val rect = controlRects[ControlId.RUDDER] ?: continue
                    nextRudder = (((x - rect.centerX()) / (rect.width() * 0.5f))).coerceIn(-1f, 1f)
                }

                ControlId.L2 -> {
                    val rect = controlRects[ControlId.L2] ?: continue
                    val v = ((rect.bottom - y) / rect.height()).coerceIn(0f, 1f)
                    if (v > nextLt) nextLt = v
                }

                ControlId.R2 -> {
                    val rect = controlRects[ControlId.R2] ?: continue
                    val v = ((rect.bottom - y) / rect.height()).coerceIn(0f, 1f)
                    if (v > nextRt) nextRt = v
                }

                ControlId.LEFT_STICK -> {
                    val dx = x - target.anchorX
                    val dy = y - target.anchorY
                    val dist = hypot(dx, dy)
                    val maxR = rLeftStick.coerceAtLeast(1f)
                    val scale = if (dist > maxR) maxR / dist else 1f
                    nextLx = ((dx * scale) / maxR).coerceIn(-1f, 1f)
                    nextLy = ((dy * scale) / maxR).coerceIn(-1f, 1f)
                }

                ControlId.RIGHT_STICK -> {
                    val dx = x - target.anchorX
                    val dy = y - target.anchorY
                    val dist = hypot(dx, dy)
                    val maxR = rRightStick.coerceAtLeast(1f)
                    val scale = if (dist > maxR) maxR / dist else 1f
                    nextRx = ((dx * scale) / maxR).coerceIn(-1f, 1f)
                    nextRy = ((dy * scale) / maxR).coerceIn(-1f, 1f)
                }

                ControlId.DPAD -> {
                    val dx = x - cDpad.x
                    val dy = y - cDpad.y
                    val threshold = rDpad * 0.25f
                    if (dy < -threshold) nextUp = true
                    if (dy > threshold) nextDown = true
                    if (dx < -threshold) nextLeft = true
                    if (dx > threshold) nextRight = true
                }

                else -> Unit
            }
        }

        touchLx = nextLx
        touchLy = nextLy
        touchRx = nextRx
        touchRy = nextRy
        rudderVal = nextRudder
        throttleVal = nextThrottle
        ltVal = nextLt
        rtVal = nextRt
        dpadUp = nextUp
        dpadDown = nextDown
        dpadLeft = nextLeft
        dpadRight = nextRight
        touchButtonsMask = nextMask

        rebuildAndEmitState()
        invalidate()
    }

    private fun rebuildAndEmitState() {
        val effectiveLx = if (gyroEnabled && abs(touchLx) < 0.12f) gyroSteerValue else touchLx
        val combinedMask = touchButtonsMask or externalButtonsMask
        val next = GamepadState(
            lx = effectiveLx,
            ly = touchLy,
            rx = touchRx,
            ry = touchRy,
            rudder = rudderVal,
            throttle = throttleVal,
            lt = ltVal,
            rt = rtVal,
            dpadUp = dpadUp,
            dpadDown = dpadDown,
            dpadLeft = dpadLeft,
            dpadRight = dpadRight,
            buttonsMask = combinedMask
        )
        currentState = next
        HidReportEncoder.encode(next, reportBuf, stickDeadzone)
        reportHex = HidReportEncoder.formatHex(reportBuf)
        onStateChanged?.invoke(next)
    }

    private fun tickHaptic() {
        if (!hapticsEnabled) return
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(colCanvas)
        drawDraftingGrid(canvas, w, h)
        drawSheetFrameAndIndices(canvas)

        for (id in ControlId.entries) {
            val item = layoutItems[id] ?: continue
            if (!item.visible) continue
            val rect = controlRects[id] ?: continue
            val label = ProfileLayouts.labelFor(activeProfile, id)

            when (id) {
                ControlId.THROTTLE -> drawVerticalSlider(canvas, rect, label, throttleVal, isSticky = true)
                ControlId.RUDDER -> drawHorizontalRudder(canvas, rect, label, rudderVal)
                ControlId.L2 -> drawVerticalSlider(canvas, rect, label, ltVal, isSticky = false)
                ControlId.R2 -> drawVerticalSlider(canvas, rect, label, rtVal, isSticky = false)
                ControlId.LEFT_STICK -> drawAnalogStick(
                    canvas, cLeftStick, rLeftStick, currentState.lx, touchLy, label,
                    gyroActive = gyroEnabled && abs(touchLx) < 0.12f
                )
                ControlId.RIGHT_STICK -> drawAnalogStick(
                    canvas, cRightStick, rRightStick, touchRx, touchRy, label, gyroActive = false
                )
                ControlId.DPAD -> drawDpad(canvas, label)
                else -> {
                    val bit = buttonBitFor(id)
                    if (bit != null) {
                        val isAmber = (id == ControlId.BTN_B || id == ControlId.AUX_1)
                        drawBlueprintButton(canvas, rect, label, isBitPressed(bit), isAmber)
                    }
                }
            }
        }

        if (showTelemetry && !editMode) {
            drawTelemetryBox(canvas)
        }
        if (gyroEnabled && !editMode) {
            drawGyroZeroBadge(canvas)
        }
        drawTitleBlock(canvas)

        if (editMode) {
            drawEditModeOverlay(canvas)
        }
    }

    private fun drawDraftingGrid(canvas: Canvas, w: Float, h: Float) {
        val fineStep = dp(10f)
        val majorStep = dp(50f)

        pStrokeFine.color = colGridFine
        var x = 0f
        while (x <= w) {
            canvas.drawLine(x, 0f, x, h, pStrokeFine)
            x += fineStep
        }
        var y = 0f
        while (y <= h) {
            canvas.drawLine(0f, y, w, y, pStrokeFine)
            y += fineStep
        }

        pStrokeFine.color = colGridMajor
        x = 0f
        while (x <= w) {
            canvas.drawLine(x, 0f, x, h, pStrokeFine)
            x += majorStep
        }
        y = 0f
        while (y <= h) {
            canvas.drawLine(0f, y, w, y, pStrokeFine)
            y += majorStep
        }
    }

    private fun drawSheetFrameAndIndices(canvas: Canvas) {
        pStrokeHeavy.color = if (editMode) colAmber else colInk
        canvas.drawRect(sheetRect, pStrokeHeavy)

        tempRect.set(
            sheetRect.left + dp(3f),
            sheetRect.top + dp(3f),
            sheetRect.right - dp(3f),
            sheetRect.bottom - dp(3f)
        )
        pStrokeFine.color = colMuted
        canvas.drawRect(tempRect, pStrokeFine)

        pText.color = colMuted
        pText.textSize = dp(8.5f)
        pText.textAlign = Paint.Align.CENTER
        val cols = arrayOf("A", "B", "C", "D", "E", "F")
        val colStep = sheetRect.width() / cols.size
        for (i in cols.indices) {
            val cx = sheetRect.left + colStep * (i + 0.5f)
            canvas.drawText(cols[i], cx, sheetRect.top - dp(3f), pText)
        }
        val rows = arrayOf("1", "2", "3", "4")
        val rowStep = sheetRect.height() / rows.size
        pText.textAlign = Paint.Align.RIGHT
        for (i in rows.indices) {
            val ry = sheetRect.top + rowStep * (i + 0.5f) + dp(3f)
            canvas.drawText(rows[i], sheetRect.left - dp(3.5f), ry, pText)
        }
    }

    private fun drawBlueprintButton(
        canvas: Canvas,
        rect: RectF,
        label: String,
        pressed: Boolean,
        isAmber: Boolean
    ) {
        val accent = if (isAmber) colAmber else colCyan
        pFill.color = if (pressed) (if (isAmber) colPressedAmber else colPressedFill) else colPanel
        canvas.drawRect(rect, pFill)

        if (pressed) {
            draw45Hatch(canvas, rect, accent)
            pStrokeHeavy.color = accent
            canvas.drawRect(rect, pStrokeHeavy)
        } else {
            pStrokeStd.color = if (isAmber) colAmber else colMuted
            canvas.drawRect(rect, pStrokeStd)
        }

        val tick = dp(4f)
        pStrokeFine.color = accent
        canvas.drawLine(rect.left, rect.top + tick, rect.left + tick, rect.top, pStrokeFine)
        canvas.drawLine(rect.right - tick, rect.bottom, rect.right, rect.bottom - tick, pStrokeFine)

        pTextBold.color = if (pressed) accent else colInk
        val fitSize = minOf(rect.height() * 0.34f, rect.width() / (label.length.coerceAtLeast(2) * 0.72f), dp(13.5f))
        pTextBold.textSize = fitSize.coerceAtLeast(dp(8f))
        pTextBold.textAlign = Paint.Align.CENTER
        val textY = rect.centerY() - (pTextBold.descent() + pTextBold.ascent()) * 0.5f
        canvas.drawText(label, rect.centerX(), textY, pTextBold)
    }

    private fun drawVerticalSlider(
        canvas: Canvas,
        rect: RectF,
        label: String,
        value: Float,
        isSticky: Boolean
    ) {
        val accent = if (isSticky) colCyan else colAmber
        val fillCol = if (isSticky) colPressedFill else colPressedAmber

        pFill.color = colPanel
        canvas.drawRect(rect, pFill)

        if (value > 0.01f) {
            val fillTop = rect.bottom - rect.height() * value
            tempRect.set(rect.left, fillTop, rect.right, rect.bottom)
            pFill.color = fillCol
            canvas.drawRect(tempRect, pFill)
            draw45Hatch(canvas, tempRect, accent)

            pStrokeHeavy.color = accent
            canvas.drawLine(rect.left, fillTop, rect.right, fillTop, pStrokeHeavy)
        }

        pStrokeFine.color = colMuted
        for (i in 1..9) {
            val ty = rect.bottom - rect.height() * (i / 10f)
            val tickLen = if (i == 5) rect.width() * 0.35f else rect.width() * 0.18f
            canvas.drawLine(rect.left, ty, rect.left + tickLen, ty, pStrokeFine)
            canvas.drawLine(rect.right - tickLen, ty, rect.right, ty, pStrokeFine)
        }

        pStrokeStd.color = if (value > 0.05f || isSticky) accent else colCyan
        canvas.drawRect(rect, pStrokeStd)

        pTextBold.color = colInk
        pTextBold.textSize = minOf(dp(9.2f), rect.width() / (label.length.coerceAtLeast(3) * 0.68f)).coerceAtLeast(dp(7.2f))
        pTextBold.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.top + dp(13f), pTextBold)

        if (isSticky) {
            pText.color = colCyan
            pText.textSize = dp(7.5f)
            canvas.drawText("LOCK 0-255", rect.centerX(), rect.top + dp(23f), pText)
        }

        val rawByte = (value.coerceIn(0f, 1f) * 255f).roundToInt()
        pTextBold.color = if (value > 0.05f) accent else colMuted
        pTextBold.textSize = dp(9.5f)
        val readout = if (isSticky) "${(value * 100f).toInt()}% ($rawByte)" else "${(value * 100f).toInt()}%"
        canvas.drawText(readout, rect.centerX(), rect.bottom - dp(7f), pTextBold)
    }

    private fun drawHorizontalRudder(
        canvas: Canvas,
        rect: RectF,
        label: String,
        value: Float
    ) {
        pFill.color = colPanel
        canvas.drawRect(rect, pFill)

        val cx = rect.centerX()
        val halfW = rect.width() * 0.5f

        if (abs(value) > 0.02f) {
            val edgeX = cx + value * halfW
            val left = minOf(cx, edgeX)
            val right = maxOf(cx, edgeX)
            tempRect.set(left, rect.top, right, rect.bottom)
            pFill.color = colPressedFill
            canvas.drawRect(tempRect, pFill)
            draw45Hatch(canvas, tempRect, colCyan)

            pStrokeHeavy.color = colCyan
            canvas.drawLine(edgeX, rect.top, edgeX, rect.bottom, pStrokeHeavy)
        }

        // Center zero line & tick marks
        pStrokeStd.color = colAmber
        canvas.drawLine(cx, rect.top, cx, rect.bottom, pStrokeStd)

        pStrokeFine.color = colMuted
        for (i in 1..7) {
            if (i == 4) continue
            val tx = rect.left + rect.width() * (i / 8f)
            canvas.drawLine(tx, rect.top, tx, rect.top + dp(6f), pStrokeFine)
            canvas.drawLine(tx, rect.bottom - dp(6f), tx, rect.bottom, pStrokeFine)
        }

        pStrokeStd.color = if (abs(value) > 0.05f) colCyan else colMuted
        canvas.drawRect(rect, pStrokeStd)

        pTextBold.color = colInk
        pTextBold.textSize = dp(9.2f)
        pTextBold.textAlign = Paint.Align.CENTER
        val axisInt = (value.coerceIn(-1f, 1f) * 127f).roundToInt()
        canvas.drawText("$label  [$axisInt]", cx, rect.centerY() + dp(3f), pTextBold)
    }

    private fun drawAnalogStick(
        canvas: Canvas,
        center: PointF,
        radius: Float,
        vx: Float,
        vy: Float,
        label: String,
        gyroActive: Boolean
    ) {
        pFill.color = colPanel
        canvas.drawCircle(center.x, center.y, radius, pFill)

        val active = abs(vx) > 0.05f || abs(vy) > 0.05f
        val ringColor = if (gyroActive) colAmber else if (active) colCyan else colMuted
        pStrokeStd.color = ringColor
        canvas.drawCircle(center.x, center.y, radius, pStrokeStd)

        val dzRatio = (stickDeadzone + 0.12f).coerceIn(0.12f, 0.35f)
        pDash.color = colMuted
        canvas.drawCircle(center.x, center.y, radius * dzRatio, pDash)

        pStrokeFine.color = colGridMajor
        canvas.drawLine(center.x - radius, center.y, center.x + radius, center.y, pStrokeFine)
        canvas.drawLine(center.x, center.y - radius, center.x, center.y + radius, pStrokeFine)

        val tick = dp(4f)
        pStrokeFine.color = colCyan
        canvas.drawLine(center.x - radius - tick, center.y + tick, center.x - radius + tick, center.y - tick, pStrokeFine)
        canvas.drawLine(center.x + radius - tick, center.y + tick, center.x + radius + tick, center.y - tick, pStrokeFine)

        val puckR = radius * 0.28f
        val px = center.x + vx * (radius - puckR * 0.5f)
        val py = center.y + vy * (radius - puckR * 0.5f)

        if (active) {
            pStrokeFine.color = ringColor
            canvas.drawLine(center.x, center.y, px, py, pStrokeFine)
        }

        tempRect.set(px - puckR, py - puckR, px + puckR, py + puckR)
        pFill.color = if (active) (if (gyroActive) colPressedAmber else colPressedFill) else colCanvas
        canvas.drawRect(tempRect, pFill)
        if (active) draw45Hatch(canvas, tempRect, ringColor)
        pStrokeHeavy.color = ringColor
        canvas.drawRect(tempRect, pStrokeHeavy)

        pText.color = colMuted
        pText.textSize = dp(8.5f)
        pText.textAlign = Paint.Align.CENTER
        val tag = if (gyroActive) "$label [GYRO]" else label
        canvas.drawText(tag, center.x, center.y + radius + dp(11f), pText)
    }

    private fun drawDpad(canvas: Canvas, label: String) {
        val r = rDpad
        val armW = r * 0.36f

        tempRect.set(cDpad.x - r, cDpad.y - r, cDpad.x + r, cDpad.y + r)
        pStrokeFine.color = colGridMajor
        canvas.drawRect(tempRect, pStrokeFine)

        val arms = arrayOf(
            Pair(RectF(cDpad.x - armW, cDpad.y - r, cDpad.x + armW, cDpad.y - armW * 0.4f), dpadUp),
            Pair(RectF(cDpad.x - armW, cDpad.y + armW * 0.4f, cDpad.x + armW, cDpad.y + r), dpadDown),
            Pair(RectF(cDpad.x - r, cDpad.y - armW, cDpad.x - armW * 0.4f, cDpad.y + armW), dpadLeft),
            Pair(RectF(cDpad.x + armW * 0.4f, cDpad.y - armW, cDpad.x + r, cDpad.y + armW), dpadRight)
        )
        val dirLabels = arrayOf("U", "D", "L", "R")
        for (i in arms.indices) {
            val rect = arms[i].first
            val active = arms[i].second
            pFill.color = if (active) colPressedFill else colPanel
            canvas.drawRect(rect, pFill)
            if (active) {
                draw45Hatch(canvas, rect, colCyan)
                pStrokeHeavy.color = colCyan
                canvas.drawRect(rect, pStrokeHeavy)
            } else {
                pStrokeStd.color = colMuted
                canvas.drawRect(rect, pStrokeStd)
            }
            pTextBold.color = if (active) colCyan else colInk
            pTextBold.textSize = dp(9f)
            pTextBold.textAlign = Paint.Align.CENTER
            val ty = rect.centerY() - (pTextBold.descent() + pTextBold.ascent()) * 0.5f
            canvas.drawText(dirLabels[i], rect.centerX(), ty, pTextBold)
        }

        tempRect.set(cDpad.x - armW * 0.4f, cDpad.y - armW * 0.4f, cDpad.x + armW * 0.4f, cDpad.y + armW * 0.4f)
        pFill.color = colCanvas
        canvas.drawRect(tempRect, pFill)
        pStrokeFine.color = colMuted
        canvas.drawRect(tempRect, pStrokeFine)

        pText.color = colMuted
        pText.textSize = dp(8.5f)
        pText.textAlign = Paint.Align.CENTER
        canvas.drawText(label, cDpad.x, cDpad.y + r + dp(11f), pText)
    }

    private fun drawTelemetryBox(canvas: Canvas) {
        pFill.color = colPanel
        canvas.drawRect(rTelemetry, pFill)
        pStrokeStd.color = colCyan
        canvas.drawRect(rTelemetry, pStrokeStd)

        val xL = rTelemetry.left + dp(7f)
        val xR = rTelemetry.right - dp(7f)
        var y = rTelemetry.top + dp(13f)
        val lineH = dp(13f)

        pTextBold.color = colCyan
        pTextBold.textSize = dp(9f)
        pTextBold.textAlign = Paint.Align.LEFT
        canvas.drawText("TELEMETRY // 8AX-32B", xL, y, pTextBold)

        y += dp(4f)
        pStrokeFine.color = colMuted
        canvas.drawLine(rTelemetry.left, y, rTelemetry.right, y, pStrokeFine)
        y += lineH

        pText.textSize = dp(8.6f)
        drawTelRow(canvas, xL, xR, y, "LX/LY", String.format("%+.2f %+.2f", currentState.lx, currentState.ly))
        y += lineH
        drawTelRow(canvas, xL, xR, y, "RX/RY", String.format("%+.2f %+.2f", currentState.rx, currentState.ry))
        y += lineH
        drawTelRow(canvas, xL, xR, y, "THR/RUD", String.format("%3d%% %+.2f", (currentState.throttle * 100).toInt(), currentState.rudder))
        y += lineH
        drawTelRow(canvas, xL, xR, y, "LT/RT", String.format("%3d%%  %3d%%", (currentState.lt * 100).toInt(), (currentState.rt * 100).toInt()))
        y += lineH
        val hatVal = HidReportEncoder.encodeHat(dpadUp, dpadDown, dpadLeft, dpadRight)
        drawTelRow(canvas, xL, xR, y, "HAT/BTN", String.format("H:%d %08X", hatVal, currentState.buttonsMask))
        y += lineH + dp(2f)

        pText.color = colMuted
        pText.textSize = dp(7.6f)
        pText.textAlign = Paint.Align.LEFT
        canvas.drawText("RAW 13B:", xL, y, pText)
        y += dp(10f)
        pTextBold.color = colInk
        pTextBold.textSize = dp(7.2f)
        pTextBold.textAlign = Paint.Align.LEFT
        canvas.drawText(reportHex, xL, y, pTextBold)
    }

    private fun drawGyroZeroBadge(canvas: Canvas) {
        pFill.color = colPressedAmber
        canvas.drawRect(rGyroZero, pFill)
        pStrokeStd.color = colAmber
        canvas.drawRect(rGyroZero, pStrokeStd)
        pTextBold.color = colAmber
        pTextBold.textSize = dp(9f)
        pTextBold.textAlign = Paint.Align.CENTER
        val zy = rGyroZero.centerY() - (pTextBold.descent() + pTextBold.ascent()) * 0.5f
        canvas.drawText("GYRO ZERO // TAP", rGyroZero.centerX(), zy, pTextBold)
    }

    private fun drawTelRow(canvas: Canvas, xL: Float, xR: Float, y: Float, key: String, valText: String) {
        pText.color = colMuted
        pText.textAlign = Paint.Align.LEFT
        canvas.drawText(key, xL, y, pText)
        pText.color = colInk
        pText.textAlign = Paint.Align.RIGHT
        canvas.drawText(valText, xR, y, pText)
    }

    private fun drawTitleBlock(canvas: Canvas) {
        pFill.color = colPanel
        canvas.drawRect(rTitleBlock, pFill)
        pStrokeStd.color = colInk
        canvas.drawRect(rTitleBlock, pStrokeStd)

        val midY = rTitleBlock.centerY()
        pStrokeFine.color = colMuted
        canvas.drawLine(rTitleBlock.left, midY, rTitleBlock.right, midY, pStrokeFine)

        val xL = rTitleBlock.left + dp(6f)
        pTextBold.color = colInk
        pTextBold.textSize = dp(8.5f)
        pTextBold.textAlign = Paint.Align.LEFT
        canvas.drawText("DRAFTPAD // ${activeProfile.code}", xL, rTitleBlock.top + (midY - rTitleBlock.top) * 0.72f, pTextBold)

        pText.color = colMuted
        pText.textSize = dp(7.8f)
        val botY = midY + (rTitleBlock.bottom - midY) * 0.72f
        canvas.drawText(if (editMode) "EDIT MODE" else "8AX-32B", xL, botY, pText)

        pTextBold.color = colCyan
        pTextBold.textSize = dp(7.8f)
        pTextBold.textAlign = Paint.Align.RIGHT
        canvas.drawText("v${BuildConfig.VERSION_NAME}", rTitleBlock.right - dp(6f), botY, pTextBold)
    }

    private fun drawEditModeOverlay(canvas: Canvas) {
        pDash.color = colAmber
        tempRect.set(
            sheetRect.left + dp(8f),
            sheetRect.top + dp(8f),
            sheetRect.right - dp(8f),
            sheetRect.bottom - dp(8f)
        )
        canvas.drawRect(tempRect, pDash)

        val id = selectedControl
        if (id == null) {
            pTextBold.color = colAmber
            pTextBold.textSize = dp(11f)
            pTextBold.textAlign = Paint.Align.CENTER
            canvas.drawText("TAŞIMAK / BOYUTLANDIRMAK İÇİN BİR KONTROLE DOKUNUN", sheetRect.centerX(), sheetRect.top + dp(24f), pTextBold)
            return
        }

        val item = layoutItems[id] ?: return
        val rect = controlRects[id] ?: return
        val pad = dp(6f)
        tempRect.set(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad)

        pStrokeFine.color = 0x55F59E0B
        canvas.drawLine(sheetRect.left, rect.centerY(), sheetRect.right, rect.centerY(), pStrokeFine)
        canvas.drawLine(rect.centerX(), sheetRect.top, rect.centerX(), sheetRect.bottom, pStrokeFine)

        pDash.color = colAmber
        canvas.drawRect(tempRect, pDash)

        val bLen = dp(10f)
        pStrokeHeavy.color = colAmber
        canvas.drawLine(tempRect.left, tempRect.top, tempRect.left + bLen, tempRect.top, pStrokeHeavy)
        canvas.drawLine(tempRect.left, tempRect.top, tempRect.left, tempRect.top + bLen, pStrokeHeavy)
        canvas.drawLine(tempRect.right - bLen, tempRect.top, tempRect.right, tempRect.top, pStrokeHeavy)
        canvas.drawLine(tempRect.right, tempRect.top, tempRect.right, tempRect.top + bLen, pStrokeHeavy)
        canvas.drawLine(tempRect.left, tempRect.bottom - bLen, tempRect.left, tempRect.bottom, pStrokeHeavy)
        canvas.drawLine(tempRect.left, tempRect.bottom, tempRect.left + bLen, tempRect.bottom, pStrokeHeavy)
        canvas.drawLine(tempRect.right - bLen, tempRect.bottom, tempRect.right, tempRect.bottom, pStrokeHeavy)
        canvas.drawLine(tempRect.right, tempRect.bottom - bLen, tempRect.right, tempRect.bottom, pStrokeHeavy)

        val readout = String.format(
            "%s  X:%d%% Y:%d%% B:%.2f E:%.2f",
            ProfileLayouts.labelFor(activeProfile, id),
            (item.cx * 100f).roundToInt(),
            (item.cy * 100f).roundToInt(),
            item.scale,
            item.aspect
        )
        pTextBold.textSize = dp(9f)
        pTextBold.textAlign = Paint.Align.CENTER
        val tagW = pTextBold.measureText(readout) + dp(12f)
        val tagY = if (tempRect.top > sheetRect.top + dp(28f)) tempRect.top - dp(18f) else tempRect.bottom + dp(6f)
        val tagRect = RectF(
            (tempRect.centerX() - tagW * 0.5f).coerceIn(sheetRect.left + dp(4f), sheetRect.right - tagW - dp(4f)),
            tagY,
            0f,
            tagY + dp(15f)
        )
        tagRect.right = tagRect.left + tagW
        pFill.color = colCanvas
        canvas.drawRect(tagRect, pFill)
        pStrokeStd.color = colAmber
        canvas.drawRect(tagRect, pStrokeStd)
        pTextBold.color = colAmber
        val ty = tagRect.centerY() - (pTextBold.descent() + pTextBold.ascent()) * 0.5f
        canvas.drawText(readout, tagRect.centerX(), ty, pTextBold)
    }

    private fun draw45Hatch(canvas: Canvas, rect: RectF, color: Int) {
        canvas.save()
        canvas.clipRect(rect)
        hatchPath.reset()
        val step = dp(6f)
        val h = rect.height()
        var x = rect.left - h
        while (x < rect.right + h) {
            hatchPath.moveTo(x, rect.bottom)
            hatchPath.lineTo(x + h, rect.top)
            x += step
        }
        pStrokeFine.color = (color and 0x00FFFFFF) or 0x44000000
        canvas.drawPath(hatchPath, pStrokeFine)
        canvas.restore()
    }

    private fun isBitPressed(bit: Int): Boolean = (currentState.buttonsMask and (1 shl bit)) != 0
}
