package com.flowgen.ai

import android.app.DownloadManager
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Warna khas Freebeat Music (ungu → pink → cyan). */
internal val FreebeatPurple = Color(0xFF8B5CF6)
internal val FreebeatPink = Color(0xFFFF3D8B)
internal val FreebeatCyan = Color(0xFF22D3EE)
internal val FreebeatMuted = Color(0xFF9A98A6)

/**
 * Satu pemutar audio untuk seluruh aplikasi (halaman Freebeat Music & History),
 * jadi hanya satu lagu yang berbunyi pada satu waktu.
 */
object FreebeatPlayer {
    var currentKey by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var preparing by mutableStateOf(false)
        private set
    var durationMs by mutableIntStateOf(0)
        private set
    var errorKey by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null

    fun positionMs(): Int = runCatching { player?.takeIf { currentKey != null && !preparing }?.currentPosition ?: 0 }.getOrDefault(0)

    fun toggle(key: String, url: String) {
        val p = player
        if (currentKey == key && p != null) {
            if (preparing) return
            runCatching { if (p.isPlaying) { p.pause(); playing = false } else { p.start(); playing = true } }
            return
        }
        stop()
        currentKey = key
        errorKey = null
        preparing = true
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            mp.setDataSource(url)
            mp.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                preparing = false
                durationMs = it.duration.coerceAtLeast(0)
                it.start()
                playing = true
            }
            mp.setOnCompletionListener {
                if (player !== it) return@setOnCompletionListener
                playing = false
                runCatching { it.seekTo(0) }
            }
            mp.setOnErrorListener { failed, _, _ ->
                if (player === failed) {
                    errorKey = key
                    stop()
                }
                true
            }
            mp.prepareAsync()
        }.onFailure {
            errorKey = key
            stop()
        }
    }

    fun seekFraction(key: String, fraction: Float) {
        val p = player ?: return
        if (currentKey != key || preparing || durationMs <= 0) return
        runCatching { p.seekTo((durationMs * fraction.coerceIn(0f, 1f)).toInt()) }
    }

    fun stop() {
        val p = player
        player = null
        currentKey = null
        playing = false
        preparing = false
        durationMs = 0
        if (p != null) runCatching { p.reset(); p.release() }
    }
}

internal fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

/** Simpan musik ke Music/FLOWGEN lewat DownloadManager (notifikasi progres). */
fun downloadMusic(context: Context, url: String?, baseName: String) {
    if (url.isNullOrBlank()) {
        Toast.makeText(context, "Audio belum tersedia.", Toast.LENGTH_SHORT).show()
        return
    }
    val path = Uri.parse(url).lastPathSegment.orEmpty().lowercase()
    val ext = listOf("mp3", "wav", "m4a", "aac", "flac", "ogg").firstOrNull { path.endsWith(".$it") } ?: "mp3"
    val mime = when (ext) { "wav" -> "audio/wav"; "m4a", "aac" -> "audio/mp4"; "flac" -> "audio/flac"; "ogg" -> "audio/ogg"; else -> "audio/mpeg" }
    val name = (baseName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').take(60).ifBlank { "flowgen_music" }) + ".$ext"
    val result = runCatching {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .setDescription("FLOWGEN — Freebeat Music")
            .setMimeType(mime)
            .addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android) FLOWGEN/1.0")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val where = try {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_MUSIC, "FLOWGEN/$name")
            "Music/FLOWGEN"
        } catch (_: Exception) {
            request.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_MUSIC, "FLOWGEN/$name")
            "folder aplikasi FLOWGEN (Music)"
        }
        (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
        where
    }
    result.onSuccess { Toast.makeText(context, "Mengunduh $name ke $it…", Toast.LENGTH_LONG).show() }
        .onFailure { Toast.makeText(context, "Unduhan gagal: " + (it.message ?: "kesalahan tidak diketahui"), Toast.LENGTH_LONG).show() }
}

/** Sampul lagu (atau piringan gradien bila belum ada sampul). */
@Composable
fun MusicCover(coverUrl: String, spinning: Boolean, modifier: Modifier = Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, coverUrl) {
        value = if (coverUrl.isBlank()) null else HistoryMediaLoader.load(
            HistoryMedia(key = "cover:$coverUrl", url = coverUrl, isVideo = false, fileName = "cover.jpg"), 320
        )?.asImageBitmap()
    }
    val transition = rememberInfiniteTransition(label = "disc")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "angle")
    Box(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(FreebeatPurple, FreebeatPink, FreebeatCyan))),
        contentAlignment = Alignment.Center
    ) {
        val b = bitmap
        if (b != null) {
            Image(b, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Box(
                Modifier.fillMaxSize().padding(6.dp).rotate(if (spinning) angle else 0f).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFF2A2A33), Color(0xFF0B0B0F)))),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(Brush.linearGradient(listOf(FreebeatPink, FreebeatPurple))))
                Icon(Icons.Default.MusicNote, null, tint = Color.White.copy(alpha = 0.18f), modifier = Modifier.fillMaxSize(0.55f))
            }
        }
    }
}

