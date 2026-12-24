package com.example.gothere.billing

import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_ALL_ACCESS_ANNUAL
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_ALL_COUNTRIES
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_AMERICAS_BUNDLE
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_EUROPE_BUNDLE
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_IRELAND
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_PORTUGAL
import com.example.gothere.billing.PurchaseManager.Companion.PRODUCT_SETTLED_ANNUAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementsTest {
    private val nothing = Entitlements(emptySet(), SubscriptionStatus.None)
    private val packAndSub = Entitlements(setOf(PRODUCT_PORTUGAL), SubscriptionStatus.Active(null))
    private val free = setOf("spain", "canada")

    private fun reconcile(prev: Entitlements, inapp: Set<String>?, subs: Set<String>?, complete: Boolean = true) =
        Entitlements.reconcile(prev, inapp, subs, complete)

    @Test fun `failed lookups change nothing`() {
        assertEquals(packAndSub, reconcile(packAndSub, null, null))
    }

    @Test fun `failed subs lookup does not expire the subscription`() {
        assertEquals(packAndSub, reconcile(packAndSub, setOf(PRODUCT_PORTUGAL), null))
    }

    @Test fun `failed inapp lookup keeps packs`() {
        val r = reconcile(packAndSub, null, emptySet())
        assertEquals(setOf(PRODUCT_PORTUGAL), r.skus)
        assertEquals(SubscriptionStatus.Expired, r.subscription)
    }

    @Test fun `complete lookup removes a refunded pack and an ended subscription`() {
        val r = reconcile(packAndSub, emptySet(), emptySet())
        assertEquals(free, r.countries(legacyPaidInstall = false))
        assertEquals(SubscriptionStatus.Expired, r.subscription)
    }

    @Test fun `a second pack keeps the first`() {
        val r = reconcile(Entitlements(setOf(PRODUCT_PORTUGAL), SubscriptionStatus.None), setOf(PRODUCT_IRELAND), emptySet(), complete = false)
        assertEquals(free + "portugal" + "ireland", r.countries(false))
    }

    @Test fun `subscribing keeps the pack, and it survives the subscription ending`() {
        val subscribed = reconcile(Entitlements(setOf(PRODUCT_PORTUGAL), SubscriptionStatus.None), emptySet(), setOf(PRODUCT_ALL_ACCESS_ANNUAL), complete = false)
        assertTrue(subscribed.countries(false).containsAll(PurchaseManager.ALL_PAID_COUNTRIES))
        val ended = reconcile(subscribed, setOf(PRODUCT_PORTUGAL), emptySet())
        assertEquals(free + "portugal", ended.countries(false))
    }

    @Test fun `lifetime, both bundles and legacy installs unlock everything`() {
        val all = free + PurchaseManager.ALL_PAID_COUNTRIES
        assertEquals(all, reconcile(nothing, setOf(PRODUCT_ALL_COUNTRIES), emptySet()).countries(false))
        assertEquals(all, reconcile(nothing, setOf(PRODUCT_EUROPE_BUNDLE, PRODUCT_AMERICAS_BUNDLE), emptySet()).countries(false))
        assertEquals(all, nothing.countries(legacyPaidInstall = true))
    }

    @Test fun `settled annual is not all access`() {
        val r = reconcile(nothing, emptySet(), setOf(PRODUCT_SETTLED_ANNUAL))
        assertEquals(setOf(PRODUCT_SETTLED_ANNUAL), r.skus)
        assertFalse(r.subscription.isActive)
        assertEquals(emptySet<String>(), reconcile(r, emptySet(), emptySet()).skus)
    }
}
