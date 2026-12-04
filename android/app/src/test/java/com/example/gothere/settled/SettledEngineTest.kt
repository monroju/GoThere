package com.example.gothere.settled

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class SettledEngineTest {

    private fun rulesFile(): File =
        listOf("src/main/assets/settled/es_rules.json", "app/src/main/assets/settled/es_rules.json")
            .map(::File).first { it.exists() }

    private val rules by lazy { SettledEngine.parse(rulesFile().readText()) }

    private fun vectors(): JSONObject =
        JSONObject(javaClass.classLoader!!.getResource("settled/es_vectors.json")!!.readText())

    private fun JSONObject.date(key: String): LocalDate? =
        if (has(key) && !isNull(key)) LocalDate.parse(getString(key)) else null

    private fun profile(o: JSONObject) = SettledProfile(
        permitType = PermitType.valueOf(o.getString("permit_type")),
        permitIssue = o.date("permit_issue"),
        permitExpiry = o.date("permit_expiry"),
        arrival = o.date("arrival")!!,
        padron = o.date("padron"),
        socialSecurity = o.date("social_security"),
        nationality = Nationality.valueOf(o.getString("nationality")),
        licenceCountry = LicenceCountry.valueOf(o.getString("licence_country")),
        ageBracket = AgeBracket.valueOf(o.getString("age_bracket")),
        usTaxpayer = o.getBoolean("us_taxpayer"),
        beckham = o.getBoolean("beckham"),
    )

    @Test
    fun timelineMatchesSharedVectors() {
        val cases = vectors().getJSONArray("timeline")
        assertTrue(cases.length() >= 3)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val today = LocalDate.parse(c.getString("today"))
            val tl = SettledEngine.timeline(profile(c.getJSONObject("profile")), rules, today)
            val byId = tl.associateBy { it.rule.id }

            val expect = c.getJSONObject("expect")
            for (id in expect.keys()) {
                val d = byId[id]
                assertTrue("$name: missing $id", d != null)
                assertEquals("$name: $id", LocalDate.parse(expect.getString(id)), d!!.date)
            }
            c.optJSONObject("expect_reminders")?.let { r ->
                for (id in r.keys()) {
                    val want = r.getJSONArray(id).let { a -> (0 until a.length()).map { LocalDate.parse(a.getString(it)) } }
                    assertEquals("$name: reminders $id", want, byId[id]!!.reminderDates)
                }
            }
            c.optJSONObject("expect_days_until")?.let { r ->
                for (id in r.keys()) {
                    assertEquals("$name: daysUntil $id", r.getLong(id), byId[id]!!.daysUntil)
                    assertFalse("$name: $id not past", byId[id]!!.isPast)
                }
            }
            c.optJSONArray("expect_info")?.let { a ->
                for (j in 0 until a.length()) {
                    val d = byId[a.getString(j)]
                    assertTrue("$name: info ${a.getString(j)}", d != null && d.date == null)
                }
            }
            val absent = c.getJSONArray("absent")
            for (j in 0 until absent.length()) assertNull("$name: ${absent.getString(j)} should not apply", byId[absent.getString(j)])
            c.optJSONArray("next3")?.let { a ->
                assertEquals("$name: next3", (0 until a.length()).map { a.getString(it) },
                    SettledEngine.nextDeadlines(tl).map { it.rule.id })
            }
        }
    }

    @Test
    fun trackerMatchesSharedVectors() {
        val cases = vectors().getJSONArray("tracker")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val trips = c.getJSONArray("trips").let { a ->
                (0 until a.length()).map { j ->
                    val t = a.getJSONArray(j)
                    Trip("t$j", LocalDate.parse(t.getString(0)), if (t.isNull(1)) null else LocalDate.parse(t.getString(1)))
                }
            }
            val s = DaysTracker.summary(trips, LocalDate.parse(c.getString("arrival")), c.getInt("year"),
                LocalDate.parse(c.getString("today")), rules.tracker, PermitType.valueOf(c.getString("permit_type")))
            val e = c.getJSONObject("expect")
            assertEquals("$name days in", e.getInt("days_in_country"), s.daysInCountry)
            assertEquals("$name abroad", e.getInt("days_abroad"), s.daysAbroad)
            assertEquals("$name longest", e.getInt("longest_absence"), s.longestAbsence)
            assertEquals("$name current", if (e.isNull("current_absence")) null else e.getInt("current_absence"), s.currentAbsence)
            val w = e.getJSONArray("warnings").let { a -> (0 until a.length()).map { TrackerWarning.valueOf(a.getString(it)) }.toSet() }
            assertEquals("$name warnings", w, s.warnings)
        }
    }

    @Test
    fun everyRuleIsComplete() {
        assertTrue(rules.rules.size >= 15)
        val ids = mutableSetOf<String>()
        for (r in rules.rules) {
            assertTrue("dup ${r.id}", ids.add(r.id))
            assertTrue("${r.id} title", r.title.isNotBlank())
            assertTrue("${r.id} explanation", r.explanation.length > 40)
            assertTrue("${r.id} source https", r.sourceUrl.startsWith("https://"))
            r.secondaryUrl?.let { assertTrue("${r.id} secondary https", it.startsWith("https://")) }
            assertFalse("${r.id} verified in the future", r.lastVerified.isAfter(LocalDate.now()))
            assertFalse("${r.id} unfilled placeholder", SettledEngine.fill(r.explanation, rules.values).contains(Regex("\\{[a-z0-9_]+\\}")))
            if (r.trigger is Trigger.Info) assertTrue("${r.id} info has no reminders", r.remindersDaysBefore.isEmpty())
        }
        listOf("settled_annual", "residency_pass", "bundle_settled_localista").forEach { assertTrue(it, rules.skus.containsKey(it)) }
    }

    @Test
    fun officialSourceIsPrimary() {
        // Play has rejected listings over unofficial "government" sources, so primary links must be official.
        val official = listOf(".gob.es", "boe.es", "irs.gov", "fincen.gov", "seg-social.es", "dgt.es",
            "agenciatributaria.gob.es", "agenciatributaria.es", "exteriores.gob.es", "mjusticia.gob.es", "cervantes.es", "state.gov", "europa.eu")
        for (r in rules.rules) {
            val host = java.net.URI(r.sourceUrl).host
            assertTrue("${r.id} primary source not official: $host", official.any { host == it.trimStart('.') || host.endsWith(it.trimStart('.').let { s -> ".$s" }) || host.endsWith(it) })
        }
    }

    @Test
    fun repeatDoesNotDriftAfterFebruary() {
        val t = Trigger.Anchor("padron", months = 24, repeatMonths = 24)
        val d = SettledEngine.dateFor(t, mapOf("padron" to LocalDate.of(2020, 1, 31)), LocalDate.of(2025, 6, 1))
        assertEquals(LocalDate.of(2026, 1, 31), d)
    }

    @Test
    fun annualClampsAndRolls() {
        val t = Trigger.Annual(2, 29)
        assertEquals(LocalDate.of(2025, 2, 28), SettledEngine.dateFor(t, emptyMap(), LocalDate.of(2025, 1, 1)))
        assertEquals(LocalDate.of(2028, 2, 29), SettledEngine.dateFor(t, emptyMap(), LocalDate.of(2027, 3, 1)))
    }

    @Test
    fun missingAnchorSkipsRule() {
        assertNull(SettledEngine.dateFor(Trigger.Anchor("permit_expiry"), emptyMap(), LocalDate.of(2026, 1, 1)))
    }

    @Test
    fun fillKeepsUnknownKeys() {
        assertEquals("cap \$1 and {nope}", SettledEngine.fill("cap {a} and {nope}", mapOf("a" to "\$1")))
    }

    @Test
    fun tripValidation() {
        val a = Trip("a", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 10))
        assertEquals("return_before_leave", DaysTracker.validate(Trip("b", LocalDate.of(2025, 2, 2), LocalDate.of(2025, 2, 1)), listOf(a)))
        assertEquals("overlap", DaysTracker.validate(Trip("b", LocalDate.of(2025, 1, 5), LocalDate.of(2025, 1, 20)), listOf(a)))
        assertNull(DaysTracker.validate(Trip("b", LocalDate.of(2025, 1, 10), LocalDate.of(2025, 1, 20)), listOf(a)))
        assertEquals("overlap", DaysTracker.validate(Trip("b", LocalDate.of(2025, 1, 15), null), listOf(a, Trip("c", LocalDate.of(2025, 1, 12), null))))
    }
}
