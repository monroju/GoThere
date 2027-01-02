package com.example.gothere.settled

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Pure date engine for Settled mode. No Android types, so it runs in JVM unit tests
 * against the shared vectors (src/test/resources/settled/es_vectors.json), which the
 * iOS SettledEngine must also pass.
 *
 * Date rules (same on iOS):
 * - Dates are calendar days, no time or zone. Reminders fire 09:00 local.
 * - Month/year offsets clamp to the month end (31 Jan + 1 month = 28/29 Feb).
 * - Repeats are counted from the anchor (anchor + k * repeat), so a 31 Jan anchor
 *   never drifts to the 28th after a February.
 * - A repeating rule shows its next occurrence on or after today.
 * - Annual rules show the next 'month/day' on or after today.
 * - Rules whose anchor date is missing are skipped, never guessed.
 */
object SettledEngine {

    const val DEEP_LINK_PREFIX = "gothere://settled/rule/"

    fun deepLink(ruleId: String) = DEEP_LINK_PREFIX + ruleId

    /** Anchor dates known for this profile. */
    fun anchors(p: SettledProfile): Map<String, LocalDate> {
        val out = mutableMapOf("arrival" to p.arrival)
        p.permitIssue?.let { out["permit_issue"] = it }
        p.permitExpiry?.let { out["permit_expiry"] = it }
        p.padron?.let { out["padron"] = it }
        p.socialSecurity?.let { out["social_security"] = it }
        p.fnmtExpiry?.let { out["fnmt_expiry"] = it }
        // Licence clock runs from becoming a resident (DGT: "desde que hayas adquirido la
        // residencia normal", UK page also "fecha de entrada"). We use the earliest date we
        // know so the reminder is never late. Padrón is not a residency date.
        out["residency_start"] = listOfNotNull(p.arrival, p.permitIssue).min()
        return out
    }

    fun applies(rule: SettledRule, p: SettledProfile, anchors: Map<String, LocalDate> = anchors(p)): Boolean {
        val a = rule.appliesTo
        if (!rule.country.equals(p.country, ignoreCase = true)) return false
        if (a.permitTypes != null && p.permitType !in a.permitTypes) return false
        if (a.nationalities != null && p.nationality !in a.nationalities) return false
        if (a.licenceCountries != null && p.licenceCountry !in a.licenceCountries) return false
        if (a.ageBrackets != null && p.ageBracket !in a.ageBrackets) return false
        if (a.usTaxpayer != null && p.usTaxpayer != a.usTaxpayer) return false
        if (a.beckham != null && p.beckham != a.beckham) return false
        if (a.fnmtKinds != null && p.fnmtKind !in a.fnmtKinds) return false
        if (!anchors.keys.containsAll(a.requiresAnchors)) return false
        return true
    }

    /** The date a rule lands on for this profile, or null (Info rule or anchor unknown). */
    fun dateFor(trigger: Trigger, anchors: Map<String, LocalDate>, today: LocalDate): LocalDate? = when (trigger) {
        is Trigger.Info -> null
        is Trigger.Annual -> {
            val thisYear = clampedDate(today.year, trigger.month, trigger.day)
            if (thisYear >= today) thisYear else clampedDate(today.year + 1, trigger.month, trigger.day)
        }
        is Trigger.Anchor -> anchors[trigger.anchor]?.let { raw ->
            val base = trigger.notAfter?.let { cap -> minOf(raw, cap) } ?: raw
            fun occurrence(k: Int): LocalDate {
                var d = base.plusMonths((trigger.years * 12 + trigger.months + k * trigger.repeatMonths).toLong())
                    .plusDays(trigger.days.toLong())
                if (trigger.alignYearEnd) d = LocalDate.of(d.year, 12, 31)
                return d
            }
            var d = occurrence(0)
            if (trigger.repeatMonths > 0) {
                var k = 0
                while (d < today && k < 1000) { k++; d = occurrence(k) }
            }
            d
        }
    }

    /** Reminder offsets for letter deadlines: letters usually give short windows. */
    val LETTER_REMINDERS = listOf(14, 7, 1)

    /** Stable id for a letter deadline (same date + quote = same id). Same value as iOS. */
    fun letterId(date: LocalDate, quote: String): String = Integer.toHexString("$date|${quote.trim()}".hashCode())

