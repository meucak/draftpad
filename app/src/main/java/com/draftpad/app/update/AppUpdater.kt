package com.draftpad.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.draftpad.app.BuildConfig
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {

    const val DRIVE_FOLDER_URL = "https://drive.google.com/drive/folders/12ibslWZNQYVltXszz3OilB7TN0s539cV"
    const val VERSION_JSON_URL = "https://drive.usercontent.google.com/download?id=1gRyxTQO7zU6rXH-r1F2PXq7avSbhC2M8&export=download&confirm=t"
    const val APK_FALLBACK_URL = "https://drive.usercontent.google.com/download?id=1uBDBxfbaTZWiBx9fa7rls13ggIA7kK2Z&export=download&confirm=t"

    private const val MAX_REDIRECTS = 8
    private const val MIN_APK_BYTES = 100_000L

    data class RemoteRelease(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val notes: String
    )

    fun parseVersionManifest(json: String): RemoteRelease? {
        return runCatching {
            val obj = JSONObject(json)
            val code = obj.optInt("versionCode", -1)
            val name = obj.optString("versionName", "").trim()
            if (code <= 0 || name.isEmpty()) return null
            val apkUrl = obj.optString("apkUrl", "").trim().ifEmpty { APK_FALLBACK_URL }
            val notes = obj.optString("notes", "").trim()
            RemoteRelease(
                versionCode = code,
                versionName = name,
                apkUrl = apkUrl,
                notes = notes
            )
        }.getOrNull()
    }

    fun isUpdateAvailable(remoteCode: Int, currentCode: Int): Boolean = remoteCode > currentCode

    fun isValidZipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()

    fun openUrlFollowingRedirects(url: String, timeoutMs: Int = 15_000): HttpURLConnection {
        var currentUrl = url
        for (hop in 0 until MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", "DraftPad/${BuildConfig.VERSION_NAME} (Android)")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Pragma", "no-cache")
            }
            val code = conn.responseCode
            if (code in 301..303 || code == 307 || code == 308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) {
                    throw IllegalStateException("Redirect ($code) without Location header")
                }
                currentUrl = URL(URL(currentUrl), loc).toString()
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            return conn
        }
        throw IllegalStateException("Too many redirects")
    }

    fun checkLatestRelease(): RemoteRelease? {
        val conn = openUrlFollowingRedirects(VERSION_JSON_URL, timeoutMs = 12_000)
        return try {
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            parseVersionManifest(body)
        } finally {
            conn.disconnect()
        }
    }

    fun getUpdateApkFile(context: Context): File {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "draftpad-update.apk")
    }

    fun downloadApk(
        context: Context,
        url: String,
        destFile: File,
        onProgress: (Int) -> Unit
    ) {
        destFile.parentFile?.mkdirs()
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        if (partFile.exists()) partFile.delete()

        val conn = openUrlFollowingRedirects(url, timeoutMs = 25_000)
        try {
            val totalLen = conn.contentLengthLong
            val buffer = ByteArray(16 * 1024)
            var downloaded = 0L
            var lastReportedPct = -2
            val header = ByteArray(4)
            var headerLen = 0

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        if (headerLen < 4) {
                            val copy = minOf(4 - headerLen, read)
                            System.arraycopy(buffer, 0, header, headerLen, copy)
                            headerLen += copy
                        }
                        output.write(buffer, 0, read)
                        downloaded += read
                        val pct = if (totalLen > 0L) {
                            ((downloaded * 100L) / totalLen).toInt().coerceIn(0, 100)
                        } else {
                            -1
                        }
                        if (pct != lastReportedPct) {
                            lastReportedPct = pct
                            onProgress(pct)
                        }
                    }
                    output.fd.sync()
                }
            }

            if (downloaded < MIN_APK_BYTES || headerLen < 4 || !isValidZipHeader(header)) {
                partFile.delete()
                throw IllegalStateException("Invalid APK payload ($downloaded bytes)")
            }

            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }

            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageArchiveInfo(
                    destFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageArchiveInfo(destFile.absolutePath, 0)
            }
            if (pkgInfo == null || pkgInfo.packageName != context.packageName) {
                destFile.delete()
                throw IllegalStateException("APK package mismatch or corrupted")
            }
        } finally {
            conn.disconnect()
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun createInstallPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
