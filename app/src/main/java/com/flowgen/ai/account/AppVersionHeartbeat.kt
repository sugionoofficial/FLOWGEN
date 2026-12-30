package com.flowgen.ai.account

import android.content.Context
import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Heartbeat versi aplikasi untuk mengukur adopsi rilis (gerbang konfirmasi
 * email: mayoritas pengguna aktif harus sudah di klien yang menangani
 * konfirmasi sebelum autoconfirm dimatikan).
 *
 * Aplikasi melaporkan versionCode-nya sendiri lewat RPC
 * `report_app_version` (security definer sempit: hanya baris sendiri,
 * hanya dua kolom heartbeat). Dibatasi maksimal sekali sehari di klien
 * (SharedPreferences per pengguna) dan ~sekali sehari di server.
 * Kegagalan jaringan diabaikan diam-diam — heartbeat tidak boleh
 * mengganggu pemakaian aplikasi.
 */
object AppVersionHeartbeat {
    private const val PREFS = "app_version_heartbeat"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Murni untuk unit test: perlu lapor bila belum pernah, versi berubah, atau sudah sehari. */
    fun shouldReport(
        lastReportedAtMs: Long,
        lastReportedVersion: Int,
        currentVersion: Int,
        nowMs: Long
    ): Boolean =
        lastReportedAtMs <= 0L ||
            lastReportedVersion != currentVersion ||
            nowMs - lastReportedAtMs >= DAY_MS

    suspend fun reportIfDue(context: Context) {
        val userId = AuthRepository.currentUserId() ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keyAt = "at_$userId"
        val keyVersion = "version_$userId"
        val now = System.currentTimeMillis()
        if (!shouldReport(
                prefs.getLong(keyAt, 0L),
                prefs.getInt(keyVersion, 0),
                BuildConfig.VERSION_CODE,
                now
            )
        ) return
        val ok = runCatching { report() }.getOrDefault(false)
        if (ok) {
            prefs.edit()
                .putLong(keyAt, now)
                .putInt(keyVersion, BuildConfig.VERSION_CODE)
                .apply()
        }
    }

    private suspend fun report(): Boolean = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        if (!baseUrl.startsWith("https://")) return@withContext false
        val token = AuthRepository.currentAccessToken() ?: return@withContext false
        val connection =
            (URL("$baseUrl/rest/v1/rpc/report_app_version").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
        try {
            val body = JSONObject().put("p_version_code", BuildConfig.VERSION_CODE).toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }
}
