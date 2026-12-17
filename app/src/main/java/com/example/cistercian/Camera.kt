package com.example.cistercian

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

enum class CaptureKind { PHOTO, VIDEO }

private const val MAX_VIDEO_MS = 180_000L

private fun hasPerms(ctx: Context, kind: CaptureKind): Boolean {
    val cam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    return cam && (kind == CaptureKind.PHOTO || mic)
}

/** Copies a chosen picture into the app's private folder, shrunk to at most 1280 pixels, to use as a video background. */
internal fun importBackground(ctx: Context, uri: Uri): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1280) sample *= 2
    val bmp = ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("Cannot read that picture")
    val f = File(ctx.filesDir, "bg_picture.jpg")
    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    bmp.recycle()
    return f.absolutePath
}

/**
 * Full-screen camera. PHOTO takes one picture (back camera, with a flip button). VIDEO records a video log with the
 * front camera, standard definition, up to 3 minutes; before and during recording it can show a live preview of a
 * replacement background (none, a color, a blurred copy of the room, or a picture). The preview is only a display
 * layer: the recording itself is plain video. The result is a temporary file in the app's private cache: encrypt it
 * and wipe it straight away. Returns null if cancelled.
 */
@Composable
fun CameraDialog(kind: CaptureKind, onDone: (File?) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    val scope = rememberCoroutineScope()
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
    var front by remember { mutableStateOf(kind == CaptureKind.VIDEO && Settings.videoFront) }
    val previewView = remember {
        PreviewView(ctx).also {
            it.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            it.scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var cancelled by remember { mutableStateOf(false) }
    val executor = remember { ContextCompat.getMainExecutor(ctx) }

    // background preview state
    val bgType = Settings.bgType
    val bgColor = Settings.bgColor
    val bgPath = Settings.bgPicture
    val bgTypeNow = rememberUpdatedState(bgType)
    var maskBmp by remember { mutableStateOf<ImageBitmap?>(null) }
    var blurBmp by remember { mutableStateOf<ImageBitmap?>(null) }
    var imgAspect by remember { mutableFloatStateOf(0.75f) }
    val track = remember { MaskTrack() }
    var recStartNs by remember { mutableStateOf(0L) }
    var lastMaskNs by remember { mutableStateOf(-1L) }
    var recBg by remember { mutableStateOf<BgSpec?>(null) }
    var pickColor by remember { mutableStateOf(false) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val segmenter = remember(kind) {
        if (kind == CaptureKind.VIDEO) {
            Segmentation.getClient(
                SelfieSegmenterOptions.Builder()
                    .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
                    .enableRawSizeMask()
                    .build()
            )
        } else {
            null
        }
    }
    val picturePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) {
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { importBackground(ctx, u) } }
                val path = r.getOrNull()
                if (path != null) {
                    Settings.setBgPicture(ctx, path + "?" + System.nanoTime())
                    Settings.setBgType(ctx, 3)
                } else {
                    msg = r.exceptionOrNull()?.message ?: "Could not use that picture"
                }
            }
        }
    }

    LaunchedEffect(granted, front) {
        if (!granted) return@LaunchedEffect
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                val preview = Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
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
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor) { proxy ->
                        val media = proxy.image
                        val seg = segmenter
                        if (media == null || seg == null || bgTypeNow.value == 0) {
                            proxy.close()
                        } else {
                            val rot = proxy.imageInfo.rotationDegrees
                            val input = InputImage.fromMediaImage(media, rot)
                            seg.process(input)
                                .addOnSuccessListener(analysisExecutor) { mask ->
                                    try {
                                        val w = mask.width
                                        val h = mask.height
                                        val buf = mask.buffer
                                        buf.rewind()
                                        val px = IntArray(w * h)
                                        val sm = ByteArray(w * h)
                                        for (i in px.indices) {
                                            val back = 1f - buf.float
                                            val t = ((back - 0.2f) / 0.6f).coerceIn(0f, 1f)
                                            val smooth = t * t * (3f - 2f * t)
                                            val a255 = (smooth * 255f).toInt()
                                            sm[i] = a255.toByte()
                                            px[i] = (a255 shl 24) or 0x00FFFFFF
                                        }
                                        if (recStartNs != 0L) {
                                            val now = SystemClock.elapsedRealtimeNanos() - recStartNs
                                            if (now - lastMaskNs >= 60_000_000L) {
                                                lastMaskNs = now
                                                val side = MaskTrack.SIDE
                                                val small = ByteArray(side * side) { k -> sm[((k / side) * h / side) * w + ((k % side) * w / side)] }
                                                synchronized(track) { track.frames.add(MaskFrame(now, small)) }
                                            }
                                        }
                                        val mb = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                                        var bb: Bitmap? = null
                                        if (bgTypeNow.value == 2) {
                                            val raw = proxy.toBitmap()
                                            val m = Matrix().apply {
                                                postRotate(rot.toFloat())
                                                postScale(0.05f, 0.05f)
                                            }
                                            bb = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                                            raw.recycle()
                                        }
                                        val upW = if (rot % 180 == 0) proxy.width else proxy.height
                                        val upH = if (rot % 180 == 0) proxy.height else proxy.width
                                        imgAspect = upW.toFloat() / upH
                                        maskBmp = mb.asImageBitmap()
                                        blurBmp = bb?.asImageBitmap()
                                    } catch (e: Exception) {
                                        // skip this frame
                                    }
                                }
                                .addOnCompleteListener(analysisExecutor) { proxy.close() }
                        }
                    }
                    try {
                        p.bindToLifecycle(activity, selector, preview, vc, analysis)
                    } catch (e: IllegalArgumentException) {
                        p.unbindAll()
                        p.bindToLifecycle(activity, selector, preview, vc)
                        msg = "This phone cannot show the live background preview."
                    }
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
            segmenter?.close()
            analysisExecutor.shutdown()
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
        synchronized(track) { track.frames.clear() }
        lastMaskNs = -1L
        recBg = if (Settings.bgType != 0) BgSpec(Settings.bgType, Settings.bgColor, Settings.bgPicture, Settings.bgFit) else null
        recStartNs = SystemClock.elapsedRealtimeNanos()
        recording = vc.output.prepareRecording(ctx, opts).withAudioEnabled().start(executor) { ev ->
            if (ev is VideoRecordEvent.Finalize) {
                recording = null
                val ok = !ev.hasError() || ev.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
                if (cancelled || !ok) {
                    VoiceRecorder.wipe(f)
                    if (!cancelled) msg = "The recording failed (error ${ev.error})."
                    onDone(null)
                } else {
                    recStartNs = 0L
                    val spec = recBg
                    if (spec != null) {
                        val copy = MaskTrack()
                        synchronized(track) { copy.frames.addAll(track.frames) }
                        MaskStore.put(f.absolutePath, spec, if (copy.frames.size >= 10) copy else null)
                    }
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

    val coverId = remember { ctx.resources.getIdentifier("journal_cover", "drawable", ctx.packageName) }
    val bgFit = Settings.bgFit
    Dialog(
        onDismissRequest = { cancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val dialogWindow = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect {
            if (dialogWindow != null) {
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
                dialogWindow.statusBarColor = android.graphics.Color.TRANSPARENT
                dialogWindow.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (android.os.Build.VERSION.SDK_INT >= 29) dialogWindow.isNavigationBarContrastEnforced = false
                val ic = androidx.core.view.WindowCompat.getInsetsController(dialogWindow, dialogWindow.decorView)
                ic.isAppearanceLightStatusBars = false
                ic.isAppearanceLightNavigationBars = false
            }
        }
        Box(Modifier.fillMaxSize().background(Color(0xFF2A1A0E))) {
            if (coverId != 0) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(coverId),
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                androidx.compose.foundation.layout.BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val ar = 0.75f
                    val winW = if (maxWidth / maxHeight > ar) maxHeight * ar else maxWidth
                    Box(
                        Modifier
                            .width(winW)
                            .height(winW / ar)
                            .shadow(8.dp)
                            .border(2.dp, Color(0xFFD9B45A))
                            .background(Color.Black)
                    ) {
                        if (granted) {
                            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                        }
                        if (kind == CaptureKind.VIDEO && granted && bgType != 0) {
                            val pic = remember(bgPath) {
                                val p = bgPath.substringBefore('?')
                                if (p.isNotEmpty()) BitmapFactory.decodeFile(p)?.asImageBitmap() else null
                            }
                            Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
                                val m = maskBmp ?: return@Canvas
                                val dw = size.width
                                val dh = size.height
                                val dOff = IntOffset(0, 0)
                                val dSize = IntSize(dw.toInt(), dh.toInt())
                                val pivot = Offset(dw / 2f, dh / 2f)
                                when (bgType) {
                                    1 -> drawRect(Color(bgColor), Offset.Zero, Size(dw, dh))
                                    2 -> {
                                        val b = blurBmp
                                        if (b != null) {
                                            withTransform({ if (front) scale(-1f, 1f, pivot) }) {
                                                drawImage(b, dstOffset = dOff, dstSize = dSize, filterQuality = FilterQuality.Low)
                                            }
                                        }
                                    }
                                    3 -> if (pic != null) {
                                        drawRect(Color(bgColor), Offset.Zero, Size(dw, dh))
                                        val r = fitRects(pic.width, pic.height, dSize.width, dSize.height, bgFit)
                                        drawImage(
                                            pic,
                                            srcOffset = IntOffset(r[0], r[1]),
                                            srcSize = IntSize(r[2] - r[0], r[3] - r[1]),
                                            dstOffset = IntOffset(r[4], r[5]),
                                            dstSize = IntSize(r[6] - r[4], r[7] - r[5])
                                        )
                                    }
                                }
                                withTransform({ if (front) scale(-1f, 1f, pivot) }) {
                                    drawImage(m, dstOffset = dOff, dstSize = dSize, blendMode = BlendMode.DstIn, filterQuality = FilterQuality.Low)
                                }
                            }
                        }
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (denied) Text("Camera permission is needed. Allow it in Android settings.", color = Color.White)
                    if (msg.isNotEmpty()) Text(msg, color = Color.White)
                    if (kind == CaptureKind.VIDEO && recording != null) {
                        Text("Recording %d:%02d (3:00 maximum)".format(seconds / 60, seconds % 60), color = Color.White)
                    }
                    if (kind == CaptureKind.VIDEO) {
                        val small = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((t, label) in listOf(0 to "None", 1 to "Color", 2 to "Blur", 3 to "Picture")) {
                                val chosen = bgType == t
                                val onPress: () -> Unit = {
                                    when (t) {
                                        1 -> { Settings.setBgType(ctx, 1); pickColor = true }
                                        3 -> if (Settings.bgPicture.isEmpty()) picturePicker.launch(arrayOf("image/*")) else Settings.setBgType(ctx, 3)
                                        else -> Settings.setBgType(ctx, t)
                                    }
                                }
                                if (chosen) {
                                    Button(onClick = onPress, contentPadding = small) { Text(label) }
                                } else {
                                    OutlinedButton(onClick = onPress, contentPadding = small) { Text(label) }
                                }
                            }
                        }
                        if (bgType == 3) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                for ((i, label) in FIT_NAMES.withIndex()) {
                                    val chosen = bgFit == i
                                    val onPress: () -> Unit = { Settings.setBgFit(ctx, i) }
                                    val pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 5.dp)
                                    if (chosen) Button(onClick = onPress, contentPadding = pad) { Text(label) }
                                    else OutlinedButton(onClick = onPress, contentPadding = pad) { Text(label) }
                                }
                            }
                            TextButton(onClick = { picturePicker.launch(arrayOf("image/*")) }) { Text("Choose another picture") }
                        }
                        if (bgType != 0) {
                            Text("Preview of the background. It is applied to the video when you save the entry.", color = Color.White)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (kind == CaptureKind.PHOTO) {
                            Button(enabled = granted && imageCapture != null, onClick = { takePhoto() }) { Text("Take photo") }
                            TextButton(onClick = { front = !front }) { Text("Flip camera") }
                        } else if (recording == null) {
                            Button(enabled = granted && videoCapture != null, onClick = { startVideo() }) { Text("Start recording") }
                            TextButton(onClick = {
                                front = !front
                                Settings.setVideoFront(ctx, front)
                            }) { Text(if (front) "Use back camera" else "Use front camera") }
                        } else {
                            Button(onClick = { recording?.stop() }) { Text("Stop and keep") }
                        }
                        TextButton(onClick = { cancel() }) { Text(if (recording != null) "Discard" else "Cancel") }
                    }
                }
            }
        }
    }

    if (pickColor) {
        ColorPickerDialog(
            title = "Background color",
            initial = Color(bgColor),
            onPick = { c -> Settings.setBgColor(ctx, c.toArgb()); pickColor = false },
            onCancel = { pickColor = false }
        )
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

    Column(Modifier.fillMaxWidth().padding(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
