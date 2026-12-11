package com.flowgen.ai

/** The inspected reference-only UI exposes parameters/credits, NOT model identity.
 * This is an explicit, one-task user choice, never an alias for Omni 1.2.
 * Requested duration remains immutable; a shorter ingredient lock needs consent
 * to its separately observed duration/quote, not a generic parameter fallback.
 */
object FlowReferencePolicy {
    const val UNOBSERVED_MODEL = "Flow (model tidak ditampilkan)"
    const val UNVERIFIED_MODEL = "Flow (model belum diverifikasi)"

    fun referenceDurationAllowed(requestedDuration: Int, observedDuration: Int): Boolean =
        requestedDuration == FlowVideoParams.MOTION_DURATION && observedDuration in 1..requestedDuration

    fun canOffer(
        motion: Boolean, video: Boolean, mode: String, requestedModel: String,
        output: Int, duration: Int, hasVideoReference: Boolean, interactive: Boolean, credits: Int,
        observedDuration: Int = duration
    ): Boolean = motion && video && mode == "ingredients" &&
        FlowVideoParams.supportedModel(requestedModel, motion = true) == FlowVideoParams.DEFAULT_MODEL &&
        output == FlowVideoParams.MOTION_OUTPUT && referenceDurationAllowed(duration, observedDuration) &&
        hasVideoReference && interactive && credits in 0..100000

    fun historyModel(requestedModel: String, usedReferenceSettings: Boolean): String =
        if (usedReferenceSettings) UNOBSERVED_MODEL else requestedModel

    /** Audit only; persisted duration must never recreate execution permission. */
    fun historyDuration(requestedDuration: String, usedReferenceSettings: Boolean, observedDuration: Int): String =
        if (usedReferenceSettings && referenceDurationAllowed(requestedDuration.toIntOrNull() ?: 0, observedDuration))
            observedDuration.toString() else requestedDuration

    fun explanation(
        model: String, ratio: String, resolution: String, duration: Int, credits: Int,
        requestedDuration: Int = duration
    ): String =
        "Flow tidak menampilkan pilihan/nama model ketika referensi video ini terpasang. " +
            "FLOWGEN belum dapat memastikan modelnya $model.\n\n" +
            "Durasi diminta: $requestedDuration detik.\n" +
            "Durasi berdasarkan bahan di Flow: $duration detik.\n" +
            (if (duration != requestedDuration)
                "Durasi berbeda: jika disetujui, tugas ini memakai $duration detik, bukan $requestedDuration detik.\n"
            else "") +
            "\nSetelan yang terlihat: $resolution • $duration detik • $ratio • x1.\n" +
            "Biaya yang ditampilkan Flow: $credits credit.\n\n" +
            "Gunakan setelan Flow tersebut untuk tugas ini? Riwayat akan mencatat durasi yang disetujui " +
            "dan model tidak ditampilkan, bukan mengklaim $model sudah terverifikasi. " +
            "Persetujuan tidak berlaku untuk tugas/percobaan berikutnya."
}
