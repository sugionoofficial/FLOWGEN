package com.flowgen.ai.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAccessPolicyTest {

    // ---- isBlockedStatus ----

    @Test fun blockedStatusesAreBlocked() {
        for (status in listOf("suspended", "banned", "deleted")) {
            assertTrue(status, AccountAccessPolicy.isBlockedStatus(status))
        }
    }

    @Test fun blockedStatusIgnoresCaseAndSurroundingSpaces() {
        for (status in listOf("SUSPENDED", " Banned ", "DeLeTeD", "\t banned \n")) {
            assertTrue(status, AccountAccessPolicy.isBlockedStatus(status))
        }
    }

    @Test fun activeEmptyNullAndUnknownStatusesAreNotBlocked() {
        for (status in listOf<String?>("active", "ACTIVE", " active ", "", "   ", null, "pending", "unknown")) {
            assertFalse(status.toString(), AccountAccessPolicy.isBlockedStatus(status))
        }
    }

    // ---- normalizeRole / assignableRoles ----

    @Test fun normalizeRoleTrimsLowercasesAndDefaultsUnknownToUser() {
        assertEquals("owner", AccountAccessPolicy.normalizeRole(" OWNER "))
        assertEquals("admin", AccountAccessPolicy.normalizeRole("Admin"))
        assertEquals("user", AccountAccessPolicy.normalizeRole("user"))
        assertEquals("user", AccountAccessPolicy.normalizeRole(""))
        assertEquals("user", AccountAccessPolicy.normalizeRole(null))
        assertEquals("user", AccountAccessPolicy.normalizeRole("superadmin"))
    }

    @Test fun onlyOwnerSeesOwnerInAssignableRoles() {
        assertEquals(listOf("user", "admin", "owner"), AccountAccessPolicy.assignableRoles("owner"))
        assertEquals(listOf("user", "admin", "owner"), AccountAccessPolicy.assignableRoles(" Owner "))
        assertEquals(listOf("user", "admin"), AccountAccessPolicy.assignableRoles("admin"))
        assertEquals(listOf("user", "admin"), AccountAccessPolicy.assignableRoles("user"))
        assertEquals(listOf("user", "admin"), AccountAccessPolicy.assignableRoles(null))
    }

    // ---- canAdminModify ----

    @Test fun adminCanModifyUsersAndOtherAdmins() {
        assertTrue(AccountAccessPolicy.canAdminModify("admin-1", "admin", "user-1", "user"))
        assertTrue(AccountAccessPolicy.canAdminModify("admin-1", "admin", "admin-2", "admin"))
    }

    @Test fun adminCannotModifyOwner() {
        assertFalse(AccountAccessPolicy.canAdminModify("admin-1", "admin", "owner-1", "owner"))
        assertFalse(AccountAccessPolicy.canAdminModify("admin-1", "admin", "owner-1", " OWNER "))
    }

    @Test fun ownerCanModifyUsersAdminsAndOtherOwners() {
        assertTrue(AccountAccessPolicy.canAdminModify("owner-1", "owner", "user-1", "user"))
        assertTrue(AccountAccessPolicy.canAdminModify("owner-1", "owner", "admin-1", "admin"))
        assertTrue(AccountAccessPolicy.canAdminModify("owner-1", "owner", "owner-2", "owner"))
    }

    @Test fun nobodyCanModifyThemselves() {
        assertFalse(AccountAccessPolicy.canAdminModify("user-1", "user", "user-1", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("admin-1", "admin", "admin-1", "admin"))
        assertFalse(AccountAccessPolicy.canAdminModify("owner-1", "owner", "owner-1", "owner"))
        // Spasi tepi pada ID tidak menghindari aturan akun sendiri.
        assertFalse(AccountAccessPolicy.canAdminModify(" owner-1 ", "owner", "owner-1", "owner"))
    }

    @Test fun nonStaffCannotModifyAnyone() {
        assertFalse(AccountAccessPolicy.canAdminModify("user-1", "user", "user-2", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("user-1", "user", "admin-1", "admin"))
        assertFalse(AccountAccessPolicy.canAdminModify("user-1", null, "user-2", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("user-1", "", "user-2", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("user-1", "superadmin", "user-2", "user"))
    }

    @Test fun blankActorOrTargetIdFailsClosed() {
        assertFalse(AccountAccessPolicy.canAdminModify(null, "owner", "user-1", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("", "owner", "user-1", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("  ", "admin", "user-1", "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("owner-1", "owner", null, "user"))
        assertFalse(AccountAccessPolicy.canAdminModify("owner-1", "owner", "", "user"))
    }

    @Test fun actorRoleIsNormalized() {
        assertTrue(AccountAccessPolicy.canAdminModify("admin-1", " ADMIN ", "user-1", "user"))
        assertTrue(AccountAccessPolicy.canAdminModify("owner-1", "Owner", "owner-2", "owner"))
    }

    // ---- canAssignRole ----

    @Test fun adminCanAssignUserAndAdminRoles() {
        assertTrue(AccountAccessPolicy.canAssignRole("admin-1", "admin", "user-1", "user", "admin"))
        assertTrue(AccountAccessPolicy.canAssignRole("admin-1", "admin", "admin-2", "admin", "user"))
        assertTrue(AccountAccessPolicy.canAssignRole("admin-1", "admin", "user-1", "user", "user"))
    }

    @Test fun onlyOwnerCanGrantOwnerRole() {
        assertFalse(AccountAccessPolicy.canAssignRole("admin-1", "admin", "user-1", "user", "owner"))
        assertFalse(AccountAccessPolicy.canAssignRole("admin-1", "admin", "admin-2", "admin", " OWNER "))
        assertFalse(AccountAccessPolicy.canAssignRole("user-1", "user", "user-2", "user", "owner"))
        assertTrue(AccountAccessPolicy.canAssignRole("owner-1", "owner", "user-1", "user", "owner"))
        assertTrue(AccountAccessPolicy.canAssignRole("owner-1", "owner", "admin-1", "admin", "owner"))
    }

    @Test fun ownerCanDemoteAnotherOwnerButNotThemselves() {
        assertTrue(AccountAccessPolicy.canAssignRole("owner-1", "owner", "owner-2", "owner", "admin"))
        assertTrue(AccountAccessPolicy.canAssignRole("owner-1", "owner", "owner-2", "owner", "user"))
        assertFalse(AccountAccessPolicy.canAssignRole("owner-1", "owner", "owner-1", "owner", "user"))
        assertFalse(AccountAccessPolicy.canAssignRole("owner-1", "owner", "owner-1", "owner", "owner"))
    }

    @Test fun adminCannotChangeOwnerAccountRoleAtAll() {
        assertFalse(AccountAccessPolicy.canAssignRole("admin-1", "admin", "owner-1", "owner", "user"))
        assertFalse(AccountAccessPolicy.canAssignRole("admin-1", "admin", "owner-1", "owner", "admin"))
        assertFalse(AccountAccessPolicy.canAssignRole("admin-1", "admin", "owner-1", "owner", "owner"))
    }

    @Test fun invalidNewRoleIsRejected() {
        assertFalse(AccountAccessPolicy.canAssignRole("owner-1", "owner", "user-1", "user", "superadmin"))
        assertFalse(AccountAccessPolicy.canAssignRole("owner-1", "owner", "user-1", "user", ""))
        assertFalse(AccountAccessPolicy.canAssignRole("owner-1", "owner", "user-1", "user", null))
    }

    @Test fun newRoleIsNormalized() {
        assertTrue(AccountAccessPolicy.canAssignRole("admin-1", "admin", "user-1", "user", " Admin "))
        assertTrue(AccountAccessPolicy.canAssignRole("owner-1", "owner", "user-1", "user", "OWNER"))
    }
}
