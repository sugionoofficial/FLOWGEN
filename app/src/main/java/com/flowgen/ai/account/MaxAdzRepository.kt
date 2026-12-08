package com.flowgen.ai.account

import android.graphics.Bitmap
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
    /** Model video (dipakai tab Video). */
    val models: List<MaxAdzModel>,
    /** Model gambar (dipakai tab Gambar). */
    val imageModels: List<MaxAdzModel>,
    /** Rasio video: 9:16 / 16:9 / … */
    val ratios: List<String>,
    /** Rasio/ukuran gambar: 1:1 / 16:9 / 2:3 / … */
    val imageRatios: List<String>,
    /** Kualitas gambar: 1K / 2K / 4K. */
    val qualities: List<String>,
    val resolutions: List<String>,
    val durations: List<Int>,
    val maxRefImages: Int
) {
    companion object {
        val DEFAULT = MaxAdzOptions(
            models = listOf(MaxAdzModel("", "Model default")),
            imageModels = listOf(MaxAdzModel("", "Model default")),
            ratios = listOf("9:16", "1:1", "16:9"),
            imageRatios = listOf("1:1", "9:16", "16:9"),
            qualities = listOf("1K", "2K", "4K"),
            resolutions = listOf("720p", "1080p"),
            durations = listOf(5, 10),
            maxRefImages = 4
        )

        private val RATIO_RE = Regex("^\\d{1,2}:\\d{1,2}$")
        private val RES_RE = Regex("^\\d{3,4}[pP]$")

        /**
         * Bentuk baru (diketahui pasti): top-level `imageModels` + `videoModels`
         * dengan schemesByMode/schemes → parsing terpisah per jenis generate.
         */
        fun from(raw: JSONObject?): MaxAdzOptions {
            if (raw == null) return DEFAULT
            val videoArr = raw.optJSONArray("videoModels")
            val imageArr = raw.optJSONArray("imageModels")
            if (videoArr == null && imageArr == null) return legacyFrom(raw)

            fun modelsOf(arr: JSONArray?): List<MaxAdzModel> {
                val out = linkedMapOf<String, MaxAdzModel>()
                for (i in 0 until (arr?.length() ?: 0)) {
                    val o = arr?.optJSONObject(i) ?: continue
                    val id = o.optString("modelId")
                    if (id.isBlank()) continue
                    val name = o.optString("displayName").ifBlank { o.optString("modelName") }
                    out[id] = MaxAdzModel(id, name.ifBlank { id })
                }
                return out.values.toList().ifEmpty { DEFAULT.models }
            }

            val ratios = linkedSetOf<String>()
            val imageRatios = linkedSetOf<String>()
            val resolutions = linkedSetOf<String>()
            val qualities = linkedSetOf<String>()
            val durations = linkedSetOf<Int>()
            var maxRef = 0

            fun readSchemes(schemes: JSONArray?, video: Boolean) {
                for (i in 0 until (schemes?.length() ?: 0)) {
                    val s = schemes?.optJSONObject(i) ?: continue
                    val c = s.optJSONObject("constraints")
                    fun arr(key: String): List<String> {
                        val a = c?.optJSONArray(key) ?: return emptyList()
                        return buildList { for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotBlank() }?.let { add(it) } }
                    }
                    if (video) {
                        ratios.addAll(arr("ratio"))
                        resolutions.addAll(arr("resolution"))
                    } else {
                        imageRatios.addAll(arr("size"))
                        qualities.addAll(arr("quality"))
                    }
                    val dr = s.optJSONObject("durationRange")
                    if (dr != null) {
                        val min = dr.optInt("min"); val max = dr.optInt("max")
                        if (min in 1..120) durations.add(min)
                        if (max in 1..120) durations.add(max)
                    }
                    val skus = s.optJSONArray("skus")
                    for (j in 0 until (skus?.length() ?: 0)) {
                        val sku = skus?.optJSONObject(j) ?: continue
                        listOf(sku.optInt("min_duration"), sku.optInt("max_duration")).forEach {
                            if (it in 1..120) durations.add(it)
                        }
                    }
                }
            }

            for (i in 0 until (videoArr?.length() ?: 0)) {
                val m = videoArr?.optJSONObject(i) ?: continue
                if (m.optInt("maxRefImages") in 1..10) maxRef = maxOf(maxRef, m.optInt("maxRefImages"))
                readSchemes(m.optJSONArray("schemes"), video = true)
            }
            for (i in 0 until (imageArr?.length() ?: 0)) {
                val m = imageArr?.optJSONObject(i) ?: continue
                if (m.optInt("maxRefImages") in 1..10) maxRef = maxOf(maxRef, m.optInt("maxRefImages"))
                val byMode = m.optJSONObject("schemesByMode") ?: continue
                val it2 = byMode.keys()
                while (it2.hasNext()) readSchemes(byMode.optJSONArray(it2.next()), video = false)
            }

            fun order(list: Set<String>, pref: List<String>): List<String> =
                list.sortedBy { pref.indexOf(it).let { i -> if (i < 0) 99 else i } }

            val ratioPref = listOf("9:16", "16:9", "1:1", "4:3", "3:4", "21:9")
            val sizePref = listOf("1:1", "9:16", "16:9", "4:3", "3:4", "2:3", "3:2", "16:9")
            val qualityPref = listOf("1K", "2K", "4K")
            return MaxAdzOptions(
                models = modelsOf(videoArr).ifEmpty { DEFAULT.models },
                imageModels = modelsOf(imageArr).ifEmpty { DEFAULT.imageModels },
                ratios = order(ratios, ratioPref).ifEmpty { DEFAULT.ratios },
                imageRatios = order(imageRatios, sizePref).ifEmpty { order(ratios, ratioPref).ifEmpty { DEFAULT.imageRatios } },
                qualities = order(qualities, qualityPref).ifEmpty { DEFAULT.qualities },
                resolutions = resolutions.sorted().ifEmpty { DEFAULT.resolutions },
                durations = durations.sorted().ifEmpty { DEFAULT.durations },
                maxRefImages = if (maxRef in 1..10) maxRef else 10
            )
        }

        /** Fallback parser lama bila respons tidak punya imageModels/videoModels. */
        private fun legacyFrom(raw: JSONObject?): MaxAdzOptions {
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
                imageModels = DEFAULT.imageModels,
                ratios = ratioList,
                imageRatios = ratioList.ifEmpty { DEFAULT.imageRatios },
                qualities = DEFAULT.qualities,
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
    /** 1=gambar, 2=video. */
    val type: Int,
    val status: Int,
    val prompt: String,
    val resultUrl: String,
    val coverUrl: String,
    val errorMsg: String,
    val modelName: String,
    val ratio: String,
    val quality: String,
    val resolution: String,
    val duration: Int,
    val createdAt: String
) {
    val done: Boolean get() = status == 1 || status == 2
    val success: Boolean get() = status == 1
    val isImage: Boolean get() = type == 1
}

/** Item daftar template (type: 1=gambar 2=video). */
data class MaxAdzTemplate(
    val id: String,
    val type: Int,
    val name: String,
    val coverUrl: String,
    val previewVideoUrl: String,
    val likes: Long,
    /** Video contoh bila pratinjau video tidak tersedia (nama field beda versi API). */
    val sampleVideoUrl: String = ""
) {
    /** URL video untuk kartu pratinjau mengambang (autoplay); kosong = pakai cover. */
    val playableVideoUrl: String get() = previewVideoUrl.ifBlank { sampleVideoUrl }
}

data class MaxAdzTemplateCategory(val id: Int, val name: String)

/** Detail template — preset yang diisi ke form generate. */
data class MaxAdzTemplateDetail(
    val id: String,
    val type: Int,
    val name: String,
    val prompt: String,
    val modelId: String,
    val ratio: String,
    val quality: String,
    val resolution: String,
    val duration: Int,
    val refImages: List<String>,
    val guideText: String
)

/** Hasil submit: recordId + akun MaxAdz yang menjalankannya. */
data class MaxAdzSubmit(val recordId: String, val accountId: Int)

/**
 * Satu berkas referensi yang siap dikirim: foto (JPEG hasil compress) atau video.
 * [preview] hanya untuk gambar (thumbnail di UI); video ditandai [isVideo].
 */
data class MaxAdzRef(
    val bytes: ByteArray,
    val mime: String,
    val name: String,
    val isVideo: Boolean,
    val preview: Bitmap? = null,
    /** Asal berkas (label ramah di UI). */
    val label: String = "",
    /** Video referensi dari link TikTok/Facebook (bukan picker/galeri). */
    val fromUrl: String = ""
) {
    val sizeText: String get() = when {
        bytes.size >= 1024 * 1024 -> "%.1f MB".format(bytes.size / 1048576.0)
        else -> "${bytes.size / 1024} KB"
    }
}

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
        purpose: String? = null,
        inviteCode: String? = null
    ): Int = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "create").put("label", label)
            .put("email", email).put("password", password)
        if (!verificationCode.isNullOrBlank()) body.put("verification_code", verificationCode.trim())
        if (!purpose.isNullOrBlank()) body.put("purpose", purpose)
        if (!inviteCode.isNullOrBlank()) body.put("invite_code", inviteCode.trim())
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
        refImageCount: Int,
        mode: Int = 2,
        quality: String? = null
    ): MaxAdzEstimate = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "estimate").put("mode", mode).put("ref_image_count", refImageCount)
        if (!modelId.isNullOrBlank()) body.put("model_id", modelId)
        if (!ratio.isNullOrBlank()) body.put("ratio", ratio)
        if (!quality.isNullOrBlank()) body.put("quality", quality)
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

    /** Kirim generate (mode 2=video, 1=gambar) → record_id (poin dibekukan server). */
    suspend fun submit(
        prompt: String,
        modelId: String?,
        ratio: String?,
        resolution: String?,
        duration: Int?,
        refImages: List<String>,
        mode: Int = 2,
        quality: String? = null,
        templateId: String? = null
    ): MaxAdzSubmit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "submit").put("prompt", prompt).put("mode", mode)
        if (!modelId.isNullOrBlank()) body.put("model_id", modelId)
        if (!ratio.isNullOrBlank()) body.put("ratio", ratio)
        if (!quality.isNullOrBlank()) body.put("quality", quality)
        if (!resolution.isNullOrBlank()) body.put("resolution", resolution)
        if (duration != null && duration > 0) body.put("duration", duration)
        if (!templateId.isNullOrBlank()) body.put("template_id", templateId)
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

    /** [type] 1=gambar, 2=video; null → semua jenis. */
    suspend fun list(pageNum: Int = 1, pageSize: Int = 20, type: Int? = 2): List<MaxAdzRecord> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "list").put("page_num", pageNum).put("page_size", pageSize)
        if (type != null) body.put("type", type)
        val arr = call(body).optJSONArray("records") ?: JSONArray()
        // Akun MaxAdz ganda (email sama, dua baris aktif) mengembalikan record yang
        // sama dua kali → riwayat tampil dobel. Satu record = satu baris.
        val seen = HashSet<String>()
        buildList {
            for (i in 0 until arr.length()) {
                val rec = arr.optJSONObject(i)?.let { parseRecord(it) } ?: continue
                if (rec.id.isBlank()) continue
                if (seen.add(rec.id)) add(rec)
            }
        }
    }

    /**
     * Upload referensi (gambar hasil compress, atau berkas video apa adanya) →
     * URL permanen MaxAdz. [name] = nama berkas dengan ekstensi yang cocok.
     */
    suspend fun upload(bytes: ByteArray, mime: String = "image/jpeg", name: String? = null): String =
        withContext(Dispatchers.IO) {
            val b64 = Base64.getEncoder().encodeToString(bytes)
            val body = JSONObject().put("action", "upload").put("image_base64", b64).put("mime", mime)
            if (!name.isNullOrBlank()) body.put("name", name)
            call(body, timeoutMs = 180_000).optString("url")
                .also { require(it.startsWith("http")) { "Upload referensi gagal." } }
        }

    /**
     * Info video referensi (durasi/resolusi) — dasar penentuan timestamp frame.
     * Dipakai untuk video referensi sebelum generate video.
     */
    suspend fun videoInfo(bytes: ByteArray, name: String, mime: String): Map<String, Any?> =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("action", "video_info")
                .put("file_base64", Base64.getEncoder().encodeToString(bytes))
                .put("mime", mime).put("name", name)
            val info = call(body, timeoutMs = 180_000).optJSONObject("info") ?: JSONObject()
            val out = mutableMapOf<String, Any?>()
            for (k in info.keys()) {
                val v = info.opt(k)
                if (v != null && v != JSONObject.NULL) out[k] = v
            }
            out
        }

    /**
     * Ambil frame video referensi pada [timestamps] detik → daftar URL gambar.
     * MaxAdz memakai frame ini sebagai acuan adegan/gerakan (bukan video mentah).
     */
    suspend fun extractFrames(
        bytes: ByteArray,
        name: String,
        mime: String,
        timestamps: List<Double>
    ): List<String> = withContext(Dispatchers.IO) {
        val ts = JSONArray(); timestamps.forEach { ts.put(it) }
        val body = JSONObject().put("action", "video_frames")
            .put("file_base64", Base64.getEncoder().encodeToString(bytes))
            .put("mime", mime).put("name", name).put("timestamps", ts)
        val arr = call(body, timeoutMs = 240_000).optJSONArray("frames") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("url")
                    ?.takeIf { it.startsWith("http") }?.let { add(it) }
            }
        }
    }

    private fun parseRecord(o: JSONObject?): MaxAdzRecord {
        requireNotNull(o) { "Respons status kosong." }
        fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
        return MaxAdzRecord(
            id = s("id"),
            accountId = o.optInt("account_id", 0),
            type = o.optInt("type", 2),
            status = o.optInt("status", 0),
            prompt = s("prompt"),
            resultUrl = s("result_url").takeIf { it.startsWith("http") }.orEmpty(),
            coverUrl = s("cover_url").takeIf { it.startsWith("http") }.orEmpty(),
            errorMsg = s("error_msg"),
            modelName = s("model_name"),
            ratio = s("ratio"),
            quality = s("quality"),
            resolution = s("resolution"),
            duration = o.optInt("duration", 0),
            createdAt = s("created_at")
        )
    }

    // ---- Template -------------------------------------------------------------
    suspend fun templateCategories(): List<MaxAdzTemplateCategory> = withContext(Dispatchers.IO) {
        val arr = call(JSONObject().put("action", "template_categories"), timeoutMs = 45_000)
            .optJSONArray("categories") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(MaxAdzTemplateCategory(o.optInt("id"), o.optString("name")))
            }
        }
    }

    suspend fun templates(
        pageNum: Int = 1,
        pageSize: Int = 24,
        type: Int? = null,
        categoryId: Int? = null,
        keyword: String? = null
    ): Pair<List<MaxAdzTemplate>, Int> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "templates")
            .put("page_num", pageNum).put("page_size", pageSize)
        if (type != null) body.put("type", type)
        if (categoryId != null) body.put("category_id", categoryId)
        if (!keyword.isNullOrBlank()) body.put("keyword", keyword)
        val data = call(body, timeoutMs = 45_000).optJSONObject("templates") ?: JSONObject()
        val arr = data.optJSONArray("records") ?: JSONArray()
        val list = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
                add(
                    MaxAdzTemplate(
                        id = s("id"), type = o.optInt("type", 2), name = s("name"),
                        coverUrl = s("coverUrl").ifBlank { s("cover_url") }
                            .takeIf { it.startsWith("http") }.orEmpty(),
                        previewVideoUrl = s("previewVideoUrl").ifBlank { s("preview_video_url") }
                            .takeIf { it.startsWith("http") }.orEmpty(),
                        likes = o.optLong("likes"),
                        sampleVideoUrl = s("sampleVideoUrl").ifBlank { s("videoUrl") }
                            .ifBlank { s("video_url") }.takeIf { it.startsWith("http") }.orEmpty()
                    )
                )
            }
        }
        list to data.optInt("total", list.size)
    }

    suspend fun templateDetail(templateId: String): MaxAdzTemplateDetail = withContext(Dispatchers.IO) {
        val o = call(
            JSONObject().put("action", "template_detail").put("template_id", templateId),
            timeoutMs = 45_000
        ).optJSONObject("template")
        requireNotNull(o) { "Detail template tidak ditemukan." }
        fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
        val refs = buildList {
            val a = o.optJSONArray("refImages") ?: return@buildList
            for (i in 0 until a.length()) {
                val r = a.optJSONObject(i) ?: continue
                val u = r.optString("imageUrl").ifBlank { r.optString("url") }
                if (u.startsWith("http")) add(u)
            }
        }
        MaxAdzTemplateDetail(
            id = s("id"), type = o.optInt("type", 2), name = s("name"),
            prompt = s("prompt"), modelId = s("modelId"), ratio = s("ratio"),
            quality = s("quality"), resolution = s("resolution"),
            duration = o.optInt("duration"), refImages = refs, guideText = s("guideText")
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
