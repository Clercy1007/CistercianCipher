package com.example.cistercian

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.view.WindowCompat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Set when the app itself opens another screen (a file picker, the share sheet), so leaving is not treated as walking away. */
object LockGuard {
    @Volatile var external = false
    const val EXTERNAL_GRACE_MS = 300_000L
}

class MainActivity : FragmentActivity() {
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        LockGuard.external = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun startActivity(intent: Intent, options: Bundle?) {
        LockGuard.external = true
        super.startActivity(intent, options)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        WordCodec.init(applicationContext)
        VoiceRecorder.cleanup(applicationContext)
        ShareUtil.cleanup(applicationContext)
        Settings.initTheme(applicationContext)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent { JournalTheme { JournalApp() } }
    }
}

@Composable
fun JournalApp() {
    val activity = LocalContext.current as ComponentActivity
    var unlocked by remember { mutableStateOf(false) }

    // Leaving the app locks the journal after the chosen delay (Tools, General). Screens the app opens itself, such as
    // file pickers, get at least five minutes, so the entry being written is not lost.
    DisposableEffect(activity) {
        val handler = Handler(Looper.getMainLooper())
        var stoppedAt = 0L
        var graceMs = 0L
        val lockNow = Runnable {
            unlocked = false
            Session.clear()
        }
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && DebugMode.on) {
                stoppedAt = 0L
            } else if (e == Lifecycle.Event.ON_STOP) {
                stoppedAt = SystemClock.elapsedRealtime()
                graceMs = if (LockGuard.external) maxOf(LockGuard.EXTERNAL_GRACE_MS, Settings.lockDelayMs) else Settings.lockDelayMs
                if (graceMs <= 0L) lockNow.run() else handler.postDelayed(lockNow, graceMs)
            } else if (e == Lifecycle.Event.ON_START) {
                handler.removeCallbacks(lockNow)
                if (stoppedAt != 0L && SystemClock.elapsedRealtime() - stoppedAt > graceMs) lockNow.run()
                stoppedAt = 0L
                LockGuard.external = false
            }
        }
        activity.lifecycle.addObserver(obs)
        onDispose {
            handler.removeCallbacks(lockNow)
            activity.lifecycle.removeObserver(obs)
        }
    }

    val dark = isDarkTheme()
    SideEffect {
        val c = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        val lightIcons = unlocked && !dark
        c.isAppearanceLightStatusBars = lightIcons
        c.isAppearanceLightNavigationBars = lightIcons
    }
    LaunchedEffect(DebugMode.on) {
        if (DebugMode.on) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    Box(Modifier.fillMaxSize()) {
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
        if (DebugMode.on) {
            Text(
                "DEBUG MODE",
                color = Color.Red,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 4.dp)
            )
        }
    }
}
