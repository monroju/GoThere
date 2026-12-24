package com.example.gothere.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Consulate rule: 100% of IPREM (600 EUR a month in 2026) per family member on the NLV. */
class SpainDependentAmountTest {

    @Test
    fun nonLucrativeVisaShowsFullIpremPerDependent() {
        val text = VisaCatalog.byId("es_nlv")!!.pros.joinToString(" ")
        assertTrue(text, text.contains("+100% IPREM, €600/mo, per dependent"))
        assertFalse(text, text.contains("75%") || text.contains("25%"))
    }
}
