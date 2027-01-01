package com.flowgen.ai

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.flowgen.ai.account.ProviderRepository
import com.flowgen.ai.metadata.MetadataEngine
import com.flowgen.ai.metadata.HistoryMetadataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

private val MetaBg = Color(0xFF09090B)
private val MetaPanel = Color(0xFF17171C)
private val MetaPanelAlt = Color(0xFF202027)
private val MetaAccent = Color(0xFFFF3038)
private val MetaMuted = Color(0xFF96969F)
private val MetaGreen = Color(0xFF39FF88)
private val MetaDeepGreen = Color(0xFF00C46A)
private val MetaWarn = Color(0xFFFFB454)
private val MetaRed = Color(0xFFFF3B47)

/** Batas sama seperti BLEA (METADATA_MAX_FILE_BYTES). */
private const val METADATA_MAX_FILE_BYTES = HistoryMetadataSource.MAX_BYTES

private enum class MetaPhase { Idle, Loading, Ready, Scanning, Scanned, Removing, Cleaned }

private data class PickedMedia(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mime: String,
    val isVideo: Boolean
)

private data class MetaEntry(
    val group: String,
    val key: String,
    val value: String,
    val location: String,
    val isAi: Boolean,
    val modelName: String,
    val reason: String,
    val willRemove: Boolean?
)

private data class MetaDetailRow(val group: String, val label: String, val value: String)

private data class MetaScan(
    val mediaKind: String,
    val mimeType: String,
    val formatLabel: String,
    val aiDetected: Boolean,
    val detectedTools: List<String>,
    val aiSignals: List<String>,
    val entries: List<MetaEntry>,
    val totalEntries: Int,
    val aiEntriesCount: Int,
    val removable: Boolean,
    val visualOnlyWarning: Boolean,
    val aiModel: String,
    val aiProvider: String,
    val aiFallback: Boolean,
    val aiSkipped: Boolean,
    val visualAssessment: String,
    val aiSummary: String,
    val framesAnalyzed: Int,
    val detail: List<MetaDetailRow>
)

private data class MetaClean(
    val removedCount: Int,
    val afterTotal: Int,
    val afterAiDetected: Boolean,
    val cleanedSize: Long,
    val mimeType: String,
    val file: File,
    val fileName: String
)

private fun JSONArray?.strings(): List<String> = buildList {
    if (this@strings != null) for (i in 0 until this@strings.length()) {
        val s = this@strings.optString(i).trim()
        if (s.isNotEmpty() && s != "null") add(s)
    }
}

private fun JSONObject.str(key: String): String = optString(key).takeUnless { it == "null" }.orEmpty()

private fun parseScan(o: JSONObject): MetaScan {
    val entriesJson = o.optJSONArray("entries") ?: JSONArray()
    val entries = buildList {
        for (i in 0 until entriesJson.length()) {
            val e = entriesJson.optJSONObject(i) ?: continue
            add(
                MetaEntry(
                    group = e.str("group"),
                    key = e.str("key"),
                    value = e.str("value"),
                    location = e.str("location"),
                    isAi = e.optBoolean("isAi"),
                    modelName = e.str("modelName"),
                    reason = e.str("reason"),
                    willRemove = if (!e.isNull("willRemove")) e.optBoolean("willRemove") else null
                )
            )
        }
    }
    val detailJson = o.optJSONArray("detail") ?: JSONArray()
    val detail = buildList {
        for (i in 0 until detailJson.length()) {
            val r = detailJson.optJSONObject(i) ?: continue
            add(MetaDetailRow(r.str("group"), r.str("label"), r.str("value")))
        }
    }
    val engine = o.optJSONObject("aiEngine")
    return MetaScan(
        mediaKind = o.str("mediaKind").ifBlank { "image" },
        mimeType = o.str("mimeType"),
        formatLabel = o.str("formatLabel"),
        aiDetected = o.optBoolean("aiDetected"),
        detectedTools = o.optJSONArray("detectedTools").strings(),
        aiSignals = o.optJSONArray("aiSignals").strings(),
        entries = entries,
        totalEntries = o.optInt("totalEntries", entries.size),
        aiEntriesCount = o.optInt("aiEntriesCount"),
        removable = o.optBoolean("removable"),
        visualOnlyWarning = o.optBoolean("visualOnlyWarning"),
        aiModel = engine?.str("model").orEmpty(),
        aiProvider = engine?.str("provider").orEmpty(),
        aiFallback = engine?.optBoolean("fallback") == true,
        aiSkipped = o.optBoolean("aiSkipped"),
        visualAssessment = o.str("visualAssessment"),
        aiSummary = o.str("aiSummary"),
        framesAnalyzed = o.optInt("framesAnalyzed"),
        detail = detail
    )
}

