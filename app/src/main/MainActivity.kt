package com.example.cistercian

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch

enum class Mode { SECURE, ULTIMATE, VISIBLE, PUZZLE }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        WordCodec.init(applicationContext)
        setContent { MaterialTheme { JournalApp() } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JournalApp() {
    val activity = LocalContext.current as ComponentActivity
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(pageCount = { 2 })
    var unlocked by remember { mutableStateOf(false) }

    // Going to the background puts the cover back, locks the journal and forgets passphrase and key card.
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                unlocked = false
                Session.clear()
                scope.launch { pager.scrollToPage(0) }
            }
        }
        activity.lifecycle.addObserver(obs)
        onDispose { activity.lifecycle.removeObserver(obs) }
    }

    // Swiping opens the cover only; inside the journal, swipes belong to the entry pages.
    HorizontalPager(
        state = pager,
        userScrollEnabled = unlocked && pager.currentPage == 0,
        modifier = Modifier.fillMaxSize()
    ) { page ->
        if (page == 0) {
            CoverPage(unlocked) { unlocked = true }
        } else if (unlocked) {
            JournalMain(onLock = {
                unlocked = false
                Session.clear()
                scope.launch { pager.animateScrollToPage(0) }
            })
        } else {
            Box(Modifier.fillMaxSize())
        }
    }
}
