package com.example.gothere.settled

import java.time.LocalDate

/**
 * Settled mode (post move) data types. Rule facts never live here: they come from
 * assets/settled/es_rules.json (mirrored to iOS). Keep field names in step with
 * the iOS SettledModels.swift and the shared vectors in src/test/resources/settled.
 */

enum class PermitType { NLV, DNV, STUDENT, OTHER }
enum class Nationality { US, UK, OTHER }
enum class LicenceCountry { US, UK, EU, OTHER, NONE }
enum class AgeBracket { UNDER_65, AGE_65_PLUS }
/** FNMT certificate key type. FNMT limits RSA certificates to the date in the rule (not_after). */
enum class FnmtKind { RSA, ECC, UNKNOWN }

data class SettledProfile(
    val country: String = "ES",
    val permitType: PermitType,
    val permitIssue: LocalDate? = null,
    val permitExpiry: LocalDate? = null,
    val arrival: LocalDate,
    val padron: LocalDate? = null,
    val socialSecurity: LocalDate? = null,
    val nationality: Nationality,
    val licenceCountry: LicenceCountry = LicenceCountry.NONE,
    val ageBracket: AgeBracket = AgeBracket.UNDER_65,
    val usTaxpayer: Boolean = false,
    val beckham: Boolean = false,
    /** FNMT digital certificate. Kept on the device only, never in the Firestore bridge doc. */
    val fnmtExpiry: LocalDate? = null,
    val fnmtKind: FnmtKind = FnmtKind.UNKNOWN,
    /** Family members who move with the applicant (funds check). Device only. */
    val familyMembers: Int = 0,
)

/**
 * Money a residence permit asks for, from the rules file `funds` block. Amount =
 * index x (applicant% + first family member% + other family members% each) / 100.
 * [basis] says whether the law states it per month ("monthly") or per year ("annual").
 */
data class FundsRule(
    val index: String,
    val indexMonthlyEur: Double,
    val indexAnnualEur: Double,
    val applicantPct: Int,
    val firstFamilyPct: Int,
    val otherFamilyPct: Int,
    val basis: String,
    val sourceUrl: String,
    val lastVerified: LocalDate,
    val disputed: Boolean,
)

/** Amount for a household. Monthly and annual are both filled; [basis] is the one the source states. */
data class FundsNeeded(val monthlyEur: Double, val annualEur: Double, val basis: String, val disputed: Boolean)

enum class Tier { FREE, PAID }
enum class Category { RESIDENCY, PADRON, DRIVING, HEALTHCARE, CITIZENSHIP, TAX_ES, TAX_US, DIGITAL_ID, LETTER }

/** When a rule fires. */
sealed class Trigger {
    /** anchor date + offset; optional repeat every N months from the anchor; optional snap to 31 Dec. */
    data class Anchor(
        val anchor: String,
        val years: Int = 0,
        val months: Int = 0,
        val days: Int = 0,
        val repeatMonths: Int = 0,
        val alignYearEnd: Boolean = false,
        /** Cap on the anchor date itself, e.g. FNMT limits RSA certificates to 2028-12-31. */
        val notAfter: LocalDate? = null,
    ) : Trigger()

    /** Same calendar day every year, e.g. 31 March. */
    data class Annual(val month: Int, val day: Int) : Trigger()

    /** No date: shown in the tax calendar / timeline as guidance only. */
    data object Info : Trigger()
}

data class AppliesTo(
    val permitTypes: Set<PermitType>? = null,
    val nationalities: Set<Nationality>? = null,
    val licenceCountries: Set<LicenceCountry>? = null,
    val ageBrackets: Set<AgeBracket>? = null,
    val usTaxpayer: Boolean? = null,
    val beckham: Boolean? = null,
    /** Every named anchor must be known, e.g. ["social_security"]. */
    val requiresAnchors: Set<String> = emptySet(),
    val fnmtKinds: Set<FnmtKind>? = null,
)

data class PartnerCta(val partnerIds: List<String>, val showFromDaysBefore: Int)

data class SettledRule(
    val id: String,
    val country: String,
    val category: Category,
    val topics: List<String>,
    val appliesTo: AppliesTo,
    val trigger: Trigger,
    val remindersDaysBefore: List<Int>,
    val tier: Tier,
    val title: String,
    val explanation: String,
    val checklist: List<String>,
    val sourceUrl: String,
    val secondaryUrl: String?,
    val lastVerified: LocalDate,
    val disputed: Boolean,
    val variesByRegion: Boolean,
    val partnerCta: PartnerCta?,
    /** Health insurance partners, shown next to residency renewals. */
    val insuranceCta: PartnerCta? = null,
    /** Optional in-app link, e.g. "passdgt" or "days_tracker". */
    val action: String?,
)

data class TrackerConfig(
    val taxThresholdDays: Int,
    val warnDaysInCountry: Int,
    val dnvAbsenceLimitDays: Int,
    val warnAbsenceDays: Int,
    val generalAbsenceLimitDays: Int,
    val warnTotalAbsenceDays: Int,
)

data class SettledRules(
    val version: Int,
    val country: String,
    val values: Map<String, String>,
    val tracker: TrackerConfig,
    val rules: List<SettledRule>,
    val skus: Map<String, String>,
    val funds: Map<PermitType, FundsRule> = emptyMap(),
    val review: List<ReviewQuestion> = emptyList(),
)

/** One computed timeline row. date is null for Info rules. */
data class Deadline(
    val rule: SettledRule,
    val date: LocalDate?,
    val daysUntil: Long?,
    val reminderDates: List<LocalDate>,
    val explanation: String,
) {
    val isPast: Boolean get() = daysUntil != null && daysUntil < 0
    val deepLink: String get() = SettledEngine.deepLink(rule.id)
}

/**
 * One quarterly check-up question. Shown when any of [ruleIds] applies to the profile and the
 * season ("Q1" or "Q4") is in [seasons]. Lower [priority] is more urgent.
 */
data class ReviewQuestion(
    val id: String, val ruleIds: List<String>, val seasons: Set<String>, val priority: Int,
    val text: String,
    /** Short action shown for a "no" answer and used as the task title. */
    val task: String,
)

/** [yes] of [total] answered yes; [gaps] are the "no" answers, most urgent first. */
data class ReviewResult(val yes: Int, val answered: Int, val total: Int, val gaps: List<ReviewQuestion>) {
    val complete get() = total > 0 && answered == total
    val scorePct get() = if (total == 0) 0 else yes * 100 / total
}

/**
 * A deadline the user added from a scanned letter. Device only: never synced, never in the
 * Localista doc. [quote] is the verbatim sentence from the letter that states the deadline.
 */
data class LetterDeadline(
    val id: String,
    val date: LocalDate,
    val title: String,
    val quote: String,
    val sender: String?,
    val addedOn: LocalDate,
)
