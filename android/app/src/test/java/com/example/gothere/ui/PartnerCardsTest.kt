package com.example.gothere.ui

import com.example.gothere.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartnerCardsTest {
    private fun wants(title: String, done: Boolean = false) = PartnerCards.wantsInsurer(Task(title = title, completed = done))

    @Test fun privateInsuranceStepsGetACard() {
        assertTrue(wants("Secure Spanish-compliant health insurance"))
        assertTrue(wants("Obtain international health insurance for Portugal"))
    }

    @Test fun publicOrLocallyRecognisedPoliciesDoNot() {
        assertFalse(wants("Research IMSS Voluntario or private health insurance"))
        assertFalse(wants("Enroll in provincial health insurance (3-month wait in most provinces)"))
        assertFalse(wants("Obtain Mexican-recognised private health insurance"))
        assertFalse(wants("Apply for a Social Insurance Number (SIN) on arrival"))
        assertFalse(wants("Review insurance coverage annually"))
    }

    @Test fun finishedStepsDoNot() = assertFalse(wants("Secure Spanish-compliant health insurance", done = true))

    @Test fun onlyTheFirstMatchingStep() {
        val a = Task(id = "a", title = "Book flights")
        val b = Task(id = "b", title = "Secure health insurance valid in Portugal")
        val c = Task(id = "c", title = "Obtain health insurance valid in Portugal")
        assertEquals("b", PartnerCards.cardTask(listOf(a, b, c))?.id)
        assertNull(PartnerCards.cardTask(listOf(a)))
    }

    @Test fun placementSaysWhenTheDeadlineIsNear() {
        val day = 24L * 3600 * 1000
        assertEquals("task_due_soon", PartnerCards.placement(Task(dueAt = 10 * day), 0))
        assertEquals("task_insurance", PartnerCards.placement(Task(dueAt = 60 * day), 0))
        assertEquals("task_insurance", PartnerCards.placement(Task(), 0))
    }
}
