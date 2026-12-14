package com.flowgen.ai

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.LruCache
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
import kotlin.math.sqrt
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private val MediaPanel = Color(0xFF17171C)
private val MediaAccent = Color(0xFFFF3038)
private val MediaMuted = Color(0xFF96969F)

/** One generated result (image or video) shown in the history. */
data class HistoryMedia(
    /** Stable cache key — the storage path when known (signed URLs change). */
    val key: String,
    /** Signed/HTTPS URL; null when the file is no longer available. */
    val url: String?,
    val isVideo: Boolean,
    val fileName: String,
    /**
     * Thumbnail statis bila ada (mis. cover MaxAdz) — dipakai untuk petak riwayat
     * agar tidak mengekstrak frame video dari jarak jauh. Null = perilaku lama.
     */
    val thumbUrl: String? = null
) {
    val mimeType: String
        get() = when (fileName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            else -> if (isVideo) "video/mp4" else "image/jpeg"
        }
}

fun isVideoName(name: String): Boolean =
    name.substringBefore('?').substringAfterLast('.', "").lowercase() in setOf("mp4", "m4v", "webm", "mov", "3gp")

/** Small in-memory thumbnail / preview loader (no extra dependency). */
object HistoryMediaLoader {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(8 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun cached(media: HistoryMedia, maxPx: Int): Bitmap? = cache.get(media.key + "@" + maxPx)

    suspend fun load(media: HistoryMedia, maxPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val url = media.url ?: return@withContext null
        val cacheKey = media.key + "@" + maxPx
        cache.get(cacheKey)?.let { return@withContext it }
        val bitmap = runCatching {
            val thumb = media.thumbUrl
            when {
                thumb != null -> decodeImage(download(thumb), maxPx)
                media.isVideo -> videoFrame(url, maxPx)
                else -> decodeImage(download(url), maxPx)
            }
        }.getOrNull()
        if (bitmap != null) cache.put(cacheKey, bitmap)
        bitmap
    }

    private fun download(url: String): ByteArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            // Beberapa CDN (MaxAdz dsb.) menolak User-Agent bawaan Dalvik.
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
            setRequestProperty("Referer", "https://maxadz.com/")
        }
        try {
            check(connection.responseCode in 200..299) { "HTTP " + connection.responseCode }
            val out = ByteArrayOutputStream()
            connection.inputStream.use { it.copyTo(out) }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private fun decodeImage(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        while (largest / (sample * 2) >= maxPx) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun videoFrame(url: String, maxPx: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(url, HashMap())
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime ?: return null
            val largest = maxOf(frame.width, frame.height)
            if (largest <= maxPx) frame
            else {
                val scale = maxPx.toFloat() / largest
                Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
            }
        } finally {
            runCatching { retriever.release() }
        }
    }
}

private const val THUMB_PX = 360
private const val PREVIEW_PX = 1600

/** Square thumbnail of one result. Tapping opens the floating preview. */
@Composable
fun HistoryThumbnail(media: HistoryMedia, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bitmap by produceState<ImageBitmap?>(
        initialValue = HistoryMediaLoader.cached(media, THUMB_PX)?.asImageBitmap(),
        media.key, media.url
    ) {
        if (value == null) value = HistoryMediaLoader.load(media, THUMB_PX)?.asImageBitmap()
    }
    var failed by remember(media.key) { mutableStateOf(false) }
    LaunchedEffect(media.key, media.url, bitmap) {
        if (bitmap == null && media.url != null) {
            kotlinx.coroutines.delay(25000)
            if (bitmap == null) failed = true
        }
    }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0F0F13))
            .border(1.dp, Color(0xFF26262D), RoundedCornerShape(10.dp))
            .clickable(enabled = media.url != null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val image = bitmap
        when {
            image != null -> Image(image, contentDescription = "Hasil generate", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            media.url == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.BrokenImage, contentDescription = null, tint = MediaMuted, modifier = Modifier.size(20.dp))
                Text("Kedaluwarsa", color = MediaMuted, fontSize = 8.sp)
            }
            failed -> Icon(Icons.Filled.BrokenImage, contentDescription = null, tint = MediaMuted, modifier = Modifier.size(20.dp))
            else -> CircularProgressIndicator(color = MediaAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        }
        if (media.isVideo && media.url != null) {
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.PlayArrow, contentDescription = "Video", tint = Color.White, modifier = Modifier.size(18.dp)) }
        }
    }
}

/**
 * Floating preview of a history result: large image (pinch to zoom, double-tap
 * to reset) or video, previous/next between the results of the same generation,
 * plus Download and Close.
 */
