package com.example.cistercian

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

enum class Mode { SECURE, ULTIMATE, VISIBLE, PUZZLE }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        WordCodec.init(applicationContext)
        VoiceRecorder.cleanup(applicationContext)
        Settings.initTheme(applicationContext)
        setContent { JournalTheme { JournalApp() } }
    }
}

@Composable
fun JournalApp() {
    val activity = LocalContext.current as ComponentActivity
    var unlocked by remember { mutableStateOf(false) }

    // Going to the background shows the cover again, locks the journal and forgets passphrase and key card.
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                unlocked = false
                Session.clear()
            }
        }
        activity.lifecycle.addObserver(obs)
        onDispose { activity.lifecycle.removeObserver(obs) }
    }

    Crossfade(targetState = unlocked, label = "cover") { open ->
        if (open) {
            JournalMain(onLock = {
                unlocked = false
                Session.clear()
            })
        } else {
            CoverPage { unlocked = true }
        }
    }
}
