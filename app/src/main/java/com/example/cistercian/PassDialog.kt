package com.example.cistercian

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The passphrase used inside the app when an entry is protected by a key card alone. It is public; the card is the secret. */
const val CARD_ONLY_PASS = "cj-card-only-v1"

/**
 * Asks how to protect or open something: Secure and Ultimate can use a passphrase, a key card, or both; Word Cipher and Letter
 * Cipher use a passphrase. Keys can be typed, loaded from a card image, or taken from the key manager with a scan.
 * [deviceLocked] marks an entry that is locked to this phone (it always needs its passphrase); [requirePass] does the same when
 * encoding such an entry.
 */
@Composable
fun PassphraseDialog(
    title: String,
    encoding: Boolean,
    mode: Mode,
    requireText: Boolean = false,
    deviceLocked: Boolean = false,
    requirePass: Boolean = false,
    onOpenTools: () -> Unit,
    onCancel: () -> Unit,
    onDone: (pass: String, useCard: Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val activity = ctx as FragmentActivity
    val scope = rememberCoroutineScope()
    val lowMode = mode == Mode.VISIBLE || mode == Mode.PUZZLE
    val optional = lowMode && !requireText
    val usesCard = !lowMode
    val passMandatory = deviceLocked || requirePass
    var pass by remember { mutableStateOf(Session.remembered ?: "") }
    var pass2 by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(Session.remembered != null) }
    // 0 = passphrase, 1 = key card only, 2 = both
    var protect by remember { mutableIntStateOf(if (!encoding && Session.card != null && usesCard) 2 else 0) }
    var cardTick by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var chooser by remember { mutableStateOf(false) }
    var asDefault by remember { mutableStateOf(false) }
    var using by remember { mutableStateOf("") }
    val cardLoaded = remember(cardTick) { Session.card != null }
    val profiles = remember(cardTick) { if (Bio.available(ctx)) KeyProfiles.list(ctx) else emptyList() }
    val defaultProfile = remember(cardTick) { profiles.firstOrNull { it.id == KeyProfiles.defaultId(ctx) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.Default) {
                    runCatching { Cistercian.decodeCard(Cistercian.assemble(Scan.readChunksAuto(ctx, u)).symbols) }
                }
                r.onSuccess {
                    Session.card = it
                    cardTick++
                    using = ""
                    KeyCardLog.record(ctx, it, "Loaded key card", "from an image", true)
                    msg = "Key card loaded" + (KeyCardLog.nameOf(ctx, it)?.let { n -> " (\"$n\")" } ?: "") + "."
                }.onFailure { msg = it.message ?: "Could not read that key card" }
            }
        }
    }
    val favs = remember { if (lowMode && !requireText) Favorites.all(ctx).filterNotNull() else emptyList() }

    fun useProfile(p: KeyProfiles.Profile, makeDefault: Boolean) {
        KeyProfiles.load(activity, p) { keys, err ->
            if (keys == null) {
                msg = err ?: "Could not use that key"
            } else {
                if (keys.pass != null) { pass = keys.pass; pass2 = keys.pass }
                if (keys.card != null && usesCard) { Session.card = keys.card; cardTick++ }
                protect = when {
                    !usesCard -> 0
                    keys.card != null && keys.pass != null -> 2
                    keys.card != null -> if (passMandatory) 2 else 1
                    else -> 0
                }
                using = p.name
                msg = "Using the key \"${p.name}\"."
                if (makeDefault) runCatching { KeyProfiles.setDefault(ctx, p.id) }
            }
        }
    }

    val usesPass = !usesCard || protect != 1
    val useCard = usesCard && protect != 0
    val needRepeat = encoding && usesPass && pass.isNotEmpty() && pass != Session.remembered && pass2 != pass && using.isEmpty()
    val valid = (if (usesPass) (optional || pass.isNotEmpty()) else true) &&
        (!needRepeat || pass == pass2) && (!useCard || cardLoaded) && (!passMandatory || pass.isNotEmpty())

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (deviceLocked || requirePass) {
                    Text(
                        "Device-locked: only this phone can open this. It needs your passphrase and a fingerprint or face scan.",
                        fontWeight = FontWeight.Bold
                    )
                }
                if (usesCard) {
                    Text("Protect with")
                    for ((i, name) in listOf("Passphrase", "Key card", "Passphrase and key card").withIndex()) {
                        if (i == 1 && passMandatory) continue
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = protect == i, onClick = { protect = i })
                            Text(name)
                        }
                    }
                }
                if (profiles.isNotEmpty()) {
                    Text(if (using.isNotEmpty()) "Key: $using" else "Key: none loaded yet", fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (defaultProfile != null) {
                            Button(onClick = { useProfile(defaultProfile, false) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                                Text("Use default: " + defaultProfile.name.take(14), maxLines = 1)
                            }
                        }
                        OutlinedButton(onClick = { chooser = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) { Text("Choose a key") }
                    }
                }
                if (usesPass) {
                    JournalPassField(pass, { pass = it }, if (optional) "Passphrase (optional)" else "Passphrase")
                }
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
                if (requireText && lowMode) Text("Attachments are always encrypted, so a passphrase is required.")
                if (optional && encoding && pass.isEmpty()) Text("With no passphrase, anyone with the app can read this entry.")
                if (usesCard && protect == 1 && encoding) {
                    Text("A key card alone means anyone who has the card image can read this.", fontSize = 12.sp)
                }
                if (usesPass) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = keep, onCheckedChange = { keep = it })
                        Text("Remember until I lock the journal")
                    }
                }
                if (useCard) {
                    Text(if (cardLoaded) "A key card is loaded." else "No key card loaded yet.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { picker.launch("image/*") }) { Text("Load card image") }
                        if (Bio.isStored(ctx, Bio.Slot.CARD) && Bio.available(ctx)) {
                            Button(onClick = {
                                Bio.load(activity, Bio.Slot.CARD, "Unlock the key card", "Cancel") { key, err ->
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
                    }
                }
                TextButton(onClick = onOpenTools) { Text("Open the key manager (Tools)") }
                if (msg.isNotEmpty()) Text(msg)
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    Session.remembered = if (keep && usesPass && pass.isNotEmpty()) pass else null
                    onDone(if (usesPass) pass else CARD_ONLY_PASS, useCard)
                }
            ) { Text(if (encoding) "Encode and save" else "Decode") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
    )

    if (chooser) {
        var sel by remember { mutableStateOf(defaultProfile?.id ?: profiles.firstOrNull()?.id) }
        AlertDialog(
            onDismissRequest = { chooser = false },
            title = { Text("Choose a key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Use this key for this one time, replacing anything already loaded.", fontSize = 12.sp)
                    for (p in profiles) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sel == p.id, onClick = { sel = p.id })
                            Text(p.name + "  (" + listOfNotNull(if (p.hasCard) "card" else null, if (p.hasPass) "passphrase" else null).joinToString(" + ") + ")")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = asDefault, onCheckedChange = { asDefault = it })
                        Text("Make this my default key")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = sel != null, onClick = {
                    val p = profiles.firstOrNull { it.id == sel }
                    chooser = false
                    if (p != null) useProfile(p, asDefault)
                }) { Text("Use it") }
            },
            dismissButton = { TextButton(onClick = { chooser = false }) { Text("Cancel") } }
        )
    }
}
