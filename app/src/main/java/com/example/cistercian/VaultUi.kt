package com.example.cistercian

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Loads a key card from a picture, for the vault. Returns a function that opens the picture chooser. */
@Composable
private fun rememberCardPicker(onResult: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    runCatching { Cistercian.decodeCard(Cistercian.assemble(Scan.readChunksAuto(ctx, u)).symbols) }
                }
                r.onSuccess {
                    Session.card = it
                    KeyCardLog.record(ctx, it, "Loaded key card", "for the vault", true)
                    onResult("Key card loaded.")
                }.onFailure { onResult(it.message ?: "Could not read that key card") }
            }
        }
    }
    return { launcher.launch("image/*") }
}

/** The choice of protection (passphrase, key card, or both) with its fields, shared by creating and changing. */
private class ProtState {
    var mode by mutableIntStateOf(0)
    var pass by mutableStateOf("")
    var pass2 by mutableStateOf("")
    fun usesPass() = mode == 0 || mode == 2
    fun usesCard() = mode == 1 || mode == 2
    fun valid(cardLoaded: Boolean): Boolean =
        (!usesPass() || (pass.length >= 8 && pass == pass2)) && (!usesCard() || cardLoaded)
}

@Composable
private fun ProtectionFields(st: ProtState, onOpenTools: () -> Unit) {
    var cardLoaded by remember { mutableStateOf(Session.card != null) }
    var msg by remember { mutableStateOf("") }
    val pick = rememberCardPicker { msg = it; cardLoaded = Session.card != null }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((i, name) in listOf("Passphrase", "Key card", "Passphrase and key card").withIndex()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = st.mode == i, onClick = { st.mode = i })
                Text(name)
            }
        }
        if (st.usesPass()) {
            JournalPassField(st.pass, { st.pass = it }, "Vault passphrase (at least 8 characters)")
            JournalPassField(st.pass2, { st.pass2 = it }, "Repeat passphrase")
            if (st.pass.isNotEmpty()) Text("Strength: " + PasswordGen.label(st.pass))
        }
        if (st.usesCard()) {
            Text(if (cardLoaded) "A key card is loaded. The vault will need this card to open." else "No key card is loaded yet.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = pick) { Text("Load card") }
                Button(onClick = onOpenTools) { Text("Open Tools") }
            }
        }
        if (msg.isNotEmpty()) Text(msg)
        Text("There is no recovery: if the passphrase or key card is lost, the vault cannot be opened.", fontSize = 12.sp)
    }
}

@Composable
private fun CreateVaultForm(onOpenTools: () -> Unit, onCreated: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = remember { ProtState() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Create the password vault", fontWeight = FontWeight.Bold)
        Text(
            "The vault is one encrypted file in a hidden folder inside your journal folder. It has its own passphrase and/or key " +
                "card, separate from the app passphrase and from your entries."
        )
        ProtectionFields(st, onOpenTools)
        if (error.isNotEmpty()) Text(error)
        Button(enabled = !busy && st.valid(Session.card != null), onClick = {
            busy = true
            error = ""
            scope.launch {
                val r = VaultStore.create(ctx, if (st.usesPass()) st.pass else null, if (st.usesCard()) Session.card else null)
                busy = false
                if (r.isSuccess) onCreated() else error = r.exceptionOrNull()?.message ?: "Could not create the vault"
            }
        }) { Text(if (busy) "Creating..." else "Create vault") }
    }
}

