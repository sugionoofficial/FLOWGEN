package com.flowgen.ai

import android.net.Uri
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

private val UpBg = Color(0xFF09090B)
private val UpPanel = Color(0xFF17171C)
private val UpPanelAlt = Color(0xFF22222A)
private val UpAccent = Color(0xFFFF3038)
private val UpMuted = Color(0xFF96969F)
private val UpGreen = Color(0xFF39FF88)
private val UpDeepGreen = Color(0xFF00C46A)

private val UP_SHARP = listOf("Mati" to 0f, "Rendah" to 0.35f, "Sedang" to 0.6f, "Tinggi" to 0.9f)

/**
 * Tools → Upscale: perbesar resolusi foto (AI Real-ESRGAN / cepat) dan video
 * (GPU + penajaman adaptif) ke 1K / 2K / 4K, lalu simpan ke galeri.
 */
@Composable
fun UpscaleToolScreen(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isVideo by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<EvClip?>(null) }
    var thumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var target by remember { mutableStateOf(UpTarget.K2) }
    var useAi by remember { mutableStateOf(true) }
    var png by remember { mutableStateOf(false) }
    var sharpIdx by remember { mutableStateOf(2) }

    var job by remember { mutableStateOf<Job?>(null) }
    var stage by remember { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf("") }
    var photoResult by remember { mutableStateOf<UpPhotoResult?>(null) }
    var videoResult by remember { mutableStateOf<UpVideoResult?>(null) }
    var savedPath by remember { mutableStateOf("") }
    val busy = job != null
    BackHandler { if (job == null) onBack() }

    fun clearResult() { photoResult = null; videoResult = null; savedPath = ""; error = "" }

    fun load(uri: Uri, video: Boolean) {
        clearResult(); source = null; thumb = null
        scope.launch {
            try {
                val c = withContext(Dispatchers.IO) { evProbeClip(context, uri, !video) }
                source = c
                thumb = withContext(Dispatchers.IO) { evThumb(context, c, 480) }?.asImageBitmap()
                val long = max(c.width, c.height)
                target = UpTarget.entries.firstOrNull { it.longSide > long } ?: UpTarget.K4
            } catch (e: Exception) {
                error = e.message ?: "File tidak dapat dibaca."
            }
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> load(u, false) } }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> load(u, true) } }

    fun start() {
        val src = source ?: return
        if (busy) return
        clearResult(); progress = 0f
        val t = target
        job = scope.launch {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            try {
                if (!src.isImage) {
                    stage = "Upscale video ke ${t.label}…"
                    val r = upscaleVideo(context, src.uri, src.width, src.height, t, UP_SHARP[sharpIdx].second) { progress = it }
                    stage = "Menyimpan ke galeri…"; progress = 1f
                    savedPath = withContext(Dispatchers.IO) {
                        saveToGalleryFile(context, r.file, "FLOWGEN_upscale_${t.label}_$stamp.mp4", "video/mp4", true)
                    }
                    videoResult = r
                } else {
                    val r = withContext(Dispatchers.Default) {
                        val me = coroutineContext[Job]
                        upscalePhoto(context, src.uri, src.width, src.height, t, useAi, png, { me?.isActive == false }) { st, p ->
                            scope.launch(Dispatchers.Main) { stage = st; progress = p }
                        }
                    }
                    stage = "Menyimpan ke galeri…"
                    val ext = if (png) "png" else "jpg"
                    savedPath = withContext(Dispatchers.IO) {
                        saveToGalleryFile(context, r.file, "FLOWGEN_upscale_${t.label}_$stamp.$ext", r.mime, false)
                    }
                    photoResult = r
                }
                Toast.makeText(context, "Hasil upscale tersimpan", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                error = if (evIsCancel(e)) "Dibatalkan." else (e.message ?: "Gagal upscale.")
            } finally {
                job = null; stage = ""
            }
        }
    }

    val src = source
    val outSize = src?.let { upTargetSize(it.width, it.height, target) }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(Modifier.fillMaxSize().background(UpBg).padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (!busy) onBack() }) { Icon(Icons.Default.ArrowBack, "Kembali", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text("Upscale Foto & Video", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Perbesar resolusi ke 1K · 2K · 4K", color = UpMuted, fontSize = 9.sp)
                }
            }

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Jenis
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    UpTab("Foto", Icons.Default.Image, !isVideo, !busy, Modifier.weight(1f)) {
                        if (isVideo) { isVideo = false; source = null; thumb = null; clearResult() }
                    }
                    UpTab("Video", Icons.Default.Videocam, isVideo, !busy, Modifier.weight(1f)) {
                        if (!isVideo) { isVideo = true; source = null; thumb = null; clearResult() }
                    }
                }

                // Sumber
                UpSection(if (isVideo) "VIDEO SUMBER" else "FOTO SUMBER") {
                    if (src == null) {
                        Box(
                            Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(10.dp)).background(UpPanelAlt)
                                .clickable(enabled = !busy) { if (isVideo) pickVideo.launch(arrayOf("video/*")) else pickPhoto.launch(arrayOf("image/*")) },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(if (isVideo) Icons.Default.Videocam else Icons.Default.Image, null, tint = UpMuted, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.height(4.dp))
                                Text(if (isVideo) "Pilih video" else "Pilih foto", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(72.dp, 54.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                                thumb?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(src.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${src.width}×${src.height}" + if (!src.isImage) " · ${src.durationMs / 1000} dtk" else "",
                                    color = UpMuted, fontSize = 10.sp
                                )
                            }
                            Text(
                                "Ganti", color = UpAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable(enabled = !busy) {
                                    if (isVideo) pickVideo.launch(arrayOf("video/*")) else pickPhoto.launch(arrayOf("image/*"))
                                }.padding(6.dp)
                            )
                        }
                    }
                }

                // Target
                UpSection("RESOLUSI TARGET") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UpTarget.entries.forEach { t ->
                            val long = src?.let { max(it.width, it.height) } ?: 0
                            val ok = src == null || t.longSide > long
                            val size = src?.let { upTargetSize(it.width, it.height, t) }
                            Surface(
                                onClick = { target = t; clearResult() },
                                enabled = ok && !busy,
                                color = if (target == t && ok) UpAccent else UpPanelAlt,
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.weight(1f).height(46.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(t.label, color = if (ok) Color.White else UpMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        if (!ok) "sudah" else size?.let { "${it.first}×${it.second}" } ?: "${t.longSide}px",
                                        color = if (ok) Color.White.copy(alpha = 0.8f) else UpMuted, fontSize = 8.sp
                                    )
                                }
                            }
                        }
                    }
                    if (src != null && UpTarget.entries.none { it.longSide > max(src.width, src.height) }) {
                        Text("Resolusi sumber sudah 4K atau lebih.", color = UpMuted, fontSize = 10.sp)
                    }
                }

                // Opsi
                UpSection("OPSI") {
                    if (!isVideo) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            UpChip("AI (Real-ESRGAN)", useAi, !busy) { useAi = true }
                            UpChip("Cepat", !useAi, !busy) { useAi = false }
                        }
                        Text(
                            if (useAi) "AI memulihkan detail & mengurangi noise/blur. Diproses di perangkat (±10–60 dtk)."
                            else "Pembesaran halus + penajaman, selesai dalam beberapa detik.",
                            color = UpMuted, fontSize = 9.sp, lineHeight = 12.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            UpChip("JPG", !png, !busy) { png = false }
                            UpChip("PNG", png, !busy) { png = true }
                        }
                    } else {
                        Text("Penajaman", color = UpMuted, fontSize = 10.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            UP_SHARP.forEachIndexed { i, (label, _) -> UpChip(label, sharpIdx == i, !busy) { sharpIdx = i } }
                        }
                        Text(
                            "Video diperbesar dengan GPU + penajaman adaptif, bitrate tinggi (H.264). Jika HP tidak mendukung encode 4K, resolusi diturunkan otomatis.",
                            color = UpMuted, fontSize = 9.sp, lineHeight = 12.sp
                        )
                    }
                }

                // Hasil
                photoResult?.let { r ->
                    UpSection("HASIL") {
                        val ratio = r.width.toFloat() / r.height
                        Image(
                            r.preview.asImageBitmap(), null, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f)
                                .clip(RoundedCornerShape(10.dp)).background(Color.Black)
                        )
                        Text(
                            "${r.width}×${r.height} · " + (if (r.usedAi) "AI Real-ESRGAN" else "Mode cepat"),
                            color = UpGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold
                        )
                        if (r.note.isNotBlank()) Text(r.note, color = UpMuted, fontSize = 9.sp, lineHeight = 12.sp)
                        val b = r.cropBefore
                        val a = r.cropAfter
                        if (b != null && a != null) {
                            Text("Detail 100%", color = UpMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                UpCrop("Sebelum", b.asImageBitmap(), Modifier.weight(1f))
                                UpCrop("Sesudah", a.asImageBitmap(), Modifier.weight(1f))
                            }
                        }
                        if (savedPath.isNotBlank()) Text("Tersimpan: $savedPath", color = UpGreen, fontSize = 10.sp, lineHeight = 13.sp)
                    }
                }
                videoResult?.let { r ->
                    UpSection("HASIL") {
                        UpVideoPlayer(r)
                        val (tw, th) = src?.let { upTargetSize(it.width, it.height, target) } ?: (r.width to r.height)
                        Text("${r.width}×${r.height}", color = UpGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        if (r.width * r.height < tw * th) {
                            Text("Encoder HP ini tidak mendukung ${tw}×${th}; resolusi diturunkan otomatis.", color = UpMuted, fontSize = 9.sp)
                        }
                        if (savedPath.isNotBlank()) Text("Tersimpan: $savedPath", color = UpGreen, fontSize = 10.sp, lineHeight = 13.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // Footer
            Column(
                Modifier.fillMaxWidth().background(UpPanel).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stage.ifBlank { "Memproses…" }, color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${(progress * 100).toInt()}%", color = UpGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) }, color = UpAccent, trackColor = UpPanelAlt,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                    )
                }
                if (error.isNotBlank()) Text(error, color = UpAccent, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (src != null && outSize != null) "${src.width}×${src.height} → ${outSize.first}×${outSize.second}" else "Pilih file dulu",
                            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1
                        )
                        Text(target.label + if (!isVideo && useAi) " · AI" else "", color = UpMuted, fontSize = 9.sp)
                    }
                    if (busy) {
                        UpButton("Batal", Icons.Default.Close, UpPanelAlt, true, Modifier.width(96.dp)) { job?.cancel() }
                    } else {
                        val canRun = src != null && target.longSide > max(src.width, src.height)
                        UpButton("Upscale ${target.label}", Icons.Default.AutoAwesome, UpDeepGreen, canRun, Modifier.width(150.dp)) { start() }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpCrop(label: String, img: ImageBitmap, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Image(
            img, null, contentScale = ContentScale.Crop, filterQuality = FilterQuality.None,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Color.Black)
        )
        Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun UpVideoPlayer(r: UpVideoResult) {
    var playing by remember(r.file) { mutableStateOf(false) }
    var view by remember(r.file) { mutableStateOf<VideoView?>(null) }
    val ratio = if (r.width > 0 && r.height > 0) r.width.toFloat() / r.height else 16f / 9f
    Box(
        Modifier.fillMaxWidth().heightIn(max = 420.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f)
            .clip(RoundedCornerShape(10.dp)).background(Color.Black)
            .clickable {
                val v = view ?: return@clickable
                if (v.isPlaying) { v.pause(); playing = false } else { v.start(); playing = true }
            },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                VideoView(ctx).apply {
                    setVideoPath(r.file.absolutePath)
                    setOnPreparedListener { mp -> mp.isLooping = true; seekTo(1) }
                    view = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        if (!playing) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, "Putar", tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Composable
private fun UpSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(UpPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = UpMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
        content()
    }
}

@Composable
private fun UpTab(label: String, icon: ImageVector, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, color = if (selected) UpAccent else UpPanel, shape = RoundedCornerShape(10.dp), modifier = modifier.height(36.dp)) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun UpChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, color = if (selected) UpAccent else UpPanelAlt, shape = RoundedCornerShape(8.dp), modifier = Modifier.height(26.dp)) {
        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
    }
}

@Composable
private fun UpButton(label: String, icon: ImageVector, color: Color, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, color = if (enabled) color else color.copy(alpha = 0.35f),
        shape = RoundedCornerShape(9.dp), modifier = modifier.height(34.dp)
    ) {
        Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
