package com.draftpad.app.hid

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

class GyroSteerFilter(
    private val maxAngleDeg: Float = 35f,
    private val deadzoneDeg: Float = 2.5f,
    private val alpha: Float = 0.35f
) {
    private var zeroAngleDeg: Float = 0f
    private var hasZero: Boolean = false
    private var lastRawAngleDeg: Float = 0f
    private var smoothedOutput: Float = 0f

    fun reset() {
        zeroAngleDeg = 0f
        hasZero = false
        lastRawAngleDeg = 0f
        smoothedOutput = 0f
    }

    fun recenter() {
        zeroAngleDeg = lastRawAngleDeg
        hasZero = true
        smoothedOutput = 0f
    }

    /**
     * Converts a device rotation vector quaternion (x, y, z, w) in landscape orientation
     * to a normalized steering value in [-1f, 1f].
     */
    fun updateFromQuaternion(qx: Float, qy: Float, qz: Float, qw: Float): Float {
        val norm = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        if (norm < 1e-6f) return smoothedOutput
        val x = qx / norm
        val y = qy / norm
        val z = qz / norm
        val w = qw / norm

        // Pitch around X-axis in phone portrait coordinates corresponds to steering tilt when held in landscape
        val sinP = (2f * (w * x + y * z)).coerceIn(-1f, 1f)
        val pitchRad = asin(sinP)
        // Also compute roll for robustness if pitch approaches gimbal lock
        val sinR = 2f * (w * y - z * x)
        val cosR = 1f - 2f * (x * x + y * y)
        val rollRad = atan2(sinR, cosR)
        val angleDeg = Math.toDegrees(pitchRad.toDouble()).toFloat()
        if (angleDeg.isNaN() || rollRad.isNaN()) return smoothedOutput
        return updateFromTiltDeg(angleDeg)
    }

    fun updateFromTiltDeg(angleDeg: Float): Float {
        lastRawAngleDeg = angleDeg
        if (!hasZero) {
            zeroAngleDeg = angleDeg
            hasZero = true
        }
        val delta = angleDeg - zeroAngleDeg
        val mag = abs(delta)
        val target = if (mag <= deadzoneDeg) {
            0f
        } else {
            val activeRange = (maxAngleDeg - deadzoneDeg).coerceAtLeast(1f)
            val scaled = ((mag - deadzoneDeg) / activeRange).coerceIn(0f, 1f)
            if (delta >= 0f) scaled else -scaled
        }
        smoothedOutput += alpha * (target - smoothedOutput)
        if (abs(smoothedOutput) < 0.005f && target == 0f) {
            smoothedOutput = 0f
        }
        return smoothedOutput.coerceIn(-1f, 1f)
    }
}
