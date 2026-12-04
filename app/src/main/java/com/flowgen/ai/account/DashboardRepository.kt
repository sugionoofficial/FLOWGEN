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
    val musicCount: Int,
    /** ISO timestamp terakhir statistik dihitung ulang (trigger generation_history). */
    val updatedAt: String = ""
) {
    val total: Int get() = imageCount + videoCount + musicCount
}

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
        val rows = request("dashboard_account_stats", "select=user_id,display_name,email,image_count,video_count,music_count,updated_at&order=created_at.asc", "GET")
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
                        musicCount = r.optInt("music_count"),
                        updatedAt = r.optString("updated_at")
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

    /** Tambah contoh video; mengembalikan baris yang tersimpan (dengan id asli dari database). */
    suspend fun insertVideo(video: DashboardVideo): DashboardVideo = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("title", video.title)
            .put("category", video.category)
            .put("url", video.url)
        val rows = postRowReturning("dashboard_videos", body)
        val r = rows.optJSONObject(0) ?: error("Video tersimpan, tetapi respons database kosong. Muat ulang halaman.")
        DashboardVideo(
            id = r.optString("id"),
            title = r.optString("title"),
            category = r.optString("category"),
            url = r.optString("url")
        )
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

    /** Hapus baris contoh video sekaligus file unggahannya (jika berasal dari bucket dashboard-videos). */
    suspend fun deleteVideo(id: String, url: String = "") {
        withContext(Dispatchers.IO) {
            deleteRow("dashboard_videos", id)
            deleteUploadedVideo(url)
        }
    }

    // ---- Upload video contoh (Supabase Storage, bucket publik dashboard-videos) ----

    const val VIDEO_BUCKET = "dashboard-videos"
    const val VIDEO_MAX_BYTES = 100L * 1024 * 1024

    private fun publicVideoPrefix(): String =
        "${BuildConfig.SUPABASE_URL.trimEnd('/')}/storage/v1/object/public/$VIDEO_BUCKET/"

    fun isUploadedVideo(url: String): Boolean = url.startsWith(publicVideoPrefix())

    /**
     * Unggah file video ke bucket `dashboard-videos` lalu kembalikan URL publiknya.
     * [onProgress] dipanggil dengan nilai 0f..1f dari thread IO.
     */
    suspend fun uploadVideo(
        context: android.content.Context,
        uri: android.net.Uri,
        mimeType: String,
        sizeBytes: Long,
        onProgress: (Float) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(baseUrl.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val mime = mimeType.ifBlank { "video/mp4" }
        val ext = when (mime) {
            "video/webm" -> "webm"
            "video/quicktime" -> "mov"
            "video/3gpp" -> "3gp"
            "video/x-matroska" -> "mkv"
            else -> "mp4"
        }
        val path = "videos/${java.util.UUID.randomUUID()}.$ext"
        val connection = (URL("$baseUrl/storage/v1/object/$VIDEO_BUCKET/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 180_000
            doOutput = true
            if (sizeBytes > 0) setFixedLengthStreamingMode(sizeBytes) else setChunkedStreamingMode(256 * 1024)
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", mime)
            setRequestProperty("Cache-Control", "max-age=3600")
            setRequestProperty("x-upsert", "false")
        }
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("File video tidak dapat dibaca.")
            input.use { inp ->
                connection.outputStream.use { out ->
                    val buf = ByteArray(256 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sent += n
                        if (sizeBytes > 0) onProgress((sent.toFloat() / sizeBytes).coerceIn(0f, 1f))
                    }
                }
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val detail = runCatching { JSONObject(text).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() }
                throw IllegalStateException(
                    when {
                        code == 413 || detail?.contains("size", true) == true -> "Ukuran video melebihi batas 100 MB."
                        code == 403 || code == 401 -> "Upload ditolak. Hanya Owner/Admin yang dapat mengunggah video contoh."
                        else -> detail ?: "Upload video gagal ($code)."
                    }
                )
            }
            onProgress(1f)
            publicVideoPrefix() + path
        } finally {
            connection.disconnect()
        }
    }

    /** Hapus file video unggahan lama (diabaikan bila URL bukan dari bucket dashboard-videos). */
    suspend fun deleteUploadedVideo(url: String) {
        if (!isUploadedVideo(url)) return
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
                val token = AuthRepository.currentAccessToken() ?: return@runCatching
                val path = url.removePrefix(publicVideoPrefix()).substringBefore('?')
                val connection = (URL("$baseUrl/storage/v1/object/$VIDEO_BUCKET/$path").openConnection() as HttpURLConnection).apply {
                    requestMethod = "DELETE"
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    setRequestProperty("Authorization", "Bearer $token")
                }
                try { connection.responseCode } finally { connection.disconnect() }
            }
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

    /**
     * Owner/Admin: hitung ulang statistik semua akun dari generation_history
     * (RPC `sync_dashboard_account_stats`). Normalnya tidak perlu karena trigger
     * database sudah memperbarui statistik setiap ada hasil generate baru.
     * Mengembalikan jumlah akun yang disinkronkan.
     */
    suspend fun syncAccountStats(): Int = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(baseUrl.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = (URL("$baseUrl/rest/v1/rpc/sync_dashboard_account_stats").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(response).optString("message") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() }
                    ?: "Gagal sinkron statistik ($code).")
            }
            response.trim().toIntOrNull() ?: 0
        } finally {
            connection.disconnect()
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

    private fun postRowReturning(table: String, body: JSONObject): JSONArray {
        val baseUrl = BuildConfig.SUPABASE_URL.trimEnd('/')
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        return httpJson("$baseUrl/rest/v1/$table", "POST", token, body)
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
