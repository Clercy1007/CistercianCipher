package com.example.cistercian

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        WordCodec.init(applicationContext)
        setContent { MaterialTheme { App() } }
    }
}

@Composable
fun App() {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Encode") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Decode") })
        }
        if (tab == 0) EncodeScreen() else DecodeScreen()
    }
}

@Composable
fun PassField(value: String, onChange: (String) -> Unit, label: String) {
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

@Composable
fun ModePicker(secure: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = secure, onClick = { onChange(true) })
            Text("Secure (encrypted, compact)")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = !secure, onClick = { onChange(false) })
            Text("Visible words (lower security)")
        }
        if (!secure) {
            Text(
                "Each word has its own symbol. This is a substitution code and can be broken " +
                    "by frequency analysis. Use Secure for anything sensitive."
            )
        }
    }
}

@Composable
fun EncodeScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var secure by remember { mutableStateOf(true) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(
        Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ModePicker(secure) { secure = it }
        PassField(pass, { pass = it }, if (secure) "Passphrase" else "Passphrase (optional, shuffles symbols)")
        if (secure || pass.isNotEmpty()) PassField(pass2, { pass2 = it }, "Repeat passphrase")
        OutlinedTextField(
            value = msg, onValueChange = { msg = it },
            label = { Text("Message") }, modifier = Modifier.fillMaxWidth(), minLines = 3
        )
        Button(
            enabled = !busy && msg.isNotEmpty() && (!secure || pass.isNotEmpty()),
            onClick = {
                if (pass != pass2 && (secure || pass.isNotEmpty())) {
                    status = "Passphrases differ"
                } else {
                    busy = true
                    status = "Encoding..."
                    val useSecure = secure
                    scope.launch {
                        val r = withContext(Dispatchers.Default) {
                            runCatching {
                                val syms = if (useSecure) Cistercian.encodeMessage(pass, msg)
                                else WordCodec.encodeVisible(msg, pass)
                                Cistercian.render(syms)
                            }
                        }
                        busy = false
                        r.onSuccess { bmp = it; status = "Done" }
                            .onFailure { status = it.message ?: "Error" }
                    }
                }
            }
        ) { Text("Encode") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        bmp?.let { b ->
            Image(b.asImageBitmap(), contentDescription = "Encoded message", modifier = Modifier.fillMaxWidth())
            Button(onClick = { status = saveToPictures(ctx, b) }) { Text("Save PNG") }
        }
        Text(status)
    }
}

@Composable
fun DecodeScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var secure by remember { mutableStateOf(true) }
    var pass by remember { mutableStateOf("") }
    var uri by remember { mutableStateOf<Uri?>(null) }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri = it }
    Column(
        Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ModePicker(secure) { secure = it }
        Button(onClick = { picker.launch("image/png") }) {
            Text(if (uri == null) "Choose image" else "Image selected")
        }
        PassField(pass, { pass = it }, if (secure) "Passphrase" else "Passphrase (blank if none was used)")
        Button(
            enabled = !busy && uri != null && (!secure || pass.isNotEmpty()),
            onClick = {
                busy = true
                result = "Decoding..."
                val useSecure = secure
                scope.launch {
                    val r = withContext(Dispatchers.Default) {
                        runCatching {
                            val opts = BitmapFactory.Options().apply {
                                inScaled = false
                                inPreferredConfig = Bitmap.Config.ARGB_8888
                            }
                            val b = ctx.contentResolver.openInputStream(uri!!).use {
                                BitmapFactory.decodeStream(it, null, opts)
                            } ?: error("Cannot read image")
                            val syms = Cistercian.readSymbols(b)
                            if (useSecure) Cistercian.decodeMessage(syms, pass)
                            else WordCodec.decodeVisible(syms, pass)
                        }
                    }
                    busy = false
                    result = r.getOrElse { it.message ?: "Error" }
                }
            }
        ) { Text("Decode") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(result)
    }
}

fun saveToPictures(ctx: Context, bmp: Bitmap): String = try {
    val v = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "cipher_${System.currentTimeMillis()}.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CistercianCipher")
    }
    val u = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
    ctx.contentResolver.openOutputStream(u)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    "Saved to Pictures/CistercianCipher"
} catch (e: Exception) {
    "Save failed: ${e.message}"
}
