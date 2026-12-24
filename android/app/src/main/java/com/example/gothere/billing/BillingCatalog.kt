package com.example.gothere.billing

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.QueryProductDetailsParams

/** Which products we ask Play about. No Android or network state, so it is unit tested. */
internal object BillingCatalog {
    val INAPP: Set<String> = PurchaseManager.LEGACY_INAPP_SKUS +
        PurchaseManager.BUNDLE_INAPP_SKUS + PurchaseManager.PRODUCT_RESIDENCY_PASS

    val SUBS: Set<String> = PurchaseManager.SUBSCRIPTION_SKUS + PurchaseManager.PRODUCT_SETTLED_ANNUAL

    /**
     * One request per product type. Play Billing throws "All products should be of the same
     * product type" for a mixed list, and swallows that exception when it happens inside
     * onBillingSetupFinished, which left the paywall without any price or button.
     */
    fun productQueries(): Map<String, QueryProductDetailsParams> = mapOf(
        BillingClient.ProductType.INAPP to query(INAPP, BillingClient.ProductType.INAPP),
        BillingClient.ProductType.SUBS to query(SUBS, BillingClient.ProductType.SUBS)
    )

    private fun query(ids: Set<String>, type: String): QueryProductDetailsParams =
        QueryProductDetailsParams.newBuilder()
            .setProductList(ids.map {
                QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(type).build()
            })
            .build()
}
