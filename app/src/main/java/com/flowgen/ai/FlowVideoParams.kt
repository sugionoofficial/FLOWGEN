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
 * | Omni 1.1 flash  | 360p     | 6 dtk  | 5               |
 * | Omni 1.1 flash  | 720p     | 6 dtk  | 10              |
 * | Omni 1.1 flash  | 360p     | 10 dtk | 7               |
 * | Omni 1.1 flash  | 720p     | 10 dtk | 15              |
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
 * | Omni 1.1 flash  | 360p     | 10 dtk | 10     |
 * | Omni 1.1 flash  | 720p     | 10 dtk | 20     |
 * | Omni 1.2 flash  | 360p     | 10 dtk | 10     |
 * | Omni 1.2 flash  | 720p     | 10 dtk | 30     |
 */
object FlowVideoParams {
    const val DEFAULT_MODEL = "Omni 1.1 flash"
    val MODELS = listOf("Omni 1.1 flash", "Omni 1.2 flash", "Veo 3.1 lite")
    val RATIOS = listOf("16:9", "9:16")
    const val DEFAULT_RATIO = "9:16"
    const val DEFAULT_RESOLUTION = "720p"
    val OUTPUTS = 1..4
    /** Model yang mendukung Motion (Veo tidak). */
    val MOTION_MODELS = listOf("Omni 1.1 flash", "Omni 1.2 flash")
    const val MOTION_DURATION = 10
    const val MOTION_OUTPUT = 1

    fun modelsFor(motion: Boolean): List<String> = if (motion) MOTION_MODELS else MODELS

    /** Model valid untuk mode (Motion: Veo → Omni 1.1 flash). */
    fun normalizeModel(model: String, motion: Boolean): String =
        modelsFor(motion).firstOrNull { it.equals(model.trim(), ignoreCase = true) } ?: DEFAULT_MODEL

    /** Output yang bisa dipilih: Motion hanya 1. */
    fun outputsFor(motion: Boolean): IntRange = if (motion) MOTION_OUTPUT..MOTION_OUTPUT else OUTPUTS

    fun isVeo(model: String): Boolean = model.trim().startsWith("veo", ignoreCase = true)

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
        if (motion) {
            val hd = normalizeResolution(normalizeModel(model, true), resolution) == "720p"
            return if (normalizeModel(model, true).contains("1.2")) { if (hd) 30 else 10 } else { if (hd) 20 else 10 }
        }
        if (isVeo(model)) return 10
        val is12 = model.contains("1.2")
        val hd = normalizeResolution(model, resolution) == "720p"
        val long = normalizeDuration(model, duration) >= 10
        return if (is12) {
            when { hd && long -> 30; hd -> 18; long -> 10; else -> 6 }
        } else {
            when { hd && long -> 15; hd -> 10; long -> 7; else -> 5 }
        }
    }

    fun totalCredit(model: String, resolution: String, duration: Int, outputs: Int, motion: Boolean = false): Int =
        creditPerOutput(model, resolution, duration, motion) * (if (motion) MOTION_OUTPUT else outputs.coerceAtLeast(1))

    /** Credit termurah untuk 1 video dengan model ini (untuk menentukan model bisa dipilih). */
    fun minCredit(model: String, motion: Boolean = false): Int =
        resolutionsFor(model).ifEmpty { listOf("") }.minOf { r -> durationsFor(model, motion).minOf { d -> creditPerOutput(model, r, d, motion) } }

    data class Selection(val model: String, val resolution: String, val duration: Int, val output: Int)

    /**
     * Kombinasi yang masih terjangkau oleh [credit] dan paling dekat dengan
     * pilihan saat ini (model tetap bila bisa → resolusi tetap → durasi tetap →
     * output sebanyak mungkin). null bila tidak ada kombinasi yang terjangkau.
     * credit < 0 (belum terbaca) → pilihan tidak dibatasi.
     */
    fun fitToCredit(current: Selection, credit: Int, maxOutput: Int = 4, motion: Boolean = false): Selection? {
        if (credit < 0) return current
        if (totalCredit(current.model, current.resolution, current.duration, current.output, motion) <= credit) return current
        val models = listOf(current.model) + modelsFor(motion).filter { it != current.model }
        val outMax = if (motion) MOTION_OUTPUT else maxOutput.coerceAtLeast(1)
        for (m in models) {
            if (motion && m !in MOTION_MODELS) continue
            val combos = ArrayList<Pair<Selection, Int>>()
            for (r in resolutionsFor(m).ifEmpty { listOf("") }) for (d in durationsFor(m, motion)) for (o in 1..outMax) {
                if (totalCredit(m, r, d, o, motion) > credit) continue
                val score = (if (r == current.resolution) 1000 else 0) + (if (d == current.duration) 100 else 0) +
                    (if (o <= current.output) o * 10 else 0) + (if (r == "720p") 2 else 0) + (if (d >= 10) 1 else 0)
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
