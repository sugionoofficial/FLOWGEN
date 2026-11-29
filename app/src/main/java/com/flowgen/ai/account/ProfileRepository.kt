package com.flowgen.ai.account

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class UserProfile(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: String,
    val credits: Double
) {
    val isStaff: Boolean
        get() = role.lowercase() in setOf("owner", "admin", "staff", "support")
}

object ProfileRepository {
    suspend fun load(): UserProfile = withContext(Dispatchers.IO) {
        val userId = AuthRepository.currentUserId()
            ?: error("Sesi login tidak memiliki user ID.")
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val email = AuthRepository.currentEmail().orEmpty()

        val roleRows = request("user_roles", "select=role&user_id=eq.${encode(userId)}", token)
        val role = roleRows.optJSONObject(0)?.optString("role")
            ?.takeIf { it.isNotBlank() } ?: "user"

        // Role is the access hint for UI only; keep it even if the optional profile
        // projection is unavailable because of a missing profile row or Data API grant.
        val row = runCatching {
            request("profiles", "select=*&id=eq.${encode(userId)}", token).optJSONObject(0)
        }.getOrNull() ?: JSONObject()
        val displayName = sequenceOf("display_name", "full_name", "username")
            .mapNotNull { key -> row.optString(key).takeIf { it.isNotBlank() && it != "null" } }
            .firstOrNull() ?: email.substringBefore("@").ifBlank { "FLOWGEN User" }

        val ledgerRows = runCatching {
            request(
                "credit_ledger",
                "select=balance_after&user_id=eq.${encode(userId)}&order=created_at.desc&limit=1",
                token
            )
        }.getOrNull()
        val credits = ledgerRows?.optJSONObject(0)?.optDouble("balance_after", 0.0) ?: 0.0

        UserProfile(
            userId = userId,
            email = email,
            displayName = displayName,
            role = role,
            credits = credits
        )
    }

    private fun request(table: String, query: String, token: String): JSONArray {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(baseUrl.startsWith("https://")) { "URL Supabase tidak valid." }
        val url = URL("$baseUrl/rest/v1/$table?$query")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Gagal memuat data akun ($code). Periksa izin Data API dan kebijakan RLS.")
            }
            return JSONArray(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
}
