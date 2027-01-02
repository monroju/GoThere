package com.example.gothere.settled

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.gothere.R
import com.example.gothere.billing.PurchaseManager
import com.example.gothere.model.Link
import com.example.gothere.model.Task
import com.example.gothere.repository.TaskRepository
import com.example.gothere.util.Analytics
import com.example.gothere.util.CrossPromo
import com.example.gothere.util.PartnerLinks
import com.example.gothere.util.PromoApp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
private const val COUNTRY_ID = "spain"

/**
 * Settled mode home. No profile yet: the move complete form. Otherwise the timeline,
 * renewal pack, tax calendar, days tracker and Localista card. [highlightRule] comes
 * from a reminder / Localista deep link (gothere://settled/rule/<id>).
 */
@Composable
fun SettledScreen(
    highlightRule: String?,
    onOpenPaywall: () -> Unit,
) {
    val context = LocalContext.current
    var profile by remember { mutableStateOf(SettledStore.profile(context)) }
    var editing by remember { mutableStateOf(false) }
    val rules = remember { SettledStore.rules(context) }
    val pm = remember { PurchaseManager.getInstance(context) }
    val owned by pm.ownedSKUs.collectAsState()
    val sub by pm.subscriptionStatus.collectAsState()
    val paid = remember(owned, sub) { pm.hasSettledAccess() }

    LaunchedEffect(Unit) { PartnerLinks.refresh(context) }

    val p = profile
    if (p == null || editing) {
        SettledProfileForm(initial = p, onSaved = { saved ->
            val first = profile == null
            SettledStore.saveProfile(context, saved)
            if (first) Analytics.log(Analytics.SETTLED_MODE_ENTERED, mapOf("permit_type" to saved.permitType.name, "source" to "form"))
            profile = saved
            editing = false
        }, onCancel = if (p != null) ({ editing = false }) else null)
        return
    }

    val today = remember { LocalDate.now() }
    var letters by remember { mutableStateOf(SettledStore.letters(context)) }
    val timeline = remember(p, letters) { SettledEngine.timeline(p, rules, today, letters) }
    val main = timeline.filter { it.rule.category != Category.TAX_ES && it.rule.category != Category.TAX_US }
    val tax = timeline.filter { it.rule.category == Category.TAX_ES || it.rule.category == Category.TAX_US }
    val listState = rememberLazyListState()
    LaunchedEffect(highlightRule, timeline) {
        // Item order: header, timeline header, main..., hint, renewal, tax header, tax...
        val i = main.indexOfFirst { it.rule.id == highlightRule }
        val j = tax.indexOfFirst { it.rule.id == highlightRule }
        val idx = when { highlightRule == null -> -1; i >= 0 -> 2 + i; j >= 0 -> 2 + main.size + 3 + j; else -> -1 }
        if (idx >= 0) listState.animateScrollToItem(idx)
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.settled_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.settled_disclaimer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row { TextButton(onClick = { editing = true }) { Text(stringResource(R.string.settled_edit)) } }
            if (!paid) UnlockCard(onOpenPaywall)
        }
        item { SectionHeader(R.string.settled_section_timeline) }
        items(main, key = { it.rule.id }) { d ->
            if (d.rule.category == Category.LETTER) LetterCard(d, letters.firstOrNull { "letter_${it.id}" == d.rule.id }?.sender, d.rule.id == highlightRule) {
                SettledStore.removeLetter(context, d.rule.id.removePrefix("letter_"))
                Analytics.log(Analytics.LETTER_DEADLINE_REMOVED)
                letters = SettledStore.letters(context)
            } else DeadlineCard(d, paid, d.rule.id == highlightRule, onOpenPaywall)
        }
        item { MissingDatesHint(p) }
        item { SectionHeader(R.string.settled_section_renewal); RenewalPack(p, timeline, paid, onOpenPaywall) }
        item { SectionHeader(R.string.settled_section_tax) }
        items(tax, key = { it.rule.id }) { d -> DeadlineCard(d, paid, d.rule.id == highlightRule, onOpenPaywall) }
        item { SectionHeader(R.string.settled_section_days); DaysTrackerSection(p, rules.tracker, paid, onOpenPaywall) }
        SettledEngine.reviewPeriod(LocalDate.now())?.takeIf { SettledEngine.reviewQuestions(rules, p, it.substringAfter('-')).isNotEmpty() }?.let { period ->
            item { SectionHeader(R.string.settled_section_review); ReviewSection(p, rules, period, paid, onOpenPaywall) }
        }
        item { LocalistaCard(); Spacer(Modifier.height(16.dp)) }
        item {
            TextButton(onClick = { SettledStore.clear(context); profile = null }) {
                Text(stringResource(R.string.settled_turn_off), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SectionHeader(res: Int) {
    Text(stringResource(res), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
}

@Composable
private fun UnlockCard(onOpenPaywall: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.settled_unlock_body), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { Analytics.paywallSource = "settled"; onOpenPaywall() }) { Text(stringResource(R.string.settled_unlock_cta)) }
        }
    }
}

@Composable
private fun whenText(d: Deadline): String {
    val days = d.daysUntil ?: return stringResource(R.string.settled_no_date)
    val date = d.date!!.format(dateFmt)
    return when {
        days == 0L -> "$date · " + stringResource(R.string.settled_today)
        days > 0 -> "$date · " + pluralStringResource(R.plurals.settled_in_days, days.toInt().coerceAtMost(99999), days.toInt())
        else -> "$date · " + pluralStringResource(R.plurals.settled_days_ago, (-days).toInt().coerceAtMost(99999), (-days).toInt())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeadlineCard(d: Deadline, paid: Boolean, highlighted: Boolean, onOpenPaywall: () -> Unit) {
    val context = LocalContext.current
    val locked = d.rule.tier == Tier.PAID && !paid
    var expanded by remember { mutableStateOf(highlighted) }
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
            if (locked) { Analytics.paywallSource = "settled_${d.rule.id}"; onOpenPaywall() } else expanded = !expanded
        },
        colors = if (highlighted) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.rule.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (locked) Icon(Icons.Filled.Lock, contentDescription = stringResource(R.string.settled_locked), modifier = Modifier.size(18.dp))
            }
            if (locked) {
                Text(stringResource(R.string.settled_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                return@Column
            }
            Text(whenText(d), style = MaterialTheme.typography.bodyMedium,
                color = if (d.isPast) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (d.rule.disputed || d.rule.variesByRegion) {
                FlowRow(Modifier.padding(top = 4.dp)) {
                    AssistChip(onClick = {}, label = { Text(stringResource(R.string.settled_badge_varies)) },
                        leadingIcon = { Icon(Icons.Outlined.Info, null, Modifier.size(16.dp)) })
                }
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                if (d.isPast) Text(stringResource(R.string.settled_past_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Text(d.explanation, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.settled_last_checked, d.rule.lastVerified.format(dateFmt)), style = MaterialTheme.typography.labelSmall)
                Row {
                    TextButton(onClick = { openUrl(context, d.rule.sourceUrl) }) { Text(stringResource(R.string.settled_source)) }
                    d.rule.secondaryUrl?.let { u -> TextButton(onClick = { openUrl(context, u) }) { Text(stringResource(R.string.settled_source_more)) } }
                }
                when (d.rule.action) {
                    "passdgt" -> OutlinedButton(onClick = { CrossPromo.open(context, PromoApp.PASSDGT, "settled", COUNTRY_ID) }) {
                        Text(stringResource(R.string.settled_open_passdgt))
                    }
                }
                PartnerCtaRows(d, R.string.settled_partner_cta, "timeline")
                Text(stringResource(R.string.settled_disclaimer), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A deadline the user added from a scanned letter: the letter's own words, no official source link. */
@Composable
private fun LetterCard(d: Deadline, sender: String?, highlighted: Boolean, onRemove: () -> Unit) {
    var expanded by remember { mutableStateOf(highlighted) }
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { expanded = !expanded },
        colors = if (highlighted) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(d.rule.title, style = MaterialTheme.typography.titleSmall)
            Text(whenText(d), style = MaterialTheme.typography.bodyMedium,
                color = if (d.isPast) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.settled_letter_badge), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                sender?.let { Text(stringResource(R.string.settled_letter_sender, it), style = MaterialTheme.typography.bodySmall) }
                Text(stringResource(R.string.settled_letter_quote_label), style = MaterialTheme.typography.labelSmall)
                Text("“${d.explanation}”", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic)
                Text(stringResource(R.string.settled_letter_note), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                TextButton(onClick = onRemove) { Text(stringResource(R.string.settled_letter_remove), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Help (gestor/tax) CTA, then health insurance CTA, for one deadline. Each hides itself when not live. */
@Composable
private fun PartnerCtaRows(d: Deadline, label: Int, placement: String) {
    PartnerCtaRow(d, d.rule.partnerCta, label, placement, "help")
    PartnerCtaRow(d, d.rule.insuranceCta, R.string.settled_insurance_cta, placement, "insurance")
}

/** Shows the first live partner for this CTA once inside its window. Hidden when none is live in the app feed. */
@Composable
private fun PartnerCtaRow(d: Deadline, cta: PartnerCta?, label: Int, placement: String, kind: String) {
    val context = LocalContext.current
    val hit = PartnerCtaPick.pick(cta, d.daysUntil) { id -> PartnerLinks.urlForId(context, id, COUNTRY_ID) } ?: return
    val props = mapOf("partner" to hit.first, "rule_id" to d.rule.id, "placement" to placement, "kind" to kind)
    LaunchedEffect(d.rule.id, hit.first, placement) { Analytics.log(Analytics.PARTNER_CTA_SHOWN, props) }
    Column(Modifier.padding(top = 6.dp)) {
        Button(onClick = {
            Analytics.log(Analytics.PARTNER_CTA_CLICKED, props + ("is_partner" to true))
            Analytics.affiliateClicked(hit.first, "settled_$placement", COUNTRY_ID)
            openUrl(context, hit.second)
        }) { Text(stringResource(label)) }
        Text(stringResource(R.string.settled_partner_disclosure), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MissingDatesHint(p: SettledProfile) {
    val missing = buildList {
        if (p.permitExpiry == null) add(stringResource(R.string.settled_date_permit_expiry))
        if (p.padron == null) add(stringResource(R.string.settled_date_padron))
    }
    missing.firstOrNull()?.let {
        Text(stringResource(R.string.settled_add_missing, it.substringBefore(" (").replaceFirstChar { c -> c.lowercase() }),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
    }
}

@Composable
private fun RenewalPack(p: SettledProfile, timeline: List<Deadline>, paid: Boolean, onOpenPaywall: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val renewal = timeline.firstOrNull { it.rule.id.startsWith("es_permit_renewal_") }
    LaunchedEffect(paid, renewal?.rule?.id) {
        if (renewal != null) Analytics.log(Analytics.RENEWAL_PACK_OPENED, mapOf("permit_type" to p.permitType.name, "locked" to !paid))
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            if (renewal == null) { Text(stringResource(R.string.settled_renewal_need_expiry)); return@Column }
            FundsLine(p)
            if (!paid) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { Analytics.paywallSource = "settled_renewal_pack"; onOpenPaywall() }) {
                    Icon(Icons.Filled.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.settled_locked), color = MaterialTheme.colorScheme.primary)
                }
                return@Column
            }
            Text(stringResource(R.string.settled_renewal_intro), style = MaterialTheme.typography.bodySmall)
            var ticked by remember { mutableStateOf(SettledStore.readyKeys(context)) }
            val (ready, total) = SettledEngine.readiness(renewal.rule.id, renewal.rule.checklist, ticked)
            Text(stringResource(R.string.settled_ready_count, ready, total), style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp))
            LinearProgressIndicator(progress = { if (total == 0) 0f else ready.toFloat() / total },
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
            renewal.rule.checklist.forEach { item ->
                val key = SettledEngine.readinessKey(renewal.rule.id, item)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                    val on = key !in ticked
                    SettledStore.setReady(context, key, on)
                    ticked = SettledStore.readyKeys(context)
                    if (on) {
                        val (r, t) = SettledEngine.readiness(renewal.rule.id, renewal.rule.checklist, ticked)
                        Analytics.log(Analytics.RENEWAL_ITEM_READY, mapOf("permit_type" to p.permitType.name, "ready" to r, "total" to t))
                    }
                }) {
                    Checkbox(checked = key in ticked, onCheckedChange = null)
                    Text(item, style = MaterialTheme.typography.bodyMedium)
                }
            }
            var added by remember { mutableStateOf(false) }
            val category = stringResource(R.string.settled_task_category)
            OutlinedButton(enabled = !added, modifier = Modifier.padding(top = 8.dp), onClick = {
                val due = renewal.date!!.minusMonths(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                val tasks = renewal.rule.checklist.map {
                    Task(title = it, category = category, dueAt = due, countryId = COUNTRY_ID,
                        links = listOf(Link(label = "Source", url = renewal.rule.sourceUrl)))
                }
                scope.launch { if (TaskRepository().insertTasks(tasks).isSuccess) added = true }
            }) { Text(stringResource(if (added) R.string.settled_renewal_added else R.string.settled_renewal_add_tasks)) }
            PartnerCtaRows(renewal, R.string.settled_renewal_help, "renewal_pack")
        }
    }
}

/**
 * Quarterly check-up (Q1 / Q4). Yes/no questions tied to rules that apply to this profile.
 * Free shows the 3 most urgent gaps; paid shows every gap and can add them to tasks. Device only.
 */
@Composable
private fun ReviewSection(p: SettledProfile, rules: SettledRules, period: String, paid: Boolean, onOpenPaywall: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val season = period.substringAfter('-')
    val questions = remember(p, rules, season) { SettledEngine.reviewQuestions(rules, p, season) }
    if (questions.isEmpty()) return
    var answers by remember(period) { mutableStateOf(SettledStore.reviewAnswers(context, period)) }
    val result = SettledEngine.reviewResult(questions, answers)
    LaunchedEffect(result.complete) {
        if (result.complete && SettledStore.markReviewLogged(context, period)) {
            Analytics.log(Analytics.REVIEW_COMPLETED, mapOf("season" to season, "score" to result.scorePct,
                "gaps" to result.gaps.size, "locked" to !paid))
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(stringResource(R.string.settled_review_intro), style = MaterialTheme.typography.bodySmall)
            questions.forEach { q ->
                Text(q.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
                Row {
                    listOf(true to R.string.settled_review_yes, false to R.string.settled_review_no).forEach { (v, label) ->
                        FilterChip(selected = answers[q.id] == v, label = { Text(stringResource(label)) },
                            modifier = Modifier.padding(end = 8.dp), onClick = {
                                SettledStore.setReviewAnswer(context, period, q.id, v)
                                answers = SettledStore.reviewAnswers(context, period)
                            })
                    }
                }
            }
            if (!result.complete) return@Column
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(stringResource(R.string.settled_review_score, result.yes, result.total), style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { result.scorePct / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
            if (result.gaps.isEmpty()) { Text(stringResource(R.string.settled_review_all_good)); return@Column }
            Text(stringResource(R.string.settled_review_gaps), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            val shown = if (paid) result.gaps else result.gaps.take(3)
            shown.forEach { q ->
                val rule = SettledEngine.reviewRule(rules, p, q)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("• ${q.task}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    if (rule != null) TextButton(onClick = { openUrl(context, rule.sourceUrl) }) { Text(stringResource(R.string.settled_source)) }
                }
            }
            if (!paid) {
                if (result.gaps.size > shown.size) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)
                        .clickable { Analytics.paywallSource = "settled_review"; onOpenPaywall() }) {
                        Icon(Icons.Filled.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.settled_review_more, result.gaps.size - shown.size), color = MaterialTheme.colorScheme.primary)
                    }
                }
                return@Column
            }
            var added by remember(period) { mutableStateOf(false) }
            val category = stringResource(R.string.settled_task_category)
            OutlinedButton(enabled = !added, modifier = Modifier.padding(top = 8.dp), onClick = {
                val today = LocalDate.now()
                val quarterEnd = LocalDate.of(today.year, if (season == "Q1") 3 else 12, 1).plusMonths(1).minusDays(1)
                val due = quarterEnd.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                val tasks = result.gaps.map { q ->
                    val rule = SettledEngine.reviewRule(rules, p, q)
                    Task(title = q.task, category = category, dueAt = due, countryId = COUNTRY_ID,
                        links = rule?.let { listOf(Link(label = "Source", url = it.sourceUrl)) } ?: emptyList())
                }
                scope.launch { if (TaskRepository().insertTasks(tasks).isSuccess) added = true }
            }) { Text(stringResource(if (added) R.string.settled_renewal_added else R.string.settled_renewal_add_tasks)) }
        }
    }
}

/** Money the NLV / DNV renewal asks for, for this household. Free. Hidden for other permits. */
@Composable
private fun FundsLine(p: SettledProfile) {
    val context = LocalContext.current
    val f = SettledStore.rules(context).funds[p.permitType] ?: return
    val need = SettledEngine.fundsNeeded(f, p.familyMembers)
    val eur = java.text.NumberFormat.getCurrencyInstance().apply {
        currency = java.util.Currency.getInstance("EUR")
        maximumFractionDigits = if (need.annualEur % 1.0 == 0.0 && need.monthlyEur % 1.0 == 0.0) 0 else 2
    }
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(stringResource(R.string.settled_funds_title), style = MaterialTheme.typography.titleSmall)
        val text = if (need.basis == "annual")
            stringResource(R.string.settled_funds_annual, eur.format(need.annualEur), p.familyMembers)
        // Disputed: offices count the year differently, so show only the monthly figure the source states.
        else if (need.disputed) stringResource(R.string.settled_funds_monthly_only, eur.format(need.monthlyEur), p.familyMembers)
        else stringResource(R.string.settled_funds_monthly, eur.format(need.monthlyEur), eur.format(need.annualEur), p.familyMembers)
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (need.disputed) Text(stringResource(R.string.settled_funds_disputed), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { openUrl(context, f.sourceUrl) }) { Text(stringResource(R.string.settled_source)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DaysTrackerSection(p: SettledProfile, config: TrackerConfig, paid: Boolean, onOpenPaywall: () -> Unit) {
    val context = LocalContext.current
    if (!paid) {
        Card(Modifier.fillMaxWidth().clickable { Analytics.paywallSource = "settled_days_tracker"; onOpenPaywall() }) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.settled_locked), color = MaterialTheme.colorScheme.primary)
            }
        }
        return
    }
    var trips by remember { mutableStateOf(SettledStore.trips(context)) }
    var backup by remember { mutableStateOf(SettledStore.isBackupOn(context)) }
    var adding by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val s = DaysTracker.summary(trips, p.arrival, today.year, today, config, p.permitType)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(pluralStringResource(R.plurals.settled_days_count, s.daysInCountry, s.daysInCountry, s.year), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settled_days_threshold, config.taxThresholdDays), style = MaterialTheme.typography.bodySmall)
            Text(pluralStringResource(R.plurals.settled_days_abroad, s.daysAbroad, s.daysAbroad))
            Text(pluralStringResource(R.plurals.settled_days_longest, s.longestAbsence, s.longestAbsence))
            s.currentAbsence?.let { Text(pluralStringResource(R.plurals.settled_days_current, it, it)) }
            s.warnings.forEach { w ->
                val res = when (w) {
                    TrackerWarning.NEAR_TAX_THRESHOLD -> R.string.settled_warn_tax
                    TrackerWarning.LONG_ABSENCE_DNV -> R.string.settled_warn_dnv
                    TrackerWarning.TOTAL_ABSENCE_HIGH -> R.string.settled_warn_total
                }
                Text(stringResource(res), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
            Text(stringResource(R.string.settled_days_rule), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            trips.forEach { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${t.left.format(dateFmt)} → ${t.returned?.format(dateFmt) ?: stringResource(R.string.settled_trip_still_away)}", modifier = Modifier.weight(1f))
                    IconButton(onClick = { trips = trips.filter { it.id != t.id }; SettledStore.saveTrips(context, trips) }) {
                        Icon(Icons.Outlined.Delete, stringResource(R.string.settled_trip_delete))
                    }
                }
            }
            OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.settled_add_trip)) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settled_backup))
                    Text(stringResource(R.string.settled_backup_hint), style = MaterialTheme.typography.labelSmall)
                }
                Switch(checked = backup, onCheckedChange = { backup = it; SettledStore.setBackup(context, it) })
            }
        }
    }
    if (adding) TripDialog(trips, onDismiss = { adding = false }) { t ->
        trips = (trips + t).sortedByDescending { it.left }
        SettledStore.saveTrips(context, trips)
        Analytics.log(Analytics.DAYS_TRACKER_TRIP_ADDED, mapOf("open_trip" to (t.returned == null)))
        adding = false
    }
}

@Composable
private fun TripDialog(existing: List<Trip>, onDismiss: () -> Unit, onSave: (Trip) -> Unit) {
    var left by remember { mutableStateOf<LocalDate?>(null) }
    var back by remember { mutableStateOf<LocalDate?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settled_add_trip)) },
        text = {
            Column {
                DateField(R.string.settled_trip_left, left) { left = it }
                DateField(R.string.settled_trip_back, back) { back = it }
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = left != null, onClick = {
                val t = Trip(SettledStore.newTripId(), left!!, back)
                when (DaysTracker.validate(t, existing)) {
                    "overlap" -> error = R.string.settled_trip_overlap
                    "return_before_leave" -> error = R.string.settled_trip_order
                    else -> onSave(t)
                }
            }) { Text(stringResource(R.string.ok_settled)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_settled)) } },
    )
}

