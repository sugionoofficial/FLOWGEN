package com.flowgen.ai

import org.junit.Assert.*
import org.junit.Test

class FlowReferencePolicyTest {
    private fun allowed(
        motion: Boolean = true, video: Boolean = true, mode: String = "ingredients",
        model: String = FlowVideoParams.DEFAULT_MODEL, output: Int = 1, duration: Int = 10,
        hasVideo: Boolean = true, interactive: Boolean = true, credits: Int = 30
    ) = FlowReferencePolicy.canOffer(motion, video, mode, model, output, duration, hasVideo, interactive, credits)

    @Test fun ordinaryMotionReferenceTaskMayOfferButDoesNotGrantConsent() {
        assertTrue(allowed())
        assertEquals("Flow (model tidak ditampilkan)", FlowReferencePolicy.UNOBSERVED_MODEL)
    }
    @Test fun nonMotionAndImageTasksCannotUseTheException() {
        assertFalse(allowed(motion = false))
        assertFalse(allowed(video = false))
    }
    @Test fun aRealVideoReferenceIsMandatory() {
        assertFalse(allowed(hasVideo = false))
    }
    @Test fun framesAndUnknownModesDoNotQualify() {
        for (mode in listOf("frames", "", "auto")) assertFalse(allowed(mode = mode))
    }
    @Test fun retiredVeoOrUnknownModelsCannotSilentlyFallBack() {
        for (model in listOf("Omni 1.1 flash", "Omni 1.20 flash", "Veo 3.1 lite", "Omni 1.2 flash lite", "")) {
            assertFalse(model, allowed(model = model))
        }
    }
    @Test fun oneOutputIsTheOnlyPermittedMotionCount() {
        for (n in listOf(0, 2, 3, 4, 10)) assertFalse(allowed(output = n))
    }
    @Test fun motionDurationMustMatchTheTenSecondTask() {
        for (n in listOf(0, 6, 8, 20)) assertFalse(allowed(duration = n))
    }
    @Test fun noUnattendedOrBulkApprovalPath() {
        assertFalse(allowed(interactive = false))
    }
    @Test fun quoteMustBeAnExplicitBoundedNonnegativeNumber() {
        assertTrue(allowed(credits = 0))
        assertTrue(allowed(credits = 120))
        assertFalse(allowed(credits = -1))
        assertFalse(allowed(credits = 100001))
    }
    @Test fun unknownIdentityIsNotWrittenAsOmniInHistory() {
        assertEquals(FlowReferencePolicy.UNOBSERVED_MODEL,
            FlowReferencePolicy.historyModel(FlowVideoParams.DEFAULT_MODEL, true))
        assertEquals(FlowReferencePolicy.UNOBSERVED_MODEL,
            FlowReferencePolicy.historyModel("another requested model", true))
    }
    @Test fun exactObservedSelectionKeepsItsExistingHistoryLabel() {
        assertEquals(FlowVideoParams.DEFAULT_MODEL,
            FlowReferencePolicy.historyModel(FlowVideoParams.DEFAULT_MODEL, false))
    }
    @Test fun confirmationExplainsUnknownIdentityExactQuoteAndSingleTaskScope() {
        val text = FlowReferencePolicy.explanation(FlowVideoParams.DEFAULT_MODEL, "9:16", "720p", 10, 120)
        assertTrue(text.contains("belum dapat memastikan"))
        assertTrue(text.contains("720p • 10 detik • 9:16 • x1"))
        assertTrue(text.contains("120 credit"))
        assertTrue(text.contains("bukan mengklaim"))
        assertTrue(text.contains("tidak berlaku untuk tugas/percobaan berikutnya"))
        assertFalse(text.contains("30 credit"))
    }
}
