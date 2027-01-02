package com.example.gothere.settled

import com.example.gothere.util.PartnerLinks
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class SettledPlumbingTest {

    private val rules by lazy {
        SettledEngine.parse(listOf("src/main/assets/settled/es_rules.json", "app/src/main/assets/settled/es_rules.json")
            .map(::File).first { it.exists() }.readText())
    }

    private val profile = SettledProfile(
        permitType = PermitType.NLV, arrival = LocalDate.of(2025, 1, 10), permitIssue = LocalDate.of(2025, 1, 20),
        permitExpiry = LocalDate.of(2026, 1, 20), padron = LocalDate.of(2025, 2, 1), nationality = Nationality.US,
        licenceCountry = LicenceCountry.US, usTaxpayer = true,
    )

    @Test
    fun reminderPlanIsFutureOnlyAndKeyed() {
        val today = LocalDate.of(2025, 11, 1)
        val plan = SettledReminders.plan(SettledEngine.timeline(profile, rules, today), today)
        assertTrue(plan.isNotEmpty())
        assertTrue(plan.all { it.second >= today })
        // Renewal on 20 Jan 2026: 90 days before (22 Oct) already passed, 60/30/14 remain.
        val renewal = plan.filter { it.first == "es_permit_renewal_nlv" }.map { it.third }.toSet()
        assertEquals(setOf(60, 30, 14), renewal)
        // Info rules never schedule.
        assertTrue(plan.none { it.first == "es_tax_residency_183" || it.first == "us_feie" })
        // Keys are unique.
        val keys = plan.map { "settled_${it.first}_${it.third}" }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun profileRoundTrips() {
        val back = SettledStore.decodeProfile(JSONObject(SettledStore.encodeProfile(profile).toString()))
        assertEquals(profile, back)
        val minimal = profile.copy(permitIssue = null, permitExpiry = null, padron = null, socialSecurity = null)
        assertEquals(minimal, SettledStore.decodeProfile(JSONObject(SettledStore.encodeProfile(minimal).toString())))
    }

    @Test
    fun deepLinks() {
        assertEquals("es_padron_renewal", SettledDeepLink.parse("gothere://settled/rule/es_padron_renewal"))
        assertEquals("", SettledDeepLink.parse("gothere://settled"))
        assertEquals("", SettledDeepLink.parse("gothere://settled/rule/Bad-Id!"))
        assertNull(SettledDeepLink.parse("gothere://wizard"))
        assertNull(SettledDeepLink.parse("https://settled/rule/x"))
        assertNull(SettledDeepLink.parse(null))
        assertEquals("gothere://settled/rule/x", SettledEngine.deepLink("x"))
    }

    @Test
    fun bridgeDocFields() {
        val today = LocalDate.of(2025, 11, 1)
        val tl = SettledEngine.timeline(profile, rules, today)
        val next = SettledEngine.nextDeadlines(tl)
        assertEquals(3, next.size)
        assertTrue(next.zipWithNext().all { (a, b) -> a.date!! <= b.date!! })
        val topics = SettledEngine.topics(tl)
        listOf("nlv", "padron", "driving", "tax").forEach { assertTrue(it, it in topics) }
    }

    @Test
    fun partnerIdLookup() {
        val map = PartnerLinks.parseFeed("""{"partners":[
            {"id":"genki","countries":["*"],"url":"https://genki.world/x"},
            {"id":"feather_es","countries":["spain"],"url":"https://feather.example/es"},
            {"id":"bad","url":"http://insecure"}]}""")
        assertEquals("https://genki.world/x", PartnerLinks.urlForId(map, "genki", "spain"))
        assertEquals("https://feather.example/es", PartnerLinks.urlForId(map, "feather_es", "spain"))
        assertNull(PartnerLinks.urlForId(map, "feather_es", "germany"))
        assertNull(PartnerLinks.urlForId(map, "grupo_abrazo", "spain"))
        assertNull(PartnerLinks.urlForId(map, "bad", "spain"))
    }

    @Test
    fun insuranceCtaOnResidencyRenewals() {
        for (id in listOf("es_permit_renewal_nlv", "es_permit_renewal_dnv", "es_renewal_window_opens")) {
            val cta = rules.rules.first { it.id == id }.insuranceCta
            assertEquals(id, listOf("feather_es", "genki"), cta?.partnerIds)
        }
        assertNull(rules.rules.first { it.id == "es_modelo_100" }.insuranceCta)
        assertEquals(listOf("grupo_abrazo"), rules.rules.first { it.id == "es_permit_renewal_nlv" }.partnerCta?.partnerIds)
    }

    @Test
    fun partnerCtaPickWindowAndLiveFeed() {
        val cta = PartnerCta(listOf("grupo_abrazo", "feather_es", "genki"), 90)
        val live = mapOf("feather_es" to "https://f", "genki" to "https://g")
        assertEquals("feather_es" to "https://f", PartnerCtaPick.pick(cta, 60, live::get))
        assertEquals("feather_es" to "https://f", PartnerCtaPick.pick(cta, 90, live::get))
        assertNull(PartnerCtaPick.pick(cta, 91, live::get))
        assertEquals("feather_es" to "https://f", PartnerCtaPick.pick(cta, null, live::get))
        assertNull(PartnerCtaPick.pick(cta, 10) { null })
        assertNull(PartnerCtaPick.pick(null, 10, live::get))
        assertEquals("genki" to "https://g", PartnerCtaPick.pick(PartnerCta(listOf("genki"), 0), 400, live::get))
    }

    private fun fnmtRows(p: SettledProfile) =
        SettledEngine.timeline(p, rules, LocalDate.of(2026, 12, 21)).filter { it.rule.category == Category.DIGITAL_ID }

    @Test
    fun fnmtRsaIsCappedAtFnmtLimit() {
        val late = fnmtRows(profile.copy(fnmtExpiry = LocalDate.of(2030, 3, 1), fnmtKind = FnmtKind.RSA)).single()
        assertEquals("es_fnmt_renewal_rsa", late.rule.id)
        assertEquals(LocalDate.of(2028, 12, 31), late.date)
        assertEquals(LocalDate.of(2028, 11, 1), late.reminderDates.first())
        val early = fnmtRows(profile.copy(fnmtExpiry = LocalDate.of(2027, 5, 1), fnmtKind = FnmtKind.RSA)).single()
        assertEquals(LocalDate.of(2027, 5, 1), early.date)
    }

    @Test
    fun fnmtEccAndUnknownAreNotCapped() {
        for (kind in listOf(FnmtKind.ECC, FnmtKind.UNKNOWN)) {
            val row = fnmtRows(profile.copy(fnmtExpiry = LocalDate.of(2030, 3, 1), fnmtKind = kind)).single()
            assertEquals("es_fnmt_renewal", row.rule.id)
            assertEquals(LocalDate.of(2030, 3, 1), row.date)
        }
        assertTrue(fnmtRows(profile).isEmpty())
        assertTrue(fnmtRows(profile.copy(fnmtKind = FnmtKind.RSA)).isEmpty())
    }

    @Test
    fun fnmtStaysOnDevice() {
        val p = profile.copy(fnmtExpiry = LocalDate.of(2027, 1, 10), fnmtKind = FnmtKind.ECC)
        assertEquals(p, SettledStore.decodeProfile(JSONObject(SettledStore.encodeProfile(p).toString())))
        val bridge = SettledStore.profileMap(p)
        assertTrue(bridge.keys.none { it.startsWith("fnmt") })
        val tl = SettledEngine.timeline(p, rules, LocalDate.of(2026, 12, 21))
        assertTrue(tl.any { it.rule.category == Category.DIGITAL_ID })
        assertTrue(SettledEngine.bridgeRows(tl).none { it.rule.category == Category.DIGITAL_ID })
        val old = JSONObject(SettledStore.encodeProfile(profile).toString()).apply { remove("fnmtKind"); remove("fnmtExpiry") }
        assertEquals(profile, SettledStore.decodeProfile(old))
    }

    @Test
    fun fundsNlvHousehold() {
        val f = rules.funds.getValue(PermitType.NLV)
        assertEquals("monthly", f.basis)
        listOf(0 to 2400.0, 1 to 3000.0, 2 to 3600.0, 3 to 4200.0).forEach { (n, monthly) ->
            val need = SettledEngine.fundsNeeded(f, n)
            assertEquals("$n", monthly, need.monthlyEur, 0.001)
            assertEquals("$n", monthly * 12, need.annualEur, 0.001)
        }
        assertEquals(2400.0, SettledEngine.fundsNeeded(f, -1).monthlyEur, 0.001)
    }

    @Test
    fun fundsDnvHousehold() {
        val f = rules.funds.getValue(PermitType.DNV)
        assertTrue(f.disputed)
        assertEquals("monthly", f.basis)
        // 200% of the 2027 monthly minimum wage (1,286), the same figure the visa pages show.
        listOf(0 to 2572.0, 1 to 3536.5, 2 to 3858.0, 3 to 4179.5).forEach { (n, monthly) ->
            assertEquals("$n", monthly, SettledEngine.fundsNeeded(f, n).monthlyEur, 0.001)
        }
    }

    @Test
    fun fundsParsedFromRules() {
        assertEquals(setOf(PermitType.NLV, PermitType.DNV), rules.funds.keys)
        rules.funds.values.forEach {
            val host = java.net.URI(it.sourceUrl).host
            assertTrue(host, host.endsWith("boe.es") || host.endsWith(".gob.es"))
            assertTrue(it.lastVerified >= LocalDate.of(2026, 12, 21))
        }
        assertEquals(600.0, rules.funds.getValue(PermitType.NLV).indexMonthlyEur, 0.001)
        assertEquals(1286.0, rules.funds.getValue(PermitType.DNV).indexMonthlyEur, 0.001)
    }

    @Test
    fun readinessCountsAndKeys() {
        val list = listOf("Passport", "Proof of funds", "Health insurance")
        val ticked = setOf(SettledEngine.readinessKey("r", "Passport"), SettledEngine.readinessKey("r", " Health insurance "),
            SettledEngine.readinessKey("other", "Proof of funds"))
        assertEquals(2 to 3, SettledEngine.readiness("r", list, ticked))
        assertEquals(0 to 0, SettledEngine.readiness("r", emptyList(), ticked))
        assertEquals(0 to 3, SettledEngine.readiness("r", listOf("Passport (new)", "Proof", "Insurance"), ticked))
    }

    @Test
    fun familyMembersStaysOnDevice() {
        val p = profile.copy(familyMembers = 2)
        assertEquals(p, SettledStore.decodeProfile(JSONObject(SettledStore.encodeProfile(p).toString())))
        assertTrue("familyMembers" !in SettledStore.profileMap(p).keys)
        val old = JSONObject(SettledStore.encodeProfile(profile).toString()).apply { remove("familyMembers") }
        assertEquals(0, SettledStore.decodeProfile(old).familyMembers)
    }

    private val scanToday = LocalDate.of(2026, 12, 21)
    private val quote = "Dispone de un plazo de diez días hábiles para aportar la documentación."

    @Test
    fun letterIdIsStable() {
        val d = LocalDate.of(2027, 1, 15)
        assertEquals(SettledEngine.letterId(d, quote), SettledEngine.letterId(d, "  $quote "))
        assertNotEquals(SettledEngine.letterId(d, quote), SettledEngine.letterId(d.plusDays(1), quote))
        // Pinned so iOS can check it computes the same id.
        assertEquals(Integer.toHexString("2027-01-15|$quote".hashCode()), SettledEngine.letterId(d, quote))
        assertTrue(SettledDeepLink.parse("gothere://settled/rule/letter_${SettledEngine.letterId(d, quote)}")!!.startsWith("letter_"))
    }

    @Test
    fun letterFromScanFiltersBadDates() {
        assertNull(SettledEngine.letterFrom(null, "a", quote, null, scanToday))
        assertNull(SettledEngine.letterFrom("", "a", quote, null, scanToday))
        assertNull(SettledEngine.letterFrom("10 días hábiles", "a", quote, null, scanToday))
        assertNull(SettledEngine.letterFrom("2027-02-30", "a", quote, null, scanToday))
        assertNull(SettledEngine.letterFrom("2026-12-20", "a", quote, null, scanToday))
        assertNull(SettledEngine.letterFrom("2027-01-15", "a", "  ", null, scanToday))
        val l = SettledEngine.letterFrom(" 2027-01-15 ", "Send the missing documents", quote, " Oficina de Extranjería ", scanToday)!!
        assertEquals(LocalDate.of(2027, 1, 15), l.date)
        assertEquals("Send the missing documents", l.title)
        assertEquals("Oficina de Extranjería", l.sender)
        assertEquals(scanToday, l.addedOn)
        assertEquals(quote, SettledEngine.letterFrom("2027-01-15", "", quote, "", scanToday)!!.title)
        assertNull(SettledEngine.letterFrom("2027-01-15", "", quote, "", scanToday)!!.sender)
        assertEquals(120, SettledEngine.letterFrom("2027-01-15", "x".repeat(300), quote, null, scanToday)!!.title.length)
    }

    @Test
    fun lettersMergeIntoTimeline() {
        val l = SettledEngine.letterFrom("2026-12-28", "Pay the fine", quote, "DGT", scanToday)!!
        val tl = SettledEngine.timeline(profile, rules, scanToday, listOf(l))
        val row = tl.single { it.rule.category == Category.LETTER }
        assertEquals("letter_${l.id}", row.rule.id)
        assertEquals(Tier.FREE, row.rule.tier)
        assertEquals(7L, row.daysUntil)
        assertEquals(quote, row.explanation)
        assertEquals(listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 27)), row.reminderDates)
        val dated = tl.filter { it.date != null }.map { it.date!! }
        assertEquals(dated.sorted(), dated)
        // Reminders: the 14-day one is already past, 7 and 1 remain.
        assertEquals(listOf(7, 1), SettledReminders.plan(tl, scanToday).filter { it.first == row.rule.id }.map { it.third })
        assertEquals(SettledEngine.timeline(profile, rules, scanToday).size + 1, tl.size)
    }

    @Test
    fun lettersNeverBridge() {
        val l = SettledEngine.letterFrom("2026-12-28", "Pay the fine", quote, "DGT", scanToday)!!
        val tl = SettledEngine.timeline(profile, rules, scanToday, listOf(l))
        assertTrue(SettledEngine.bridgeRows(tl).none { it.rule.category == Category.LETTER })
        assertTrue(SettledEngine.nextDeadlines(SettledEngine.bridgeRows(tl), 3).none { it.rule.id.startsWith("letter_") })
    }

    @Test
    fun lettersRoundTrip() {
        val a = SettledEngine.letterFrom("2027-01-15", "Send the documents", quote, "Extranjería", scanToday)!!
        val b = SettledEngine.letterFrom("2027-03-01", "Pay", "Fecha límite: 1 de marzo", null, scanToday)!!
        val back = SettledStore.decodeLetters(JSONArray(SettledStore.encodeLetters(listOf(a, b)).toString()))
        assertEquals(listOf(a, b), back)
    }

    @Test
    fun reviewSeasonEdges() {
        assertEquals("Q1", SettledEngine.reviewSeason(LocalDate.of(2027, 1, 1)))
        assertEquals("Q1", SettledEngine.reviewSeason(LocalDate.of(2027, 3, 31)))
        assertNull(SettledEngine.reviewSeason(LocalDate.of(2027, 4, 1)))
        assertNull(SettledEngine.reviewSeason(LocalDate.of(2027, 9, 30)))
        assertEquals("Q4", SettledEngine.reviewSeason(LocalDate.of(2026, 10, 1)))
        assertEquals("2026-Q4", SettledEngine.reviewPeriod(LocalDate.of(2026, 12, 31)))
        assertNull(SettledEngine.reviewPeriod(LocalDate.of(2026, 6, 15)))
    }

    @Test
    fun reviewQuestionsFollowProfile() {
        val q4 = SettledEngine.reviewQuestions(rules, profile, "Q4").map { it.id }
        assertEquals(listOf("rv_health_cover", "rv_days", "rv_funds", "rv_assets_abroad", "rv_fbar_balances", "rv_padron",
            "rv_digital_id", "rv_licence"), q4)
        val q1 = SettledEngine.reviewQuestions(rules, profile, "Q1").map { it.id }
        assertTrue("rv_renta_docs" in q1 && "rv_days" !in q1)
        val uk = profile.copy(permitType = PermitType.DNV, nationality = Nationality.UK, licenceCountry = LicenceCountry.UK, usTaxpayer = false)
        assertTrue("rv_fbar_balances" !in SettledEngine.reviewQuestions(rules, uk, "Q4").map { it.id })
        val student = profile.copy(permitType = PermitType.STUDENT, nationality = Nationality.OTHER,
            licenceCountry = LicenceCountry.NONE, usTaxpayer = false)
        assertEquals(listOf("rv_days", "rv_assets_abroad", "rv_padron", "rv_digital_id"),
            SettledEngine.reviewQuestions(rules, student, "Q4").map { it.id })
        assertEquals("es_permit_renewal_dnv",
            SettledEngine.reviewRule(rules, uk, rules.review.first { it.id == "rv_health_cover" })?.id)
    }

    @Test
    fun reviewResultScoreAndGaps() {
        val qs = SettledEngine.reviewQuestions(rules, profile, "Q4")
        val partial = SettledEngine.reviewResult(qs, mapOf("rv_padron" to false, "rv_health_cover" to true))
        assertEquals(1, partial.yes); assertEquals(2, partial.answered); assertFalse(partial.complete)
        val answers = qs.associate { it.id to true } + mapOf("rv_padron" to false, "rv_funds" to false, "rv_licence" to false)
        val r = SettledEngine.reviewResult(qs, answers)
        assertTrue(r.complete)
        assertEquals(5, r.yes); assertEquals(8, r.total); assertEquals(62, r.scorePct)
        assertEquals(listOf("rv_funds", "rv_padron", "rv_licence"), r.gaps.map { it.id })
        assertEquals(0, SettledEngine.reviewResult(emptyList(), emptyMap()).scorePct)
    }

    @Test
    fun reviewRulesAreValid() {
        val ids = rules.rules.map { it.id }.toSet()
        val es = SettledEngine.parse(listOf("src/main/assets/settled/es_rules.json", "app/src/main/assets/settled/es_rules.json")
            .map(::File).first { it.exists() }.readText(), "es")
        assertEquals(9, rules.review.size)
        assertEquals(rules.review.size, rules.review.map { it.id }.toSet().size)
        rules.review.zip(es.review).forEach { (en, sp) ->
            assertTrue(en.id, en.ruleIds.isNotEmpty() && ids.containsAll(en.ruleIds))
            assertTrue(en.id, en.seasons.isNotEmpty() && en.seasons.all { it == "Q1" || it == "Q4" })
            assertTrue(en.id, en.text.isNotBlank() && en.task.isNotBlank())
            assertNotEquals(en.id, en.text, sp.text)
            assertNotEquals(en.id, en.task, sp.task)
            assertEquals(en.ruleIds, sp.ruleIds)
        }
    }
}
