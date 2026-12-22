package com.example.gothere.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.gothere.util.Analytics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Internal builds only: the analytics events sent since launch, newest first. English on purpose. */
@Composable
fun DebugEventsButton() {
    var events by remember { mutableStateOf<List<Analytics.LoggedEvent>?>(null) }
    TextButton(onClick = { events = Analytics.recentEvents() }) { Text("Debug: analytics events") }
    events?.let { list ->
        val time = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
        AlertDialog(
            onDismissRequest = { events = null },
            title = { Text("${list.size} events") },
            text = {
                LazyColumn(Modifier.heightIn(max = 480.dp)) {
                    items(list) { e ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text("${time.format(Date(e.atMillis))}  ${e.name}", style = MaterialTheme.typography.labelLarge)
                            Text(
                                e.properties.entries.joinToString("\n") { "${it.key}: ${it.value}" },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { events = null }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { events = Analytics.recentEvents() }) { Text("Refresh") } }
        )
    }
}
