package com.flowgen.ai.config

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RemoteFeatureConfig(
    val googleFlow: Boolean = true,
    val imageGenerator: Boolean = false,
    val videoGenerator: Boolean = false,
    val history: Boolean = true,
    val adminCenter: Boolean = true,
    val announcement: String = ""
)

object RemoteConfigRepository {
    suspend fun fetch(): RemoteFeatureConfig = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: return@withContext RemoteFeatureConfig()
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        if (!baseUrl.startsWith("https://") || BuildConfig.SUPABASE_PUBLISHABLE_KEY.isBlank()) {
            return@withContext RemoteFeatureConfig()
        }

        val encodedKey = URLEncoder.encode("feature_flags", Charsets.UTF_8.name())
        val url = URL("$baseUrl/rest/v1/app_settings?select=value&key=eq.$encodedKey&limit=1")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            if (connection.responseCode !in 200..299) return@withContext RemoteFeatureConfig()
            val rows = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            val flags = rows.optJSONObject(0)?.optJSONObject("value") ?: JSONObject()
            RemoteFeatureConfig(
                googleFlow = flags.optBoolean("google_flow", true),
                imageGenerator = flags.optBoolean("image_generator", false),
                videoGenerator = flags.optBoolean("video_generator", false),
                history = flags.optBoolean("history", true),
                adminCenter = flags.optBoolean("admin_center", true),
                announcement = flags.optString("announcement", "").orEmpty()
            )
        } catch (_: Exception) {
            RemoteFeatureConfig()
        } finally {
            connection.disconnect()
        }
    }
}
