package com.flowgen.ai

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

private val VtBg = Color(0xFF09090B)
private val VtPanel = Color(0xFF17171C)
private val VtAccent = Color(0xFFFF3038)
private val VtMuted = Color(0xFF96969F)
private val VtGreen = Color(0xFF39FF88)

/** Info dasar video sumber. */
internal data class VideoInfo(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotation: Int,
    val fps: Float,
    val sizeBytes: Long
) {
    /** Lebar/tinggi tampilan setelah rotasi. */
    val displayRatio: Float
        get() {
            val w = if (rotation % 180 == 0) width else height
            val h = if (rotation % 180 == 0) height else width
            return if (w > 0 && h > 0) w.toFloat() / h else 16f / 9f
        }
    val frameMs: Long get() = (1000f / fps.coerceIn(1f, 240f)).toLong().coerceAtLeast(1L)
}

/** 00:12.345 */
internal fun fmtTime(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val m = t / 60_000
    val s = (t / 1000) % 60
    val milli = t % 1000
    return "%02d:%02d.%03d".format(m, s, milli)
}

internal fun readVideoInfo(context: Context, uri: Uri): VideoInfo {
    var name = "video"
    var size = -1L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0) ?: name
                size = if (c.isNull(1)) -1L else c.getLong(1)
            }
        }
    }
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(context, uri)
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        check(duration > 0) { "Durasi video tidak terbaca." }
        var fps = 30f
        runCatching {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(context, uri, null)
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") && f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = runCatching { f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }
                            .getOrElse { f.getFloat(MediaFormat.KEY_FRAME_RATE) }
                        break
                    }
                }
            } finally { ex.release() }
        }
        return VideoInfo(uri, name, duration, w, h, rot, if (fps > 0f) fps else 30f, size)
    } finally {
        runCatching { r.release() }
    }
}

/** Frame tepat pada [timeMs] (OPTION_CLOSEST). [maxDim] > 0 → diperkecil untuk preview. */
internal fun grabFrame(context: Context, uri: Uri, timeMs: Long, maxDim: Int = 0): Bitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(context, uri)
        val us = timeMs.coerceAtLeast(0) * 1000
        if (maxDim > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, maxDim, maxDim)
        } else {
            r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    } catch (e: Exception) {
        null
    } finally {
        runCatching { r.release() }
    }
}

/**
 * Potong video pada rentang timeline yang diminta dengan Media3 Transformer.
 * Jalur Clip sengaja encode ulang agar start non-keyframe tidak mundur ke keyframe sebelumnya.
 * Audio sumber tetap disertakan; hasil selalu MP4.
 */
internal suspend fun trimVideoAccurate(
    context: Context,
    uri: Uri,
    startMs: Long,
    endMs: Long,
    onProgress: (Float) -> Unit = {},
    frameToleranceMs: Long = 500L,
    videoEffects: List<androidx.media3.common.Effect> = emptyList()
): Pair<File, String> = withContext(Dispatchers.IO) {
    require(startMs >= 0L && endMs > startMs) { "Rentang waktu klip tidak valid." }
    val requestedDurationMs = endMs - startMs
    val out = File(context.cacheDir, "flowgen_clip_${System.nanoTime()}.mp4")
    out.delete()
    val item = MediaItem.Builder().setUri(uri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(endMs)
                .build()
        ).build()
    val edited = EditedMediaItem.Builder(item)
        .setEffects(androidx.media3.transformer.Effects(emptyList(), videoEffects)).build()

    try {
        withContext(Dispatchers.Main) {
            coroutineScope {
                var transformer: Transformer? = null
                val poll = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        delay(300)
                        val active = transformer ?: continue
                        if (active.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress.coerceIn(0, 100) / 100f)
                        }
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { cont ->
                        val t = Transformer.Builder(context.applicationContext)
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (cont.isActive) cont.resume(Unit)
                                }

                                override fun onError(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                    exportException: ExportException
                                ) {
                                    if (cont.isActive) cont.resumeWithException(
                                        IllegalStateException(
                                            "Potong video gagal (${exportException.errorCodeName})",
                                            exportException
                                        )
                                    )
                                }
                            })
                            .build()
                        transformer = t
                        cont.invokeOnCancellation {
                            Handler(Looper.getMainLooper()).post { runCatching { t.cancel() } }
                        }
                        t.start(edited, out.absolutePath)
                    }
                } finally {
                    poll.cancel()
                }
            }
        }
        check(out.isFile && out.length() > 0L) { "File potongan kosong." }
        val actualDurationMs = MediaMetadataRetriever().run {
            try {
                setDataSource(out.absolutePath)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                release()
            }
        }
        check(actualDurationMs > 0L && abs(actualDurationMs - requestedDurationMs) <= frameToleranceMs.coerceAtLeast(250L)) {
            "Durasi hasil ($actualDurationMs ms) tidak sesuai rentang yang dipilih ($requestedDurationMs ms)."
        }
        onProgress(1f)
        out to "mp4"
    } catch (e: Throwable) {
        out.delete()
        throw e
    }
}

