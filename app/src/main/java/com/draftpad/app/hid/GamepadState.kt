package com.draftpad.app.hid

import kotlin.math.abs
import kotlin.math.roundToInt

data class GamepadState(
    val lx: Float = 0f,
    val ly: Float = 0f,
    val rx: Float = 0f,
    val ry: Float = 0f,
    val lt: Float = 0f,
    val rt: Float = 0f,
    val dpadUp: Boolean = false,
    val dpadDown: Boolean = false,
    val dpadLeft: Boolean = false,
    val dpadRight: Boolean = false,
    val buttonsMask: Int = 0
) {
    fun withButton(bit: Int, pressed: Boolean): GamepadState {
        val nextMask = if (pressed) buttonsMask or (1 shl bit) else buttonsMask and (1 shl bit).inv()
        return copy(buttonsMask = nextMask)
    }
}

object HidReportEncoder {

    const val HAT_N = 0
    const val HAT_NE = 1
    const val HAT_E = 2
    const val HAT_SE = 3
    const val HAT_S = 4
    const val HAT_SW = 5
    const val HAT_W = 6
    const val HAT_NW = 7
    const val HAT_NEUTRAL = 8

    fun encode(state: GamepadState, out: ByteArray, stickDeadzone: Float = 0.06f) {
        require(out.size >= HidDescriptor.REPORT_SIZE_BYTES) {
            "Output buffer must be at least ${HidDescriptor.REPORT_SIZE_BYTES} bytes"
        }

        var mask = state.buttonsMask
        if (state.lt >= 0.15f) mask = mask or (1 shl HidDescriptor.BTN_L2)
        if (state.rt >= 0.15f) mask = mask or (1 shl HidDescriptor.BTN_R2)

        out[0] = (mask and 0xFF).toByte()
        out[1] = ((mask ushr 8) and 0xFF).toByte()
        out[2] = encodeHat(state.dpadUp, state.dpadDown, state.dpadLeft, state.dpadRight).toByte()
        out[3] = encodeAxis(state.lx, stickDeadzone)
        out[4] = encodeAxis(state.ly, stickDeadzone)
        out[5] = encodeAxis(state.rx, stickDeadzone)
        out[6] = encodeAxis(state.ry, stickDeadzone)
        out[7] = encodeTrigger(state.lt)
        out[8] = encodeTrigger(state.rt)
    }

    fun encodeHat(up: Boolean, down: Boolean, left: Boolean, right: Boolean): Int {
        val dy = (if (down) 1 else 0) - (if (up) 1 else 0)
        val dx = (if (right) 1 else 0) - (if (left) 1 else 0)
        return when {
            dx == 0 && dy < 0 -> HAT_N
            dx > 0 && dy < 0 -> HAT_NE
            dx > 0 && dy == 0 -> HAT_E
            dx > 0 && dy > 0 -> HAT_SE
            dx == 0 && dy > 0 -> HAT_S
            dx < 0 && dy > 0 -> HAT_SW
            dx < 0 && dy == 0 -> HAT_W
            dx < 0 && dy < 0 -> HAT_NW
            else -> HAT_NEUTRAL
        }
    }

    fun encodeAxis(raw: Float, deadzone: Float = 0.06f): Byte {
        val clamped = raw.coerceIn(-1f, 1f)
        val mag = abs(clamped)
        if (mag <= deadzone) return 0
        val dz = deadzone.coerceIn(0f, 0.9f)
        val rescaled = ((mag - dz) / (1f - dz)).coerceIn(0f, 1f)
        val signed = if (clamped >= 0f) rescaled else -rescaled
        return (signed * 127f).roundToInt().coerceIn(-127, 127).toByte()
    }

    fun encodeTrigger(raw: Float): Byte {
        val clamped = raw.coerceIn(0f, 1f)
        return (clamped * 255f).roundToInt().coerceIn(0, 255).toByte()
    }

    fun formatHex(bytes: ByteArray, length: Int = HidDescriptor.REPORT_SIZE_BYTES): String {
        val limit = minOf(length, bytes.size)
        val sb = StringBuilder(limit * 3)
        for (i in 0 until limit) {
            if (i > 0) sb.append(' ')
            val v = bytes[i].toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX_DIGITS = "0123456789ABCDEF"
}
