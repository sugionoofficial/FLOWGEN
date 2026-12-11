package com.flowgen.ai

/** The inspected reference-only UI exposes parameters/credits, NOT model identity.
 * This is an explicit, one-task user choice, never an alias for Omni 1.2.
 */
object FlowReferencePolicy {
    const val UNOBSERVED_MODEL = "Flow (model tidak ditampilkan)"
    const val UNVERIFIED_MODEL = "Flow (model belum diverifikasi)"

    fun canOffer(
        motion: Boolean, video: Boolean, mode: String, requestedModel: String,
        output: Int, duration: Int, hasVideoReference: Boolean, interactive: Boolean, credits: Int
    ): Boolean = motion && video && mode == "ingredients" &&
        FlowVideoParams.supportedModel(requestedModel, motion = true) == FlowVideoParams.DEFAULT_MODEL &&
        output == FlowVideoParams.MOTION_OUTPUT && duration == FlowVideoParams.MOTION_DURATION &&
        hasVideoReference && interactive && credits in 0..100000

    fun historyModel(requestedModel: String, usedReferenceSettings: Boolean): String =
        if (usedReferenceSettings) UNOBSERVED_MODEL else requestedModel

    fun explanation(model: String, ratio: String, resolution: String, duration: Int, credits: Int): String =
        "Flow tidak menampilkan pilihan/nama model ketika referensi video ini terpasang. " +
            "FLOWGEN belum dapat memastikan modelnya $model.\n\n" +
            "Setelan yang terlihat: $resolution • $duration detik • $ratio • x1.\n" +
            "Biaya yang ditampilkan Flow: $credits credit.\n\n" +
            "Gunakan setelan Flow tersebut untuk tugas ini? Riwayat akan mencatat model tidak ditampilkan, " +
            "bukan mengklaim $model sudah terverifikasi. Persetujuan tidak berlaku untuk tugas/percobaan berikutnya."
}
