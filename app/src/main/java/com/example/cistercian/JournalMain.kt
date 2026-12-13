package com.example.cistercian

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private fun modeLabel(m: Mode) = when (m) {
    Mode.SECURE -> "Secure"
    Mode.ULTIMATE -> "Ultimate"
    Mode.VISIBLE -> "Visible words"
    Mode.PUZZLE -> "Puzzle"
}

private fun summary(e: EntryInfo): String {
    val sb = StringBuilder("${e.time}  |  ${modeLabel(e.mode)}  |  ${e.chunks} chunk(s)")
    if (e.files > 0) sb.append("  |  ${e.files} file(s)")
    if (e.voices > 0) sb.append("  |  ${e.voices} voice memo(s)")
    return sb.toString()
}

/** The journal's main page: calendar on top (can be hidden), the day panel below, and a Tools page. */
@Composable
fun JournalMain(onLock: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    val today = remember { LocalDate.now() }
    var selected by remember { mutableStateOf(today) }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var expanded by remember { mutableStateOf(true) }
    var screen by remember { mutableStateOf("main") }
    var folderTick by remember { mutableIntStateOf(0) }
    var counts by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var entries by remember { mutableStateOf<List<EntryInfo>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    val folderOk = remember(folderTick) { JournalStore.folderOk(ctx) }

    LaunchedEffect(month, folderTick) {
        counts = withContext(Dispatchers.IO) {
            runCatching { JournalStore.monthCounts(ctx, month.year, month.monthValue) }.getOrDefault(emptyMap())
        }
    }
    LaunchedEffect(selected, folderTick) {
        entries = withContext(Dispatchers.IO) {
            runCatching { JournalStore.entries(ctx, selected) }.getOrDefault(emptyList())
        }
        note = ""
    }

    if (screen == "tools") {
        BackHandler { screen = "main" }
        ToolsPage(
            folderTick = folderTick,
            onFolderChosen = { folderTick++ },
            onBack = { screen = "main" }
        )
        return
    }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide calendar ^" else "Show calendar v")
            }
            Row {
                TextButton(onClick = { screen = "tools" }) { Text("Tools") }
                TextButton(onClick = onLock) { Text("Lock") }
                TextButton(onClick = { activity.finishAndRemoveTask() }) { Text("Exit") }
            }
        }
        AnimatedVisibility(visible = expanded) {
            MonthCalendar(
                month = month,
                selected = selected,
                today = today,
                counts = counts,
                onPrev = { month = month.minusMonths(1) },
                onNext = { month = month.plusMonths(1) },
                onSelect = { selected = it }
            )
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = { selected = selected.minusDays(1); month = YearMonth.from(selected) }) { Text("<") }
                Text(
                    selected.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy")),
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { selected = selected.plusDays(1); month = YearMonth.from(selected) }) { Text(">") }
            }
            if (!folderOk) {
                Text("Choose a journal folder in Tools before adding or reading entries.")
                Button(onClick = { screen = "tools" }) { Text("Open Tools") }
            } else {
                if (entries.isEmpty()) {
                    Text("No entries on this day.")
                } else {
                    for (e in entries) {
                        Text(
                            summary(e),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { note = "Opening an entry arrives in the next stage." }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
                Button(onClick = { note = "The new entry screen arrives in the next stage." }) { Text("Add entry") }
                if (note.isNotEmpty()) Text(note)
            }
        }
    }
}

/** Stage 2 Tools page: just the folder chooser. The rest of the tools arrive in a later stage. */
@Composable
fun ToolsPage(folderTick: Int, onFolderChosen: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { JournalStore.setTree(ctx, uri) }
            onFolderChosen()
        }
    }
    val label = remember(folderTick) { JournalStore.folderLabel(ctx) }
    val ok = remember(folderTick) { JournalStore.folderOk(ctx) }
    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(onClick = onBack) { Text("Back") }
        Text("Journal folder", fontWeight = FontWeight.Bold)
        Text(
            when {
                label == null -> "No folder chosen yet."
                ok -> "Saving into: $label/${JournalStore.ROOT}"
                else -> "Cannot open \"$label\" any more. Choose the folder again."
            }
        )
        Button(onClick = { picker.launch(null) }) { Text(if (label == null) "Choose folder" else "Change folder") }
        Text(
            "Entries are saved inside a ${JournalStore.ROOT} folder here, in year, month and day folders. " +
                "Changing the folder does not move entries already saved."
        )
        Text("More tools (app passphrase, favorite passphrases, key card, advanced options, help) arrive in a later stage.")
    }
}
