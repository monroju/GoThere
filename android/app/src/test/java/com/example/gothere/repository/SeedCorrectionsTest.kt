package com.example.gothere.repository

import com.example.gothere.model.DestinationTask
import com.example.gothere.model.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SeedCorrectionsTest {

    private val oldTitles = listOf(
        "Exchange US driver's license for Spanish one (within 6 months)",
        "Exchange US driver's license for Spanish one (if applicable, within 6 months)"
    )

    @Test
    fun savedLicenseTaskIsCorrectedAndKeepsUserFields() {
        oldTitles.forEach { title ->
            val saved = Task(id = "abc", title = title, completed = true, dueAt = 5L, countryId = "spain", notes = "my note")
            val fixed = SeedCorrections.fix(saved)
            assertEquals(
                saved.copy(
                    title = SeedCorrections.LICENSE_TITLE,
                    description = SeedCorrections.LICENSE_DESCRIPTION,
                    links = SeedCorrections.licenseLinks
                ),
                fixed
            )
        }
    }

    @Test
    fun destinationTaskIsCorrected() {
        val saved = DestinationTask(destinationId = "spain", title = oldTitles[0])
        assertEquals(SeedCorrections.LICENSE_TITLE, SeedCorrections.fix(saved).title)
    }

    @Test
    fun longTermDrivingTextIsCorrected() {
        val old = "Confirm whether you must exchange, re-test, or obtain a Spanish license depending on your situation and bilateral agreements."
        val saved = Task(title = "Plan driving", description = old, countryId = "spain", notes = "my note")
        assertEquals(saved.copy(description = SeedCorrections.LONG_TERM_DESCRIPTION), SeedCorrections.fix(saved))
        val seed = File("src/main/assets/tasks_seed.json").readText()
        assertTrue(seed.contains(SeedCorrections.LONG_TERM_DESCRIPTION))
        assertFalse(seed.contains(old))
    }

    @Test
    fun otherTasksAreUntouched() {
        val own = Task(title = "Buy a car", countryId = "spain")
        assertEquals(own, SeedCorrections.fix(own))
        val elsewhere = Task(title = oldTitles[0], countryId = "portugal")
        assertEquals(elsewhere, SeedCorrections.fix(elsewhere))
    }

    @Test
    fun oldKeyCountsAsTheNewTaskSoImportDoesNotAddASecondOne() {
        val category = "Phase 4: Arrival & Settling In Spain"
        assertEquals(
            "spain|$category|${SeedCorrections.LICENSE_TITLE}",
            SeedCorrections.currentKey("spain|$category|${oldTitles[1]}")
        )
        val other = "spain|$category|Register with a local doctor (Centro de Salud)"
        assertEquals(other, SeedCorrections.currentKey(other))
    }

    @Test
    fun seedFilesMatchTheCorrection() {
        listOf("assets/seeds/spain_tasks.json", "assets/tasks_seed.json", "res/raw/tasks_seed.json").forEach { path ->
            val seed = File("src/main/$path").readText()
            assertTrue(path, seed.contains(SeedCorrections.LICENSE_TITLE))
            assertTrue(path, seed.contains(SeedCorrections.LICENSE_DESCRIPTION))
            oldTitles.forEach { assertFalse(path, seed.contains(it)) }
        }
    }
}
