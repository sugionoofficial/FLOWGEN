package com.flowgen.ai

/** Tingkat paket langganan FLOWGEN. */
enum class FlowPlanTier(val label: String) {
    NONE("Belum berlangganan"),
    PREMIUM("PREMIUM"),
    PERTAMAX("PERTAMAX"),
    TURBO("TURBO")
}

/**
 * Aturan paket langganan untuk akun Google Flow & Bulk Flow (berlaku sama untuk
 * user, admin, dan owner — semuanya mengikuti paket langganan masing-masing):
 *
 * | Paket    | Maks akun Google | Bulk image        | Bulk video (per akun credit ≥ 50) |
 * |----------|------------------|-------------------|-----------------------------------|
 * | Premium  | 10               | 10 × 4 = 40       | akun × 2 (Omni 1.2 flash)         |
 * | Pertamax | 20               | 20 × 4 = 80       | akun × 2 (Omni 1.2 flash)         |
 * | Turbo    | tanpa batas      | tanpa batas       | akun × 5 (semua model Veo)        |
 *
 * Akun dengan credit < 50 tidak bisa dipilih untuk bulk.
 *
 * Akun yang belum berlangganan (tier NONE) hanya boleh punya **1** akun Google
 * Flow, dan fitur premium (Freebeat Music, MaxAdz, Bulk Flow, Chat-GPT) terkunci
 * di balik kartu paket langganan.
 *
 * Di MaxAdz, paket juga menentukan model yang boleh dipakai:
 * Premium → video MaxFlash fast, gambar 5 model gpt-image; Pertamax → video
 * MaxFlash fast + MaxFlash Ultra, gambar sama; Turbo → semua model.
 */
object FlowPlanLimits {
    /** Credit minimal akun Google Flow agar bisa dipilih untuk Bulk Flow. */
    const val MIN_BULK_CREDIT = 50
    /** Jumlah gambar per akun per putaran (Google Flow maks x4 per generate). */
    const val IMAGES_PER_ACCOUNT = 4

    fun tier(planCode: String?, planName: String?): FlowPlanTier {
        val raw = listOfNotNull(planCode, planName).joinToString(" ").lowercase()
        return when {
            raw.contains("turbo") || raw.contains("unlimited") -> FlowPlanTier.TURBO
            raw.contains("pertamax") -> FlowPlanTier.PERTAMAX
            raw.contains("premium") -> FlowPlanTier.PREMIUM
            else -> FlowPlanTier.NONE
        }
    }

    /** Tier pengguna yang sedang login (paket aktif saja). */
    fun currentTier(): FlowPlanTier =
        if (!FlowGenSession.subscriptionActive) FlowPlanTier.NONE
        else tier(FlowGenSession.planCode, FlowGenSession.planName)

    /** true bila paket tidak membatasi jumlah (Turbo). */
    fun isUnlimited(tier: FlowPlanTier) = tier == FlowPlanTier.TURBO

    /**
     * Maks akun Google Flow sesuai paket. Turbo = tanpa batas (dibatasi hanya
     * oleh kapasitas slot perangkat). Nilai `max_bulk_accounts` dari Supabase
     * dipakai bila diisi admin; bila kosong, pakai bawaan paket.
     */
    fun maxAccounts(tier: FlowPlanTier, dbMax: Int? = null): Int {
        val device = GoogleFlowAccountStore.MAX_ACCOUNTS
        return when (tier) {
            FlowPlanTier.TURBO -> device
            FlowPlanTier.PERTAMAX -> (dbMax?.takeIf { it > 0 } ?: 20).coerceAtMost(device)
            FlowPlanTier.PREMIUM -> (dbMax?.takeIf { it > 0 } ?: 10).coerceAtMost(device)
            FlowPlanTier.NONE -> 1
        }
    }

    /** Maks akun Google Flow untuk pengguna yang sedang login. */
    fun currentMaxAccounts(): Int {
        val tier = currentTier()
        return maxAccounts(tier, FlowGenSession.maxBulkAccounts)
    }

    /** Video per akun (credit ≥ 50) menurut model. */
    fun videosPerAccount(model: String): Int =
        if (FlowVideoParams.isVeo(FlowVideoParams.normalizeModel(model))) 5 else 2

