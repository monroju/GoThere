package com.example.gothere.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AnalyticsEnrichTest {
    @Test fun `paywall and purchase events carry paywall_placement`() {
        listOf(Analytics.PAYWALL_VIEWED, Analytics.PURCHASE_STARTED, Analytics.PURCHASE_COMPLETED, Analytics.PURCHASE_FAILED).forEach {
            assertEquals(mapOf("source" to "top_bar", "paywall_placement" to "top_bar"), Analytics.enrich(it, mapOf("source" to "top_bar")))
        }
    }

    @Test fun `other events are untouched and nulls are dropped`() {
        val r = Analytics.enrich(Analytics.NOTIFICATION_OPENED, mapOf("source" to "push", "id" to null))
        assertEquals(mapOf("source" to "push"), r)
    }

    @Test fun `explicit placement wins`() {
        val r = Analytics.enrich(Analytics.PAYWALL_VIEWED, mapOf("source" to "a", "paywall_placement" to "b"))
        assertEquals("b", r["paywall_placement"])
        assertFalse(r.containsKey("price"))
    }
}
