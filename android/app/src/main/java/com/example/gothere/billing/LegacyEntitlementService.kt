package com.example.gothere.billing

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.gothere.BuildConfig

/**
 * Grandfathers people who BOUGHT GoThere while it was a paid Play app, ahead of the
 * paid -> free flip. Android port of iOS `LegacyEntitlementService`.
 *
 * Play has no AppTransaction equivalent, and once the listing is free every install
 * looks "licensed", so the only discriminating signal is when the app first landed on
 * the device: `firstInstallTime` survives updates and is not user-editable without
 * root. An install from the Play Store before [FREEMIUM_CUTOFF_MS] was a paid install.
 * Promo-code redeemers and license testers also qualify, which is fine.
 *
 * The phone only proves that SOMEONE bought the app. The first account signed in claims that
 * proof ([LegacyClaim]), so other accounts on the same phone do not get it.
 *
 * ⚠️ Keep these prefs in Android backup. firestore.rules reject the client write of
 * `users/{uid}.legacyPaidInstall`, so the backup is what carries a buyer to a new phone.
 * To move a claim by hand, set that field on the right account from the server.
 *
 * ⚠️ FREEMIUM_CUTOFF_MS must be AFTER the moment the Play price is set to Free.
 * If the flip slips past it, ship a new build with a later cutoff BEFORE flipping,
 * otherwise buyers who installed between the cutoff and the flip lose access.
 * See ANDROID_FREEMIUM_PLAN.md (go/no-go gate).
 */
internal object LegacyClaim {
    /** Who holds the paid install after [uid] opens the app. Pure, so it is unit tested. */
    fun claimant(hasPaidInstall: Boolean, claimedBy: String?, uid: String?): String? =
        claimedBy ?: uid.takeIf { hasPaidInstall }
}

object LegacyEntitlementService {
    /** 2026-10-16 00:00:00 UTC. Planned flip is on or before 2026-10-15. */
    const val FREEMIUM_CUTOFF_MS = 1_792_108_800_000L

    private const val PREFS = "legacy_entitlement"
    private const val KEY_GRANTED = "legacy_paid_install"
    private const val KEY_CLAIMED_BY = "legacy_claimed_by_uid"
    private const val PLAY_STORE = "com.android.vending"

    /** Debug-only switch so the grandfathered path can be exercised on a sideloaded build. */
    var debugForceLegacy: Boolean = false

    /** True when [uid] holds this phone's paid install. Claims it if nobody has yet. */
    fun isGrantedTo(context: Context, uid: String?): Boolean {
        if (BuildConfig.DEBUG && debugForceLegacy) return true
        val prefs = prefs(context)
        val claimedBy = prefs.getString(KEY_CLAIMED_BY, null)
        val newClaim = LegacyClaim.claimant(hasPaidInstall(context), claimedBy, uid)
        if (newClaim != claimedBy) {
            prefs.edit().putBoolean(KEY_GRANTED, true).putString(KEY_CLAIMED_BY, newClaim).apply()
        }
        return uid != null && newClaim == uid
    }

    /** After [uid] is deleted, the buyer's next account on this phone can claim again. */
    fun releaseClaim(context: Context, uid: String) {
        val prefs = prefs(context)
        if (prefs.getString(KEY_CLAIMED_BY, null) == uid) prefs.edit().remove(KEY_CLAIMED_BY).apply()
    }

    /** KEY_GRANTED is what versions up to 1.15.6 saved. It survives reinstalls through backup. */
    private fun hasPaidInstall(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GRANTED, false) ||
            (installedBeforeCutoff(context) && installedFromPlay(context))

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun installedBeforeCutoff(context: Context): Boolean = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime in 1 until FREEMIUM_CUTOFF_MS
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun installedFromPlay(context: Context): Boolean {
        val pm = context.packageManager
        val installer = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(context.packageName)
            }
        } catch (e: Exception) {
            null
        }
        return installer == PLAY_STORE
    }
}
