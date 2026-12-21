package com.flowgen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FLOWGEN kini gratis untuk semua (tanpa langganan): setiap pengguna mendapat
 * akses penuh setingkat TURBO apa pun data paket lamanya di sesi.
 */
class SubscriptionAccessTest {

    @Test
    fun everyUserIsFullAccessRegardlessOfPlanData() {
        FlowGenSession.subscriptionActive = false
        FlowGenSession.planCode = null
        FlowGenSession.planName = null
        assertEquals(FlowPlanTier.TURBO, FlowPlanLimits.currentTier())
        assertEquals(FlowPlanTier.TURBO, FlowPlanLimits.tier(null, null))
        assertEquals(FlowPlanTier.TURBO, FlowPlanLimits.tier("premium", "PREMIUM"))
        assertEquals(FlowPlanTier.TURBO, FlowPlanLimits.tier("turbo", "TURBO"))
    }

    @Test
    fun accountSlotsAreUnlimitedForEveryone() {
        assertTrue(FlowPlanLimits.isUnlimited(FlowPlanLimits.currentTier()))
        assertEquals(GoogleFlowAccountStore.MAX_ACCOUNTS, FlowPlanLimits.currentMaxAccounts())
    }

    @Test
    fun everyMaxAdzModelIsAllowed() {
        assertTrue(FlowPlanLimits.maxAdzModelAllowed("MaxFlash fast", true))
        assertTrue(FlowPlanLimits.maxAdzModelAllowed("MaxFlash Ultra", true))
        assertTrue(FlowPlanLimits.maxAdzModelAllowed("gpt-image-2.5-flare", false))
        assertTrue(FlowPlanLimits.maxAdzModelAllowed("model apa pun", true))
    }
}
