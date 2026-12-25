package com.example.gothere.billing

import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_AMERICAS_BUNDLE
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_EUROPE_BUNDLE
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_SPAIN
import com.example.gothere.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MovePackTest {
    private fun step(category: String?, source: String? = "seed", done: Boolean = false) =
        Task(title = "t", category = category, source = source, completed = done, countryId = "spain")

    /** Exact labels from tasks_seed.json and the wizard, which are worded differently. */
    private val laterPhases = listOf(
        "Phase 2: Documentation & Visa Application", "Phase 3: Pre-Move Preparations",
        "Phase 4: Arrival & Settling In Spain", "Phase 5: Long-Term Setup & Ongoing Compliance",
        "Phase 2: Documentation", "Phase 3: Application", "Phase 4: Arrival & Setup", "Phase 5: Residency Follow-up"
    )

    @Test fun `later seeded and wizard steps lock without the plan`() {
        laterPhases.forEach {
            assertTrue(it, MovePack.isLocked(step(it), hasFullPlan = false))
            assertTrue(it, MovePack.isLocked(step(it, source = "wizard"), hasFullPlan = false))
        }
    }

    @Test fun `nothing locks with the plan`() {
        laterPhases.forEach { assertFalse(MovePack.isLocked(step(it), hasFullPlan = true)) }
    }

    @Test fun `phase 1, own steps and finished steps never lock`() {
        assertFalse(MovePack.isLocked(step("Phase 1: Research & Planning"), false))
        laterPhases.forEach {
            assertFalse(MovePack.isLocked(step(it, source = null), false))
            assertFalse(MovePack.isLocked(step(it, done = true), false))
        }
    }

    @Test fun `existing installs and old accounts keep Spain free`() {
        assertTrue(MovePack.isGrandfathered(existingInstall = true, accountCreatedAtMs = null))
        assertTrue(MovePack.isGrandfathered(false, MovePack.ACCOUNT_CUTOFF_MS - 1))
        assertFalse(MovePack.isGrandfathered(false, MovePack.ACCOUNT_CUTOFF_MS))
        assertFalse(MovePack.isGrandfathered(false, null))
        assertFalse(MovePack.isGrandfathered(false, 0L))
    }

    @Test fun `an install is existing when an earlier version ran or it was updated`() {
        assertTrue(MovePack.wasInstalledBefore(trialMarkerMs = 5, firstInstallMs = 10, lastUpdateMs = 10))
        assertTrue(MovePack.wasInstalledBefore(0, firstInstallMs = 10, lastUpdateMs = 20))
        assertFalse(MovePack.wasInstalledBefore(0, firstInstallMs = 10, lastUpdateMs = 10))
        assertFalse(MovePack.wasInstalledBefore(0, 0, 0))
    }

    @Test fun `the Spain pack and the Europe bundle include Spain, the Americas bundle does not`() {
        val by = PurchaseManager.COUNTRIES_BY_SKU
        assertEquals(listOf("spain"), by[PRODUCT_SPAIN])
        assertTrue("spain" in by.getValue(PRODUCT_EUROPE_BUNDLE))
        assertFalse("spain" in by.getValue(PRODUCT_AMERICAS_BUNDLE))
        assertTrue(PRODUCT_SPAIN in BillingCatalog.INAPP)
    }

    @Test fun `the Spain pack opens no other paid country`() {
        assertEquals(setOf("spain", "canada"), Entitlements(setOf(PRODUCT_SPAIN), SubscriptionStatus.None).countries(false))
    }

    @Test fun `a grace period keeps access, a failed payment on hold does not`() {
        assertTrue(SubscriptionStatus.GracePeriod.isActive)
        assertFalse(SubscriptionStatus.BillingRetry.isActive)
    }
}
