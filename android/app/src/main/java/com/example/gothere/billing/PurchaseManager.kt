package com.example.gothere.billing

import com.example.gothere.R
import android.app.Activity
import android.content.Context
import android.util.Log
import com.android.billingclient.api.*
import com.example.gothere.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * State machine for the all-access subscription introduced in the freemium pivot.
 * Mirrors iOS `SubscriptionStatus` exactly so the Firestore document format is shared.
 *
 * Note: Android Play Billing does not expose subscription expiration timestamps via
 * BillingClient.Purchase. Until Item 12 ships server-side validation via
 * Real-Time Developer Notifications, `Active.expiresAtSeconds` will typically be null
 * on this client — the iOS side populates it because StoreKit returns it directly.
 */
sealed class SubscriptionStatus {
    object None : SubscriptionStatus()
    data class Active(val expiresAtSeconds: Double?) : SubscriptionStatus()
    object BillingRetry : SubscriptionStatus()
    object GracePeriod : SubscriptionStatus()
    object Expired : SubscriptionStatus()

    val isActive: Boolean get() = this is Active

    /** Firestore-friendly representation. Wire format matches iOS `dictionaryRepresentation`. */
    fun toFirestoreMap(): Map<String, Any?> = when (this) {
        None -> mapOf("state" to "none")
        Expired -> mapOf("state" to "expired")
        BillingRetry -> mapOf("state" to "billingRetry")
        GracePeriod -> mapOf("state" to "gracePeriod")
        is Active -> {
            val base = mutableMapOf<String, Any?>("state" to "active")
            if (expiresAtSeconds != null) base["expiresAt"] = expiresAtSeconds
            base
        }
    }

    companion object {
        fun fromFirestoreMap(map: Map<String, Any?>?): SubscriptionStatus {
            if (map == null) return None
            return when (map["state"] as? String) {
                "active" -> Active((map["expiresAt"] as? Number)?.toDouble())
                "expired" -> Expired
                "billingRetry" -> BillingRetry
                "gracePeriod" -> GracePeriod
                else -> None
            }
        }
    }
}

/**
 * Manages in-app purchases and the all-access subscription via Google Play Billing.
 *
 * Two product families coexist during the freemium pivot:
 *   • Legacy per-country one-time IAPs (`com.gothere.<country>_pack`) — pre-freemium
 *     buyers keep their entitlements via the existing `purchasedCountries` set.
 *   • New all-access subscriptions (`com.gothere.all_access_*`) and region bundles
 *     (`com.gothere.europe_bundle`, `americas_bundle`) — drive `hasAllAccess` and
 *     surface in the new PaywallScreen sections (Item 11 mirrored from iOS).
 *
 * Call sites that read `purchasedCountries` keep working unchanged — whenever the
 * user has all-access through a subscription, the `all_countries` IAP, or both
 * region bundles, every paid country is automatically added to the set.
 */
class PurchaseManager private constructor(private val appContext: Context) : PurchasesUpdatedListener {

