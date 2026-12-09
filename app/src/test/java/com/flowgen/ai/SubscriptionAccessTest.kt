package com.flowgen.ai

import org.junit.Assert.*
import org.junit.Test

class SubscriptionAccessTest {
    @Test fun freeAccountsHaveExactlyOneSlotRegardlessOfStaffOrOldPlan() {
        val oldStaff=FlowGenSession.isStaff
        val oldActive=FlowGenSession.subscriptionActive
        val oldCode=FlowGenSession.planCode
        val oldMax=FlowGenSession.maxBulkAccounts
        try {
            FlowGenSession.subscriptionActive=false
            FlowGenSession.planCode="turbo"
            FlowGenSession.maxBulkAccounts=200
            for(staff in listOf(false,true)) {
                FlowGenSession.isStaff=staff
                assertEquals(FlowPlanTier.NONE,FlowPlanLimits.currentTier())
                assertEquals(1,FlowPlanLimits.currentMaxAccounts())
            }
        } finally {
            FlowGenSession.isStaff=oldStaff; FlowGenSession.subscriptionActive=oldActive
            FlowGenSession.planCode=oldCode; FlowGenSession.maxBulkAccounts=oldMax
        }
    }
    @Test fun paidAccountLimitsAreUnchanged() {
        assertEquals(10,FlowPlanLimits.maxAccounts(FlowPlanTier.PREMIUM))
        assertEquals(20,FlowPlanLimits.maxAccounts(FlowPlanTier.PERTAMAX))
        assertEquals(GoogleFlowAccountStore.MAX_ACCOUNTS,FlowPlanLimits.maxAccounts(FlowPlanTier.TURBO))
    }
    @Test fun freeAccountCannotUseMaxAdz() {
        assertFalse(FlowPlanLimits.maxAdzModelAllowed(FlowPlanTier.NONE,"MaxFlash fast",true))
        assertFalse(FlowPlanLimits.maxAdzModelAllowed(FlowPlanTier.NONE,"gpt-image-2.5-flare",false))
        assertTrue(FlowPlanLimits.maxAdzModelAllowed(FlowPlanTier.PREMIUM,"MaxFlash fast",true))
        assertFalse(FlowPlanLimits.maxAdzModelAllowed(FlowPlanTier.PREMIUM,"MaxFlash Ultra",true))
        assertTrue(FlowPlanLimits.maxAdzModelAllowed(FlowPlanTier.PERTAMAX,"MaxFlash Ultra",true))
    }
    @Test fun paymentAmountsUseIndonesianGrouping() {
        assertEquals("Rp 25.000",subscriptionMoney("25000.00"))
        assertEquals("Rp 50.000",subscriptionMoney("50000"))
        assertEquals("Rp 100.000",subscriptionMoney("100000.00"))
    }
}
