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
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SubscriptionInfo(
    val planName: String,
    val planCode: String,
    val status: String,
    val startedAt: String?,
    val expiresAt: String?,
    val billingPeriod: String?,
    /** Maks akun Google Flow untuk bulk (data-driven dari subscription_plans). */
    val maxBulkAccounts: Int? = null
) {
    val isActive: Boolean
        get() = status.equals("active", true) &&
            !expiresAt.isNullOrBlank() &&
            runCatching {
                OffsetDateTime.parse(expiresAt).toInstant().isAfter(Instant.now())
            }.getOrDefault(false)

    fun formattedStart(): String = formatDate(startedAt)
    fun formattedExpiry(): String = if (expiresAt.isNullOrBlank()) "Tidak terbatas" else formatDate(expiresAt)

    /** Fraksi periode langganan yang sudah berjalan (0f = baru mulai, 1f = hampir berakhir). */
    fun progressFraction(): Float {
        val start = startedAt?.takeIf { it.isNotBlank() } ?: return 0f
        val end = expiresAt?.takeIf { it.isNotBlank() } ?: return 0f
        return runCatching {
            val startMs = OffsetDateTime.parse(start).toInstant().toEpochMilli()
            val endMs = OffsetDateTime.parse(end).toInstant().toEpochMilli()
            if (endMs <= startMs) 0f
            else ((System.currentTimeMillis() - startMs).toFloat() / (endMs - startMs)).coerceIn(0f, 1f)
        }.getOrDefault(0f)
    }

    companion object {
        private fun formatDate(value: String?): String {
            if (value.isNullOrBlank()) return "—"
            return runCatching {
                OffsetDateTime.parse(value).format(
                    DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale("id", "ID"))
                )
            }.getOrElse { value }
        }
    }
}

data class UserProfile(
    val userId: String,
    val email: String,
    val displayName: String,
    val role: String,
    val userStatus: String,
    val subscription: SubscriptionInfo?
) {
    val isStaff: Boolean
        get() = role.lowercase() in setOf("owner", "admin")

    val isBlocked: Boolean
        get() = userStatus == "suspended" || userStatus == "banned"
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

        val row = runCatching {
            request("profiles", "select=*&id=eq.${encode(userId)}", token).optJSONObject(0)
        }.getOrNull() ?: JSONObject()
        val displayName = sequenceOf("display_name", "full_name", "username")
            .mapNotNull { key -> row.optString(key).takeIf { it.isNotBlank() && it != "null" } }
            .firstOrNull() ?: email.substringBefore("@").ifBlank { "FLOWGEN User" }
        val userStatus = row.optString("status").takeIf { it.isNotBlank() && it != "null" } ?: "active"

        val subscriptionRows = request(
            "subscriptions",
            "select=status,started_at,expires_at,plan:subscription_plans(name,code,billing_period,max_bulk_accounts)&user_id=eq.${encode(userId)}&order=created_at.desc&limit=1",
            token
        )
        val subscriptionItem = subscriptionRows.optJSONObject(0)
        val subscription = subscriptionItem?.let { item ->
            val planValue = item.opt("plan")
            val plan = when (planValue) {
                is JSONObject -> planValue
                is JSONArray -> planValue.optJSONObject(0) ?: JSONObject()
                else -> JSONObject()
            }
            SubscriptionInfo(
                planName = plan.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    ?: plan.optString("code").takeIf { it.isNotBlank() && it != "null" }
                    ?: "Paket tidak diketahui",
                planCode = plan.optString("code").takeIf { it.isNotBlank() && it != "null" } ?: "",
                status = item.optString("status").ifBlank { "unknown" },
                startedAt = item.optString("started_at").takeIf { it.isNotBlank() && it != "null" },
                expiresAt = item.optString("expires_at").takeIf { it.isNotBlank() && it != "null" },
                billingPeriod = plan.optString("billing_period").takeIf { it.isNotBlank() && it != "null" },
                maxBulkAccounts = plan.optInt("max_bulk_accounts", -1).takeIf { it > 0 }
            )
        }

        UserProfile(
            userId = userId,
            email = email,
            displayName = displayName,
            role = role,
            userStatus = userStatus,
            subscription = subscription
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
