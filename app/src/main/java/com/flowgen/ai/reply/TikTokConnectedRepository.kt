package com.flowgen.ai.reply

import android.net.Uri
import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** Opaque return ticket only; TikTok access/refresh tokens never reach Android. */
data class TikTokOAuthEvent(val ticket: String = "", val error: Boolean = false)
object TikTokOAuthReturn {
    private val mutable = MutableStateFlow<TikTokOAuthEvent?>(null)
    val event = mutable.asStateFlow()
    fun accept(uri: Uri?) {
        if (uri?.scheme != "flowgen" || uri.host != "tiktok" || uri.path != "/connected") return
        val ticket = uri.getQueryParameter("ticket").orEmpty()
        if (Regex("[a-f0-9]{64}").matches(ticket)) mutable.value = TikTokOAuthEvent(ticket)
        else if (uri.getQueryParameter("error") == "authorization_failed") mutable.value = TikTokOAuthEvent(error = true)
    }
    fun clear() { mutable.value = null }
}

data class TikTokPost(val id: String, val caption: String, val url: String)
data class TikTokJob(val id: String, val videoId: String, val comment: String, val reply: String, val note: String, val state: String, val date: String, val replyId: String)
data class TikTokCampaignInput(
    val videoIds: Set<String> = emptySet(), val mode: String = "review", val model: String = "",
    val tone: String = "friendly", val language: String = "id", val facts: String = "", val dailyLimit: String = "10",
    val consent: Boolean = false, val autoConsent: Boolean = false
) {
    fun json() = JSONObject().put("video_ids", JSONArray(videoIds.toList())).put("mode", mode).put("model", model)
        .put("tone", tone).put("language", language).put("brand_facts", facts).put("daily_limit", dailyLimit.toIntOrNull() ?: 0)
        .put("consent", consent).put("auto_consent", autoConsent)
}

data class TikTokConnectedStatus(
    val ready: Boolean = false, val connectionId: String = "", val displayName: String = "", val accountError: String = "",
    val running: Boolean = false, val mode: String = "review", val lastPoll: String = "", val warning: String = "", val sends: Int = 0,
    val settings: TikTokCampaignInput = TikTokCampaignInput(), val jobs: List<TikTokJob> = emptyList()
)
object TikTokConnectedPolicy {
    fun proof(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
    fun hash(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun canSend(text: String, reviewed: Boolean, state: String) = state in setOf("review", "failed") && reviewed &&
        text.trim().isNotEmpty() && text.trim().codePointCount(0, text.trim().length) <= 300 && text.none { it.code < 32 || it.code == 127 }
    fun canStart(input: TikTokCampaignInput) = input.videoIds.size in 1..3 && input.model.isNotBlank() && input.consent &&
        input.facts.length <= 3000 && (input.dailyLimit.toIntOrNull() ?: 0) in 1..30 && input.mode in setOf("review", "auto") &&
        (input.mode != "auto" || input.autoConsent && input.facts.trim().length >= 10)
    /** Exact public redirect URL for display/copy/open, never an OAuth start URL. */
    fun callbackUrl(value: String, base: String): Boolean = runCatching {
        val origin = java.net.URI(base.trimEnd('/'))
        origin.scheme == "https" && !origin.host.isNullOrBlank() && origin.port == -1 && origin.rawUserInfo == null &&
            origin.rawPath.isNullOrEmpty() && origin.rawQuery == null && origin.rawFragment == null &&
            value == "$origin/functions/v1/tiktok-oauth/callback/"
    }.getOrDefault(false)
    fun startUrl(value: String, base: String): Boolean = runCatching {
        val expected = java.net.URI(base.trimEnd('/') + "/functions/v1/tiktok-oauth/start/")
        val actual = java.net.URI(value)
        actual.scheme == "https" && actual.host == expected.host && actual.port == -1 && actual.rawUserInfo == null &&
            actual.path == expected.path && actual.fragment == null && Regex("state=[a-f0-9]{64}").matches(actual.rawQuery.orEmpty())
    }.getOrDefault(false)
}

object TikTokConnectedRepository {
    suspend fun request(userId: String, action: String, data: JSONObject = JSONObject(), dispatch: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        check(AuthRepository.currentUserId() == userId) { "Sesi akun berubah. Buka ulang alat ini." }
        val token = AuthRepository.currentAccessToken() ?: error("Login kembali diperlukan.")
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        check(base.startsWith("https://")) { "Layanan belum dikonfigurasi." }
        val body = data.put("action", action).toString().toByteArray(Charsets.UTF_8)
        val conn = (URL("$base/functions/v1/${if (dispatch) "tiktok-dispatch" else if (action.startsWith("admin_")) "tiktok-admin" else "tiktok-connect"}").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; instanceFollowRedirects = false; connectTimeout = 15_000; readTimeout = 115_000
            doOutput = true; setFixedLengthStreamingMode(body.size)
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Content-Type", "application/json"); setRequestProperty("Accept", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(AuthRepository.currentUserId() == userId) { "Sesi akun berubah. Hasil tidak ditampilkan." }
            val result = runCatching { JSONObject(text) }.getOrNull()
            check(status in 200..299) { result?.optString("error")?.takeIf { it.isNotBlank() }?.take(500) ?: "Layanan belum tersedia ($status). Muat ulang status; jangan mengulang kiriman yang belum pasti." }
            result ?: error("Respons layanan tidak valid. Muat ulang status.")
        } catch (_: java.net.SocketTimeoutException) {
            error("Respons belum terkonfirmasi. Muat ulang riwayat dan periksa TikTok; jangan langsung mengirim ulang.")
        } finally { conn.disconnect() }
    }
    suspend fun status(uid: String): TikTokConnectedStatus {
        val r = request(uid, "status"); val c = r.optJSONObject("connection"); val s = r.optJSONObject("campaign")
        val ids = s?.optJSONArray("video_ids")
        val jobs = r.optJSONArray("jobs")
        return TikTokConnectedStatus(
            ready = r.optBoolean("ready"), connectionId = c?.optString("id").orEmpty(), displayName = c?.optString("display_name").orEmpty(),
            accountError = c?.optString("last_error").orEmpty(), running = s?.optBoolean("enabled") == true, mode = s?.optString("mode") ?: "review",
            lastPoll = s?.optString("last_poll_at")?.takeUnless { it == "null" }.orEmpty(), warning = s?.optString("last_error").orEmpty(), sends = s?.optInt("sends_today") ?: 0,
            settings = TikTokCampaignInput(videoIds = buildSet { if (ids != null) for (i in 0 until ids.length()) add(ids.optString(i)) },
                mode = s?.optString("mode") ?: "review", model = s?.optString("model").orEmpty(), tone = s?.optString("tone") ?: "friendly",
                language = s?.optString("language") ?: "id", facts = s?.optString("brand_facts").orEmpty(), dailyLimit = (s?.optInt("daily_limit") ?: 10).toString()),
            jobs = buildList { if (jobs != null) for (i in 0 until jobs.length()) {
                val j = jobs.optJSONObject(i) ?: continue
                add(TikTokJob(j.optString("id"), j.optString("video_id"), j.optString("comment_text"), j.optString("reply_text"), j.optString("note"), j.optString("state"), j.optString("created_at"), j.optString("reply_id").takeUnless { it == "null" }.orEmpty()))
            } }
        )
    }
}
