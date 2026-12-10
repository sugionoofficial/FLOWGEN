package com.flowgen.ai.reply

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** Text AI only. No TikTok token, cookie, login, account URL or send transport. */
object TikTokReplyRepository {
    suspend fun models(userId: String): ReplyModelList = withContext(Dispatchers.IO) {
        val json = request(userId, JSONObject().put("action", "models"))
        check(json.optString("mode") == "draft_only" && !json.optBoolean("automatic_sending", true)) {
            "Versi layanan draf tidak cocok. Perbarui aplikasi."
        }
        val rows = json.optJSONArray("models")
        val models = buildList {
            if (rows != null) for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val code = row.optString("code")
                if (code.isNotBlank()) add(ReplyModel(code, row.optString("name").ifBlank { code }))
            }
        }
        ReplyModelList(models, json.optString("reason"))
    }

    suspend fun draft(userId: String, input: ReplyInput, consent: Boolean): ReplyResult = withContext(Dispatchers.IO) {
        TikTokReplyPolicy.inputError(input)?.let { error(it) }
        require(consent) { "Setujui pemrosesan data oleh provider AI terlebih dahulu." }
        val json = request(userId, input.toJson().put("action", "draft").put("consent", true))
        check(json.optString("mode") == "draft_only" && !json.optBoolean("sent", true) && json.optBoolean("requires_review")) {
            "Respons layanan tidak sesuai mode draf. Tidak ada pengiriman melalui aplikasi ini."
        }
        val rows = json.optJSONArray("replies")
        val replies = buildList {
            if (rows != null) for (i in 0 until minOf(rows.length(), 3)) {
                val value = rows.optString(i).trim()
                if (TikTokReplyPolicy.canCopy(value, reviewed = true) && value !in this) add(value)
            }
        }
        check(replies.isNotEmpty()) { "Model belum menghasilkan draf yang valid. Coba model lain." }
        ReplyResult(
            replies, json.optString("review_note"), json.optString("model"), json.optString("model_name"),
            json.optJSONObject("quota")?.takeIf { it.has("remaining") }?.optInt("remaining")
        )
    }

    /** Same-UID IPC supplier is rechecked before and after every AI request. */
    suspend fun browserModels(session: () -> String): ReplyModelList = withContext(Dispatchers.IO) {
        val json = request("", JSONObject().put("action", "models"), session)
        check(json.optString("mode") == "draft_only" && !json.optBoolean("automatic_sending", true) && json.optBoolean("browser_assisted", false)) { "Layanan AI belum mendukung mode browser. Hubungi admin." }
        val rows = json.optJSONArray("models")
        ReplyModelList(buildList {
            if (rows != null) for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val code = row.optString("code")
                if (code.isNotBlank()) add(ReplyModel(code, row.optString("name").ifBlank { code }))
            }
        }, json.optString("reason"))
    }

    suspend fun browserDraft(input: ReplyInput, consent: Boolean, session: () -> String): ReplyResult = withContext(Dispatchers.IO) {
        TikTokReplyPolicy.inputError(input)?.let { error(it) }
        require(consent) { "Setujui pemrosesan teks oleh AI terlebih dahulu." }
        val json = request("", input.toJson().put("action", "browser_draft").put("consent", true), session)
        check(json.optString("mode") == "browser_assisted" && json.opt("sent") == false && json.optString("model") == input.model) { "Layanan belum mendukung mode browser. Tidak ada pengiriman." }
        val rows = json.optJSONArray("replies") ?: error("Draf AI tidak valid.")
        val reply = rows.optString(0).trim()
        check(TikTokReplyPolicy.canCopy(reply, true)) { "Draf AI tidak valid." }
        ReplyResult(listOf(reply), json.optString("review_note").take(400), input.model, json.optString("model_name"),
            json.optJSONObject("quota")?.optInt("remaining"),
            json.opt("auto_safe") == true && json.opt("requires_review") == false)
    }

    private fun request(userId: String, body: JSONObject, browserSession: (() -> String)? = null): JSONObject {
        fun session(): String {
            if (browserSession != null) return browserSession()
            require(AuthRepository.currentUserId() == userId) { "Sesi akun berubah. Buka ulang alat ini." }
            return AuthRepository.currentAccessToken() ?: error("Silakan login kembali.")
        }
        val token = session()
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "Layanan AI belum dikonfigurasi." }
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val conn = (URL("$base/functions/v1/tiktok-ai-reply").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 80_000
            doOutput = true
            instanceFollowRedirects = false
            setFixedLengthStreamingMode(bytes.size)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            session() // Revoked/changed main-process login discards the result.
            val result = runCatching { JSONObject(text) }.getOrNull()
            check(status in 200..299) {
                result?.optString("error")?.takeIf { it.isNotBlank() }?.take(500)
                    ?: "Layanan draf belum dapat dihubungi ($status). Tidak ada komentar yang dikirim."
            }
            return result ?: error("Respons layanan draf tidak valid.")
        } catch (_: SocketTimeoutException) {
            error("Permintaan terlalu lama. Tidak ada komentar yang dikirim. Coba lagi nanti.")
        } finally { conn.disconnect() }
    }
}

internal fun ReplyInput.toJson(): JSONObject = JSONObject()
    .put("comment", comment).put("post_context", postContext).put("brand_facts", brandFacts)
    .put("tone", tone).put("language", language).put("model", model)

internal fun replyInputFromJson(json: JSONObject): ReplyInput = ReplyInput(
    json.optString("comment"), json.optString("post_context"), json.optString("brand_facts"),
    json.optString("tone", "friendly"), json.optString("language", "id"), json.optString("model")
)
