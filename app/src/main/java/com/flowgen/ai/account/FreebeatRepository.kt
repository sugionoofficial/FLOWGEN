package com.flowgen.ai.account

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Akun Freebeat (OAuth) yang dikelola Owner/Admin — tanpa token. */
data class FreebeatAccount(
    val id: String,
    val label: String,
    val email: String,
    val status: String,
    val isActive: Boolean,
    val generateAccess: Boolean,
    val hasSession: Boolean,
    val balance: Double?,
    val balanceCheckedAt: String,
    val limitedUntil: String,
    val lastUsedAt: String,
    val lastError: String,
    val useCount: Long,
    /** Sesi bisa diperpanjang sendiri (refresh token + grant refresh_token). */
    val autoRenew: Boolean = false,
    /** Sisa umur access token (detik); null bila tidak diketahui. */
    val accessValidSeconds: Long? = null
)

/** Model musik Freebeat (bawaan BLEA + katalog live list_music_models). */
data class FreebeatModel(
    val id: Int,
    val name: String,
    val credits: Double?,
    val supportsDuration: Boolean,
    val supportsLyrics: Boolean?,
    val supportsInstrumental: Boolean?,
    val requiresLyrics: Boolean
)

data class FreebeatConfig(
    val providerReady: Boolean,
    val accounts: Int,
    val liveCatalog: Boolean,
    val models: List<FreebeatModel>,
    val defaultModelId: Int
)

/** Satu musik di generation_history (generation_type = music). */
data class FreebeatMusic(
    val id: String,
    val status: String,
    val prompt: String,
    val audioUrls: List<String>,
    val title: String,
    val coverUrl: String,
    val durationMs: Long,
    val modelName: String,
    val error: String,
    val createdAt: String
) {
    val done: Boolean get() = status == "success" || status == "failed" || status == "cancelled" || status == "expired"
}

data class FreebeatOAuthStart(val authorizeUrl: String, val state: String, val redirectUri: String)
data class FreebeatOAuthResult(val result: String, val message: String, val email: String)

/**
 * Freebeat Music — porting sistem Freebeat MCP dari BLEA-AI. Semua panggilan lewat
 * edge function `freebeat-music`; token OAuth Freebeat hanya ada di server
 * (tabel freebeat_accounts, RLS tertutup) dan tidak pernah dikirim ke HP.
 */
object FreebeatRepository {
    private const val FUNCTION = "freebeat-music"