    /**
     * Video per akun dengan memperhitungkan credit akun: min(jatah paket per
     * model, credit ÷ credit per video). credit < 0 (belum terbaca) → jatah paket.
     */
    fun videosPerAccount(model: String, credit: Int, creditPerVideo: Int): Int {
        val plan = videosPerAccount(model)
        if (credit < 0 || creditPerVideo <= 0) return plan
        return minOf(plan, credit / creditPerVideo)
    }

    /**
     * true bila akun memenuhi syarat credit bulk per tipe:
     * - VIDEO: credit terbaca dan ≥ [MIN_BULK_CREDIT] (50).
     * - IMAGE: generate image gratis (free credit) — semua akun bisa dipilih,
     *   termasuk credit 0 maupun credit yang belum terbaca (-1).
     */
    fun bulkEligible(account: GoogleFlowAccount, type: BulkFlowType) =
        type == BulkFlowType.IMAGE || account.creditNumber >= MIN_BULK_CREDIT

    // ---------------------------------------------------------------- MaxAdz --
    /** Model video MaxFlash yang bisa dipakai paket PREMIUM (selain PERTAMAX/TURBO). */
    private val PREMIUM_VIDEO_MODELS = setOf("maxflash fast")

    /** Model video MaxFlash yang bisa dipakai paket PERTAMAX (selain TURBO). */
    private val PERTAMAX_VIDEO_MODELS = setOf("maxflash fast", "maxflash ultra")

    /**
     * Model gambar yang boleh dipakai paket PREMIUM & PERTAMAX. Turbo tidak
     * dibatasi (semua model gambar terbuka).
     */
    private val PAID_IMAGE_MODELS = setOf(
        "gpt-image-2.5-flare",
        "gpt-image-2.5-sunburst",
        "gpt-image-2 vip",
        "gpt-image-2.5-flare vip",
        "gpt-image-2.5-sunburst vip"
    )

    /**
     * Kunci model MaxAdz menurut paket langganan:
     *
     * | Paket    | Video                                    | Gambar |
     * |----------|------------------------------------------|--------|
     * | Premium  | MaxFlash fast                            | 5 model gpt-image (flare/sunburst/2 VIP) |
     * | Pertamax | MaxFlash fast, MaxFlash Ultra            | sama dengan Premium |
     * | Turbo    | semua model                              | semua model |
     *
     * Nama model dinormalkan (huruf kecil, spasi tunggal) lalu dicocokkan persis
     * supaya "MaxFlash VIP 2.0" tidak ikut terbuka hanya karena mengandung
     * "maxflash". Tier NONE tidak dihitung di sini — seluruh fitur MaxAdz sudah
     * dikunci untuk akun tanpa paket aktif.
     */
    fun maxAdzModelAllowed(tier: FlowPlanTier, modelName: String, video: Boolean): Boolean {
        if (tier == FlowPlanTier.TURBO) return true
        if (tier == FlowPlanTier.NONE) return false
        val key = normalizeModelName(modelName)
        return if (video) {
            when (tier) {
                FlowPlanTier.PERTAMAX -> key in PERTAMAX_VIDEO_MODELS
                else -> key in PREMIUM_VIDEO_MODELS
            }
        } else {
            key in PAID_IMAGE_MODELS
        }
    }

    /** Model terkunci untuk paket berjalan (dipakai layar MaxAdz untuk gating). */
    fun maxAdzModelAllowed(modelName: String, video: Boolean): Boolean =
        maxAdzModelAllowed(currentTier(), modelName, video)

    /** Ringkasan paket untuk ditampilkan di layar MaxAdz. */
    fun maxAdzPlanSummary(tier: FlowPlanTier): String = when (tier) {
        FlowPlanTier.TURBO -> "TURBO — semua model video & gambar terbuka."
        FlowPlanTier.PERTAMAX -> "PERTAMAX — video MaxFlash fast & MaxFlash Ultra; gambar 5 model gpt-image."
        FlowPlanTier.PREMIUM -> "PREMIUM — video MaxFlash fast; gambar 5 model gpt-image."
        FlowPlanTier.NONE -> "Paket langganan diperlukan untuk memakai MaxAdz."
    }

    /**
     * Normalkan nama model dari server: huruf kecil, spasi tunggal, tanpa
     * embel-embel "VIP" di belakang nama yang sudah punya "VIP" di tengah.
     */
    fun normalizeModelName(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), " ")
}
