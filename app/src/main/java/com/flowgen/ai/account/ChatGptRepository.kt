package com.flowgen.ai.account

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Akun ChatGPT yang dikelola Owner/Admin (tanpa cookie sesi). */
data class ChatGptAccount(
    val id: String,
    val label: String,
    val email: String,
    val status: String,
    val isActive: Boolean,
    val hasSession: Boolean,
    val limitedUntil: String,
    val lastLoginAt: String,
    val lastUsedAt: String,
    val lastError: String,
    val useCount: Long
)

/** Sesi ChatGPT yang dipinjamkan server ke Chat-GPT. */
data class ChatGptSession(val id: String, val email: String, val cookies: String)

/**
 * Admin Center → Provider → ChatGPT. Akun ChatGPT (login Google seperti biasa)
 * disimpan di tabel `chatgpt_accounts` (RLS tertutup), semua akses lewat RPC
 * security-definer:
 *  - staff: list / create / save_session / set_active / delete
 *  - pelanggan aktif: session_acquire (akun dirotasi) & session_report.
 */
object ChatGptRepository {

    suspend fun list(): List<ChatGptAccount> = withContext(Dispatchers.IO) {
        val arr = rpc("chatgpt_account_list", JSONObject()) as? JSONArray ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
                add(
                    ChatGptAccount(
                        id = s("id"), label = s("label"), email = s("email"), status = s("status"),
                        isActive = o.optBoolean("is_active", true), hasSession = o.optBoolean("has_session"),
                        limitedUntil = s("limited_until"), lastLoginAt = s("last_login_at"),
                        lastUsedAt = s("last_used_at"), lastError = s("last_error"), useCount = o.optLong("use_count")
                    )
                )
            }
        }
    }

    suspend fun create(label: String = ""): String = withContext(Dispatchers.IO) {
        rpc("chatgpt_account_create", JSONObject().put("p_label", label)).toString().trim().trim('"')
    }

    suspend fun saveSession(id: String, email: String, cookies: String) = withContext(Dispatchers.IO) {
        rpc("chatgpt_account_save_session", JSONObject().put("p_id", id).put("p_email", email).put("p_cookies", cookies))
        Unit
    }

    suspend fun setActive(id: String, active: Boolean) = withContext(Dispatchers.IO) {
        rpc("chatgpt_account_set_active", JSONObject().put("p_id", id).put("p_active", active))
        Unit
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        rpc("chatgpt_account_delete", JSONObject().put("p_id", id))
        Unit
    }

    /** Pinjam sesi akun ChatGPT aktif (rotasi, paling lama tidak dipakai). Null = tidak ada akun. */
    suspend fun acquire(exclude: Collection<String>): ChatGptSession? = withContext(Dispatchers.IO) {
        val res = rpc("chatgpt_session_acquire", JSONObject().put("p_exclude", JSONArray(exclude.toList())))
        val o = res as? JSONObject ?: return@withContext null
        val cookies = o.optString("cookies")
        if (cookies.isBlank()) null else ChatGptSession(o.optString("id"), o.optString("email"), cookies)
    }

    /** Laporkan sesi berakhir ("expired") atau kena batas ("limited"). */
    suspend fun report(id: String, state: String, error: String) = withContext(Dispatchers.IO) {
        runCatching { rpc("chatgpt_session_report", JSONObject().put("p_id", id).put("p_state", state).put("p_error", error.take(300))) }
        Unit
    }

    private fun rpc(function: String, body: JSONObject): Any? {
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken() ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val c = (URL("$base/rest/v1/rpc/$function").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(text).optString("message") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "Permintaan ChatGPT gagal ($code).")
            }
            val t = text.trim()
            if (t.isEmpty() || t == "null") return null
            return runCatching { JSONArray(t) }.getOrNull() ?: runCatching { JSONObject(t) }.getOrNull() ?: t
        } finally {
            c.disconnect()
        }
    }
}
