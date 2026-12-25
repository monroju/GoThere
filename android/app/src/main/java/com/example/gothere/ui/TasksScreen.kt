package com.example.gothere.ui

import androidx.compose.ui.res.stringResource
import com.example.gothere.R
import com.example.gothere.ui.theme.raisedSurface
import com.example.gothere.ui.theme.RaisedButton
import com.example.gothere.ui.theme.RaisedFab
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.example.gothere.Route
import com.example.gothere.billing.MovePack
import com.example.gothere.billing.PurchaseManager
import com.example.gothere.model.Task
import com.example.gothere.repository.SeedImportStore
import com.example.gothere.repository.TaskRepository
import com.example.gothere.repository.TipsRepository
import com.example.gothere.viewmodel.TasksViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    countryId: String = "spain",
    navController: NavHostController? = null,
    onUnlockPlan: () -> Unit = {},
    vm: TasksViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val purchases = remember { PurchaseManager.getInstance(context) }
    val ownedSKUs by purchases.ownedSKUs.collectAsState()
    val subscription by purchases.subscriptionStatus.collectAsState()
    val legacy by purchases.isLegacyPaidInstall.collectAsState()
    val promoUntil by purchases.promoAccessUntil.collectAsState()
    val hasFullPlan = remember(countryId, ownedSKUs, subscription, legacy, promoUntil) { purchases.hasFullPlan(countryId) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showCompleted by rememberSaveable { mutableStateOf(true) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAddTask by remember { mutableStateOf(false) }
    var newTaskTitle by remember { mutableStateOf("") }
    var newTaskCategory by remember { mutableStateOf("Phase 1: Research & Planning") }
    var showImportSeed by remember { mutableStateOf(false) }

    // Date picker state
    var datePickerTask by remember { mutableStateOf<Task?>(null) }

    // Notes editor state
    var notesTask by remember { mutableStateOf<Task?>(null) }
    var notesText by remember { mutableStateOf("") }

    // Celebration state
    var celebratePhase by remember { mutableStateOf<String?>(null) }

    // Tip of the day
    val todaysTip = remember(countryId) { TipsRepository.getTodaysTip(context, countryId) }

    // Dismissed tip
    var tipDismissed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(countryId) {
        vm.setCountryFilter(countryId)
    }

    // Auto-seed + one-shot dedupe
    LaunchedEffect(Unit) {
        try {
            val repo = TaskRepository()
            if (!SeedImportStore.isImported(context)) {
                repo.importSeedFromAssetsIfMissing(context)
                    .onSuccess { (added, _) ->
                        if (added > 0) SeedImportStore.markImported(context)
                    }
            }
            // Clean up the duplicate Spain tasks that early users accumulated when
            // two parallel imports raced. Runs at most once per install.
            if (!SeedImportStore.isDeduped(context)) {
                repo.dedupeSeedTasks().onSuccess {
                    SeedImportStore.markDeduped(context)
                }
            }
            // Backfill `links` from current seeds onto pre-existing Firestore tasks.
            // The v1 importer skipped existing matches outright, so users with old
            // imported tasks didn't get the gothere:// deep-link audit. Runs once.
            if (!SeedImportStore.isLinksBackfilled(context)) {
                repo.backfillSeedLinks(context).onSuccess {
                    SeedImportStore.markLinksBackfilled(context)
                }
            }
        } catch (_: Throwable) {}
    }

    // Per-country auto-seed: imports the country's task seed the first time the
    // user opens that country's checklist (no-op after that). Mirrors iOS, which
    // bundles all 11 country seeds in the app and seeds on selection.
    LaunchedEffect(countryId) {
        try {
            // Spain is seeded by the launch effect above; importing it here too ran both
            // at once on first launch and wrote the 57-task checklist twice (dedupe then
            // deleted the copies).
            if (countryId != "spain" && !SeedImportStore.isCountryImported(context, countryId)) {
                TaskRepository().importCountrySeedFromAssets(context, countryId)
                    .onSuccess { (added, _) ->
                        if (added > 0) SeedImportStore.markCountryImported(context, countryId)
                    }
            }
        } catch (_: Throwable) {}
    }

    val items by vm.filtered.collectAsState()
    val allItems by vm.allTasks.collectAsState()

    val filteredItems = remember(items, searchQuery, showCompleted) {
        items.filter { task ->
            val matchesSearch = searchQuery.isBlank() ||
                task.title.contains(searchQuery, ignoreCase = true) ||
                (task.description ?: "").contains(searchQuery, ignoreCase = true)
            val matchesCompleted = showCompleted || !task.completed
            matchesSearch && matchesCompleted
        }
    }

    val sections = remember(filteredItems) { groupTasksByPhase(filteredItems) }

    // Progress calculation
    val countryTasks = remember(items) { items }
    val totalTasks = countryTasks.size
    val completedTasks = countryTasks.count { it.completed }
    val progressFraction = if (totalTasks > 0) completedTasks.toFloat() / totalTasks else 0f
    val animatedProgress by animateFloatAsState(targetValue = progressFraction, label = "progress")

    // Detect phase completion for celebration
    LaunchedEffect(items) {
        val phases = items.groupBy { it.category ?: "Other" }
        for ((phase, tasks) in phases) {
            if (tasks.isNotEmpty() && tasks.all { it.completed }) {
                val key = "celebrated_$phase"
                val prefs = context.getSharedPreferences("celebrations", Context.MODE_PRIVATE)
                if (!prefs.getBoolean(key, false)) {
                    celebratePhase = phase
                    prefs.edit().putBoolean(key, true).apply()
                    break
                }
            }
        }
    }

    // Countdown (from SharedPrefs — set by Visa Wizard)
    val moveCountdown = remember {
        val prefs = context.getSharedPreferences("wizard_prefs", Context.MODE_PRIVATE)
        val targetMillis = prefs.getLong("target_move_millis", 0L)
        if (targetMillis > System.currentTimeMillis()) {
            val days = ((targetMillis - System.currentTimeMillis()) / (24 * 60 * 60 * 1000)).toInt()
            days
        } else null
    }

    val countryName = stringResource(countryNameRes(countryId))

    // Celebration dialog
    if (celebratePhase != null) {
        AlertDialog(
            onDismissRequest = { celebratePhase = null },
            title = { Text(stringResource(R.string.tasks_phase_complete), fontWeight = FontWeight.Bold) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("\uD83C\uDF89", fontSize = 48.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.tasks_completed_all_in), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(localizedPhaseTitle(celebratePhase!!), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.tasks_keep_going), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { celebratePhase = null }) { Text(stringResource(R.string.tasks_awesome)) }
            }
        )
    }

    // Import seed dialog
    if (showImportSeed) {
        AlertDialog(
            onDismissRequest = { showImportSeed = false },
            title = { Text(stringResource(R.string.tasks_reimport)) },
            text = { Text(stringResource(R.string.tasks_reimport_body, countryName)) },
            confirmButton = {
                TextButton(onClick = {
                    showImportSeed = false
                    scope.launch {
                        TaskRepository().importCountrySeedFromAssets(context, countryId)
                            .onSuccess { (a, s) -> snack.showSnackbar(context.getString(R.string.tasks_added_skipped, a, s)) }
                            .onFailure { snack.showSnackbar(context.getString(R.string.tasks_import_failed)) }
                    }
                }) { Text(stringResource(R.string.import_)) }
            },
            dismissButton = { TextButton(onClick = { showImportSeed = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    // Date picker dialog
    if (datePickerTask != null) {
        val dateState = rememberDatePickerState(initialSelectedDateMillis = datePickerTask?.dueAt)
        DatePickerDialog(
            onDismissRequest = { datePickerTask = null },
            confirmButton = {
                TextButton(onClick = {
                    datePickerTask?.let { task ->
                        dateState.selectedDateMillis?.let { millis ->
                            vm.setDue(task, millis)
                        }
                    }
                    datePickerTask = null
                }) { Text(stringResource(R.string.set_date)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    datePickerTask?.let { vm.setDue(it, null) }
                    datePickerTask = null
                }) { Text(stringResource(R.string.clear)) }
            }
        ) { DatePicker(state = dateState) }
    }

    // Notes editor dialog
    if (notesTask != null) {
        AlertDialog(
            onDismissRequest = { notesTask = null },
            title = { Text(stringResource(R.string.notes)) },
            text = {
                OutlinedTextField(
                    value = notesText,
                    onValueChange = { notesText = it },
                    placeholder = { Text(stringResource(R.string.tasks_notes_hint)) },
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                    maxLines = 5
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    notesTask?.let { vm.setNotes(it, notesText.ifBlank { null }) }
                    notesTask = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { notesTask = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    // Add task bottom sheet
    if (showAddTask) {
        ModalBottomSheet(
            onDismissRequest = { showAddTask = false },
            // The fields scroll and the button stays pinned, so the keyboard never covers Add Task.
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(modifier = Modifier.imePadding().padding(horizontal = 24.dp)) {
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.tasks_new_task), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = newTaskTitle, onValueChange = { newTaskTitle = it },
                        label = { Text(stringResource(R.string.tasks_task_title)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Text(stringResource(R.string.tasks_phase), style = MaterialTheme.typography.labelLarge)
                    val phases = listOf("Phase 1: Research & Planning", "Phase 2: Documentation",
                        "Phase 3: Application", "Phase 4: Arrival & Setup", "Phase 5: Residency Follow-up")
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        phases.forEach { phase ->
                            FilterChip(selected = newTaskCategory == phase, onClick = { newTaskCategory = phase },
                                label = { Text(localizedPhaseTitle(phase)) }, colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary))
                        }
                    }
                }
                Button(onClick = {
                    if (newTaskTitle.isNotBlank()) {
                        scope.launch {
                            TaskRepository().addTask(Task(title = newTaskTitle.trim(), category = newTaskCategory, countryId = countryId))
                            newTaskTitle = ""; showAddTask = false
                        }
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp), enabled = newTaskTitle.isNotBlank()) { Text(stringResource(R.string.tasks_add_task)) }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snack) },
        floatingActionButton = {
            RaisedFab(onClick = { showAddTask = true }) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.tasks_add_task_desc))
            }
        }
    ) { scaffoldPadding ->
        Column(Modifier.fillMaxSize().padding(scaffoldPadding)) {
            // Header
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tasks_checklist), style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                IconButton(onClick = { showSearch = !showSearch }) {
                    Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.search)) }
                if (filteredItems.isNotEmpty()) {
                    IconButton(onClick = {
                        val text = buildString {
                            appendLine(context.getString(R.string.tasks_share_header, countryName) + "\n")
                            sections.forEach { s ->
                                appendLine(s.phase ?: "Other Tasks")
                                s.tasks.forEach { t ->
                                    appendLine("  ${if (t.completed) "\u2705" else "\u2B1C"} ${t.title}")
                                }; appendLine()
                            }
                            appendLine(context.resources.getQuantityString(R.plurals.tasks_share_progress, totalTasks, completedTasks, totalTasks))
                        }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text)
                        }, context.getString(R.string.tasks_share_checklist)))
                    }) { Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.share)) }
                }
                IconButton(onClick = { showOverflowMenu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.more)) }
                DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.tasks_reimport)) }, onClick = {
                        showOverflowMenu = false; showImportSeed = true })
                }
            }

            // Search bar
            AnimatedVisibility(visible = showSearch) {
                OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.tasks_search_hint)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), singleLine = true)
            }

            // Filter chip
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showCompleted, onClick = { showCompleted = !showCompleted },
                    label = { Text(stringResource(if (showCompleted) R.string.tasks_hide_done else R.string.tasks_show_done)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary))
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 80.dp)
            ) {
                // --- Settled mode entry (post move, flag settled_mode, Spain only) ---
                if (countryId == "spain" && navController != null && com.example.gothere.settled.SettledFlag.isOn(context)) {
                    item(key = "settled") {
                        com.example.gothere.settled.SettledEntryCard(onOpen = {
                            navController.navigate(com.example.gothere.Route.Settled.create(null)) { launchSingleTop = true }
                        })
                    }
                }

                // --- Plan B entry for people with no move date (PLAN_B_SPEC 4.1) ---
                if (moveCountdown == null && navController != null) {
                    item(key = "planb") {
                        PlanBHomeCard(onClick = { navController.navigate("planb") {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        } })
                    }
                }

                // --- Progress Dashboard ---
                if (totalTasks > 0) {
                    item(key = "progress") {
                        Card(modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Column(Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(56.dp)) {
                                        CircularProgressIndicator(
                                            progress = { animatedProgress },
                                            modifier = Modifier.size(56.dp),
                                            color = MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                            strokeWidth = 6.dp
                                        )
                                        Text("${(progressFraction * 100).toInt()}%",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Column {
                                        Text(pluralRes(R.plurals.tasks_progress, totalTasks, completedTasks, totalTasks),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                                        val remaining = totalTasks - completedTasks
                                        if (remaining > 0) {
                                            Text(pluralRes(R.plurals.tasks_remaining, remaining, remaining),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f))
                                        } else {
                                            Text(stringResource(R.string.tasks_all_done),
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(progress = { animatedProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                            }
                        }
                    }
                }

                // --- Countdown ---
                if (moveCountdown != null) {
                    item(key = "countdown") {
                        Card(modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("\u2708\uFE0F", fontSize = 28.sp)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(pluralRes(R.plurals.tasks_days_until_move, moveCountdown, moveCountdown),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer)
                                    Text(stringResource(R.string.tasks_stay_on_track),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.7f))
                                }
                            }
                        }
                    }
                }

                // --- Tip of the Day ---
                if (todaysTip != null && !tipDismissed) {
                    item(key = "tip") {
                        Card(modifier = Modifier.fillMaxWidth().raisedSurface(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                                Icon(Icons.Outlined.Lightbulb, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp).padding(top = 2.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.tasks_tip_of_day), style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    Text(todaysTip.tip, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { tipDismissed = true }, modifier = Modifier.size(24.dp)) {
                                    Text("\u2715", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                // --- Empty state ---
                if (items.isEmpty()) {
                    item {
                        Card(modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.tasks_empty, countryName), style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer)
                                Spacer(Modifier.height(8.dp))
                                RaisedButton(onClick = {
                                    scope.launch {
                                        TaskRepository().importCountrySeedFromAssets(context, countryId)
                                            .onSuccess { (a, _) -> snack.showSnackbar(context.resources.getQuantityString(R.plurals.tasks_added_n, a, a)) }
                                    }
                                }) { Text(stringResource(R.string.tasks_import_country, countryName)) }
                            }
                        }
                    }
                }

                // --- Task list ---
                val lockedCount = filteredItems.count { MovePack.isLocked(it, hasFullPlan) }
                val firstLocked = sections.firstOrNull { s -> s.tasks.any { MovePack.isLocked(it, hasFullPlan) } }
                val partnerTask = PartnerCards.cardTask(sections.flatMap { it.tasks })
                sections.forEach { section ->
                    item(key = "header_${countryId}_${section.phase}") {
                        PhaseHeader(section.phase ?: stringResource(R.string.phase_other_tasks))
                    }
                    if (section === firstLocked) {
                        item(key = "unlock_plan") { UnlockPlanCard(lockedCount, countryName, onUnlockPlan) }
                    }
                    items(items = section.tasks,
                        key = { it.id ?: "${countryId}_${it.category}|${it.title}" }
                    ) { task ->
                        if (MovePack.isLocked(task, hasFullPlan)) LockedTaskRow(task, onUnlockPlan) else TaskRow(
                            task = task,
                            onToggle = { vm.toggle(task) },
                            onSetDate = { datePickerTask = task },
                            onEditNotes = {
                                notesText = task.notes ?: ""
                                notesTask = task
                            },
                            onLinkClick = { url ->
                                handleTaskLink(context, navController, countryId, url)
                            }
                        )
                        if (task === partnerTask) {
                            InsurancePartnerCard(countryId, PartnerCards.placement(task, System.currentTimeMillis()),
                                Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnlockPlanCard(lockedCount: Int, countryName: String, onUnlock: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(pluralRes(R.plurals.plan_locked_title, lockedCount, lockedCount),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.plan_locked_body, countryName), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.plan_locked_cta)) }
        }
    }
}

/** Title only: the how-to, links and date are what the pack unlocks. The user's own note stays readable. */
@Composable
private fun LockedTaskRow(task: Task, onUnlock: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.unlock), onClick = onUnlock),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                task.notes?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.width(12.dp))
            Icon(Icons.Default.Lock, contentDescription = stringResource(R.string.locked),
                modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun TaskRow(
    task: Task,
    onToggle: () -> Unit,
    onSetDate: () -> Unit,
    onEditNotes: () -> Unit,
    onLinkClick: (String) -> Unit
) {
    val context = LocalContext.current
    val hasDetails = !task.description.isNullOrBlank() || !task.links.isNullOrEmpty() || !task.notes.isNullOrBlank()
    // Default expanded when there's any sub-content (description, links, notes) so
    // resource links aren't hidden behind a chevron tap. User can still collapse.
    var isExpanded by remember(task.id) { mutableStateOf(hasDetails) }

    Card(modifier = Modifier.fillMaxWidth().raisedSurface(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = task.completed, onCheckedChange = { onToggle() })
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None,
                        color = if (task.completed) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        else MaterialTheme.colorScheme.onSurface)
                    task.dueAt?.let { millis ->
                        val dateStr = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(millis))
                        val isOverdue = millis < System.currentTimeMillis() && !task.completed
                        Text(dateStr, style = MaterialTheme.typography.bodySmall,
                            color = if (isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // Date picker button
                IconButton(onClick = onSetDate, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.CalendarMonth, contentDescription = stringResource(R.string.tasks_set_due),
                        modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // Notes button
                IconButton(onClick = onEditNotes, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.tasks_add_notes),
                        modifier = Modifier.size(18.dp),
                        tint = if (task.notes.isNullOrBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.primary)
                }

                if (hasDetails) {
                    IconButton(onClick = { isExpanded = !isExpanded }, modifier = Modifier.size(32.dp)) {
                        Icon(if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = stringResource(if (isExpanded) R.string.collapse else R.string.expand),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Expandable details
            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.padding(start = 48.dp, top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    task.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    task.notes?.takeIf { it.isNotBlank() }?.let {
                        Text("\uD83D\uDCDD $it", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    task.links?.forEach { link ->
                        val url = link.url
                        if (!url.isNullOrBlank()) {
                            val isInternal = url.startsWith("gothere://")
                            Row(modifier = Modifier.clickable { onLinkClick(url) }
                                .padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(
                                    imageVector = if (isInternal) Icons.AutoMirrored.Outlined.ArrowForward else Icons.Outlined.Link,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(link.label ?: url, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class TaskPhaseSection(val phase: String?, val tasks: List<Task>)

private fun groupTasksByPhase(tasks: List<Task>): List<TaskPhaseSection> {
    if (tasks.isEmpty()) return emptyList()
    val grouped = tasks.groupBy { t -> t.category?.takeIf { it.isNotBlank() } ?: "Other Tasks" }
    fun phaseNumber(label: String): Int {
        val regex = Regex("""^Phase\s+(\d+)\s*:""", RegexOption.IGNORE_CASE)
        return regex.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE
    }
    return grouped.keys.sortedWith(compareBy<String>({ phaseNumber(it) }, { it.lowercase() })).map { key ->
        TaskPhaseSection(
            phase = if (key == "Other Tasks") null else key,
            tasks = grouped[key].orEmpty().sortedWith(
                compareBy<Task>({ it.completed }, { it.dueAt ?: Long.MAX_VALUE }, { it.title.lowercase() }))
        )
    }
}

@Composable
private fun PhaseHeader(title: String) {
    // "Phase 1: Research & Planning" renders as a small teal overline plus a
    // plain section title, instead of a solid banner per phase.
    val overline = title.substringBefore(':', "").trim()
    val heading = if (overline.isEmpty()) title else title.substringAfter(':').trim()
    Row(modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(if (overline.isEmpty()) 22.dp else 38.dp)
            .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall))
        Spacer(Modifier.width(12.dp))
        Column {
            if (overline.isNotEmpty()) {
                Text(localizedPhaseOverline(overline).uppercase(), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
            Text(localizedPhaseName(heading), style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * Resolves task links. `gothere://<path>` URLs route through the nav controller for
 * in-app deep links; anything else opens externally via ACTION_VIEW. Supported paths:
 *   - gothere://wizard          → Visa Wizard for the current country
 *   - gothere://compare         → Visa Compare for the current country
 *   - gothere://resources       → Resources tab
 *   - gothere://decision        → Decision Tree tab
 *   - gothere://documents       → Documents tab
 */
private fun handleTaskLink(
    context: Context,
    navController: NavHostController?,
    countryId: String,
    url: String
) {
    if (url.startsWith("gothere://") && navController != null) {
        // gothere://compare currently aliases to the Wizard since VisaCompareScreen is
        // only wired as a sub-screen inside VisaWizardScreen, not on the top-level graph.
        when (url.removePrefix("gothere://").substringBefore('?').trim('/').lowercase()) {
            "wizard",
            "compare"      -> navController.navigate(Route.VisaWizard.create(countryId))
            "resources"    -> navController.navigate(Route.Resources.route)
            "decision",
            "decisiontree" -> navController.navigate(Route.DecisionTree.route)
            "documents"    -> navController.navigate(Route.Documents.route)
            "calendar"     -> navController.navigate(Route.Calendar.route)
            "tasks"        -> navController.navigate(Route.Tasks.route)
            else -> Log.w("TasksScreen", "Unknown gothere:// deep link: $url")
        }
        return
    }
    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
}
