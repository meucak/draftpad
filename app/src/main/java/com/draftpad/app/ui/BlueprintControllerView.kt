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
import com.draftpad.app.hid.GamepadState
import com.draftpad.app.hid.HidDescriptor
import com.draftpad.app.hid.HidReportEncoder
import kotlin.math.abs
import kotlin.math.hypot

class BlueprintControllerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class ControlId {
        L1, L2,
        R1, R2,
        LEFT_STICK, RIGHT_STICK,
        DPAD,
        BTN_A, BTN_B, BTN_X, BTN_Y,
        BTN_SELECT, BTN_START,
        GYRO_ZERO
    }

    var onStateChanged: ((GamepadState) -> Unit)? = null
    var onGyroRecenterRequested: (() -> Unit)? = null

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
    private val colHatch = 0x1EEAF4FC
    private val colPressedFill = 0x2438BDF8
    private val colPressedAmber = 0x29F59E0B

    // Pre-allocated Paints (zero allocation in onDraw)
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
        strokeWidth = dp(0.8f)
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

    // Geometry rects & centers computed in onSizeChanged
    private val sheetRect = RectF()
    private val rL1 = RectF()
    private val rL2 = RectF()
    private val rR1 = RectF()
    private val rR2 = RectF()
    private val rSelect = RectF()
    private val rStart = RectF()
    private val rTelemetry = RectF()
    private val rTitleBlock = RectF()
    private val rGyroZero = RectF()

    private val cLeftStick = PointF()
    private var rLeftStick = 0f
    private val cRightStick = PointF()
    private var rRightStick = 0f
    private val cDpad = PointF()
    private var rDpad = 0f

    private val rBtnA = RectF()
    private val rBtnB = RectF()
    private val rBtnX = RectF()
    private val rBtnY = RectF()

    private val tempRect = RectF()
    private val hatchPath = Path()

    // Active pointer map
    private data class PointerTarget(
        val control: ControlId,
        val anchorX: Float,
        val anchorY: Float
    )

    private val activePointers = HashMap<Int, PointerTarget>(8)

    // Touch-derived control state
    private var touchLx = 0f
    private var touchLy = 0f
    private var touchRx = 0f
    private var touchRy = 0f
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
    private var reportHex = "00 00 08 00 00 00 00 00 00"

    // Track extreme slider haptics
    private var ltExtremeHit = false
    private var rtExtremeHit = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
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
        val next = if (pressed) externalButtonsMask or (1 shl bit) else externalButtonsMask and (1 shl bit).inv()
        if (next != externalButtonsMask) {
            externalButtonsMask = next
            rebuildAndEmitState()
            invalidate()
        }
    }

    fun getCurrentState(): GamepadState = currentState

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val pad = dp(14f)
        val fw = w.toFloat()
        val fh = h.toFloat()
        sheetRect.set(pad, pad, fw - pad * 0.5f, fh - pad * 0.5f)

        val sw = sheetRect.width()
        val sh = sheetRect.height()
        val ox = sheetRect.left
        val oy = sheetRect.top

        // Far-left L1 & L2 analog drafting slider
        rL1.set(ox + sw * 0.015f, oy + sh * 0.04f, ox + sw * 0.115f, oy + sh * 0.20f)
        rL2.set(ox + sw * 0.015f, oy + sh * 0.24f, ox + sw * 0.115f, oy + sh * 0.94f)

        // Far-right R1 & R2 analog drafting slider
        rR1.set(ox + sw * 0.885f, oy + sh * 0.04f, ox + sw * 0.985f, oy + sh * 0.20f)
        rR2.set(ox + sw * 0.885f, oy + sh * 0.24f, ox + sw * 0.985f, oy + sh * 0.94f)

        // Left Stick (upper-left) & D-Pad (lower-left)
        cLeftStick.set(ox + sw * 0.225f, oy + sh * 0.37f)
        rLeftStick = minOf(sw * 0.095f, sh * 0.28f)

        cDpad.set(ox + sw * 0.345f, oy + sh * 0.75f)
        rDpad = minOf(sw * 0.068f, sh * 0.20f)

        // Right Stick (lower-right) & A/B/X/Y diamond (upper-right)
        cRightStick.set(ox + sw * 0.655f, oy + sh * 0.75f)
        rRightStick = minOf(sw * 0.072f, sh * 0.21f)

        val diamondCx = ox + sw * 0.775f
        val diamondCy = oy + sh * 0.37f
        val diamondSpread = minOf(sw * 0.062f, sh * 0.185f)
        val btnHalf = minOf(sw * 0.032f, sh * 0.095f)
        rBtnY.set(diamondCx - btnHalf, diamondCy - diamondSpread - btnHalf, diamondCx + btnHalf, diamondCy - diamondSpread + btnHalf)
        rBtnA.set(diamondCx - btnHalf, diamondCy + diamondSpread - btnHalf, diamondCx + btnHalf, diamondCy + diamondSpread + btnHalf)
        rBtnX.set(diamondCx - diamondSpread - btnHalf, diamondCy - btnHalf, diamondCx - diamondSpread + btnHalf, diamondCy + btnHalf)
        rBtnB.set(diamondCx + diamondSpread - btnHalf, diamondCy - btnHalf, diamondCx + diamondSpread + btnHalf, diamondCy + btnHalf)

        // Center column: SELECT, START, Telemetry Box, Title Block
        rSelect.set(ox + sw * 0.425f, oy + sh * 0.04f, ox + sw * 0.495f, oy + sh * 0.16f)
        rStart.set(ox + sw * 0.505f, oy + sh * 0.04f, ox + sw * 0.575f, oy + sh * 0.16f)
        rTelemetry.set(ox + sw * 0.425f, oy + sh * 0.19f, ox + sw * 0.575f, oy + sh * 0.71f)
        rTitleBlock.set(ox + sw * 0.425f, oy + sh * 0.74f, ox + sw * 0.575f, oy + sh * 0.96f)
        rGyroZero.set(rTelemetry.left + dp(6f), rTelemetry.bottom - dp(26f), rTelemetry.right - dp(6f), rTelemetry.bottom - dp(5f))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(idx)
                val y = event.getY(idx)
                val hit = hitTest(x, y)
                if (hit != null) {
                    if (hit == ControlId.GYRO_ZERO) {
                        tickHaptic()
                        onGyroRecenterRequested?.invoke()
                        return true
                    }
                    // Floating stick origin: anchor at touch point clamped slightly inside outer zone
                    val anchorX = if (hit == ControlId.LEFT_STICK) cLeftStick.x else if (hit == ControlId.RIGHT_STICK) cRightStick.x else x
                    val anchorY = if (hit == ControlId.LEFT_STICK) cLeftStick.y else if (hit == ControlId.RIGHT_STICK) cRightStick.y else y
                    activePointers[pid] = PointerTarget(hit, anchorX, anchorY)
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
                    if (isButtonControl(removed.control)) {
                        tickHaptic()
                    }
                    recomputeTouchInputs(event, skipPointerId = pid)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun isButtonControl(id: ControlId): Boolean = when (id) {
        ControlId.L1, ControlId.R1,
        ControlId.BTN_A, ControlId.BTN_B, ControlId.BTN_X, ControlId.BTN_Y,
        ControlId.BTN_SELECT, ControlId.BTN_START -> true
        else -> false
    }

    private fun hitTest(x: Float, y: Float): ControlId? {
        if (gyroEnabled && rGyroZero.contains(x, y)) return ControlId.GYRO_ZERO
        if (rL1.contains(x, y)) return ControlId.L1
        if (rL2.contains(x, y)) return ControlId.L2
        if (rR1.contains(x, y)) return ControlId.R1
        if (rR2.contains(x, y)) return ControlId.R2
        if (rSelect.contains(x, y)) return ControlId.BTN_SELECT
        if (rStart.contains(x, y)) return ControlId.BTN_START
        if (rBtnA.contains(x, y)) return ControlId.BTN_A
        if (rBtnB.contains(x, y)) return ControlId.BTN_B
        if (rBtnX.contains(x, y)) return ControlId.BTN_X
        if (rBtnY.contains(x, y)) return ControlId.BTN_Y

        if (hypot(x - cLeftStick.x, y - cLeftStick.y) <= rLeftStick * 1.25f) return ControlId.LEFT_STICK
        if (hypot(x - cRightStick.x, y - cRightStick.y) <= rRightStick * 1.25f) return ControlId.RIGHT_STICK
        if (hypot(x - cDpad.x, y - cDpad.y) <= rDpad * 1.20f) return ControlId.DPAD
        return null
    }

    private fun recomputeTouchInputs(event: MotionEvent, skipPointerId: Int = -1) {
        var nextLx = 0f
        var nextLy = 0f
        var nextRx = 0f
        var nextRy = 0f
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
            val target = activePointers[pid] ?: continue
            val x = event.getX(i)
            val y = event.getY(i)

            when (target.control) {
                ControlId.L1 -> nextMask = nextMask or (1 shl HidDescriptor.BTN_L1)
                ControlId.R1 -> nextMask = nextMask or (1 shl HidDescriptor.BTN_R1)
                ControlId.BTN_A -> nextMask = nextMask or (1 shl HidDescriptor.BTN_A)
                ControlId.BTN_B -> nextMask = nextMask or (1 shl HidDescriptor.BTN_B)
                ControlId.BTN_X -> nextMask = nextMask or (1 shl HidDescriptor.BTN_X)
                ControlId.BTN_Y -> nextMask = nextMask or (1 shl HidDescriptor.BTN_Y)
                ControlId.BTN_SELECT -> nextMask = nextMask or (1 shl HidDescriptor.BTN_SELECT)
                ControlId.BTN_START -> nextMask = nextMask or (1 shl HidDescriptor.BTN_START)

                ControlId.L2 -> {
                    val v = ((rL2.bottom - y) / rL2.height()).coerceIn(0f, 1f)
                    if (v > nextLt) nextLt = v
                }

                ControlId.R2 -> {
                    val v = ((rR2.bottom - y) / rR2.height()).coerceIn(0f, 1f)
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

                ControlId.GYRO_ZERO -> Unit
            }
        }

        if (nextLt >= 0.98f && !ltExtremeHit) {
            ltExtremeHit = true
            tickHaptic()
        } else if (nextLt < 0.92f) {
            ltExtremeHit = false
        }

        if (nextRt >= 0.98f && !rtExtremeHit) {
            rtExtremeHit = true
            tickHaptic()
        } else if (nextRt < 0.92f) {
            rtExtremeHit = false
        }

        touchLx = nextLx
        touchLy = nextLy
        touchRx = nextRx
        touchRy = nextRy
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
            lt = ltVal,
            rt = rtVal,
            dpadUp = dpadUp,
            dpadDown = dpadDown,
            dpadLeft = dpadLeft,
            dpadRight = dpadRight,
            buttonsMask = combinedMask
        )
        currentState = next
        HidReportEncoder.encode(next, reportBuf)
        reportHex = HidReportEncoder.formatHex(reportBuf)
        onStateChanged?.invoke(next)
    }

    private fun tickHaptic() {
        performHapticFeedback(
            HapticFeedbackConstants.CLOCK_TICK,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Cyanotype Blueprint Base & Dual-Scale Millimeter Grid
        canvas.drawColor(colCanvas)
        drawDraftingGrid(canvas, w, h)
        drawSheetFrameAndIndices(canvas)

        // 2. Shoulder Bumpers (L1/R1) & Analog Triggers (L2/R2)
        drawBlueprintButton(canvas, rL1, "L1", isBitPressed(HidDescriptor.BTN_L1), callout = "1", isAmber = false)
        drawBlueprintButton(canvas, rR1, "R1", isBitPressed(HidDescriptor.BTN_R1), callout = "2", isAmber = false)
        drawAnalogTriggerSlider(canvas, rL2, "L2 // BRK", ltVal, callout = "3")
        drawAnalogTriggerSlider(canvas, rR2, "R2 // ACC", rtVal, callout = "4")

        // 3. Analog Sticks
        val displayLx = currentState.lx
        drawAnalogStick(canvas, cLeftStick, rLeftStick, displayLx, touchLy, "L-STK", "5", gyroActive = gyroEnabled && abs(touchLx) < 0.12f)
        drawAnalogStick(canvas, cRightStick, rRightStick, touchRx, touchRy, "R-STK", "6", gyroActive = false)

        // 4. 8-Way Hat D-Pad
        drawDpad(canvas)

        // 5. Face Buttons (A / B / X / Y)
        drawBlueprintButton(canvas, rBtnY, "Y", isBitPressed(HidDescriptor.BTN_Y), callout = null, isAmber = false)
        drawBlueprintButton(canvas, rBtnA, "A", isBitPressed(HidDescriptor.BTN_A), callout = null, isAmber = false)
        drawBlueprintButton(canvas, rBtnX, "X", isBitPressed(HidDescriptor.BTN_X), callout = null, isAmber = false)
        drawBlueprintButton(canvas, rBtnB, "B", isBitPressed(HidDescriptor.BTN_B), callout = null, isAmber = true)
        drawCalloutBadge(canvas, rBtnY.right + dp(6f), rBtnY.top + dp(2f), "7")

        // 6. Center SELECT / START, Live HID Telemetry, & Architectural Title Block
        drawBlueprintButton(canvas, rSelect, "SEL", isBitPressed(HidDescriptor.BTN_SELECT), callout = null, isAmber = false)
        drawBlueprintButton(canvas, rStart, "STR", isBitPressed(HidDescriptor.BTN_START), callout = null, isAmber = false)
        drawTelemetryBox(canvas)
        drawTitleBlock(canvas)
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
        // Outer 2.5dp heavy ISO border
        pStrokeHeavy.color = colInk
        canvas.drawRect(sheetRect, pStrokeHeavy)

        // Inner hairline rule 3dp inset
        tempRect.set(
            sheetRect.left + dp(3f),
            sheetRect.top + dp(3f),
            sheetRect.right - dp(3f),
            sheetRect.bottom - dp(3f)
        )
        pStrokeFine.color = colMuted
        canvas.drawRect(tempRect, pStrokeFine)

        // Coordinate indices A-F along top margin, 1-4 along left margin
        pText.color = colMuted
        pText.textSize = dp(8.5f)
        pText.textAlign = Paint.Align.CENTER
        val cols = arrayOf("A", "B", "C", "D", "E", "F")
        val colStep = sheetRect.width() / cols.size
        for (i in cols.indices) {
            val cx = sheetRect.left + colStep * (i + 0.5f)
            canvas.drawText(cols[i], cx, sheetRect.top - dp(4f), pText)
        }
        val rows = arrayOf("1", "2", "3", "4")
        val rowStep = sheetRect.height() / rows.size
        pText.textAlign = Paint.Align.RIGHT
        for (i in rows.indices) {
            val ry = sheetRect.top + rowStep * (i + 0.5f) + dp(3f)
            canvas.drawText(rows[i], sheetRect.left - dp(4f), ry, pText)
        }
    }

    private fun drawBlueprintButton(
        canvas: Canvas,
        rect: RectF,
        label: String,
        pressed: Boolean,
        callout: String?,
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

        // Corner crosshair ticks
        val tick = dp(4f)
        pStrokeFine.color = accent
        canvas.drawLine(rect.left, rect.top + tick, rect.left + tick, rect.top, pStrokeFine)
        canvas.drawLine(rect.right - tick, rect.bottom, rect.right, rect.bottom - tick, pStrokeFine)

        pTextBold.color = if (pressed) accent else colInk
        pTextBold.textSize = minOf(rect.height() * 0.36f, dp(15f))
        pTextBold.textAlign = Paint.Align.CENTER
        val textY = rect.centerY() - (pTextBold.descent() + pTextBold.ascent()) * 0.5f
        canvas.drawText(label, rect.centerX(), textY, pTextBold)

        if (callout != null) {
            drawCalloutBadge(canvas, rect.right - dp(2f), rect.top + dp(2f), callout)
        }
    }

    private fun drawAnalogTriggerSlider(
        canvas: Canvas,
        rect: RectF,
        label: String,
        value: Float,
        callout: String
    ) {
        // Panel background
        pFill.color = colPanel
        canvas.drawRect(rect, pFill)

        // Active fill from bottom up
        if (value > 0.01f) {
            val fillTop = rect.bottom - rect.height() * value
            tempRect.set(rect.left, fillTop, rect.right, rect.bottom)
            pFill.color = colPressedAmber
            canvas.drawRect(tempRect, pFill)
            draw45Hatch(canvas, tempRect, colAmber)

            // Active level indicator line
            pStrokeHeavy.color = colAmber
            canvas.drawLine(rect.left, fillTop, rect.right, fillTop, pStrokeHeavy)
        }

        // Scale ticks (10% steps)
        pStrokeFine.color = colMuted
        for (i in 1..9) {
            val ty = rect.bottom - rect.height() * (i / 10f)
            val tickLen = if (i == 5) rect.width() * 0.35f else rect.width() * 0.18f
            canvas.drawLine(rect.left, ty, rect.left + tickLen, ty, pStrokeFine)
            canvas.drawLine(rect.right - tickLen, ty, rect.right, ty, pStrokeFine)
        }

        // Border
        pStrokeStd.color = if (value > 0.05f) colAmber else colCyan
        canvas.drawRect(rect, pStrokeStd)

        // Label & live percentage
        pTextBold.color = colInk
        pTextBold.textSize = dp(9.5f)
        pTextBold.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), rect.top + dp(14f), pTextBold)

        pTextBold.color = if (value > 0.05f) colAmber else colMuted
        pTextBold.textSize = dp(11f)
        canvas.drawText("${(value * 100f).toInt()}%", rect.centerX(), rect.bottom - dp(8f), pTextBold)

        drawCalloutBadge(canvas, rect.right - dp(2f), rect.top + dp(2f), callout)
    }

    private fun drawAnalogStick(
        canvas: Canvas,
        center: PointF,
        radius: Float,
        vx: Float,
        vy: Float,
        label: String,
        callout: String,
        gyroActive: Boolean
    ) {
        // Outer drafting ring & subtle fill
        pFill.color = colPanel
        canvas.drawCircle(center.x, center.y, radius, pFill)

        val active = abs(vx) > 0.05f || abs(vy) > 0.05f
        val ringColor = if (gyroActive) colAmber else if (active) colCyan else colMuted
        pStrokeStd.color = ringColor
        canvas.drawCircle(center.x, center.y, radius, pStrokeStd)

        // Deadzone dashed inner circle
        pDash.color = colMuted
        canvas.drawCircle(center.x, center.y, radius * 0.18f, pDash)

        // Crosshair axes
        pStrokeFine.color = colGridMajor
        canvas.drawLine(center.x - radius, center.y, center.x + radius, center.y, pStrokeFine)
        canvas.drawLine(center.x, center.y - radius, center.x, center.y + radius, pStrokeFine)

        // 45° dimension slash ticks on outer boundary
        val tick = dp(4f)
        pStrokeFine.color = colCyan
        canvas.drawLine(center.x - radius - tick, center.y + tick, center.x - radius + tick, center.y - tick, pStrokeFine)
        canvas.drawLine(center.x + radius - tick, center.y + tick, center.x + radius + tick, center.y - tick, pStrokeFine)

        // Puck position
        val puckR = radius * 0.28f
        val px = center.x + vx * (radius - puckR * 0.5f)
        val py = center.y + vy * (radius - puckR * 0.5f)

        // Leader line from center to puck
        if (active) {
            pStrokeFine.color = ringColor
            canvas.drawLine(center.x, center.y, px, py, pStrokeFine)
        }

        // Sharp square drafting puck (0dp S12 aesthetic)
        tempRect.set(px - puckR, py - puckR, px + puckR, py + puckR)
        pFill.color = if (active) (if (gyroActive) colPressedAmber else colPressedFill) else colCanvas
        canvas.drawRect(tempRect, pFill)
        if (active) draw45Hatch(canvas, tempRect, ringColor)
        pStrokeHeavy.color = ringColor
        canvas.drawRect(tempRect, pStrokeHeavy)

        // Label & live values below ring
        pText.color = colMuted
        pText.textSize = dp(9f)
        pText.textAlign = Paint.Align.CENTER
        val tag = if (gyroActive) "$label [GYRO]" else label
        canvas.drawText(tag, center.x, center.y + radius + dp(12f), pText)

        drawCalloutBadge(canvas, center.x + radius * 0.78f, center.y - radius * 0.78f, callout)
    }

    private fun drawDpad(canvas: Canvas) {
        val r = rDpad
        val armW = r * 0.36f

        // Base square outline
        tempRect.set(cDpad.x - r, cDpad.y - r, cDpad.x + r, cDpad.y + r)
        pStrokeFine.color = colGridMajor
        canvas.drawRect(tempRect, pStrokeFine)

        // 4 directional rectangular arms (0dp sharp)
        val arms = arrayOf(
            Pair(RectF(cDpad.x - armW, cDpad.y - r, cDpad.x + armW, cDpad.y - armW * 0.4f), dpadUp),
            Pair(RectF(cDpad.x - armW, cDpad.y + armW * 0.4f, cDpad.x + armW, cDpad.y + r), dpadDown),
            Pair(RectF(cDpad.x - r, cDpad.y - armW, cDpad.x - armW * 0.4f, cDpad.y + armW), dpadLeft),
            Pair(RectF(cDpad.x + armW * 0.4f, cDpad.y - armW, cDpad.x + r, cDpad.y + armW), dpadRight)
        )
        val labels = arrayOf("U", "D", "L", "R")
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
            canvas.drawText(labels[i], rect.centerX(), ty, pTextBold)
        }

        // Center hub
        tempRect.set(cDpad.x - armW * 0.4f, cDpad.y - armW * 0.4f, cDpad.x + armW * 0.4f, cDpad.y + armW * 0.4f)
        pFill.color = colCanvas
        canvas.drawRect(tempRect, pFill)
        pStrokeFine.color = colMuted
        canvas.drawRect(tempRect, pStrokeFine)

        pText.color = colMuted
        pText.textSize = dp(8.5f)
        pText.textAlign = Paint.Align.CENTER
        canvas.drawText("HAT-8", cDpad.x, cDpad.y + r + dp(11f), pText)

        drawCalloutBadge(canvas, cDpad.x + r, cDpad.y - r, "8")
    }

    private fun drawTelemetryBox(canvas: Canvas) {
        pFill.color = colPanel
        canvas.drawRect(rTelemetry, pFill)
        pStrokeStd.color = colCyan
        canvas.drawRect(rTelemetry, pStrokeStd)

        val xL = rTelemetry.left + dp(7f)
        val xR = rTelemetry.right - dp(7f)
        var y = rTelemetry.top + dp(13f)
        val lineH = dp(13.5f)

        pTextBold.color = colCyan
        pTextBold.textSize = dp(9.5f)
        pTextBold.textAlign = Paint.Align.LEFT
        canvas.drawText("TELEMETRY // HID-RPT#1", xL, y, pTextBold)

        y += dp(4f)
        pStrokeFine.color = colMuted
        canvas.drawLine(rTelemetry.left, y, rTelemetry.right, y, pStrokeFine)
        y += lineH

        pText.textSize = dp(9.2f)
        drawTelRow(canvas, xL, xR, y, "LX/LY", String.format("%+.2f %+.2f", currentState.lx, currentState.ly))
        y += lineH
        drawTelRow(canvas, xL, xR, y, "RX/RY", String.format("%+.2f %+.2f", currentState.rx, currentState.ry))
        y += lineH
        drawTelRow(canvas, xL, xR, y, "LT/RT", String.format("%3d%%  %3d%%", (currentState.lt * 100).toInt(), (currentState.rt * 100).toInt()))
        y += lineH
        val hatVal = HidReportEncoder.encodeHat(dpadUp, dpadDown, dpadLeft, dpadRight)
        drawTelRow(canvas, xL, xR, y, "HAT/M", String.format("H:%d 0x%04X", hatVal, currentState.buttonsMask))
        y += lineH + dp(2f)

        pText.color = colMuted
        pText.textSize = dp(8f)
        pText.textAlign = Paint.Align.LEFT
        canvas.drawText("RAW 9B:", xL, y, pText)
        y += dp(11f)
        pTextBold.color = colInk
        pTextBold.textSize = dp(8.2f)
        pTextBold.textAlign = Paint.Align.LEFT
        canvas.drawText(reportHex, xL, y, pTextBold)

        // Tap-to-zero badge when Gyro is enabled
        if (gyroEnabled) {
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
        pStrokeHeavy.color = colInk
        canvas.drawRect(rTitleBlock, pStrokeHeavy)

        val midY = rTitleBlock.centerY()
        pStrokeFine.color = colMuted
        canvas.drawLine(rTitleBlock.left, midY, rTitleBlock.right, midY, pStrokeFine)
        val midX = rTitleBlock.left + rTitleBlock.width() * 0.58f
        canvas.drawLine(midX, midY, midX, rTitleBlock.bottom, pStrokeFine)

        val xL = rTitleBlock.left + dp(6f)
        pTextBold.color = colInk
        pTextBold.textSize = dp(9f)
        pTextBold.textAlign = Paint.Align.LEFT
        canvas.drawText("DRAFTPAD // HID-01", xL, rTitleBlock.top + (midY - rTitleBlock.top) * 0.68f, pTextBold)

        pText.color = colMuted
        pText.textSize = dp(8f)
        val botTextY = midY + (rTitleBlock.bottom - midY) * 0.68f
        canvas.drawText("SCALE 1:1", xL, botTextY, pText)

        pTextBold.color = colCyan
        pTextBold.textSize = dp(8f)
        pTextBold.textAlign = Paint.Align.RIGHT
        canvas.drawText("REV ${BuildConfig.VERSION_NAME}", rTitleBlock.right - dp(6f), botTextY, pTextBold)
    }

    private fun drawCalloutBadge(canvas: Canvas, cx: Float, cy: Float, text: String) {
        val r = dp(7.5f)
        pFill.color = colCanvas
        canvas.drawCircle(cx, cy, r, pFill)
        pStrokeFine.color = colCyan
        canvas.drawCircle(cx, cy, r, pStrokeFine)
        pTextBold.color = colCyan
        pTextBold.textSize = dp(8f)
        pTextBold.textAlign = Paint.Align.CENTER
        val ty = cy - (pTextBold.descent() + pTextBold.ascent()) * 0.5f
        canvas.drawText(text, cx, ty, pTextBold)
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
