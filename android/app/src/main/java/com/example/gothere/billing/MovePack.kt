package com.example.gothere.billing

import android.content.Context
import com.example.gothere.data.Phases
import com.example.gothere.model.Task

/**
 * Free vs paid line for countries anyone can open but whose full plan is sold (Spain).
 * Phase 1, the visa comparison and the wizard stay free. Later steps that WE wrote (seed or
 * wizard) need the pack. Steps people add themselves, and steps already done, never lock.
 */
object MovePack {
    /** Open to everyone, full plan sold to installs that started after Spain stopped being free. */
    val PAID_PLAN_COUNTRIES = setOf("spain")

    /**
     * 2027-01-15 00:00 UTC. Accounts created before this keep Spain free, so a reinstall or a
     * new phone never takes it away.
     * ⚠️ Must not be EARLIER than the day this version reaches everyone. Review it at release.
     */
    const val ACCOUNT_CUTOFF_MS = 1_798_156_800_000L // TEST BUILD ONLY (2026-12-25), never merge or promote

    private const val PREFS = "move_pack"
    private const val KEY_EXISTING_INSTALL = "existing_install"
    private const val KEY_OFFER_SHOWN = "pathway_offer_shown"

    fun isLocked(task: Task, hasFullPlan: Boolean): Boolean =
        !hasFullPlan && !task.completed && task.source != null &&
            Phases.categoryToPhaseId(task.category) != Phases.PHASE_1_PLAN

    fun isGrandfathered(existingInstall: Boolean, accountCreatedAtMs: Long?): Boolean =
        existingInstall || (accountCreatedAtMs != null && accountCreatedAtMs in 1 until ACCOUNT_CUTOFF_MS)

    /** An install is "existing" when an earlier version ran here, or was updated before first open. */
    fun wasInstalledBefore(trialMarkerMs: Long, firstInstallMs: Long, lastUpdateMs: Long): Boolean =
        trialMarkerMs > 0L || (firstInstallMs > 0L && lastUpdateMs > firstInstallMs)

    /**
     * Decides once, on this version's first run, whether the install predates the paid Spain plan.
     * Call before [FirstWeekTrialService.bootstrap], which writes the marker read here.
     */
    fun bootstrap(context: Context) {
        val prefs = prefs(context)
        if (prefs.contains(KEY_EXISTING_INSTALL)) return
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        prefs.edit().putBoolean(
            KEY_EXISTING_INSTALL,
            wasInstalledBefore(
                FirstWeekTrialService.installedAt(context), info?.firstInstallTime ?: 0L, info?.lastUpdateTime ?: 0L
            )
        ).apply()
    }

    /** Before [bootstrap] has run nothing is known, so nothing is taken away. */
    fun isExistingInstall(context: Context): Boolean = prefs(context).getBoolean(KEY_EXISTING_INSTALL, true)

    /** The offer opens by itself only once per install, after a visa pathway is saved. */
    fun wasOfferShown(context: Context): Boolean = prefs(context).getBoolean(KEY_OFFER_SHOWN, false)
    fun markOfferShown(context: Context) = prefs(context).edit().putBoolean(KEY_OFFER_SHOWN, true).apply()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
