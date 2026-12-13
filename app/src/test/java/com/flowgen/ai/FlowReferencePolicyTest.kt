package com.flowgen.ai

import org.junit.Assert.*
import org.junit.Test

class FlowReferencePolicyTest {
    private fun allowed(
        motion: Boolean = true,
        video: Boolean = true,
        mode: String = "ingredients",
        model: String = FlowVideoParams.DEFAULT_MODEL,
        ratio: String = "9:16",
        resolution: String = "720p",
        output: Int = 1,
        duration: Int = 10,
        hasVideo: Boolean = true,
        foregroundSingleTask: Boolean = true,
        credits: Int = 30,
        observedDuration: Int = duration
    ) = FlowReferencePolicy.canAutoUseReferenceSettings(
        motion, video, mode, model, ratio, resolution, output, duration,
        hasVideo, foregroundSingleTask, credits, observedDuration
    )

    @Test fun exact720pQuoteCanContinueWithoutAConfirmationCard() {
        assertTrue(allowed())
    }

    @Test fun exact360pQuoteCanContinueWithoutAConfirmationCard() {
        assertTrue(allowed(resolution = "360p", credits = 10))
    }

    @Test fun imageTasksCannotUseReferenceMotionSettings() {
        assertFalse(allowed(video = false))
    }

    @Test fun nonMotionTasksCannotUseReferenceMotionSettings() {
        assertFalse(allowed(motion = false))
    }

    @Test fun framesModeCannotUseIngredientLockedVerification() {
        assertFalse(allowed(mode = "frames"))
    }

    @Test fun unknownVideoModeCannotUseIngredientLockedVerification() {
        assertFalse(allowed(mode = "auto"))
    }

    @Test fun aVideoReferenceIsRequired() {
        assertFalse(allowed(hasVideo = false))
    }

    @Test fun backgroundOrBatchTasksCannotAutoContinue() {
        assertFalse(allowed(foregroundSingleTask = false))
    }

    @Test fun theInternalMotionModelMustBeSupported() {
        assertFalse(allowed(model = "Omni 1.20 flash"))
    }

    @Test fun theRetiredOmniModelCannotBeUsed() {
        assertFalse(allowed(model = "Omni 1.1 flash"))
    }

    @Test fun veoCannotUseTheHiddenModelException() {
        assertFalse(allowed(model = "Veo 3.1 lite"))
    }

    @Test fun unsupportedModelVariantsCannotBeNormalizedIntoPermission() {
        assertFalse(allowed(model = "Omni 1.2 flash lite"))
    }

    @Test fun anUnspecifiedModelCannotUseTheHiddenModelException() {
        assertFalse(allowed(model = ""))
    }

    @Test fun unsupportedSquareRatioIsRejected() {
        assertFalse(allowed(ratio = "1:1"))
    }

    @Test fun unsupportedFourByThreeRatioIsRejected() {
        assertFalse(allowed(ratio = "4:3"))
    }

    @Test fun unsupportedResolutionIsRejected() {
        assertFalse(allowed(resolution = "1080p"))
    }

    @Test fun outputMustBeExactlyOne() {
        for (n in listOf(0, 2, 3, 4, 10)) assertFalse("output $n", allowed(output = n))
    }

    @Test fun requestedDurationMustBeExactlyTenSeconds() {
        for (n in listOf(0, 6, 8, 9, 11, 20)) {
            assertFalse("requested duration $n", allowed(duration = n))
        }
    }

    @Test fun observedIngredientDurationMustMatchTheRequestExactly() {
        for (n in listOf(0, 1, 6, 8, 9, 11, 20)) {
            assertFalse("observed duration $n", allowed(observedDuration = n))
        }
    }

    @Test fun aLowerOrUnboundedProviderQuoteCannotAutoContinue() {
        assertFalse(allowed(credits = 0))
        assertFalse(allowed(credits = 27))
        assertFalse(allowed(credits = -1))
    }

    @Test fun aHigherProviderQuoteCannotAutoContinue() {
        assertFalse(allowed(credits = 120))
    }

    @Test fun resolutionAndQuoteMustMatchTheMotionPriceTable() {
        assertFalse(allowed(resolution = "360p", credits = 30))
        assertFalse(allowed(resolution = "720p", credits = 10))
    }

    @Test fun historyKeepsTheModelUnobservedForReferenceTasks() {
        assertEquals("Flow (model tidak ditampilkan)", FlowReferencePolicy.UNOBSERVED_MODEL)
        assertEquals(FlowReferencePolicy.UNOBSERVED_MODEL,
            FlowReferencePolicy.historyModel(FlowVideoParams.DEFAULT_MODEL, true))
        assertEquals(FlowReferencePolicy.UNOBSERVED_MODEL,
            FlowReferencePolicy.historyModel("another requested model", true))
    }

    @Test fun ordinaryTaskHistoryKeepsItsRequestedModel() {
        assertEquals(FlowVideoParams.DEFAULT_MODEL,
            FlowReferencePolicy.historyModel(FlowVideoParams.DEFAULT_MODEL, false))
    }

    @Test fun legacyHistoryCanStillRetainPreviouslyConfirmedIngredientDuration() {
        assertEquals("9", FlowReferencePolicy.historyDuration("10", true, 9))
        assertEquals("10", FlowReferencePolicy.historyDuration("10", false, 9))
        assertEquals("10", FlowReferencePolicy.historyDuration("10", true, 10))
        for (bad in listOf(-1, 0, 11, 100)) {
            assertEquals("10", FlowReferencePolicy.historyDuration("10", true, bad))
        }
        for (request in listOf("", "6", "9", "11", "invalid")) {
            assertEquals(request, FlowReferencePolicy.historyDuration(request, true, 9))
        }
        assertFalse(allowed(observedDuration = 9, credits = 27))
    }
}
