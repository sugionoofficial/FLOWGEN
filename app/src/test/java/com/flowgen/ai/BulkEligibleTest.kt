package com.flowgen.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Syarat akun Bulk Flow per tipe: VIDEO minimal50 credit; IMAGE gratis
 * (free credit) — semua akun bisa dipilih, termasuk credit0 / belum terbaca.
 */
class BulkEligibleTest {

    private fun acc(credit: Int) = GoogleFlowAccount("u@example.com", 0, credit.toString(), credit)

    @Test
    fun videoRequiresAtLeastFiftyCredits() {
        assertTrue(FlowPlanLimits.bulkEligible(acc(50), BulkFlowType.VIDEO))
        assertTrue(FlowPlanLimits.bulkEligible(acc(120), BulkFlowType.VIDEO))
        assertFalse(FlowPlanLimits.bulkEligible(acc(49), BulkFlowType.VIDEO))
        assertFalse(FlowPlanLimits.bulkEligible(acc(0), BulkFlowType.VIDEO))
        assertFalse(FlowPlanLimits.bulkEligible(acc(-1), BulkFlowType.VIDEO))
    }

    @Test
    fun imageAllowsZeroAndUnreadCredits() {
        assertTrue(FlowPlanLimits.bulkEligible(acc(0), BulkFlowType.IMAGE))
        assertTrue(FlowPlanLimits.bulkEligible(acc(-1), BulkFlowType.IMAGE))
        assertTrue(FlowPlanLimits.bulkEligible(acc(3), BulkFlowType.IMAGE))
        assertTrue(FlowPlanLimits.bulkEligible(acc(999), BulkFlowType.IMAGE))
    }
}
