package com.draftpad.app.hid

object HidDescriptor {
    const val REPORT_ID: Int = 1
    const val REPORT_SIZE_BYTES: Int = 13

    // 32 Button bit indices (0..15 standard Linux/Android Generic.kl + 16..21 cockpit AUX)
    const val BTN_A = 0
    const val BTN_B = 1
    const val BTN_X = 3
    const val BTN_Y = 4
    const val BTN_L1 = 6
    const val BTN_R1 = 7
    const val BTN_L2 = 8
    const val BTN_R2 = 9
    const val BTN_SELECT = 10
    const val BTN_START = 11
    const val BTN_MODE = 12
    const val BTN_L3 = 13
    const val BTN_R3 = 14
    const val BTN_AUX1 = 16
    const val BTN_AUX2 = 17
    const val BTN_AUX3 = 18
    const val BTN_AUX4 = 19
    const val BTN_AUX5 = 20
    const val BTN_AUX6 = 21

    val GAMEPAD_DESCRIPTOR: ByteArray = byteArrayOf(
        // Usage Page (Generic Desktop), Usage (Game Pad), Collection (Application)
        0x05.toByte(), 0x01.toByte(),
        0x09.toByte(), 0x05.toByte(),
        0xA1.toByte(), 0x01.toByte(),
        // Report ID (1)
        0x85.toByte(), 0x01.toByte(),
        // 32 Buttons (4 bytes)
        0x05.toByte(), 0x09.toByte(),
        0x19.toByte(), 0x01.toByte(),
        0x29.toByte(), 0x20.toByte(),
        0x15.toByte(), 0x00.toByte(),
        0x25.toByte(), 0x01.toByte(),
        0x75.toByte(), 0x01.toByte(),
        0x95.toByte(), 0x20.toByte(),
        0x81.toByte(), 0x02.toByte(),
        // Hat Switch (4 bits) + Padding (4 bits) -> 1 byte
        0x05.toByte(), 0x01.toByte(),
        0x09.toByte(), 0x39.toByte(),
        0x15.toByte(), 0x00.toByte(),
        0x25.toByte(), 0x07.toByte(),
        0x35.toByte(), 0x00.toByte(),
        0x46.toByte(), 0x3B.toByte(), 0x01.toByte(),
        0x65.toByte(), 0x14.toByte(),
        0x75.toByte(), 0x04.toByte(),
        0x95.toByte(), 0x01.toByte(),
        0x81.toByte(), 0x42.toByte(),
        0x75.toByte(), 0x04.toByte(),
        0x95.toByte(), 0x01.toByte(),
        0x81.toByte(), 0x03.toByte(),
        // Critical Global Item Reset after Hat Switch
        0x35.toByte(), 0x00.toByte(),
        0x45.toByte(), 0x00.toByte(),
        0x65.toByte(), 0x00.toByte(),
        // 4 Signed Analog Stick Axes: X, Y, Z (RX), Rz (RY) (-127..127) -> 4 bytes
        0x05.toByte(), 0x01.toByte(),
        0x09.toByte(), 0x30.toByte(),
        0x09.toByte(), 0x31.toByte(),
        0x09.toByte(), 0x32.toByte(),
        0x09.toByte(), 0x35.toByte(),
        0x15.toByte(), 0x81.toByte(),
        0x25.toByte(), 0x7F.toByte(),
        0x75.toByte(), 0x08.toByte(),
        0x95.toByte(), 0x04.toByte(),
        0x81.toByte(), 0x02.toByte(),
        // 1 Signed Horizontal Rudder Axis (Simulation Controls -> Rudder 0xBA) (-127..127) -> 1 byte
        0x05.toByte(), 0x02.toByte(),
        0x09.toByte(), 0xBA.toByte(),
        0x15.toByte(), 0x81.toByte(),
        0x25.toByte(), 0x7F.toByte(),
        0x75.toByte(), 0x08.toByte(),
        0x95.toByte(), 0x01.toByte(),
        0x81.toByte(), 0x02.toByte(),
        // 3 Unsigned Analog Axes: Throttle (0xBB), Brake (0xC5), Accelerator (0xC4) (0..255) -> 3 bytes
        0x05.toByte(), 0x02.toByte(),
        0x09.toByte(), 0xBB.toByte(),
        0x09.toByte(), 0xC5.toByte(),
        0x09.toByte(), 0xC4.toByte(),
        0x15.toByte(), 0x00.toByte(),
        0x26.toByte(), 0xFF.toByte(), 0x00.toByte(),
        0x75.toByte(), 0x08.toByte(),
        0x95.toByte(), 0x03.toByte(),
        0x81.toByte(), 0x02.toByte(),
        // End Collection
        0xC0.toByte()
    )
}