    companion object {
        private const val TAG = "PurchaseManager"

        // DEPRECATED 2026-Q3 — kept for owners pre-freemium. Existing buyers continue to
        // unlock the corresponding country via these one-time IAPs. New users see the
        // subscription + bundle SKUs below as the headline offering on PaywallScreen.
        const val PRODUCT_PORTUGAL = "com.gothere.portugal_pack"
        const val PRODUCT_MEXICO = "com.gothere.mexico_pack"
        const val PRODUCT_IRELAND = "com.gothere.ireland_pack"
        const val PRODUCT_ITALY = "com.gothere.italy_pack"
        const val PRODUCT_GERMANY = "com.gothere.germany_pack"
        const val PRODUCT_POLAND = "com.gothere.poland_pack"
        const val PRODUCT_ARGENTINA = "com.gothere.argentina_pack"
        const val PRODUCT_HUNGARY = "com.gothere.hungary_pack"
        const val PRODUCT_UK_ANCESTRY = "com.gothere.uk_ancestry_pack"
        const val PRODUCT_ALL_COUNTRIES = "com.gothere.all_countries"

        // New SKUs for the freemium pivot. Runtime-safe — queryProductDetails tolerates
        // products that aren't yet configured in Play Console; they simply don't appear
        // in `productDetails` until they're created.
        const val PRODUCT_ALL_ACCESS_MONTHLY = "com.gothere.all_access_monthly"
        const val PRODUCT_ALL_ACCESS_ANNUAL = "com.gothere.all_access_annual"
        const val PRODUCT_EUROPE_BUNDLE = "com.gothere.europe_bundle"
        const val PRODUCT_AMERICAS_BUNDLE = "com.gothere.americas_bundle"

        // Settled mode (post move). Ids mirror assets/settled/es_rules.json "skus".
        // Not yet created in Play Console: queries simply return nothing until they are.
        // They unlock Settled paid features only, never country content.
        const val PRODUCT_SETTLED_ANNUAL = "com.gothere.settled_annual"            // SUBS
        const val PRODUCT_RESIDENCY_PASS = "com.gothere.residency_pass"            // INAPP, multi year
        const val PRODUCT_BUNDLE_SETTLED_LOCALISTA = "com.gothere.bundle_settled_localista" // placeholder, not queried
        val SETTLED_SKUS = setOf(PRODUCT_SETTLED_ANNUAL, PRODUCT_RESIDENCY_PASS)

        /** Countries unlocked by the Europe region bundle. Excludes Spain (always free). */
        val EUROPE_BUNDLE_COUNTRIES = listOf(
            "portugal", "ireland", "italy", "germany", "poland", "hungary", "uk_ancestry"
        )

        /** Countries unlocked by the Americas region bundle. Excludes Canada (always free). */
        val AMERICAS_BUNDLE_COUNTRIES = listOf("mexico", "argentina")

        val ALL_PAID_COUNTRIES = EUROPE_BUNDLE_COUNTRIES + AMERICAS_BUNDLE_COUNTRIES

        // Spain and Canada are always free.
        // Spain is GoThere's original launch destination.
        // Canada is free for the v1 launch of the Fast-Track Eligibility module to ride the Bill C-3 news cycle.
        private val FREE_COUNTRIES = setOf("spain", "canada")

        // SKU sets for fast type lookups in processPurchases.
        private val LEGACY_INAPP_SKUS = setOf(
            PRODUCT_PORTUGAL, PRODUCT_MEXICO, PRODUCT_IRELAND, PRODUCT_ITALY,
            PRODUCT_GERMANY, PRODUCT_POLAND, PRODUCT_ARGENTINA, PRODUCT_HUNGARY,
            PRODUCT_UK_ANCESTRY, PRODUCT_ALL_COUNTRIES
        )
        private val BUNDLE_INAPP_SKUS = setOf(PRODUCT_EUROPE_BUNDLE, PRODUCT_AMERICAS_BUNDLE)
        private val SUBSCRIPTION_SKUS = setOf(PRODUCT_ALL_ACCESS_MONTHLY, PRODUCT_ALL_ACCESS_ANNUAL)

        @Volatile
        private var INSTANCE: PurchaseManager? = null

        fun getInstance(context: Context): PurchaseManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PurchaseManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        // PBL 8 removed the no-arg enablePendingPurchases(); this call is the documented
        // functional equivalent (one-time products only — we don't use prepaid plans).
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    private val firestore = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()

    private val _purchasedCountries = MutableStateFlow<Set<String>>(FREE_COUNTRIES)
    val purchasedCountries: StateFlow<Set<String>> = _purchasedCountries.asStateFlow()

    private val _productDetails = MutableStateFlow<Map<String, ProductDetails>>(emptyMap())
    val productDetails: StateFlow<Map<String, ProductDetails>> = _productDetails.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _subscriptionStatus = MutableStateFlow<SubscriptionStatus>(SubscriptionStatus.None)
    val subscriptionStatus: StateFlow<SubscriptionStatus> = _subscriptionStatus.asStateFlow()

    /**
     * Tracks owned non-consumable product IDs (legacy packs + region bundles + all_countries).
     * Subscriptions are reflected via `subscriptionStatus` instead.
     */
    private val _ownedSKUs = MutableStateFlow<Set<String>>(emptySet())
    val ownedSKUs: StateFlow<Set<String>> = _ownedSKUs.asStateFlow()

    /**
     * Server-granted, time-boxed premium window from the referral loop (a "free
     * month"), as unix seconds. Mirrored on `users/{uid}.promoAccessUntil` by the
     * redeemReferral Cloud Function. Kept SEPARATE from `subscriptionStatus` so a
     * launch-time Play reconcile — which has no real purchase to see behind a promo
     * grant — never clobbers it. `savePurchasesToFirestore` omits it (merge:true),
     * so the server value is preserved across client syncs.
     */
    private val _promoAccessUntil = MutableStateFlow<Double?>(null)
    val promoAccessUntil: StateFlow<Double?> = _promoAccessUntil.asStateFlow()

    /**
     * Pre-freemium paid install (see [LegacyEntitlementService]). Grant-only: set from the
     * device install record or from `users/{uid}.legacyPaidInstall`, never cleared.
     */
    private val _isLegacyPaidInstall = MutableStateFlow(false)
    val isLegacyPaidInstall: StateFlow<Boolean> = _isLegacyPaidInstall.asStateFlow()

    // Declared before init: init attaches the listener, and a later initializer would reset it.
    private var firestoreListener: com.google.firebase.firestore.ListenerRegistration? = null
    private var firestoreListenerUid: String? = null

    private fun grantLegacy() {
        if (!_isLegacyPaidInstall.value) {
            _isLegacyPaidInstall.value = true
            // Not a sale: kept out of purchase_completed so store reconciliation stays honest.
            com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.LEGACY_INSTALL_CONFIRMED, mapOf("\$set" to mapOf("is_paying" to true)))
        }
        _purchasedCountries.value = _purchasedCountries.value + ALL_PAID_COUNTRIES
    }

