package com.flowgen.ai.account

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/** Akun MaxAdz (email+password) yang dikelola Owner/Admin. */
data class MaxAdzAccount(
    val id: Int,
    val label: String,
    val email: String,
    val points: Long?,
    val status: String,
    val isActive: Boolean,
    val lastError: String,
    val useCount: Long,
    val lastUsedAt: String
)

/** Model video dari GET /creation/options (id kosong = model urut pertama server). */
data class MaxAdzModel(val id: String, val name: String)

/**
 * Konfigurasi generate dari GET /creation/options. Bentuk respons tidak dijanjikan
 * stabil, jadi parser-nya defensif (jelajahi JSON, kumpulkan kandidat) dan selalu
 * jatuh ke default yang masuk akal bila bagiannya tidak dikenali.
 */
data class MaxAdzOptions(
    val models: List<MaxAdzModel>,
    val ratios: List<String>,
    val resolutions: List<String>,
    val durations: List<Int>,
    val maxRefImages: Int
) {
    companion object {
        val DEFAULT = MaxAdzOptions(
            models = listOf(MaxAdzModel("", "Model default")),
            ratios = listOf("9:16", "1:1", "16:9"),
            resolutions = listOf("720p", "1080p"),
            durations = listOf(5, 10),
            maxRefImages = 4
        )

        private val RATIO_RE = Regex("^\\d{1,2}:\\d{1,2}$")
        private val RES_RE = Regex("^\\d{3,4}[pP]$")

        fun from(raw: JSONObject?): MaxAdzOptions {
            if (raw == null) return DEFAULT
            val models = linkedMapOf<String, MaxAdzModel>()
            val ratios = linkedSetOf<String>()
            val resolutions = linkedSetOf<String>()
            val durations = linkedSetOf<Int>()
            var maxRef = 0

            fun walk(node: Any?, key: String) {
                when (node) {
                    is JSONObject -> {
                        val k = key.lowercase()
                        val mid = node.optString("modelId").ifBlank { node.optString("model_id") }
                        val mname = node.optString("displayName").ifBlank {
                            node.optString("modelName").ifBlank { node.optString("name") }
                        }
                        val modelShaped = mid.isNotBlank() && mname.isNotBlank() &&
                            (node.has("modelId") || node.has("model_id") ||
                                node.has("displayName") || k.contains("model"))
                        if (modelShaped && !k.contains("sku") && !k.contains("failure")) {
                            models[mid] = MaxAdzModel(mid, mname)
                        }
                        val mr = when {
                            node.has("maxRefImages") -> node.optInt("maxRefImages")
                            node.has("max_ref_images") -> node.optInt("max_ref_images")
                            else -> 0
                        }
                        if (mr in 1..10) maxRef = maxOf(maxRef, mr)
                        val it = node.keys()
                        while (it.hasNext()) {
                            val ck = it.next()
                            walk(node.opt(ck), ck)
                        }
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) walk(node.opt(i), key)
                    }
                    is String -> {
                        val v = node.trim()
                        val k = key.lowercase()
                        when {
                            RATIO_RE.matches(v) &&
                                (k.contains("ratio") || k.contains("size") || k.contains("aspect") || ratios.isEmpty()) ->
                                ratios.add(v)
                            RES_RE.matches(v) && (k.contains("resolution") || k.contains("res") || resolutions.isEmpty()) ->
                                resolutions.add(v.lowercase())
                        }
                    }
                    is Number -> {
                        val v = node.toInt()
                        if (key.lowercase().contains("duration") && v in 1..60) durations.add(v)
                    }
                }
            }
            walk(raw, "")

            // Preferensi: urutkan ratio yang umum lebih dulu, resolution naik.
            val ratioOrder = listOf("9:16", "16:9", "1:1", "4:3", "3:4")
            val ratioList = ratios.sortedBy { ratioOrder.indexOf(it).let { i -> if (i < 0) 99 else i } }
                .ifEmpty { DEFAULT.ratios }
            val resList = resolutions.sorted().ifEmpty { DEFAULT.resolutions }
            val durList = durations.sorted().ifEmpty { DEFAULT.durations }
            val modelList = models.values.toList().ifEmpty { DEFAULT.models }
            return MaxAdzOptions(
                models = modelList,
                ratios = ratioList,
                resolutions = resList,
                durations = durList,
                maxRefImages = if (maxRef in 1..10) maxRef else 10
            )
        }
    }
}

