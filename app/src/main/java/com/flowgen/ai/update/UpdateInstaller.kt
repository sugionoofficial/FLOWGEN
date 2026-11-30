package com.flowgen.ai.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app APK update: download the release asset into the app cache,
 * verify its SHA-256 when provided, then hand it to the system package
 * installer. The package is replaced in place — data and sessions stay
 * intact, no manual reinstall is required (same signing key).
 */
object UpdateInstaller {

    const val REQUEST_INSTALL_SOURCES = 7801

    /** True when the user has granted this app permission to install packages. */
    fun canInstallPackages(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * Downloads [update]'s APK and launches the system installer.
     * @param onProgress 0–100 download progress, or -1 while verifying/launching.
     * @param onDone null when the installer UI was launched; otherwise an error
     * message for the user (fallback opens the browser when possible).
     */
    fun downloadAndInstall(
        context: Context,
        update: AppUpdate,
        onProgress: (Int) -> Unit,
        onDone: (String?) -> Unit
    ) {
        if (update.apkUrl.isBlank()) {
            onDone("Tautan APK tidak tersedia pada manifest pembaruan.")
            return
        }
        Thread {
            var downloaded: File? = null
            try {
                onProgress(0)
                val target = File(context.cacheDir, "updates").apply { mkdirs() }
                val apk = File(target, "flowgen-${update.versionName}.apk")
                if (apk.exists()) apk.delete()

                val connection = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 120_000
                    setRequestProperty("Cache-Control", "no-cache")
                }
                val code = connection.responseCode
                check(code in 200..299) { "Unduhan pembaruan gagal ($code)." }
                val total = connection.contentLengthLong.takeIf { it > 0 } ?: -1L
                connection.inputStream.use { input ->
                    FileOutputStream(apk).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read: Int
                        var done = 0L
                        while (input.read(buffer).also { read = it } > 0) {
                            output.write(buffer, 0, read)
                            done += read
                            if (total > 0) {
                                val percent = ((done * 100) / total).toInt().coerceIn(0, 99)
                                onProgress(percent)
                            }
                        }
                        output.fd.sync()
                    }
                }
                connection.disconnect()
                check(apk.exists() && apk.length() > 0L) { "File pembaruan kosong." }
                downloaded = apk

                onProgress(-1)
                if (update.sha256.isNotBlank()) {
                    val actual = sha256Hex(apk)
                    check(actual == update.sha256) {
                        "Verifikasi SHA-256 gagal. File pembaruan tidak cocok dan tidak dipasang."
                    }
                }

                if (!canInstallPackages(context)) {
                    openInstallSettings(context)
                    onDone(
                        "Izin pasang aplikasi belum aktif. Aktifkan “Izinkan dari sumber ini” " +
                            "untuk FLOWGEN, lalu tekan Perbarui lagi."
                    )
                    return@Thread
                }

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apk
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                onDone(null)
            } catch (error: Exception) {
                downloaded?.delete()
                onDone(error.message ?: "Pembaruan tidak dapat dipasang.")
            }
        }.start()
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } > 0) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
