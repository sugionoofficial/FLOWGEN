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
 * Admin Center → Provider.
 *
 * - Info provider (Account ID, status token, sinkronisasi) dibaca/disimpan
 *   lewat edge function `ai-provider-admin` (khusus Owner/Admin). API token
 *   Cloudflare tidak pernah dikirim balik ke aplikasi.
 * - Daftar model dibaca dari tabel `models`; saklar ON/OFF model ditulis
 *   langsung ke `models.is_active` (RLS: hanya staff yang boleh mengubah).
 * - Alat Metadata memanggil edge function `metadata-scan` (model Vision yang ON).
 */
data class AiProviderInfo(
    val id: String,
    val code: String,
    val name: String,
    val description: String,
    val isActive: Boolean,
    val accountId: String,
    val tokenSet: Boolean,
    val tokenHint: String,
    val lastSyncedAt: String,
    val lastError: String,
    /** kategori → (aktif, total) */
    val counts: Map<String, Pair<Int, Int>>
)

data class AiProviderModel(
    val id: String,
    val code: String,
    val name: String,
    val description: String,
    val category: String,
    val capabilities: List<String>,
    val task: String,
    val isActive: Boolean,
    val removed: Boolean
)

object ProviderRepository {
    const val CATEGORY_LLM = "llm"
    const val CATEGORY_VISION = "vision"
    const val CATEGORY_IMAGE = "image"

    suspend fun loadStatus(): AiProviderInfo = withContext(Dispatchers.IO) {
        parseProvider(callFunction("ai-provider-admin", JSONObject().put("action", "status")))
    }

    suspend fun saveProvider(accountId: String?, apiToken: String?, isActive: Boolean?): AiProviderInfo =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("action", "save")
            if (accountId != null) body.put("account_id", accountId.trim())
            if (!apiToken.isNullOrBlank()) body.put("api_token", apiToken.trim())
            if (isActive != null) body.put("is_active", isActive)
            parseProvider(callFunction("ai-provider-admin", body))
        }

    /** Sinkron model Cloudflare. Mengembalikan info provider + ringkasan (tambah, perbarui, dihapus). */
    suspend fun syncModels(): Pair<AiProviderInfo, Triple<Int, Int, Int>> = withContext(Dispatchers.IO) {
        val res = callFunction("ai-provider-admin", JSONObject().put("action", "sync"), timeoutMs = 120_000)
        val synced = res.optJSONObject("synced")
        parseProvider(res) to Triple(
            synced?.optInt("added") ?: 0,
            synced?.optInt("updated") ?: 0,
            synced?.optInt("removed") ?: 0
        )
    }

    suspend fun loadModels(providerId: String): List<AiProviderModel> = withContext(Dispatchers.IO) {
        val rows = rest(
            "GET",
            "models?select=id,code,name,description,category,is_active,config" +
                "&provider_id=eq.${encode(providerId)}&order=category.asc,name.asc",
            null
        )
        buildList {
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                val cfg = r.optJSONObject("config") ?: JSONObject()
                val capsJson = cfg.optJSONArray("capabilities")
                val caps = buildList {
                    if (capsJson != null) for (j in 0 until capsJson.length()) add(capsJson.optString(j))
                }.ifEmpty { listOf(r.optString("category")) }
                add(
                    AiProviderModel(
                        id = r.optString("id"),
                        code = r.optString("code"),
                        name = r.optString("name").ifBlank { r.optString("code") },
                        description = r.optString("description").takeUnless { it == "null" }.orEmpty(),
                        category = r.optString("category"),
                        capabilities = caps,
                        task = cfg.optString("task"),
                        isActive = r.optBoolean("is_active"),
                        removed = cfg.optBoolean("removed")
                    )
                )
            }
        }
    }

    suspend fun setModelsActive(ids: Collection<String>, active: Boolean) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        // Batasi panjang URL: kirim per 80 id.
        ids.chunked(80).forEach { chunk ->
            val filter = chunk.joinToString(",") { encode(it) }
            rest("PATCH", "models?id=in.($filter)", JSONObject().put("is_active", active))
        }
    }

    /** Alat Metadata → analisis AI di edge function `metadata-scan`. Mengembalikan JSON mentah. */
    suspend fun metadataScan(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        callFunction("metadata-scan", body, timeoutMs = 150_000)
    }

    /** Alat Clip → mesin discovery klip di edge function `clip-discover`. Mengembalikan JSON mentah. */
    suspend fun clipDiscover(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        callFunction("clip-discover", body, timeoutMs = 120_000)
    }

    suspend fun clipTranscribe(body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        callFunction("clip-transcribe", body, timeoutMs = 120_000)
    }

    // ---- helpers ----

    private fun parseProvider(res: JSONObject): AiProviderInfo {
        val p = res.optJSONObject("provider") ?: error(res.optString("error").ifBlank { "Respons provider tidak valid." })
        val countsJson = p.optJSONObject("model_counts") ?: JSONObject()
        val counts = buildMap {
            listOf(CATEGORY_LLM, CATEGORY_VISION, CATEGORY_IMAGE).forEach { c ->
                val o = countsJson.optJSONObject(c)
                put(c, (o?.optInt("active") ?: 0) to (o?.optInt("total") ?: 0))
            }
        }
        fun str(key: String) = p.optString(key).takeUnless { it == "null" }.orEmpty()
        return AiProviderInfo(
            id = str("id"),
            code = str("code"),
            name = str("name"),
            description = str("description"),
            isActive = p.optBoolean("is_active"),
            accountId = str("account_id"),
            tokenSet = p.optBoolean("token_set"),
            tokenHint = str("token_hint"),
            lastSyncedAt = str("last_synced_at"),
            lastError = str("last_error"),
            counts = counts
        )
    }

    private fun baseUrl(): String {
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "URL Supabase tidak valid." }
        return base
    }

    private fun token(): String = AuthRepository.currentAccessToken()
        ?: error("Sesi login telah berakhir. Silakan login kembali.")

    private fun callFunction(name: String, body: JSONObject, timeoutMs: Int = 45_000): JSONObject {
        val connection = (URL("${baseUrl()}/functions/v1/$name").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer ${token()}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (code !in 200..299) {
                val detail = json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("message")?.takeIf { it.isNotBlank() }
                throw IllegalStateException(detail ?: "Gagal memanggil layanan $name ($code).")
            }
            return json ?: JSONObject()
        } finally {
            connection.disconnect()
        }
    }

    private fun rest(method: String, pathAndQuery: String, body: JSONObject?): JSONArray {
        val connection = (URL("${baseUrl()}/rest/v1/$pathAndQuery").openConnection() as HttpURLConnection).apply {
            // HttpURLConnection Android (berbasis OkHttp) mendukung PATCH.
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = body != null
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer ${token()}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Prefer", "return=minimal")
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(text).optString("message") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "Gagal mengakses data model ($code).")
            }
            return if (text.isBlank()) JSONArray() else runCatching { JSONArray(text) }.getOrDefault(JSONArray())
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
