package com.example.gothere.settled

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Spanish text for Settled mode: rule "es" blocks and values-es/strings_settled.xml. */
class SettledSpanishTest {

    private fun file(path: String) = listOf("src/main/$path", "app/src/main/$path").map(::File).first { it.exists() }
    private val json by lazy { file("assets/settled/es_rules.json").readText() }
    private val en by lazy { SettledEngine.parse(json) }
    private val es by lazy { SettledEngine.parse(json, "es") }
    private val placeholder = Regex("\\{[a-z0-9_]+\\}")

    @Test
    fun everyRuleHasACompleteSpanishBlock() {
        val arr = JSONObject(json).getJSONArray("rules")
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val id = r.getString("id")
            val t = r.optJSONObject("es") ?: error("$id has no es block")
            assertTrue("$id es title", t.optString("title").isNotBlank())
            assertTrue("$id es explanation", t.optString("explanation").isNotBlank())
            assertEquals("$id placeholders", placeholder.findAll(r.getString("explanation")).map { it.value }.sorted().toList(),
                placeholder.findAll(t.getString("explanation")).map { it.value }.sorted().toList())
            assertEquals("$id checklist length", r.optJSONArray("checklist")?.length() ?: 0, t.optJSONArray("checklist")?.length() ?: 0)
        }
    }

    @Test
    fun spanishParseSwapsTextButKeepsFacts() {
        assertEquals(en.rules.size, es.rules.size)
        en.rules.zip(es.rules).forEach { (a, b) ->
            assertEquals(a.id, b.id)
            assertNotEquals("${a.id} title translated", a.title, b.title)
            assertEquals(a.trigger, b.trigger)
            assertEquals(a.sourceUrl, b.sourceUrl)
            assertEquals(a.tier, b.tier)
            assertEquals(a.checklist.size, b.checklist.size)
        }
        assertEquals("Caduca tu autorización de residencia no lucrativa", es.rules.first { it.id == "es_permit_renewal_nlv" }.title)
        assertTrue(es.values.getValue("renta_campaign").startsWith("del 8 de abril"))
        assertTrue(en.values.getValue("renta_campaign").startsWith("8 April"))
        assertEquals(en.values.getValue("feie_cap_usd"), es.values.getValue("feie_cap_usd"))
    }

    @Test
    fun spanishTimelineHasSameDatesAndFilledPlaceholders() {
        val p = SettledProfile(
            permitType = PermitType.NLV, arrival = LocalDate.of(2025, 1, 10), permitExpiry = LocalDate.of(2026, 1, 20),
            padron = LocalDate.of(2025, 2, 1), nationality = Nationality.US, licenceCountry = LicenceCountry.US, usTaxpayer = true,
        )
        val today = LocalDate.of(2025, 11, 1)
        val a = SettledEngine.timeline(p, en, today)
        val b = SettledEngine.timeline(p, es, today)
        assertEquals(a.map { it.rule.id to it.date }, b.map { it.rule.id to it.date })
        b.forEach { assertFalse("${it.rule.id} unfilled placeholder", placeholder.containsMatchIn(it.explanation)) }
    }

    @Test
    fun unknownLanguageFallsBackToEnglish() {
        assertEquals(en.rules.map { it.title }, SettledEngine.parse(json, "de").rules.map { it.title })
    }

    @Test
    fun spanishStringsCoverEveryEnglishName() {
        val name = Regex("<(string|plurals) name=\"([a-z0-9_]+)\"( translatable=\"false\")?")
        fun names(path: String) = name.findAll(file(path).readText()).filter { it.groupValues[3].isEmpty() }.map { it.groupValues[2] }.toSet()
        val enNames = names("res/values/strings_settled.xml")
        val esNames = names("res/values-es/strings_settled.xml")
        assertEquals("missing in values-es", emptySet<String>(), enNames - esNames)
        assertEquals("extra in values-es", emptySet<String>(), esNames - enNames)
    }
}
