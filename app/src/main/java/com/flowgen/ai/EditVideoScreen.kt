package com.flowgen.ai

import android.net.Uri
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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

private val EvBg = Color(0xFF09090B)
private val EvPanel = Color(0xFF17171C)
private val EvPanelAlt = Color(0xFF22222A)
private val EvAccent = Color(0xFFFF3038)
private val EvMuted = Color(0xFF96969F)
private val EvGreen = Color(0xFF39FF88)
private val EvDeepGreen = Color(0xFF00C46A)

private fun evFmt(ms: Long): String {
    val t = ms.coerceAtLeast(0L)
    val m = t / 60_000
    val s = (t / 1000) % 60
    val d = (t % 1000) / 100
    return "%02d:%02d.%d".format(m, s, d)
}

private val EV_SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f, 3f, 4f)

private fun speedLabel(v: Float): String =
    if (v == v.toInt().toFloat()) "${v.toInt()}x" else "${v}x".replace("0.", ".")

/**
 * Tools → Edit Video: gabungkan beberapa video/foto, potong, atur kecepatan,
 * perbesar volume, putar mundur, filter efek, putar/balik, rasio, teks,
 * musik latar, fade in/out — lalu simpan ke galeri.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditVideoScreen(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clips = remember { mutableStateListOf<EvClip>() }
    val thumbs = remember { mutableStateMapOf<Long, ImageBitmap>() }
    var settings by remember { mutableStateOf(EvSettings()) }
    var expanded by remember { mutableStateOf<Long?>(null) }
    var loadingClips by remember { mutableStateOf(0) }

    var job by remember { mutableStateOf<Job?>(null) }
    var stage by remember { mutableStateOf("") }
    var progress by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<EvExportResult?>(null) }
    var savedPath by remember { mutableStateOf("") }
    val busy = job != null
    BackHandler { if (job == null) onBack() }

    fun addUris(uris: List<Uri>, isImage: Boolean) {
        if (uris.isEmpty()) return
        scope.launch {
            loadingClips += uris.size
            for (u in uris) {
                try {
                    val c = withContext(Dispatchers.IO) { evProbeClip(context, u, isImage) }
                    clips.add(c)
                    if (clips.size == 1) expanded = c.id
                    withContext(Dispatchers.IO) { evThumb(context, c) }?.let { thumbs[c.id] = it.asImageBitmap() }
                } catch (e: Exception) {
                    Toast.makeText(context, e.message ?: "Gagal membaca file.", Toast.LENGTH_SHORT).show()
                } finally {
                    loadingClips -= 1
                }
            }
        }
    }

    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addUris(it, false) }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addUris(it, true) }
    val pickMusic = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) settings = settings.copy(musicUri = u, musicName = evDisplayName(context, u, "musik"))
    }

    fun update(id: Long, f: (EvClip) -> EvClip) {
        val i = clips.indexOfFirst { it.id == id }
        if (i >= 0) clips[i] = f(clips[i])
    }

    fun startExport() {
        if (clips.isEmpty() || busy) return
        error = ""; result = null; savedPath = ""; progress = 0f
        val snapshot = clips.toList()
        val s = settings
        job = scope.launch {
            try {
                val r = evExport(context, snapshot, s) { st, p -> stage = st; progress = p }
                stage = "Menyimpan ke galeri…"; progress = 1f
                val name = "FLOWGEN_edit_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
                savedPath = withContext(Dispatchers.IO) { saveToGalleryFile(context, r.file, name, "video/mp4", true) }
                result = r
                Toast.makeText(context, "Video tersimpan", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                error = if (evIsCancel(e)) "Dibatalkan." else (e.message ?: "Gagal memproses video.")
            } finally {
                job = null; stage = ""
            }
        }
    }

    val totalMs = clips.sumOf { it.outMs }
    val (outW, outH) = evOutputSize(clips, settings)

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(Modifier.fillMaxSize().background(EvBg).padding(padding)) {
            // Header
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (!busy) onBack() }) { Icon(Icons.Default.ArrowBack, "Kembali", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text("Edit Video", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Gabung · efek · kecepatan · volume · putar mundur", color = EvMuted, fontSize = 9.sp)
                }
            }

            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // ---------------- Klip ----------------
                EvSection("KLIP (${clips.size})") {
                    if (clips.isEmpty() && loadingClips == 0) {
                        Text("Tambahkan video atau foto. Klip digabung berurutan dari atas ke bawah.", color = EvMuted, fontSize = 10.sp, lineHeight = 13.sp)
                    }
                    clips.forEachIndexed { index, c ->
                        EvClipCard(
                            index = index,
                            clip = c,
                            thumb = thumbs[c.id],
                            expanded = expanded == c.id,
                            canUp = index > 0,
                            canDown = index < clips.size - 1,
                            enabled = !busy,
                            onToggle = { expanded = if (expanded == c.id) null else c.id },
                            onUp = { if (index > 0) { val x = clips.removeAt(index); clips.add(index - 1, x) } },
                            onDown = { if (index < clips.size - 1) { val x = clips.removeAt(index); clips.add(index + 1, x) } },
                            onDelete = { clips.removeAt(index); thumbs.remove(c.id); if (expanded == c.id) expanded = null },
                            onChange = { nc -> update(c.id) { nc } }
                        )
                    }
                    if (loadingClips > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = EvAccent, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Membaca $loadingClips file…", color = EvMuted, fontSize = 10.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EvButton("Video", Icons.Default.Add, EvAccent, !busy, Modifier.weight(1f)) { pickVideos.launch(arrayOf("video/*")) }
                        EvButton("Foto", Icons.Default.Add, EvPanelAlt, !busy, Modifier.weight(1f)) { pickImages.launch(arrayOf("image/*")) }
                    }
                }

                // ---------------- Efek ----------------
                EvSection("EFEK FILTER") {
                    EvChipRow(EvFilter.entries.map { it.label }, EvFilter.entries.indexOf(settings.filter), !busy) {
                        settings = settings.copy(filter = EvFilter.entries[it])
                    }
                    EvSlider("Kecerahan", "%+d".format((settings.brightness * 200).toInt()), settings.brightness, -0.5f..0.5f, !busy) {
                        settings = settings.copy(brightness = it)
                    }
                    EvSlider("Kontras", "%+d".format((settings.contrast * 200).toInt()), settings.contrast, -0.5f..0.5f, !busy) {
                        settings = settings.copy(contrast = it)
                    }
                    EvSlider("Saturasi", "%+d".format(settings.saturation.toInt()), settings.saturation, -60f..60f, !busy) {
                        settings = settings.copy(saturation = it)
                    }
                    if (settings.brightness != 0f || settings.contrast != 0f || settings.saturation != 0f || settings.filter != EvFilter.NORMAL) {
                        Text(
                            "Reset efek", color = EvAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable(enabled = !busy) {
                                settings = settings.copy(filter = EvFilter.NORMAL, brightness = 0f, contrast = 0f, saturation = 0f)
                            }
                        )
                    }
                }

                // ---------------- Putar & balik ----------------
                EvSection("PUTAR & BALIK") {
                    EvChipRow(listOf("0°", "90°", "180°", "270°"), listOf(0, 90, 180, 270).indexOf(settings.rotation), !busy) {
                        settings = settings.copy(rotation = listOf(0, 90, 180, 270)[it])
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        EvChip("Cermin horizontal", settings.flipH, !busy) { settings = settings.copy(flipH = !settings.flipH) }
                        EvChip("Cermin vertikal", settings.flipV, !busy) { settings = settings.copy(flipV = !settings.flipV) }
                    }
                }

                // ---------------- Format ----------------
                EvSection("FORMAT OUTPUT") {
                    EvChipRow(EvRatio.entries.map { it.label }, EvRatio.entries.indexOf(settings.ratio), !busy) {
                        settings = settings.copy(ratio = EvRatio.entries[it])
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        EvChip("720p", settings.shortSide == 720, !busy) { settings = settings.copy(shortSide = 720) }
                        EvChip("1080p", settings.shortSide == 1080, !busy) { settings = settings.copy(shortSide = 1080) }
                        EvChip(if (settings.crop) "Isi layar (crop)" else "Muat (bingkai hitam)", settings.crop, !busy) {
                            settings = settings.copy(crop = !settings.crop)
                        }
                    }
                    Text("Ukuran hasil: ${outW}×${outH} · H.264 MP4", color = EvMuted, fontSize = 9.sp)
                }

                // ---------------- Transisi & teks ----------------
                EvSection("TRANSISI & TEKS") {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        EvChip("Fade in", settings.fadeIn, !busy) { settings = settings.copy(fadeIn = !settings.fadeIn) }
                        EvChip("Fade out", settings.fadeOut, !busy) { settings = settings.copy(fadeOut = !settings.fadeOut) }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(32.dp).clip(RoundedCornerShape(8.dp)).background(EvPanelAlt).padding(horizontal = 9.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (settings.text.isEmpty()) Text("Teks / watermark (opsional)", color = EvMuted, fontSize = 11.sp)
                        BasicTextField(
                            value = settings.text,
                            onValueChange = { settings = settings.copy(text = it.take(80)) },
                            singleLine = true, enabled = !busy,
                            textStyle = TextStyle(color = Color.White, fontSize = 11.sp),
                            cursorBrush = SolidColor(EvAccent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (settings.text.isNotBlank()) {
                        EvChipRow(EvTextPos.entries.map { it.label }, EvTextPos.entries.indexOf(settings.textPos), !busy) {
                            settings = settings.copy(textPos = EvTextPos.entries[it])
                        }
                    }
                }

                // ---------------- Audio ----------------
                EvSection("AUDIO") {
                    EvSlider("Volume utama", "${(settings.masterVolume * 100).toInt()}%", settings.masterVolume, 0f..3f, !busy) {
                        settings = settings.copy(masterVolume = (it * 20).toInt() / 20f)
                    }
                    if (settings.musicUri == null) {
                        EvButton("Tambah musik latar", Icons.Default.MusicNote, EvPanelAlt, !busy, Modifier.fillMaxWidth()) {
                            pickMusic.launch(arrayOf("audio/*", "video/*"))
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.MusicNote, null, tint = EvGreen, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(settings.musicName, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { settings = settings.copy(musicUri = null, musicName = "") }, enabled = !busy, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, "Hapus musik", tint = EvMuted, modifier = Modifier.size(15.dp))
                            }
                        }
                        EvSlider("Volume musik", "${(settings.musicVolume * 100).toInt()}%", settings.musicVolume, 0f..2f, !busy) {
                            settings = settings.copy(musicVolume = (it * 20).toInt() / 20f)
                        }
                        Text("Musik diulang otomatis sampai video selesai.", color = EvMuted, fontSize = 9.sp)
                    }
                }

                // ---------------- Hasil ----------------
                result?.let { r ->
                    EvSection("HASIL") {
                        EvResultPlayer(r)
                        if (savedPath.isNotBlank()) Text("Tersimpan: $savedPath", color = EvGreen, fontSize = 10.sp, lineHeight = 13.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // ---------------- Footer ----------------
            Column(
                Modifier.fillMaxWidth().background(EvPanel).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stage.ifBlank { "Memproses…" }, color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${(progress * 100).toInt()}%", color = EvGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = EvAccent, trackColor = EvPanelAlt,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                    )
                }
                if (error.isNotBlank()) Text(error, color = EvAccent, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${clips.size} klip · ${evFmt(totalMs)}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text("${outW}×${outH}", color = EvMuted, fontSize = 9.sp)
                    }
                    if (busy) {
                        EvButton("Batal", Icons.Default.Close, EvPanelAlt, true, Modifier.width(96.dp)) { job?.cancel() }
                    } else {
                        EvButton(
                            if (clips.size > 1) "Gabung & Simpan" else "Proses & Simpan",
                            Icons.Default.MovieFilter, EvDeepGreen, clips.isNotEmpty() && loadingClips == 0, Modifier.width(160.dp)
                        ) { startExport() }
                    }
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EvClipCard(
    index: Int,
    clip: EvClip,
    thumb: ImageBitmap?,
    expanded: Boolean,
    canUp: Boolean,
    canDown: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onDelete: () -> Unit,
    onChange: (EvClip) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(EvPanelAlt)
            .border(1.dp, if (expanded) EvAccent.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(10.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled) { onToggle() }.padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(52.dp, 38.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
                if (thumb != null) Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(if (clip.isImage) Icons.Default.Image else Icons.Default.Videocam, null, tint = EvMuted, modifier = Modifier.size(16.dp))
                Box(
                    Modifier.align(Alignment.TopStart).padding(2.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 4.dp)
                ) { Text("${index + 1}", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(clip.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val tags = buildList {
                    add(if (clip.isImage) "Foto" else "Video")
                    add(evFmt(clip.outMs))
                    if (!clip.isImage && clip.speed != 1f) add(speedLabel(clip.speed))
                    if (!clip.isImage && clip.volume != 1f) add(if (clip.volume == 0f) "bisu" else "vol ${(clip.volume * 100).toInt()}%")
                    if (clip.reverse) add("mundur")
                }
                Text(tags.joinToString(" · "), color = if (clip.reverse || clip.speed != 1f || clip.volume != 1f) EvGreen else EvMuted, fontSize = 9.sp, maxLines = 1)
            }
            EvIcon(Icons.Default.ArrowUpward, "Naik", enabled && canUp, onUp)
            EvIcon(Icons.Default.ArrowDownward, "Turun", enabled && canDown, onDown)
            EvIcon(Icons.Default.Delete, "Hapus", enabled, onDelete, tint = EvAccent)
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (clip.isImage) {
                    EvSlider("Durasi tampil", "%.1f dtk".format(clip.imageMs / 1000f), clip.imageMs / 1000f, 1f..15f, enabled) {
                        onChange(clip.copy(imageMs = ((it * 2).toInt() / 2f * 1000).toLong().coerceAtLeast(500L)))
                    }
                } else {
                    val dur = clip.durationMs.toFloat().coerceAtLeast(1f)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Potong", color = EvMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text("${evFmt(clip.startMs)} → ${evFmt(clip.endMs)}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                    RangeSlider(
                        value = clip.startMs.toFloat()..clip.endMs.toFloat(),
                        onValueChange = { r ->
                            val s = r.start.toLong().coerceIn(0L, (clip.durationMs - 100L).coerceAtLeast(0L))
                            val e = r.endInclusive.toLong().coerceIn(minOf(s + 100L, clip.durationMs), clip.durationMs)
                            onChange(clip.copy(startMs = s, endMs = e))
                        },
                        valueRange = 0f..dur,
                        enabled = enabled,
                        colors = SliderDefaults.colors(thumbColor = EvAccent, activeTrackColor = EvAccent, inactiveTrackColor = EvBg),
                        modifier = Modifier.fillMaxWidth().height(26.dp)
                    )
                    Text("Kecepatan", color = EvMuted, fontSize = 10.sp)
                    EvChipRow(EV_SPEEDS.map { speedLabel(it) }, EV_SPEEDS.indexOf(clip.speed), enabled) {
                        onChange(clip.copy(speed = EV_SPEEDS[it]))
                    }
                    if (clip.hasAudio) {
                        EvSlider(
                            "Volume", if (clip.volume == 0f) "Bisu" else "${(clip.volume * 100).toInt()}%",
                            clip.volume, 0f..3f, enabled
                        ) { onChange(clip.copy(volume = (it * 20).toInt() / 20f)) }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            EvChip("Bisu", clip.volume == 0f, enabled) { onChange(clip.copy(volume = if (clip.volume == 0f) 1f else 0f)) }
                            EvChip("100%", clip.volume == 1f, enabled) { onChange(clip.copy(volume = 1f)) }
                            EvChip("200%", clip.volume == 2f, enabled) { onChange(clip.copy(volume = 2f)) }
                            EvChip("300%", clip.volume == 3f, enabled) { onChange(clip.copy(volume = 3f)) }
                        }
                    } else {
                        Text("Video ini tanpa audio.", color = EvMuted, fontSize = 9.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Putar mundur", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text("Video & audio dibalik (proses lebih lama).", color = EvMuted, fontSize = 9.sp)
                        }
                        Switch(
                            checked = clip.reverse, onCheckedChange = { onChange(clip.copy(reverse = it)) }, enabled = enabled,
                            colors = SwitchDefaults.colors(checkedTrackColor = EvDeepGreen),
                            modifier = Modifier.scale(0.75f).height(24.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EvResultPlayer(r: EvExportResult) {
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
    Text("${r.width}×${r.height} · ${evFmt(r.durationMs)}", color = EvMuted, fontSize = 9.sp)
}

/* ---------------------------- helpers ---------------------------- */

@Composable
private fun EvSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(EvPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = EvMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
        content()
    }
}

@Composable
private fun EvChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled,
        color = if (selected) EvAccent else EvPanelAlt,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.height(26.dp)
    ) {
        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
    }
}

@Composable
private fun EvChipRow(labels: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        labels.forEachIndexed { i, l -> EvChip(l, i == selected, enabled) { onSelect(i) } }
    }
}

@Composable
private fun EvSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onChange: (Float) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = EvMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text(valueText, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range, enabled = enabled,
            colors = SliderDefaults.colors(thumbColor = EvAccent, activeTrackColor = EvAccent, inactiveTrackColor = EvBg),
            modifier = Modifier.fillMaxWidth().height(24.dp)
        )
    }
}

@Composable
private fun EvButton(label: String, icon: ImageVector, color: Color, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled,
        color = if (enabled) color else color.copy(alpha = 0.35f),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier.height(34.dp)
    ) {
        Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun EvIcon(icon: ImageVector, desc: String, enabled: Boolean, onClick: () -> Unit, tint: Color = Color.White) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(28.dp)) {
        Icon(icon, desc, tint = if (enabled) tint else EvMuted.copy(alpha = 0.4f), modifier = Modifier.size(16.dp))
    }
}
