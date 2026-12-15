package com.draftpad.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun parseVersionManifestValidatesFields() {
        val json = """
            {
              "versionCode": 2,
              "versionName": "0.2.0",
              "apkUrl": "https://example.com/draftpad.apk",
              "notes": "Test release"
            }
        """.trimIndent()
        val rel = AppUpdater.parseVersionManifest(json)
        assertNotNull(rel)
        assertEquals(2, rel!!.versionCode)
        assertEquals("0.2.0", rel.versionName)
        assertEquals("https://example.com/draftpad.apk", rel.apkUrl)
        assertEquals("Test release", rel.notes)

        assertNull(AppUpdater.parseVersionManifest("""{"versionCode":0,"versionName":"0.1.0"}"""))
        assertNull(AppUpdater.parseVersionManifest("not-json"))
    }

    @Test
    fun updateComparisonAndZipHeaderCheckWork() {
        assertTrue(AppUpdater.isUpdateAvailable(2, 1))
        assertFalse(AppUpdater.isUpdateAvailable(1, 1))
        assertFalse(AppUpdater.isUpdateAvailable(1, 2))

        assertTrue(AppUpdater.isValidZipHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00)))
        assertFalse(AppUpdater.isValidZipHeader(byteArrayOf(0x3C, 0x68, 0x74, 0x6D)))
    }
}
