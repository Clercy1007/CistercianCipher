package com.example.cistercian

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val GOLD = Color(0xFFD9B45A)

@Composable
fun JournalPassField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
}

/** Plain leather cover. Touching the title asks for the journal passphrase; swiping only works once it is accepted. */
@Composable
fun CoverPage(unlocked: Boolean, onUnlocked: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var needSetup by remember { mutableStateOf(!AppLock.isSet(ctx)) }
    var dialog by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fails by remember { mutableIntStateOf(0) }

    fun close() {
        dialog = false
        pass = ""
        pass2 = ""
        error = ""
    }

    Box(Modifier.fillMaxSize()) {
        Image(
            painterResource(
    ctx.resources.getIdentifier("leather_cover", "drawable", ctx.packageName)
),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop
        )
        Text(
            "Cistercian\nJournal",
            color = GOLD,
            fontSize = 44.sp,
            lineHeight = 54.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Bold,
            letterSpacing = 4.sp,
            textAlign = TextAlign.Center,
            style = TextStyle(shadow = Shadow(Color.Black, Offset(2f, 3f), 6f)),
            modifier = Modifier
                .align(Alignment.Center)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (!unlocked) dialog = true }
        )
        Text(
            if (unlocked) "Swipe to open" else if (needSetup) "Touch the title to set your passphrase" else "Touch the title to unlock",
            color = GOLD,
            fontSize = 14.sp,
            fontFamily = FontFamily.Serif,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 64.dp)
                .alpha(0.7f)
        )
    }

    if (dialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) close() },
            title = { Text(if (needSetup) "Set a journal passphrase" else "Journal passphrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    JournalPassField(pass, { pass = it }, "Passphrase")
                    if (needSetup) JournalPassField(pass2, { pass2 = it }, "Repeat passphrase")
                    if (error.isNotEmpty()) Text(error)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && pass.isNotEmpty(),
                    onClick = {
                        if (needSetup && pass != pass2) {
                            error = "Passphrases differ"
                        } else {
                            busy = true
                            error = ""
                            scope.launch {
                                val ok = withContext(Dispatchers.Default) {
                                    if (needSetup) {
                                        AppLock.set(ctx, pass)
                                        true
                                    } else {
                                        AppLock.verify(ctx, pass)
                                    }
                                }
                                if (ok) {
                                    needSetup = false
                                    fails = 0
                                    busy = false
                                    close()
                                    onUnlocked()
                                } else {
                                    fails++
                                    error = "Wrong passphrase"
                                    if (fails >= 3) delay(minOf(fails - 2, 10) * 1000L)
                                    busy = false
                                }
                            }
                        }
                    }
                ) { Text(if (needSetup) "Save" else "Open") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { close() }) { Text("Cancel") } }
        )
    }
}
