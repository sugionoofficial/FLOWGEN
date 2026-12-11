package com.flowgen.ai

import org.junit.Assert.*
import org.junit.Test

class FlowReferencePolicyTest {
    private fun allowed(
        motion: Boolean = true, video: Boolean = true, mode: String = "ingredients",
        model: String = FlowVideoParams.DEFAULT_MODEL, output: Int = 1, duration: Int = 10,
        hasVideo: Boolean = true, interactive: Boolean = true, credits: Int = 30,
        observedDuration: Int = duration
    ) = FlowReferencePolicy.canOffer(motion, video, mode, model, output, duration, hasVideo, interactive, credits, observedDuration)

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
    @Test fun shorterIngredientDurationMayBeOfferedForTheOriginalTenSecondRequest() {
        assertTrue(allowed(observedDuration = 9, credits = 27))
        assertFalse(allowed(duration = 9, observedDuration = 9, credits = 27))
    }
    @Test fun observedDurationStaysWithinTheRequestedMotionCap() {
        for (n in 1..10) assertTrue("observed $n", allowed(observedDuration = n))
        for (n in listOf(-1, 0, 11, 20, 100)) assertFalse("observed $n", allowed(observedDuration = n))
    }
    @Test fun shorterDurationCannotBypassTheOtherNativeEligibilityChecks() {
        assertFalse(allowed(motion = false, observedDuration = 9))
        assertFalse(allowed(video = false, observedDuration = 9))
        assertFalse(allowed(mode = "frames", observedDuration = 9))
        assertFalse(allowed(model = "Veo 3.1 lite", observedDuration = 9))
        assertFalse(allowed(output = 2, observedDuration = 9))
        assertFalse(allowed(hasVideo = false, observedDuration = 9))
        assertFalse(allowed(interactive = false, observedDuration = 9))
    }
    @Test fun priceDoesNotPredictOrAuthorizeADuration() {
        assertTrue(allowed(observedDuration = 9, credits = 120))
        assertFalse(allowed(observedDuration = 11, credits = 27))
        assertFalse(allowed(observedDuration = 0, credits = 27))
        assertFalse(allowed(observedDuration = 9, credits = -1))
        assertFalse(allowed(observedDuration = 9, credits = 100001))
    }
    @Test fun aDifferentRequestedDurationCannotExpandTheException() {
        for (request in listOf(0, 6, 8, 9, 11, 20)) {
            assertFalse(FlowReferencePolicy.referenceDurationAllowed(request, 9))
        }
    }
    @Test fun shorterConsentDisclosesTheRequestedAndActualDurationWithTheActualQuote() {
        val text = FlowReferencePolicy.explanation(FlowVideoParams.DEFAULT_MODEL, "9:16", "720p", 9, 27, 10)
        assertTrue(text.contains("Durasi diminta: 10 detik"))
        assertTrue(text.contains("Durasi berdasarkan bahan di Flow: 9 detik"))
        assertTrue(text.contains("9 detik, bukan 10 detik"))
        assertTrue(text.contains("720p • 9 detik • 9:16 • x1"))
        assertTrue(text.contains("27 credit"))
        assertTrue(text.contains("belum dapat memastikan"))
        assertTrue(text.contains("tidak berlaku untuk tugas/percobaan berikutnya"))
        assertFalse(text.contains("720p • 10 detik"))
        assertFalse(text.contains("30 credit"))
    }
    @Test fun anEqualDurationDoesNotInventAParameterChange() {
        val text = FlowReferencePolicy.explanation(FlowVideoParams.DEFAULT_MODEL, "9:16", "720p", 10, 30, 10)
        assertTrue(text.contains("Durasi diminta: 10 detik"))
        assertTrue(text.contains("Durasi berdasarkan bahan di Flow: 10 detik"))
        assertFalse(text.contains("Durasi berbeda"))
    }
    @Test fun historyUsesObservedDurationOnlyForApprovedReferenceSettings() {
        assertEquals("9", FlowReferencePolicy.historyDuration("10", true, 9))
        assertEquals("10", FlowReferencePolicy.historyDuration("10", false, 9))
        assertEquals("10", FlowReferencePolicy.historyDuration("10", true, 10))
        for (bad in listOf(-1, 0, 11, 100)) {
            assertEquals("10", FlowReferencePolicy.historyDuration("10", true, bad))
        }
    }
    @Test fun historyDoesNotTurnInvalidRequestedParametersIntoApprovedDurationEvidence() {
        for (request in listOf("", "6", "9", "11", "invalid")) {
            assertEquals(request, FlowReferencePolicy.historyDuration(request, true, 9))
        }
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
