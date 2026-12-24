package com.example.gothere.billing

import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.QueryProductDetailsParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BillingCatalogTest {
    /** Uses the real Play Billing builder, which throws when a request mixes product types. */
    @Test fun `each product type gets its own valid request`() {
        assertEquals(setOf(ProductType.INAPP, ProductType.SUBS), BillingCatalog.productQueries().keys)
    }

    /** Documents the library rule that hid every buy button up to 1.15.5. */
    @Test fun `play billing rejects a mixed request`() {
        fun product(id: String, type: String) =
            QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(type).build()
        assertThrows(IllegalArgumentException::class.java) {
            QueryProductDetailsParams.newBuilder().setProductList(
                listOf(product("a", ProductType.INAPP), product("b", ProductType.SUBS))
            )
        }
    }

    @Test fun `every product on the paywall is requested once`() {
        assertTrue(BillingCatalog.INAPP.containsAll(PurchaseManager.COUNTRIES_BY_SKU.keys))
        assertTrue(PurchaseManager.PRODUCT_ALL_ACCESS_ANNUAL in BillingCatalog.SUBS)
        assertTrue(PurchaseManager.PRODUCT_ALL_ACCESS_MONTHLY in BillingCatalog.SUBS)
        assertTrue(BillingCatalog.INAPP.intersect(BillingCatalog.SUBS).isEmpty())
    }
}
