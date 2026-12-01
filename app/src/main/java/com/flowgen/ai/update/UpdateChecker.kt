package com.flowgen.ai.update

import com.flowgen.ai.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdate(
    val versionCode: Int,
    val versionName: String,
    val title: String,
    val message: String,
    val releaseUrl: String,
    val forceUpdate: Boolean,
    /** Direct APK download for in-app install; blank falls back to releaseUrl. */
    val apkUrl: String,
    /** Optional SHA-256 (hex) of the APK; verified before install when present. */
    val sha256: String
)

object UpdateChecker {
    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/sugionoofficial/FLOWGEN/main/update/update.json"

    /** Updates may only point at this repository's own release assets. */
    private const val ALLOWED_RELEASE_PREFIX =
        "https://github.com/sugionoofficial/FLOWGEN/"

    suspend fun check(): AppUpdate? = withContext(Dispatchers.IO) {
        val connection = (URL(MANIFEST_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Cache-Control", "no-cache")
        }

        try {
            if (connection.responseCode !in 200..299) return@withContext null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val latestCode = json.optInt("versionCode", 0)
            if (latestCode <= BuildConfig.VERSION_CODE) return@withContext null

            val releaseUrl = json.optString(
                "releaseUrl",
                "https://github.com/sugionoofficial/FLOWGEN/releases/latest"
            )
            if (!releaseUrl.startsWith(ALLOWED_RELEASE_PREFIX)) return@withContext null

            val apkUrl = json.optString("apkUrl").trim()
                .takeIf {
                    it.startsWith("https://github.com/sugionoofficial/FLOWGEN/releases/download/")
                }
                .orEmpty()

            AppUpdate(
                versionCode = latestCode,
                versionName = json.optString("versionName", "Unknown"),
                title = json.optString("title").ifBlank { "Pembaruan FLOWGEN" },
                // update.json carries the changelog in "releaseNotes".
                message = json.optString("message").ifBlank { json.optString("releaseNotes") }
                    .ifBlank { "Versi baru FLOWGEN tersedia." },
                releaseUrl = releaseUrl,
                forceUpdate = json.optBoolean("forceUpdate", false),
                apkUrl = apkUrl,
                sha256 = json.optString("sha256").trim().lowercase()
                    .takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }
                    .orEmpty()
            )
        } finally {
            connection.disconnect()
        }
    }
}
