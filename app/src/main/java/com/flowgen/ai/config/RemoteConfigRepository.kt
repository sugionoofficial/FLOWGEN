package com.flowgen.ai.config

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class RemoteFeatureConfig(
    val googleFlow: Boolean = true,
    val imageGenerator: Boolean = false,
    val videoGenerator: Boolean = false,
    val history: Boolean = true,
    val adminCenter: Boolean = true,
    val announcement: String = ""
)

object RemoteConfigRepository {
    private const val CONFIG_URL =
        "https://raw.githubusercontent.com/sugionoofficial/FLOWGEN/main/config/remote-config.json"

    suspend fun fetch(): RemoteFeatureConfig = withContext(Dispatchers.IO) {
        val connection = (URL(CONFIG_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext RemoteFeatureConfig()
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val flags = json.optJSONObject("features") ?: JSONObject()
            RemoteFeatureConfig(
                googleFlow = flags.optBoolean("google_flow", true),
                imageGenerator = flags.optBoolean("image_generator", false),
                videoGenerator = flags.optBoolean("video_generator", false),
                history = flags.optBoolean("history", true),
                adminCenter = flags.optBoolean("admin_center", true),
                announcement = json.optString("announcement", "")
            )
        } catch (_: Exception) {
            RemoteFeatureConfig()
        } finally {
            connection.disconnect()
        }
    }
}
