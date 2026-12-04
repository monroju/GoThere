package com.example.gothere.settled

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A trip out of Spain. returned == null means still away. */
data class Trip(val id: String, val left: LocalDate, val returned: LocalDate?)

enum class TrackerWarning {
    /** Days in Spain this year reached the warn level, near the tax residency threshold. */
    NEAR_TAX_THRESHOLD,
    /** One absence is close to the DNV consecutive absence guidance. */
    LONG_ABSENCE_DNV,
    /** Total days abroad this year are close to the 6 month general limit. */
    TOTAL_ABSENCE_HIGH,
}

data class TrackerSummary(
    val year: Int,
    val daysInCountry: Int,
    val daysAbroad: Int,
    val longestAbsence: Int,
    val currentAbsence: Int?,
    val warnings: Set<TrackerWarning>,
)

/**
 * Pure days-in-Spain math, same as iOS.
 *
 * Counting convention (shown in the UI): the day you leave and the day you come back
 * both count as days in Spain; only the full days in between count as abroad. An open
 * trip counts as abroad from the day after leaving up to and including today.
 * Days before the arrival date are not counted at all.
 */
object DaysTracker {

    /** Days abroad per trip within [from, to] inclusive. */
    private fun abroadDays(trip: Trip, from: LocalDate, to: LocalDate, today: LocalDate): Int {
        val firstAway = trip.left.plusDays(1)
        val lastAway = trip.returned?.minusDays(1) ?: today
        val start = maxOf(firstAway, from)
        val end = minOf(lastAway, to)
        return if (end < start) 0 else (ChronoUnit.DAYS.between(start, end) + 1).toInt()
    }

    private fun tripLength(trip: Trip, today: LocalDate): Int {
        val lastAway = trip.returned?.minusDays(1) ?: today
        val firstAway = trip.left.plusDays(1)
        return if (lastAway < firstAway) 0 else (ChronoUnit.DAYS.between(firstAway, lastAway) + 1).toInt()
    }

    fun summary(
        trips: List<Trip>,
        arrival: LocalDate,
        year: Int,
        today: LocalDate,
        config: TrackerConfig,
        permitType: PermitType,
    ): TrackerSummary {
        val yearStart = maxOf(LocalDate.of(year, 1, 1), arrival)
        val yearEnd = minOf(LocalDate.of(year, 12, 31), today)
        val span = if (yearEnd < yearStart) 0 else (ChronoUnit.DAYS.between(yearStart, yearEnd) + 1).toInt()
        val abroad = trips.sumOf { abroadDays(it, yearStart, yearEnd, today) }.coerceAtMost(span)
        val inCountry = span - abroad
        val tripsThisYear = trips.filter { abroadDays(it, yearStart, yearEnd, today) > 0 }
        val longest = tripsThisYear.maxOfOrNull { tripLength(it, today) } ?: 0
        val open = trips.firstOrNull { it.returned == null && it.left <= today }?.let { tripLength(it, today) }

        val warnings = mutableSetOf<TrackerWarning>()
        if (inCountry >= config.warnDaysInCountry) warnings += TrackerWarning.NEAR_TAX_THRESHOLD
        if (permitType == PermitType.DNV && trips.any { tripLength(it, today) >= config.warnAbsenceDays }) {
            warnings += TrackerWarning.LONG_ABSENCE_DNV
        }
        if (abroad >= config.warnTotalAbsenceDays) warnings += TrackerWarning.TOTAL_ABSENCE_HIGH
        return TrackerSummary(year, inCountry, abroad, longest, open, warnings)
    }

    /** Overlapping or inverted trips are rejected by the form. */
    fun validate(new: Trip, existing: List<Trip>): String? {
        if (new.returned != null && new.returned < new.left) return "return_before_leave"
        val newEnd = new.returned ?: LocalDate.MAX
        for (t in existing) {
            if (t.id == new.id) continue
            val end = t.returned ?: LocalDate.MAX
            if (new.left < end && t.left < newEnd) return "overlap"
        }
        return null
    }
}
