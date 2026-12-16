package com.example.cistercian

import android.content.Context
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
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

private fun drawableId(ctx: Context, name: String): Int =
    ctx.resources.getIdentifier(name, "drawable", ctx.packageName)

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

/** Leather cover with the shield in the lower half. Pressing the shield asks for the passphrase and opens the journal. */
@Composable
fun CoverPage(onUnlocked: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as androidx.fragment.app.FragmentActivity
    val scope = rememberCoroutineScope()
    var needSetup by remember { mutableStateOf(!AppLock.isSet(ctx)) }
    var dialog by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fails by remember { mutableIntStateOf(0) }

    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press"
    )

    fun close() {
        dialog = false
        pass = ""
        pass2 = ""
        error = ""
    }

    fun openCover() {
        if (!needSetup && Bio.isStored(ctx, Bio.Slot.COVER) && Bio.available(ctx)) {
            Bio.load(activity, Bio.Slot.COVER, "Open the journal", "Use passphrase") { key, err ->
                if (key != null) {
                    Labels.unlockWithKey(ctx, key)
                    fails = 0
                    onUnlocked()
                } else {
                    if (err != null && !Bio.isStored(ctx, Bio.Slot.COVER)) error = err
                    dialog = true
                }
            }
        } else {
            dialog = true
        }
    }

    val coverId = drawableId(ctx, "journal_cover")
    val iconId = drawableId(ctx, "journal_icon")

    Box(Modifier.fillMaxSize().background(Color(0xFF4A2C17))) {
        if (coverId != 0) {
            Image(
                painterResource(coverId),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (iconId != 0) {
                    Image(
                        painterResource(iconId),
                        contentDescription = "Open the journal",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth(0.5f)
                            .aspectRatio(1f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                alpha = if (pressed) 0.8f else 1f
                            }
                            .clickable(interactionSource = source, indication = null) { openCover() }
                    )
                } else {
                    TextButton(onClick = { openCover() }) { Text("Open", color = GOLD) }
                }
            }
        }
        Text(
            if (needSetup) "Touch the shield to set your passphrase" else "Touch the shield to open",
            color = GOLD,
            fontSize = 13.sp,
            fontFamily = FontFamily.Serif,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 32.dp)
                .alpha(0.6f)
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
                                    val good = if (needSetup) {
                                        AppLock.set(ctx, pass)
                                        true
                                    } else {
                                        AppLock.verify(ctx, pass)
                                    }
                                    if (good) Labels.unlock(ctx, pass)
                                    good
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
