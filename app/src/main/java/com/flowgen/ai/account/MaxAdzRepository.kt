package com.flowgen.ai.account

import android.graphics.Bitmap
import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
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
) {
    val quarantined: Boolean get() = status.equals("submit_unknown", ignoreCase = true)
    val ready: Boolean get() = isActive && status.equals("active", ignoreCase = true)
}

internal fun maxAdzRecoveryError(detail: String?): String = when {
    detail == null -> "Pemulihan akun MaxAdz gagal. Coba lagi."
    detail.contains("staff_required", true) || detail.contains("permission denied", true) -> "Hanya admin atau owner yang dapat memulihkan akun."
    detail.contains("consent_required", true) -> "Konfirmasi pemeriksaan riwayat MaxAdz diperlukan."
    detail.contains("account_not_found", true) -> "Akun MaxAdz tidak ditemukan. Muat ulang daftar."
    detail.contains("account_not_quarantined", true) -> "Akun tidak sedang ditahan. Muat ulang daftar."
    detail.contains("account_retiring", true) -> "Akun sedang dipensiunkan karena kredit. Jangan dipulihkan."
    detail.contains("account_busy", true) -> "Akun masih mengerjakan tugas. Tunggu hingga selesai."
    else -> detail
}

/** A missing accounts array is an API error, never a successful empty account list. */
internal fun parseMaxAdzAccounts(response: JSONObject): List<MaxAdzAccount> {
    val arr = response.optJSONArray("accounts") ?: run {
        val detail = response.optString("error").takeIf { it.isNotBlank() && it != "null" }
            ?: response.optString("message").takeIf { it.isNotBlank() && it != "null" }
        throw IllegalStateException(detail ?: "Respons daftar akun MaxAdz tidak valid.")
    }
    return buildList {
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

data class MaxAdzBalanceResult(val id: Int, val points: Long?, val error: String? = null) {
    val ok: Boolean get() = points != null && error == null
}

private fun maxAdzBalanceText(o: JSONObject, key: String): String? =
    o.optString(key).takeIf { it.isNotBlank() && it != "null" }

private fun maxAdzVerifiedPoints(value: Any?): Long? = when (value) {
    is Byte, is Short, is Int, is Long -> (value as Number).toLong().takeIf { it >= 0 }
    is Number -> runCatching { value.toString().toBigDecimal().longValueExact() }.getOrNull()?.takeIf { it >= 0 }
    is String -> if (value.trim().matches(Regex("[0-9]+"))) value.trim().toLongOrNull() else null
    else -> null
}

/** HTTP 200 can still contain an embedded per-account failure (older admin function). */
internal fun parseMaxAdzBalances(response: JSONObject, requestedId: Int? = null): List<MaxAdzBalanceResult> {
    val fallback = "Respons saldo MaxAdz tidak valid. Saldo lama tidak diubah."
    val topError = maxAdzBalanceText(response, "error") ?: maxAdzBalanceText(response, "message")
    val arr = response.optJSONArray("accounts") ?: throw IllegalStateException(topError ?: fallback)
    val rows = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: throw IllegalStateException(fallback)
            val id = o.optInt("id", 0)
            if (id <= 0) throw IllegalStateException(fallback)
            val error = maxAdzBalanceText(o, "error")
            val value = maxAdzVerifiedPoints(o.opt("points"))
            val success = o.optBoolean("ok", false) && error == null && value != null
            add(MaxAdzBalanceResult(id, if (success) value else null, if (success) null else error ?: fallback))
        }
    }
    if (requestedId != null) {
        val row = rows.singleOrNull { it.id == requestedId }
            ?: throw IllegalStateException(topError ?: "Respons saldo akun MaxAdz tidak ditemukan. Saldo lama tidak diubah.")
        if (!row.ok) throw IllegalStateException(row.error ?: topError ?: fallback)
        if (topError != null) throw IllegalStateException(topError)
        return listOf(row)
    }
    if (topError != null) throw IllegalStateException(topError)
    if (rows.isEmpty()) throw IllegalStateException(fallback)
    return rows
}

/** Model video dari GET /creation/options (id kosong = model urut pertama server). */
data class MaxAdzModel(val id: String, val name: String)

/**
 * Batasan parameter SATU model dari `/creation/options` (`videoModels[]` /
 * `imageModels[]`). MaxAdz memvalidasi kiriman terhadap batasan model yang
 * dipilih, jadi chip di UI wajib mengikuti daftar per model — bukan gabungan
 * semua model. Nilai di luar daftar membuat server jatuh ke default (parameter
 * "tidak sesuai") atau menolak permintaan.
 */