private fun formatBytesCompact(bytes: Long): String = when {
    bytes <= 0 -> "0 B"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}

/** Sama seperti buildDownloadFilename({ kind: 'metadata' }) BLEA. */
private fun cleanFileName(original: String, mime: String): String {
    val base = original.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^a-zA-Z0-9._-]+"), "-")
        .trim('-')
    if (base.isNotEmpty()) return if (base.startsWith("clean-")) base else "clean-$base"
    val ext = when {
        mime == "video/webm" -> "webm"
        mime == "video/quicktime" -> "mov"
        mime.startsWith("video/") -> "mp4"
        mime == "image/png" -> "png"
        mime == "image/webp" -> "webp"
        mime == "image/gif" -> "gif"
        else -> "jpg"
    }
    return "clean-flowgen-${System.currentTimeMillis().toString(36)}.$ext"
}

private fun queryPicked(context: Context, uri: Uri): PickedMedia {
    var name = ""
    var size = -1L
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) name = c.getString(ni).orEmpty()
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
    }
    if (size < 0) {
        size = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
    }
    if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "media"
    val mime = context.contentResolver.getType(uri).orEmpty()
    val isVideo = mime.startsWith("video/") || Regex("\\.(mp4|mov|m4v|webm|mkv)$", RegexOption.IGNORE_CASE).containsMatchIn(name)
    return PickedMedia(uri, name, size, mime, isVideo)
}

private fun loadThumbnail(context: Context, uri: Uri, isVideo: Boolean, maxDim: Int = 720): Bitmap? = runCatching {
    if (isVideo) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val frame = r.getFrameAtTime(0) ?: return@runCatching null
            val scale = minOf(1f, maxDim.toFloat() / maxOf(frame.width, frame.height))
            if (scale < 1f) Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true) else frame
        } finally {
            runCatching { r.release() }
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}.getOrNull()