data class MaxAdzEstimate(
    val points: Long?,
    val originalPoints: Long?,
    val discountPercent: Int?,
    val modelName: String
)

/** Satu record di riwayat MaxAdz (status: 0=berjalan 1=sukses 2=gagal). */
data class MaxAdzRecord(
    val id: String,
    /** Akun MaxAdz pemilik record (polling status wajib ke akun yang sama). */
    val accountId: Int,
    val status: Int,
    val prompt: String,
    val resultUrl: String,
    val coverUrl: String,
    val errorMsg: String,
    val modelName: String,
    val ratio: String,
    val resolution: String,
    val duration: Int,
    val createdAt: String
) {
    val done: Boolean get() = status == 1 || status == 2
    val success: Boolean get() = status == 1
}

/** Hasil submit: recordId + akun MaxAdz yang menjalankannya. */
data class MaxAdzSubmit(val recordId: String, val accountId: Int)

/**
 * MaxAdz Video — semua panggilan lewat edge function `maxadz`; kredensial & token
 * MaxAdz hanya ada di server (tabel maxadz_accounts) dan tidak pernah dikirim ke HP.
 */
object MaxAdzRepository {
    private const val FUNCTION = "maxadz"

    // ---- Admin Center → Provider → MaxAdz -------------------------------------
    suspend fun accounts(): List<MaxAdzAccount> = withContext(Dispatchers.IO) {
        val arr = call(JSONObject().put("action", "accounts")).optJSONArray("accounts") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
                add(
                    MaxAdzAccount(
                        id = o.optInt("id"), label = s("label"), email = s("email"),
                        points = if (o.isNull("points")) null else o.optLong("points"),
                        status = s("status").ifBlank { "active" },
                        isActive = o.optBoolean("is_active", true),
                        lastError = s("last_error"), useCount = o.optLong("use_count"),
                        lastUsedAt = s("last_used_at")
                    )
                )
            }
        }
    }

    /**
     * Tambah akun MaxAdz. Tanpa [verificationCode] → uji login email+password.
     * Dengan kode: [purpose] "register" (daftar akun baru via OTP) atau
     * "reset" (lupa password → reset via OTP lalu login).
     */
    suspend fun create(
        label: String,
        email: String,
        password: String,
        verificationCode: String? = null,
        purpose: String? = null
    ): Int = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "create").put("label", label)
            .put("email", email).put("password", password)
        if (!verificationCode.isNullOrBlank()) body.put("verification_code", verificationCode.trim())
        if (!purpose.isNullOrBlank()) body.put("purpose", purpose)
        call(body, timeoutMs = 90_000)
            .optInt("id").also { require(it > 0) { "Server tidak mengembalikan ID akun." } }
    }

    /** Kirim kode OTP email MaxAdz: purpose "register" (akun baru) atau "reset" (lupa password). */
    suspend fun sendCode(email: String, purpose: String) = withContext(Dispatchers.IO) {
        call(
            JSONObject().put("action", "send_code").put("email", email).put("purpose", purpose),
            timeoutMs = 120_000
        ); Unit
    }

    /**
     * Simpan sesi hasil login lewat situs resmi MaxAdz (WebView).
     * Server memvalidasi token ke MaxAdz lalu menyimpan/memperbarui baris akun.
     */
    suspend fun saveSession(
        label: String,
        email: String,
        accessToken: String,
        refreshToken: String
    ): Int = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "save_session")
            .put("label", label).put("email", email)
            .put("access_token", accessToken)
        if (refreshToken.isNotBlank()) body.put("refresh_token", refreshToken)
        call(body, timeoutMs = 60_000)
            .optInt("id").also { require(it > 0) { "Server tidak mengembalikan ID akun." } }
    }

    suspend fun setActive(id: Int, active: Boolean) = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "set_active").put("id", id).put("active", active)); Unit
    }

    suspend fun delete(id: Int) = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "delete").put("id", id)); Unit
    }

    suspend fun checkBalance(id: Int? = null) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "balance")
        if (id != null) body.put("id", id)
        call(body, timeoutMs = 120_000); Unit
    }

    // ---- Generate → MaxAdz Video ----------------------------------------------
    suspend fun options(): MaxAdzOptions = withContext(Dispatchers.IO) {
        MaxAdzOptions.from(call(JSONObject().put("action", "options"), timeoutMs = 60_000).optJSONObject("options"))
    }

    suspend fun points(): Long = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "points")).optLong("balance", 0L)
    }

    suspend fun estimate(
        modelId: String?,
        ratio: String?,
        resolution: String?,
        duration: Int?,
        refImageCount: Int
    ): MaxAdzEstimate = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "estimate").put("mode", 2).put("ref_image_count", refImageCount)
        if (!modelId.isNullOrBlank()) body.put("model_id", modelId)
        if (!ratio.isNullOrBlank()) body.put("ratio", ratio)
        if (!resolution.isNullOrBlank()) body.put("resolution", resolution)
        if (duration != null && duration > 0) body.put("duration", duration)
        val e = call(body, timeoutMs = 60_000).optJSONObject("estimate") ?: JSONObject()
        MaxAdzEstimate(
            points = if (e.isNull("points")) null else e.optLong("points"),
            originalPoints = if (e.isNull("originalPoints")) null else e.optLong("originalPoints"),
            discountPercent = if (e.isNull("discountPercent")) null else e.optInt("discountPercent"),
            modelName = e.optString("modelName").takeUnless { it == "null" }.orEmpty()
        )
    }

    /** Kirim generate video → record_id (poin dibekukan server). */
    suspend fun submit(
        prompt: String,
        modelId: String?,
        ratio: String?,
        resolution: String?,
        duration: Int?,
        refImages: List<String>
    ): MaxAdzSubmit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "submit").put("prompt", prompt).put("mode", 2)
        if (!modelId.isNullOrBlank()) body.put("model_id", modelId)
        if (!ratio.isNullOrBlank()) body.put("ratio", ratio)
        if (!resolution.isNullOrBlank()) body.put("resolution", resolution)
        if (duration != null && duration > 0) body.put("duration", duration)
        if (refImages.isNotEmpty()) body.put("ref_images", JSONArray(refImages))
        val data = call(body, timeoutMs = 120_000)
        val recordId = data.optString("record_id")
        require(recordId.isNotBlank()) { "Server tidak mengembalikan ID hasil generate." }
        MaxAdzSubmit(recordId, data.optInt("account_id", 0))
    }

    /** Poll status. [accountId] = akun pemilik record (dari submit/list) — penting saat multi-akun. */
    suspend fun status(recordId: String, accountId: Int? = null): MaxAdzRecord = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "status").put("record_id", recordId)
        if (accountId != null && accountId > 0) body.put("account_id", accountId)
        parseRecord(call(body).optJSONObject("record"))
    }

    suspend fun list(pageNum: Int = 1, pageSize: Int = 20): List<MaxAdzRecord> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "list").put("page_num", pageNum).put("page_size", pageSize)
        val arr = call(body).optJSONArray("records") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(parseRecord(it)) }
            }
        }
    }

    /** Upload gambar referensi (hasil compress JPEG) → URL permanen MaxAdz. */
    suspend fun upload(bytes: ByteArray, mime: String = "image/jpeg"): String = withContext(Dispatchers.IO) {
        val b64 = Base64.getEncoder().encodeToString(bytes)
        val body = JSONObject().put("action", "upload").put("image_base64", b64).put("mime", mime)
        call(body, timeoutMs = 120_000).optString("url")
            .also { require(it.startsWith("http")) { "Upload gambar referensi gagal." } }
    }

    private fun parseRecord(o: JSONObject?): MaxAdzRecord {
        requireNotNull(o) { "Respons status kosong." }
        fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
        return MaxAdzRecord(
            id = s("id"),
            accountId = o.optInt("account_id", 0),
            status = o.optInt("status", 0),
            prompt = s("prompt"),
            resultUrl = s("result_url").takeIf { it.startsWith("http") }.orEmpty(),
            coverUrl = s("cover_url").takeIf { it.startsWith("http") }.orEmpty(),
            errorMsg = s("error_msg"),
            modelName = s("model_name"),
            ratio = s("ratio"),
            resolution = s("resolution"),
            duration = o.optInt("duration", 0),
            createdAt = s("created_at")
        )
    }

    // ---- HTTP -----------------------------------------------------------------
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
                throw IllegalStateException(detail ?: "Layanan MaxAdz gagal ($code).")
            }
            return json ?: JSONObject()
        } finally {
            connection.disconnect()
        }
    }
}