/** Bar equalizer beranimasi (aktif saat lagu diputar / sedang dibuat). */
@Composable
fun MusicEqualizer(active: Boolean, modifier: Modifier = Modifier, bars: Int = 18, color: Color = FreebeatPink) {
    val transition = rememberInfiniteTransition(label = "eq")
    val phase by transition.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "phase")
    Canvas(modifier) {
        val gap = size.width / (bars * 2f)
        val w = gap
        for (i in 0 until bars) {
            val level = if (active) {
                (0.25f + 0.75f * ((kotlin.math.sin(phase * (1 + i % 3) + i * 0.9f) + 1f) / 2f))
            } else 0.18f + 0.1f * ((i * 37) % 5) / 5f
            val h = size.height * level
            val x = i * 2 * gap + gap / 2f
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(color, FreebeatPurple)),
                topLeft = Offset(x, size.height - h),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2f, w / 2f)
            )
        }
    }
}

/**
 * Kartu pemutar musik premium: sampul, judul, play/pause, progres + seek, unduh.
 * [onRefreshUrl] dipanggil bila URL audio kedaluwarsa (mengembalikan URL baru).
 */
@Composable
fun MusicPlayerCard(
    key: String,
    url: String?,
    title: String,
    subtitle: String,
    coverUrl: String,
    durationHintMs: Long,
    modifier: Modifier = Modifier,
    onRefreshUrl: (suspend () -> String?)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var audioUrl by remember(key, url) { mutableStateOf(url) }
    var refreshing by remember(key) { mutableStateOf(false) }
    val isCurrent = FreebeatPlayer.currentKey == key
    val playing = isCurrent && FreebeatPlayer.playing
    val preparing = isCurrent && FreebeatPlayer.preparing
    val failed = FreebeatPlayer.errorKey == key
    var position by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(isCurrent, playing) {
        while (isCurrent) {
            position = FreebeatPlayer.positionMs()
            delay(250)
        }
        position = 0
    }
    val duration = if (isCurrent && FreebeatPlayer.durationMs > 0) FreebeatPlayer.durationMs.toLong() else durationHintMs
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    fun refreshAndPlay() {
        val r = onRefreshUrl ?: return
        scope.launch {
            refreshing = true
            val fresh = runCatching { r() }.getOrNull()
            refreshing = false
            if (!fresh.isNullOrBlank()) {
                audioUrl = fresh
                FreebeatPlayer.toggle(key, fresh)
            } else {
                Toast.makeText(context, "Audio tidak bisa dimuat ulang.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1C1626), Color(0xFF15151C), Color(0xFF101A20))))
            .border(1.dp, Brush.linearGradient(listOf(FreebeatPurple.copy(alpha = 0.6f), FreebeatPink.copy(alpha = 0.35f), FreebeatCyan.copy(alpha = 0.4f))), RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MusicCover(coverUrl, spinning = playing, modifier = Modifier.size(54.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title.ifBlank { "Freebeat Music" }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = FreebeatMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MusicEqualizer(active = playing, modifier = Modifier.fillMaxWidth(0.7f).height(14.dp), bars = 16)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(FreebeatPink, FreebeatPurple)))
                    .clickable(enabled = !refreshing) {
                        val u = audioUrl
                        when {
                            failed && onRefreshUrl != null -> refreshAndPlay()
                            u.isNullOrBlank() -> Toast.makeText(context, "Audio belum tersedia.", Toast.LENGTH_SHORT).show()
                            else -> FreebeatPlayer.toggle(key, u)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    preparing || refreshing -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    failed -> Icon(Icons.Default.Refresh, "Muat ulang audio", tint = Color.White, modifier = Modifier.size(22.dp))
                    playing -> Icon(Icons.Default.Pause, "Jeda", tint = Color.White, modifier = Modifier.size(24.dp))
                    else -> Icon(Icons.Default.PlayArrow, "Putar", tint = Color.White, modifier = Modifier.size(26.dp))
                }
            }
        }
        // Progres + seek (ketuk di bar).
        Box(
            Modifier.fillMaxWidth().height(14.dp).pointerInput(key, isCurrent) {
                detectTapGestures { off -> FreebeatPlayer.seekFraction(key, off.x / size.width) }
            },
            contentAlignment = Alignment.CenterStart
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.1f)))
            Box(
                Modifier.fillMaxWidth(fraction.coerceAtLeast(0.001f)).height(4.dp).clip(RoundedCornerShape(2.dp))
                    .background(Brush.horizontalGradient(listOf(FreebeatPurple, FreebeatPink, FreebeatCyan)))
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(position.toLong()), color = FreebeatMuted, fontSize = 9.sp)
            Text(" / " + if (duration > 0) formatTime(duration) else "--:--", color = FreebeatMuted, fontSize = 9.sp)
            if (failed) {
                Spacer(Modifier.width(8.dp))
                Text("Audio gagal dimuat — ketuk ↻", color = FreebeatPink, fontSize = 9.sp)
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.07f))
                    .clickable { downloadMusic(context, audioUrl, "flowgen_" + title.ifBlank { "music" } + "_" + key.take(6)) }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Download, null, tint = FreebeatCyan, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("UNDUH", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