/** Simpan hasil bersih ke galeri (Pictures/FLOWGEN atau Movies/FLOWGEN). */
private fun saveToGallery(context: Context, clean: MetaClean): Uri? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val isVideo = clean.mimeType.startsWith("video/")
    val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, clean.fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, clean.mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/FLOWGEN")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(collection, values) ?: return null
    return try {
        resolver.openOutputStream(uri)?.use { out -> clean.file.inputStream().use { it.copyTo(out, 256 * 1024) } }
            ?: error("Tidak dapat menulis file.")
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        uri
    } catch (e: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw e
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataToolScreen(
    padding: PaddingValues,
    onBack: () -> Unit,
    initialMedia: HistoryMedia? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { MetadataEngine(context) }
    DisposableEffect(engine) { onDispose { engine.destroy() } }

    var phase by remember { mutableStateOf(MetaPhase.Idle) }
    var picked by remember { mutableStateOf<PickedMedia?>(null) }
    var thumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var progressLabel by remember { mutableStateOf("") }
    var scan by remember { mutableStateOf<MetaScan?>(null) }
    var clean by remember { mutableStateOf<MetaClean?>(null) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var aiWarning by remember { mutableStateOf("") }
    var savedTo by remember { mutableStateOf("") }

    fun resetAll() {
        engine.clearInput()
        clean?.file?.delete()
        picked = null; thumb = null; phase = MetaPhase.Idle; progress = 0; progressLabel = ""
        scan = null; clean = null; error = ""; notice = ""; aiWarning = ""; savedTo = ""
    }

    fun selectFile(uri: Uri) {
        error = ""; notice = ""; aiWarning = ""; scan = null; savedTo = ""
        clean?.file?.delete(); clean = null
        progress = 0; progressLabel = ""
        scope.launch {
            val media = withContext(Dispatchers.IO) { queryPicked(context, uri) }
            if (media.size < 0L) {
                error = "Ukuran file tidak dapat dibaca. Pilih file dari penyimpanan lokal."
                return@launch
            }
            if (media.size == 0L) {
                error = "File kosong tidak dapat dipindai."
                return@launch
            }
            if (media.size > METADATA_MAX_FILE_BYTES) {
                error = "Ukuran file terlalu besar (${formatBytesCompact(media.size)}). Batas maksimal adalah ${METADATA_MAX_FILE_BYTES / (1024 * 1024)} MB."
                return@launch
            }
            engine.setInput(uri)
            picked = media
            phase = MetaPhase.Ready
            thumb = withContext(Dispatchers.IO) { loadThumbnail(context, uri, media.isVideo)?.asImageBitmap() }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) selectFile(uri)
    }
    fun openPicker() {
        if (phase == MetaPhase.Loading) return
        runCatching {
            picker.launch(arrayOf("image/png", "image/jpeg", "image/webp", "image/gif", "video/mp4", "video/quicktime", "video/webm"))
        }.onFailure { error = "Tidak dapat membuka pemilih file." }
    }

    val saveLegacy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { dest ->
        val c = clean ?: return@rememberLauncherForActivityResult
        if (dest == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(dest)?.use { out -> c.file.inputStream().use { it.copyTo(out, 256 * 1024) } } != null
                }.getOrDefault(false)
            }
            if (ok) { savedTo = c.fileName; Toast.makeText(context, "Hasil bersih tersimpan.", Toast.LENGTH_SHORT).show() }
            else error = "Gagal menyimpan file hasil bersih."
        }
    }

    fun handleScan() {
        val media = picked ?: return
        if (phase == MetaPhase.Scanning || phase == MetaPhase.Removing) return
        error = ""; notice = ""; aiWarning = ""
        phase = MetaPhase.Scanning
        progress = 25
        progressLabel = "Membaca struktur biner & tag metadata file…"
        scope.launch {
            try {
                val local = engine.scan(media.name, media.mime)
                if (!local.optBoolean("ok")) {
                    phase = MetaPhase.Ready; progress = 0; progressLabel = ""
                    error = local.str("error").ifBlank { "Format file tidak didukung." }
                    return@launch
                }
                val mediaKind = local.str("mediaKind")
                progress = 55
                progressLabel = if (mediaKind == "video")
                    "Mengekstrak frame video & mengirim ke model AI (Cloudflare Vision)…"
                else "Mengirim gambar & daftar tag metadata ke model AI (Cloudflare Vision)…"
                val frames = local.optJSONArray("frames") ?: JSONArray()
                progress = 75
                progressLabel = "Model AI sedang membaca visual & memeriksa nama model AI di metadata…"
                var aiResponse: JSONObject? = null
                var transportError: String? = null
                try {
                    aiResponse = ProviderRepository.metadataScan(
                        JSONObject()
                            .put("filename", media.name)
                            .put("mime_type", local.str("mimeType").ifBlank { media.mime })
                            .put("media_kind", mediaKind)
                            .put("file_size", if (media.size > 0) media.size else local.optLong("fileSize"))
                            .put("binary_scan", local.optJSONObject("binaryScan") ?: JSONObject())
                            .put("frames", frames)
                    )
                } catch (e: Exception) {
                    transportError = e.message ?: "Model AI tidak dapat dihubungi."
                }
                val finalRes = engine.finalize(aiResponse, transportError)
                val result = parseScan(finalRes.optJSONObject("scan") ?: JSONObject())
                scan = result
                aiWarning = finalRes.str("warning")
                phase = MetaPhase.Scanned
                progress = 100
                progressLabel = ""
            } catch (e: Exception) {
                phase = MetaPhase.Ready; progress = 0; progressLabel = ""
                error = "Gagal memindai file: ${e.message ?: e}"
            }
        }
    }

    LaunchedEffect(initialMedia) {
        val media = initialMedia ?: return@LaunchedEffect
        var imported: File? = null
        phase = MetaPhase.Loading
        progressLabel = "Mengunduh file asli dari History (maks 250 MB)…"
        try {
            val file = HistoryMetadataSource.download(context, media)
            imported = file
            engine.setInput(Uri.fromFile(file))
            picked = PickedMedia(Uri.fromFile(file), media.fileName, file.length(), media.mimeType, media.isVideo)
            thumb = withContext(Dispatchers.IO) {
                loadThumbnail(context, Uri.fromFile(file), media.isVideo)?.asImageBitmap()
            }
            phase = MetaPhase.Ready
            progressLabel = ""
            notice = "Hasil History siap diperiksa. Tekan Scan Metadata untuk memulai."
        } catch (e: CancellationException) {
            imported?.delete()
            throw e
        } catch (e: Exception) {
            phase = MetaPhase.Idle
            progressLabel = ""
            error = e.message ?: "Gagal memuat hasil History. Silakan pilih file dari perangkat."
        }
        try {
            // Retain the original while the screen needs it for scan/removal.
            awaitCancellation()
        } finally {
            imported?.delete()
        }
    }

    fun handleRemove() {
        val media = picked ?: return
        val current = scan ?: return
        if (phase == MetaPhase.Removing) return
        error = ""; notice = ""; savedTo = ""
        phase = MetaPhase.Removing
        progress = 40
        progressLabel = if (media.size > 20L * 1024 * 1024)
            "Menghapus metadata video/media ukuran besar secara lossless di perangkat Anda…"
        else "Menghapus seluruh metadata AI secara lossless…"
        scope.launch {
            val name = cleanFileName(media.name, current.mimeType.ifBlank { media.mime })
            val outFile = File(File(context.cacheDir, "metadata-clean").apply { mkdirs() }, name)
            try {
                val res = engine.clean(media.name, current.mimeType.ifBlank { media.mime }, outFile)
                if (!res.optBoolean("ok")) {
                    outFile.delete()
                    phase = MetaPhase.Scanned; progress = 0; progressLabel = ""
                    error = res.str("error").ifBlank { "Gagal membersihkan metadata." }
                    return@launch
                }
                progress = 85
                progressLabel = "Menyelesaikan verifikasi bersih…"
                val after = res.optJSONObject("after") ?: JSONObject()
                val result = MetaClean(
                    removedCount = res.optInt("removedCount", current.totalEntries),
                    afterTotal = after.optInt("totalEntries"),
                    afterAiDetected = after.optBoolean("aiDetected"),
                    cleanedSize = res.optLong("cleanedSize", outFile.length()),
                    mimeType = res.str("mimeType").ifBlank { current.mimeType.ifBlank { media.mime } },
                    file = outFile,
                    fileName = name
                )
                clean = result
                progress = 100
                progressLabel = "Pembersihan selesai! File bersih siap diunduh."
                phase = MetaPhase.Cleaned
                notice = "Berhasil membersihkan ${result.removedCount} metadata. Tekan Download Hasil Bersih untuk menyimpan ke galeri."
            } catch (e: Exception) {
                outFile.delete()
                phase = MetaPhase.Scanned; progress = 0; progressLabel = ""
                error = e.message ?: "Gagal memproses pembersihan metadata."
            }
        }
    }

    fun handleDownload() {
        val c = clean ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            scope.launch {
                val res = withContext(Dispatchers.IO) { runCatching { saveToGallery(context, c) } }
                res.onSuccess {
                    val folder = if (c.mimeType.startsWith("video/")) "Movies/FLOWGEN" else "Pictures/FLOWGEN"
                    savedTo = "$folder/${c.fileName}"
                    Toast.makeText(context, "Tersimpan di $folder", Toast.LENGTH_SHORT).show()
                }.onFailure { error = "Gagal menyimpan hasil bersih: ${it.message ?: it}" }
            }
        } else {
            runCatching { saveLegacy.launch(c.fileName) }.onFailure { error = "Tidak dapat membuka penyimpanan." }
        }
    }

    fun handlePrimary() {
        when (phase) {
            MetaPhase.Idle -> openPicker()
            MetaPhase.Ready -> handleScan()
            MetaPhase.Scanned -> if (scan?.removable == true) handleRemove() else openPicker()
            MetaPhase.Cleaned -> handleDownload()
            else -> Unit
        }
    }

    Box(Modifier.fillMaxSize().background(MetaBg).padding(padding)) {
        // Mesin metadata BLEA (WebView tersembunyi, 1 dp, perlu terpasang agar
        // decoder video & canvas berjalan normal).
        AndroidView(
            factory = {
                (engine.webView.parent as? ViewGroup)?.removeView(engine.webView)
                engine.webView
            },
            modifier = Modifier.size(1.dp).alpha(0.01f)
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(onClick = onBack, color = MetaPanel, shape = RoundedCornerShape(9.dp)) {
                    Icon(Icons.Default.ArrowBack, "Kembali", tint = Color.White, modifier = Modifier.padding(6.dp).size(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("METADATA", color = MetaAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text("Cek & Hapus Metadata AI", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                "Unggah gambar (PNG, JPG, WebP, GIF) atau video (MP4, MOV, WebM) maks 250 MB. Model Vision AI Cloudflare memeriksa visual & seluruh tag metadata (EXIF, XMP, C2PA, nama model AI), lalu dibersihkan secara lossless di perangkat. Jika model AI tidak tersedia, metadata tetap dibersihkan oleh pemindai container biner.",
                color = MetaMuted, fontSize = 10.sp, lineHeight = 13.sp
            )

            // Langkah
            val activeStep = when (phase) {
                MetaPhase.Idle, MetaPhase.Loading -> 1
                MetaPhase.Ready, MetaPhase.Scanning -> 2
                MetaPhase.Scanned, MetaPhase.Removing -> 3
                MetaPhase.Cleaned -> 4
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("Upload", "Scan", "Remove AI", "Download").forEachIndexed { i, label ->
                    val n = i + 1
                    val done = when (n) {
                        1 -> picked != null
                        2 -> scan != null
                        else -> phase == MetaPhase.Cleaned
                    }
                    val active = n == activeStep
                    Surface(
                        color = when { active -> MetaAccent; done -> MetaDeepGreen.copy(alpha = 0.25f); else -> MetaPanel },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "$n · $label", color = if (done && !active) MetaGreen else Color.White,
                            fontSize = 9.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (error.isNotBlank()) MetaAlert(Icons.Default.Warning, MetaRed, "Terjadi masalah: $error")
            if (aiWarning.isNotBlank()) MetaAlert(
                Icons.Default.Warning, MetaWarn,
                "Pemindaian AI dilewati: $aiWarning Metadata biner tetap dibaca & siap dibersihkan tanpa model AI."
            )
            if (notice.isNotBlank()) MetaAlert(Icons.Default.CheckCircle, MetaGreen, notice)

            // Kartu media
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MetaPanel).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (picked?.isVideo == true) Icons.Default.Movie else Icons.Default.Upload, null,
                        tint = Color.White, modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (picked != null) "Media Terpilih" else "Upload Gambar / Video",
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    if (picked != null && phase != MetaPhase.Loading && phase != MetaPhase.Scanning && phase != MetaPhase.Removing) {
                        Surface(onClick = { resetAll() }, color = MetaPanelAlt, shape = RoundedCornerShape(8.dp)) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Ganti File", color = Color.White, fontSize = 10.sp)
                            }
                        }
                    }
                }
                val media = picked
                if (media == null) {
                    Surface(
                        onClick = { openPicker() }, color = MetaPanelAlt, shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().border(1.dp, MetaAccent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    ) {
                        Column(Modifier.padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Upload, null, tint = MetaAccent, modifier = Modifier.size(24.dp))
                            Text("Ketuk untuk memilih gambar atau video", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("PNG · JPG/JPEG · WebP · GIF · MP4 · MOV · WebM (maks 250 MB)", color = MetaMuted, fontSize = 9.sp)
                        }
                    }
                } else {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 220.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = thumb
                        if (bmp != null) {
                            Image(bmp, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp))
                        } else {
                            Icon(if (media.isVideo) Icons.Default.Movie else Icons.Default.Upload, null, tint = MetaMuted, modifier = Modifier.size(28.dp).padding(vertical = 20.dp))
                        }
                        val s = scan
                        if (s?.aiDetected == true && phase != MetaPhase.Cleaned) {
                            MetaPill("AI TERDETEKSI", MetaRed, Modifier.align(Alignment.TopStart).padding(6.dp))
                        }
                        if (phase == MetaPhase.Cleaned) {
                            MetaPill("BERSIH", MetaDeepGreen, Modifier.align(Alignment.TopStart).padding(6.dp))
                        }
                    }
                    Text(media.name, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            if (media.size > 0) formatBytesCompact(media.size) else null,
                            scan?.formatLabel?.ifBlank { null } ?: media.mime.ifBlank { null },
                            clean?.let { "Bersih: ${formatBytesCompact(it.cleanedSize)}" }
                        ).joinToString(" · "),
                        color = MetaMuted, fontSize = 9.sp
                    )
                }

                if (phase == MetaPhase.Loading || phase == MetaPhase.Scanning || phase == MetaPhase.Removing || (phase == MetaPhase.Cleaned && progressLabel.isNotBlank())) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        color = if (phase == MetaPhase.Cleaned) MetaGreen else MetaAccent,
                        trackColor = MetaPanelAlt,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp))
                    )
                    if (progressLabel.isNotBlank()) Text(progressLabel, color = if (phase == MetaPhase.Cleaned) MetaGreen else MetaMuted, fontSize = 9.sp)
                }

                val busy = phase == MetaPhase.Loading || phase == MetaPhase.Scanning || phase == MetaPhase.Removing
                val (label, icon, color) = when (phase) {
                    MetaPhase.Loading -> Triple("Memuat Hasil History…", Icons.Default.Download, MetaAccent)
                    MetaPhase.Idle -> Triple("Pilih Gambar / Video", Icons.Default.Upload, MetaAccent)
                    MetaPhase.Ready -> Triple("Scan Metadata", Icons.Default.ManageSearch, MetaAccent)
                    MetaPhase.Scanning -> Triple("Memindai Metadata…", Icons.Default.ManageSearch, MetaAccent)
                    MetaPhase.Scanned -> if (scan?.removable == true)
                        Triple("Remove Metadata", Icons.Default.CleaningServices, MetaRed)
                    else Triple("Upload File Lain", Icons.Default.Upload, MetaAccent)
                    MetaPhase.Removing -> Triple("Membersihkan… ($progress%)", Icons.Default.CleaningServices, MetaRed)
                    MetaPhase.Cleaned -> Triple("Download Hasil Bersih", Icons.Default.Download, MetaDeepGreen)
                }
                Button(
                    onClick = { handlePrimary() },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = color, disabledContainerColor = color.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.fillMaxWidth().height(38.dp)
                ) {
                    if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    else Icon(icon, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                if (phase == MetaPhase.Cleaned) {
                    Surface(onClick = { openPicker() }, color = MetaPanelAlt, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text("Upload File Lain", color = Color.White, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                if (savedTo.isNotBlank()) Text("Tersimpan: $savedTo", color = MetaGreen, fontSize = 9.sp)
            }

            // Kartu hasil scan
            MetaReportCard(scan, clean, phase, picked != null)
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetaReportCard(scan: MetaScan?, clean: MetaClean?, phase: MetaPhase, hasFile: Boolean) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MetaPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ManageSearch, null, tint = Color.White, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text("Hasil Scan Metadata", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (scan != null) {
                when {
                    phase == MetaPhase.Cleaned -> MetaPill("Bersih Terverifikasi", MetaDeepGreen)
                    scan.visualOnlyWarning -> MetaPill("Indikasi AI · Bukan Tag File", MetaWarn)
                    scan.aiDetected -> MetaPill("Indikasi AI Terdeteksi", MetaRed)
                    scan.totalEntries > 0 -> MetaPill("Metadata Standar (${scan.totalEntries})", MetaWarn)
                    else -> MetaPill("Tidak Ada Metadata AI", MetaDeepGreen)
                }
            }
        }
        if (scan == null) {
            Text("Belum ada hasil scan", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (hasFile) "Tekan \"Scan Metadata\" untuk memeriksa apakah file ini mengandung jejak generator AI, Content Credentials (C2PA), EXIF, atau XMP."
                else "Unggah gambar atau video terlebih dahulu lalu tekan Scan Metadata.",
                color = MetaMuted, fontSize = 10.sp, lineHeight = 13.sp
            )
            listOf(
                "C2PA / Content Credentials (JUMBF, caBX, OpenAI Sora / DALL-E)",
                "Alibaba Wan / Qwen AIGC, Kling, Seedance, Hailuo, Runway",
                "ComfyUI workflow JSON, Stable Diffusion parameters, Midjourney",
                "Google Veo / Imagen / SynthID, IPTC DigitalSourceType, EXIF & XMP"
            ).forEach { Text("• $it", color = MetaMuted, fontSize = 9.sp) }
            return@Column
        }

        if (phase == MetaPhase.Cleaned && clean != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MetaStat("Sebelum", "${scan.totalEntries} item (${scan.aiEntriesCount} AI)", Color.White, Modifier.weight(1f))
                MetaStat("Dihapus", "${clean.removedCount} item", Color.White, Modifier.weight(1f))
                MetaStat(
                    "Verifikasi",
                    if (clean.afterAiDetected) "Masih ada sisa" else "${clean.afterTotal} tersisa · Bersih",
                    if (clean.afterAiDetected) MetaWarn else MetaGreen, Modifier.weight(1f)
                )
            }
        }

        if (scan.aiModel.isNotBlank()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MetaPanelAlt).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Dipindai dengan Cloudflare AI" + if (scan.aiFallback) " (fallback)" else "",
                        color = MetaGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold
                    )
                    Text(scan.aiModel, color = Color.White, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
                    if (scan.framesAnalyzed > 0) Text("${scan.framesAnalyzed} frame visual dibaca", color = MetaMuted, fontSize = 9.sp)
                }
                if (scan.visualAssessment.isNotBlank()) {
                    Text("Analisis Visual AI: ${scan.visualAssessment}", color = Color.White, fontSize = 10.sp, lineHeight = 13.sp)
                }
                if (scan.aiSummary.isNotBlank() && scan.aiSummary != scan.visualAssessment) {
                    Text(scan.aiSummary, color = MetaMuted, fontSize = 10.sp, lineHeight = 13.sp)
                }
            }
        }

        when {
            scan.aiDetected -> Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MetaRed.copy(alpha = 0.12f))
                    .border(1.dp, MetaRed.copy(alpha = 0.4f), RoundedCornerShape(9.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("Terdeteksi Nama Model / Jejak Buatan AI", color = MetaRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (scan.visualOnlyWarning)
                        "AI melaporkan indikasi konten buatan AI, tetapi pembaca file tidak menemukan metadata biner yang dapat dihapus. Tombol Remove Metadata tidak ditampilkan karena tidak ada tag terverifikasi untuk dibersihkan. Dugaan nama tag dari AI bukan bukti tag tersebut ada di file; watermark/gaya visual juga tidak bisa dihapus lewat tool ini."
                    else "Ditemukan indikasi AI. Hanya tag pada bagian metadata terverifikasi yang akan diproses saat Anda menekan Remove Metadata; dugaan AI yang belum terverifikasi tidak termasuk.",
                    color = Color.White, fontSize = 10.sp, lineHeight = 13.sp
                )
                if (scan.detectedTools.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        scan.detectedTools.forEach { MetaPill(it, MetaRed) }
                    }
                }
                scan.aiSignals.forEach { Text("• $it", color = MetaMuted, fontSize = 9.sp, lineHeight = 12.sp) }
            }
            scan.totalEntries > 0 -> MetaAlert(
                Icons.Default.Warning, MetaWarn,
                "Tidak ditemukan nama model AI pada gambar/video ini. Namun file ini memiliki ${scan.totalEntries} metadata standar (EXIF / XMP / Tag Container) yang tercantum di bawah dan siap dihapus."
            )
            else -> MetaAlert(
                Icons.Default.Shield, MetaGreen,
                "File sudah bersih. " + if (scan.aiSkipped)
                    "Pemindai container tidak menemukan metadata AI, nama model, C2PA, EXIF, maupun tag tersembunyi."
                else "AI dan pemindai container tidak menemukan metadata AI, nama model, C2PA, EXIF, maupun tag tersembunyi."
            )
        }

        if (scan.detail.isNotEmpty()) {
            Text("Detail Metadata", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(
                "Detail teknis file di bawah ini bukan penanda AIGC; penanda AI (bila ada) ditandai terpisah pada hasil scan di atas dan daftar tag di bawah.",
                color = MetaMuted, fontSize = 9.sp, lineHeight = 12.sp
            )
            scan.detail.groupBy { it.group }.forEach { (group, rows) ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MetaPanelAlt)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (group.isNotBlank()) Text(group, color = MetaAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    rows.forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(row.label, color = MetaMuted, fontSize = 9.sp, modifier = Modifier.weight(0.42f))
                            Text(
                                row.value.ifBlank { "tidak ada" },
                                color = if (row.value == "tidak ada" || row.value.isBlank()) MetaMuted else Color.White,
                                fontSize = 9.sp, modifier = Modifier.weight(0.58f)
                            )
                        }
                    }
                }
            }
        }

        val removableEntries = scan.entries.filter { it.willRemove != false }
        val unverifiedEntries = scan.entries.filter { it.willRemove == false }
        if (removableEntries.isNotEmpty()) {
            Text(
                if (phase == MetaPhase.Cleaned) "Metadata yang Diproses (${removableEntries.size})"
                else "Tag & Metadata Terverifikasi yang Akan Dihapus (${removableEntries.size})",
                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold
            )
            removableEntries.forEach { e -> MetaEntryRow(e, phase == MetaPhase.Cleaned) }
        }
        if (unverifiedEntries.isNotEmpty()) {
            Text(
                "Dugaan AI / Visual — Bukan Tag Terverifikasi (${unverifiedEntries.size})",
                color = MetaWarn, fontSize = 11.sp, fontWeight = FontWeight.Bold
            )
            unverifiedEntries.forEach { e -> MetaEntryRow(e, false) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetaEntryRow(e: MetaEntry, cleaned: Boolean) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (e.isAi) MetaRed.copy(alpha = 0.08f) else MetaPanelAlt)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (e.group.isNotBlank()) MetaPill(e.group, MetaMuted)
            Text(e.key, color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            if (e.modelName.isNotBlank()) MetaPill(e.modelName, MetaWarn)
            if (e.isAi) MetaPill("AI Indicator", MetaRed)
            when {
                e.willRemove == false -> MetaPill("Tidak Terverifikasi", MetaMuted)
                cleaned -> MetaPill("Diproses", MetaDeepGreen)
                else -> MetaPill("Akan Dihapus", MetaAccent)
            }
        }
        if (e.value.isNotBlank()) Text(e.value, color = MetaMuted, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (e.location.isNotBlank()) Text(e.location, color = MetaMuted.copy(alpha = 0.7f), fontSize = 8.sp)
        if (e.reason.isNotBlank()) Text(e.reason, color = MetaWarn, fontSize = 9.sp, lineHeight = 12.sp)
    }
}

@Composable
private fun MetaPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(text, color = if (color == MetaMuted) Color.White else color, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MetaStat(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(MetaPanelAlt).padding(6.dp)) {
        Text(label, color = MetaMuted, fontSize = 8.sp)
        Text(value, color = valueColor, fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp)
    }
}

@Composable
private fun MetaAlert(icon: ImageVector, color: Color, text: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(9.dp)).padding(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, fontSize = 10.sp, lineHeight = 13.sp)
    }
}
