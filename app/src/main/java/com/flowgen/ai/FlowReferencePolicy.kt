package com.flowgen.ai

/** Settings shown by Flow for video-reference Motion tasks, without model identity. */
object FlowReferencePolicy {
    const val UNOBSERVED_MODEL = "Flow (model tidak ditampilkan)"
    const val UNVERIFIED_MODEL = "Flow (model belum diverifikasi)"

    /** Legacy history may include a shorter ingredient duration explicitly confirmed earlier. */
    fun referenceDurationAllowed(requestedDuration: Int, observedDuration: Int): Boolean =
        requestedDuration == FlowVideoParams.MOTION_DURATION && observedDuration in 1..requestedDuration

    /** Auto-continue only when the live Flow settings exactly match the request and quote. */
    fun canAutoUseReferenceSettings(
        motion: Boolean,
        video: Boolean,
        mode: String,
        requestedModel: String,
        ratio: String,
        resolution: String,
        output: Int,
        duration: Int,
        hasVideoReference: Boolean,
        foregroundSingleTask: Boolean,
        credits: Int,
        observedDuration: Int = duration
    ): Boolean {
        if (!motion || !video || mode != "ingredients" ||
            FlowVideoParams.supportedModel(requestedModel, motion = true) != FlowVideoParams.DEFAULT_MODEL ||
            ratio !in FlowVideoParams.RATIOS || resolution !in FlowVideoParams.resolutionsFor(FlowVideoParams.DEFAULT_MODEL) ||
            output != FlowVideoParams.MOTION_OUTPUT || duration != FlowVideoParams.MOTION_DURATION ||
            observedDuration != duration || !hasVideoReference || !foregroundSingleTask
        ) return false

        val expectedCredits = FlowVideoParams.totalCredit(requestedModel, resolution, duration, output, motion = true)
        return credits == expectedCredits
    }

    fun historyModel(requestedModel: String, usedReferenceSettings: Boolean): String =
        if (usedReferenceSettings) UNOBSERVED_MODEL else requestedModel

    /** Audit only; persisted duration must never recreate execution permission. */
    fun historyDuration(requestedDuration: String, usedReferenceSettings: Boolean, observedDuration: Int): String =
        if (usedReferenceSettings && referenceDurationAllowed(requestedDuration.toIntOrNull() ?: 0, observedDuration))
            observedDuration.toString() else requestedDuration
}
