package com.example.cistercian

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity

/** Tools, Keys: the key manager. */
@Composable
fun KeysTab() {
    val ctx = LocalContext.current
    val activity = ctx as FragmentActivity
    var tick by remember { mutableIntStateOf(0) }
    val profiles = remember(tick) { KeyProfiles.list(ctx) }
    val defId = remember(tick) { KeyProfiles.defaultId(ctx) }
    var creating by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val bioOk = remember(tick) { Bio.available(ctx) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Key Manager", fontWeight = FontWeight.Bold)
        Text(
            "A key profile saves a key card, a passphrase, or both on this phone behind a fingerprint or face scan, so you can " +
                "encode and decode with one scan. It is only a convenience: your messages are still protected by the passphrase and/or " +
                "key card themselves, and open on any phone that has them. Keep your key card image and passphrase as the real backup."
        )
        if (!bioOk) Text("Key profiles need a strong fingerprint or face unlock set up on this phone.")
        if (profiles.isEmpty()) Text("No key profiles yet.")
        for (p in profiles) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val what = listOfNotNull(if (p.hasCard) "key card" else null, if (p.hasPass) "passphrase" else null).joinToString(" + ")
                Text(p.name + if (p.id == defId) "  (default)" else "", fontWeight = FontWeight.Bold)
                Text(what, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (p.id != defId) TextButton(onClick = { KeyProfiles.setDefault(ctx, p.id); tick++ }) { Text("Make default") }
                    else TextButton(onClick = { KeyProfiles.setDefault(ctx, null); tick++ }) { Text("Clear default") }
                    TextButton(onClick = { runCatching { KeyProfiles.remove(ctx, p.id) }; tick++; status = "Removed ${p.name}." }) { Text("Delete") }
                }
            }
        }
        Text(
            "The default profile is offered when you encode or decode and is loaded, with a scan, the first time you use it. " +
                "Choose another profile there to use it just once, or make it the new default."
        )
        Button(enabled = bioOk, onClick = { creating = true }) { Text("New key profile") }
        if (status.isNotEmpty()) Text(status)
    }
    if (creating) {
        var name by remember { mutableStateOf("") }
        var useCard by remember { mutableStateOf(Session.card != null) }
        var usePass by remember { mutableStateOf(false) }
        var pass by remember { mutableStateOf("") }
        var pass2 by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        val cardLoaded = Session.card != null
        AlertDialog(
            onDismissRequest = { if (!busy) creating = false },
            title = { Text("New key profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = useCard && cardLoaded, enabled = cardLoaded, onCheckedChange = { useCard = it })
                        Text(if (cardLoaded) "Include the loaded key card" else "Load a key card first (Key Card tab) to include one")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = usePass, onCheckedChange = { usePass = it })
                        Text("Include a passphrase")
                    }
                    if (usePass) {
                        JournalPassField(pass, { pass = it }, "Passphrase")
                        JournalPassField(pass2, { pass2 = it }, "Repeat passphrase")
                        Text("A saved passphrase opens everything it protects with one scan, so it is riskier to store than a key card alone.", fontSize = 12.sp)
                    }
                    if (error.isNotEmpty()) Text(error)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && name.isNotBlank() && ((useCard && cardLoaded) || (usePass && pass.isNotEmpty() && pass == pass2)),
                    onClick = {
                        busy = true
                        error = ""
                        KeyProfiles.create(activity, name, if (useCard && cardLoaded) Session.card?.copyOf() else null, if (usePass) pass else null) { err ->
                            busy = false
                            if (err == null) {
                                creating = false
                                tick++
                                status = "Saved the key profile."
                            } else {
                                error = err
                            }
                        }
                    }
                ) { Text(if (busy) "Waiting for scan..." else "Save with a scan") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { creating = false }) { Text("Cancel") } }
        )
    }
}
