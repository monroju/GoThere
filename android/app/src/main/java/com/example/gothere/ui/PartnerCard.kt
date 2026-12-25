package com.example.gothere.ui

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.gothere.R
import com.example.gothere.model.Task
import com.example.gothere.util.Analytics
import com.example.gothere.util.PartnerLinks

/** Which steps get a partner card. Same rules as iOS `PartnerCards.swift`. */
object PartnerCards {
    /** Preferred first. A partner shows only when the feed has a tracking link for the country. */
    val HEALTH_INSURERS = listOf("feather" to "Feather", "genki" to "Genki")

    /** Steps that need a public or locally recognised policy, which these insurers do not sell. */
    private val NOT_A_FIT = listOf("imss", "provincial", "recognised", "recognized")

    fun wantsInsurer(task: Task): Boolean {
        val title = task.title.lowercase()
        return !task.completed && "health insurance" in title && NOT_A_FIT.none { it in title }
    }

    /** One card per list: the first step that wants it. */
    fun cardTask(tasks: List<Task>): Task? = tasks.firstOrNull(::wantsInsurer)

    fun placement(task: Task, now: Long): String =
        if (task.dueAt != null && task.dueAt - now <= DUE_SOON_MS) "task_due_soon" else "task_insurance"

    private const val DUE_SOON_MS = 30L * 24 * 3600 * 1000
}

/** Labelled insurer link for [countryId]. Draws nothing when no insurer is live there. */
@Composable
fun InsurancePartnerCard(countryId: String, placement: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    fun live() = PartnerCards.HEALTH_INSURERS.firstNotNullOfOrNull { (id, name) ->
        PartnerLinks.urlForId(context, id, countryId)?.let { Triple(id, name, it) }
    }
    val hit by produceState(live(), countryId) {
        PartnerLinks.refresh(context)
        value = live()
    }
    val (id, name, url) = hit ?: return
    Card(modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.partner_card_title), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(stringResource(R.string.partner_card_body), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSecondaryContainer)
            OutlinedButton(modifier = Modifier.padding(top = 8.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSecondaryContainer), onClick = {
                Analytics.affiliateClicked(id, placement, countryId)
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text(stringResource(R.string.partner_card_cta, name)) }
            Text(stringResource(R.string.settled_partner_disclosure), style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}