/**
 * Potong video tanpa kompres ulang (lossless) dengan MediaExtractor + MediaMuxer.
 * Titik awal mengikuti keyframe terdekat SEBELUM [startMs] (batasan potong lossless).
 * Mengembalikan file sementara + ekstensi.
 */
internal fun trimVideoLossless(
    context: Context,
    uri: Uri,
    startMs: Long,
    endMs: Long,
    onProgress: (Float) -> Unit
): Pair<File, String> {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    var out: File? = null
    try {
        extractor.setDataSource(context, uri, null)
        val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
        val videoMime = formats.map { it.getString(MediaFormat.KEY_MIME).orEmpty() }.firstOrNull { it.startsWith("video/") }
            ?: error("File tidak memiliki trek video.")
        val webm = videoMime.contains("vp8") || videoMime.contains("vp9")
        val ext = if (webm) "webm" else "mp4"
        out = File(context.cacheDir, "flowgen_trim_${System.currentTimeMillis()}.$ext")
        val mx = MediaMuxer(
            out.path,
            if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
        )
        muxer = mx
        val trackMap = HashMap<Int, Int>()
        var bufSize = 1 shl 20
        formats.forEachIndexed { i, f ->
            val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
            if (!mime.startsWith("video/") && !mime.startsWith("audio/")) return@forEachIndexed
            // Trek yang tidak didukung container (mis. audio tertentu) dilewati.
            val dst = runCatching { mx.addTrack(f) }.getOrNull() ?: return@forEachIndexed
            trackMap[i] = dst
            extractor.selectTrack(i)
            if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                bufSize = maxOf(bufSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            } else if (mime.startsWith("video/") && f.containsKey(MediaFormat.KEY_WIDTH) && f.containsKey(MediaFormat.KEY_HEIGHT)) {
                bufSize = maxOf(bufSize, f.getInteger(MediaFormat.KEY_WIDTH) * f.getInteger(MediaFormat.KEY_HEIGHT) * 3 / 2)
            }
        }
        check(formats.indices.any { i -> i in trackMap && formats[i].getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }) {
            "Trek video tidak dapat ditulis ulang tanpa encode ulang."
        }
        bufSize = bufSize.coerceIn(1 shl 20, 16 * 1024 * 1024)
        runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot != 0) mx.setOrientationHint(rot)
            } finally { r.release() }
        }
        mx.start()
        val startUs = startMs * 1000
        val endUs = endMs * 1000
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val buffer = ByteBuffer.allocate(bufSize + 1024)
        val info = MediaCodec.BufferInfo()
        val finished = HashSet<Int>()
        var offsetUs = -1L
        var written = 0
        while (finished.size < trackMap.size) {
            val track = extractor.sampleTrackIndex
            if (track < 0) break
            val t = extractor.sampleTime
            val dst = trackMap[track]
            if (dst == null || track in finished) {
                if (!extractor.advance()) break
                continue
            }
            if (t > endUs) {
                finished.add(track)
                extractor.unselectTrack(track)
                continue
            }
            if (offsetUs < 0) offsetUs = t
            if (t >= offsetUs) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, t - offsetUs, flags)
                mx.writeSampleData(dst, buffer, info)
                written++
                if (written % 30 == 0) {
                    val span = (endUs - offsetUs).coerceAtLeast(1)
                    onProgress(((t - offsetUs).toFloat() / span).coerceIn(0f, 1f))
                }
            }
            if (!extractor.advance()) break
        }
        check(written > 0) { "Tidak ada frame pada rentang yang dipilih." }
        mx.stop()
        onProgress(1f)
        return out to ext
    } catch (e: Exception) {
        out?.delete()
        throw e
    } finally {
        runCatching { muxer?.release() }
        runCatching { extractor.release() }
    }
}

