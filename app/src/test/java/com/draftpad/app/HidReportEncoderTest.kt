package com.draftpad.app.hid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HidReportEncoderTest {

    @Test
    fun descriptorContainsGlobalResetAfterHatSwitch() {
        val desc = HidDescriptor.GAMEPAD_DESCRIPTOR
        // Verify global physical min=0, physical max=0, unit=0 sequence exists (0x35 0x00 0x45 0x00 0x65 0x00)
        val resetSeq = byteArrayOf(0x35, 0x00, 0x45, 0x00, 0x65, 0x00)
        var found = false
        for (i in 0..(desc.size - resetSeq.size)) {
            if ((0 until resetSeq.size).all { desc[i + it] == resetSeq[it] }) {
                found = true
                break
            }
        }
        assertTrue("Descriptor must reset Physical Min/Max and Unit before stick axes", found)
    }

    @Test
    fun neutralStateEncodesCleanly() {
        val out = ByteArray(HidDescriptor.REPORT_SIZE_BYTES)
        HidReportEncoder.encode(GamepadState(), out)
        assertEquals(0, out[0].toInt() and 0xFF)
        assertEquals(0, out[1].toInt() and 0xFF)
        assertEquals(HidReportEncoder.HAT_NEUTRAL, out[2].toInt() and 0xFF)
        assertEquals(0, out[3].toInt())
        assertEquals(0, out[4].toInt())
        assertEquals(0, out[5].toInt())
        assertEquals(0, out[6].toInt())
        assertEquals(0, out[7].toInt() and 0xFF)
        assertEquals(0, out[8].toInt() and 0xFF)
    }

    @Test
    fun buttonsAndHybridAnalogTriggersSetCorrectBits() {
        val out = ByteArray(HidDescriptor.REPORT_SIZE_BYTES)
        val state = GamepadState(
            lt = 0.5f,
            rt = 1.0f,
            buttonsMask = (1 shl HidDescriptor.BTN_A) or (1 shl HidDescriptor.BTN_START)
        )
        HidReportEncoder.encode(state, out)
        val mask = (out[0].toInt() and 0xFF) or ((out[1].toInt() and 0xFF) shl 8)
        assertTrue((mask and (1 shl HidDescriptor.BTN_A)) != 0)
        assertTrue((mask and (1 shl HidDescriptor.BTN_START)) != 0)
        assertTrue((mask and (1 shl HidDescriptor.BTN_L2)) != 0)
        assertTrue((mask and (1 shl HidDescriptor.BTN_R2)) != 0)
        assertEquals(128, out[7].toInt() and 0xFF)
        assertEquals(255, out[8].toInt() and 0xFF)
    }

    @Test
    fun hatEncodesAllEightDirectionsAndCancelsOpposites() {
        assertEquals(HidReportEncoder.HAT_N, HidReportEncoder.encodeHat(true, false, false, false))
        assertEquals(HidReportEncoder.HAT_NE, HidReportEncoder.encodeHat(true, false, false, true))
        assertEquals(HidReportEncoder.HAT_E, HidReportEncoder.encodeHat(false, false, false, true))
        assertEquals(HidReportEncoder.HAT_SE, HidReportEncoder.encodeHat(false, true, false, true))
        assertEquals(HidReportEncoder.HAT_S, HidReportEncoder.encodeHat(false, true, false, false))
        assertEquals(HidReportEncoder.HAT_SW, HidReportEncoder.encodeHat(false, true, true, false))
        assertEquals(HidReportEncoder.HAT_W, HidReportEncoder.encodeHat(false, false, true, false))
        assertEquals(HidReportEncoder.HAT_NW, HidReportEncoder.encodeHat(true, false, true, false))
        assertEquals(HidReportEncoder.HAT_NEUTRAL, HidReportEncoder.encodeHat(true, true, false, false))
        assertEquals(HidReportEncoder.HAT_NEUTRAL, HidReportEncoder.encodeHat(false, false, true, true))
    }

    @Test
    fun stickDeadzoneAndClampingWorkCorrectly() {
        assertEquals(0.toByte(), HidReportEncoder.encodeAxis(0.05f, deadzone = 0.06f))
        assertEquals(0.toByte(), HidReportEncoder.encodeAxis(-0.05f, deadzone = 0.06f))
        assertEquals(127.toByte(), HidReportEncoder.encodeAxis(1.5f, deadzone = 0.06f))
        assertEquals((-127).toByte(), HidReportEncoder.encodeAxis(-1.5f, deadzone = 0.06f))
    }
}
