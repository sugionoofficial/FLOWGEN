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
 * | Premium  | 10               | 10 × 4 = 40       | akun × 3 (Omni 1.1 flash)         |
 * | Pertamax | 20               | 20 × 4 = 80       | akun × 2 (Omni 1.2 flash)         |
 * | Turbo    | tanpa batas      | tanpa batas       | akun × 5 (semua model Veo)        |
 *
 * Akun dengan credit < 50 tidak bisa dipilih untuk bulk.
 *
 * Akun yang belum berlangganan (tier NONE) hanya boleh punya **1** akun Google
 * Flow, dan fitur premium (Freebeat Music, MaxAdz, Bulk Flow, Chat-GPT) terkunci
 * di balik kartu paket langganan.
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
        // Admin/Owner yang belum memiliki paket tetap bisa mengelola akun untuk pengujian.
        if (tier == FlowPlanTier.NONE && FlowGenSession.isStaff) return GoogleFlowAccountStore.MAX_ACCOUNTS
        return maxAccounts(tier, FlowGenSession.maxBulkAccounts)
    }

    /** Video per akun (credit ≥ 50) menurut model. */
    fun videosPerAccount(model: String): Int = when {
        model.startsWith("Veo", ignoreCase = true) -> 5
        model.contains("1.2") -> 2
        else -> 3 // Omni 1.1 flash
    }

    /**
     * Video per akun dengan memperhitungkan credit akun: min(jatah paket per
     * model, credit ÷ credit per video). credit < 0 (belum terbaca) → jatah paket.
     */
    fun videosPerAccount(model: String, credit: Int, creditPerVideo: Int): Int {
        val plan = videosPerAccount(model)
        if (credit < 0 || creditPerVideo <= 0) return plan
        return minOf(plan, credit / creditPerVideo)
    }

    /** true bila akun memenuhi syarat credit bulk (credit terbaca dan ≥ 50). */
    fun bulkEligible(account: GoogleFlowAccount) = account.creditNumber >= MIN_BULK_CREDIT
}
