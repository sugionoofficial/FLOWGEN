package com.flowgen.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.flowgen.ai.account.ProviderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val CtBg = Color(0xFF09090B)
private val CtPanel = Color(0xFF17171C)
private val CtPanel2 = Color(0xFF1F1F26)
private val CtAccent = Color(0xFFFF3038)
private val CtMuted = Color(0xFF96969F)
private val CtGreen = Color(0xFF39FF88)
private val CtGold = Color(0xFFFFC24B)

private val CtPlatforms = listOf(
    "tiktok" to "TikTok",
    "reels" to "Reels",
    "shorts" to "Shorts",
    "general" to "Umum"
)
private val CtLanguages = listOf(
    "id" to "Indonesia",
    "en" to "English",
    "jv" to "Jawa",
    "su" to "Sunda"
)

/** 00:12 — format ringkas untuk chip durasi. */
private fun fmtShort(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val m = t / 60_000
    val s = (t / 1000) % 60
    return if (m > 0) "%d:%02d".format(m, s) else "%ds".format(s)
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "—"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1) "%.1f MB".format(mb) else "%.0f KB".format(kb)
}

/** Simpan SRT/VTT ke Downloads/FLOWGEN, bukan ke koleksi Images. */
private fun saveSubtitleDocument(context: Context, file: File, displayName: String): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/FLOWGEN")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Penyimpanan menolak membuat file subtitle.")
        try {
            resolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
                ?: error("Tidak dapat menulis file subtitle.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return "${Environment.DIRECTORY_DOWNLOADS}/FLOWGEN/$displayName"
    }
    val root = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
    val dir = File(root, "FLOWGEN").apply { mkdirs() }
    val target = File(dir, displayName)
    file.copyTo(target, overwrite = true)
    return target.absolutePath
}

