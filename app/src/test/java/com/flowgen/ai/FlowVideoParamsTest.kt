package com.flowgen.ai

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** Existing price/capability policy only; no provider/credit-consuming calls. */
class FlowVideoParamsTest {
    private val omni = "Omni 1.2 flash"
    private val retired = "Omni 1.1 flash"
    private val veo = "Veo 3.1 lite"

    @Test fun defaultAndAllCurrentListsExcludeRetiredModel() {
        assertEquals(omni, FlowVideoParams.DEFAULT_MODEL)
        assertEquals(listOf(omni, veo), FlowVideoParams.MODELS)
        assertEquals(listOf(omni), FlowVideoParams.modelsFor(true))
        assertFalse(FlowVideoParams.MODELS.contains(retired))
    }

    @Test fun supportedSpellingCanonicalizesCaseWhitespaceAndPresentationSeparators() {
        for (value in listOf("OMNI 1.2 FLASH", "Omni\u00a01.2\nFlash", "Omni-1.2-Flash", "Omni\u200b1.2Flash")) {
            assertEquals(value, omni, FlowVideoParams.supportedModel(value))
        }
        assertEquals(veo, FlowVideoParams.supportedModel("VEO 3.1 LITE"))
    }

    @Test fun modelIdentityIsLocaleIndependent() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(omni, FlowVideoParams.supportedModel("OMNI 1.2 FLASH"))
        } finally { Locale.setDefault(previous) }
    }

    @Test fun executionLookupRejectsRetiredUnknownAndSimilarNamesRatherThanChangingModel() {
        for (value in listOf(retired, "Omni 1.2", "Omni 1.20 Flash", "Omni 1.2 Flash Lite", "Omni 1.2 Fast", "Veo 3.1 Fast", "", "unknown")) {
            assertNull(value, FlowVideoParams.supportedModel(value))
        }
        assertTrue(FlowVideoParams.isRetiredModel("Omni 1.1 Flash"))
        assertFalse(FlowVideoParams.isRetiredModel("Omni 1.11 Flash"))
    }

    @Test fun historyFormMigrationReplacesRetiredOrMissingModelBeforeSubmission() {
        for (value in listOf(retired, "", "unknown")) assertEquals(omni, FlowVideoParams.normalizeModel(value))
        assertEquals(veo, FlowVideoParams.normalizeModel(veo))
    }

    @Test fun motionFormMigratesVeoButExecutionLookupCannotSilentlyAcceptIt() {
        assertEquals(omni, FlowVideoParams.normalizeModel(veo, motion = true))
        assertNull(FlowVideoParams.supportedModel(veo, motion = true))
        assertEquals(omni, FlowVideoParams.supportedModel(omni, motion = true))
    }

    @Test fun creditUnknownStillMigratesModelAndNormalizesEveryParameter() {
        val fit = FlowVideoParams.fitToCredit(FlowVideoParams.Selection(retired, "1080p", 8, 12), -1)
        assertEquals(FlowVideoParams.Selection(omni, "720p", 10, 4), fit)
    }

    @Test fun sufficientCreditCannotKeepRetiredModelThroughEarlyReturn() {
        val fit = FlowVideoParams.fitToCredit(FlowVideoParams.Selection(retired, "720p", 10, 1), 100)
        assertEquals(FlowVideoParams.Selection(omni, "720p", 10, 1), fit)
        assertEquals(30, FlowVideoParams.totalCredit(fit!!.model, fit.resolution, fit.duration, fit.output))
    }

    @Test fun formerlyAffordableRetiredPriceDoesNotUnderestimateOmni12() {
        val fit = FlowVideoParams.fitToCredit(FlowVideoParams.Selection(retired, "720p", 10, 1), 15)!!
        assertEquals(omni, fit.model)
        assertEquals("360p", fit.resolution)
        assertEquals(10, fit.duration)
        assertTrue(FlowVideoParams.totalCredit(fit.model, fit.resolution, fit.duration, fit.output) <= 15)
        assertEquals(30, FlowVideoParams.creditPerOutput(retired, "720p", 10))
    }

    @Test fun omni12ExistingCreditTableIsUnchanged() {
        assertEquals(6, FlowVideoParams.creditPerOutput(omni, "360p", 6))
        assertEquals(18, FlowVideoParams.creditPerOutput(omni, "720p", 6))
        assertEquals(10, FlowVideoParams.creditPerOutput(omni, "360p", 10))
        assertEquals(30, FlowVideoParams.creditPerOutput(omni, "720p", 10))
        assertEquals(120, FlowVideoParams.totalCredit(omni, "720p", 10, 4))
        assertEquals(6, FlowVideoParams.minCredit(omni))
    }

    @Test fun motionKeeps10SecondsOneOutputAndItsExistingCosts() {
        assertEquals(10, FlowVideoParams.creditPerOutput(omni, "360p", 10, motion = true))
        assertEquals(30, FlowVideoParams.creditPerOutput(omni, "720p", 10, motion = true))
        assertEquals(listOf("360p", "720p"), FlowVideoParams.resolutionsFor(omni))
        assertEquals(10, FlowVideoParams.totalCredit(omni, "360p", 10, 4, motion = true))
        assertEquals(30, FlowVideoParams.totalCredit(omni, "720p", 10, 4, motion = true))
        assertEquals(listOf(10), FlowVideoParams.durationsFor(omni, motion = true))
        assertEquals(1..1, FlowVideoParams.outputsFor(true))
        assertEquals(10, FlowVideoParams.minCredit(veo, motion = true))
    }

    @Test fun motionNormalizesEvenWhenCreditIsUnknownOrSufficient() {
        for (credit in listOf(-1, 100)) {
            assertEquals(FlowVideoParams.Selection(omni, "720p", 10, 1),
                FlowVideoParams.fitToCredit(FlowVideoParams.Selection(retired, "720p", 6, 4), credit, motion = true))
        }
    }

    @Test fun motionCannotFallBackToVeoWhenCreditIsInsufficient() {
        assertNull(FlowVideoParams.fitToCredit(FlowVideoParams.Selection(omni, "360p", 10, 1), 9, motion = true))
        val fit = FlowVideoParams.fitToCredit(FlowVideoParams.Selection(omni, "720p", 10, 1), 10, motion = true)!!
        assertEquals(FlowVideoParams.Selection(omni, "360p", 10, 1), fit)
    }

    @Test fun noAffordableCurrentModelDoesNotReviveOmni11CheapPrice() {
        assertNull(FlowVideoParams.fitToCredit(FlowVideoParams.Selection(retired, "360p", 6, 1), 5))
        assertNull(FlowVideoParams.fitToCredit(FlowVideoParams.Selection(omni, "360p", 6, 1), 0))
    }

    @Test fun supportedAffordableSelectionRemainsUnchanged() {
        val current = FlowVideoParams.Selection(omni, "360p", 6, 2)
        assertEquals(current, FlowVideoParams.fitToCredit(current, 12))
        assertEquals(current, FlowVideoParams.fitToCredit(current, -1))
    }

    @Test fun maximumOutputsAreAppliedBeforeAnyEarlyReturn() {
        val current = FlowVideoParams.Selection(omni, "720p", 10, 4)
        for (credit in listOf(-1, 1000)) assertEquals(1, FlowVideoParams.fitToCredit(current, credit, maxOutput = 1)!!.output)
    }

    @Test fun veoKeepsEightSecondsNoResolutionAndTenCredits() {
        assertEquals(emptyList<String>(), FlowVideoParams.resolutionsFor(veo))
        assertEquals(listOf(8), FlowVideoParams.durationsFor(veo))
        assertEquals(10, FlowVideoParams.creditPerOutput(veo, "720p", 10))
        assertEquals(FlowVideoParams.Selection(veo, "", 8, 1),
            FlowVideoParams.fitToCredit(FlowVideoParams.Selection(veo, "720p", 10, 1), -1))
    }

    @Test fun ratiosModesAndOutputRangesRemainUnchanged() {
        assertEquals(listOf("16:9", "9:16"), FlowVideoParams.RATIOS)
        assertEquals("9:16", FlowVideoParams.DEFAULT_RATIO)
        assertEquals(1..4, FlowVideoParams.outputsFor(false))
        assertEquals(listOf("ingredients", "frames"), FlowVideoMode.entries.map { it.code })
    }

    @Test fun bulkDefaultsAndCreditUseTheSameActiveModel() {
        val item = BulkFlowItem(type = BulkFlowType.VIDEO)
        assertEquals(omni, item.model)
        assertEquals("720p", item.videoResolution())
        assertEquals(10, item.videoDuration())
        assertEquals(30, item.videoCreditEach())
        assertEquals("Nano banana 2.1", BulkFlowItem().model)
    }

    @Test fun bulkAllowanceHasNoRetiredThreeVideoAssumption() {
        for (model in listOf(omni, retired, "unknown")) {
            assertEquals(2, FlowPlanLimits.videosPerAccount(model))
            assertEquals(1, FlowPlanLimits.videosPerAccount(model, 50, 30))
            assertEquals(2, FlowPlanLimits.videosPerAccount(model, 60, 30))
        }
        assertEquals(5, FlowPlanLimits.videosPerAccount(veo, 50, 10))
        assertEquals(50, FlowPlanLimits.MIN_BULK_CREDIT)
    }

    @Test fun bulkStillHonorsSubscriptionGateAndCreditCap() {
        assertEquals(0, BulkFlowConfig.maxOutput(FlowPlanTier.NONE, 1, BulkFlowType.VIDEO, omni, listOf(60), 30))
        assertEquals(3, BulkFlowConfig.maxOutput(FlowPlanTier.PREMIUM, 10, BulkFlowType.VIDEO, omni, listOf(50, 60), 30))
        assertEquals(40, BulkFlowConfig.maxOutput(FlowPlanTier.PREMIUM, 10, BulkFlowType.IMAGE, "Nano banana 2.1", listOf(50), 0))
        assertNull(BulkFlowConfig.maxOutput(FlowPlanTier.TURBO, 100, BulkFlowType.IMAGE, "Nano banana 2.1", listOf(50), 0))
    }
}