@Composable
fun LocalistaCard(placement: String = "settled") {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(stringResource(R.string.settled_localista_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.settled_localista_body), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(modifier = Modifier.padding(top = 6.dp), onClick = {
                Analytics.log(Analytics.LOCALISTA_CARD_CLICKED, mapOf("placement" to placement))
                CrossPromo.open(context, PromoApp.LOCALISTA, placement, COUNTRY_ID)
            }) { Text(stringResource(R.string.settled_localista_cta)) }
        }
    }
}

// Profile form

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettledProfileForm(initial: SettledProfile?, onSaved: (SettledProfile) -> Unit, onCancel: (() -> Unit)?) {
    var permit by remember { mutableStateOf(initial?.permitType ?: PermitType.NLV) }
    var arrival by remember { mutableStateOf(initial?.arrival) }
    var issue by remember { mutableStateOf(initial?.permitIssue) }
    var expiry by remember { mutableStateOf(initial?.permitExpiry) }
    var padron by remember { mutableStateOf(initial?.padron) }
    var ss by remember { mutableStateOf(initial?.socialSecurity) }
    var nat by remember { mutableStateOf(initial?.nationality ?: Nationality.US) }
    var lic by remember { mutableStateOf(initial?.licenceCountry ?: LicenceCountry.US) }
    var age by remember { mutableStateOf(initial?.ageBracket ?: AgeBracket.UNDER_65) }
    var usTax by remember { mutableStateOf(initial?.usTaxpayer ?: true) }
    var beckham by remember { mutableStateOf(initial?.beckham ?: false) }
    var fnmtExpiry by remember { mutableStateOf(initial?.fnmtExpiry) }
    var fnmtKind by remember { mutableStateOf(initial?.fnmtKind ?: FnmtKind.UNKNOWN) }
    var family by remember { mutableStateOf(initial?.familyMembers ?: 0) }
    var showError by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.settled_form_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.settled_form_intro), style = MaterialTheme.typography.bodySmall)

        Label(R.string.settled_permit_type)
        Chips(listOf(PermitType.NLV to R.string.settled_permit_nlv, PermitType.DNV to R.string.settled_permit_dnv,
            PermitType.STUDENT to R.string.settled_permit_student, PermitType.OTHER to R.string.settled_permit_other), permit) { permit = it }

        DateField(R.string.settled_date_arrival, arrival) { arrival = it }
        DateField(R.string.settled_date_permit_issue, issue) { issue = it }
        DateField(R.string.settled_date_permit_expiry, expiry) { expiry = it }
        DateField(R.string.settled_date_padron, padron) { padron = it }
        DateField(R.string.settled_date_social_security, ss) { ss = it }

        Label(R.string.settled_nationality)
        Chips(listOf(Nationality.US to R.string.settled_nat_us, Nationality.UK to R.string.settled_nat_uk, Nationality.OTHER to R.string.settled_nat_other), nat) {
            nat = it; if (it == Nationality.US) usTax = true
        }
        Label(R.string.settled_licence)
        Chips(listOf(LicenceCountry.US to R.string.settled_nat_us, LicenceCountry.UK to R.string.settled_nat_uk, LicenceCountry.EU to R.string.settled_lic_eu,
            LicenceCountry.OTHER to R.string.settled_nat_other, LicenceCountry.NONE to R.string.settled_lic_none), lic) { lic = it }
        Label(R.string.settled_age)
        Chips(listOf(AgeBracket.UNDER_65 to R.string.settled_age_under65, AgeBracket.AGE_65_PLUS to R.string.settled_age_65plus), age) { age = it }

        SwitchRow(R.string.settled_us_taxpayer, usTax) { usTax = it }
        if (permit == PermitType.DNV) SwitchRow(R.string.settled_beckham, beckham) { beckham = it }

        Label(R.string.settled_family_members)
        Chips(listOf(0 to R.string.settled_family_0, 1 to R.string.settled_family_1, 2 to R.string.settled_family_2,
            3 to R.string.settled_family_3, 4 to R.string.settled_family_4plus), family.coerceAtMost(4)) { family = it }

        DateField(R.string.settled_date_fnmt_expiry, fnmtExpiry) { fnmtExpiry = it }
        if (fnmtExpiry != null) {
            Label(R.string.settled_fnmt_kind)
            Chips(listOf(FnmtKind.RSA to R.string.settled_fnmt_rsa, FnmtKind.ECC to R.string.settled_fnmt_ecc,
                FnmtKind.UNKNOWN to R.string.settled_fnmt_unknown), fnmtKind) { fnmtKind = it }
            Text(stringResource(R.string.settled_fnmt_hint), style = MaterialTheme.typography.bodySmall)
        }

        if (showError) Text(stringResource(R.string.settled_need_arrival), color = MaterialTheme.colorScheme.error)
        Button(modifier = Modifier.fillMaxWidth(), onClick = {
            val a = arrival
            if (a == null) { showError = true; return@Button }
            onSaved(SettledProfile(permitType = permit, permitIssue = issue, permitExpiry = expiry, arrival = a, padron = padron,
                socialSecurity = ss, nationality = nat, licenceCountry = lic, ageBracket = age, usTaxpayer = usTax,
                beckham = beckham && permit == PermitType.DNV, fnmtExpiry = fnmtExpiry, fnmtKind = fnmtKind, familyMembers = family))
        }) { Text(stringResource(if (initial == null) R.string.settled_save else R.string.settled_save_edit)) }
        onCancel?.let { TextButton(onClick = it) { Text(stringResource(R.string.cancel_settled)) } }
        Text(stringResource(R.string.settled_disclaimer), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Label(res: Int) = Text(stringResource(res), style = MaterialTheme.typography.labelLarge)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(options: List<Pair<T, Int>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, res) -> FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(stringResource(res)) }) }
    }
}

