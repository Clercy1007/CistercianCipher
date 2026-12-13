package com.example.cistercian

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.io.File
import java.io.RandomAccessFile

/** Records AAC audio to a temporary file in the app's private cache. The file is encrypted and wiped straight after. */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private var file: File? = null

    fun start(): Boolean {
        val f = File(ctx.cacheDir, "memo_" + System.nanoTime() + ".m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64000)
            r.setAudioSamplingRate(44100)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            rec = r
            file = f
            true
        } catch (e: Exception) {
            runCatching { r.release() }
            wipe(f)
            false
        }
    }

    /** Stops recording and returns the temporary file, or null if nothing usable was recorded. */
    fun stop(): File? {
        val r = rec ?: return null
        val f = file
        rec = null
        file = null
        return try {
            r.stop()
            r.release()
            f
        } catch (e: RuntimeException) {
            runCatching { r.release() }
            if (f != null) wipe(f)
            null
        }
    }

    companion object {
        /** Overwrites a file with zeros, then deletes it. */
        fun wipe(f: File) {
            runCatching {
                if (f.exists()) {
                    RandomAccessFile(f, "rw").use { raf ->
                        val zeros = ByteArray(8192)
                        var left = raf.length()
                        raf.seek(0)
                        while (left > 0) {
                            val n = minOf(left, zeros.size.toLong()).toInt()
                            raf.write(zeros, 0, n)
                            left -= n
                        }
                        raf.fd.sync()
                    }
                }
            }
            runCatching { f.delete() }
        }

        /** Removes any recording left behind by a crash or a forced close. */
        fun cleanup(ctx: Context) {
            ctx.cacheDir.listFiles()?.filter { it.name.startsWith("memo_") }?.forEach { wipe(it) }
        }
    }
}

/** Lets MediaPlayer play audio straight from memory, so decrypted voice memos are never written to storage. */
class BytesSource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= data.size) return -1
        val n = minOf(size.toLong(), data.size - position).toInt()
        System.arraycopy(data, position.toInt(), buffer, offset, n)
        return n
    }

    override fun getSize(): Long = data.size.toLong()
    override fun close() {}
}

private const val MAX_SECONDS = 30 * 60

private fun clock(ms: Int): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

/** Record button, timer and stop/cancel. Calls [onRecorded] with the temporary file when a memo is kept. */
@Composable
fun VoiceRecorderControls(onRecorded: (File) -> Unit) {
    val ctx = LocalContext.current
    var recorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }

    fun begin() {
        val r = VoiceRecorder(ctx)
        if (r.start()) {
            recorder = r
            seconds = 0
            msg = ""
        } else {
            msg = "Could not start the microphone."
        }
    }

    fun finish(keep: Boolean) {
        val r = recorder ?: return
        recorder = null
        val f = r.stop()
        if (f != null) {
            if (keep) onRecorded(f) else VoiceRecorder.wipe(f)
        }
    }

    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else msg = "Microphone permission is needed to record a voice memo."
    }

    LaunchedEffect(recorder) {
        while (recorder != null) {
            delay(1000)
            seconds++
            if (seconds >= MAX_SECONDS) finish(true)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val r = recorder
            if (r != null) {
                recorder = null
                r.stop()?.let { VoiceRecorder.wipe(it) }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (recorder == null) {
            Button(onClick = {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    begin()
                } else {
                    perm.launch(Manifest.permission.RECORD_AUDIO)
                }
            }) { Text("Record voice memo") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Recording " + clock(seconds * 1000))
                Button(onClick = { finish(true) }) { Text("Stop and keep") }
                TextButton(onClick = { finish(false) }) { Text("Discard") }
            }
        }
        if (msg.isNotEmpty()) Text(msg)
    }
}

/** Plays a decrypted memo from memory with play/pause and a seek bar. */
@Composable
fun VoicePlayerCard(title: String, bytes: ByteArray, onClose: () -> Unit) {
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    var dur by remember { mutableIntStateOf(1) }
    var err by remember { mutableStateOf("") }

    DisposableEffect(bytes) {
        val mp = MediaPlayer()
        try {
            mp.setDataSource(BytesSource(bytes))
            mp.setOnCompletionListener {
                playing = false
                pos = 0
                runCatching { it.seekTo(0) }
            }
            mp.prepare()
            dur = maxOf(1, mp.duration)
            player = mp
        } catch (e: Exception) {
            err = "Cannot play this recording."
        }
        onDispose {
            runCatching { mp.release() }
            player = null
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
                Text(clock(pos) + " / " + clock(dur))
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
