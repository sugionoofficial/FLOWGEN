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

data class SubscriptionAccount(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: String,
    val status: String,
    val expiresAt: String?,
    val planName: String
)

/** Hasil pemanggilan RPC: status HTTP, body mentah, dan hasil parse. */
private data class SubscriptionRpcResult(val status: Int, val body: String, val parsed: Any?)

object SubscriptionAdminRepository {
    private const val TAG = "SubscriptionAdminRepository"

    suspend fun loadAccounts(): List<SubscriptionAccount> = withContext(Dispatchers.IO) {
        val result = request("admin_list_subscription_accounts", JSONObject(), "POST")
        val rows = result.parsed as? JSONArray
            ?: throw IllegalStateException(
                "Respons admin_list_subscription_accounts tidak valid (HTTP ${result.status}). " +
                    "Body: ${result.body.take(500)}"
            )
        buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                add(
                    SubscriptionAccount(
                        userId = row.optString("user_id"),
                        email = row.optString("email"),
                        displayName = row.optString("display_name"),
                        role = row.optString("role", "user"),
                        status = row.optString("subscription_status", "none"),
                        expiresAt = row.optString("expires_at").takeIf { it.isNotBlank() && it != "null" },
                        planName = row.optString("plan_name", "Belum ada paket")
                    )
                )
            }
        }
    }

    suspend fun updateSubscription(userId: String, status: String, extendDays: Int, planId: String? = null) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("p_user_id", userId)
                .put("p_status", status)
                .put("p_extend_days", extendDays)
            if (!planId.isNullOrBlank()) {
                body.put("p_plan_id", planId)
            }
            request("admin_manage_subscription", body, "POST")
        }
    }

    private fun request(function: String, body: JSONObject, method: String): SubscriptionRpcResult {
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
                    ?: "Permintaan pengelolaan langganan gagal ($code).")
            }
            val parsed = if (response.isBlank()) null
            else runCatching { JSONArray(response) }.getOrNull()
                ?: runCatching { JSONObject(response) }.getOrNull()
                ?: response.trim().trim('"')
            return SubscriptionRpcResult(code, response, parsed)
        } finally {
            connection.disconnect()
        }
    }
}