data class MaxAdzModelSpec(
    val id: String,
    val name: String,
    /** true = model video (mode 2), false = model gambar (mode 1). */
    val video: Boolean,
    /** Rasio sah, mis. 9:16 / 16:9 / 1:1. */
    val ratios: List<String> = emptyList(),
    /** Resolusi sah (video), selalu huruf kecil: 720p / 1080p. */
    val resolutions: List<String> = emptyList(),
    /** Kualitas sah (gambar): 1K / 2K / 4K. */
    val qualities: List<String> = emptyList(),
    /** Durasi sah (detik) hasil durationRange + SKU, urut naik. */
    val durations: List<Int> = emptyList(),
    /** Batas jumlah gambar referensi model ini (0 = tidak diketahui). */
    val maxRefImages: Int = 0,
    /** capabilities dari server, mis. text2video / image2video / audio_ref. */
    val capabilities: List<String> = emptyList(),
    /** true = rentang server lebih lebar dari kuota akun (non-VIP) lalu dijepit. */
    val nonVipCapped: Boolean = false,
    /**
     * Pasangan rasio → kualitas yang benar-benar ada SKU-nya (model gambar).
     * MaxAdz tidak menerima semua kombinasi: mis. gpt-image-2.5-flare hanya
     * punya 1K untuk 3:2 dan 4K untuk 4:3/3:4. Kosong = semua kombinasi sah.
     */
    val qualityByRatio: Map<String, List<String>> = emptyMap()
) {
    /**
     * Rentang durasi model. MaxAdz mengirim `durationRange {min,max}` — durasi
     * di ANTARA min dan max sah (mis. Seedance 2.5 4–30 dtk: 4,5,6,…,30),
     * jadi rentang dipakai lebih dulu dan [durations] hanya daftar titik pasti
     * (durationRange.values / min-max SKU) sebagai cadangan.
     */
    val minDuration: Int? get() = durations.minOrNull()
    val maxDuration: Int? get() = durations.maxOrNull()

    /** Jumlah durasi berbeda yang bisa dipilih (1 = model durasi tetap). */
    val durationChoices: Int get() = if (minDuration != null && maxDuration != null) maxDuration!! - minDuration!! + 1 else 0

    /**
     * Daftar chip durasi. Rentang lebar (mis. 4–30 dtk) dipecah jadi langkah
     * 2 detik + nilai tepi supaya chip tidak membanjiri layar; rentang pendek
     * (≤ 12 pilihan) ditampilkan lengkap.
     */
    fun durationSteps(): List<Int> {
        val lo = minDuration ?: return durations
        val hi = maxDuration ?: return durations
        if (hi <= lo) return listOf(lo)
        val count = hi - lo + 1
        val step = if (count <= 12) 1 else 2
        return buildList {
            var v = lo
            while (v < hi) { add(v); v += step }
            add(hi)
        }
    }

    /**
     * Durasi awal yang wajar: 10 dtk bila rentang model memuatnya (paling
     * hemat & paling umum), selain itu tengah rentang (mis. 16–30 → 23 dtk),
     * dan batas bawah untuk model durasi tetap.
     */
    fun defaultDuration(): Int? {
        val lo = minDuration ?: return durations.firstOrNull()
        val hi = maxDuration ?: return lo
        if (lo == hi) return lo
        if (lo <= 10 && hi >= 10) return 10
        return ((lo + hi) / 2).coerceIn(lo, hi)
    }

    /**
     * Durasi yang aman dikirim: dijepit ke rentang model. Bila model hanya
     * memberi titik pasti (tanpa rentang), nilai dirapatkan ke titik terdekat.
     */
    fun clampDuration(value: Int?): Int? {
        val lo = minDuration
        val hi = maxDuration
        if (lo != null && hi != null) {
            val v = value ?: lo
            return v.coerceIn(lo, hi)
        }
        if (durations.isEmpty()) return value?.takeIf { it > 0 }
        val v = value ?: return durations.first()
        return durations.minByOrNull { kotlin.math.abs(it - v) }
    }

    /** Rasio yang aman: pakai [value] bila sah, selain itu rasio pertama model. */
    fun clampRatio(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (v.isNotEmpty() && ratios.any { it.equals(v, true) }) {
            return ratios.first { it.equals(v, true) }
        }
        return ratios.firstOrNull()
    }

    /** Resolusi yang aman (huruf kecil). */
    fun clampResolution(value: String?): String? {
        val v = value?.trim()?.lowercase().orEmpty()
        if (v.isNotEmpty() && resolutions.any { it.equals(v, true) }) {
            return resolutions.first { it.equals(v, true) }
        }
        return resolutions.firstOrNull()
    }

    /**
     * Rasio dengan bentuk paling mendekati; dipakai untuk template lama yang
     * membawa rasio di luar daftar model (mis. 4:3 di model 16:9/9:16 → 16:9).
     * Bila semua pasangan sama-sama jauh (>0,15 selisih log), rasio pertama dipakai.
     */
    fun nearestRatio(value: String?): String? {
        if (ratios.isEmpty()) return value?.takeIf { it.isNotBlank() }
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return ratios.first()
        if (ratios.any { it.equals(v, true) }) return ratios.first { it.equals(v, true) }
        fun aspect(text: String): Double? {
            val parts = text.split(':')
            if (parts.size != 2) return null
            val a = parts[0].trim().toDoubleOrNull() ?: return null
            val b = parts[1].trim().toDoubleOrNull() ?: return null
            return if (a > 0 && b > 0) a / b else null
        }
        val want = aspect(v) ?: return ratios.first()
        val best = ratios.minByOrNull { r ->
            val got = aspect(r) ?: return@minByOrNull Double.MAX_VALUE
            kotlin.math.abs(kotlin.math.ln(got) - kotlin.math.ln(want))
        } ?: return ratios.first()
        val diff = aspect(best)?.let { kotlin.math.abs(kotlin.math.ln(it) - kotlin.math.ln(want)) } ?: 0.0
        return if (diff <= 0.35) best else ratios.first()
    }

    /** Kualitas gambar yang aman (tanpa memandang rasio). */
    fun clampQuality(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (v.isNotEmpty() && qualities.any { it.equals(v, true) }) {
            return qualities.first { it.equals(v, true) }
        }
        return qualities.firstOrNull()
    }

    /** Kualitas yang tersedia untuk [ratio] (fallback: seluruh kualitas model). */
    fun qualitiesForRatio(ratio: String?): List<String> {
        if (qualityByRatio.isEmpty()) return qualities
        val r = ratio?.trim().orEmpty()
        val exact = qualityByRatio.entries.firstOrNull { it.key.equals(r, true) }?.value
        return exact?.takeIf { it.isNotEmpty() } ?: qualities
    }

    /**
     * Kualitas yang aman untuk kombinasi rasio + kualitas. Bila kombinasi tidak
     * ada SKU-nya (mis. 3:2 + 4K di gpt-image-2.5-flare), dipilih kualitas
     * terdekat yang tersedia di rasio itu agar MaxAdz tidak menolak kiriman.
     */
    fun clampQualityFor(value: String?, ratio: String?): String? {
        val allowed = qualitiesForRatio(ratio)
        if (allowed.isEmpty()) return clampQuality(value)
        val v = value?.trim().orEmpty()
        if (v.isNotEmpty()) {
            allowed.firstOrNull { it.equals(v, true) }?.let { return it }
            // "2K" → "1K" lebih dekat daripada "4K"; urutan naik resolusi.
            val want = v.dropLast(1).toIntOrNull()
            if (want != null) {
                val near = allowed.minByOrNull { a ->
                    val got = a.dropLast(1).toIntOrNull() ?: return@minByOrNull Int.MAX_VALUE
                    kotlin.math.abs(got - want)
                }
                if (near != null) return near
            }
        }
        return allowed.first()
    }
}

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
    val maxRefImages: Int,
    /** Batasan per model — dasar validasi parameter sebelum submit. */
    val specs: List<MaxAdzModelSpec> = emptyList()
) {
    /** Batasan model terpilih; null bila server tidak mengirim detailnya. */
    fun specOf(modelId: String?, video: Boolean): MaxAdzModelSpec? {
        val list = specs.filter { it.video == video }
        if (list.isEmpty()) return null
        val id = modelId?.trim().orEmpty()
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    /** Rasio sah untuk model (fallback: daftar global). */
    fun ratiosFor(modelId: String?, video: Boolean): List<String> {
        val spec = specOf(modelId, video) ?: return if (video) ratios else imageRatios
        return spec.ratios.ifEmpty { if (video) ratios else imageRatios }
    }

    /** Resolusi sah untuk model (fallback: daftar global), huruf kecil. */
    fun resolutionsFor(modelId: String?): List<String> {
        val spec = specOf(modelId, video = true) ?: return resolutions
        return spec.resolutions.ifEmpty { resolutions }
    }

    /** Kualitas gambar sah untuk model. */
    fun qualitiesFor(modelId: String?): List<String> {
        val spec = specOf(modelId, video = false) ?: return qualities
        return spec.qualities.ifEmpty { qualities }
    }

    /** Pilihan durasi (chip) untuk model, urut naik. */
    fun durationsFor(modelId: String?): List<Int> {
        val spec = specOf(modelId, video = true) ?: return durations
        return spec.durationSteps().ifEmpty { durations }
    }

    /**
     * Model gambar default: gpt-image-2.5-flare (id 9005). Bila varian itu
     * tidak ada, dipakai gpt-image-2.5-flare VIP (id 36), lalu model urutan
     * pertama dari server — dicari lewat nama agar tetap benar antar-region.
     */
    fun defaultImageModelId(): String {
        val list = imageModels.filter { it.id.isNotBlank() }
        if (list.isEmpty()) return imageModels.firstOrNull()?.id.orEmpty()
        // 1) gpt-image-2.5-flare (varian non-VIP, id 9005).
        val plain = list.firstOrNull { it.name.trim().equals("gpt-image-2.5-flare", true) }
        // 2) varian VIP dengan nama sama (id 36, "gpt-image-2.5-flare VIP").
        val vipNamed = list.firstOrNull {
            val n = it.name.lowercase()
            n.contains("flare") && n.contains("2.5")
        }
        return plain?.id ?: vipNamed?.id ?: list.firstOrNull { it.id == "9005" }?.id
            ?: list.firstOrNull { it.id == "36" }?.id ?: list.first().id
    }

    /** Batas gambar referensi untuk model (fallback: batas global). */
    fun maxRefImagesFor(modelId: String?, video: Boolean): Int {
        val spec = specOf(modelId, video) ?: return maxRefImages
        return if (spec.maxRefImages in 1..10) spec.maxRefImages else maxRefImages
    }

    companion object {
        /**
         * Kuota durasi akun MaxAdz kita. Akun FLOWGEN BUKAN VIP, jadi meski
         * scheme model menawarkan rentang lebih lebar (MaxFlash Ultra/VIP 2.0
         * 3–15, Seedance 2.0/2.5 4–30) server hanya mengizinkan
         * `allowedMaxDurationSeconds` = 10 dtk. Batas ditegakkan di sini supaya
         * chip, estimasi, dan kiriman tidak pernah melewati kuota akun.
         */
        const val NON_VIP_MAX_DURATION = 10

        /** Urutan chip rasio di tab Gambar (elemen pertama = default). */
        val IMAGE_RATIO_PREF = listOf("1:1", "9:16", "16:9", "3:4", "4:3", "2:3", "3:2", "21:9")

        /** Urutan chip kualitas (murah → mahal); elemen pertama = default. */
        val IMAGE_QUALITY_PREF = listOf("1K", "2K", "4K")

        /** Pilihan parameter yang dipakai FLOWGEN untuk satu model video. */
        private data class VideoPolicy(
            val ratios: List<String>,
            val resolutions: List<String>,
            val maxDuration: Int = NON_VIP_MAX_DURATION
        )

        /** MaxFlash Ultra / VIP 2.0 / VIP: 16:9 lalu 9:16, default 720p. */
        private val MAXFLASH_POLICY = VideoPolicy(
            ratios = listOf("16:9", "9:16"),
            resolutions = listOf("720p", "360p", "1080p", "4k")
        )

        /** MaxFlash fast: durasi tetap 10 dtk, hanya 720p. */
        private val MAXFLASH_FAST_POLICY = VideoPolicy(
            ratios = listOf("16:9", "9:16"),
            resolutions = listOf("720p"),
            maxDuration = 10
        )

        /** Seedance 2.0 / 2.0 fast / 2.5: enam rasio, mulai 21:9. */
        private val SEEDANCE_POLICY = VideoPolicy(
            ratios = listOf("21:9", "16:9", "4:3", "1:1", "3:4", "9:16"),
            resolutions = listOf("480p", "720p", "1080p")
        )

        /** Seedance2.0 fast: 720p saja. */
        private val SEEDANCE_FAST_POLICY = VideoPolicy(
            ratios = SEEDANCE_POLICY.ratios,
            resolutions = listOf("720p")
        )

        /**
         * Kebijakan per model video, dicocokkan lewat id dulu (pasti) lalu nama
         * (bila id berubah antar-region). null = pakai apa adanya dari server
         * (tetap dijepit kuota non-VIP).
         */
        private fun videoPolicyFor(id: String, name: String): VideoPolicy? = when (id) {
            "9004", "53", "41" -> MAXFLASH_POLICY
            "30" -> MAXFLASH_FAST_POLICY
            "5", "25" -> SEEDANCE_POLICY
            "44" -> SEEDANCE_FAST_POLICY
            else -> {
                val key = name.lowercase()
                when {
                    key.contains("seedance") && key.contains("fast") -> SEEDANCE_FAST_POLICY
                    key.contains("seedance") -> SEEDANCE_POLICY
                    key.contains("maxflash") || key.contains("max flash") ->
                        if (key.contains("fast")) MAXFLASH_FAST_POLICY else MAXFLASH_POLICY
                    else -> null
                }
            }
        }

        /**
         * Urutkan nilai server mengikuti urutan kebijakan (nilai pertama =
         * default). Nilai yang tidak ada di kebijakan dibuang.
         */
        private fun orderBy(list: List<String>, pref: List<String>, ignoreCase: Boolean = true): List<String> =
            pref.mapNotNull { p -> list.firstOrNull { it.equals(p, ignoreCase) } }

        val DEFAULT = MaxAdzOptions(
            models = listOf(MaxAdzModel("", "Model default")),
            imageModels = listOf(MaxAdzModel("", "Model default")),
            ratios = listOf("9:16", "1:1", "16:9"),
            imageRatios = listOf("1:1", "9:16", "16:9"),
            qualities = listOf("1K", "2K", "4K"),
            resolutions = listOf("720p", "1080p"),
            durations = (5..10).toList(),
            maxRefImages = 4
        )

        /** capabilities model: array string atau string berkoma (mis. "text2video,image2video"). */
        private fun capsOf(o: JSONObject): List<String> {
            o.optJSONArray("capabilities")?.let { a ->
                return buildList { for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let { add(it.trim()) } }
            }
            return o.optString("capabilities").split(',', ' ', '|')
                .map { it.trim() }.filter { it.isNotEmpty() }
        }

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

            /**
             * Batasan satu scheme (SKU): ratio/resolution/size/quality, dan
             * durasi dari durationRange maupun min_duration/max_duration tiap SKU.
             * Mengembalikan nilai yang ditemukan, bukan mengubah global saja —
             * tiap model harus punya daftar sendiri.
             */
            class SchemeLimits {
                val ratios = linkedSetOf<String>()
                val resolutions = linkedSetOf<String>()
                val qualities = linkedSetOf<String>()
                val durations = linkedSetOf<Int>()
            }

            fun readSchemes(schemes: JSONArray?, video: Boolean): SchemeLimits {
                val out = SchemeLimits()
                for (i in 0 until (schemes?.length() ?: 0)) {
                    val s = schemes?.optJSONObject(i) ?: continue
                    val c = s.optJSONObject("constraints")
                    fun arr(key: String): List<String> {
                        val a = c?.optJSONArray(key) ?: return emptyList()
                        return buildList { for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotBlank() }?.let { add(it) } }
                    }
                    if (video) {
                        out.ratios.addAll(arr("ratio"))
                        out.resolutions.addAll(arr("resolution"))
                    } else {
                        out.ratios.addAll(arr("size").ifEmpty { arr("ratio") })
                        out.qualities.addAll(arr("quality"))
                    }
                    // durationRange bisa min/max atau daftar `values`/`options`.
                    s.optJSONObject("durationRange")?.let { dr ->
                        val min = dr.optInt("min"); val max = dr.optInt("max")
                        if (min in 1..120) out.durations.add(min)
                        if (max in 1..120) out.durations.add(max)
                        dr.optJSONArray("values")?.let { vs ->
                            for (k in 0 until vs.length()) {
                                val v = vs.optInt(k)
                                if (v in 1..120) out.durations.add(v)
                            }
                        }
                        dr.optJSONArray("options")?.let { vs ->
                            for (k in 0 until vs.length()) {
                                val v = vs.optInt(k)
                                if (v in 1..120) out.durations.add(v)
                            }
                        }
                    }
                    s.optJSONArray("skus")?.let { skus ->
                        for (j in 0 until skus.length()) {
                            val sku = skus.optJSONObject(j) ?: continue
                            val lo = listOf("min_duration", "minDuration", "duration")
                                .map { sku.optInt(it) }.firstOrNull { it in 1..120 }
                            val hi = listOf("max_duration", "maxDuration")
                                .map { sku.optInt(it) }.firstOrNull { it in 1..120 } ?: lo
                            if (lo != null) {
                                // SKU memberi rentang → masukkan seluruh titik agar chip lengkap.
                                for (v in lo..(hi ?: lo)) out.durations.add(v)
                            }
                        }
                    }
                }
                // Global (dipakai bila model tidak memberi daftar sendiri).
                ratios.addAll(out.ratios)
                imageRatios.addAll(out.ratios)
                resolutions.addAll(out.resolutions)
                qualities.addAll(out.qualities)
                durations.addAll(out.durations)
                return out
            }

            val specs = mutableListOf<MaxAdzModelSpec>()

            for (i in 0 until (videoArr?.length() ?: 0)) {
                val m = videoArr?.optJSONObject(i) ?: continue
                val id = m.optString("modelId")
                if (id.isBlank()) continue
                val name = m.optString("displayName").ifBlank { m.optString("modelName") }.ifBlank { id }
                val lim = readSchemes(m.optJSONArray("schemes"), video = true)
                val refCap = m.optInt("maxRefImages")
                if (refCap in 1..10) maxRef = maxOf(maxRef, refCap)
                // Kuota akun non-VIP: durasi tidak boleh lewat 10 dtk walau
                // scheme model menawarkan sampai 15/30 dtk.
                val srvDurations = lim.durations.sorted()
                val capped = srvDurations.filter { it <= NON_VIP_MAX_DURATION }
                val policy = videoPolicyFor(id, name)
                val effDurations = (if (capped.isNotEmpty()) capped else srvDurations.take(1)).ifEmpty { listOf(10) }
                val policyRatios = policy?.let { p ->
                    orderBy(lim.ratios.toList(), p.ratios).ifEmpty { p.ratios }
                }
                val policyRes = policy?.let { p ->
                    orderBy(lim.resolutions.map { it.lowercase() }, p.resolutions).ifEmpty { p.resolutions }
                }
                specs.add(
                    MaxAdzModelSpec(
                        id = id, name = name, video = true,
                        // Urutan = urutan chip; elemen pertama jadi default saat
                        // parameter belum dipilih (720p & 9:16 untuk video).
                        ratios = policyRatios?.takeIf { it.isNotEmpty() } ?: lim.ratios.toList(),
                        resolutions = policyRes?.takeIf { it.isNotEmpty() }
                            ?: lim.resolutions.map { it.lowercase() }.distinct().sorted(),
                        durations = effDurations,
                        maxRefImages = if (refCap in 1..10) refCap else 0,
                        capabilities = capsOf(m),
                        nonVipCapped = srvDurations.any { it > NON_VIP_MAX_DURATION }
                    )
                )
            }
            for (i in 0 until (imageArr?.length() ?: 0)) {
                val m = imageArr?.optJSONObject(i) ?: continue
                val id = m.optString("modelId")
                if (id.isBlank()) continue
                val name = m.optString("displayName").ifBlank { m.optString("modelName") }.ifBlank { id }
                // Model gambar: scheme bisa per mode (schemesByMode) atau langsung schemes.
                val merged = SchemeLimits()
                m.optJSONObject("schemesByMode")?.let { byMode ->
                    val it2 = byMode.keys()
                    while (it2.hasNext()) {
                        val lim = readSchemes(byMode.optJSONArray(it2.next()), video = false)
                        merged.ratios.addAll(lim.ratios)
                        merged.qualities.addAll(lim.qualities)
                    }
                }
                val direct = readSchemes(m.optJSONArray("schemes"), video = false)
                merged.ratios.addAll(direct.ratios)
                merged.qualities.addAll(direct.qualities)
                // Pasangan rasio → kualitas dari tiap scheme (size × quality).
                // MaxAdz hanya menerima kombinasi yang benar-benar ada SKU-nya,
                // mis. 3:2 di gpt-image-2.5-flare cuma 1K sedangkan 4:3 punya 4K.
                val pairs = linkedMapOf<String, LinkedHashSet<String>>()
                fun readPairs(schemes: JSONArray?) {
                    for (k in 0 until (schemes?.length() ?: 0)) {
                        val sc = schemes?.optJSONObject(k) ?: continue
                        val c = sc.optJSONObject("constraints") ?: continue
                        val sizes = c.optJSONArray("size") ?: c.optJSONArray("ratio") ?: continue
                        val quals = c.optJSONArray("quality") ?: continue
                        for (si in 0 until sizes.length()) {
                            val size = sizes.optString(si).trim()
                            if (size.isEmpty()) continue
                            val bucket = pairs.getOrPut(size) { linkedSetOf() }
                            for (qi in 0 until quals.length()) {
                                val q = quals.optString(qi).trim()
                                if (q.isNotEmpty()) bucket.add(q)
                            }
                        }
                    }
                }
                m.optJSONObject("schemesByMode")?.let { byMode ->
                    val it2 = byMode.keys()
                    while (it2.hasNext()) readPairs(byMode.optJSONArray(it2.next()))
                }
                readPairs(m.optJSONArray("schemes"))
                val pairMap = pairs.mapValues { (_, v) -> orderBy(v.toList(), IMAGE_QUALITY_PREF) }
                val refCap = m.optInt("maxRefImages")
                if (refCap in 1..10) maxRef = maxOf(maxRef, refCap)
                specs.add(
                    MaxAdzModelSpec(
                        id = id, name = name, video = false,
                        // Urutan chip rasio = urutan kebijakan UI; rasio yang
                        // tidak ada di kebijakan tetap ditambahkan di belakang.
                        ratios = orderBy(merged.ratios.toList(), IMAGE_RATIO_PREF)
                            .plus(merged.ratios.filterNot { r -> IMAGE_RATIO_PREF.any { it.equals(r, true) } }),
                        qualities = orderBy(merged.qualities.toList(), IMAGE_QUALITY_PREF)
                            .ifEmpty { merged.qualities.toList() },
                        maxRefImages = if (refCap in 1..10) refCap else 0,
                        capabilities = capsOf(m),
                        qualityByRatio = pairMap
                    )
                )
            }

            fun order(list: Collection<String>, pref: List<String>): List<String> =
                list.distinct().sortedBy { pref.indexOf(it).let { i -> if (i < 0) 99 else i } }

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
                maxRefImages = if (maxRef in 1..10) maxRef else 10,
                specs = specs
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
    /** Options terakhir yang berhasil dimuat — cadangan saat server membatasi. */
    @Volatile private var lastOptions: MaxAdzOptions? = null
    @Volatile private var lastOptionsAt: Long = 0L
    private const val OPTIONS_FALLBACK_MAX_MS = 15 * 60_000L

    // ---- Admin Center → Provider → MaxAdz -------------------------------------
    suspend fun accounts(): List<MaxAdzAccount> = withContext(Dispatchers.IO) {
        parseMaxAdzAccounts(call(JSONObject().put("action", "accounts")))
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

    /** Explicit staff recovery after checking the ambiguous submit in MaxAdz. */
    suspend fun recover(id: Int, consent: Boolean) = withContext(Dispatchers.IO) {
        require(id > 0) { "Akun MaxAdz tidak valid." }
        require(consent) { "Konfirmasi pemeriksaan riwayat MaxAdz diperlukan." }
        val body = JSONObject().put("p_id", id).put("p_confirm", consent)
        val result = staffRpc("maxadz_admin_recover", body) as? JSONObject
        if (result?.optBoolean("ok", false) != true) throw IllegalStateException("Server tidak mengonfirmasi pemulihan akun.")
        Unit
    }

    suspend fun delete(id: Int) = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "delete").put("id", id)); Unit
    }

    suspend fun checkBalance(id: Int? = null): List<MaxAdzBalanceResult> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("action", "balance")
        if (id != null) body.put("id", id)
        parseMaxAdzBalances(call(body, timeoutMs = 120_000), id)
    }

    // Bulk import uses staff-only PostgREST wrappers; never sends a password/token.
    suspend fun importSources(): List<MaxAdzImportSource> = withContext(Dispatchers.IO) {
        parseMaxAdzImportSources(staffRpc("maxadz_import_admin_sources", JSONObject()))
    }

    suspend fun startImport(sourceId: Long, rows: List<MaxAdzImportRow>, consent: Boolean): MaxAdzImportStatus = withContext(Dispatchers.IO) {
        require(consent) { maxAdzImportError("consent_required") }
        require(sourceId > 0) { maxAdzImportError("invalid_source_account") }
        require(rows.size in 1..MAXADZ_IMPORT_MAX_ROWS) { maxAdzImportError("invalid_import") }
        val body = JSONObject().put("p_source", sourceId).put("p_rows", maxAdzImportRowsJson(rows)).put("p_confirm", consent)
        parseMaxAdzImportStatus(staffRpc("maxadz_import_admin_start", body))
    }

    suspend fun importStatus(jobId: String): MaxAdzImportStatus = withContext(Dispatchers.IO) {
        require(jobId.isNotBlank()) { maxAdzImportError("import_not_found") }
        parseMaxAdzImportStatus(staffRpc("maxadz_import_admin_status", JSONObject().put("p_job", jobId)))
    }

    // ---- Generate → MaxAdz Video ----------------------------------------------
    suspend fun options(): MaxAdzOptions = withContext(Dispatchers.IO) {
        runCatching {
            MaxAdzOptions.from(call(JSONObject().put("action", "options"), timeoutMs = 60_000).optJSONObject("options"))
        }.onSuccess {
            lastOptions = it
            lastOptionsAt = System.currentTimeMillis()
        }.getOrElse { err ->
            // Saat MaxAdz/shim sedang membatasi (rate limit), pakai options terakhir
            // yang berhasil (maks.15 menit) supaya layar generate tidak gagal total
            // hanya karena pembatasan sesaat.
            lastOptions?.takeIf { System.currentTimeMillis() - lastOptionsAt <= OPTIONS_FALLBACK_MAX_MS }
                ?: throw err
        }
    }

    suspend fun points(): Long = withContext(Dispatchers.IO) {
        call(JSONObject().put("action", "points")).optLong("balance", 0L)
    }

    /** Pengaman terakhir: nilai UI/template/klien lama tidak boleh lolos >10 dtk. */
    private fun putVideoDuration(body: JSONObject, mode: Int, duration: Int?) {
        if (mode != 1) {
            body.put("duration", (duration ?: MaxAdzOptions.NON_VIP_MAX_DURATION)
                .coerceIn(1, MaxAdzOptions.NON_VIP_MAX_DURATION))
        }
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
        val body = JSONObject().put("action", "estimate").put("mode", mode)
        // Kontrak CreationPointsReq: refImageCount hanya bermakna di mode gambar
        // (0/kosong = teks→gambar). Mode video mengabaikannya — jangan dikirim
        // agar estimasi tidak memakai harga yang salah.
        if (mode == 1) body.put("ref_image_count", refImageCount.coerceAtLeast(0))
        if (!modelId.isNullOrBlank()) body.put("model_id", modelId)
        if (!ratio.isNullOrBlank()) body.put("ratio", ratio)
        if (!quality.isNullOrBlank()) body.put("quality", quality)
        if (!resolution.isNullOrBlank()) body.put("resolution", resolution)
        putVideoDuration(body, mode, duration)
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
        putVideoDuration(body, mode, duration)
        if (!templateId.isNullOrBlank()) body.put("template_id", templateId)
        if (refImages.isNotEmpty()) body.put("ref_images", JSONArray(refImages))
        val data = call(body, timeoutMs = 180_000)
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
        // Saved, user-scoped results survive removal of an exhausted provider account.
        val saved = runCatching { call(JSONObject().put("action", "records")).optJSONArray("records") }.getOrNull()
        val remote = runCatching { call(body).optJSONArray("records") ?: JSONArray() }
        if (remote.isFailure && (saved == null || saved.length() == 0)) throw remote.exceptionOrNull()!!
        val arr = JSONArray()
        listOf(remote.getOrNull(), saved).forEach { source ->
            if (source != null) for (i in 0 until source.length()) source.optJSONObject(i)?.let { arr.put(it) }
        }
        // Akun MaxAdz ganda (email sama, dua baris aktif) mengembalikan record yang
        // sama dua kali → riwayat tampil dobel. Satu record = satu baris.
        val seen = HashSet<String>()
        buildList {
            for (i in 0 until arr.length()) {
                val rec = arr.optJSONObject(i)?.let { parseRecord(it) } ?: continue
                if (rec.id.isBlank() || (type != null && rec.type != type)) continue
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

    internal fun parseRecord(o: JSONObject?): MaxAdzRecord {
        requireNotNull(o) { "Respons status kosong." }
        fun s(k: String) = o.optString(k).takeUnless { it == "null" }.orEmpty()
        return MaxAdzRecord(
            id = s("record_id").ifBlank { s("id") },
            accountId = o.optInt("account_id", 0),
            type = if (o.has("mode")) o.optInt("mode", 2) else o.optInt("type", 2),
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
    private fun staffRpc(name: String, body: JSONObject): Any? {
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "URL Supabase tidak valid." }
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login telah berakhir. Silakan login kembali.")
        val connection = (URL("$base/rest/v1/rpc/$name").openConnection() as HttpURLConnection).apply {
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
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val value = if (text.isBlank()) null else runCatching { JSONTokener(text).nextValue() }.getOrNull()
            if (code !in 200..299) {
                val o = value as? JSONObject
                val detail = o?.optString("message")?.takeIf { it.isNotBlank() && it != "null" }
                    ?: o?.optString("error")?.takeIf { it.isNotBlank() && it != "null" }
                val fallback = if (name.startsWith("maxadz_import_")) {
                    if (code == 404) "Fitur impor belum tersedia di server. Perbarui layanan Supabase." else "Impor MaxAdz gagal ($code). Coba lagi."
                } else {
                    if (code == 404) "Fitur pemulihan belum tersedia di server. Perbarui layanan Supabase." else "Pemulihan akun MaxAdz gagal ($code). Coba lagi."
                }
                val message = if (name.startsWith("maxadz_import_")) maxAdzImportError(detail ?: fallback)
                    else maxAdzRecoveryError(detail ?: fallback)
                throw IllegalStateException(message)
            }
            return value
        } finally {
            connection.disconnect()
        }
    }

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
                val balance = if (body.optString("action") == "balance") json?.optJSONArray("accounts")?.optJSONObject(0) else null
                val detail = (balance?.let { maxAdzBalanceText(it, "error") })
                    ?: json?.let { maxAdzBalanceText(it, "error") ?: maxAdzBalanceText(it, "message") }
                val fallback = when (body.optString("action")) {
                    "accounts" -> "Gagal memuat daftar akun MaxAdz dari server ($code)."
                    "balance" -> {
                        if (code == 404) "Akun MaxAdz tidak ditemukan. Muat ulang daftar."
                        else "Cek saldo MaxAdz gagal ($code). Saldo lama tidak diubah."
                    }
                    else -> "Layanan MaxAdz gagal ($code)."
                }
                throw IllegalStateException(detail ?: fallback)
            }
            return json ?: JSONObject()
        } finally {
            connection.disconnect()
        }
    }
}
