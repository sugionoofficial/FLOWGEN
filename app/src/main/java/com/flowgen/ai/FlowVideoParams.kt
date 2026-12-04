package com.flowgen.ai

/**
 * Parameter Generate Video Google Flow (berbeda dari parameter gambar).
 *
 * Dua mode video — keduanya memakai parameter yang sama:
 *  - MATERIAL  → Flow "Ingredients" (foto referensi sebagai bahan di prompt)
 *  - FRAMES    → Flow "Frames" (frame awal wajib, frame akhir opsional)
 *
 * | Model            | Durasi | Credit / output |
 * |------------------|--------|-----------------|
 * | Omni 1.1 flash   | 10 dtk | 15              |
 * | Omni 1.2 flash   | 10 dtk | 30              |
 * | Veo 3.1 lite     | 8 dtk  | 10              |
 * | Veo 3.1 fast     | 8 dtk  | 20              |
 * | Veo 3.1 quality  | 8 dtk  | 100             |
 *
 * Rasio 16:9 / 9:16, resolusi 720p, output 1–4 (default 1).
 */
object FlowVideoParams {
    const val DEFAULT_MODEL = "Omni 1.1 flash"
    val MODELS = listOf("Omni 1.1 flash", "Omni 1.2 flash", "Veo 3.1 lite", "Veo 3.1 fast", "Veo 3.1 quality")
    val RATIOS = listOf("16:9", "9:16")
    const val DEFAULT_RATIO = "9:16"
    const val RESOLUTION = "720p"
    val RESOLUTIONS = listOf(RESOLUTION)
    val OUTPUTS = 1..4

    fun isVeo(model: String): Boolean = model.trim().startsWith("veo", ignoreCase = true)

    /** Omni = 10 detik, keluarga Veo = 8 detik. */
    fun durationSeconds(model: String): Int = if (isVeo(model)) 8 else 10

    fun creditPerOutput(model: String): Int {
        val m = model.lowercase().replace(Regex("[^a-z0-9.]+"), " ").trim()
        return when {
            m.startsWith("omni 1.2") -> 30
            m.startsWith("omni") -> 15
            m.contains("quality") -> 100
            m.contains("fast") -> 20
            m.contains("lite") -> 10
            isVeo(model) -> 20
            else -> 15
        }
    }

    fun totalCredit(model: String, outputs: Int): Int = creditPerOutput(model) * outputs.coerceIn(1, 4)
}

enum class FlowVideoMode(val code: String, val label: String, val hint: String) {
    INGREDIENTS("ingredients", "Material", "Foto referensi dipakai sebagai bahan (Ingredients) di prompt."),
    FRAMES("frames", "Frame Awal–Akhir", "Video bergerak dari frame awal ke frame akhir (Frames). Frame akhir opsional.")
}
