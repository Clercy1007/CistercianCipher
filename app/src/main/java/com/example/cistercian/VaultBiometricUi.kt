package com.example.cistercian

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity

@Composable
fun VaultBiometricControl(unlocked: Boolean, onOpened: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity ?: return
    val slot = Bio.Slot.VAULT
    var stored by remember { mutableStateOf(Bio.isStored(ctx, slot)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val active = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { active[0] = false } }
    if (unlocked && stored) {
        TextButton(enabled = !busy, onClick = {
            Bio.remove(ctx, slot)
            stored = Bio.isStored(ctx, slot)
            status = "Vault biometric unlock turned off."
        }) { Text("Turn off vault biometric unlock") }
    } else if (Bio.available(ctx) && (stored || unlocked)) {
        if (unlocked) Text("Optional: a scan can open this vault on this phone without re-entering either credential. Keep your original credentials for recovery.")
        Button(enabled = !busy, onClick = {
            status = ""
            if (unlocked) {
                val source = VaultSession.key ?: return@Button
                val key = source.copyOf()
                busy = true
                Bio.store(activity, slot, key, "Enable vault biometric unlock") { error ->
                    key.fill(0)
                    if (!active[0] || VaultSession.key !== source) {
                        if (error == null) Bio.remove(ctx, slot)
                    } else {
                        busy = false
                        stored = Bio.isStored(ctx, slot)
                        status = error ?: "Vault biometric unlock enabled."
                    }
                }
            } else {
                busy = true
                Bio.load(activity, slot, "Open password vault", "Use vault credentials") { key, error ->
                    try {
                        if (active[0]) {
                            busy = false
                            stored = Bio.isStored(ctx, slot)
                            if (key == null) status = error ?: "Scan cancelled"
                            else VaultStore.openWithBiometricKey(ctx, key)
                                .onSuccess { onOpened() }
                                .onFailure { status = "Could not open this vault with biometrics. Use its original credentials." }
                        }
                    } finally { key?.fill(0) }
                }
            }
        }) { Text(if (unlocked) "Enable vault biometric unlock" else "Open with fingerprint / face") }
    }
    if (status.isNotEmpty()) Text(status)
}
