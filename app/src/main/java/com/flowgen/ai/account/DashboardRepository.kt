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

/**
 * Dashboard data source backed by Supabase.
 *
 * - [DashboardAccountStats] is read from the `dashboard_account_stats` table
 *   (one row per account: user_id, display_name, email, image_count,
 *   video_count, music_count).
 * - [DashboardVideo] (example videos shown on the main dashboard) is read
 *   from the `dashboard_videos` table (id, title, category, url) and
 *   managed from Admin Center Dashboard.
 */
data class DashboardAccountStats(
    val userId: String,
    val displayName: String,
    val email: String,
    val imageCount: Int,
    val videoCount: Int,
    val musicCount: Int
)

data class DashboardVideo(
    val id: String,
    val title: String,
    val category: String,
    val url: String
)

/** Available subscription plan shown in the "subscribe first" gate card. */
data class SubscriptionPlan(
    val id: String,
    val code: String,
    val name: String,
    val description: String,
    val priceAmount: String,
    val currency: String,
    val billingPeriod: String,
    val isActive: Boolean = false,
    /** Maks akun Google Flow untuk bulk per paket. 0/null → pakai fallback kode/nama. */
    val maxBulkAccounts: Int = 0
)

object DashboardRepository {
    suspend fun loadAccountStats(): List<DashboardAccountStats> = withContext(Dispatchers.IO) {
        val rows = request("dashboard_account_stats", "select=user_id,display_name,email,image_count,video_count,music_count&order=created_at.asc", "GET")
        buildList {
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                add(
                    DashboardAccountStats(
                        userId = r.optString("user_id"),
                        displayName = r.optString("display_name").ifBlank { r.optString("email").substringBefore("@") },
                        email = r.optString("email"),
                        imageCount = r.optInt("image_count"),
                        videoCount = r.optInt("video_count"),
                        musicCount = r.optInt("music_count")
                    )
                )
            }
        }
    }

    suspend fun loadVideos(): List<DashboardVideo> = withContext(Dispatchers.IO) {
        val rows = request("dashboard_videos", "select=id,title,category,url&order=created_at.asc", "GET")
        buildList {
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                add(
                    DashboardVideo(
                        id = r.optString("id"),
                        title = r.optString("title"),
                        category = r.optString("category", "vlog"),
                        url = r.optString("url")
                    )
                )
            }
        }
    }

    /**
     * Credit (kuota) Google Flow untuk user saat ini, sebagai teks tampilan.
     *
     * - Bila langganan aktif user adalah paket **tak terbatas** (turbo /
     *   unlimited / enterprise / business / ultimate), kembalikan "Tak terbatas".
     * - Selain itu, ambil balance dari baris terbaru [credit_ledger]
     *   (kolom [balance_after]). Jika tidak ada entri atau gagal ter-fetch,
     *   kembalikan "0".
     */
    suspend fun loadCreditDisplay(): String = withContext(Dispatchers.IO) {
        runCatching {
            val userId = AuthRepository.currentUserId()
                ?: return@runCatching "0"
            // Cari kode plan dari langganan aktif user (join subscriptions + plans).
            val subRows = request(
                "subscriptions",
                "select=plan_id&user_id=eq.${encode(userId)}&status=eq.active&order=created_at.desc&limit=1",
                "GET"
            )
            if (subRows.length() > 0) {
                val planId = subRows.optJSONObject(0)?.optString("plan_id")
                if (!planId.isNullOrBlank()) {
                    val planRows = request(
                        "subscription_plans",
                        "select=code&id=eq.${encode(planId)}&limit=1",
                        "GET"
                    )
                    val code = planRows.optJSONObject(0)?.optString("code")?.lowercase().orEmpty()
                    val unlimited = listOf("turbo", "unlimited", "enterprise", "business", "ultimate")
                        .any { code.contains(it) }
                    if (unlimited) return@runCatching "Tak terbatas"
                }
            }
            // Bukan unlimited → ambil balance dari credit_ledger.
            val rows = request(
                "credit_ledger",
                "select=balance_after&user_id=eq.${encode(userId)}&order=created_at.desc&limit=1",
                "GET"
            )
            if (rows.length() == 0) "0"
            else rows.optJSONObject(0)?.optInt("balance_after", 0)?.toString() ?: "0"
        }.getOrDefault("0")
    }

    /** Active subscription plans — read by any authenticated user (RLS: is_active or staff). */
    suspend fun loadPlans(): List<SubscriptionPlan> = withContext(Dispatchers.IO) {
        val rows = request(
            "subscription_plans",
            "select=id,code,name,description,price_amount,currency,billing_period,is_active,max_bulk_accounts&order=price_amount.asc",
            "GET"
        )
        buildList {
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                if (!r.optBoolean("is_active", false)) continue
                add(planFromRow(r))
            }
        }
    }

    /** All subscription plans (including inactive) for admin management. Staff RLS allows full read. */
    suspend fun loadAllPlans(): List<SubscriptionPlan> = withContext(Dispatchers.IO) {
        val rows = request(
            "subscription_plans",
            "select=id,code,name,description,price_amount,currency,billing_period,is_active,max_bulk_accounts&order=price_amount.asc",
            "GET"
        )
        buildList {
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                add(planFromRow(r))
            }
        }
    }

    /** Create or update a subscription plan (staff only, RLS-gated). */
    suspend fun savePlan(plan: SubscriptionPlan) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("code", plan.code)
                .put("name", plan.name)
                .put("description", plan.description)
                .put("price_amount", plan.priceAmount.toDoubleOrNull() ?: 0)
                .put("currency", plan.currency)
                .put("billing_period", plan.billingPeriod)
                .put("is_active", plan.isActive)
                .put("max_bulk_accounts", plan.maxBulkAccounts.coerceAtLeast(0))
            if (plan.id.isBlank()) {
                postRow("subscription_plans", body)
            } else {
                patchRow("subscription_plans", body, "id=eq.${encode(plan.id)}")
            }
        }
    }

    /** Delete a subscription plan (staff only, RLS-gated). */
    suspend fun deletePlan(id: String) {
        withContext(Dispatchers.IO) {
            deleteRow("subscription_plans", id)
        }
    }

    private fun planFromRow(r: JSONObject): SubscriptionPlan = SubscriptionPlan(
        id = r.optString("id"),
        code = r.optString("code"),
        name = r.optString("name").ifBlank { r.optString("code") },
        description = r.optString("description"),
        priceAmount = r.optString("price_amount").ifBlank { "0" },
        currency = r.optString("currency").ifBlank { "IDR" },
        billingPeriod = r.optString("billing_period").ifBlank { "monthly" },
        isActive = r.optBoolean("is_active", false),
        maxBulkAccounts = r.optInt("max_bulk_accounts", 0)
    )

    suspend fun insertVideo(video: DashboardVideo) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("title", video.title)
                .put("category", video.category)
                .put("url", video.url)
            postRow("dashboard_videos", body)
        }
    }

    suspend fun updateVideo(video: DashboardVideo) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("title", video.title)
                .put("category", video.category)
                .put("url", video.url)
            patchRow("dashboard_videos", body, "id=eq.${encode(video.id)}")
        }
    }

    suspend fun deleteVideo(id: String) {
        withContext(Dispatchers.IO) {
            deleteRow("dashboard_videos", id)
        }
    }

    suspend fun updateAccountStats(
        userId: String,
        displayName: String,
        email: String,
        imageCount: Int,
        videoCount: Int,
        musicCount: Int
    ) {
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("display_name", displayName)
                .put("email", email)
                .put("image_count", imageCount)
                .put("video_count", videoCount)
                .put("music_count", musicCount)
            patchRow("dashboard_account_stats", body, "user_id=eq.${encode(userId)}")
        }
    }

    private fun request(table: String, query: String, method: String): JSONArray {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(baseUrl.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val url = "$baseUrl/rest/v1/$table?$query"
        return httpJson(url, method, token, null)
    }

    private fun postRow(table: String, body: JSONObject) {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        httpJson("$baseUrl/rest/v1/$table", "POST", token, body)
    }

    private fun patchRow(table: String, body: JSONObject, filter: String? = null) {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val url = if (filter != null) "$baseUrl/rest/v1/$table?$filter" else "$baseUrl/rest/v1/$table"
        httpJson(url, "PATCH", token, body)
    }

    private fun deleteRow(table: String, id: String) {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val url = "$baseUrl/rest/v1/$table?id=eq.${encode(id)}"
        httpJson(url, "DELETE", token, null)
    }

    private fun httpJson(url: String, method: String, token: String, body: JSONObject?): JSONArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 15_000
            doOutput = body != null
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Prefer", "return=representation")
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(response).optString("message") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() }
                    ?: "Gagal mengakses data dashboard ($code).")
            }
            return if (response.isBlank()) JSONArray() else JSONArray(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
}
