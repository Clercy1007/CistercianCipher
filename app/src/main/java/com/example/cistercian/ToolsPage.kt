package com.example.cistercian

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp))
}

@Composable
private fun ChangeAppPassDialog(onClose: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var new1 by remember { mutableStateOf("") }
    var new2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose(null) },
        title = { Text("Change app passphrase") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                JournalPassField(old, { old = it }, "Current passphrase")
                JournalPassField(new1, { new1 = it }, "New passphrase")
                JournalPassField(new2, { new2 = it }, "Repeat new passphrase")
                if (error.isNotEmpty()) Text(error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && old.isNotEmpty() && new1.isNotEmpty(),
                onClick = {
                    if (new1 != new2) {
                        error = "The new passphrases differ"
                    } else {
                        busy = true
                        error = ""
                        scope.launch {
                            val ok = withContext(Dispatchers.Default) {
                                val changed = AppLock.change(ctx, old, new1)
                                if (changed) {
                                    val snap = KeyCardLog.read(ctx)
                                    Labels.rekey(ctx, old, new1)
                                    KeyCardLog.write(ctx, snap)
                                    Bio.remove(ctx, Bio.Slot.COVER)
                                }
                                changed
                            }
                            busy = false
                            if (ok) onClose("App passphrase changed. Fingerprint or face unlock for the cover, if it was on, was turned off: turn it on again in Tools.") else error = "The current passphrase is wrong"
                        }
                    }
                }
            ) { Text("Change") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onClose(null) }) { Text("Cancel") } }
    )
}

