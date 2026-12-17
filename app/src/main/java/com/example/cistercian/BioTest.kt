package com.example.cistercian

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import java.security.SecureRandom

private fun codeName(c: Int): String = when (c) {
    BiometricManager.BIOMETRIC_SUCCESS -> "ready"
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "no sensor on this phone"
    BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "sensor unavailable right now"
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "no fingerprint or face enrolled"
    BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "a security update is required"
    BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> "not supported on this Android version"
    else -> "unknown status ($c)"
}

/** Shows what the phone reports about biometrics and runs a real store-and-read round trip with a throwaway secret. */
@Composable
fun BioTestDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as FragmentActivity
    var log by remember { mutableStateOf(listOf<String>()) }
    var running by remember { mutableStateOf(false) }
    val bm = remember { BiometricManager.from(ctx) }
    val strong = remember { bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) }
    val weak = remember { bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) }
    var lastEventAt by remember { mutableStateOf(0L) }
    var gen by remember { mutableStateOf(0) }
    val alive = remember { booleanArrayOf(true) }
    fun add(s: String) {
        log = log + s
        lastEventAt = System.currentTimeMillis()
    }
    DisposableEffect(Unit) {
        Bio.trace = { s -> if (alive[0]) add(s) }
        onDispose {
            alive[0] = false
            Bio.trace = null
            Bio.remove(ctx, Bio.Slot.TEST)
        }
    }
    LaunchedEffect(running, gen) {
        while (running) {
            kotlinx.coroutines.delay(1000)
            if (running && System.currentTimeMillis() - lastEventAt > 45_000) {
                gen++
                add("Nothing happened for 45 seconds, so the test was stopped. Any scan result that arrives later is ignored.")
                Bio.remove(ctx, Bio.Slot.TEST)
                running = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Fingerprint and face self-test") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
                Text("Strong biometrics (needed for stored keys): ${codeName(strong)}")
                Text("Weak or strong biometrics: ${codeName(weak)}")
                Text("Cover key stored: ${if (Bio.isStored(ctx, Bio.Slot.COVER)) "yes" else "no"}")
                Text("Key card stored: ${if (Bio.isStored(ctx, Bio.Slot.CARD)) "yes" else "no"}")
                if (strong != BiometricManager.BIOMETRIC_SUCCESS) {
                    Text("The round trip cannot run until strong biometrics are ready.")
                } else {
                    Text("The round trip asks for two scans: one to store a random test secret, one to read it back. Nothing of yours is touched.")
                    Button(enabled = !running, onClick = {
                        val g = gen + 1
                        gen = g
                        running = true
                        log = emptyList()
                        lastEventAt = System.currentTimeMillis()
                        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
                        val t0 = System.currentTimeMillis()
                        add("Step 1: scan to store the test secret.")
                        Bio.store(act, Bio.Slot.TEST, secret.copyOf(), "Biometric test: store") { err ->
                            if (!alive[0] || gen != g) {
                                Bio.remove(ctx, Bio.Slot.TEST)
                            } else if (err != null) {
                                add("Store failed: $err")
                                running = false
                            } else {
                                add("Stored. Step 2: scan again to read it back.")
                                Bio.load(act, Bio.Slot.TEST, "Biometric test: read", "Cancel") { key, e2 ->
                                    if (alive[0] && gen == g) {
                                        if (key == null) {
                                            add("Read failed: ${e2 ?: "unknown"}")
                                        } else if (key.contentEquals(secret)) {
                                            add("PASS: the secret came back identical (${System.currentTimeMillis() - t0} ms including your scans).")
                                        } else {
                                            add("FAIL: the secret came back different.")
                                        }
                                        add("Test secret removed.")
                                        running = false
                                    }
                                    key?.fill(0)
                                    secret.fill(0)
                                    Bio.remove(ctx, Bio.Slot.TEST)
                                }
                            }
                        }
                    }) { Text(if (running) "Waiting for scan..." else "Run round trip") }
                }
                for (line in log) Text(line)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}
