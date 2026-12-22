package com.flowgen.ai.arena

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Satu agent di halaman Admin Center → Provider → Arena. */
data class ArenaAdminAgent(
    val code: String,
    val name: String,
    val description: String,
    val staffOnly: Boolean,
    val isActive: Boolean,
    val dailyLimit: Int,
    val maxOutputTokens: Int,
    val modelPreference: String
)

data class ArenaAdminUsage(
    val todayMessages: Int,
    val promptTokens: Int,
    val completionTokens: Int
)

/**
 * Status provider Arena untuk staff. Tidak pernah memuat API key — hanya
 * `tokenSet` dan 4 karakter terakhir (`tokenHint`).
 */
data class ArenaAdminState(
    val providerName: String,
    val providerActive: Boolean,
    val baseUrl: String,
    val tokenSet: Boolean,
    val tokenHint: String,
    val agents: List<ArenaAdminAgent>,
    val usage: ArenaAdminUsage
) {
    val totalTokens: Int
        get() = usage.promptTokens + usage.completionTokens
}

/** Parse respons `arena-admin` (dipisah supaya bisa diuji tanpa jaringan). */
internal fun parseArenaAdminState(raw: String): ArenaAdminState {
    val json = JSONObject(raw)
    val error = json.optString("error").trim()
    if (error.isNotEmpty() && !json.has("provider")) error(error)
    val provider = json.optJSONObject("provider") ?: error("Respons provider Arena tidak valid.")

    val agents = ArrayList<ArenaAdminAgent>()
    json.optJSONArray("agents")?.let { rows ->
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val code = row.optString("code").trim()
            if (code.isEmpty()) continue
            agents.add(
                ArenaAdminAgent(
                    code = code,
                    name = row.optString("name").trim().ifBlank { code },
                    description = row.optString("description").trim(),
                    staffOnly = row.optBoolean("staff_only", false),
                    isActive = row.optBoolean("is_active", true),
                    dailyLimit = row.optInt("daily_message_limit", 0),
                    maxOutputTokens = row.optInt("max_output_tokens", 1200),
                    modelPreference = row.optString("model_preference").trim().ifBlank { "arena-auto" }
                )
            )
        }
    }

    val usage = json.optJSONObject("usage")
    return ArenaAdminState(
        providerName = provider.optString("name").trim().ifBlank { "Arena API" },
        providerActive = provider.optBoolean("is_active", false),
        baseUrl = provider.optString("base_url").trim().ifBlank { "https://api.arena.ai/v1" },
        tokenSet = provider.optBoolean("token_set", false),
        tokenHint = provider.optString("token_hint").orEmpty(),
        agents = agents,
        usage = ArenaAdminUsage(
            todayMessages = usage?.optInt("today_messages") ?: 0,
            promptTokens = usage?.optInt("today_prompt_tokens") ?: 0,
            completionTokens = usage?.optInt("today_completion_tokens") ?: 0
        )
    )
}

/**
 * Admin Center → Provider → Arena (khusus Owner/Admin).
 *
 * API key dikirim sekali ke edge function `arena-admin` lalu disimpan di
 * `provider_secrets`; aplikasi tidak pernah menerimanya kembali.
 */
object ArenaAdminRepository {

    suspend fun loadStatus(): ArenaAdminState = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "status"))
    }

    suspend fun saveProvider(
        apiKey: String? = null,
        isActive: Boolean? = null,
        baseUrl: String? = null,
        clearKey: Boolean = false
    ): ArenaAdminState = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "save_provider")
        if (!apiKey.isNullOrBlank()) body.put("api_key", apiKey.trim())
        if (isActive != null) body.put("is_active", isActive)
        if (!baseUrl.isNullOrBlank()) body.put("base_url", baseUrl.trim())
        if (clearKey) body.put("clear_key", true)
        call(body)
    }

    suspend fun saveAgent(
        code: String,
        isActive: Boolean? = null,
        dailyLimit: Int? = null,
        maxOutputTokens: Int? = null,
        modelPreference: String? = null
    ): ArenaAdminState = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "save_agent").put("code", code)
        if (isActive != null) body.put("is_active", isActive)
        if (dailyLimit != null) body.put("daily_message_limit", dailyLimit)
        if (maxOutputTokens != null) body.put("max_output_tokens", maxOutputTokens)
        if (!modelPreference.isNullOrBlank()) body.put("model_preference", modelPreference.trim())
        call(body)
    }

    private fun baseUrl(): String {
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "URL Supabase tidak valid." }
        return base
    }

    private fun call(body: JSONObject): ArenaAdminState {
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = (URL("${baseUrl()}/functions/v1/arena-admin").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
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
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(text).optString("error") }.getOrNull()
                error(detail?.takeIf { it.isNotBlank() } ?: "Arena admin gagal ($code).")
            }
            return parseArenaAdminState(text)
        } finally {
            connection.disconnect()
        }
    }
}