@Composable
private fun SwitchRow(res: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(res), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(label: Int, value: LocalDate?, onPick: (LocalDate?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
            Text(value?.format(dateFmt) ?: stringResource(R.string.settled_date_not_set), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary)
        }
        if (value != null) TextButton(onClick = { onPick(null) }) { Text("✕") }
    }
    if (open) {
        val state = rememberDatePickerState(initialSelectedDateMillis = value?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    open = false
                }) { Text(stringResource(R.string.ok_settled)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel_settled)) } },
        ) { DatePicker(state = state) }
    }
}

/** Entry card on the Tasks screen (flag on, Spain only). */
@Composable
fun SettledEntryCard(onOpen: () -> Unit) {
    val context = LocalContext.current
    val profile = remember { SettledStore.profile(context) }
    Card(Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(14.dp)) {
            if (profile == null) {
                Text(stringResource(R.string.settled_move_card_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.settled_move_card_body), style = MaterialTheme.typography.bodySmall)
                Button(onClick = onOpen, modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.settled_move_card_cta)) }
            } else {
                val next = remember(profile) {
                    SettledEngine.nextDeadlines(SettledEngine.timeline(profile, SettledStore.rules(context), LocalDate.now())
                        .filter { it.rule.tier == Tier.FREE }, 1).firstOrNull()
                }
                Text(stringResource(R.string.settled_open_card_title), style = MaterialTheme.typography.titleSmall)
                next?.let {
                    Text(stringResource(R.string.settled_open_card_next, it.rule.title, it.date!!.format(dateFmt)), style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onOpen, modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.settled_open_card_cta)) }
            }
        }
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
