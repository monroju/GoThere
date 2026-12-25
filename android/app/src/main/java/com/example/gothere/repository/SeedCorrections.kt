package com.example.gothere.repository

import com.example.gothere.model.DestinationTask
import com.example.gothere.model.Link
import com.example.gothere.model.Task

/**
 * Checklist tasks are copied into each user's account, so fixing a seed file does not
 * reach people who already have the task. This corrects wrong seed tasks as they are read.
 * The user's own fields (completed, due date, notes) are never touched.
 *
 * Twin of SeedCorrections.swift in monroju/ReloApp.
 */
object SeedCorrections {

    /** Spain has no exchange deal with the US (DGT list of 2026-06-26, checked 2026-12-24). */
    private val oldLicenseTitles = setOf(
        "Exchange US driver's license for Spanish one (within 6 months)",
        "Exchange US driver's license for Spanish one (if applicable, within 6 months)"
    )
    const val LICENSE_TITLE = "Get a Spanish driver's license (a US one can't be exchanged)"
    const val LICENSE_DESCRIPTION =
        "Spain has no license exchange deal with the US or any US state. Your US license is only valid for 6 months after you become a resident. To keep driving after that, you need the medical check, the theory exam and the practical test, so start early."
    val licenseLinks = listOf(
        Link(
            "DGT: Driving with a foreign license",
            "https://www.dgt.es/nuestros-servicios/permisos-de-conducir/permisos-extranjeros-y-de-fuerzas-y-cuerpos-de-seguridad/conducir-con-un-permiso-extranjero/"
        )
    )

    /** A second task whose title is fine but whose text left the exchange open. */
    private const val OLD_LONG_TERM_DESCRIPTION =
        "Confirm whether you must exchange, re-test, or obtain a Spanish license depending on your situation and bilateral agreements."
    const val LONG_TERM_DESCRIPTION =
        "A US license can't be exchanged in Spain, so staying long term means getting a Spanish one. If your license is from another country, check whether Spain has an exchange deal with it."

    private fun isOldLicense(countryId: String, title: String) =
        countryId == "spain" && title.trim() in oldLicenseTitles

    fun fix(task: Task): Task =
        if (task.description?.trim() == OLD_LONG_TERM_DESCRIPTION) task.copy(description = LONG_TERM_DESCRIPTION)
        else if (!isOldLicense(task.countryId ?: "spain", task.title)) task
        else task.copy(title = LICENSE_TITLE, description = LICENSE_DESCRIPTION, links = licenseLinks)

    fun fix(task: DestinationTask): DestinationTask =
        if (task.description?.trim() == OLD_LONG_TERM_DESCRIPTION) task.copy(description = LONG_TERM_DESCRIPTION)
        else if (!isOldLicense(task.destinationId, task.title)) task
        else task.copy(title = LICENSE_TITLE, description = LICENSE_DESCRIPTION, links = licenseLinks)

    /** Current title for a saved one, so an import sees a corrected task as already there. */
    fun currentTitle(countryId: String, title: String): String =
        if (isOldLicense(countryId, title)) LICENSE_TITLE else title

    /** Same for a saved "country|category|title" key. */
    fun currentKey(seedKey: String): String {
        val title = seedKey.substringAfterLast('|')
        return seedKey.removeSuffix(title) + currentTitle(seedKey.substringBefore('|'), title)
    }
}
