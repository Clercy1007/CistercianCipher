package com.example.cistercian

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())

/** Saves a copy of the vault: an encrypted file (recommended), or a plain CSV for other password managers. */
@Composable
fun VaultExportPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var csv by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var withCard by remember { mutableStateOf(false) }
    var understand by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val count = VaultSession.items.size
    val cardLoaded = Session.card != null

    val encSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        if (u != null) {
            val p = pass.ifEmpty { null }
            val c = if (withCard) Session.card else null
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    runCatching {
                        val data = VaultExport.seal(VaultSession.items.toList(), p, c)
                        ctx.contentResolver.openOutputStream(u)!!.use { it.write(data) }
                    }
                }
                KeyCardLog.record(ctx, c, "Exported password vault", "encrypted file", r.isSuccess, r.exceptionOrNull()?.message ?: "")
                status = if (r.isSuccess) "Saved $count item(s). The file needs its passphrase${if (c != null) " and key card" else ""} to open." else "Save failed: ${r.exceptionOrNull()?.message}"
            }
        }
    }
    val csvSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching { ctx.contentResolver.openOutputStream(u)!!.use { it.write(VaultCsv.write(VaultSession.items.toList()).toByteArray(Charsets.UTF_8)) } }
                }
                status = if (r.isSuccess) "Saved $count item(s) as a plain CSV. It is not encrypted: delete it as soon as you have imported it." else "Save failed: ${r.exceptionOrNull()?.message}"
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Export the vault", fontWeight = FontWeight.Bold)
        Text("$count item(s) in the vault.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = !csv, onClick = { csv = false })
            Text("Encrypted vault file (recommended)")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = csv, onClick = { csv = true })
            Text("Readable CSV, for other password managers")
        }
        if (!csv) {
            Text("The file is encrypted under a passphrase you choose now, which can differ from the vault's own. Import it again here, on this or another phone.")
            JournalPassField(pass, { pass = it }, "Passphrase for the file (at least 8 characters)")
            JournalPassField(pass2, { pass2 = it }, "Repeat passphrase")
            if (pass.isNotEmpty()) Text("Strength: " + PasswordGen.label(pass), fontSize = 12.sp)
            if (cardLoaded) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = withCard, onCheckedChange = { withCard = it })
                    Text("Also require the loaded key card")
                }
            }
            Button(
                enabled = count > 0 && pass.length >= 8 && pass == pass2,
                onClick = { encSaver.launch("vault_export_${stamp()}.cje") }
            ) { Text("Choose where to save") }
        } else {
            Text(
                "A CSV holds every password as plain text. Anyone who can open the file can read all of them, and copies can linger in " +
                    "backups and cloud sync. Use it only to move passwords into another manager, then delete it."
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = understand, onCheckedChange = { understand = it })
                Text("I understand the file is not encrypted")
            }
            Button(enabled = count > 0 && understand, onClick = { csvSaver.launch("vault_export_${stamp()}.csv") }) { Text("Choose where to save") }
        }
        if (status.isNotEmpty()) Text(status)
        TextButton(onClick = onClose) { Text("Done") }
    }
}

