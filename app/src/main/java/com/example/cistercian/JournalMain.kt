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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
    var editMode by remember { mutableStateOf(Mode.SECURE) }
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

    if (screen == "tools") {
        BackHandler { screen = "main" }
        ToolsPage(folderTick = folderTick, onFolderChosen = { folderTick++ }, onBack = { screen = "main" })
        return
    }
    if (panel != "list") BackHandler { panel = "list" }

    fun backToList() {
        panel = "list"
        openEntry = null
        editReplace = null
        folderTick++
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
                TextButton(onClick = { Session.clear(); activity.finishAndRemoveTask() }) { Text("Exit") }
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
                onSelect = { selected = it; if (panel != "list") backToList() }
            )
        }
        Column(Modifier.weight(1f).fillMaxWidth().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = { selected = selected.minusDays(1); month = YearMonth.from(selected); if (panel != "list") backToList() }) { Text("<") }
                Text(selected.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy")), fontWeight = FontWeight.Bold)
                TextButton(onClick = { selected = selected.plusDays(1); month = YearMonth.from(selected); if (panel != "list") backToList() }) { Text(">") }
            }
            when {
                !folderOk -> Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a journal folder in Tools before adding or reading entries.")
                    Button(onClick = { screen = "tools" }) { Text("Open Tools") }
                }
                panel == "new" -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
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
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (entries.isEmpty()) {
                        Text("No entries on this day.")
                    } else {
                        for (e in entries) {
                            Text(
                                summary(e),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openEntry = e; panel = "view" }
                                    .padding(vertical = 10.dp)
                            )
                        }
                    }
                    Button(onClick = { editText = ""; editMode = Mode.SECURE; editReplace = null; panel = "new" }) {
                        Text("Add entry")
                    }
                }
            }
        }
    }
}

/** Tools page: the journal folder and the key card. More tools arrive in a later stage. */
@Composable
fun ToolsPage(folderTick: Int, onFolderChosen: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { JournalStore.setTree(ctx, uri) }
            onFolderChosen()
        }
    }
    val label = remember(folderTick) { JournalStore.folderLabel(ctx) }
    val ok = remember(folderTick) { JournalStore.folderOk(ctx) }

    var cardTick by remember { mutableIntStateOf(0) }
    var cardBmp by remember { mutableStateOf<Bitmap?>(null) }
    var cardStatus by remember { mutableStateOf("") }
    val cardLoaded = remember(cardTick) { Session.card != null }
    val cardSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { u ->
        val b = cardBmp
        if (u != null && b != null) {
            cardStatus = try {
                ctx.contentResolver.openOutputStream(u)!!.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                "Key card saved. Keep it somewhere other than the journal folder."
            } catch (e: Exception) {
                "Save failed: ${e.message}"
            }
        }
    }
    val cardPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    runCatching { Cistercian.decodeCard(Cistercian.assemble(Scan.readChunksAuto(ctx, u)).symbols) }
                }
                r.onSuccess { Session.card = it; cardTick++; cardStatus = "Key card loaded into memory." }
                    .onFailure { cardStatus = it.message ?: "Could not read that key card" }
            }
        }
    }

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

        Text("Key card", fontWeight = FontWeight.Bold)
        Text("A second secret for Secure and Ultimate entries. It is kept in memory only, and forgotten when the journal locks.")
        Button(onClick = {
            val k = Cistercian.newCardKey()
            Session.card = k
            cardBmp = Cistercian.renderCard(Cistercian.encodeCard(k))
            cardTick++
            cardStatus = "New key card created. Save it now: it cannot be shown again."
        }) { Text("Create new key card") }
        Button(onClick = { cardPicker.launch("image/*") }) { Text("Load key card image or photo") }
        Button(enabled = cardLoaded, onClick = { Session.card = null; cardBmp = null; cardTick++; cardStatus = "Key card cleared from memory." }) {
            Text("Forget key card")
        }
        Text(if (cardLoaded) "A key card is in memory." else "No key card in memory.")
        val card = cardBmp
        if (card != null) {
            Image(card.asImageBitmap(), contentDescription = "Key card", modifier = Modifier.fillMaxWidth())
            Button(onClick = { cardSaver.launch("keycard_${System.currentTimeMillis()}.png") }) { Text("Save key card PNG") }
        }
        if (cardStatus.isNotEmpty()) Text(cardStatus)

        Text("The app passphrase, favorite passphrases, advanced options and help arrive in a later stage.")
    }
}