@Composable
private fun UnlockVaultForm(flags: Int, onOpenTools: () -> Unit, onOpened: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val needPass = (flags and VaultStore.FLAG_PASS) != 0
    val needCard = (flags and VaultStore.FLAG_CARD) != 0
    var pass by remember { mutableStateOf("") }
    var cardLoaded by remember { mutableStateOf(Session.card != null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var confirmErase by remember { mutableStateOf(false) }
    val pick = rememberCardPicker { error = it; cardLoaded = Session.card != null }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("The vault is locked", fontWeight = FontWeight.Bold)
        if (needPass) JournalPassField(pass, { pass = it }, "Vault passphrase")
        if (needCard) {
            Text(if (cardLoaded) "A key card is loaded." else "This vault needs its key card.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = pick) { Text("Load card") }
                if (Bio.isStored(ctx, Bio.Slot.CARD) && Bio.available(ctx)) {
                    Button(onClick = {
                        Bio.load(ctx as androidx.fragment.app.FragmentActivity, Bio.Slot.CARD, "Unlock the key card", "Cancel") { key, err ->
                            if (key != null) {
                                Session.card = key
                                cardLoaded = true
                                error = "Key card loaded with fingerprint or face."
                            } else {
                                error = err ?: "Could not unlock the key card"
                            }
                        }
                    }) { Text("Fingerprint / face") }
                }
                Button(onClick = onOpenTools) { Text("Open Tools") }
            }
        }
        if (error.isNotEmpty()) Text(error)
        Button(enabled = !busy && (!needPass || pass.isNotEmpty()) && (!needCard || cardLoaded), onClick = {
            busy = true
            error = ""
            scope.launch {
                val r = VaultStore.unlock(ctx, if (needPass) pass else null, if (needCard) Session.card else null)
                busy = false
                pass = ""
                if (r.isSuccess) onOpened(r.getOrNull() ?: "") else error = r.exceptionOrNull()?.message ?: "Could not open the vault"
            }
        }) { Text(if (busy) "Opening..." else "Open vault") }
        VaultBiometricControl(unlocked = false, onOpened = { onOpened("Vault opened with biometrics.") })
        TextButton(onClick = { confirmErase = true }) { Text("Forgot it? Erase the vault") }
    }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Erase the vault?") },
            text = { Text("This permanently deletes the vault file and its backup copy, with everything stored in it. It cannot be undone, and there is no way to recover a vault without its passphrase or key card.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmErase = false
                    scope.launch { VaultStore.erase(ctx); onOpened("The vault was erased.") }
                }) { Text("Erase") }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun GeneratorDialog(onUse: (String) -> Unit, onCancel: () -> Unit) {
    var length by remember { mutableFloatStateOf(20f) }
    var upper by remember { mutableStateOf(true) }
    var lower by remember { mutableStateOf(true) }
    var digits by remember { mutableStateOf(true) }
    var symbols by remember { mutableStateOf(true) }
    var ambiguous by remember { mutableStateOf(true) }
    var nonce by remember { mutableIntStateOf(0) }
    val pw = remember(length, upper, lower, digits, symbols, ambiguous, nonce) {
        PasswordGen.generate(length.toInt(), upper, lower, digits, symbols, ambiguous) ?: ""
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Generate a password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (pw.isEmpty()) "Choose at least one kind of character." else pw, fontSize = 16.sp)
                if (pw.isNotEmpty()) Text("Strength: " + PasswordGen.label(pw))
                Text("Length: ${length.toInt()}")
                Slider(value = length, onValueChange = { length = it }, valueRange = 8f..64f)
                for ((label, st) in listOf("Capital letters" to 0, "Small letters" to 1, "Digits" to 2, "Symbols" to 3, "Leave out look-alikes (0 O 1 l I)" to 4)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val checked = when (st) { 0 -> upper; 1 -> lower; 2 -> digits; 3 -> symbols; else -> ambiguous }
                        Checkbox(checked = checked, onCheckedChange = {
                            when (st) { 0 -> upper = it; 1 -> lower = it; 2 -> digits = it; 3 -> symbols = it; else -> ambiguous = it }
                        })
                        Text(label)
                    }
                }
                TextButton(onClick = { nonce++ }) { Text("Another one") }
            }
        },
        confirmButton = { TextButton(enabled = pw.isNotEmpty(), onClick = { onUse(pw) }) { Text("Use this") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}

@Composable
private fun ItemEditor(item: VaultItem?, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(item?.type ?: VaultTypes.LOGIN) }
    var title by remember { mutableStateOf(item?.title ?: "") }
    var username by remember { mutableStateOf(item?.username ?: "") }
    var password by remember { mutableStateOf(item?.password ?: "") }
    var url by remember { mutableStateOf(item?.url ?: "") }
    var notes by remember { mutableStateOf(item?.notes ?: "") }
    var tags by remember { mutableStateOf(item?.tags ?: "") }
    var favorite by remember { mutableStateOf(item?.favorite ?: false) }
    var showPass by remember { mutableStateOf(false) }
    var gen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val fields = remember { mutableStateListOf<VaultField>().apply { addAll(item?.fields ?: emptyList()) } }
    val showField = remember { mutableStateListOf<Boolean>().apply { repeat(fields.size) { add(false) } } }

    fun toast(msg: String) = android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (item == null) "New item" else "Edit item", fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((t, label) in listOf(VaultTypes.LOGIN to "Login", VaultTypes.NOTE to "Secure note")) {
                if (type == t) Button(onClick = {}) { Text(label) } else OutlinedButton(onClick = { type = t }) { Text(label) }
            }
        }
        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (type == VaultTypes.LOGIN) {
            OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username or email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (username.isNotEmpty()) TextButton(onClick = { VaultClip.copy(ctx, "username", username); toast("Username copied") }) { Text("Copy username") }
            OutlinedTextField(
                value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true,
                visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            if (password.isNotEmpty()) Text("Strength: " + PasswordGen.label(password), fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { showPass = !showPass }) { Text(if (showPass) "Hide" else "Show") }
                TextButton(onClick = { gen = true }) { Text("Generate") }
                if (password.isNotEmpty()) TextButton(onClick = { VaultClip.copy(ctx, "password", password); toast("Password copied; the clipboard clears in 30 seconds") }) { Text("Copy") }
            }
            OutlinedTextField(
                value = url, onValueChange = { url = it }, label = { Text("Website address") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth()
            )
        }
        OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (comma separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Extra fields", fontWeight = FontWeight.Bold)
        for (i in fields.indices) {
            val f = fields[i]
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OutlinedTextField(value = f.label, onValueChange = { fields[i] = f.copy(label = it) }, label = { Text("Field name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = f.value, onValueChange = { fields[i] = f.copy(value = it) }, label = { Text("Value") }, singleLine = true,
                    visualTransformation = if (f.secret && !showField[i]) PasswordVisualTransformation() else VisualTransformation.None,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = f.secret, onCheckedChange = { fields[i] = f.copy(secret = it) })
                    Text("Hide value")
                    TextButton(onClick = { showField[i] = !showField[i] }) { Text(if (showField[i]) "Hide" else "Show") }
                    TextButton(onClick = { VaultClip.copy(ctx, f.label.ifBlank { "field" }, f.value); toast("Copied") }) { Text("Copy") }
                    TextButton(onClick = { fields.removeAt(i); showField.removeAt(i) }) { Text("Remove") }
                }
            }
        }
        TextButton(onClick = { fields.add(VaultField("", "", false)); showField.add(false) }) { Text("Add a field") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = favorite, onCheckedChange = { favorite = it })
            Text("Favorite (shown first)")
        }
        if (error.isNotEmpty()) Text(error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (title.isBlank()) {
                    error = "Give the item a title."
                } else {
                    val now = System.currentTimeMillis()
                    val saved = VaultItem(
                        id = item?.id ?: newVaultId(), type = type, title = title.trim(),
                        username = if (type == VaultTypes.LOGIN) username.trim() else "", password = if (type == VaultTypes.LOGIN) password else "",
                        url = if (type == VaultTypes.LOGIN) url.trim() else "", notes = notes, tags = tags.trim(),
                        fields = fields.filter { it.label.isNotBlank() || it.value.isNotBlank() }, favorite = favorite,
                        created = item?.created ?: now, modified = now
                    )
                    val idx = VaultSession.items.indexOfFirst { it.id == saved.id }
                    if (idx >= 0) VaultSession.items[idx] = saved else VaultSession.items.add(saved)
                    scope.launch {
                        val r = VaultStore.save(ctx)
                        if (r.isSuccess) onDone() else error = "Could not save: " + (r.exceptionOrNull()?.message ?: "unknown problem")
                    }
                }
            }) { Text("Save") }
            TextButton(onClick = onDone) { Text("Cancel") }
            if (item != null) TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
        }
    }
    if (gen) GeneratorDialog(onUse = { password = it; gen = false; showPass = true }, onCancel = { gen = false })
    if (confirmDelete && item != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this item?") },
            text = { Text("\"${item.title}\" is removed from the vault. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    VaultSession.items.removeAll { it.id == item.id }
                    scope.launch { VaultStore.save(ctx); onDone() }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun VaultList(onOpen: (VaultItem) -> Unit, onAdd: () -> Unit, onImport: () -> Unit, onExport: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val q = query.trim().lowercase()
    val all = VaultSession.items.toList()
    val shown = all.filter {
        q.isEmpty() || it.title.lowercase().contains(q) || it.username.lowercase().contains(q) || it.url.lowercase().contains(q) ||
            it.tags.lowercase().contains(q) || it.notes.lowercase().contains(q)
    }.sortedWith(compareByDescending<VaultItem> { it.favorite }.thenBy { it.title.lowercase() })
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, label = { Text("Search") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = onAdd, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { Text("Add") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("${all.size} item(s)" + if (q.isNotEmpty()) ", ${shown.size} match" else "", fontSize = 12.sp)
            Row {
                TextButton(onClick = onImport) { Text("Import") }
                TextButton(onClick = onExport) { Text("Export") }
            }
        }
        if (shown.isEmpty()) Text(if (all.isEmpty()) "The vault is empty. Tap Add to store your first login or note." else "Nothing matches.")
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(shown, key = { v -> v.id }) { item ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(item) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text((if (item.favorite) "* " else "") + item.title, fontWeight = FontWeight.Bold)
                        val sub = listOf(if (item.type == VaultTypes.NOTE) "Secure note" else item.username, item.url).filter { s -> s.isNotBlank() }.joinToString("  |  ")
                        if (sub.isNotEmpty()) Text(sub, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** The password vault: create it, unlock it, and keep logins and notes in it. */
@Composable
fun VaultScreen(onBack: () -> Unit, onOpenTools: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf("loading") }
    var flags by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<VaultItem?>(null) }
    var adding by remember { mutableStateOf(false) }
    var protect by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    val unlocked = VaultSession.unlocked

    LaunchedEffect(unlocked, status) {
        val p = withContext(Dispatchers.IO) {
            when {
                !JournalStore.folderOk(ctx) -> "nofolder"
                unlocked -> "list"
                VaultStore.exists(ctx) -> "locked"
                else -> "create"
            }
        }
        if (p == "locked") flags = withContext(Dispatchers.IO) { VaultStore.headerFlags(ctx) }
        phase = p
    }
    LaunchedEffect(status) {
        if (status.isNotEmpty()) {
            delay(5000)
            status = ""
        }
    }
    if (editing != null || adding || sub.isNotEmpty()) BackHandler { editing = null; adding = false; sub = "" }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("< Back") }
            Text("Password Vault", fontWeight = FontWeight.Bold)
            if (unlocked) {
                Row {
                    TextButton(onClick = { protect = true }) { Text("Protection") }
                    TextButton(onClick = { VaultSession.lock(); VaultClip.clearNow(ctx) }) { Text("Lock") }
                }
            } else {
                Text("")
            }
        }
        Frame(Modifier.weight(1f).fillMaxWidth()) {
            if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 12.sp)
            when {
                phase == "loading" -> Text("Loading...", Modifier.padding(12.dp))
                phase == "nofolder" -> Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a journal folder first. The vault is stored inside it.")
                    Button(onClick = onOpenTools) { Text("Open Tools") }
                }
                phase == "create" -> CreateVaultForm(onOpenTools = onOpenTools, onCreated = { status = "Vault created." })
                phase == "locked" -> UnlockVaultForm(flags, onOpenTools = onOpenTools, onOpened = { status = it })
                sub == "export" -> VaultExportPanel(onClose = { sub = "" })
                sub == "import" -> VaultImportPanel(onClose = { sub = "" }, onChanged = {})
                adding -> ItemEditor(null) { adding = false }
                editing != null -> ItemEditor(editing) { editing = null }
                else -> VaultList(onOpen = { editing = it }, onAdd = { adding = true }, onImport = { sub = "import" }, onExport = { sub = "export" })
            }
        }
    }
    if (protect) {
        val st = remember { ProtState() }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!busy) protect = false },
            title = { Text("Change the vault's protection") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VaultBiometricControl(unlocked = true, onOpened = {})
                    Text("Changing vault protection turns off biometric unlock. You can enable it again here.")
                    Text("Choose the new passphrase and/or key card.")
                    ProtectionFields(st, onOpenTools = { protect = false; onOpenTools() })
                    if (error.isNotEmpty()) Text(error)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && st.valid(Session.card != null), onClick = {
                    busy = true
                    scope.launch {
                        val r = VaultStore.changeProtection(ctx, if (st.usesPass()) st.pass else null, if (st.usesCard()) Session.card else null)
                        busy = false
                        if (r.isSuccess) { protect = false; status = "Protection changed." } else error = r.exceptionOrNull()?.message ?: "Could not change it"
                    }
                }) { Text(if (busy) "Working..." else "Change") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { protect = false }) { Text("Cancel") } }
        )
    }
}
