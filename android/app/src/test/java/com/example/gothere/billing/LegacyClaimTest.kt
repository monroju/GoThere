package com.example.gothere.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyClaimTest {
    @Test
    fun `first account on a paid install claims it`() =
        assertEquals("buyer", LegacyClaim.claimant(hasPaidInstall = true, claimedBy = null, uid = "buyer"))

    @Test
    fun `a second account does not take over the claim`() =
        assertEquals("buyer", LegacyClaim.claimant(hasPaidInstall = true, claimedBy = "buyer", uid = "other"))

    @Test
    fun `the buyer keeps it on a new phone restored from backup`() =
        assertEquals("buyer", LegacyClaim.claimant(hasPaidInstall = false, claimedBy = "buyer", uid = "buyer"))

    @Test
    fun `signed out does not use up the claim`() =
        assertNull(LegacyClaim.claimant(hasPaidInstall = true, claimedBy = null, uid = null))

    @Test
    fun `a free install has nothing to claim`() =
        assertNull(LegacyClaim.claimant(hasPaidInstall = false, claimedBy = null, uid = "new"))
}
