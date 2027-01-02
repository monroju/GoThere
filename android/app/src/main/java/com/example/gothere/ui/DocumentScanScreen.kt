package com.example.gothere.ui

import androidx.compose.ui.res.stringResource
import com.example.gothere.R
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.gothere.BuildConfig
import com.example.gothere.ai.DocDeadline
import com.example.gothere.ai.DocumentAnalysis
import com.example.gothere.settled.SettledEngine
import com.example.gothere.settled.SettledFlag
import com.example.gothere.settled.SettledStore
import com.example.gothere.util.Analytics
import com.example.gothere.viewmodel.DocumentScanViewModel
import java.io.File

private fun createImageUri(context: Context): Uri {
    val dir = File(context.cacheDir, "scans").apply { mkdirs() }
    val file = File.createTempFile("scan_", ".jpg", dir)
    return FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
}

@Composable
fun DocumentScanScreen(
    countryId: String? = null,
    onRequestUpgrade: () -> Unit
) {
    val context = LocalContext.current
    val vm: DocumentScanViewModel = viewModel()

    val analysis by vm.analysis.collectAsState()
    val isAnalyzing by vm.isAnalyzing.collectAsState()
    val error by vm.error.collectAsState()
    val scanCount by vm.scanCount.collectAsState()

    var pendingUri by remember { mutableStateOf<Uri?>(null) }

    fun analyzeUri(uri: Uri) {
        val bmp = runCatching {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (bmp != null) vm.analyze(bmp, countryId)
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success -> if (success) pendingUri?.let { analyzeUri(it) } }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = createImageUri(context)
            pendingUri = uri
            cameraLauncher.launch(uri)
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let { analyzeUri(it) } }

    fun startCamera() {
        if (vm.isScanGated) { com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.FREE_LIMIT_REACHED, mapOf("limit" to "document_scan")); onRequestUpgrade(); return }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            val uri = createImageUri(context)
            pendingUri = uri
            cameraLauncher.launch(uri)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun startPhoto() {
        if (vm.isScanGated) { com.example.gothere.util.Analytics.log(com.example.gothere.util.Analytics.FREE_LIMIT_REACHED, mapOf("limit" to "document_scan")); onRequestUpgrade(); return }
        photoLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val current = analysis
        when {
            isAnalyzing -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.scan_reading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            current != null -> {
                DocumentResultCard(current)
                OutlinedButton(onClick = { vm.reset() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.scan_another))
                }
            }
            else -> {
                Intro()
                Button(
                    onClick = { startCamera() },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scan_camera))
                }
                OutlinedButton(
                    onClick = { startPhoto() },
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scan_choose_photo))
                }
                if (error != null) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        if (!vm.hasAllAccess()) {
            val remaining = (DocumentScanViewModel.MAX_FREE_SCANS - scanCount).coerceAtLeast(0)
            Text(
                if (remaining > 0) pluralRes(R.plurals.scan_left, remaining, remaining)
                else stringResource(R.string.scan_used),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Text(
            stringResource(R.string.scan_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun Intro() {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Icon(
            Icons.Default.CameraAlt,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.scan_intro_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.scan_intro_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun DocumentResultCard(a: DocumentAnalysis) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
        when {
            a.unreadable -> StateMessage(
                stringResource(R.string.scan_unreadable),
                stringResource(R.string.scan_unreadable_hint)
            )
            !a.isDocument -> StateMessage(
                stringResource(R.string.scan_not_doc),
                stringResource(R.string.scan_not_doc_hint)
            )
            else -> {
                // Header
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(a.docType ?: stringResource(R.string.scan_document), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        a.sender?.takeIf { it.isNotEmpty() }?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        a.originalLanguage?.takeIf { it.isNotEmpty() }?.let {
                            Text(stringResource(R.string.scan_original_lang, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    a.confidence?.let { ConfidenceBadge(it) }
                }

                // Deadlines first
                if (a.deadlines.isEmpty()) {
                    Text(stringResource(R.string.scan_no_deadline), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    a.deadlines.forEach { DeadlineCard(it.dateAsWritten, it.action, it.sourceQuote) { AddToSettledButton(it, a) } }
                }

                a.summary?.takeIf { it.isNotEmpty() }?.let { TintedSection(stringResource(R.string.scan_what_says), it) }
                a.nextStep?.takeIf { it.isNotEmpty() }?.let { TintedSection(stringResource(R.string.scan_next_step), it) }
            }
        }
    }
}

@Composable
private fun ConfidenceBadge(confidence: String) {
    val color = when (confidence) {
        "high" -> Color(0xFF34D399)
        "low" -> MaterialTheme.colorScheme.error
        else -> Color(0xFFF59E0B)
    }
    Text(
        when (confidence) {
            "high" -> stringResource(R.string.confidence_high)
            "medium" -> stringResource(R.string.confidence_medium)
            "low" -> stringResource(R.string.confidence_low)
            else -> confidence.replaceFirstChar { it.uppercase() }
        },
        style = MaterialTheme.typography.labelSmall,
        color = color,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(color.copy(alpha = 0.15f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

@Composable
private fun DeadlineCard(dateAsWritten: String, action: String, sourceQuote: String, extra: @Composable () -> Unit = {}) {
    val orange = Color(0xFFF59E0B)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(orange.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .border(1.dp, orange.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("⏰ $dateAsWritten", style = MaterialTheme.typography.titleSmall, color = orange, fontWeight = FontWeight.Bold)
        if (action.isNotEmpty()) Text(action, style = MaterialTheme.typography.bodyMedium)
        if (sourceQuote.isNotEmpty()) {
            Text(stringResource(R.string.scan_from_doc), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "“$sourceQuote”",
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        extra()
    }
}

/**
 * "Add to my Settled timeline" for one scanned deadline. Shown only when Settled mode is on, a
 * profile exists and the deadline has a real future date. The letter stays on this device.
 */
@Composable
private fun AddToSettledButton(d: DocDeadline, a: DocumentAnalysis) {
    val context = LocalContext.current
    if (!SettledFlag.isOnCached(context) || SettledStore.profile(context) == null) return
    val today = remember { java.time.LocalDate.now() }
    val letter = remember(d) { SettledEngine.letterFrom(d.dateIso, d.action, d.sourceQuote, a.sender, today) } ?: return
    var added by remember(letter.id) { mutableStateOf(SettledStore.letters(context).any { it.id == letter.id }) }
    OutlinedButton(enabled = !added, onClick = {
        SettledStore.addLetter(context, letter)
        Analytics.log(Analytics.LETTER_DEADLINE_ADDED, mapOf("category" to (a.category ?: "other"),
            "days_until" to java.time.temporal.ChronoUnit.DAYS.between(today, letter.date)))
        added = true
    }) { Text(stringResource(if (added) R.string.scan_added_to_settled else R.string.scan_add_to_settled)) }
}

@Composable
private fun TintedSection(title: String, body: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.05f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun StateMessage(title: String, body: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}