@Composable
private fun FavoriteDialog(index: Int, current: Favorites.Slot?, onClose: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var label by remember { mutableStateOf(current?.label ?: "") }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onClose(false) },
        title = { Text("Favorite passphrase ${index + 1}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { if (it.length <= 12) label = it },
                    label = { Text("Short name (shown on the button)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                JournalPassField(pass, { pass = it }, "Passphrase")
                JournalPassField(pass2, { pass2 = it }, "Repeat passphrase")
                if (error.isNotEmpty()) Text(error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = pass.isNotEmpty(),
                onClick = {
                    if (pass != pass2) {
                        error = "Passphrases differ"
                    } else {
                        runCatching { Favorites.set(ctx, index, label.ifBlank { "Favorite ${index + 1}" }, pass) }
                            .onSuccess { onClose(true) }
                            .onFailure { error = "Could not store it: ${it.message}" }
                    }
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { onClose(false) }) { Text("Cancel") } }
    )
}

/** Tools: journal folder, app passphrase, favorite passphrases, key card, advanced options and help. */
@Composable
fun ToolsPage(folderTick: Int, onFolderChosen: () -> Unit, onBack: () -> Unit, onHelp: () -> Unit) {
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

    var changeDialog by remember { mutableStateOf(false) }
    var pickFor by remember { mutableIntStateOf(-1) }
    var appPassStatus by remember { mutableStateOf("") }
    var favTick by remember { mutableIntStateOf(0) }
    var favEdit by remember { mutableStateOf(-1) }
    val favs = remember(favTick) { Favorites.all(ctx) }
    var advOpen by remember { mutableStateOf(false) }
    var advFiles by remember { mutableStateOf(Settings.advFiles(ctx)) }
    var advShares by remember { mutableStateOf(Settings.advShares(ctx)) }

    var cardTick by remember { mutableIntStateOf(0) }
    var cardBmp by remember { mutableStateOf<Bitmap?>(null) }
    var cardStatus by remember { mutableStateOf("") }
    var bioTick by remember { mutableIntStateOf(0) }
    var cardName by remember { mutableStateOf("") }
    var favStatus by remember { mutableStateOf("") }
    var favImport by remember { mutableStateOf<List<PasswordFile.Item>?>(null) }
    var cardLogOpen by remember { mutableStateOf(false) }
    var bioTestOpen by remember { mutableStateOf(false) }
    var bioStatus by remember { mutableStateOf("") }
    val bioOk = remember(bioTick) { Bio.available(ctx) }
    val cardLoaded = remember(cardTick) { Session.card != null }
    val cardSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { u ->
        val b = cardBmp
        if (u != null && b != null) {
            cardStatus = try {
                ctx.contentResolver.openOutputStream(u)!!.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                Session.card?.let { k -> KeyCardLog.setName(ctx, k, cardName); KeyCardLog.record(ctx, k, "Saved key card image", "chosen place", true) }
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
                r.onSuccess {
                    Session.card = it
                    cardTick++
                    KeyCardLog.record(ctx, it, "Loaded key card", "from an image", true)
                    cardStatus = "Key card loaded into memory" + (KeyCardLog.nameOf(ctx, it)?.let { n -> " (\"$n\")" } ?: "") + "."
                }
                    .onFailure { cardStatus = it.message ?: "Could not read that key card" }
            }
        }
    }

    var setStatus by remember { mutableStateOf("") }
    var debugAsk by remember { mutableStateOf(false) }
    val settingsSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        val card = Session.card
        if (u != null && card != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        val data = SettingsFile.seal(card, Settings.exportJson(ctx))
                        ctx.contentResolver.openOutputStream(u)!!.use { it.write(data) }
                    }
                }
                setStatus = if (r.isSuccess) "Settings saved. Keep the key card: it is needed to open this file." else "Save failed: ${r.exceptionOrNull()?.message}"
            }
        }
    }
    val settingsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        val card = Session.card
        if (u != null) {
            if (card == null) {
                setStatus = "Load the key card first (Key Card tab)."
            } else {
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            val data = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }
                            Settings.importJson(ctx, SettingsFile.open(card, data))
                        }
                    }
                    setStatus = if (r.isSuccess) {
                        advFiles = Settings.advFiles(ctx)
                        advShares = Settings.advShares(ctx)
                        "Imported ${r.getOrNull()} settings."
                    } else {
                        r.exceptionOrNull()?.message ?: "Import failed"
                    }
                }
            }
        }
    }

    val favSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        val card = Session.card
        if (u != null && card != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        val items = Favorites.all(ctx).mapIndexedNotNull { i, s ->
                            if (s == null) null else PasswordFile.Item(PasswordFile.TYPE_FAVORITE, i, s.label, s.pass)
                        }
                        require(items.isNotEmpty()) { "There are no favorite passphrases to export" }
                        ctx.contentResolver.openOutputStream(u)!!.use { it.write(PasswordFile.seal(card, items)) }
                        items.size
                    }
                }
                KeyCardLog.record(ctx, card, "Exported favorite passphrases", "password archive file", r.isSuccess, r.exceptionOrNull()?.message ?: "")
                favStatus = if (r.isSuccess) "Exported ${r.getOrNull()} favorite passphrase(s). The file needs this key card to open." else (r.exceptionOrNull()?.message ?: "Export failed")
            }
        }
    }
    val favPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        val card = Session.card
        if (u != null && card != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        val data = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }
                        PasswordFile.open(card, data).filter { it.type == PasswordFile.TYPE_FAVORITE }.sortedBy { it.slot }
                    }
                }
                KeyCardLog.record(ctx, card, "Opened password archive file", "favorite passphrases", r.isSuccess, r.exceptionOrNull()?.message ?: "")
                val items = r.getOrNull()
                if (items == null) favStatus = r.exceptionOrNull()?.message ?: "Import failed"
                else if (items.isEmpty()) favStatus = "That file has no favorite passphrases."
                else favImport = items
            }
        }
    }

    val tabs = listOf("General", "Passphrases", "Key Card", "Keys", "Titles", "Video", "Advanced")
    var tab by remember { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Button(onClick = onBack) { Text("Back") }
            Button(onClick = onHelp) { Text("Help") }
        }
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        Frame(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (tab) {
                    0 -> {
                        Text("Journal Folder", fontWeight = FontWeight.Bold)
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
                        SectionTitle("Colors")
                        for ((idx, name) in listOf(0 to "Main color", 1 to "Secondary color", 2 to "Background color", 3 to "Font color")) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(name, Modifier.weight(1f))
                                androidx.compose.foundation.layout.Box(
                                    Modifier
                                        .padding(end = 8.dp)
                                        .size(28.dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(when (idx) { 0 -> MaterialTheme.colorScheme.primary; 1 -> MaterialTheme.colorScheme.secondary; 2 -> MaterialTheme.colorScheme.background; else -> MaterialTheme.colorScheme.onBackground })
                                        .border(1.dp, androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f), androidx.compose.foundation.shape.CircleShape)
                                )
                                TextButton(onClick = { pickFor = idx }) { Text("Change") }
                            }
                        }
                        Text("The main color is for the main buttons, the secondary color tints the frames and lighter buttons, and the background and font colors are applied on top of the chosen theme. Text on the main and secondary colors adjusts to stay readable; the font color, if you set one, is used everywhere else.")
                        TextButton(onClick = { Settings.resetColors(ctx) }) { Text("Reset colors") }
                        SectionTitle("Appearance")
                        for ((v, name) in Settings.THEME_NAMES.withIndex()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(
                                    selected = Settings.themeMode == v,
                                    onClick = { Settings.setTheme(ctx, v) }
                                )
                                Text(name)
                            }
                        }
                        SectionTitle("Auto-lock")
                        for ((li, pair) in Settings.LOCK_OPTIONS.withIndex()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(
                                    selected = Settings.lockOption == li,
                                    onClick = { Settings.setLockOption(ctx, li) }
                                )
                                Text(pair.first)
                            }
                        }
                        Text(
                            "How long the journal stays open after you leave the app. Choosing a file or picture, sharing, and other " +
                                "screens the app opens itself never lock it for at least 5 minutes, so you are not asked again in the middle " +
                                "of a task. The Lock button always locks at once, and recent-app previews stay blank."
                        )
                    }
                    1 -> {
                        Text("App Passphrase", fontWeight = FontWeight.Bold)
                        Text("The passphrase that opens the journal from the cover. It only locks the app; each entry has its own passphrase.")
                        Button(onClick = { changeDialog = true }) { Text("Change app passphrase") }
                        if (appPassStatus.isNotEmpty()) Text(appPassStatus)

                        SectionTitle("Fingerprint or Face Unlock")
                        val coverBio = remember(bioTick) { Bio.isStored(ctx, Bio.Slot.COVER) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = coverBio,
                                enabled = bioOk || coverBio,
                                onCheckedChange = { on ->
                                    if (on) {
                                        val k = Session.labelKey
                                        if (k == null) {
                                            bioStatus = "Lock the journal and open it with the passphrase first."
                                        } else {
                                            Bio.store(ctx as androidx.fragment.app.FragmentActivity, Bio.Slot.COVER, k.copyOf(), "Turn on fingerprint or face unlock") { err ->
                                                bioStatus = err ?: "Fingerprint or face unlock is on for the cover."
                                                bioTick++
                                            }
                                        }
                                    } else {
                                        Bio.remove(ctx, Bio.Slot.COVER)
                                        bioTick++
                                        bioStatus = "Fingerprint or face unlock is off. The passphrase always works."
                                    }
                                }
                            )
                            Text("Open the cover with fingerprint or face", Modifier.weight(1f))
                        }
                        Text(
                            if (bioOk) {
                                "Touching the shield asks for a scan first, with a button to use the passphrase instead. Only strong " +
                                    "biometrics qualify: every fingerprint sensor, and face unlock only on phones that class it as strong. " +
                                    "Adding or removing a fingerprint or face, or changing the app passphrase, turns this off."
                            } else {
                                "No strong fingerprint or face unlock is set up on this phone, so this is unavailable."
                            }
                        )
                        if (bioStatus.isNotEmpty()) Text(bioStatus)
                        TextButton(onClick = { bioTestOpen = true }) { Text("Run fingerprint and face self-test") }

                        SectionTitle("Favorite Passphrases")
                        Text(
                            "Three standard passphrases for Word Cipher and Letter Cipher entries, offered as buttons when you save or open one. " +
                                "They are stored encrypted by the Android key store on this device, and are never offered for Secure or Ultimate."
                        )
                        for (i in 0 until Favorites.SLOTS) {
                            val s = favs[i]
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if (s != null) "${i + 1}: ${s.label}" else "${i + 1}: empty", Modifier.weight(1f))
                                TextButton(onClick = { favEdit = i }) { Text(if (s != null) "Change" else "Set") }
                                if (s != null) TextButton(onClick = { Favorites.clear(ctx, i); favTick++ }) { Text("Clear") }
                            }
                        }
                        Text(
                            "Export saves the favorites to a file encrypted with the key card in memory; import reads such a file back. " +
                                "The passphrases are inside the file, so keep it and the key card apart."
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (Session.card == null) favStatus = "Load or create a key card first (Key Card tab)."
                                else favSaver.launch("favorite_passphrases.cjp")
                            }) { Text("Export favorites") }
                            Button(onClick = {
                                if (Session.card == null) favStatus = "Load the key card first (Key Card tab)."
                                else favPicker.launch(arrayOf("*/*"))
                            }) { Text("Import favorites") }
                        }
                        if (favStatus.isNotEmpty()) Text(favStatus)
                    }
                    2 -> {
                        Text("Key Card", fontWeight = FontWeight.Bold)
                        Text("A second secret for Secure and Ultimate entries. It is kept in memory only, and forgotten when the journal locks.")
                        androidx.compose.material3.OutlinedTextField(
                            value = cardName, onValueChange = { cardName = it.take(40) },
                            label = { Text("Key card name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                        Text("The name is used for the saved file and in the key card history. It is not written into the card itself.")
                        Button(onClick = {
                            val k = Cistercian.newCardKey()
                            Session.card = k
                            KeyCardLog.setName(ctx, k, cardName)
                            KeyCardLog.record(ctx, k, "Created key card", cardName.ifBlank { "unnamed" }, true)
                            cardBmp = Cistercian.renderCard(Cistercian.encodeCard(k))
                            cardTick++
                            cardStatus = "New key card created. Save it now: it cannot be shown again."
                        }) { Text("Create new key card") }
                        Button(onClick = { cardPicker.launch("image/*") }) { Text("Load key card image or photo") }
                        Button(enabled = cardLoaded, onClick = { Session.card = null; cardBmp = null; cardTick++; cardStatus = "Key card cleared from memory." }) {
                            Text("Forget key card")
                        }
                        Text(if (cardLoaded) "A key card is in memory." else "No key card in memory.")

                        SectionTitle("Fingerprint or Face Key")
                        val cardBio = remember(bioTick) { Bio.isStored(ctx, Bio.Slot.CARD) }
                        Text(
                            if (cardBio) "The key card is kept on this phone behind your fingerprint or face." else
                                "The key card is not kept on this phone. Keeping it lets a scan act as the key for Secure and Ultimate entries."
                        )
                        Button(enabled = cardLoaded && bioOk, onClick = {
                            val k = Session.card
                            if (k != null) {
                                Bio.store(ctx as androidx.fragment.app.FragmentActivity, Bio.Slot.CARD, k.copyOf(), "Keep the key card on this phone") { err ->
                                    cardStatus = err ?: "The key card is now kept behind your fingerprint or face."
                                    bioTick++
                                }
                            }
                        }) { Text("Keep loaded key card behind a scan") }
                        Button(enabled = cardBio && bioOk, onClick = {
                            Bio.load(ctx as androidx.fragment.app.FragmentActivity, Bio.Slot.CARD, "Unlock the key card", "Cancel") { key, err ->
                                if (key != null) {
                                    Session.card = key
                                    cardTick++
                                    cardStatus = "Key card loaded with fingerprint or face."
                                } else {
                                    cardStatus = err ?: "Could not unlock the key card"
                                    bioTick++
                                }
                            }
                        }) { Text("Load key card with a scan") }
                        Button(enabled = cardBio, onClick = {
                            Bio.remove(ctx, Bio.Slot.CARD)
                            bioTick++
                            cardStatus = "The stored key card was removed from this phone."
                        }) { Text("Remove key card from this phone") }
                        Text(
                            "Keep the saved key card image as your backup. The stored copy is erased if fingerprints or faces change, " +
                                "or the phone is reset, and it never leaves this phone."
                        )
                        Button(enabled = cardLoaded, onClick = {
                            cardBmp = Session.card?.let { Cistercian.renderCard(Cistercian.encodeCard(it)) }
                        }) { Text("Show loaded key card") }
                        Button(enabled = cardLoaded, onClick = {
                            scope.launch {
                                val k = Session.card
                                val r = withContext(Dispatchers.IO) {
                                    runCatching {
                                        requireNotNull(k) { "No key card is loaded" }
                                        val dir = JournalStore.keyCardDir(ctx, true) ?: error("Choose the journal folder first (General tab)")
                                        val bmp = Cistercian.renderCard(Cistercian.encodeCard(k))
                                        val base = cardName.trim().ifBlank { "keycard" }.replace(Regex("[^A-Za-z0-9 _-]"), "_")
                                        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date())
                                        val fname = base + "_" + stamp + ".png"
                                        val f = dir.createFile("image/png", fname) ?: error("Cannot create the file")
                                        ctx.contentResolver.openOutputStream(f.uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                        fname
                                    }
                                }
                                val k2 = Session.card
                                if (r.isSuccess && k2 != null) {
                                    KeyCardLog.setName(ctx, k2, cardName)
                                    KeyCardLog.record(ctx, k2, "Saved key card image", "KeyCards/" + r.getOrNull(), true)
                                }
                                cardStatus = if (r.isSuccess) "Saved as KeyCards/${r.getOrNull()} in the journal folder." else "Save failed: ${r.exceptionOrNull()?.message}"
                            }
                        }) { Text("Save loaded card to the KeyCards folder") }
                        Text(
                            "The KeyCards folder is inside your journal folder, next to the entries. Anyone who can open that folder gets the " +
                                "cards and the entries together, so a card kept there adds no protection against them. It is mainly handy " +
                                "for moving cards between your own devices."
                        )
                        Button(onClick = { cardLogOpen = true }) { Text("Key card history") }
                        val card = cardBmp
                        if (card != null) {
                            Image(card.asImageBitmap(), contentDescription = "Key card", modifier = Modifier.fillMaxWidth())
                            Button(onClick = { cardSaver.launch(cardName.trim().ifBlank { "keycard" }.replace(Regex("[^A-Za-z0-9 _-]"), "_") + "_" + System.currentTimeMillis() + ".png") }) { Text("Save key card PNG") }
                        }
                        if (cardStatus.isNotEmpty()) Text(cardStatus)
                    }
                    3 -> KeysTab()
                    4 -> LabelsTab()
                    5 -> {
                        Text("Video Logs", fontWeight = FontWeight.Bold)
                        SectionTitle("Background quality")
                        val qDesc = listOf(
                            "Fast: smallest files and quickest",
                            "Good: sharper edges, clearer video (recommended)",
                            "High: crisper edges still, larger files",
                            "Maximum: re-checks every frame, largest files, slowest"
                        )
                        for ((qi, name) in VideoBackground.QUALITY_NAMES.withIndex()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(
                                    selected = Settings.bgQuality == qi,
                                    onClick = { Settings.setBgQuality(ctx, qi) }
                                )
                                Text(qDesc[qi])
                            }
                        }
                        Text(
                            "Higher quality uses a higher video bitrate (3, 5, 8 or 10 megabits per second, roughly 22 to 75 MB a minute) " +
                                "and finer edge work. After each save a one-line report shows which masks were used and how long it took."
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = Settings.progressive, onCheckedChange = { Settings.setProgressive(ctx, it) })
                            Text("Progressive quality steps", Modifier.weight(1f))
                        }
                        Text(
                            "On: a quick Fast version is saved first, then improved one step at a time up to the quality chosen above, each " +
                                "step replacing the last. A button appears while it works to keep the current version and skip the rest. " +
                                "Off: one pass at the chosen quality. The total time is longer than a single pass at the top quality."
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = Settings.keepOriginal, onCheckedChange = { Settings.setKeepOriginal(ctx, it) })
                            Text("Keep the original recording too", Modifier.weight(1f))
                        }
                        Text(
                            "When you record with a background chosen, the video is saved with the new background. With this on, the " +
                                "unedited recording is also saved (encrypted), so you can try other backgrounds later. Turn it off for the " +
                                "most private option: only the version with the replaced background is kept, and the original is wiped " +
                                "once the replacement has succeeded. If a replacement fails, the original is kept so nothing is lost."
                        )
                        Text(
                            "Replacing the background re-processes every frame after you save, so it takes time: much longer for long videos, " +
                                "and slower on older phones. Keep the app open and unlocked while it works."
                        )
                    }
                    else -> {
                        Text("Advanced Options", fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = advFiles, onCheckedChange = { advFiles = it; Settings.setAdvFiles(ctx, it) })
                            Text("Allow a file as the entry (Secure and Ultimate)", Modifier.weight(1f))
                        }
                        Text("Adds a Text / File choice to new entries. The file is compressed, encrypted and turned into cipher images, like a long message.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = advShares, onCheckedChange = { advShares = it; Settings.setAdvShares(ctx, it) })
                            Text("Allow random shares (Secure and Ultimate)", Modifier.weight(1f))
                        }
                        Text(
                            "Adds a shares control (1 to 6) to new entries. Every share is needed to read the entry, and each one alone " +
                                "reveals nothing. Keep each share in a different place; losing one loses the entry."
                        )

                        SectionTitle("Default Mode for New Entries")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (m in MODE_ORDER) {
                                val pad = androidx.compose.foundation.layout.PaddingValues(2.dp)
                                if (m == Settings.defaultMode) {
                                    Button(onClick = {}, modifier = Modifier.weight(1f), contentPadding = pad) {
                                        Text(m.label(), fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                } else {
                                    OutlinedButton(onClick = { Settings.setDefaultMode(ctx, m) }, modifier = Modifier.weight(1f), contentPadding = pad) {
                                        Text(m.label(), fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                }
                            }
                        }
                        Text("New entries start in this mode, and its button is shown first. The others keep the order Word Cipher, Letter Cipher, Secure, Ultimate.")

                        SectionTitle("Settings Backup")
                        Text(
                            "Saves every option in Tools (theme, colors, auto-lock, video options, default mode and the switches above) to a " +
                                "file encrypted with the key card that is in memory. Passphrases, favorites, titles, entries, the key card " +
                                "and fingerprint keys are never included. Importing needs the same key card."
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (Session.card == null) setStatus = "Load or create a key card first (Key Card tab)."
                                else settingsSaver.launch("journal_settings.cjs")
                            }) { Text("Export settings") }
                            Button(onClick = {
                                if (Session.card == null) setStatus = "Load the key card first (Key Card tab)."
                                else settingsPicker.launch(arrayOf("*/*"))
                            }) { Text("Import settings") }
                        }
                        if (setStatus.isNotEmpty()) Text(setStatus)

                        SectionTitle("Debug Mode")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = DebugMode.on, onCheckedChange = { if (it) debugAsk = true else DebugMode.disable() })
                            Text("Debug mode until the app restarts", Modifier.weight(1f))
                        }
                        Text(
                            "Allows screenshots and screen recording, and stops the journal from locking when you leave the app. " +
                                "Turning it on asks for the app passphrase or a fingerprint or face scan. It switches itself off whenever " +
                                "the app restarts, and a red DEBUG MODE label shows while it is on."
                        )
                    }
                }
            }
        }
    }

    if (pickFor >= 0) {
        ColorPickerDialog(
            title = when (pickFor) { 0 -> "Main color"; 1 -> "Secondary color"; 2 -> "Background color"; else -> "Font color" },
            initial = when (pickFor) {
                0 -> MaterialTheme.colorScheme.primary
                1 -> MaterialTheme.colorScheme.secondary
                2 -> MaterialTheme.colorScheme.background
                else -> MaterialTheme.colorScheme.onBackground
            },
            onPick = { c ->
                when (pickFor) {
                    0 -> Settings.setMainColor(ctx, c.toArgb())
                    1 -> Settings.setAccentColor(ctx, c.toArgb())
                    2 -> Settings.setThemeBg(ctx, c.toArgb())
                    else -> Settings.setThemeFont(ctx, c.toArgb())
                }
                pickFor = -1
            },
            onCancel = { pickFor = -1 }
        )
    }
    val fi = favImport
    if (fi != null) {
        AlertDialog(
            onDismissRequest = { favImport = null },
            title = { Text("Import favorite passphrases?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("These replace the favorite slots, in order:")
                    for ((n, it) in fi.take(Favorites.SLOTS).withIndex()) Text("${n + 1}: ${it.label}")
                    if (fi.size > Favorites.SLOTS) Text("Only the first ${Favorites.SLOTS} fit; the rest are ignored.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    var done = 0
                    for ((n, it) in fi.take(Favorites.SLOTS).withIndex()) {
                        runCatching { Favorites.set(ctx, n, it.label.take(12).ifBlank { "Favorite ${n + 1}" }, it.secret) }.onSuccess { done++ }
                    }
                    favTick++
                    favStatus = "Imported $done favorite passphrase(s)."
                    favImport = null
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { favImport = null }) { Text("Cancel") } }
        )
    }
    if (cardLogOpen) KeyCardLogDialog { cardLogOpen = false }
    if (debugAsk) DebugEnableDialog { ok -> debugAsk = false; if (ok) DebugMode.enable() }
    if (bioTestOpen) BioTestDialog { bioTestOpen = false; bioTick++ }
    if (changeDialog) {
        ChangeAppPassDialog { msg ->
            changeDialog = false
            if (msg != null) appPassStatus = msg
        }
    }
    if (favEdit >= 0) {
        FavoriteDialog(favEdit, favs[favEdit]) { saved ->
            favEdit = -1
            if (saved) favTick++
        }
    }
}
