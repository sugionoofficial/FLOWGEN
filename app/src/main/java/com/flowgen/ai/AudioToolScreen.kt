package com.flowgen.ai

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AtBg = Color(0xFF09090B)
private val AtPanel = Color(0xFF17171C)
private val AtAccent = Color(0xFFFF3038)
private val AtMuted = Color(0xFF96969F)
private val AtGreen = Color(0xFF39FF88)
private val AtCyan = Color(0xFF22D3EE)

private fun atTime(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    return "%02d:%02d.%d".format(t / 60_000, (t / 1000) % 60, (t % 1000) / 100)
}

private fun atSize(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

/**
 * Tools → Ambil Audio: ambil audio dari video (upload atau link TikTok / Facebook / YouTube),
 * pilih rentang, simpan sebagai M4A (kualitas asli) atau WAV.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioToolScreen(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<AudioExtractEngine.SourceInfo?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var start by remember { mutableFloatStateOf(0f) }
    var end by remember { mutableFloatStateOf(0f) }
    var format by remember { mutableStateOf(AudioExtractEngine.Format.MP3) }
    var mp3Kbps by remember { mutableStateOf(320) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var result by remember { mutableStateOf<AudioExtractEngine.Result?>(null) }
    var savedAt by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var previewPlaying by remember { mutableStateOf(false) }
    var resultPlaying by remember { mutableStateOf(false) }
    var resultPos by remember { mutableFloatStateOf(0f) }
    val player = remember { arrayOfNulls<MediaPlayer>(1) }

    fun stopResult() {
        runCatching { player[0]?.release() }
        player[0] = null
        resultPlaying = false
        resultPos = 0f
    }
    DisposableEffect(Unit) { onDispose { runCatching { player[0]?.release() }; player[0] = null } }
    BackHandler { if (!busy) onBack() }

    fun load(uri: Uri) {
        stopResult()
        runCatching { videoView?.pause() }
        previewPlaying = false
        loading = true
        loadError = null
        result = null
        savedAt = null
        errorText = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { AudioExtractEngine.probe(context, uri) } }
                .onSuccess {
                    info = it
                    start = 0f
                    end = it.durationMs.toFloat()
                    if (!it.hasAudio) loadError = "Video ini tidak memiliki audio."
                }
                .onFailure { info = null; loadError = "Video tidak dapat dibaca: " + (it.message ?: "") }
            loading = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        load(uri)
    }

    // Pratinjau video berhenti di akhir rentang.
    LaunchedEffect(previewPlaying) {
        while (previewPlaying) {
            val v = videoView ?: break
            val pos = runCatching { v.currentPosition.toLong() }.getOrDefault(0L)
            if (pos >= end.toLong() || !v.isPlaying) { runCatching { v.pause() }; previewPlaying = false; break }
            delay(80)
        }
    }
    // Posisi pemutar hasil.
    LaunchedEffect(resultPlaying) {
        while (resultPlaying) {
            val mp = player[0] ?: break
            val d = runCatching { mp.duration }.getOrDefault(0)
            if (d > 0) resultPos = runCatching { mp.currentPosition.toFloat() / d }.getOrDefault(0f)
            delay(150)
        }
    }

    val current = info
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(
            Modifier.fillMaxSize().background(AtBg).padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { if (!busy) onBack() }, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                    Icon(Icons.Default.ArrowBack, null, tint = AtAccent, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("KEMBALI", color = AtAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Text("AUDIO TOOLS", color = AtAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            Text("Ambil audio dari video", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                "Upload video atau tempel link TikTok (video/musik) / Facebook / YouTube, pilih bagiannya, lalu simpan audionya (MP3 / M4A / WAV).",
                color = AtMuted, fontSize = 10.sp, lineHeight = 13.sp
            )

            Button(
                onClick = { picker.launch(arrayOf("video/*")) },
                enabled = !busy && !loading,
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (current == null) AtAccent else Color(0xFF292930)),
                shape = RoundedCornerShape(9.dp)
            ) {
                Icon(Icons.Default.Movie, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.size(6.dp))
                Text(if (current == null) "UPLOAD VIDEO" else "GANTI VIDEO", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            VideoUrlImportRow(enabled = !busy && !loading, accent = AtAccent, muted = AtMuted, allowAudioOnly = true) { uri, _ -> load(uri) }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = AtAccent)
            loadError?.let { Text(it, color = Color(0xFFFF7779), fontSize = 10.sp) }

            if (current != null) {
                Surface(color = AtPanel, shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(current.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(
                                atTime(current.durationMs),
                                "Audio " + current.codecLabel,
                                current.sampleRate.takeIf { it > 0 }?.let { "${it / 1000.0} kHz".replace(".0 ", " ") },
                                when (current.channels) { 0 -> null; 1 -> "mono"; 2 -> "stereo"; else -> "${current.channels} ch" },
                                current.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
                                current.sizeBytes.takeIf { it > 0 }?.let { atSize(it) }
                            ).joinToString(" • "),
                            color = AtMuted, fontSize = 9.sp
                        )
                    }
                }

                if (current.hasVideo) {
                    Box(
                        Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    tag = current.uri
                                    setOnErrorListener { _, _, _ -> previewPlaying = false; true }
                                    setOnPreparedListener { mp -> mp.isLooping = false; seekTo(start.toInt().coerceAtLeast(1)) }
                                    setOnCompletionListener { previewPlaying = false }
                                    setVideoURI(current.uri)
                                    videoView = this
                                }
                            },
                            update = { view ->
                                if (view.tag != current.uri) { view.tag = current.uri; view.setVideoURI(current.uri) }
                                videoView = view
                            },
                            onRelease = { view -> runCatching { view.stopPlayback() }; videoView = null },
                            modifier = Modifier.fillMaxWidth().aspectRatio(current.displayRatio.coerceIn(0.4f, 2.5f))
                        )
                    }
                }

                if (current.hasAudio) {
                    Surface(color = AtPanel, shape = RoundedCornerShape(10.dp)) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("BAGIAN AUDIO", color = AtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                            RangeSlider(
                                value = start..end.coerceAtLeast(start),
                                onValueChange = { r ->
                                    var s = r.start
                                    var e = r.endInclusive
                                    if (e - s < 500f) { if (s != start) s = (e - 500f).coerceAtLeast(0f) else e = (s + 500f).coerceAtMost(current.durationMs.toFloat()) }
                                    val startChanged = s != start
                                    start = s; end = e
                                    if (previewPlaying) { runCatching { videoView?.pause() }; previewPlaying = false }
                                    runCatching { videoView?.seekTo((if (startChanged) s else e).toInt()) }
                                },
                                valueRange = 0f..current.durationMs.toFloat(),
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                colors = SliderDefaults.colors(thumbColor = AtCyan, activeTrackColor = AtCyan, inactiveTrackColor = Color(0xFF33333A))
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    atTime(start.toLong()) + " – " + atTime(end.toLong()) + "  •  " + atTime((end - start).toLong()),
                                    color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f)
                                )
                                if (start > 0f || end < current.durationMs.toFloat()) {
                                    TextButton(
                                        onClick = { start = 0f; end = current.durationMs.toFloat() },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)
                                    ) { Text("SEMUA", color = AtCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold) }
                                }
                                if (current.hasVideo) {
                                    TextButton(
                                        onClick = {
                                            val v = videoView ?: return@TextButton
                                            if (previewPlaying) { runCatching { v.pause() }; previewPlaying = false }
                                            else { runCatching { v.seekTo(start.toInt()); v.start() }; previewPlaying = true }
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)
                                    ) { Text(if (previewPlaying) "JEDA" else "PUTAR BAGIAN", color = AtGreen, fontSize = 8.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("FORMAT", color = AtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                AudioExtractEngine.Format.entries.forEach { f ->
                                    FilterChip(
                                        selected = format == f,
                                        onClick = { format = f },
                                        enabled = !busy,
                                        label = { Text(f.label, fontSize = 9.sp) },
                                        modifier = Modifier.height(24.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = AtCyan.copy(alpha = 0.22f),
                                            selectedLabelColor = Color.White,
                                            labelColor = AtMuted
                                        )
                                    )
                                }
                            }
                            if (format == AudioExtractEngine.Format.MP3) {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("KUALITAS", color = AtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                    AudioExtractEngine.MP3_BITRATES.forEach { k ->
                                        FilterChip(
                                            selected = mp3Kbps == k,
                                            onClick = { mp3Kbps = k },
                                            enabled = !busy,
                                            label = { Text("$k kbps", fontSize = 9.sp) },
                                            modifier = Modifier.height(24.dp),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = AtCyan.copy(alpha = 0.22f),
                                                selectedLabelColor = Color.White,
                                                labelColor = AtMuted
                                            )
                                        )
                                    }
                                }
                            }
                            Button(
                                onClick = {
                                    val s = start.toLong()
                                    val e = end.toLong()
                                    val fmt = format
                                    val kbps = mp3Kbps
                                    stopResult()
                                    runCatching { videoView?.pause() }
                                    previewPlaying = false
                                    busy = true; progress = 0f; result = null; savedAt = null; errorText = null
                                    scope.launch {
                                        val res = runCatching {
                                            AudioExtractEngine.extract(context, current, s, e, fmt, kbps) { p -> progress = p }
                                        }
                                        busy = false
                                        res.onSuccess { result = it }
                                            .onFailure { err -> errorText = "Gagal mengambil audio: " + (err.message ?: err.javaClass.simpleName) }
                                    }
                                },
                                enabled = !busy && end - start >= 500f,
                                modifier = Modifier.fillMaxWidth().height(38.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AtAccent),
                                shape = RoundedCornerShape(9.dp)
                            ) {
                                Icon(Icons.Default.Audiotrack, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(
                                    if (busy) "MENGAMBIL AUDIO… " + (progress.coerceIn(0f, 1f) * 100).toInt() + "%" else "AMBIL AUDIO",
                                    fontSize = 10.sp, fontWeight = FontWeight.Bold
                                )
                            }
                            if (busy) LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = AtCyan)
                            errorText?.let { Text(it, color = Color(0xFFFF7779), fontSize = 9.sp) }
                        }
                    }
                }

                result?.let { r ->
                    val shape = RoundedCornerShape(12.dp)
                    Column(
                        Modifier.fillMaxWidth().clip(shape)
                            .background(Brush.linearGradient(listOf(Color(0xFF0F2A2F), Color(0xFF1A1424))))
                            .border(1.dp, AtCyan.copy(alpha = 0.45f), shape)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(AtCyan),
                                contentAlignment = Alignment.Center
                            ) {
                                IconButton(onClick = {
                                    val mp = player[0]
                                    if (mp != null && resultPlaying) { runCatching { mp.pause() }; resultPlaying = false; return@IconButton }
                                    runCatching {
                                        val m = mp ?: MediaPlayer().also { n ->
                                            n.setDataSource(r.file.absolutePath)
                                            n.setOnCompletionListener { resultPlaying = false; resultPos = 0f }
                                            n.prepare()
                                            player[0] = n
                                        }
                                        m.start()
                                        resultPlaying = true
                                        Unit
                                    }.onFailure { Toast.makeText(context, "Audio tidak bisa diputar.", Toast.LENGTH_SHORT).show() }
                                }, modifier = Modifier.size(38.dp)) {
                                    Icon(if (resultPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(22.dp))
                                }
                            }
                            Spacer(Modifier.size(9.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(r.file.name, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    atTime(r.durationMs) + " • " + r.format.ext.uppercase() + " • " + atSize(r.file.length()) +
                                        when (r.format) {
                                            AudioExtractEngine.Format.M4A -> if (r.lossless) " • kualitas asli" else " • AAC"
                                            AudioExtractEngine.Format.MP3 -> " • ${r.kbps} kbps"
                                            AudioExtractEngine.Format.WAV -> ""
                                        },
                                    color = AtMuted, fontSize = 8.sp
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { resultPos.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(3.dp), color = AtCyan, trackColor = Color(0xFF2A2A33)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = {
                                    runCatching { AudioExtractEngine.saveToMusic(context, r.file, r.format) }
                                        .onSuccess { savedAt = it; Toast.makeText(context, "Tersimpan ke $it", Toast.LENGTH_SHORT).show() }
                                        .onFailure { Toast.makeText(context, "Gagal menyimpan: " + (it.message ?: ""), Toast.LENGTH_LONG).show() }
                                },
                                enabled = savedAt == null,
                                modifier = Modifier.weight(1f).height(34.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AtAccent, disabledContainerColor = Color(0xFF26322B)),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.Save, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(5.dp))
                                Text(if (savedAt == null) "SIMPAN" else "TERSIMPAN", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val uri = FileProvider.getUriForFile(context, "com.flowgen.ai.fileprovider", r.file)
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = r.format.mime
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(send, "Bagikan audio").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }.onFailure { Toast.makeText(context, "Gagal membagikan: " + (it.message ?: ""), Toast.LENGTH_LONG).show() }
                                },
                                modifier = Modifier.weight(1f).height(34.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.Share, null, tint = AtCyan, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(5.dp))
                                Text("BAGIKAN", color = AtCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        savedAt?.let { Text("Tersimpan: $it", color = AtGreen, fontSize = 8.sp) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
