package com.example.gothere.util

import android.content.Context
import android.content.pm.ApplicationInfo
import com.example.gothere.BuildConfig
import com.posthog.PostHog
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.IsoFields

/**
 * Named analytics events, same names as iOS `Analytics.swift` and the canonical list in
 * `Projects/growth-plan/02-metrics.md`, so one PostHog dashboard covers both platforms.
 */
object Analytics {
    // Onboarding and identity
    const val ONBOARDING_STARTED = "onboarding_started"
    const val ONBOARDING_COMPLETED = "onboarding_completed"
    const val SIGNUP_COMPLETED = "signup_completed"
    const val LOGIN_COMPLETED = "login_completed"
    const val INSTALL_ATTRIBUTED = "install_attributed"

    // Activation candidates. The first one fired also fires ACTIVATED.
    const val WIZARD_STARTED = "wizard_started"
    const val WIZARD_COMPLETED = "wizard_completed"
    const val DECISION_TREE_COMPLETED = "decision_tree_completed"
    const val ANCESTRY_RESULT_VIEWED = "ancestry_result_viewed"
    const val VISA_COMPARE_VIEWED = "visa_compare_viewed"
    const val ACTIVATED = "activated"

    // Funnel. `destination` and `visa_pathway` also ride on every event as super properties.
    const val DESTINATION_SELECTED = "destination_selected"         // destination, previous, placement
    const val AFFILIATE_CLICKED = "affiliate_clicked"               // partner_id, placement, destination
    const val GUIDE_OPENED = "guide_opened"                         // cc, guide (same names as iOS)

    // Monetization
    const val PAYWALL_VIEWED = "paywall_viewed"
    const val PAYWALL_DISMISSED = "paywall_dismissed"
    const val PURCHASE_STARTED = "purchase_started"
    const val PURCHASE_COMPLETED = "purchase_completed"
    const val PURCHASE_FAILED = "purchase_failed"
    const val PURCHASE_RESTORED = "purchase_restored"
    const val LEGACY_INSTALL_CONFIRMED = "legacy_install_confirmed"
    const val FREE_LIMIT_REACHED = "free_limit_reached"

    // Retention
    const val REVIEW_PROMPT_REQUESTED = "review_prompt_requested"
    const val REFERRAL_REDEEMED = "referral_redeemed"
    const val DOCUMENT_SCAN_COMPLETED = "document_scan_completed"
    const val CONCIERGE_WAITLIST_JOINED = "concierge_waitlist_joined"
    const val NOTIFICATION_OPENED = "notification_opened" // type, source (local/push), id, topic, platform (same as iOS)

    // Cross-promo to our other apps
    const val CROSS_PROMO_TAPPED = "cross_promo_tapped"
    const val PARTNER_LINK_TAPPED = "partner_link_tapped" // partner, country_id, is_partner (same as iOS)

    // Plan B (growth/PLAN_B_SPEC.md section 6). Country code, kind and state only.
    const val PLANB_INTENT_SELECTED = "planb_intent_selected"
    const val PLANB_PATH_TRACKED = "planb_path_tracked"
    const val PLANB_DOC_STATE = "planb_doc_state"
    const val PLANB_SCORE_VIEWED = "planb_score_viewed"
    const val PLANB_PAYWALL_SHOWN = "planb_paywall_shown"

    // Settled mode (post move). Same names as iOS. Never log dates or profile values.
    const val SETTLED_MODE_ENTERED = "settled_mode_entered"         // permit_type, source
    const val DEADLINE_REMINDER_OPENED = "deadline_reminder_opened" // rule_id, days_before
    const val RENEWAL_PACK_OPENED = "renewal_pack_opened"           // permit_type, locked
    const val RENEWAL_ITEM_READY = "renewal_item_ready"             // permit_type, ready, total
    const val REVIEW_COMPLETED = "review_completed"                 // season, score, gaps, locked
    const val LETTER_DEADLINE_ADDED = "letter_deadline_added"       // category, days_until
    const val LETTER_DEADLINE_REMOVED = "letter_deadline_removed"
    const val PARTNER_CTA_CLICKED = "partner_cta_clicked"           // partner, rule_id, placement, is_partner, kind
    const val PARTNER_CTA_SHOWN = "partner_cta_shown"               // partner, rule_id, placement, kind
    const val DAYS_TRACKER_TRIP_ADDED = "days_tracker_trip_added"   // open_trip
    const val LOCALISTA_CARD_CLICKED = "localista_card_clicked"     // placement

    private const val PREFS = "analytics_prefs"
    private const val KEY_FIRST_OPEN = "first_open_at"
    private const val KEY_ACTIVATED = "activated_v1"
    const val KEY_ACQ_SOURCE = "acq_source_v1"

    private const val KEY_DESTINATION = "destination"
    private const val KEY_PATHWAY = "visa_pathway"

    /** Paywall and purchase events: `source` is also sent as `paywall_placement` (same as iOS). */
    private val placementEvents = setOf(
        PAYWALL_VIEWED, PAYWALL_DISMISSED, PURCHASE_STARTED, PURCHASE_COMPLETED, PURCHASE_FAILED
    )

    /** Pure, unit tested: drops nulls and adds `paywall_placement`. */
    fun enrich(event: String, properties: Map<String, Any?>): Map<String, Any> {
        val out = mutableMapOf<String, Any>()
        properties.forEach { (k, v) -> if (v != null) out[k] = v }
        if (event in placementEvents) out["source"]?.let { out.putIfAbsent("paywall_placement", it) }
        return out
    }