/** Reads an exported vault file or a CSV from another password manager and merges it into the open vault. */
@Composable
fun VaultImportPanel(onClose: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var encrypted by remember { mutableStateOf<ByteArray?>(null) }
    var pass by remember { mutableStateOf("") }
    var cardLoaded by remember { mutableStateOf(Session.card != null) }
    var parsed by remember { mutableStateOf<List<VaultItem>?>(null) }
    var source by remember { mutableStateOf("") }
    var fileUri by remember { mutableStateOf<Uri?>(null) }
    var plainFile by remember { mutableStateOf(false) }
    var skipDup by remember { mutableStateOf(true) }
    var imported by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            busy = true
            status = ""
            encrypted = null
            parsed = null
            imported = false
            scope.launch {
                val r = withContext(Dispatchers.IO) {
                    runCatching {
                        val (_, size) = Attachments.describe(ctx, u)
                        require(size < 0 || size <= 25_000_000) { "That file is too large" }
                        val bytes = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }
                        if (VaultExport.isExport(bytes)) {
                            Pair(bytes, null as List<VaultItem>?)
                        } else {
                            Pair(null as ByteArray?, VaultCsv.parse(String(bytes, Charsets.UTF_8)))
                        }
                    }
                }
                busy = false
                val v = r.getOrNull()
                if (v == null) {
                    status = r.exceptionOrNull()?.message ?: "Could not read that file"
                } else {
                    fileUri = u
                    if (v.first != null) {
                        encrypted = v.first
                        plainFile = false
                        source = "an exported vault file"
                    } else {
                        parsed = v.second
                        plainFile = true
                        source = "a CSV file"
                    }
                }
            }
        }
    }
    val cardPick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    runCatching { Cistercian.decodeCard(Cistercian.assemble(Scan.readChunksAuto(ctx, u)).symbols) }
                }
                r.onSuccess { Session.card = it; cardLoaded = true; status = "Key card loaded." }.onFailure { status = it.message ?: "Could not read that key card" }
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Import into the vault", fontWeight = FontWeight.Bold)
        Text(
            "Choose an exported vault file, or a CSV from Chrome, Edge, Firefox, Bitwarden, 1Password, LastPass, KeePass or similar. " +
                "Items are added to the vault; nothing in it is removed."
        )
        val enc = encrypted
        val items = parsed
        if (enc == null && items == null) {
            Button(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text(if (busy) "Reading..." else "Choose a file") }
            Button(enabled = !busy, onClick = {
                val favs = Favorites.all(ctx).filterNotNull()
                if (favs.isEmpty()) {
                    status = "There are no favorite passphrases to add."
                } else {
                    val now = System.currentTimeMillis()
                    parsed = favs.map {
                        VaultItem(newVaultId(), VaultTypes.LOGIN, "Favorite passphrase: " + it.label, "", it.pass, "", "", "passphrase", emptyList(), false, now, now)
                    }
                    source = "your favorite passphrases"
                    plainFile = false
                    fileUri = null
                }
            }) { Text("Add my favorite passphrases") }
        }
        if (enc != null) {
            val flags = VaultExport.flags(enc)
            val needPass = (flags and VaultStore.FLAG_PASS) != 0
            val needCard = (flags and VaultStore.FLAG_CARD) != 0
            Text("This is an encrypted vault export.")
            if (needPass) JournalPassField(pass, { pass = it }, "Passphrase of the file")
            if (needCard) {
                Text(if (cardLoaded) "A key card is loaded." else "The file also needs its key card.")
                Button(onClick = { cardPick.launch("image/*") }) { Text("Load card") }
            }
            Button(enabled = !busy && (!needPass || pass.isNotEmpty()) && (!needCard || cardLoaded), onClick = {
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.Default) {
                        runCatching { VaultExport.open(enc, if (needPass) pass else null, if (needCard) Session.card else null) }
                    }
                    KeyCardLog.record(ctx, if (needCard) Session.card else null, "Opened vault export", "encrypted file", r.isSuccess, r.exceptionOrNull()?.message ?: "")
                    busy = false
                    pass = ""
                    r.onSuccess { parsed = it; encrypted = null }.onFailure { status = it.message ?: "Could not open the file" }
                }
            }) { Text(if (busy) "Opening..." else "Open the file") }
        }
        if (items != null && !imported) {
            val dups = VaultCsv.countDuplicates(items)
            Text("Found ${items.size} item(s) in $source; $dups already in the vault.", fontWeight = FontWeight.Bold)
            for (i in items.take(6)) Text("- " + i.title + if (i.username.isNotBlank()) " (" + i.username + ")" else "", fontSize = 12.sp)
            if (items.size > 6) Text("... and ${items.size - 6} more", fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = skipDup, onCheckedChange = { skipDup = it })
                Text("Skip items that are already in the vault")
            }
            Button(enabled = !busy, onClick = {
                val (added, skipped) = VaultCsv.merge(items, skipDup)
                busy = true
                scope.launch {
                    val r = VaultStore.save(ctx)
                    busy = false
                    imported = true
                    status = if (r.isSuccess) "Imported $added item(s)" + (if (skipped > 0) ", skipped $skipped already there" else "") + "." else "Could not save the vault: ${r.exceptionOrNull()?.message}"
                    onChanged()
                }
            }) { Text("Import") }
        }
        if (imported && plainFile && fileUri != null) {
            Text("The CSV file you imported from is not encrypted. Delete it now.", fontSize = 12.sp)
            Button(onClick = {
                val u = fileUri
                val ok = u != null && runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, u) }.getOrDefault(false)
                status = if (ok) "The CSV file was deleted." else "Could not delete it from here. Delete it yourself in your file manager."
                fileUri = null
            }) { Text("Delete the CSV file") }
        }
        if (status.isNotEmpty()) Text(status)
        TextButton(onClick = onClose) { Text("Done") }
    }
}