    private fun isPromoActive(): Boolean {
        val until = _promoAccessUntil.value ?: return false
        return until > System.currentTimeMillis() / 1000.0
    }

    init {
        if (LegacyEntitlementService.isLegacyPaidInstall(appContext)) grantLegacy()
        connectToPlayBilling()
        loadPurchasesFromFirestore()
    }

    private fun connectToPlayBilling() {
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    if (BuildConfig.DEBUG) Log.d(TAG, "Billing client connected")
                    _isConnected.value = true
                    queryProductDetails()
                    queryPurchases()
                } else {
                    if (BuildConfig.DEBUG) Log.e(TAG, "Billing setup failed: ${billingResult.debugMessage}")
                }
            }

            override fun onBillingServiceDisconnected() {
                if (BuildConfig.DEBUG) Log.w(TAG, "Billing service disconnected")
                _isConnected.value = false
                connectToPlayBilling()
            }
        })
    }

    private fun queryProductDetails() {
        // Legacy + bundle SKUs are INAPP; subscription SKUs are SUBS. Both are queried
        // in one call — Play Billing handles mixed product types.
        val productList = buildList {
            (LEGACY_INAPP_SKUS + BUNDLE_INAPP_SKUS).forEach { sku ->
                add(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(sku)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            }
            add(
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(PRODUCT_RESIDENCY_PASS)
                    .setProductType(BillingClient.ProductType.INAPP)
                    .build()
            )
            (SUBSCRIPTION_SKUS + PRODUCT_SETTLED_ANNUAL).forEach { sku ->
                add(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(sku)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
            }
        }

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        billingClient.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                // PBL 8 changed the callback's second arg from List<ProductDetails> to
                // QueryProductDetailsResult (which also carries unfetched products).
                val detailsMap = queryProductDetailsResult.productDetailsList.associateBy { it.productId }
                _productDetails.value = detailsMap
                if (BuildConfig.DEBUG) Log.d(TAG, "Product details loaded: ${detailsMap.keys}")
            } else {
                if (BuildConfig.DEBUG) Log.e(TAG, "Failed to query product details: ${billingResult.debugMessage}")
            }
        }
    }

    /**
     * Queries both INAPP and SUBS purchase sets. Each result is merged in
     * [reconcileFromPurchases] so the user's full entitlement picture is recomputed
     * atomically. Subscription expiration (sub gone from currentEntitlements) is
     * inferred by passing `hadPreviousSub` into the SUBS handler.
     */
    private fun queryPurchases() {
        billingClient.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        ) { inappResult, inappPurchases ->
            if (inappResult.responseCode != BillingClient.BillingResponseCode.OK) {
                if (BuildConfig.DEBUG) Log.e(TAG, "INAPP queryPurchases failed: ${inappResult.debugMessage}")
            }
            billingClient.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder()
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            ) { subsResult, subsPurchases ->
                if (subsResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    if (BuildConfig.DEBUG) Log.e(TAG, "SUBS queryPurchases failed: ${subsResult.debugMessage}")
                }
                reconcileFromPurchases(
                    inappPurchases = inappPurchases.orEmpty(),
                    subsPurchases = subsPurchases.orEmpty(),
                    fromQueryReconcile = true
                )
            }
        }
    }

    override fun onPurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.let {
                    logNewPurchases(it)
                    processPurchases(it)
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                if (BuildConfig.DEBUG) Log.d(TAG, "User canceled purchase")
                logPurchaseFailed("user_cancelled")
            }
            else -> {
                if (BuildConfig.DEBUG) Log.e(TAG, "Purchase error: ${billingResult.debugMessage}")
                logPurchaseFailed("billing_${billingResult.responseCode}")
            }
        }
    }

    /**
     * Handles purchases arriving from a fresh transaction (onPurchasesUpdated).
     * Splits the list by product type and delegates to [reconcileFromPurchases].
     * Note: a single onPurchasesUpdated callback only contains one product type at
     * a time (Play Billing returns INAPP and SUBS through separate paths), so we
     * partition by whether the SKU appears in [SUBSCRIPTION_SKUS].
     */
    private fun processPurchases(purchases: List<Purchase>) {
        val (subsPurchases, inappPurchases) = purchases.partition { purchase ->
            purchase.products.any { it in SUBSCRIPTION_SKUS || it == PRODUCT_SETTLED_ANNUAL }
        }
        reconcileFromPurchases(
            inappPurchases = inappPurchases,
            subsPurchases = subsPurchases,
            fromQueryReconcile = false
        )
    }

    /**
     * Single source of truth for translating Play Billing purchases into our state.
     * Walks the INAPP + SUBS purchase lists, computes the unlocked-countries set
     * (including all-access expansion), updates owned SKUs and subscription status,
     * and syncs to Firestore.
     *
     * @param fromQueryReconcile true when called from launch-time queryPurchases —
     *   enables the "sub disappeared → mark expired" transition. False during fresh
     *   onPurchasesUpdated calls (which may legitimately contain INAPP only).
     */
    private fun reconcileFromPurchases(
        inappPurchases: List<Purchase>,
        subsPurchases: List<Purchase>,
        fromQueryReconcile: Boolean
    ) {
        val unlockedCountries = FREE_COUNTRIES.toMutableSet()
        val skus = mutableSetOf<String>()
        var sawSubscription = false

        // INAPP — legacy packs + region bundles + all_countries lifetime.
        for (purchase in inappPurchases) {
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) continue
            if (!purchase.isAcknowledged) acknowledgePurchase(purchase)

            purchase.products.forEach { productId ->
                when (productId) {
                    PRODUCT_PORTUGAL -> { unlockedCountries.add("portugal"); skus.add(productId) }
                    PRODUCT_MEXICO -> { unlockedCountries.add("mexico"); skus.add(productId) }
                    PRODUCT_IRELAND -> { unlockedCountries.add("ireland"); skus.add(productId) }
                    PRODUCT_ITALY -> { unlockedCountries.add("italy"); skus.add(productId) }
                    PRODUCT_GERMANY -> { unlockedCountries.add("germany"); skus.add(productId) }
                    PRODUCT_POLAND -> { unlockedCountries.add("poland"); skus.add(productId) }
                    PRODUCT_ARGENTINA -> { unlockedCountries.add("argentina"); skus.add(productId) }
                    PRODUCT_HUNGARY -> { unlockedCountries.add("hungary"); skus.add(productId) }
                    PRODUCT_UK_ANCESTRY -> { unlockedCountries.add("uk_ancestry"); skus.add(productId) }
                    PRODUCT_ALL_COUNTRIES -> {
                        unlockedCountries.addAll(ALL_PAID_COUNTRIES)
                        skus.add(productId)
                    }
                    PRODUCT_EUROPE_BUNDLE -> {
                        unlockedCountries.addAll(EUROPE_BUNDLE_COUNTRIES)
                        skus.add(productId)
                    }
                    PRODUCT_AMERICAS_BUNDLE -> {
                        unlockedCountries.addAll(AMERICAS_BUNDLE_COUNTRIES)
                        skus.add(productId)
                    }
                    PRODUCT_RESIDENCY_PASS -> skus.add(productId)
                }
            }
        }

        // SUBS — all-access subscription.
        for (purchase in subsPurchases) {
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) continue
            if (!purchase.isAcknowledged) acknowledgePurchase(purchase)
            // Settled annual is a SUBS product but must not flip the all-access state.
            if (PRODUCT_SETTLED_ANNUAL in purchase.products) skus.add(PRODUCT_SETTLED_ANNUAL)
            if (purchase.products.any { it in SUBSCRIPTION_SKUS }) {
                sawSubscription = true
                // Write the iapPurchases/{purchaseToken} lookup so the Firebase
                // IAP function (Item 12) can map Play RTDN events back to this
                // Firebase user on renewal / refund / expiration.
                writePurchaseLookup(purchase)
            }
        }

        // Subscription state machine.
        // Play Billing client doesn't expose expiration timestamps — until Item 12
        // wires server-side RTDN, we mark the sub Active with null expiration while
        // it appears in queryPurchases, and Expired the first time a reconcile
        // doesn't return it.
        val newSubStatus: SubscriptionStatus = when {
            sawSubscription -> SubscriptionStatus.Active(expiresAtSeconds = null)
            fromQueryReconcile && _subscriptionStatus.value.isActive -> SubscriptionStatus.Expired
            else -> _subscriptionStatus.value  // preserve when a non-reconcile call processed only INAPP
        }

        // hasAllAccess expansion — make purchasedCountries reflect everything the user
        // can reach, so call sites that already gate on .contains(country) keep working.
        val effectivelyAllAccess = newSubStatus.isActive ||
            PRODUCT_ALL_COUNTRIES in skus ||
            (PRODUCT_EUROPE_BUNDLE in skus && PRODUCT_AMERICAS_BUNDLE in skus)
        if (effectivelyAllAccess || _isLegacyPaidInstall.value) {
            unlockedCountries.addAll(ALL_PAID_COUNTRIES)
        }

        _purchasedCountries.value = unlockedCountries
        _ownedSKUs.value = skus
        _subscriptionStatus.value = newSubStatus

        savePurchasesToFirestore(unlockedCountries, skus, newSubStatus)

        if (fromQueryReconcile && restoreRequested) {
            restoreRequested = false
            val restored = skus + (inappPurchases + subsPurchases)
                .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                .flatMap { it.products }
            restored.toSet().forEach { productId ->
                com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.PURCHASE_RESTORED, mapOf("product_id" to productId))
            }
        }

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Reconciled: countries=$unlockedCountries, skus=$skus, sub=$newSubStatus")
        }
    }

    /** Product the user last tapped buy on, for purchase_failed (Play's cancel callback has no purchase). */
    private var pendingProductId: String? = null
    /** Set by [restorePurchases] so the next query reconcile reports purchase_restored. */
    private var restoreRequested = false

    private fun priceProps(productId: String): Map<String, Any?> {
        val details = _productDetails.value[productId] ?: return emptyMap()
        val phase = basePlanOffer(details)?.pricingPhases?.pricingPhaseList?.lastOrNull()
        val micros = phase?.priceAmountMicros ?: details.oneTimePurchaseOfferDetails?.priceAmountMicros
        val currency = phase?.priceCurrencyCode ?: details.oneTimePurchaseOfferDetails?.priceCurrencyCode
        return mapOf("price" to micros?.let { it / 1_000_000.0 }, "currency" to currency)
    }

    /** Fresh transactions from onPurchasesUpdated: only unacknowledged ones are new sales. */
    private fun logNewPurchases(purchases: List<Purchase>) {
        for (purchase in purchases) {
            val productId = purchase.products.firstOrNull() ?: continue
            when {
                purchase.purchaseState == Purchase.PurchaseState.PENDING ->
                    logPurchaseFailed("pending", productId)
                purchase.purchaseState == Purchase.PurchaseState.PURCHASED && !purchase.isAcknowledged ->
                    com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.PURCHASE_COMPLETED, mapOf(
                        "product_id" to productId,
                        "source" to com.example.gothere.util.Analytics.paywallSource,
                        "is_trial" to false,
                        "is_restore" to false,
                        "order_id" to purchase.orderId,
                        "is_subscription" to (productId in SUBSCRIPTION_SKUS),
                        "\$set" to mapOf("is_paying" to true, "premium_product" to productId)
                    ) + priceProps(productId))
            }
        }
        pendingProductId = null
    }

    private fun logPurchaseFailed(reason: String, productId: String? = pendingProductId) {
        com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.PURCHASE_FAILED, mapOf(
            "product_id" to productId,
            "reason" to reason,
            "source" to com.example.gothere.util.Analytics.paywallSource
        ))
        pendingProductId = null
    }

    private fun acknowledgePurchase(purchase: Purchase) {
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()

        billingClient.acknowledgePurchase(params) { billingResult ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                if (BuildConfig.DEBUG) Log.d(TAG, "Purchase acknowledged: ${purchase.products}")
            }
        }
    }

    fun launchPurchaseFlow(activity: Activity, productId: String): Boolean {
        val details = _productDetails.value[productId]
        if (details == null) {
            if (BuildConfig.DEBUG) Log.e(TAG, "Product details not found for: $productId")
            return false
        }

        // Subscriptions require an offerToken; one-time purchases do not.
        val paramsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
        if (productId in SUBSCRIPTION_SKUS) {
            val offerToken = basePlanOffer(details)?.offerToken
            if (offerToken == null) {
                if (BuildConfig.DEBUG) Log.e(TAG, "No offer token for subscription: $productId")
                return false
            }
            paramsBuilder.setOfferToken(offerToken)
        }

        val flowBuilder = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(paramsBuilder.build()))
        // Binds the purchase to this Firebase account so the server can check
        // iapPurchases rows against Play (functions/lib/play.js, same hash).
        auth.currentUser?.uid?.let { flowBuilder.setObfuscatedAccountId(obfuscatedAccountId(it)) }
        val billingFlowParams = flowBuilder.build()

        pendingProductId = productId
        com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.PURCHASE_STARTED, mapOf(
            "product_id" to productId,
            "source" to com.example.gothere.util.Analytics.paywallSource
        ) + priceProps(productId))
        val billingResult = billingClient.launchBillingFlow(activity, billingFlowParams)
        if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
            logPurchaseFailed("launch_${billingResult.responseCode}")
        }
        return billingResult.responseCode == BillingClient.BillingResponseCode.OK
    }

    /**
     * Effective country gate. ORs the legacy per-country set with the derived
     * all-access signal. Existing call sites that read `purchasedCountries.contains(...)`
     * continue working because `_purchasedCountries` is auto-expanded whenever
     * [hasAllAccess] is true.
     */
    fun isCountryUnlocked(countryId: String): Boolean {
        if (hasAllAccess()) return true
        if (FirstWeekTrialService.unlocksCountry(appContext, countryId)) return true
        return _purchasedCountries.value.contains(countryId)
    }

    /**
     * True when the user has full content access through any of: an active
     * subscription, the legacy `all_countries` lifetime IAP, OR both region bundles.
     * Includes a legacy-compat fallback: if Firestore restored a pre-freemium doc
     * (no `ownedSKUs` field) but every paid country sits in `purchasedCountries`,
     * treat as all-access. Mirrors iOS `hasAllAccess`.
     */
    fun hasAllAccess(): Boolean {
        if (_isLegacyPaidInstall.value) return true
        if (isPromoActive()) return true
        if (_subscriptionStatus.value.isActive) return true
        val skus = _ownedSKUs.value
        if (PRODUCT_ALL_COUNTRIES in skus) return true
        if (PRODUCT_EUROPE_BUNDLE in skus && PRODUCT_AMERICAS_BUNDLE in skus) return true
        if (ALL_PAID_COUNTRIES.all { it in _purchasedCountries.value }) return true
        return false
    }

    /** Settled mode paid features: any all-access route, or a Settled product. */
    fun hasSettledAccess(): Boolean =
        hasAllAccess() || _ownedSKUs.value.any { it in SETTLED_SKUS }

    fun getFormattedPrice(productId: String): String? {
        val details = _productDetails.value[productId] ?: return null
        // Subscriptions: the base plan's recurring (last) phase, so an offer's
        // free-trial phase never shows up as the price.
        basePlanOffer(details)
            ?.pricingPhases?.pricingPhaseList?.lastOrNull()
            ?.formattedPrice?.let { return it }
        return details.oneTimePurchaseOfferDetails?.formattedPrice
    }

    /**
     * The plain base plan (offerId == null). Play's offer order is unspecified,
     * and the paywall doesn't disclose trial terms, so we never pick an offer.
     */
    private fun basePlanOffer(details: ProductDetails): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails ?: return null
        return offers.firstOrNull { it.offerId == null } ?: offers.firstOrNull()
    }

    private fun obfuscatedAccountId(uid: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest("gothere:$uid".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * Writes the `iapPurchases/{purchaseToken}` lookup row used by the Firebase
     * IAP function (Item 12) to map Play RTDN events back to this Firebase user.
     * Only called for SUBS purchases — Play sends RTDN for subscriptions only.
     */
    private fun writePurchaseLookup(purchase: Purchase) {
        val uid = auth.currentUser?.uid ?: return
        val productId = purchase.products.firstOrNull() ?: return
        val payload = mapOf(
            "uid" to uid,
            "productId" to productId,
            "platform" to "android",
            "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
        )
        firestore.collection("iapPurchases").document(purchase.purchaseToken)
            .set(payload, com.google.firebase.firestore.SetOptions.merge())
            .addOnFailureListener { e ->
                if (BuildConfig.DEBUG) Log.e(TAG, "iapPurchases lookup write failed", e)
            }
    }

    private fun savePurchasesToFirestore(
        countries: Set<String>,
        skus: Set<String>,
        subStatus: SubscriptionStatus
    ) {
        val uid = auth.currentUser?.uid ?: return
        val payload: Map<String, Any?> = mapOf(
            "unlockedCountries" to countries.toList(),
            "ownedSKUs" to skus.toList(),
            "subscriptionStatus" to subStatus.toFirestoreMap(),
            "hasAllAccess" to hasAllAccess()
        ).let { base ->
            // Only ever write `true`: merge:true means omitting it never clears a
            // grant made on another device.
            if (_isLegacyPaidInstall.value) base + ("legacyPaidInstall" to true) else base
        }
        firestore.collection("users").document(uid)
            .set(payload, com.google.firebase.firestore.SetOptions.merge())
            .addOnFailureListener { e ->
                if (BuildConfig.DEBUG) Log.e(TAG, "Firestore sync failed", e)
            }
    }

    /** Call after sign-in: init only attaches the entitlement listener when a user
     *  was already signed in at launch, so a fresh sign-in never saw Firestore grants. */
    fun onSignedIn() {
        loadPurchasesFromFirestore()
    }

    /** Plain-language reason for All Access, shown in Settings. Null when not all-access. */
    @androidx.annotation.StringRes
    fun accessReason(): Int? {
        if (_isLegacyPaidInstall.value) return com.example.gothere.R.string.access_reason_legacy
        if (isPromoActive()) return com.example.gothere.R.string.access_reason_gift
        if (_subscriptionStatus.value.isActive) return com.example.gothere.R.string.access_reason_sub
        val skus = _ownedSKUs.value
        if (PRODUCT_ALL_COUNTRIES in skus) return com.example.gothere.R.string.access_reason_lifetime
        if (PRODUCT_EUROPE_BUNDLE in skus && PRODUCT_AMERICAS_BUNDLE in skus) return com.example.gothere.R.string.access_reason_bundles
        if (hasAllAccess()) return com.example.gothere.R.string.access_reason_every
        return null
    }

    private fun loadPurchasesFromFirestore() {
        val uid = auth.currentUser?.uid ?: return
        if (firestoreListenerUid == uid && firestoreListener != null) return
        firestoreListener?.remove()
        firestoreListenerUid = uid
        firestoreListener = firestore.collection("users").document(uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    if (BuildConfig.DEBUG) Log.e(TAG, "Firestore listen failed", error)
                    return@addSnapshotListener
                }
                val data = snapshot?.data ?: return@addSnapshotListener

                (data["unlockedCountries"] as? List<*>)?.let { countries ->
                    val countrySet = countries.filterIsInstance<String>().toMutableSet()
                    countrySet.addAll(FREE_COUNTRIES)
                    if (_isLegacyPaidInstall.value) countrySet.addAll(ALL_PAID_COUNTRIES)
                    _purchasedCountries.value = countrySet
                }
                (data["ownedSKUs"] as? List<*>)?.let { skuList ->
                    _ownedSKUs.value = skuList.filterIsInstance<String>().toSet()
                }
                @Suppress("UNCHECKED_CAST")
                (data["subscriptionStatus"] as? Map<String, Any?>)?.let { subMap ->
                    _subscriptionStatus.value = SubscriptionStatus.fromFirestoreMap(subMap)
                }
                // Referral / promo grant window. When active, reflect it in the
                // collected country set so existing gates (which read
                // purchasedCountries) react without extra plumbing. Never written
                // back by savePurchasesToFirestore, so a reconcile can't shorten it.
                (data["promoAccessUntil"] as? Number)?.toDouble()?.let { until ->
                    _promoAccessUntil.value = until
                    if (until > System.currentTimeMillis() / 1000.0) {
                        _purchasedCountries.value = _purchasedCountries.value + ALL_PAID_COUNTRIES
                    }
                }
                if (data["legacyPaidInstall"] == true) {
                    LegacyEntitlementService.markGranted(appContext)
                    grantLegacy()
                }
                if (BuildConfig.DEBUG) Log.d(TAG, "Loaded from Firestore: $data")
            }
    }

    /**
     * Silent re-query on app resume so a promo code redeemed in the Play Store unlocks
     * without a restart. Skipped while disconnected (the pending connection queries on setup)
     * and within 5 s of the last refresh, so rapid app switches do not each sync Firestore.
     */
    fun refreshPurchases() {
        val now = System.currentTimeMillis()
        if (!_isConnected.value || now - lastResumeRefreshAt < 5_000L) return
        lastResumeRefreshAt = now
        queryPurchases()
    }

    private var lastResumeRefreshAt = 0L

    /** [userInitiated] false for the silent restore after sign-in, which must not report purchase_restored. */
    fun restorePurchases(userInitiated: Boolean = true) {
        if (userInitiated) restoreRequested = true
        if (_isConnected.value) {
            queryPurchases()
        } else {
            connectToPlayBilling()
        }
    }

    /**
     * Optimistically applies a server-granted referral month so gates unlock the
     * moment redeemReferral returns, without waiting for the Firestore snapshot to
     * propagate back. Extends, never shortens. Also expands the collected country
     * set so screens reading purchasedCountries react immediately.
     */
    fun applyPromoGrant(untilSeconds: Double) {
        val current = _promoAccessUntil.value ?: 0.0
        if (current >= untilSeconds) return
        _promoAccessUntil.value = untilSeconds
        _purchasedCountries.value = _purchasedCountries.value + ALL_PAID_COUNTRIES
    }
}
