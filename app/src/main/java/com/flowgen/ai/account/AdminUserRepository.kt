package com.flowgen.ai.account

import android.util.Log
import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AdminUserAccount(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: String,
    val userStatus: String,
    val subscriptionStatus: String,
    val planName: String,
    val expiresAt: String?
)

/** Hasil pemanggilan RPC: status HTTP, body mentah, dan hasil parse. */
private data class AdminRpcResult(val status: Int, val body: String, val parsed: Any?)

object AdminUserRepository {
    private const val TAG = "AdminUserRepository"

    suspend fun loadUsers(): List<AdminUserAccount> = withContext(Dispatchers.IO) {
        val result = request("admin_list_users", JSONObject(), "POST")
        // Jangan pernah kembalikan list kosong diam-diam. Jika respons Supabase
        // bukan array JSON (misal error 2xx, body HTML, atau objek), lempar
        // error yang menyertakan status + body mentah sehingga halaman User
        // menampilkan apa yang sebenarnya dikembalikan Supabase.
        val rows = result.parsed as? JSONArray
            ?: throw IllegalStateException(
                "Respons admin_list_users tidak valid (HTTP ${result.status}). " +
                    "Body: ${result.body.take(500)}"
            )
        buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                add(
                    AdminUserAccount(
                        userId = row.optString("user_id"),
                        email = row.optString("email"),
                        displayName = row.optString("display_name"),
                        role = row.optString("role", "user"),
                        userStatus = row.optString("user_status", "active"),
                        subscriptionStatus = row.optString("subscription_status", "none"),
                        planName = row.optString("plan_name", "Belum ada paket"),
                        expiresAt = row.optString("expires_at").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
    }

    suspend fun updateUser(userId: String, displayName: String, role: String) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("p_user_id", userId)
                .put("p_display_name", displayName)
                .put("p_role", role)
            request("admin_update_user", body, "POST")
        }
    }

    suspend fun setUserStatus(userId: String, status: String) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("p_user_id", userId)
                .put("p_status", status)
            request("admin_set_user_status", body, "POST")
        }
    }

    private fun request(function: String, body: JSONObject, method: String): AdminRpcResult {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(baseUrl.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = (URL("$baseUrl/rest/v1/rpc/$function").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            Log.d(TAG, "RPC $function -> HTTP $code: ${response.take(800)}")
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(response).optString("message") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() }
                    ?: "Permintaan pengelolaan user gagal ($code).")
            }
            val parsed = if (response.isBlank()) null
            else runCatching { JSONArray(response) }.getOrNull()
                ?: runCatching { JSONObject(response) }.getOrNull()
                ?: response.trim().trim('"')
            return AdminRpcResult(code, response, parsed)
        } finally {
            connection.disconnect()
        }
    }
}
