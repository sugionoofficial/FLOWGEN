package com.flowgen.ai

/**
 * Parameter Generate Video Google Flow (berbeda dari parameter gambar).
 *
 * Dua mode video — keduanya memakai parameter yang sama:
 *  - MATERIAL  → Flow "Ingredients" (foto referensi sebagai bahan di prompt)
 *  - FRAMES    → Flow "Frames" (frame awal wajib, frame akhir opsional)
 *
 * Rasio 16:9 / 9:16 • output 1–4 (default 1).
 * Resolusi 360p / 720p (default 720p) KHUSUS Omni — Veo tanpa pilihan resolusi.
 *
 * | Model           | Resolusi | Durasi | Credit / output |
 * |-----------------|----------|--------|-----------------|
 * | Omni 1.2 flash  | 360p     | 6 dtk  | 6               |
 * | Omni 1.2 flash  | 720p     | 6 dtk  | 18              |
 * | Omni 1.2 flash  | 360p     | 10 dtk | 10              |
 * | Omni 1.2 flash  | 720p     | 10 dtk | 30              |
 * | Veo 3.1 lite    | —        | 8 dtk  | 10              |
 *
 * KHUSUS MOTION (video gerakan → Flow Ingredients): hanya Omni, 10 dtk,
 * output 1, rasio 16:9 / 9:16.
 *
 * | Model           | Resolusi | Durasi | Credit |
 * |-----------------|----------|--------|--------|
 * | Omni 1.2 flash  | 360p     | 10 dtk | 10     |
 * | Omni 1.2 flash  | 720p     | 10 dtk | 30     |
 */
object FlowVideoParams {
    const val DEFAULT_MODEL = "Omni 1.2 flash"
    val MODELS = listOf(DEFAULT_MODEL, "Veo 3.1 lite")
    val RATIOS = listOf("16:9", "9:16")
    const val DEFAULT_RATIO = "9:16"
    const val DEFAULT_RESOLUTION = "720p"
    val OUTPUTS = 1..4
    /** Model yang mendukung Motion (Veo tidak). */
    val MOTION_MODELS = listOf(DEFAULT_MODEL)
    const val MOTION_DURATION = 10
    const val MOTION_OUTPUT = 1

    fun modelsFor(motion: Boolean): List<String> = if (motion) MOTION_MODELS else MODELS

    private fun modelKey(model: String): String = model.lowercase(java.util.Locale.ROOT)
        .replace(Regex("[\\s\\u00a0\\u200b-\\u200d\\ufeff_-]+"), "")

    /** Exact supported version/variant; retired or unknown execution requests are rejected. */
    fun supportedModel(model: String, motion: Boolean = false): String? =
        modelsFor(motion).firstOrNull { modelKey(it) == modelKey(model) }

    fun isRetiredModel(model: String): Boolean = modelKey(model) == "omni1.1flash"

    /** Form/history migration only. The form displays the replacement and its cost before Generate. */
    fun normalizeModel(model: String, motion: Boolean = false): String = supportedModel(model, motion) ?: DEFAULT_MODEL

    /** Output yang bisa dipilih: Motion hanya 1. */
    fun outputsFor(motion: Boolean): IntRange = if (motion) MOTION_OUTPUT..MOTION_OUTPUT else OUTPUTS

    fun isVeo(model: String): Boolean = supportedModel(model) == "Veo 3.1 lite"

    /** Resolusi yang bisa dipilih: Omni 360p/720p, Veo tidak ada (kosong). */
    fun resolutionsFor(model: String): List<String> = if (isVeo(model)) emptyList() else listOf("360p", "720p")

    /** Durasi yang bisa dipilih: Omni 6/10 detik, Veo 3.1 lite 8 detik. */
    fun durationsFor(model: String, motion: Boolean = false): List<Int> =
        if (motion) listOf(MOTION_DURATION) else if (isVeo(model)) listOf(8) else listOf(6, 10)

    fun defaultResolution(model: String): String = resolutionsFor(model).let { if (DEFAULT_RESOLUTION in it) DEFAULT_RESOLUTION else it.firstOrNull().orEmpty() }

