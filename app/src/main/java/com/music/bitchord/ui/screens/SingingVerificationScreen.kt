package com.music.bitchord.ui.screens

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.music.bitchord.recognition.SingingPitchAnalyzer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SingingVerificationScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targetHz by remember { mutableStateOf("440") }
    var result by remember { mutableStateOf<SingingPitchAnalyzer.Result?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    var captureJob by remember { mutableStateOf<Job?>(null) }

    fun stopCapture() {
        captureJob?.cancel()
        captureJob = null
        listening = false
    }
    fun beginCapture() {
        if (captureJob?.isActive == true) return
        val target = targetHz.toDoubleOrNull()?.takeIf { it in 70.0..1000.0 }
        if (target == null) {
            error = "Enter a target pitch between 70 and 1000 Hz."
            return
        }
        error = null
        result = null
        listening = true
        captureJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 44100
            val minBytes = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBytes <= 0) {
                withContext(Dispatchers.Main) { error = "Microphone is unavailable on this device." ; listening = false }
                return@launch
            }
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBytes, 8192),
            )
            try {
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    withContext(Dispatchers.Main) { error = "Could not initialize the microphone."; listening = false }
                    return@launch
                }
                recorder.startRecording()
                val bytes = ByteArray(4096)
                while (isActive) {
                    val count = recorder.read(bytes, 0, bytes.size, AudioRecord.READ_NON_BLOCKING)
                    if (count <= 0) { delay(12); continue }
                    val samples = FloatArray(count / 2)
                    for (i in samples.indices) {
                        val low = bytes[i * 2].toInt() and 0xff
                        val high = bytes[i * 2 + 1].toInt()
                        val pcm = (high shl 8) or low
                        samples[i] = pcm / 32768f
                    }
                    val analysis = SingingPitchAnalyzer.analyze(samples, sampleRate, target)
                    withContext(Dispatchers.Main) { result = analysis }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                withContext(Dispatchers.Main) { error = "Microphone permission is required."; listening = false }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = e.message ?: "Microphone capture failed."; listening = false }
            } finally {
                runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
                recorder.release()
                withContext(Dispatchers.Main) { listening = false }
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginCapture() else error = "Microphone permission was denied."
    }
    DisposableEffect(Unit) { onDispose { captureJob?.cancel() } }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back") }
                Column {
                    Text("Singing verification", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Live pitch check · processed on this phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("Sing a steady note. NOVA compares your voice with the target frequency and shows whether the pitch is in tune.")
            OutlinedTextField(
                value = targetHz,
                onValueChange = { targetHz = it.filter { ch -> ch.isDigit() || ch == '.' }.take(7) },
                label = { Text("Target pitch (Hz)") },
                supportingText = { Text("Example: 440 Hz = A4") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    if (listening) stopCapture()
                    else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) beginCapture()
                    else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Mic, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text(if (listening) "Stop checking" else "Start singing check")
            }
            if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
            val pitch = result
            Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (listening) "LISTENING" else "PITCH RESULT", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(
                        pitch?.frequencyHz?.let { "${it.roundToInt()} Hz" } ?: "Sing a note",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        when {
                            pitch?.frequencyHz == null -> "No stable pitch detected yet."
                            pitch.inTune == true -> "In tune ✓"
                            else -> "Keep adjusting your pitch"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    pitch?.centsFromTarget?.let { Text("Offset: ${if (it >= 0) "+" else ""}${it.roundToInt()} cents") }
                    pitch?.let { Text("Pitch confidence: ${(it.confidence * 100).roundToInt()}%") }
                }
            }
            Text(
                "Audio is analysed in memory and is not saved or uploaded. This checks pitch against the note you enter; it does not yet score lyrics or full-song timing.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
