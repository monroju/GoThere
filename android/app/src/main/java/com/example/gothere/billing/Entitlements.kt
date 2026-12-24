package com.example.gothere.billing

/**
 * What the user owns, computed from Play purchases. Pure, so it is unit tested.
 *
 * @param skus owned one-time products, plus the Settled annual plan
 */
internal data class Entitlements(val skus: Set<String>, val subscription: SubscriptionStatus) {

    fun countries(legacyPaidInstall: Boolean): Set<String> {
        val all = legacyPaidInstall || subscription.isActive ||
            PurchaseManager.PRODUCT_ALL_COUNTRIES in skus ||
            (PurchaseManager.PRODUCT_EUROPE_BUNDLE in skus && PurchaseManager.PRODUCT_AMERICAS_BUNDLE in skus)
        return PurchaseManager.FREE_COUNTRIES +
            skus.flatMap { PurchaseManager.COUNTRIES_BY_SKU[it].orEmpty() } +
            if (all) PurchaseManager.ALL_PAID_COUNTRIES else emptyList()
    }

    companion object {
        /**
         * @param inapp owned INAPP product ids, or null when that lookup failed
         * @param subs owned SUBS product ids, or null when that lookup failed
         * @param complete true when the lists come from a full purchases query. False for a fresh
         *   purchase, where Play only reports the new item, so earlier purchases are kept.
         */
        fun reconcile(
            previous: Entitlements,
            inapp: Set<String>?,
            subs: Set<String>?,
            complete: Boolean
        ): Entitlements {
            val settled = PurchaseManager.PRODUCT_SETTLED_ANNUAL
            val keptInapp = if (complete && inapp != null) emptySet() else previous.skus - settled
            val keptSettled = if (complete && subs != null) emptySet() else previous.skus.filter { it == settled }.toSet()

            val skus = keptInapp + inapp.orEmpty().filter { it in BillingCatalog.INAPP } +
                keptSettled + subs.orEmpty().filter { it == settled }

            val subscription = when {
                subs.orEmpty().any { it in PurchaseManager.SUBSCRIPTION_SKUS } -> SubscriptionStatus.Active(null)
                // Only a lookup that worked can prove the subscription is gone.
                complete && subs != null && previous.subscription.isActive -> SubscriptionStatus.Expired
                else -> previous.subscription
            }
            return Entitlements(skus, subscription)
        }
    }
}
