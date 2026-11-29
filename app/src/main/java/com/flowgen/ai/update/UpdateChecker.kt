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
    val forceUpdate: Boolean
)

object UpdateChecker {
    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/sugionoofficial/FLOWGEN/main/update/update.json"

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
            if (!releaseUrl.startsWith("https://github.com/")) return@withContext null

            AppUpdate(
                versionCode = latestCode,
                versionName = json.optString("versionName", "Unknown"),
                title = json.optString("title", "FLOWGEN update"),
                message = json.optString("message", "A new version is available."),
                releaseUrl = releaseUrl,
                forceUpdate = json.optBoolean("forceUpdate", false)
            )
        } finally {
            connection.disconnect()
        }
    }
}
