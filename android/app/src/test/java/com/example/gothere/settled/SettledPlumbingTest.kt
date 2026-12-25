package com.example.gothere.settled

import com.example.gothere.util.PartnerLinks
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
}