@Composable
fun HistoryPreviewDialog(items: List<HistoryMedia>, startIndex: Int, title: String, onDismiss: () -> Unit, onCheckMetadata: ((HistoryMedia) -> Unit)? = null) {
    if (items.isEmpty()) return
    val context = LocalContext.current
    var index by remember(items, startIndex) { mutableIntStateOf(startIndex.coerceIn(0, items.lastIndex)) }
    val media = items[index]
    var pendingDownload by remember { mutableStateOf<HistoryMedia?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pendingDownload?.let { downloadHistoryMedia(context, it, publicDir = granted) }
        pendingDownload = null
    }
    val startDownload: (HistoryMedia) -> Unit = { item ->
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDownload = item
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else downloadHistoryMedia(context, item, publicDir = true)
    }
    val screenHeight = LocalConfiguration.current.screenHeightDp

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Dimmed backdrop: tapping outside the floating card closes the preview.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .padding(horizontal = 14.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = MediaPanel,
                shape = RoundedCornerShape(18.dp),
                shadowElevation = 18.dp,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("PRATINJAU HASIL", color = MediaAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                            Text(
                                title.ifBlank { "Hasil generate" },
                                color = Color.White, fontSize = 12.sp, maxLines = 2
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = "Tutup", tint = Color.White)
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 220.dp, max = (screenHeight * 0.62f).dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        if (media.isVideo) {
                            PreviewVideo(media)
                        } else {
                            PreviewImage(
                                media,
                                onSwipeLeft = { if (index < items.lastIndex) index++ },
                                onSwipeRight = { if (index > 0) index-- }
                            )
                        }
                        if (items.size > 1) {
                            NavArrow(Icons.Filled.ChevronLeft, "Sebelumnya", index > 0, Modifier.align(Alignment.CenterStart)) { index-- }
                            NavArrow(Icons.Filled.ChevronRight, "Berikutnya", index < items.lastIndex, Modifier.align(Alignment.CenterEnd)) { index++ }
                        }
                    }

                    if (onCheckMetadata != null) {
                        HistoryCheckMetadataButton(media, onCheckMetadata)
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            (if (media.isVideo) "Video " else "Gambar ") + (index + 1) + " / " + items.size,
                            color = MediaMuted, fontSize = 11.sp
                        )
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(
                            onClick = onDismiss,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) { Text("Tutup", fontSize = 12.sp, color = Color.White) }
                        Button(
                            onClick = { startDownload(media) },
                            enabled = media.url != null,
                            colors = ButtonDefaults.buttonColors(containerColor = MediaAccent, contentColor = Color.White),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Unduh", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/** Shared by each History result and the currently selected preview. */
@Composable
internal fun HistoryCheckMetadataButton(media: HistoryMedia, onCheckMetadata: (HistoryMedia) -> Unit) {
    OutlinedButton(
        onClick = { onCheckMetadata(media) },
        enabled = !media.url.isNullOrBlank(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("Check Metadata", fontSize = 10.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun NavArrow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (!enabled) return
    Box(
        modifier
            .padding(6.dp)
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = label, tint = Color.White) }
}

private fun dist(a: Offset, b: Offset): Float =
    sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))

@Composable
private fun PreviewImage(media: HistoryMedia, onSwipeLeft: () -> Unit = {}, onSwipeRight: () -> Unit = {}) {
    val thumb = remember(media.key) { HistoryMediaLoader.cached(media, THUMB_PX)?.asImageBitmap() }
    val full by produceState<ImageBitmap?>(
        initialValue = HistoryMediaLoader.cached(media, PREVIEW_PX)?.asImageBitmap(),
        media.key, media.url
    ) {
        // produceState keeps the previous value when the keys change, so the
        // guard must not depend on it — otherwise navigating to the next or
        // previous image keeps showing the old bitmap. Always (re)load for
        // the current media.
        value = HistoryMediaLoader.cached(media, PREVIEW_PX)?.asImageBitmap()
            ?: HistoryMediaLoader.load(media, PREVIEW_PX)?.asImageBitmap()
    }
    var scale by remember(media.key) { mutableFloatStateOf(1f) }
    var offset by remember(media.key) { mutableStateOf(Offset.Zero) }
    val shown = full ?: thumb
    if (shown != null) {
        val swipeThresholdPx = with(LocalDensity.current) { 48.dp.toPx() }
        Image(
            shown,
            contentDescription = "Pratinjau hasil",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(shown.width.toFloat() / shown.height.coerceAtLeast(1))
                .pointerInput(media.key) {
                    // One gesture for everything: pinch-zoom, drag-pan when
                    // zoomed, and horizontal swipe to move between results when
                    // the image is at scale 1 (swipe does not fight the zoom).
                    awaitEachGesture {
                        val pointers = mutableListOf<PointerInputChange>()
                        var startX = 0f
                        var startY = 0f
                        var lastX = 0f
                        var lastY = 0f
                        var startDist = 0f
                        var startMid = Offset.Zero
                        var startScale = 1f
                        var startOffset = Offset.Zero
                        var lastTapTime = 0L
                        var gestureEndChange: PointerInputChange? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            // Process every change in this event so two-finger
                            // pinch keeps working even with multi-touch delivery.
                            var gestureEnded = false
                            for (change in event.changes) {
                                if (change.pressed) {
                                    pointers.add(change)
                                    if (pointers.size == 1) {
                                        startX = change.position.x
                                        startY = change.position.y
                                        lastX = startX
                                        lastY = startY
                                        startOffset = offset
                                    } else if (pointers.size == 2) {
                                        val a = pointers[0].position
                                        val b = pointers[1].position
                                        startDist = dist(a, b)
                                        startMid = (a + b) / 2f
                                        startScale = scale
                                        startOffset = offset
                                    }
                                    change.consume()
                                } else {
                                    pointers.remove(change)
                                    if (pointers.size == 1) {
                                        // One finger left after a pinch: restart
                                        // single-finger tracking from its current spot.
                                        startX = pointers[0].position.x
                                        startY = pointers[0].position.y
                                        lastX = startX
                                        lastY = startY
                                        startDist = 0f
                                        startOffset = offset
                                    } else if (pointers.isEmpty()) {
                                        // Gesture ended. Single-finger horizontal swipe
                                        // at scale 1 moves to the next/previous result.
                                        if (scale <= 1.01f) {
                                            val dx = change.position.x - startX
                                            val dy = change.position.y - startY
                                            if (abs(dx) > swipeThresholdPx && abs(dx) > abs(dy)) {
                                                if (dx < 0) onSwipeLeft() else onSwipeRight()
                                            }
                                        }
                                        change.consume()
                                        gestureEnded = true
                                        gestureEndChange = change
                                    }
                                }
                            }
                            // Two-finger move: pinch zoom + pan the zoomed image.
                            if (pointers.size == 2 && startDist > 0f) {
                                val a = pointers[0].position
                                val b = pointers[1].position
                                val d = dist(a, b)
                                val mid = (a + b) / 2f
                                scale = (startScale * (d / startDist)).coerceIn(1f, 5f)
                                offset = if (scale <= 1.01f) Offset.Zero else startOffset + (mid - startMid)
                            }
                            // Single-finger move while zoomed: drag the image.
                            if (pointers.size == 1 && scale > 1.01f) {
                                val c = pointers[0]
                                offset = offset + Offset(c.position.x - lastX, c.position.y - lastY)
                                lastX = c.position.x
                                lastY = c.position.y
                            }
                            // Single-finger tap: double-tap toggles zoom.
                            if (gestureEnded) {
                                val c = gestureEndChange ?: continue
                                val dx = c.position.x - startX
                                val dy = c.position.y - startY
                                if (abs(dx) < 12f && abs(dy) < 12f) {
                                    val now = System.currentTimeMillis()
                                    if (now - lastTapTime < 300L) {
                                        if (scale > 1.05f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                                        lastTapTime = 0L
                                    } else {
                                        lastTapTime = now
                                    }
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
    if (full == null) {
        if (media.url == null) {
            Text("File sudah kedaluwarsa (dihapus setelah 24 jam).", color = MediaMuted, fontSize = 12.sp, modifier = Modifier.padding(20.dp))
        } else {
            CircularProgressIndicator(color = MediaAccent, strokeWidth = 3.dp, modifier = Modifier.size(32.dp))
        }
    }
}

@Composable
private fun PreviewVideo(media: HistoryMedia) {
    val url = media.url
    if (url == null) {
        Text("File sudah kedaluwarsa (dihapus setelah 24 jam).", color = MediaMuted, fontSize = 12.sp, modifier = Modifier.padding(20.dp))
        return
    }
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                tag = url
                val controller = MediaController(ctx)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { player -> player.isLooping = true; start() }
                setVideoURI(Uri.parse(url))
            }
        },
        update = { view ->
            if (view.tag != url) {
                view.tag = url
                view.setVideoURI(Uri.parse(url))
            }
        },
        onRelease = { view -> runCatching { view.stopPlayback() } },
        modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f)
    )
}

/**
 * Save a result with Android's DownloadManager (progress + completion
 * notification). Images go to Pictures/FLOWGEN, videos to Movies/FLOWGEN.
 * On Android 8–9 without storage permission it falls back to the app folder.
 */
fun downloadHistoryMedia(context: Context, media: HistoryMedia, publicDir: Boolean = true) {
    val url = media.url
    if (url == null) {
        Toast.makeText(context, "File sudah kedaluwarsa dan tidak bisa diunduh.", Toast.LENGTH_LONG).show()
        return
    }
    val dir = if (media.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
    val name = media.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "flowgen_result" }
    val result = runCatching {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .setDescription("FLOWGEN — hasil generate")
            .setMimeType(media.mimeType)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val where = try {
            if (!publicDir) error("no public dir")
            request.setDestinationInExternalPublicDir(dir, "FLOWGEN/$name")
            "$dir/FLOWGEN"
        } catch (error: Exception) {
            request.setDestinationInExternalFilesDir(context, dir, "FLOWGEN/$name")
            "folder aplikasi FLOWGEN ($dir)"
        }
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.enqueue(request)
        where
    }
    result.onSuccess { where ->
        Toast.makeText(context, "Mengunduh $name ke $where…", Toast.LENGTH_LONG).show()
    }.onFailure { error ->
        Toast.makeText(context, "Unduhan gagal: " + (error.message ?: "kesalahan tidak diketahui"), Toast.LENGTH_LONG).show()
    }
}