    /**
     * A letter deadline from one scanned deadline, or null when it can't go on the timeline:
     * no real ISO date, a date already past, or no verbatim quote to show.
     */
    fun letterFrom(dateIso: String?, action: String, quote: String, sender: String?, today: LocalDate): LetterDeadline? {
        val date = dateIso?.trim()?.takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) }
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        if (date < today || quote.isBlank()) return null
        val title = action.trim().ifBlank { quote.trim() }.let { if (it.length > 120) it.take(119).trimEnd() + "…" else it }
        return LetterDeadline(letterId(date, quote), date, title, quote.trim(), sender?.trim()?.takeIf { it.isNotEmpty() }, today)
    }

    /** Timeline rows for letters the user added from the document scanner. */
    fun letterRows(letters: List<LetterDeadline>, today: LocalDate): List<Deadline> = letters.map { l ->
        val rule = SettledRule(
            id = "letter_${l.id}", country = "ES", category = Category.LETTER, topics = emptyList(),
            appliesTo = AppliesTo(), trigger = Trigger.Info, remindersDaysBefore = LETTER_REMINDERS, tier = Tier.FREE,
            title = l.title, explanation = l.quote, checklist = emptyList(), sourceUrl = "", secondaryUrl = null,
            lastVerified = l.addedOn, disputed = false, variesByRegion = false, partnerCta = null, action = null,
        )
        Deadline(rule, l.date, ChronoUnit.DAYS.between(today, l.date),
            LETTER_REMINDERS.sortedDescending().map { l.date.minusDays(it.toLong()) }, l.quote)
    }

    fun timeline(p: SettledProfile, rules: SettledRules, today: LocalDate, letters: List<LetterDeadline> = emptyList()): List<Deadline> {
        val anchors = anchors(p)
        return (rules.rules
            .filter { applies(it, p, anchors) }
            .mapNotNull { rule ->
                val date = dateFor(rule.trigger, anchors, today)
                if (rule.trigger !is Trigger.Info && date == null) return@mapNotNull null
                Deadline(
                    rule = rule,
                    date = date,
                    daysUntil = date?.let { ChronoUnit.DAYS.between(today, it) },
                    reminderDates = date?.let { d -> rule.remindersDaysBefore.sortedDescending().map { d.minusDays(it.toLong()) } }
                        ?: emptyList(),
                    explanation = fill(rule.explanation, rules.values),
                )
            } + letterRows(letters, today))
            .sortedWith(compareBy<Deadline> { it.date == null }.thenBy { it.date }.thenBy { it.rule.id })
    }

    /** Funds a permit asks for, for the applicant plus [familyMembers] people. */
    fun fundsNeeded(f: FundsRule, familyMembers: Int): FundsNeeded {
        val n = familyMembers.coerceAtLeast(0)
        val pct = f.applicantPct + (if (n >= 1) f.firstFamilyPct else 0) + (n - 1).coerceAtLeast(0) * f.otherFamilyPct
        return if (f.basis == "annual") {
            val annual = f.indexAnnualEur * pct / 100
            FundsNeeded(monthlyEur = annual / 12, annualEur = annual, basis = f.basis, disputed = f.disputed)
        } else {
            val monthly = f.indexMonthlyEur * pct / 100
            FundsNeeded(monthlyEur = monthly, annualEur = monthly * 12, basis = f.basis, disputed = f.disputed)
        }
    }

    /** Stable key for one checklist item: a reworded item starts unticked again. */
    fun readinessKey(ruleId: String, item: String): String = "$ruleId|${item.trim().hashCode()}"

    /** (ready, total) for a checklist against the set of ticked keys. */
    fun readiness(ruleId: String, checklist: List<String>, ticked: Set<String>): Pair<Int, Int> =
        checklist.count { readinessKey(ruleId, it) in ticked } to checklist.size

    /** "Q1" (January to March) or "Q4" (October to December); null outside check-up season. */
    fun reviewSeason(today: LocalDate): String? = when (today.monthValue) {
        in 1..3 -> "Q1"
        in 10..12 -> "Q4"
        else -> null
    }

    /** Storage key for one check-up, e.g. "2026-Q4". */
    fun reviewPeriod(today: LocalDate): String? = reviewSeason(today)?.let { "${today.year}-$it" }

    /** Questions for this profile and season, most urgent first. */
    fun reviewQuestions(rules: SettledRules, p: SettledProfile, season: String): List<ReviewQuestion> {
        val byId = rules.rules.associateBy { it.id }
        val anchors = anchors(p)
        return rules.review
            .filter { q -> season in q.seasons && q.ruleIds.any { id -> byId[id]?.let { applies(it, p, anchors) } == true } }
            .sortedWith(compareBy({ it.priority }, { it.id }))
    }

    /** First rule behind a question that applies to the profile (its source is the question's source). */
    fun reviewRule(rules: SettledRules, p: SettledProfile, q: ReviewQuestion): SettledRule? {
        val anchors = anchors(p)
        return q.ruleIds.firstNotNullOfOrNull { id -> rules.rules.firstOrNull { it.id == id && applies(it, p, anchors) } }
    }

    fun reviewResult(questions: List<ReviewQuestion>, answers: Map<String, Boolean>): ReviewResult {
        val answered = questions.filter { it.id in answers }
        return ReviewResult(
            yes = answered.count { answers[it.id] == true },
            answered = answered.size,
            total = questions.size,
            gaps = questions.filter { answers[it.id] == false },
        )
    }

    /** Rows that may go to the Localista bridge doc: Digital ID and letter rows stay on the device. */
    fun bridgeRows(timeline: List<Deadline>): List<Deadline> =
        timeline.filter { it.rule.category != Category.DIGITAL_ID && it.rule.category != Category.LETTER }

    /** Upcoming dated items, soonest first; used for the Localista bridge doc. */
    fun nextDeadlines(timeline: List<Deadline>, n: Int = 3): List<Deadline> =
        timeline.filter { it.date != null && !it.isPast }.take(n)

    fun topics(timeline: List<Deadline>): List<String> =
        timeline.flatMap { it.rule.topics }.distinct().sorted()

    /** Replaces {key} with values from the rules file (FEIE cap, fees). Unknown keys stay. */
    fun fill(text: String, values: Map<String, String>): String =
        Regex("\\{([a-z0-9_]+)\\}").replace(text) { m -> values[m.groupValues[1]] ?: m.value }

    private fun clampedDate(year: Int, month: Int, day: Int): LocalDate {
        val first = LocalDate.of(year, month, 1)
        return first.withDayOfMonth(minOf(day, first.lengthOfMonth()))
    }

    // Parsing (org.json, same as Plan B). Throws on a malformed file so tests catch it.

    /**
     * [lang] is the app language ("es" for Spanish). With "es", each rule's optional "es" block
     * (title, explanation, checklist) and "values_es" replace the English text; facts stay the same.
     */
    fun parse(json: String, lang: String = "en"): SettledRules {
        val o = JSONObject(json)
        val es = lang == "es"
        fun obj(v: JSONObject?) = v?.let { v.keys().asSequence().associateWith { k -> v.get(k).toString() } } ?: emptyMap()
        val values = obj(o.optJSONObject("values")) + (if (es) obj(o.optJSONObject("values_es")) else emptyMap())
        val t = o.getJSONObject("tracker")
        val tracker = TrackerConfig(
            taxThresholdDays = t.getInt("tax_threshold_days"),
            warnDaysInCountry = t.getInt("warn_days_in_country"),
            dnvAbsenceLimitDays = t.getInt("dnv_absence_limit_days"),
            warnAbsenceDays = t.getInt("warn_absence_days"),
            generalAbsenceLimitDays = t.getInt("general_absence_limit_days"),
            warnTotalAbsenceDays = t.getInt("warn_total_absence_days"),
        )
        val skus = o.optJSONObject("skus")?.let { s -> s.keys().asSequence().associateWith { s.getString(it) } } ?: emptyMap()
        val arr = o.getJSONArray("rules")
        val rules = (0 until arr.length()).map { parseRule(arr.getJSONObject(it), o.getString("country"), es) }
        val funds = o.optJSONObject("funds")?.let { f ->
            f.keys().asSequence().filterNot { it.startsWith("_") }.associate { k ->
                val x = f.getJSONObject(k)
                PermitType.valueOf(k) to FundsRule(
                    index = x.getString("index"),
                    indexMonthlyEur = x.getDouble("index_monthly_eur"),
                    indexAnnualEur = x.getDouble("index_annual_eur"),
                    applicantPct = x.getInt("applicant_pct"),
                    firstFamilyPct = x.getInt("first_family_pct"),
                    otherFamilyPct = x.getInt("other_family_pct"),
                    basis = x.getString("basis"),
                    sourceUrl = x.getString("source_url"),
                    lastVerified = LocalDate.parse(x.getString("last_verified")),
                    disputed = x.optBoolean("disputed"),
                )
            }
        } ?: emptyMap()
        val rv = o.optJSONArray("review")
        val review = (0 until (rv?.length() ?: 0)).map { i ->
            val q = rv!!.getJSONObject(i)
            ReviewQuestion(
                id = q.getString("id"),
                ruleIds = q.getJSONArray("rule_ids").strings(),
                seasons = q.getJSONArray("seasons").strings().toSet(),
                priority = q.getInt("priority"),
                text = (if (es) q.optJSONObject("es")?.optString("text")?.takeIf { it.isNotBlank() } else null) ?: q.getString("text"),
                task = (if (es) q.optJSONObject("es")?.optString("task")?.takeIf { it.isNotBlank() } else null) ?: q.getString("task"),
            )
        }
        return SettledRules(o.getInt("version"), o.getString("country"), values, tracker, rules, skus, funds, review)
    }

    private fun parseRule(r: JSONObject, defaultCountry: String, es: Boolean = false): SettledRule {
        val t = if (es) r.optJSONObject("es") else null
        val tr = r.getJSONObject("trigger")
        val trigger = when (val type = tr.getString("type")) {
            "anchor" -> Trigger.Anchor(
                anchor = tr.getString("anchor"),
                years = tr.optInt("years"), months = tr.optInt("months"), days = tr.optInt("days"),
                repeatMonths = tr.optInt("repeat_months"), alignYearEnd = tr.optBoolean("align_year_end"),
                notAfter = tr.optString("not_after").ifBlank { null }?.let(LocalDate::parse),
            )
            "annual" -> Trigger.Annual(tr.getInt("month"), tr.getInt("day"))
            "info" -> Trigger.Info
            else -> error("rule ${r.optString("id")}: unknown trigger $type")
        }
        val a = r.optJSONObject("applies_to") ?: JSONObject()
        val appliesTo = AppliesTo(
            permitTypes = a.optJSONArray("permit_types")?.strings()?.map { PermitType.valueOf(it) }?.toSet(),
            nationalities = a.optJSONArray("nationalities")?.strings()?.map { Nationality.valueOf(it) }?.toSet(),
            licenceCountries = a.optJSONArray("licence_countries")?.strings()?.map { LicenceCountry.valueOf(it) }?.toSet(),
            ageBrackets = a.optJSONArray("age_brackets")?.strings()?.map { AgeBracket.valueOf(it) }?.toSet(),
            usTaxpayer = if (a.has("us_taxpayer")) a.getBoolean("us_taxpayer") else null,
            beckham = if (a.has("beckham")) a.getBoolean("beckham") else null,
            requiresAnchors = a.optJSONArray("requires_anchors")?.strings()?.toSet() ?: emptySet(),
            fnmtKinds = a.optJSONArray("fnmt_kinds")?.strings()?.map { FnmtKind.valueOf(it) }?.toSet(),
        )
        fun ctaOf(key: String) = r.optJSONObject(key)?.let {
            PartnerCta(it.getJSONArray("partner_ids").strings(), it.getInt("show_from_days_before"))
        }
        val cta = ctaOf("partner_cta")
        return SettledRule(
            id = r.getString("id"),
            country = r.optString("country", defaultCountry),
            category = Category.valueOf(r.getString("category")),
            topics = r.optJSONArray("topics")?.strings() ?: emptyList(),
            appliesTo = appliesTo,
            trigger = trigger,
            remindersDaysBefore = r.optJSONArray("reminders_days_before")?.let { arr -> (0 until arr.length()).map { arr.getInt(it) } } ?: emptyList(),
            tier = Tier.valueOf(r.getString("tier")),
            title = t?.optString("title")?.ifBlank { null } ?: r.getString("title"),
            explanation = t?.optString("explanation")?.ifBlank { null } ?: r.getString("explanation"),
            checklist = (t?.optJSONArray("checklist") ?: r.optJSONArray("checklist"))?.strings() ?: emptyList(),
            sourceUrl = r.getString("source_url"),
            secondaryUrl = r.optString("secondary_url").ifBlank { null },
            lastVerified = LocalDate.parse(r.getString("last_verified")),
            disputed = r.optBoolean("disputed"),
            variesByRegion = r.optBoolean("varies_by_region"),
            partnerCta = cta,
            insuranceCta = ctaOf("insurance_cta"),
            action = r.optString("action").ifBlank { null },
        )
    }

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
}
