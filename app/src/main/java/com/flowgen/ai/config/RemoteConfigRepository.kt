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
    // Tab Arena Workspace (katalog agent AI). Default OFF: menyala setelah
    // migration Arena dijalankan dan flag `arena` di-set true staff.
    val arena: Boolean = false,
    val announcement: String = "",
    // Fitur di halaman Generate: status aktif, informasi kartu, dan maintenance.
    val freebeat: Boolean = true,
    val maxadz: Boolean = true,
    val featureInfo: Map<String, String> = emptyMap(),
    val featureMaintenance: Map<String, Boolean> = emptyMap(),
    val featureMaintenanceMessage: Map<String, String> = emptyMap()
) {
    fun infoFor(feature: String): String = featureInfo[feature].orEmpty()
    fun maintenanceFor(feature: String): Boolean = featureMaintenance[feature] == true
    fun maintenanceMessageFor(feature: String): String = featureMaintenanceMessage[feature].orEmpty()
}

/** Kunci fitur di halaman Generate — dipakai admin dan pembaca config. */
object FeatureKeys {
    const val GOOGLE_FLOW = "google_flow"
    const val FREEBEAT = "freebeat"
    const val MAXADZ = "maxadz"
    val ALL = listOf(GOOGLE_FLOW, FREEBEAT, MAXADZ)
}

/** Baca objek value (bentuk mentah) dari baris app_settings. */
private fun parseValueRow(rows: String): JSONObject {
    val arr = org.json.JSONArray(rows)
    return arr.optJSONObject(0)?.optJSONObject("value") ?: JSONObject()
}

/**
 * Bentuk mentah fitur flags menjadi [RemoteFeatureConfig]. Murni (tanpa jaringan)
 * supaya bisa diuji unit test.
 */
internal fun parseFeatureFlags(flags: JSONObject): RemoteFeatureConfig {
    val info = mutableMapOf<String, String>()
    val maintenance = mutableMapOf<String, Boolean>()
    val maintenanceMessage = mutableMapOf<String, String>()
    for (key in FeatureKeys.ALL) {
        info[key] = flags.optString("info_$key", "").orEmpty()
        maintenance[key] = flags.optBoolean("maint_$key", false)
        maintenanceMessage[key] = flags.optString("maint_msg_$key", "").orEmpty()
    }
    return RemoteFeatureConfig(
        googleFlow = flags.optBoolean("google_flow", true),
        imageGenerator = flags.optBoolean("image_generator", false),
        videoGenerator = flags.optBoolean("video_generator", false),
        history = flags.optBoolean("history", true),
        adminCenter = flags.optBoolean("admin_center", true),
        arena = flags.optBoolean("arena", false),
        announcement = flags.optString("announcement", "").orEmpty(),
        freebeat = flags.optBoolean("freebeat", true),
        maxadz = flags.optBoolean("maxadz", true),
        featureInfo = info,
        featureMaintenance = maintenance,
        featureMaintenanceMessage = maintenanceMessage
    )
}

/**
 * Terapkan edit admin ke objek flags mentah. Mengembalikan objek baru berisi
 * key lama (termasuk yang tidak dikenal aplikasi) + perubahan; key bernilai
 * null dihapus.
 */
internal fun applyFeatureEdits(raw: JSONObject, edits: Map<String, Any?>): JSONObject {
    val merged = JSONObject(raw.toString())
    for ((key, value) in edits) {
        when (value) {
            null -> merged.remove(key)
            else -> merged.put(key, value)
        }
    }
    return merged
}

object RemoteConfigRepository {
    private fun baseUrl(): String? {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        return if (baseUrl.startsWith("https://") && BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) baseUrl else null
    }

    private fun openGet(url: URL, token: String): HttpURLConnection =
        (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }

    /** Baris value mentah feature_flags untuk halaman Admin (null bila tak terbaca). */
    suspend fun fetchFeatureFlagsRaw(): JSONObject? = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken() ?: return@withContext null
        val base = baseUrl() ?: return@withContext null
        val encodedKey = URLEncoder.encode("feature_flags", Charsets.UTF_8.name())
        val url = URL("$base/rest/v1/app_settings?select=value&key=eq.$encodedKey&limit=1")
        val connection = openGet(url, token)
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            val rows = connection.inputStream.bufferedReader().use { it.readText() }
            parseValueRow(rows)
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Simpan edit fitur (staff saja — RLS settings_staff_manage yang menegakkan).
     * Selalu baca ulang nilai terbaru lalu timpa hanya key yang diedit, sehingga
     * perubahan admin lain (mis. announcement) tidak hilang.
     */
    suspend fun saveFeatureFlags(edits: Map<String, Any?>): Boolean = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken() ?: return@withContext false
        val base = baseUrl() ?: return@withContext false
        val fresh = fetchFeatureFlagsRaw() ?: JSONObject()
        val merged = applyFeatureEdits(fresh, edits)
        val body = JSONObject().put("key", "feature_flags").put("value", merged).toString()
        val encodedKey = URLEncoder.encode("feature_flags", Charsets.UTF_8.name())
        val url = URL("$base/rest/v1/app_settings?on_conflict=key")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            connection.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Versi ketat: null bila tidak terbaca (tanpa sesi / jaringan gagal) supaya
     * pemanggil bisa MEMPERTAHANKAN config lama, bukan men-reset ke default.
     */
    suspend fun fetchOrNull(): RemoteFeatureConfig? = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: return@withContext null
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        if (!baseUrl.startsWith("https://") || BuildConfig.SUPABASE_PUBLISHABLE_KEY.isBlank()) {
            return@withContext null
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
            if (connection.responseCode !in 200..299) return@withContext null
            val rows = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            val flags = rows.optJSONObject(0)?.optJSONObject("value") ?: JSONObject()
            parseFeatureFlags(flags)
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    /** Config untuk startup: bila gagal, default aman dipakai. */
    suspend fun fetch(): RemoteFeatureConfig = fetchOrNull() ?: RemoteFeatureConfig()
}
