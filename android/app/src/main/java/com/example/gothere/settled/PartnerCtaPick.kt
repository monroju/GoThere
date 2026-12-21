package com.example.gothere.settled

/**
 * Picks the partner to show for a CTA: null when the deadline is outside the CTA window
 * or no listed partner is live in the app feed ([urlFor] returns null for those).
 * Pure, so it runs in JVM unit tests.
 */
object PartnerCtaPick {
    fun pick(cta: PartnerCta?, daysUntil: Long?, urlFor: (String) -> String?): Pair<String, String>? {
        if (cta == null) return null
        val inWindow = daysUntil == null || cta.showFromDaysBefore == 0 || daysUntil <= cta.showFromDaysBefore
        if (!inWindow) return null
        return cta.partnerIds.firstNotNullOfOrNull { id -> urlFor(id)?.let { id to it } }
    }
}
