package com.example.cistercian

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File

enum class CaptureKind { PHOTO, VIDEO }

private const val MAX_VIDEO_MS = 180_000L

private fun hasPerms(ctx: Context, kind: CaptureKind): Boolean {
    val cam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    return cam && (kind == CaptureKind.PHOTO || mic)
}

/**
 * Full-screen camera. PHOTO takes one picture (back camera, with a flip button). VIDEO records a video log with the
 * front camera, standard definition, up to 3 minutes. The result is a temporary file in the app's private cache:
 * encrypt it and wipe it straight away. Returns null if cancelled.
 */
@Composable
fun CameraDialog(kind: CaptureKind, onDone: (File?) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    var granted by remember { mutableStateOf(hasPerms(ctx, kind)) }
    var denied by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        granted = res.values.all { it }
        denied = !granted
    }
    LaunchedEffect(Unit) {
        if (!granted) {
            permLauncher.launch(
                if (kind == CaptureKind.VIDEO) arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                else arrayOf(Manifest.permission.CAMERA)
            )
        }
    }
    var front by remember { mutableStateOf(kind == CaptureKind.VIDEO) }
    val previewView = remember { PreviewView(ctx).also { it.implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var cancelled by remember { mutableStateOf(false) }
    val executor = remember { ContextCompat.getMainExecutor(ctx) }

    LaunchedEffect(granted, front) {
        if (!granted) return@LaunchedEffect
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                if (kind == CaptureKind.PHOTO) {
                    val ic = ImageCapture.Builder().build()
                    imageCapture = ic
                    p.bindToLifecycle(activity, selector, preview, ic)
                } else {
                    val rec = Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                        .build()
                    val vc = VideoCapture.withOutput(rec)
                    videoCapture = vc
                    p.bindToLifecycle(activity, selector, preview, vc)
                }
            } catch (e: Exception) {
                msg = "Could not open the camera: ${e.message}"
            }
        }, executor)
    }
    DisposableEffect(Unit) {
        onDispose {
            cancelled = true
            recording?.stop()
            provider?.unbindAll()
        }
    }
    LaunchedEffect(recording) {
        while (recording != null) {
            delay(1000)
            seconds++
        }
    }

    fun takePhoto() {
        val ic = imageCapture ?: return
        val f = File(ctx.cacheDir, "memo_img_" + System.nanoTime() + ".jpg")
        ic.takePicture(
            ImageCapture.OutputFileOptions.Builder(f).build(),
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    onDone(f)
                }

                override fun onError(exception: ImageCaptureException) {
                    VoiceRecorder.wipe(f)
                    msg = "Capture failed: ${exception.message}"
                }
            }
        )
    }

    @SuppressLint("MissingPermission")
    fun startVideo() {
        val vc = videoCapture ?: return
        val f = File(ctx.cacheDir, "memo_vid_" + System.nanoTime() + ".mp4")
        val opts = FileOutputOptions.Builder(f).setDurationLimitMillis(MAX_VIDEO_MS).build()
        seconds = 0
        recording = vc.output.prepareRecording(ctx, opts).withAudioEnabled().start(executor) { ev ->
            if (ev is VideoRecordEvent.Finalize) {
                recording = null
                val ok = !ev.hasError() || ev.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
                if (cancelled || !ok) {
                    VoiceRecorder.wipe(f)
                    if (!cancelled) msg = "The recording failed (error ${ev.error})."
                    onDone(null)
                } else {
                    onDone(f)
                }
            }
        }
    }

    fun cancel() {
        cancelled = true
        val r = recording
        if (r != null) r.stop() else onDone(null)
    }

    Dialog(
        onDismissRequest = { cancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (granted) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (denied) Text("Camera permission is needed. Allow it in Android settings.", color = Color.White)
                if (msg.isNotEmpty()) Text(msg, color = Color.White)
                if (kind == CaptureKind.VIDEO && recording != null) {
                    Text("Recording %d:%02d (3:00 maximum)".format(seconds / 60, seconds % 60), color = Color.White)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (kind == CaptureKind.PHOTO) {
                        Button(enabled = granted && imageCapture != null, onClick = { takePhoto() }) { Text("Take photo") }
                        TextButton(onClick = { front = !front }) { Text("Flip camera", color = Color.White) }
                    } else if (recording == null) {
                        Button(enabled = granted && videoCapture != null, onClick = { startVideo() }) { Text("Start recording") }
                    } else {
                        Button(onClick = { recording?.stop() }) { Text("Stop and keep") }
                    }
                    TextButton(onClick = { cancel() }) { Text(if (recording != null) "Discard" else "Cancel", color = Color.White) }
                }
            }
        }
    }
}

/** Plays a decrypted video log from memory, so it is never written to storage. */
@Composable
fun VideoPlayerCard(title: String, bytes: ByteArray, onClose: () -> Unit) {
    var surface by remember { mutableStateOf<SurfaceHolder?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    var dur by remember { mutableIntStateOf(1) }
    var aspect by remember { mutableFloatStateOf(0.75f) }
    var err by remember { mutableStateOf("") }

    DisposableEffect(bytes, surface) {
        val h = surface
        if (h == null) {
            onDispose { }
        } else {
            val mp = MediaPlayer()
            try {
                mp.setDataSource(BytesSource(bytes))
                mp.setDisplay(h)
                mp.setOnVideoSizeChangedListener { _, w, hh -> if (w > 0 && hh > 0) aspect = w.toFloat() / hh }
                mp.setOnCompletionListener {
                    playing = false
                    pos = 0
                    runCatching { it.seekTo(0) }
                }
                mp.prepare()
                dur = maxOf(1, mp.duration)
                player = mp
            } catch (e: Exception) {
                err = "Cannot play this video."
            }
            onDispose {
                runCatching { mp.release() }
                player = null
            }
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            pos = player?.currentPosition ?: 0
            delay(250)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title)
        AndroidView(
            factory = { c ->
                SurfaceView(c).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) { surface = h }
                        override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {}
                        override fun surfaceDestroyed(h: SurfaceHolder) { surface = null }
                    })
                }
            },
            modifier = Modifier.fillMaxWidth().aspectRatio(aspect)
        )
        if (err.isNotEmpty()) {
            Text(err)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val p = player
                    if (p != null) {
                        if (playing) p.pause() else p.start()
                        playing = !playing
                    }
                }) { Text(if (playing) "Pause" else "Play") }
                Text("%d:%02d / %d:%02d".format(pos / 60000, pos / 1000 % 60, dur / 60000, dur / 1000 % 60))
            }
            Slider(
                value = pos.toFloat(),
                onValueChange = { pos = it.toInt(); player?.seekTo(pos) },
                valueRange = 0f..dur.toFloat()
            )
        }
        TextButton(onClick = onClose) { Text("Close player") }
    }
}