    fun defaultDuration(model: String, motion: Boolean = false): Int = durationsFor(model, motion).let { if (10 in it) 10 else it.first() }

    /** Resolusi valid untuk model (kosong untuk Veo). */
    fun normalizeResolution(model: String, resolution: String): String =
        resolutionsFor(model).let { list -> if (resolution in list) resolution else defaultResolution(model) }

    fun normalizeDuration(model: String, duration: Int, motion: Boolean = false): Int =
        durationsFor(model, motion).let { list -> if (duration in list) duration else defaultDuration(model, motion) }

    /** Credit per 1 video untuk kombinasi model + resolusi + durasi. */
    fun creditPerOutput(model: String, resolution: String, duration: Int, motion: Boolean = false): Int {
        val activeModel = normalizeModel(model, motion)
        if (isVeo(activeModel)) return 10
        val hd = normalizeResolution(activeModel, resolution) == "720p"
        if (motion) return if (hd) 30 else 10
        val long = normalizeDuration(activeModel, duration) >= 10
        // Existing Omni 1.2 estimates, not the retired 1.1 price table.
        return when { hd && long -> 30; hd -> 18; long -> 10; else -> 6 }
    }

    fun totalCredit(model: String, resolution: String, duration: Int, outputs: Int, motion: Boolean = false): Int =
        creditPerOutput(model, resolution, duration, motion) * (if (motion) MOTION_OUTPUT else outputs.coerceAtLeast(1))

    /** Credit termurah untuk 1 video dengan model ini (untuk menentukan model bisa dipilih). */
    fun minCredit(model: String, motion: Boolean = false): Int {
        val activeModel = normalizeModel(model, motion)
        return resolutionsFor(activeModel).ifEmpty { listOf("") }.minOf { r ->
            durationsFor(activeModel, motion).minOf { d -> creditPerOutput(activeModel, r, d, motion) }
        }
    }

    data class Selection(val model: String, val resolution: String, val duration: Int, val output: Int)

    /**
     * Kombinasi yang masih terjangkau oleh [credit] dan paling dekat dengan
     * pilihan saat ini (model tetap bila bisa → resolusi tetap → durasi tetap →
     * output sebanyak mungkin). null bila tidak ada kombinasi yang terjangkau.
     * credit < 0 (belum terbaca) → pilihan tidak dibatasi.
     */
    fun fitToCredit(current: Selection, credit: Int, maxOutput: Int = 4, motion: Boolean = false): Selection? {
        val outMax = if (motion) MOTION_OUTPUT else maxOutput.coerceIn(1, OUTPUTS.last)
        val activeModel = normalizeModel(current.model, motion)
        val normalized = Selection(activeModel, normalizeResolution(activeModel, current.resolution),
            normalizeDuration(activeModel, current.duration, motion), current.output.coerceIn(1, outMax))
        if (credit < 0) return normalized
        if (totalCredit(normalized.model, normalized.resolution, normalized.duration, normalized.output, motion) <= credit) return normalized
        val models = listOf(normalized.model) + modelsFor(motion).filter { it != normalized.model }
        for (m in models) {
            if (motion && m !in MOTION_MODELS) continue
            val combos = ArrayList<Pair<Selection, Int>>()
            for (r in resolutionsFor(m).ifEmpty { listOf("") }) for (d in durationsFor(m, motion)) for (o in 1..outMax) {
                if (totalCredit(m, r, d, o, motion) > credit) continue
                val score = (if (r == normalized.resolution) 1000 else 0) + (if (d == normalized.duration) 100 else 0) +
                    (if (o <= normalized.output) o * 10 else 0) + (if (r == "720p") 2 else 0) + (if (d >= 10) 1 else 0)
                combos.add(Selection(m, r, d, o) to score)
            }
            combos.maxByOrNull { it.second }?.let { return it.first }
        }
        return null
    }
}

enum class FlowVideoMode(val code: String, val label: String, val hint: String) {
    INGREDIENTS("ingredients", "Material", "Foto referensi dipakai sebagai bahan (Ingredients) di prompt."),
    FRAMES("frames", "Frame Awal–Akhir", "Video bergerak dari frame awal ke frame akhir (Frames). Frame akhir opsional.")
}
