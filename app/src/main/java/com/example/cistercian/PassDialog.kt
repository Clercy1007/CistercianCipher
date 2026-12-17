package com.example.cistercian

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Asks for the passphrase when encoding or decoding, with the key card options for Secure and Ultimate. */
@Composable
fun PassphraseDialog(
    title: String,
    encoding: Boolean,
    mode: Mode,
    requireText: Boolean = false,
    onOpenTools: () -> Unit,
    onCancel: () -> Unit,
    onDone: (pass: String, useCard: Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val lowMode = mode == Mode.VISIBLE || mode == Mode.PUZZLE
    val optional = lowMode && !requireText
    val usesCard = !lowMode
    var pass by remember { mutableStateOf(Session.remembered ?: "") }
    var pass2 by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(Session.remembered != null) }
    var useCard by remember { mutableStateOf(!encoding && Session.card != null) }
    var cardTick by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    val cardLoaded = remember(cardTick) { Session.card != null }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    runCatching { Cistercian.decodeCard(Cistercian.assemble(Scan.readChunksAuto(ctx, u)).symbols) }
                }
                r.onSuccess {
                    Session.card = it
                    cardTick++
                    KeyCardLog.record(ctx, it, "Loaded key card", "from an image", true)
                    msg = "Key card loaded" + (KeyCardLog.nameOf(ctx, it)?.let { n -> " (\"$n\")" } ?: "") + "."
                }
                    .onFailure { msg = it.message ?: "Could not read that key card" }
            }
        }
    }
    val favs = remember { if (lowMode && !requireText) Favorites.all(ctx).filterNotNull() else emptyList() }
    val needRepeat = encoding && pass.isNotEmpty() && pass != Session.remembered
    val valid = (optional || pass.isNotEmpty()) && (!needRepeat || pass == pass2) && (!usesCard || !useCard || cardLoaded)

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                JournalPassField(
                    pass, { pass = it },
                    if (optional) "Passphrase (optional)" else "Passphrase"
                )
                if (favs.isNotEmpty()) {
                    Text("Favorite passphrases")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (f in favs) {
                            OutlinedButton(
                                onClick = { pass = f.pass; pass2 = f.pass },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(4.dp)
                            ) { Text(f.label, maxLines = 1) }
                        }
                    }
                }
                if (needRepeat) JournalPassField(pass2, { pass2 = it }, "Repeat passphrase")
                if (requireText && lowMode) {
                    Text("Attachments are always encrypted, so a passphrase is required.")
                }
                if (optional && encoding && pass.isEmpty()) {
                    Text("With no passphrase, anyone with the app can read this entry.")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keep, onCheckedChange = { keep = it })
                    Text("Remember until I lock the journal")
                }
                if (usesCard) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = useCard, onCheckedChange = { useCard = it })
                        Text(if (encoding) "Also require a key card" else "Entry needs a key card")
                    }
                    if (useCard) {
                        Text(if (cardLoaded) "A key card is loaded." else "No key card loaded yet.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { picker.launch("image/*") }) { Text("Load card") }
                            if (Bio.isStored(ctx, Bio.Slot.CARD) && Bio.available(ctx)) {
                                Button(onClick = {
                                    Bio.load(ctx as androidx.fragment.app.FragmentActivity, Bio.Slot.CARD, "Unlock the key card", "Cancel") { key, err ->
                                        if (key != null) {
                                            Session.card = key
                                            cardTick++
                                            msg = "Key card loaded with fingerprint or face."
                                        } else {
                                            msg = err ?: "Could not unlock the key card"
                                        }
                                    }
                                }) { Text("Fingerprint / face") }
                            }
                            Button(onClick = onOpenTools) { Text("Open Tools") }
                        }
                    }
                }
                if (msg.isNotEmpty()) Text(msg)
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    Session.remembered = if (keep && pass.isNotEmpty()) pass else null
                    onDone(pass, usesCard && useCard)
                }
            ) { Text(if (encoding) "Encode and save" else "Decode") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )
}