private suspend fun exportClipToGallery(
    context: Context,
    source: VideoInfo,
    startMs: Long,
    endMs: Long,
    clipNumber: Int,
    subtitles: List<ClipSubtitle>,
    words: List<ClipWord>,
    subtitleStyle: ClipSubtitleStyle,
    jumpCut: ClipJumpCut?,
    jumpCutEnabled: Boolean,
    reframeEnabled: Boolean,
    onProgress: (Float) -> Unit
): String = withContext(Dispatchers.IO) {
    require(startMs >= 0L && endMs > startMs && endMs <= source.durationMs) { "Rentang waktu klip di luar durasi video." }
    val safeBase = source.name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").take(30).ifBlank { "video" }
    val clipRange = ClipRange(startMs, endMs)
    val spans = clipExportSpans(clipRange, jumpCut, jumpCutEnabled)

    val (file, ext) = if (!reframeEnabled && spans.size == 1) {
        // Jalur tunggal terverifikasi: tanpa jump-cut & tanpa reframe.
        trimVideoAccurate(
            context,
            source.uri,
            spans[0].startMs,
            spans[0].endMs,
            onProgress,
            maxOf(500L, source.frameMs * 2L),
            clipSubtitleEffects(subtitles, spans[0].startMs, spans[0].endMs, source.width, source.height, subtitleStyle, words)
        )
    } else {
        // Jump-cut multi-segmen dan/atau reframe 9:16 yang mengikuti subjek.
        val segments = if (reframeEnabled) {
            val detector = createSubjectDetector(context)
            val track = trackSubject(context, source.uri, clipRange, detector)
            var outputOffset = 0L
            spans.map { span ->
                val localKeys = track
                    .filter { it.tMs in (span.startMs - 1_500L)..(span.endMs + 1_500L) }
                    .map { SubjectPoint(it.tMs - span.startMs, it.cx, it.cy) }
                    .ifEmpty { listOf(SubjectPoint(0L, 0.5f, 0.5f)) }
                val effects = buildList<androidx.media3.common.Effect> {
                    add(CropTrackEffect(localKeys, source.width, source.height, outputOffset))
                    add(
                        androidx.media3.effect.Presentation.createForWidthAndHeight(
                            1080, 1920, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
                        )
                    )
                    addAll(clipSubtitleEffects(subtitles, span.startMs, span.endMs, 1080, 1920, subtitleStyle, words, outputOffset))
                }
                outputOffset += span.durationMs
                ExportSegment(span, effects)
            }
        } else {
            var outputOffset = 0L
            spans.map { span ->
                val effects = clipSubtitleEffects(
                    subtitles, span.startMs, span.endMs, source.width, source.height,
                    subtitleStyle, words, outputOffset
                )
                outputOffset += span.durationMs
                ExportSegment(span, effects)
            }
        }
        exportClipSegmentsAccurate(context, source.uri, segments, onProgress)
    }
    try {
        val name = "flowgen_clip_${safeBase}_${startMs / 1000}s-${endMs / 1000}s_${clipNumber}_${System.currentTimeMillis() % 100000}.$ext"
        saveToGalleryFile(context, file, name, if (ext == "webm") "video/webm" else "video/mp4", true)
    } finally {
        file.delete()
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ClipToolScreen(
    padding: PaddingValues,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadingInfo by remember { mutableStateOf(false) }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var platform by remember { mutableStateOf("tiktok") }
    var language by remember { mutableStateOf("id") }
    var maxClips by remember { mutableFloatStateOf(5f) }
    var analyzing by remember { mutableStateOf(false) }
    var progressLabel by remember { mutableStateOf("") }
    var analysis by remember { mutableStateOf<ClipAnalysis?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var cutting by remember { mutableStateOf(false) }
    var cutProgress by remember { mutableFloatStateOf(0f) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf(true) }
    var subtitleFormat by remember { mutableStateOf("srt") }
    var copiedLabel by remember { mutableStateOf<String?>(null) }

    var selectedClips by remember { mutableStateOf<Set<ClipSuggestion>>(emptySet()) }
    var preview by remember { mutableStateOf<ClipPreviewRange?>(null) }
    var subtitleStyle by remember { mutableStateOf(ClipSubtitleStyle.BOLD) }
    var burnSubtitles by remember { mutableStateOf(true) }
    var jumpCutEnabled by remember { mutableStateOf(true) }
    var reframeEnabled by remember { mutableStateOf(true) }
    var subtitleStatus by remember { mutableStateOf("") }

    androidx.compose.runtime.DisposableEffect(videoView) {
        val view = videoView
        onDispose { view?.stopPlayback() }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle, videoView) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) { videoView?.pause(); playing = false }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    fun openPreview(startMs: Long, endMs: Long, title: String) {
        videoView?.pause()
        playing = false
        preview = ClipPreviewRange(startMs, endMs, title)
    }

    fun loadVideo(uri: Uri) {
        videoView?.stopPlayback()
        selectedClips = emptySet()
        subtitleStatus = ""
        preview = null
        loadingInfo = true
        loadError = null
        info = null
        videoView = null
        playing = false
        resultText = null
        analysis = null
        error = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { readVideoInfo(context, uri) } }
                .onSuccess {
                    info = it
                    playing = false
                }
                .onFailure { loadError = it.message ?: "Video tidak dapat dibaca." }
            loadingInfo = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        loadVideo(uri)
    }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (cm == null) {
            Toast.makeText(context, "Clipboard tidak tersedia.", Toast.LENGTH_SHORT).show()
            return
        }
        cm.setPrimaryClip(ClipData.newPlainText("flowgen-clip", text))
        copiedLabel = label
        Toast.makeText(context, "$label tersalin — siap ditempel.", Toast.LENGTH_SHORT).show()
    }

    fun analyze() {
        val src = info ?: return
        if (analyzing || cutting) return
        videoView?.pause()
        playing = false
        analysis = null
        selectedClips = emptySet()
        subtitleStatus = ""
        analyzing = true
        error = null
        resultText = null
        progressLabel = "Mentranskripsikan ucapan video…"
        scope.launch {
            try {
                // 1. Transkrip ucapan (Whisper) — kata per kata berwaktu.
                val transcript = transcribeClipAudio(context, src.uri) { progressLabel = it }
                if (transcript.words.isEmpty()) {
                    error = "Video ini tidak memiliki ucapan yang dapat dianalisis. Clip discovery memerlukan transkrip ucapan."
                    analyzing = false
                    progressLabel = ""
                    return@launch
                }
                // 2. Mesin skor viralitas (clip-discover) berbasis transkrip.
                progressLabel = "Mesin viralitas menganalisis ${transcript.words.size} kata & mencari hook terbaik…"
                val wordsArr = JSONArray()
                transcript.words.forEach {
                    wordsArr.put(JSONObject().put("start_ms", it.startMs).put("end_ms", it.endMs).put("word", it.text))
                }
                val body = JSONObject()
                    .put("duration_ms", src.durationMs)
                    .put("words", wordsArr)
                    .put("language", language)
                    .put("target_platform", platform)
                    .put("max_clips", maxClips.toInt().coerceIn(1, 10))
                val res = ProviderRepository.clipDiscover(body)
                analysis = parseClipAnalysis(res)
                subtitleStatus = if (analysis?.subtitles.isNullOrEmpty()) {
                    "Transkrip tidak menghasilkan baris subtitle."
                } else {
                    "${analysis?.subtitles?.size} baris subtitle dari ucapan video • ${transcript.words.size} kata."
                }
                progressLabel = ""
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Gagal menganalisis video: ${e.message ?: e}"
                progressLabel = ""
            }
            analyzing = false
        }
    }

    fun cutClip(startMs: Long, endMs: Long) {
        val src = info ?: return
        if (cutting || analyzing) return
        videoView?.pause()
        playing = false
        val a = analysis
        val cues = if (burnSubtitles) a?.subtitles.orEmpty() else emptyList()
        val words = a?.words.orEmpty()
        val style = subtitleStyle
        val jump = a?.jumpCut
        cutting = true
        cutProgress = 0f
        resultText = null
        scope.launch {
            val res = runCatching {
                exportClipToGallery(context, src, startMs, endMs, 1, cues, words, style, jump, jumpCutEnabled, reframeEnabled) { p ->
                    scope.launch { cutProgress = p }
                }
            }
            cutting = false
            res.onSuccess { where -> resultOk = true; resultText = "Klip ${fmtShort(startMs)}–${fmtShort(endMs)} tersimpan ke $where" }
                .onFailure { err -> resultOk = false; resultText = "Gagal memotong klip: " + (err.message ?: err.javaClass.simpleName) }
        }
    }

    fun cutAllClips() {
        val src = info ?: return
        val suggestions = analysis?.clips.orEmpty().filter { it in selectedClips }
        if (cutting || analyzing || suggestions.isEmpty()) return
        videoView?.pause()
        playing = false
        val cues = if (burnSubtitles) analysis?.subtitles.orEmpty() else emptyList()
        val words = analysis?.words.orEmpty()
        val style = subtitleStyle
        val jump = analysis?.jumpCut
        cutting = true
        cutProgress = 0f
        resultText = null
        scope.launch {
            var saved = 0
            val failures = mutableListOf<String>()
            suggestions.forEachIndexed { index, clip ->
                val res = runCatching {
                    exportClipToGallery(context, src, clip.startMs, clip.endMs, index + 1, cues, words, style, jump, jumpCutEnabled, reframeEnabled) { p ->
                        scope.launch { cutProgress = ((index + p) / suggestions.size).coerceIn(0f, 1f) }
                    }
                }
                res.onSuccess { saved++ }
                    .onFailure { err -> failures += "Klip ${index + 1}: ${err.message ?: err.javaClass.simpleName}" }
            }
            cutting = false
            cutProgress = 1f
            resultOk = failures.isEmpty()
            resultText = if (failures.isEmpty()) {
                "$saved klip AI berhasil dipotong sesuai rentang waktu dan disimpan ke Movies/FLOWGEN."
            } else {
                "$saved dari ${suggestions.size} klip tersimpan. Gagal: ${failures.joinToString("; ")}"
            }
        }
    }

    fun saveSubtitles() {
        val a = analysis ?: return
        val text = if (subtitleFormat == "vtt") buildVtt(a.subtitles) else buildSrt(a.subtitles)
        scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    val ext = subtitleFormat
                    val file = File(context.cacheDir, "flowgen_subtitle_${System.currentTimeMillis()}.$ext")
                    file.writeText(text, Charsets.UTF_8)
                    try {
                        val base = (info?.name ?: "video").substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").take(30).ifBlank { "video" }
                        saveSubtitleDocument(context, file, "flowgen_subtitle_${base}.$ext")
                    } finally { file.delete() }
                }
            }
            res.onSuccess { where -> resultOk = true; resultText = "Subtitle .$subtitleFormat tersimpan ke $where" }
                .onFailure { err -> resultOk = false; resultText = "Gagal menyimpan subtitle: " + (err.message ?: err.javaClass.simpleName) }
        }
    }

    val current = info
    val result = analysis

    preview?.let { range ->
        current?.let { src -> ClipPreviewDialog(src.uri, range, result?.subtitles.orEmpty(), subtitleStyle, burnSubtitles) { preview = null } }
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(
            Modifier.fillMaxSize().background(CtBg).padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ---- Header ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                    Icon(Icons.Default.ArrowBack, null, tint = CtAccent, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("KEMBALI", color = CtAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp)).background(CtAccent.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = CtGold, modifier = Modifier.size(11.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("AI CLIP MAKER", color = CtGold, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                }
            }
            Text("Clip Otomatis dengan AI", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                "Tempel link TikTok / Facebook / YouTube atau pilih video dari galeri. AI membaca ucapan video (Whisper), mesin viralitas mencari hook & klip terbaik dari transkrip, lengkap dengan caption dan subtitle siap tempel.",
                color = CtMuted, fontSize = 10.sp, lineHeight = 13.sp
            )
            Text(
                "Analisis 100% berbasis transkrip ucapan (bukan tebakan frame): video tanpa ucapan tidak menghasilkan saran klip. Ekspor mendukung jump-cut otomatis dan reframe 9:16 yang mengikuti subjek.",
                color = CtMuted, fontSize = 8.sp, lineHeight = 11.sp
            )

            // ---- Langkah 1: sumber video ----
            SectionLabel("1 • SUMBER VIDEO")
            VideoUrlImportRow(
                enabled = !analyzing && !cutting && !loadingInfo,
                accent = CtAccent,
                muted = CtMuted,
                onDownloaded = { uri, _ -> loadVideo(uri) }
            )
            Button(
                onClick = { picker.launch(arrayOf("video/*")) },
                enabled = !analyzing && !cutting && !loadingInfo,
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (current == null) CtAccent else Color(0xFF292930)),
                shape = RoundedCornerShape(9.dp)
            ) {
                Icon(Icons.Default.Movie, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.size(6.dp))
                Text(if (current == null) "PILIH VIDEO DARI GALERI" else "GANTI VIDEO", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            if (loadingInfo) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = CtAccent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Membaca info video…", color = CtMuted, fontSize = 9.sp)
                }
            }
            loadError?.let { Text(it, color = Color(0xFFFF7779), fontSize = 9.sp) }

            // ---- Langkah 2: preview + opsi ----
            if (current != null) {
                SectionLabel("2 • PRATINJAU & OPSI")
                Box(
                    Modifier.fillMaxWidth().aspectRatio(current.displayRatio.coerceIn(0.4f, 2.5f)).heightIn(max = 300.dp)
                        .clip(RoundedCornerShape(10.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(current.uri)
                                setOnPreparedListener { it.isLooping = true }
                                setOnCompletionListener { playing = false }
                            }
                        },
                        update = { v ->
                            videoView = v
                            if (v.getTag() != current.uri) {
                                v.setVideoURI(current.uri)
                                v.setTag(current.uri)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    IconButton(
                        onClick = {
                            val v = videoView ?: return@IconButton
                            if (v.isPlaying) { v.pause(); playing = false } else { v.start(); playing = true }
                        },
                        modifier = Modifier.align(Alignment.Center).size(48.dp)
                            .clip(RoundedCornerShape(24.dp)).background(Color(0xAA000000))
                    ) {
                        Icon(
                            if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            null, tint = Color.White, modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoChip("Durasi ${fmtShort(current.durationMs)}")
                    if (current.width > 0 && current.height > 0) InfoChip("${current.width}×${current.height}")
                    InfoChip(formatBytes(current.sizeBytes))
                }

                Text("PLATFORM TUJUAN", color = CtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CtPlatforms.forEach { (key, label) ->
                        FilterChip(
                            selected = platform == key,
                            onClick = { platform = key },
                            label = { Text(label, fontSize = 9.sp) },
                            modifier = Modifier.height(26.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CtAccent.copy(alpha = 0.22f),
                                selectedLabelColor = Color.White,
                                labelColor = CtMuted
                            )
                        )
                    }
                }
                Text("BAHASA SUBTITLE", color = CtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    CtLanguages.forEach { (key, label) ->
                        FilterChip(
                            selected = language == key,
                            onClick = { language = key },
                            label = { Text(label, fontSize = 9.sp) },
                            modifier = Modifier.height(26.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CtAccent.copy(alpha = 0.22f),
                                selectedLabelColor = Color.White,
                                labelColor = CtMuted
                            )
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("JUMLAH KLIP", color = CtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                    Spacer(Modifier.weight(1f))
                    Text("${maxClips.toInt()} klip", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = maxClips,
                    onValueChange = { maxClips = it },
                    valueRange = 1f..10f,
                    steps = 8,
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    colors = SliderDefaults.colors(thumbColor = CtAccent, activeTrackColor = CtAccent, inactiveTrackColor = Color(0xFF33333A))
                )

                // ---- Langkah 3: analisis ----
                SectionLabel("3 • ANALISIS AI")
                Button(
                    onClick = { analyze() },
                    enabled = !analyzing && !cutting,
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CtAccent),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (analyzing) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                    } else {
                        Icon(Icons.Default.Bolt, null, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.size(6.dp))
                    Text(if (analyzing) "AI SEDANG MENGANALISIS…" else "ANALISIS DENGAN AI", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (analyzing && progressLabel.isNotBlank()) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp), color = CtAccent)
                    Text(progressLabel, color = CtMuted, fontSize = 9.sp)
                }
                error?.let { Text(it, color = Color(0xFFFF7779), fontSize = 9.sp) }
            }

            // ---- Langkah 4: hasil ----
            if (result != null) {
                SectionLabel("4 • HASIL AI")
                if (result.summary.isNotBlank()) {
                    Surface(color = CtPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AutoAwesome, null, tint = CtGold, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.size(5.dp))
                                Text("RINGKASAN VIDEO", color = CtGold, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                            }
                            Text(result.summary, color = Color.White, fontSize = 11.sp, lineHeight = 15.sp)
                            Text(
                                "Mesin ${result.engine.ifBlank { "flowgen-clip-transcript-v1" }} • ${result.words.size} kata transkrip",
                                color = CtMuted, fontSize = 8.sp
                            )
                        }
                    }
                }

                Text("GAYA CAPTION & SUBTITLE", color = CtGold, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ClipSubtitleStyle.entries.forEach { style ->
                        FilterChip(selected = subtitleStyle == style, enabled = !cutting,
                            onClick = { subtitleStyle = style }, label = { Text(style.label, fontSize = 10.sp, color = Color(style.foreground)) })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = burnSubtitles, enabled = !cutting,
                        onCheckedChange = { burnSubtitles = it })
                    Text("Tempel subtitle ke video saat disimpan", color = Color.White, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = jumpCutEnabled, enabled = !cutting,
                        onCheckedChange = { jumpCutEnabled = it })
                    Text("Rapatkan jeda hening (smart jump-cut)", color = Color.White, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = reframeEnabled, enabled = !cutting,
                        onCheckedChange = { reframeEnabled = it })
                    Text("Auto-reframe 9:16 mengikuti subjek", color = Color.White, fontSize = 11.sp)
                }
                Text(subtitleStatus.ifBlank { "Subtitle ucapan dibuat otomatis dari transkrip." }, color = CtMuted, fontSize = 10.sp)
                Text("Gaya berlaku pada pratinjau & video. SRT/VTT hanya teks + waktu, tanpa gaya.", color = CtMuted, fontSize = 9.sp)
                TextButton(onClick = { analyze() }, enabled = !analyzing && !cutting) { Text("ANALISIS ULANG", fontSize = 10.sp) }

                // Hook
                if (result.hooks.isNotEmpty()) {
                    Text("HOOK TERBAIK", color = CtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                    result.hooks.forEach { hook ->
                        HookCard(
                            hook = hook,
                            uri = current?.uri,
                            cutting = cutting || analyzing,
                            onPreview = { openPreview(hook.startMs, hook.endMs, hook.title) },
                            onCut = { cutClip(hook.startMs, hook.endMs) }
                        )
                    }
                }

                // Saran klip
                if (result.clips.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("SARAN KLIP SIAP POSTING", color = CtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${result.clips.size} BAGIAN", color = CtGold, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { cutAllClips() },
                        enabled = !cutting && !analyzing && selectedClips.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = CtAccent),
                        shape = RoundedCornerShape(9.dp)
                    ) {
                        Icon(Icons.Default.ContentCut, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("SIMPAN ${selectedClips.size} KLIP TERPILIH", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                    Text("Putar dulu, lalu centang klip yang ingin diunduh.", color = CtMuted, fontSize = 10.sp)
                    TextButton(enabled = !cutting && !analyzing, onClick = {
                        selectedClips = if (selectedClips.size == result.clips.size) emptySet() else result.clips.toSet()
                    }) { Text(if (selectedClips.size == result.clips.size) "BATAL PILIH SEMUA" else "PILIH SEMUA", fontSize = 10.sp) }
                    result.clips.forEach { clip ->
                        ClipCard(
                            clip = clip,
                            uri = current?.uri,
                            cutting = cutting || analyzing,
                            selected = clip in selectedClips,
                            onSelect = { selectedClips = if (clip in selectedClips) selectedClips - clip else selectedClips + clip },
                            onPreview = { openPreview(clip.startMs, clip.endMs, clip.title) },
                            copied = copiedLabel == "Caption",
                            onCopyCaption = { copyText("Caption", buildCaption(clip)) },
                            onCut = { cutClip(clip.startMs, clip.endMs) }
                        )
                    }
                }

                // Subtitle
                Text("SUBTITLE SIAP TEMPEL", color = CtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                if (result.subtitles.isEmpty()) {
                    Text(
                        "Belum ada subtitle ucapan. Lihat status transkripsi di atas; pratinjau dan simpan tanpa subtitle tetap tersedia.",
                        color = CtMuted, fontSize = 9.sp, lineHeight = 12.sp
                    )
                } else {
                    Surface(color = CtPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Subtitles, null, tint = CtAccent, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(5.dp))
                                Text("${result.subtitles.size} baris subtitle", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                listOf("srt" to "SRT", "vtt" to "VTT").forEach { (key, label) ->
                                    FilterChip(
                                        selected = subtitleFormat == key,
                                        onClick = { subtitleFormat = key },
                                        label = { Text(label, fontSize = 9.sp) },
                                        modifier = Modifier.height(24.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CtAccent.copy(alpha = 0.22f),
                                            selectedLabelColor = Color.White,
                                            labelColor = CtMuted
                                        )
                                    )
                                    Spacer(Modifier.size(4.dp))
                                }
                            }
                            Box(
                                Modifier.fillMaxWidth().heightIn(max = 140.dp)
                                    .clip(RoundedCornerShape(8.dp)).background(Color(0xFF0D0D10))
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp)
                            ) {
                                Text(
                                    if (subtitleFormat == "vtt") buildVtt(result.subtitles) else buildSrt(result.subtitles),
                                    color = Color(0xFFD8D8DE),
                                    fontSize = 9.sp,
                                    lineHeight = 13.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = {
                                        copyText(
                                            "Subtitle",
                                            if (subtitleFormat == "vtt") buildVtt(result.subtitles) else buildSrt(result.subtitles)
                                        )
                                    },
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = CtAccent),
                                    shape = RoundedCornerShape(9.dp)
                                ) {
                                    Icon(
                                        if (copiedLabel == "Subtitle") Icons.Default.Check else Icons.Default.ContentCopy,
                                        null, modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(Modifier.size(5.dp))
                                    Text("SALIN SUBTITLE", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { saveSubtitles() },
                                    modifier = Modifier.weight(1f).height(34.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
                                    shape = RoundedCornerShape(9.dp)
                                ) {
                                    Icon(Icons.Default.Download, null, modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.size(5.dp))
                                    Text("SIMPAN .$subtitleFormat", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (cutting) {
                    LinearProgressIndicator(progress = { cutProgress }, modifier = Modifier.fillMaxWidth().height(3.dp), color = CtGreen)
                    Text("Memotong klip tanpa kompres ulang…", color = CtMuted, fontSize = 9.sp)
                }
            }

            resultText?.let {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                        .background(if (resultOk) CtGreen.copy(alpha = 0.12f) else Color(0xFFFF3038).copy(alpha = 0.12f))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (resultOk) Icons.Default.Check else Icons.Default.Bolt,
                        null,
                        tint = if (resultOk) CtGreen else Color(0xFFFF7779),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(it, color = if (resultOk) CtGreen else Color(0xFFFF7779), fontSize = 9.sp, lineHeight = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = CtAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
}

@Composable
private fun InfoChip(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(CtPanel2).padding(horizontal = 7.dp, vertical = 4.dp)
    ) {
        Text(text, color = Color(0xFFD8D8DE), fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HookCard(hook: ClipHook, uri: Uri?, cutting: Boolean, onPreview: () -> Unit, onCut: () -> Unit) {
    val context = LocalContext.current
    var thumb by remember(uri, hook.startMs) { mutableStateOf<ImageBitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(uri, hook.startMs) {
        val u = uri ?: return@LaunchedEffect
        thumb = withContext(Dispatchers.IO) { grabFrame(context, u, hook.startMs, 360) }?.asImageBitmap()
    }
    Surface(color = CtPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 64.dp, height = 44.dp).clip(RoundedCornerShape(7.dp)).background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                thumb?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (thumb == null) Icon(Icons.Default.Bolt, null, tint = CtGold, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Bolt, null, tint = CtGold, modifier = Modifier.size(11.dp))
                    Spacer(Modifier.size(3.dp))
                    Text(
                        hook.title.ifBlank { "Hook" },
                        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Text(
                    "${fmtShort(hook.startMs)} – ${fmtShort(hook.endMs)} • ${fmtShort(hook.endMs - hook.startMs)}",
                    color = CtGold, fontSize = 8.sp, fontWeight = FontWeight.Bold
                )
                if (hook.why.isNotBlank()) {
                    Text(hook.why, color = CtMuted, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onPreview) { Icon(Icons.Default.PlayArrow, "Putar hook", tint = CtGreen) }
            Spacer(Modifier.size(8.dp))
            Button(
                onClick = onCut,
                enabled = !cutting,
                modifier = Modifier.height(30.dp),
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = CtAccent),
                shape = RoundedCornerShape(8.dp)
            ) {
                Icon(Icons.Default.ContentCut, null, modifier = Modifier.size(12.dp))
                Spacer(Modifier.size(4.dp))
                Text("POTONG", fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ClipCard(
    clip: ClipSuggestion,
    uri: Uri?,
    cutting: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    copied: Boolean,
    onCopyCaption: () -> Unit,
    onCut: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(uri, clip.startMs) { mutableStateOf<ImageBitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(uri, clip.startMs) {
        val u = uri ?: return@LaunchedEffect
        thumb = withContext(Dispatchers.IO) { grabFrame(context, u, clip.startMs, 360) }?.asImageBitmap()
    }
    val scoreColor = when {
        clip.score >= 85 -> CtGreen
        clip.score >= 65 -> CtGold
        else -> CtMuted
    }
    Surface(color = CtPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(width = 76.dp, height = 52.dp).clip(RoundedCornerShape(7.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    thumb?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    if (thumb == null) Icon(Icons.Default.Movie, null, tint = CtMuted, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(clip.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Schedule, null, tint = CtMuted, modifier = Modifier.size(10.dp))
                        Spacer(Modifier.size(3.dp))
                        Text(
                            "${fmtShort(clip.startMs)} – ${fmtShort(clip.endMs)} • ${fmtShort(clip.durationMs)}",
                            color = CtMuted, fontSize = 8.sp
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${clip.score}", color = scoreColor, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("SKOR AI", color = CtMuted, fontSize = 6.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
                }
            }
            if (clip.caption.isNotBlank()) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF0D0D10)).padding(9.dp)
                ) {
                    Text(clip.caption, color = Color(0xFFD8D8DE), fontSize = 9.sp, lineHeight = 13.sp)
                }
            }
            if (clip.why.isNotBlank()) {
                Text(
                    (if (clip.hookType.isNotBlank()) "[${clip.hookType}] " else "") + clip.why,
                    color = CtGold, fontSize = 8.sp, lineHeight = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis
                )
            }
            if (clip.hashtags.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Tag, null, tint = CtAccent, modifier = Modifier.size(10.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(
                        clip.hashtags.joinToString(" ") { "#" + it },
                        color = CtAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked = selected, onCheckedChange = { onSelect() }, enabled = !cutting)
                Text("Pilih unduh", color = Color.White, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onPreview) {
                    Icon(Icons.Default.PlayArrow, null, tint = CtGreen)
                    Text("PUTAR KLIP", color = CtGreen, fontSize = 11.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onCopyCaption,
                    modifier = Modifier.weight(1f).height(32.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(
                        if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                        null, modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text("SALIN CAPTION", fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onCut,
                    enabled = !cutting,
                    modifier = Modifier.weight(1f).height(32.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CtAccent,
                        disabledContainerColor = Color(0xFF3A2A2C)
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.ContentCut, null, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("POTONG & SIMPAN", fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** Caption + hashtag siap tempel ke TikTok/Reels/Shorts. */
private fun buildCaption(clip: ClipSuggestion): String = buildString {
    append(clip.caption)
    if (clip.hashtags.isNotEmpty()) {
        if (isNotEmpty()) append("\n\n")
        append(clip.hashtags.joinToString(" ") { "#" + it })
    }
}