/** Simpan file ke galeri (Movies/FLOWGEN atau Pictures/FLOWGEN). Mengembalikan lokasi. */
internal fun saveToGalleryFile(context: Context, file: File, displayName: String, mime: String, isVideo: Boolean): String {
    val dir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/FLOWGEN")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: error("Galeri menolak menyimpan file.")
        try {
            resolver.openOutputStream(uri)?.use { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
                ?: error("Tidak dapat menulis file.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return "$dir/FLOWGEN/$displayName"
    }
    // Android 8–9: folder publik (izin WRITE_EXTERNAL_STORAGE) atau folder aplikasi.
    val target = runCatching {
        @Suppress("DEPRECATION")
        File(Environment.getExternalStoragePublicDirectory(dir), "FLOWGEN").apply { mkdirs() }
            .let { d -> File(d, displayName).also { f -> file.copyTo(f, overwrite = true) } }
    }.getOrElse {
        File(context.getExternalFilesDir(dir), "FLOWGEN").apply { mkdirs() }
            .let { d -> File(d, displayName).also { f -> file.copyTo(f, overwrite = true) } }
    }
    runCatching {
        android.media.MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
    }
    return target.absolutePath
}

private enum class VideoToolMode { TRIM, FRAME }

/**
 * Tools → Video: potong video (lossless) dan ambil gambar dari video di detik
 * manapun (frame tepat, simpan JPG/PNG).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoToolScreen(
    padding: PaddingValues,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadingInfo by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(VideoToolMode.TRIM) }
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var trimStart by remember { mutableFloatStateOf(0f) }
    var trimEnd by remember { mutableFloatStateOf(0f) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var resultText by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf(true) }
    var framePreview by remember { mutableStateOf<ImageBitmap?>(null) }
    var frameLoading by remember { mutableStateOf(false) }
    var pngFormat by remember { mutableStateOf(false) }

    fun loadVideo(uri: Uri) {
        loadingInfo = true
        loadError = null
        resultText = null
        framePreview = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { readVideoInfo(context, uri) } }
                .onSuccess {
                    info = it
                    positionMs = 0L
                    trimStart = 0f
                    trimEnd = it.durationMs.toFloat()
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

    val current = info
    fun seek(ms: Long) {
        val d = current?.durationMs ?: return
        val v = ms.coerceIn(0L, d)
        positionMs = v
        runCatching { videoView?.seekTo(v.toInt()) }
    }

    // Posisi playhead mengikuti video saat diputar.
    LaunchedEffect(playing, videoView) {
        while (playing) {
            val v = videoView ?: break
            if (!dragging) positionMs = runCatching { v.currentPosition.toLong() }.getOrDefault(positionMs)
            if (!v.isPlaying) { playing = false; break }
            delay(80)
        }
    }

    // Preview frame TEPAT pada posisi (mode Ambil Gambar), setelah slider berhenti.
    LaunchedEffect(mode, positionMs, current?.uri) {
        val src = current ?: return@LaunchedEffect
        if (mode != VideoToolMode.FRAME || playing) return@LaunchedEffect
        delay(220)
        frameLoading = true
        val bmp = withContext(Dispatchers.IO) { grabFrame(context, src.uri, positionMs, 720) }
        framePreview = bmp?.asImageBitmap()
        frameLoading = false
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(
            Modifier.fillMaxSize().background(VtBg).padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                    Icon(Icons.Default.ArrowBack, null, tint = VtAccent, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("KEMBALI", color = VtAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Text("VIDEO TOOLS", color = VtAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            }
            Text("Potong video & ambil gambar", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                "Pilih video dari galeri / file atau link TikTok / Facebook / YouTube. Potong bagian yang diinginkan tanpa menurunkan kualitas, atau simpan gambar dari detik manapun.",
                color = VtMuted, fontSize = 10.sp, lineHeight = 13.sp
            )

            Button(
                onClick = { picker.launch(arrayOf("video/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (current == null) VtAccent else Color(0xFF292930)),
                shape = RoundedCornerShape(9.dp)
            ) {
                Icon(Icons.Default.Movie, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.size(6.dp))
                Text(if (current == null) "PILIH VIDEO" else "GANTI VIDEO", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            // Ambil video dari link TikTok / Facebook / YouTube (diunduh di balik layar).
            VideoUrlImportRow(enabled = !busy && !loadingInfo, accent = VtAccent, muted = VtMuted) { uri, _ ->
                videoView?.let { v -> runCatching { v.pause() } }
                playing = false
                loadVideo(uri)
            }
            if (loadingInfo) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VtAccent)
            loadError?.let { Text(it, color = VtAccent, fontSize = 10.sp) }

            if (current != null) {
                // Info file
                Surface(color = VtPanel, shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(current.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(
                                fmtTime(current.durationMs),
                                if (current.width > 0) "${current.width}×${current.height}" else null,
                                "%.0f fps".format(current.fps),
                                current.sizeBytes.takeIf { it > 0 }?.let { "%.1f MB".format(it / 1_048_576.0) }
                            ).joinToString(" • "),
                            color = VtMuted, fontSize = 9.sp
                        )
                    }
                }

                // Pemutar video
                Box(
                    Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                tag = current.uri
                                setOnPreparedListener { mp ->
                                    mp.isLooping = false
                                    seekTo(positionMs.toInt().coerceAtLeast(1))
                                }
                                setOnCompletionListener { playing = false }
                                setVideoURI(current.uri)
                                videoView = this
                            }
                        },
                        update = { view ->
                            if (view.tag != current.uri) {
                                view.tag = current.uri
                                view.setVideoURI(current.uri)
                            }
                            videoView = view
                        },
                        onRelease = { view -> runCatching { view.stopPlayback() }; videoView = null },
                        modifier = Modifier.fillMaxWidth().aspectRatio(current.displayRatio.coerceIn(0.4f, 2.5f))
                    )
                }

                // Kontrol pemutaran + playhead
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            val v = videoView ?: return@IconButton
                            if (playing) { v.pause(); playing = false }
                            else {
                                if (positionMs >= current.durationMs - 50) seek(0L)
                                v.start(); playing = true
                            }
                        },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, current.durationMs.toFloat()),
                        onValueChange = {
                            dragging = true
                            if (playing) { videoView?.pause(); playing = false }
                            seek(it.toLong())
                        },
                        onValueChangeFinished = { dragging = false },
                        valueRange = 0f..current.durationMs.toFloat(),
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = VtAccent, activeTrackColor = VtAccent, inactiveTrackColor = Color(0xFF33333A))
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        fmtTime(positionMs) + " / " + fmtTime(current.durationMs),
                        color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f)
                    )
                    listOf(
                        "-1s" to -1000L, "-1f" to -current.frameMs, "+1f" to current.frameMs, "+1s" to 1000L
                    ).forEach { (label, delta) ->
                        StepChip(label) {
                            if (playing) { videoView?.pause(); playing = false }
                            seek(positionMs + delta)
                        }
                    }
                }

                // Pilihan tool
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(VideoToolMode.TRIM to "POTONG VIDEO", VideoToolMode.FRAME to "AMBIL GAMBAR").forEach { (m, label) ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m; resultText = null },
                            label = { Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = {
                                Icon(if (m == VideoToolMode.TRIM) Icons.Default.ContentCut else Icons.Default.PhotoCamera, null, modifier = Modifier.size(13.dp))
                            },
                            modifier = Modifier.height(28.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = VtAccent.copy(alpha = 0.22f),
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = VtAccent,
                                labelColor = VtMuted,
                                iconColor = VtMuted
                            )
                        )
                    }
                }

                Surface(color = VtPanel, shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (mode == VideoToolMode.TRIM) {
                            Text("RENTANG POTONG", color = VtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                            RangeSlider(
                                value = trimStart..trimEnd.coerceAtLeast(trimStart),
                                onValueChange = { r ->
                                    val startChanged = r.start != trimStart
                                    trimStart = r.start
                                    trimEnd = r.endInclusive
                                    seek((if (startChanged) r.start else r.endInclusive).toLong())
                                },
                                valueRange = 0f..current.durationMs.toFloat(),
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                                colors = SliderDefaults.colors(thumbColor = VtGreen, activeTrackColor = VtGreen, inactiveTrackColor = Color(0xFF33333A))
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text("Awal ${fmtTime(trimStart.toLong())}", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    Text("Akhir ${fmtTime(trimEnd.toLong())}", color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                    Text("Durasi ${fmtTime((trimEnd - trimStart).toLong())}", color = VtGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                }
                                StepChip("AWAL = POSISI") {
                                    trimStart = positionMs.toFloat().coerceAtMost(trimEnd - 100f).coerceAtLeast(0f)
                                }
                                StepChip("AKHIR = POSISI") {
                                    trimEnd = positionMs.toFloat().coerceAtLeast(trimStart + 100f).coerceAtMost(current.durationMs.toFloat())
                                }
                            }
                            Text(
                                "Dipotong tanpa kompres ulang (kualitas asli). Titik awal menyesuaikan keyframe terdekat sebelumnya, jadi bisa mulai sedikit lebih awal.",
                                color = VtMuted, fontSize = 8.sp, lineHeight = 11.sp
                            )
                            Button(
                                onClick = {
                                    val s = trimStart.toLong()
                                    val e = trimEnd.toLong()
                                    if (e - s < 100) {
                                        Toast.makeText(context, "Rentang terlalu pendek.", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    busy = true; progress = 0f; resultText = null
                                    scope.launch {
                                        val res = runCatching {
                                            withContext(Dispatchers.IO) {
                                                val (file, ext) = trimVideoLossless(context, current.uri, s, e) { p -> progress = p }
                                                try {
                                                    val base = current.name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").take(40).ifBlank { "video" }
                                                    val name = "flowgen_cut_${base}_${s / 1000}s-${e / 1000}s_${System.currentTimeMillis() % 100000}.$ext"
                                                    saveToGalleryFile(context, file, name, if (ext == "webm") "video/webm" else "video/mp4", true)
                                                } finally { file.delete() }
                                            }
                                        }
                                        busy = false
                                        res.onSuccess { where -> resultOk = true; resultText = "Video terpotong (${fmtTime(e - s)}) disimpan ke $where" }
                                            .onFailure { err -> resultOk = false; resultText = "Gagal memotong video: " + (err.message ?: err.javaClass.simpleName) }
                                    }
                                },
                                enabled = !busy && trimEnd - trimStart >= 100f,
                                modifier = Modifier.fillMaxWidth().height(36.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VtAccent),
                                shape = RoundedCornerShape(9.dp)
                            ) {
                                Icon(Icons.Default.ContentCut, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("POTONG & SIMPAN", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = VtGreen)
                        } else {
                            Text("GAMBAR DI ${fmtTime(positionMs)}", color = VtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(current.displayRatio.coerceIn(0.4f, 2.5f)).heightIn(max = 260.dp)
                                    .clip(RoundedCornerShape(8.dp)).background(Color.Black),
                                contentAlignment = Alignment.Center
                            ) {
                                framePreview?.let { Image(it, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                                if (frameLoading) CircularProgressIndicator(color = VtAccent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                                if (framePreview == null && !frameLoading) {
                                    Icon(Icons.Default.Image, null, tint = VtMuted, modifier = Modifier.size(28.dp))
                                }
                            }
                            Text(
                                "Geser playhead atau pakai −1f / +1f untuk memilih frame yang tepat. Gambar disimpan dengan resolusi asli video.",
                                color = VtMuted, fontSize = 8.sp, lineHeight = 11.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("FORMAT", color = VtMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                listOf(false to "JPG", true to "PNG").forEach { (png, label) ->
                                    FilterChip(
                                        selected = pngFormat == png,
                                        onClick = { pngFormat = png },
                                        label = { Text(label, fontSize = 9.sp) },
                                        modifier = Modifier.height(24.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = VtAccent.copy(alpha = 0.22f),
                                            selectedLabelColor = Color.White,
                                            labelColor = VtMuted
                                        )
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    val at = positionMs
                                    val png = pngFormat
                                    busy = true; resultText = null
                                    scope.launch {
                                        val res = runCatching {
                                            withContext(Dispatchers.IO) {
                                                val bmp = grabFrame(context, current.uri, at) ?: error("Frame tidak dapat diambil pada ${fmtTime(at)}.")
                                                val ext = if (png) "png" else "jpg"
                                                val tmp = File(context.cacheDir, "flowgen_frame_${System.currentTimeMillis()}.$ext")
                                                try {
                                                    tmp.outputStream().use { o ->
                                                        bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, if (png) 100 else 95, o)
                                                    }
                                                    val base = current.name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").take(40).ifBlank { "video" }
                                                    val name = "flowgen_frame_${base}_${fmtTime(at).replace(":", "m").replace(".", "s")}.$ext"
                                                    val where = saveToGalleryFile(context, tmp, name, if (png) "image/png" else "image/jpeg", false)
                                                    "${bmp.width}×${bmp.height} • $where"
                                                } finally {
                                                    tmp.delete()
                                                    bmp.recycle()
                                                }
                                            }
                                        }
                                        busy = false
                                        res.onSuccess { where -> resultOk = true; resultText = "Gambar ${fmtTime(at)} disimpan ($where)" }
                                            .onFailure { err -> resultOk = false; resultText = "Gagal mengambil gambar: " + (err.message ?: err.javaClass.simpleName) }
                                    }
                                },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth().height(36.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VtAccent),
                                shape = RoundedCornerShape(9.dp)
                            ) {
                                Icon(Icons.Default.PhotoCamera, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("AMBIL GAMBAR DI ${fmtTime(positionMs)}", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VtGreen)
                        }
                        resultText?.let {
                            Text(it, color = if (resultOk) VtGreen else VtAccent, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, lineHeight = 12.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.width(1.dp).height(12.dp))
        }
    }
}

@Composable
private fun StepChip(label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color(0xFF26262E), shape = RoundedCornerShape(6.dp)) {
        Text(
            label, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
        )
    }
}