    // ---- Admin Center → Provider → Freebeat -------------------------------------
    suspend fun accounts(): List<FreebeatAccount> = withContext(Dispatchers.IO) {
        val arr = call(JSONObject().put("action", "accounts")).optJSONArray("accounts") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
                add(
                    FreebeatAccount(
                        id = s("id"), label = s("label"), email = s("email"), status = s("status"),
                        isActive = o.optBoolean("is_active", true),
                        generateAccess = o.optBoolean("generate_access"),
                        hasSession = o.optBoolean("has_session"),
                        balance = if (o.isNull("balance_credits")) null else o.optDouble("balance_credits").takeIf { !it.isNaN() },
                        balanceCheckedAt = s("balance_checked_at"),
                        limitedUntil = s("limited_until"), lastUsedAt = s("last_used_at"),
                        lastError = s("last_error"), useCount = o.optLong("use_count"),
                        autoRenew = o.optBoolean("auto_renew"),
                        accessValidSeconds = if (o.isNull("access_valid_seconds")) null
                        else o.optLong("access_valid_seconds")
                    )
                )
            }
        }
    }

    suspend fun create(label: String): String = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "create").put("label", label)).optString("id")
            .also { require(it.isNotBlank()) { "Server tidak mengembalikan ID akun." } }
    }

    suspend fun oauthStart(accountId: String): FreebeatOAuthStart = withContext(Dispatchers.IO) {
        val o = call(JSONObject().put("action", "oauth_start").put("account_id", accountId), timeoutMs = 60_000)
        FreebeatOAuthStart(o.optString("authorize_url"), o.optString("state"), o.optString("redirect_uri"))
            .also { require(it.authorizeUrl.startsWith("https://")) { "URL login Freebeat tidak valid." } }
    }

    suspend fun oauthResult(state: String): FreebeatOAuthResult = withContext(Dispatchers.IO) {
        val o = call(JSONObject().put("action", "oauth_result").put("state", state))
        FreebeatOAuthResult(o.optString("result"), o.optString("message"), o.optString("email"))
    }

    suspend fun setActive(id: String, active: Boolean) = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "set_active").put("id", id).put("active", active)); Unit
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "delete").put("id", id)); Unit
    }

    suspend fun checkBalance(id: String? = null) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "balance")
        if (id != null) body.put("id", id)
        call(body, timeoutMs = 120_000); Unit
    }

    // ---- Generate → Freebeat Music ---------------------------------------------
    suspend fun config(): FreebeatConfig = withContext(Dispatchers.IO) {
        val o = call(JSONObject().put("action", "config"), timeoutMs = 60_000)
        val arr = o.optJSONArray("models") ?: JSONArray()
        val models = buildList {
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val id = m.optInt("model_id", 0)
                if (id <= 0) continue
                fun optBool(k: String): Boolean? = if (m.isNull(k) || !m.has(k)) null else m.optBoolean(k)
                add(
                    FreebeatModel(
                        id = id,
                        name = m.optString("name").ifBlank { "Model #$id" },
                        credits = if (m.isNull("credits")) null else m.optDouble("credits").takeIf { !it.isNaN() },
                        supportsDuration = m.optBoolean("supports_duration"),
                        supportsLyrics = optBool("supports_lyrics"),
                        supportsInstrumental = optBool("supports_instrumental"),
                        requiresLyrics = m.optBoolean("requires_lyrics")
                    )
                )
            }
        }
        FreebeatConfig(
            providerReady = o.optBoolean("provider_ready"),
            accounts = o.optInt("accounts"),
            liveCatalog = o.optBoolean("live_catalog"),
            models = models,
            defaultModelId = o.optInt("default_model_id", 129)
        )
    }

    /** Kirim generate musik → id baris generation_history (status processing). */
    suspend fun generate(
        modelId: Int,
        prompt: String,
        lyrics: String?,
        instrumental: Boolean,
        durationSeconds: Int?
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("action", "generate")
            .put("model_id", modelId)
            .put("prompt", prompt)
            .put("instrumental", instrumental)
        if (!instrumental && !lyrics.isNullOrBlank()) body.put("lyrics", lyrics)
        if (durationSeconds != null) body.put("duration_seconds", durationSeconds)
        call(body, timeoutMs = 120_000).optString("id")
            .also { require(it.isNotBlank()) { "Server tidak mengembalikan ID musik." } }
    }

    suspend fun status(id: String): FreebeatMusic = withContext(Dispatchers.IO) {
        parseMusic(call(JSONObject().put("action", "status").put("id", id), timeoutMs = 90_000).optJSONObject("generation"))
    }

    /** URL audio baru dari Freebeat (URL CDN lama bisa kedaluwarsa). */
    suspend fun refresh(id: String): FreebeatMusic = withContext(Dispatchers.IO) {
        parseMusic(call(JSONObject().put("action", "refresh").put("id", id), timeoutMs = 90_000).optJSONObject("generation"))
    }

    private fun parseMusic(o: JSONObject?): FreebeatMusic {
        requireNotNull(o) { "Respons status musik kosong." }
        fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
        val urls = o.optJSONArray("result_urls") ?: JSONArray()
        return FreebeatMusic(
            id = s("id"),
            status = s("status"),
            prompt = s("prompt"),
            audioUrls = (0 until urls.length()).mapNotNull { i -> urls.optString(i).takeIf { it.startsWith("https://") } },
            title = s("title"),
            coverUrl = s("cover_url").takeIf { it.startsWith("https://") }.orEmpty(),
            durationMs = o.optLong("duration_ms", 0L),
            modelName = s("model_name"),
            error = s("error"),
            createdAt = s("created_at")
        )
    }

    // ---- HTTP -------------------------------------------------------------------
    private fun call(body: JSONObject, timeoutMs: Int = 45_000): JSONObject {
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = (URL("$base/functions/v1/$FUNCTION").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = timeoutMs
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
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (code !in 200..299) {
                val detail = json?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: json?.optString("message")?.takeIf { it.isNotBlank() }
                throw IllegalStateException(detail ?: "Layanan Freebeat gagal ($code).")
            }
            return json ?: JSONObject()
        } finally {
            connection.disconnect()
        }
    }
}