    data class LoggedEvent(val atMillis: Long, val name: String, val properties: Map<String, Any>)
    private const val MAX_RECENT = 200
    private val recent = ArrayDeque<LoggedEvent>()

    /** Newest first. Filled only in internal builds, for the debug screen. */
    fun recentEvents(): List<LoggedEvent> = synchronized(recent) { recent.toList().asReversed() }

    val isInternal: Boolean by lazy { ::appContext.isInitialized && isInternalBuild() }

    private val activationEvents = setOf(
        WIZARD_COMPLETED, DECISION_TREE_COMPLETED, ANCESTRY_RESULT_VIEWED, VISA_COMPARE_VIEWED
    )

    private lateinit var appContext: Context

    /** Which screen opened the paywall now on screen; purchase events carry it. */
    @Volatile var paywallSource: String = "unknown"
    @Volatile private var lastPurchaseAt: Long = 0L

    /** Call once at launch, right after PostHogAndroid.setup. */
    fun init(context: Context) {
        appContext = context.applicationContext
        val prefs = prefs()
        if (!prefs.contains(KEY_FIRST_OPEN)) {
            prefs.edit().putLong(KEY_FIRST_OPEN, System.currentTimeMillis()).apply()
        }
        registerSuperProperties()
    }

    fun log(event: String, properties: Map<String, Any?> = emptyMap()) {
        val props = enrich(event, properties)
        runCatching { PostHog.capture(event, properties = props) }
        if (isInternal) {
            android.util.Log.d("GTAnalytics", "$event $props")
            synchronized(recent) {
                recent.addLast(LoggedEvent(System.currentTimeMillis(), event, props))
                if (recent.size > MAX_RECENT) recent.removeFirst()
            }
        }
        if (event == PURCHASE_COMPLETED) lastPurchaseAt = System.currentTimeMillis()
        if (event in activationEvents) markActivated(event)
    }

    /** Country now in use. Sent with every later event. */
    fun setDestination(id: String) = setSuper(KEY_DESTINATION, id)

    /** Visa track chosen in the wizard. Sent with every later event. */
    fun setVisaPathway(trackId: String) = setSuper(KEY_PATHWAY, trackId)

    fun destinationSelected(id: String, previous: String, placement: String) {
        setDestination(id)
        log(DESTINATION_SELECTED, mapOf("destination" to id, "previous" to previous, "placement" to placement))
    }

    /** Only for links that carry our tracking code. */
    fun affiliateClicked(partnerId: String, placement: String, destination: String) =
        log(AFFILIATE_CLICKED, mapOf("partner_id" to partnerId, "placement" to placement, "destination" to destination))

    /** A country guide opened (Resources tools, visa comparison). */
    fun guideOpened(guide: String, cc: String) = log(GUIDE_OPENED, mapOf("cc" to cc, "guide" to guide))

    private fun setSuper(key: String, value: String) {
        if (!::appContext.isInitialized) return
        prefs().edit().putString(key, value).apply()
        runCatching { PostHog.register(key, value) }
    }

    /** True when a purchase completed at or after [sinceMillis] (closing the paywall then is not a dismissal). */
    fun purchasedSince(sinceMillis: Long): Boolean = lastPurchaseAt >= sinceMillis

    private fun markActivated(via: String) {
        if (!::appContext.isInitialized) return
        val prefs = prefs()
        if (prefs.getBoolean(KEY_ACTIVATED, false)) return
        prefs.edit().putBoolean(KEY_ACTIVATED, true).apply()
        runCatching {
            PostHog.capture(
                ACTIVATED,
                properties = mapOf("via" to via),
                userPropertiesSetOnce = mapOf("activated_at" to Instant.now().toString())
            )
        }
    }

    fun setAcquisitionSource(source: String) {
        runCatching { PostHog.register("acq_source", source) }
    }

    /** Ties events to the Firebase uid so server-side (RTDN) and app events join. */
    fun identify(uid: String) {
        runCatching {
            if (PostHog.distinctId() == uid) return
            PostHog.identify(uid, userPropertiesSetOnce = mapOf("acq_source" to storedSource()))
        }
    }

    fun reset() {
        runCatching { PostHog.reset() }
        registerSuperProperties()
    }

    fun storedSource(): String =
        if (::appContext.isInitialized) prefs().getString(KEY_ACQ_SOURCE, null) ?: "pending" else "pending"

    private fun registerSuperProperties() {
        if (!::appContext.isInitialized) return
        val firstOpen = Instant.ofEpochMilli(prefs().getLong(KEY_FIRST_OPEN, System.currentTimeMillis()))
            .atZone(ZoneOffset.UTC)
        val installWeek = "%04d-W%02d".format(
            firstOpen.get(IsoFields.WEEK_BASED_YEAR), firstOpen.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        )
        runCatching {
            PostHog.register("app", "gothere")
            PostHog.register("platform", "android")
            PostHog.register("app_version", BuildConfig.VERSION_NAME)
            PostHog.register("install_week", installWeek)
            PostHog.register("acq_source", storedSource())
            PostHog.register("is_internal", isInternalBuild())
            listOf(KEY_DESTINATION, KEY_PATHWAY).forEach { k -> prefs().getString(k, null)?.let { PostHog.register(k, it) } }
        }
    }

    /** Debug builds and installs not from Play (sideload, emulator) are internal traffic. */
    private fun isInternalBuild(): Boolean {
        if (BuildConfig.DEBUG) return true
        if (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return true
        val installer = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                appContext.packageManager.getInstallSourceInfo(appContext.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getInstallerPackageName(appContext.packageName)
            }
        }.getOrNull()
        return installer != "com.android.vending"
    }

    fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
