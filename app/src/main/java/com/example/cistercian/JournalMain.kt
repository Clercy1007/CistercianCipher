package com.example.cistercian

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private fun modeLabel(m: Mode) = m.label()

private fun summary(e: EntryInfo): String {
    val sb = StringBuilder("${e.time}  |  ${modeLabel(e.mode)}  |  ${e.chunks} cipher chunk(s)")
    if (e.deviceLocked) sb.append("  |  THIS PHONE ONLY")
    if (e.files > 0) sb.append("  |  ${e.files} file(s)")
    if (e.voices > 0) sb.append("  |  ${e.voices} voice memo(s)")
    if (e.videos > 0) sb.append("  |  ${e.videos} video log(s)")
    return sb.toString()
}

/** The journal's main page: calendar on top (can be hidden), a panel below that changes with what you are doing. */
@Composable
fun JournalMain(onLock: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    val today = remember { LocalDate.now() }
    var selected by remember { mutableStateOf(today) }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var expanded by remember { mutableStateOf(true) }
    var screen by remember { mutableStateOf("main") }
    var panel by remember { mutableStateOf("list") }
    var openEntry by remember { mutableStateOf<EntryInfo?>(null) }
    var editText by remember { mutableStateOf("") }
    var editMode by remember { mutableStateOf(Settings.defaultMode) }
    var editReplace by remember { mutableStateOf<EntryInfo?>(null) }
    var folderTick by remember { mutableIntStateOf(0) }
    var counts by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var entries by remember { mutableStateOf<List<EntryInfo>>(emptyList()) }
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
    }

    if (screen == "help") {
        BackHandler { screen = "tools" }
        JournalHelpScreen(onClose = { screen = "tools" })
        return
    }
    if (screen == "vault") {
        BackHandler { screen = "main" }
        VaultScreen(onBack = { screen = "main" }, onOpenTools = { screen = "tools" })
        return
    }
    if (screen == "tools") {
        BackHandler { screen = "main" }
        ToolsPage(
            folderTick = folderTick,
            onFolderChosen = { folderTick++ },
            onBack = { screen = "main" },
            onHelp = { screen = "help" }
        )
        return
    }
    if (panel != "list") BackHandler { panel = "list" }

    fun backToList() {
        panel = "list"
        openEntry = null
        editReplace = null
        folderTick++
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Calendar ^" else "Calendar v")
            }
            Row {
                TextButton(onClick = { screen = "vault" }) { Text("Vault") }
                TextButton(onClick = { screen = "tools" }) { Text("Tools") }
                TextButton(onClick = onLock) { Text("Lock") }
                TextButton(onClick = { Session.clear(); activity.finishAndRemoveTask() }) { Text("Exit") }
            }
        }
        AnimatedVisibility(visible = expanded) {
            Frame(Modifier.fillMaxWidth()) {
                MonthCalendar(
                    month = month,
                    selected = selected,
                    today = today,
                    counts = counts,
                    onPrev = { month = month.minusMonths(1) },
                    onNext = { month = month.plusMonths(1) },
                    onSelect = {
                        selected = it
                        expanded = false
                        if (panel != "list") backToList()
                    }
                )
            }
        }
        Frame(Modifier.weight(1f).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = { selected = selected.minusDays(1); month = YearMonth.from(selected); if (panel != "list") backToList() }) { Text("<") }
                Text(selected.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy")), fontWeight = FontWeight.Bold)
                TextButton(onClick = { selected = selected.plusDays(1); month = YearMonth.from(selected); if (panel != "list") backToList() }) { Text(">") }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !folderOk -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Choose a journal folder in Tools before adding or reading entries.")
                        Button(onClick = { screen = "tools" }) { Text("Open Tools") }
                    }
                    panel == "new" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                        NewEntryPanel(
                            date = selected,
                            initialText = editText,
                            initialMode = editMode,
                            replace = editReplace,
                            onSaved = { editText = ""; backToList() },
                            onCancel = { editText = ""; backToList() },
                            onOpenTools = { screen = "tools" }
                        )
                    }
                    panel == "import" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                        ImportPanel(date = selected, onDone = { backToList() }, onCancel = { backToList() })
                    }
                    panel == "view" && openEntry != null -> EntryViewer(
                        entry = openEntry!!,
                        onBack = { backToList() },
                        onEdit = { text ->
                            editText = text
                            editMode = openEntry!!.mode
                            editReplace = openEntry
                            panel = "new"
                        },
                        onDeleted = { backToList() },
                        onOpenTools = { screen = "tools" }
                    )
                    else -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (entries.isEmpty()) {
                            Text("No entries on this day.")
                        } else {
                            for (e in entries) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { openEntry = e; panel = "view"; expanded = false }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    val thumb = remember(e.key, folderTick) { Labels.firstThumb(e.key)?.let { Thumbs.decode(it) } }
                                    if (thumb != null) {
                                        androidx.compose.foundation.Image(
                                            thumb, contentDescription = "Video preview",
                                            modifier = Modifier.height(56.dp),
                                            contentScale = androidx.compose.ui.layout.ContentScale.Fit
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        val lb = Labels.get(e.key)
                                        if (lb != null && lb.title.isNotBlank()) Text(lb.title, fontWeight = FontWeight.Bold)
                                        Text(summary(e), style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                        Button(onClick = { editText = ""; editMode = Settings.defaultMode; editReplace = null; panel = "new"; expanded = false }) {
                            Text("Add entry")
                        }
                        Button(onClick = { panel = "import"; expanded = false }) { Text("Import Cipher Images") }
                    }
                }
            }
        }
    }
}
