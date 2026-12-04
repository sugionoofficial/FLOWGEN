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
 */
object FlowVideoParams {
    const val DEFAULT_MODEL = "Omni 1.1 flash"
    val MODELS = listOf("Omni 1.1 flash", "Omni 1.2 flash", "Veo 3.1 lite")
    val RATIOS = listOf("16:9", "9:16")
    const val DEFAULT_RATIO = "9:16"
    const val DEFAULT_RESOLUTION = "720p"
    val OUTPUTS = 1..4

    fun isVeo(model: String): Boolean = model.trim().startsWith("veo", ignoreCase = true)

    /** Resolusi yang bisa dipilih: Omni 360p/720p, Veo tidak ada (kosong). */
    fun resolutionsFor(model: String): List<String> = if (isVeo(model)) emptyList() else listOf("360p", "720p")

    /** Durasi yang bisa dipilih: Omni 6/10 detik, Veo 3.1 lite 8 detik. */
    fun durationsFor(model: String): List<Int> = if (isVeo(model)) listOf(8) else listOf(6, 10)

    fun defaultResolution(model: String): String = resolutionsFor(model).let { if (DEFAULT_RESOLUTION in it) DEFAULT_RESOLUTION else it.firstOrNull().orEmpty() }

    fun defaultDuration(model: String): Int = durationsFor(model).let { if (10 in it) 10 else it.first() }

    /** Resolusi valid untuk model (kosong untuk Veo). */
    fun normalizeResolution(model: String, resolution: String): String =
        resolutionsFor(model).let { list -> if (resolution in list) resolution else defaultResolution(model) }

    fun normalizeDuration(model: String, duration: Int): Int =
        durationsFor(model).let { list -> if (duration in list) duration else defaultDuration(model) }

    /** Credit per 1 video untuk kombinasi model + resolusi + durasi. */
    fun creditPerOutput(model: String, resolution: String, duration: Int): Int {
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

    fun totalCredit(model: String, resolution: String, duration: Int, outputs: Int): Int =
        creditPerOutput(model, resolution, duration) * outputs.coerceAtLeast(1)

    /** Credit termurah untuk 1 video dengan model ini (untuk menentukan model bisa dipilih). */
    fun minCredit(model: String): Int =
        resolutionsFor(model).ifEmpty { listOf("") }.minOf { r -> durationsFor(model).minOf { d -> creditPerOutput(model, r, d) } }

    data class Selection(val model: String, val resolution: String, val duration: Int, val output: Int)

    /**
     * Kombinasi yang masih terjangkau oleh [credit] dan paling dekat dengan
     * pilihan saat ini (model tetap bila bisa → resolusi tetap → durasi tetap →
     * output sebanyak mungkin). null bila tidak ada kombinasi yang terjangkau.
     * credit < 0 (belum terbaca) → pilihan tidak dibatasi.
     */
    fun fitToCredit(current: Selection, credit: Int, maxOutput: Int = 4): Selection? {
        if (credit < 0) return current
        if (totalCredit(current.model, current.resolution, current.duration, current.output) <= credit) return current
        val models = listOf(current.model) + MODELS.filter { it != current.model }
        for (m in models) {
            val combos = ArrayList<Pair<Selection, Int>>()
            for (r in resolutionsFor(m).ifEmpty { listOf("") }) for (d in durationsFor(m)) for (o in 1..maxOutput.coerceAtLeast(1)) {
                if (totalCredit(m, r, d, o) > credit) continue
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
