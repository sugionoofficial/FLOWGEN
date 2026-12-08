package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.MediaController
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.flowgen.ai.account.MaxAdzEstimate
import com.flowgen.ai.account.MaxAdzOptions
import com.flowgen.ai.account.MaxAdzRecord
import com.flowgen.ai.account.MaxAdzRepository
import com.flowgen.ai.account.MaxAdzTemplate
import com.flowgen.ai.account.MaxAdzTemplateCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URL

private val MzBg = Color(0xFF0B0906)
private val MzPanel = Color(0xFF17130E)
private val MzField = Color(0xFF211B14)
private val MzAccent = Color(0xFFFF8A1F)
private val MzMuted = Color(0xFF9C948A)
private val MzOk = Color(0xFF39FF88)
private val MzRed = Color(0xFFFF5A47)
private val MzLine = Color(0x33FFFFFF)

/** Halaman MaxAdz Video tetap terbuka saat berpindah tab lalu kembali ke Generate. */
internal object MaxAdzUiState {
    var open = false
}

private fun compressImage(context: Context, uri: Uri): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: return null
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
    bmp.recycle()
    out.toByteArray()
}.getOrNull()

/** Gambar dari URL (cover hasil generate / template). Muat di thread IO —
 *  jaringan di main thread dibuang Android (NetworkOnMainThreadException). */
@Composable
private fun CoverImage(url: String, modifier: Modifier = Modifier) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, url) {
        if (url.isNotBlank()) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = URL(url).openConnection().apply {
                        connectTimeout = 15_000
                        readTimeout = 20_000
                        // CDN MaxAdz bisa menolak User-Agent bawaan Dalvik.
                        setRequestProperty(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
                        )
                        setRequestProperty("Referer", "https://maxadz.com/")
                    }
                    conn.getInputStream().use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val image = bmp
    if (image != null) {
        Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier.background(Color(0xFF141210)))
    }
}

private fun prettyDate(iso: String): String {
    if (iso.length < 16) return iso
    return iso.substring(0, 16).replace('T', ' ')
}

/** "9:16" → 0.5625 untuk tinggi gambar hasil generate. */
private fun ratioFloat(r: String): Float {
    val parts = r.split(":")
    if (parts.size == 2) {
        val a = parts[0].toFloatOrNull()
        val b = parts[1].toFloatOrNull()
        if (a != null && b != null && b > 0f) return a / b
    }
    return 1f
}

/**
 * Generate → MaxAdz Video. Prompt + foto referensi → video iklan AI dikerjakan
 * oleh akun MaxAdz yang dikelola admin, lewat edge function `maxadz` (kredensial
 * tidak pernah sampai ke HP). Riwayat diambil langsung dari MaxAdz.
 */
@Composable
fun MaxAdzScreen(
    padding: PaddingValues,
    onBack: () -> Unit,
    hasActiveSubscription: Boolean,
    onRequireSubscription: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var options by remember { mutableStateOf<MaxAdzOptions?>(null) }
    var optionsError by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var balance by remember { mutableStateOf<Long?>(null) }

    var prompt by remember { mutableStateOf("") }
    var refUri by remember { mutableStateOf<Uri?>(null) }
    var refBytes by remember { mutableStateOf<ByteArray?>(null) }
    /** Tab generate: video | gambar | template. */
    var genTab by remember { mutableStateOf("video") }
    var modelId by remember { mutableStateOf("") }
    var imageModelId by remember { mutableStateOf("") }
    var ratio by remember { mutableStateOf("9:16") }
    var resolution by remember { mutableStateOf("720p") }
    var duration by remember { mutableStateOf<Int?>(null) }
    /** Kualitas gambar: 1K / 2K / 4K. */
    var quality by remember { mutableStateOf("1K") }
    /** Template yang sedang diterapkan (ikut disubmit). */
    var templateId by remember { mutableStateOf("") }
    var templateName by remember { mutableStateOf("") }
    var templateRefs by remember { mutableStateOf<List<String>>(emptyList()) }
    // ---- State tab Template ----
    var tplCategories by remember { mutableStateOf<List<MaxAdzTemplateCategory>>(emptyList()) }
    var tplCategory by remember { mutableStateOf<Int?>(null) }
    var tplType by remember { mutableStateOf<Int?>(null) } // null=semua, 1=gambar, 2=video
    var templates by remember { mutableStateOf<List<MaxAdzTemplate>>(emptyList()) }
    var tplLoading by remember { mutableStateOf(false) }

    var estimate by remember { mutableStateOf<MaxAdzEstimate?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var pendingId by remember { mutableStateOf<String?>(null) }
    /** Akun MaxAdz pemilik record — poll status harus ke akun yang sama (multi-akun). */
    var pendingAccountId by remember { mutableStateOf<Int?>(null) }
    var current by remember { mutableStateOf<MaxAdzRecord?>(null) }
    var history by remember { mutableStateOf<List<MaxAdzRecord>>(emptyList()) }
    var historyLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }

    BackHandler { onBack() }

    fun loadBootstrap() {
        scope.launch {
            loading = true; optionsError = ""
            runCatching { MaxAdzRepository.options() }
                .onSuccess { o ->
                    options = o
                    if (o.models.none { it.id == modelId }) modelId = o.models.firstOrNull()?.id ?: ""
                    if (o.imageModels.none { it.id == imageModelId }) imageModelId = o.imageModels.firstOrNull()?.id ?: ""
                    if (o.ratios.none { it == ratio }) ratio = o.ratios.firstOrNull() ?: "9:16"
                    if (o.resolutions.none { it == resolution }) resolution = o.resolutions.firstOrNull() ?: "720p"
                    if (o.qualities.none { it == quality }) quality = o.qualities.firstOrNull() ?: "1K"
                    if (duration != null && o.durations.none { it == duration }) duration = o.durations.firstOrNull()
                }
                .onFailure { optionsError = it.message ?: "Gagal memuat konfigurasi MaxAdz." }
            runCatching { MaxAdzRepository.points() }
                .onSuccess { balance = it }
                .onFailure { /* saldo menyusul */ }
            runCatching { MaxAdzRepository.list(1, 15, type = if (genTab == "gambar") 1 else 2) }
                .onSuccess { history = it }
                .onFailure { if (optionsError.isBlank()) optionsError = it.message ?: "" }
            loading = false
        }
    }
    LaunchedEffect(Unit) { loadBootstrap() }

    fun refreshHistory() {
        scope.launch {
            historyLoading = true
            runCatching { MaxAdzRepository.list(1, 15, type = if (genTab == "gambar") 1 else 2) }
                .onSuccess { history = it }
            runCatching { MaxAdzRepository.points() }.onSuccess { balance = it }
            historyLoading = false
        }
    }

    // Muat data template saat tab Template aktif.
    LaunchedEffect(genTab, tplCategory, tplType) {
        if (genTab != "template") return@LaunchedEffect
        tplLoading = true
        if (tplCategories.isEmpty()) {
            runCatching { MaxAdzRepository.templateCategories() }
                .onSuccess { tplCategories = it }
        }
        runCatching {
            MaxAdzRepository.templates(pageNum = 1, pageSize = 24, type = tplType, categoryId = tplCategory)
        }.onSuccess { templates = it.first }
            .onFailure { error = it.message ?: "Gagal memuat template." }
        tplLoading = false
    }

    // Ganti tab → rapikan pilihan rasio agar tetap valid untuk jenis generate itu.
    fun switchTab(tab: String) {
        genTab = tab
        error = ""; info = ""; estimate = null
        val o = options ?: return
        when (tab) {
            "video" -> if (o.ratios.none { it == ratio }) ratio = o.ratios.firstOrNull() ?: "9:16"
            "gambar" -> if (o.imageRatios.none { it == ratio }) ratio = o.imageRatios.firstOrNull() ?: "1:1"
        }
        if (tab != "template") refreshHistory()
    }



    // Estimasi poin otomatis saat parameter berubah (debounce).
    val refCount = if (refBytes != null || templateRefs.isNotEmpty()) 1 else 0
    LaunchedEffect(options, genTab, modelId, imageModelId, ratio, quality, resolution, duration, refCount) {
        if (options == null || genTab == "template") return@LaunchedEffect
        delay(700)
        val img = genTab == "gambar"
        runCatching {
            MaxAdzRepository.estimate(
                modelId = (if (img) imageModelId else modelId).ifBlank { null },
                ratio = ratio,
                resolution = if (img) null else resolution,
                duration = if (img) null else duration,
                refImageCount = refCount,
                mode = if (img) 1 else 2,
                quality = if (img) quality else null
            )
        }.onSuccess { estimate = it }
    }

    // Polling status generate yang sedang berjalan (ke akun pemilik record).
    LaunchedEffect(pendingId, pendingAccountId) {
        val id = pendingId ?: return@LaunchedEffect
        val accId = pendingAccountId
        var failures = 0
        while (true) {
            val r = runCatching { MaxAdzRepository.status(id, accId) }
            r.onSuccess { rec ->
                failures = 0
                current = rec
                if (rec.done) {
                    if (rec.success) {
                        info = if (rec.isImage) "Gambar selesai dibuat 🖼️" else "Video selesai dibuat 🎬"
                        Toast(context, if (rec.isImage) "Gambar MaxAdz selesai dibuat." else "Video MaxAdz selesai dibuat.")
                    } else {
                        error = rec.errorMsg.ifBlank { "Generate gagal. Coba ubah prompt atau model." }
                    }
                    pendingId = null
                    pendingAccountId = null
                    refreshHistory()
                    break
                }
            }.onFailure { failures++ }
            if (failures >= 6) {
                error = r.exceptionOrNull()?.message ?: "Status generate tidak dapat diperiksa."
                pendingId = null
                pendingAccountId = null
                break
            }
            delay(4_000)
        }
    }

    val opts = options
    val generating = pendingId != null

    fun pickRef(uri: Uri) {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { compressImage(context, uri) }
            if (bytes == null) {
                error = "Gambar referensi tidak bisa dibaca."
            } else {
                refUri = uri; refBytes = bytes; error = ""
            }
        }
    }
    val refPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pickRef(uri)
    }

    fun generate() {
        if (!hasActiveSubscription) { onRequireSubscription(); return }
        val p = prompt.trim()
        val img = genTab == "gambar"
        when {
            p.isEmpty() -> { error = if (img) "Tulis deskripsi gambar dulu." else "Tulis deskripsi video iklan dulu."; return }
            p.length > 4000 -> { error = "Prompt maksimal 4000 karakter."; return }
            generating -> { error = "Masih ada generate yang diproses. Tunggu selesai dulu."; return }
        }
        scope.launch {
            submitting = true; error = ""; info = ""
            runCatching {
                // 1) Upload foto referensi bila ada → URL permanen MaxAdz.
                val refs = mutableListOf<String>()
                templateRefs.forEach { refs.add(it) } // preset referensi dari template
                refBytes?.let { b ->
                    refs.add(MaxAdzRepository.upload(b))
                }
                // 2) Submit generate (1=gambar, 2=video) → record_id.
                MaxAdzRepository.submit(
                    prompt = p,
                    modelId = (if (img) imageModelId else modelId).ifBlank { null },
                    ratio = ratio,
                    resolution = if (img) null else resolution,
                    duration = if (img) null else duration,
                    refImages = refs,
                    mode = if (img) 1 else 2,
                    quality = if (img) quality else null,
                    templateId = templateId.ifBlank { null }
                )
            }.onSuccess { submitted ->
                pendingId = submitted.recordId
                pendingAccountId = submitted.accountId
                current = null
                info = if (img) "Generate gambar dikirim — poin dibekukan selama proses."
 else "Generate video dikirim — poin dibekukan selama proses."
            }.onFailure { error = it.message ?: if (img) "Generate gambar gagal." else "Generate video gagal." }
            submitting = false
        }
    }

    Box(Modifier.fillMaxSize().background(MzBg)) {
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ---- Top bar ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable { onBack() }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.ArrowBack, "Kembali", tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("GENERATE", color = MzMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Text("MAXADZ VIDEO", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (balance != null) MzAccent.copy(alpha = 0.15f) else Color.Transparent)
                        .border(1.dp, if (balance != null) MzAccent else MzLine, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        balance?.let { "◉ $it poin" } ?: "◉ --",
                        color = if (balance != null) MzAccent else MzMuted,
                        fontSize = 9.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
            Text(
                "Video & gambar iklan AI dari prompt — dikerjakan di balik layar oleh MaxAdz. Pakai template siap pakai bila perlu.",
                color = MzMuted, fontSize = 10.sp
            )
            // ---- Tab: Video | Gambar | Template ----
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Video", genTab == "video") { switchTab("video") }
                Chip("Gambar", genTab == "gambar") { switchTab("gambar") }
                Chip("Template", genTab == "template") { switchTab("template") }
            }

            if (loading) {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MzAccent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                }
            }

            if (optionsError.isNotBlank()) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MzPanel)
                        .border(1.dp, MzRed.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Column {
                        Text(optionsError, color = MzRed, fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Muat ulang", color = MzAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { loadBootstrap() }
                        )
                    }
                }
            }

            if (!loading && opts != null) {
                if (genTab == "template") {
                    // ---- Tab Template: pilih template siap pakai ----
                    if (templateName.isNotBlank()) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                                .background(MzAccent.copy(alpha = 0.12f))
                                .border(1.dp, MzAccent, RoundedCornerShape(9.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Template: $templateName", color = MzAccent, fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "Preset terisi di form — buka tab Video/Gambar untuk generate.",
                                    color = MzMuted, fontSize = 9.sp
                                )
                            }
                            Icon(
                                Icons.Default.Close, "Lepas template",
                                tint = MzMuted,
                                modifier = Modifier.size(15.dp).clickable {
                                    templateId = ""; templateName = ""; templateRefs = emptyList()
                                }
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    OptionLabel("TIPE")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("Semua", tplType == null) { tplType = null }
                        Chip("Gambar", tplType == 1) { tplType = 1 }
                        Chip("Video", tplType == 2) { tplType = 2 }
                    }
                    OptionLabel("KATEGORI")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("Semua", tplCategory == null) { tplCategory = null }
                        tplCategories.forEach { c ->
                            Chip(c.name, tplCategory == c.id) { tplCategory = c.id }
                        }
                    }
                    if (tplLoading) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = MzAccent, strokeWidth = 3.dp, modifier = Modifier.size(24.dp))
                        }
                    } else if (templates.isEmpty()) {
                        Text("Belum ada template. Coba ubah kategori atau tipe.", color = MzMuted, fontSize = 10.sp)
                    }
                    templates.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { t ->
                                TemplateCard(
                                    t,
                                    Modifier.weight(1f)
                                ) {
                                    if (tplLoading) return@TemplateCard
                                    scope.launch {
                                        tplLoading = true
                                        runCatching { MaxAdzRepository.templateDetail(t.id) }
                                            .onSuccess { d ->
                                                if (d.prompt.isNotBlank()) prompt = d.prompt
                                                if (d.modelId.isNotBlank()) {
                                                    if (d.type == 1) imageModelId = d.modelId else modelId = d.modelId
                                                }
                                                if (d.ratio.isNotBlank()) ratio = d.ratio
                                                if (d.quality.isNotBlank()) quality = d.quality
                                                if (d.resolution.isNotBlank()) resolution = d.resolution
                                                if (d.duration > 0) duration = d.duration
                                                templateId = d.id.ifBlank { t.id }
                                                templateName = d.name.ifBlank { t.name }
                                                templateRefs = d.refImages
                                                switchTab(if (d.type == 1) "gambar" else "video")
                                                info = "Template \"${d.name.ifBlank { t.name }}\" diterapkan. Cek form lalu tekan Generate."
                                                Toast(context, "Template diterapkan ✓")
                                            }
                                            .onFailure { error = it.message ?: "Gagal memuat detail template." }
                                        tplLoading = false
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                } else {
                // ---- Prompt ----
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Contoh: botol parfum di atas meja hitam, kamera perlahan mendekati botol, cahaya sinematik", color = MzMuted.copy(alpha = 0.7f), fontSize = 12.sp) },
                    minLines = 3,
                    maxLines = 6,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MzAccent,
                        unfocusedBorderColor = MzLine,
                        focusedContainerColor = MzField,
                        unfocusedContainerColor = MzField,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = MzAccent
                    ),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = Color.White)
                )

                // ---- Badge template yang sedang diterapkan ----
                if (templateName.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(MzAccent.copy(alpha = 0.12f))
                            .border(1.dp, MzAccent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Template: $templateName", color = MzAccent, fontSize = 10.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Default.Close, "Lepas template",
                            tint = MzMuted,
                            modifier = Modifier.size(14.dp).clickable {
                                templateId = ""; templateName = ""; templateRefs = emptyList()
                            }
                        )
                    }
                }

                // ---- Foto referensi ----
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ref = refUri
                    if (ref != null) {
                        val refBmp = remember(refBytes) {
                            refBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                        }
                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).border(1.dp, MzLine, RoundedCornerShape(8.dp))) {
                            val preview = refBmp
                            if (preview != null) {
                                Image(preview, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            } else {
                                Box(Modifier.fillMaxSize().background(MzField), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Image, null, tint = MzMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Foto referensi terpasang", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text("1 foto · akan diunggah ke MaxAdz sebelum generate", color = MzMuted, fontSize = 9.sp)
                        }
                        Icon(
                            Icons.Default.Close, "Hapus foto",
                            tint = MzMuted,
                            modifier = Modifier.size(18.dp).clickable { refUri = null; refBytes = null }
                        )
                    } else {
                        Row(
                            Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, MzLine, RoundedCornerShape(8.dp))
                                .clickable { refPicker.launch(arrayOf("image/*")) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Image, null, tint = MzAccent, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Tambah foto produk", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.weight(1f))
                        Text("opsional", color = MzMuted, fontSize = 9.sp)
                    }
                }

                // ---- Model (per jenis generate) ----
                OptionLabel(if (genTab == "gambar") "MODEL GAMBAR" else "MODEL VIDEO")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (if (genTab == "gambar") opts.imageModels else opts.models).forEach { m ->
                        val mid = m.id
                        Chip(m.name.ifBlank { "Default" }, mid == (if (genTab == "gambar") imageModelId else modelId)) {
                            if (genTab == "gambar") imageModelId = mid else modelId = mid
                        }
                    }
                }

                // ---- Rasio / Resolusi / Durasi (video) · Rasio + Kualitas (gambar) ----
                OptionLabel("RASIO")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (if (genTab == "gambar") opts.imageRatios else opts.ratios).forEach { r ->
                        Chip(r, r == ratio) { ratio = r }
                    }
                }
                if (genTab == "gambar") {
                    OptionLabel("KUALITAS")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        opts.qualities.forEach { q -> Chip(q, q == quality) { quality = q } }
                    }
                } else {
                    OptionLabel("RESOLUSI")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        opts.resolutions.forEach { r -> Chip(r, r == resolution) { resolution = r } }
                    }
                    if (opts.durations.size > 1) {
                        OptionLabel("DURASI")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            opts.durations.forEach { d ->
                                Chip("${d} dtk", duration == d || (duration == null && d == opts.durations.first())) {
                                    duration = if (duration == d) null else d
                                }
                            }
                        }
                    }
                }

                // ---- Estimasi ----
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Estimasi biaya:", color = MzMuted, fontSize = 11.sp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        estimate?.points?.let { "$it poin" } ?: "—",
                        color = MzAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold
                    )
                    estimate?.let { e ->
                        if (e.discountPercent != null && e.originalPoints != null) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "coret ${e.originalPoints} · -${e.discountPercent}%",
                                color = MzMuted, fontSize = 9.sp
                            )
                        }
                        if (e.modelName.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(e.modelName, color = MzMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // ---- Tombol generate ----
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (submitting || generating) MzAccent.copy(alpha = 0.45f) else MzAccent)
                        .clickable(enabled = !submitting && !generating) { generate() }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (submitting) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("MENGIRIM…", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        } else if (generating) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("MEMPROSES…", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        } else {
                            Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (genTab == "gambar") "GENERATE GAMBAR" else "GENERATE VIDEO",
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black
                            )
                        }
                    }
                }

                if (info.isNotBlank()) Text(info, color = MzOk, fontSize = 10.sp)
                if (error.isNotBlank()) Text(error, color = MzRed, fontSize = 10.sp)

                // ---- Status proses ----
                val rec = current
                if (generating) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MzPanel)
                            .border(1.dp, MzAccent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(color = MzAccent, strokeWidth = 2.5.dp, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (genTab == "gambar") "Gambar sedang dibuat di MaxAdz…" else "Video sedang dibuat di MaxAdz…",
                                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                "Biasanya 1–10 menit tergantung model. Boleh tinggalkan halaman ini — buka lagi untuk melihat hasilnya.",
                                color = MzMuted, fontSize = 9.sp
                            )
                        }
                    }
                }

                // ---- Hasil ----
                if (rec != null && rec.done) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MzPanel)
                            .border(1.dp, MzLine, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (rec.success && rec.resultUrl.isNotBlank()) {
                                if (rec.isImage) {
                                    CoverImage(
                                        rec.resultUrl,
                                        Modifier.fillMaxWidth().aspectRatio(ratioFloat(rec.ratio))
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    MzVideoPlayer(rec.resultUrl)
                                }
                                Text(
                                    rec.prompt.ifBlank { prompt }.take(220),
                                    color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        listOf(rec.modelName, rec.ratio, rec.resolution, rec.quality,
                                            rec.duration.takeIf { it > 0 }?.let { "$it dtk" } ?: "")
                                            .filter { it.isNotBlank() }.joinToString(" · "),
                                        color = MzMuted, fontSize = 9.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    // Unduh hasil (video/gambar) ke galeri.
                                    Box(
                                        Modifier.clip(RoundedCornerShape(8.dp))
                                            .background(MzAccent.copy(alpha = 0.14f))
                                            .border(1.dp, MzAccent.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                            .clickable {
                                                val clean = rec.resultUrl.substringBefore('?')
                                                val ext = clean.substringAfterLast('.', "").lowercase()
                                                    .takeIf { it in setOf("png", "jpg", "jpeg", "webp", "mp4", "m4v", "webm", "mov") }
                                                    ?: if (rec.isImage) "jpg" else "mp4"
                                                downloadHistoryMedia(
                                                    context,
                                                    HistoryMedia(
                                                        key = "maxadz-${rec.id}",
                                                        url = rec.resultUrl,
                                                        isVideo = !rec.isImage,
                                                        fileName = "flowgen_maxadz_${rec.id}.$ext"
                                                    )
                                                )
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Download, null, tint = MzAccent, modifier = Modifier.size(13.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("UNDUH", color = MzAccent, fontSize = 10.sp, fontWeight = FontWeight.Black)
                                        }
                                    }
                                }
                            } else {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(999.dp)).background(MzRed))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Generate gagal", color = MzRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    rec.errorMsg.ifBlank { "Coba ubah prompt, foto referensi, atau pilih model lain." },
                                    color = MzMuted, fontSize = 10.sp
                                )
                            }
                        }
                    }
                }

                // ---- Riwayat ----
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.History, null, tint = MzMuted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (genTab == "gambar") "RIWAYAT GAMBAR" else "RIWAYAT VIDEO",
                        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black
                    )
                    Spacer(Modifier.weight(1f))
                    if (historyLoading) {
                        CircularProgressIndicator(color = MzAccent, strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                    } else {
                        Icon(
                            Icons.Default.Refresh, "Muat ulang riwayat",
                            tint = MzMuted,
                            modifier = Modifier.size(14.dp).clickable { refreshHistory() }
                        )
                    }
                }
                if (history.isEmpty()) {
                    Text(
                        if (genTab == "gambar") "Belum ada gambar. Hasil generate akan muncul di sini."
                        else "Belum ada video. Hasil generate akan muncul di sini.",
                        color = MzMuted, fontSize = 10.sp
                    )
                }
                history.forEach { item ->
                    HistoryRow(item) {
                        if (item.success && item.resultUrl.isNotBlank()) current = item
                        else if (!item.done) {
                            pendingId = item.id
                            pendingAccountId = item.accountId.takeIf { it > 0 }
                            current = item
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                } // else (tab Video/Gambar)
            }
        }
    }
}

@Composable
private fun OptionLabel(text: String) {
    Text(text, color = MzMuted, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) MzAccent else MzField)
            .border(1.dp, if (selected) MzAccent else MzLine, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 5.dp)
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF1A1206) else Color.White,
            fontSize = 10.sp, fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun MzVideoPlayer(url: String) {
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                tag = url
                val controller = MediaController(ctx)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { player -> player.isLooping = true }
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
            .clip(RoundedCornerShape(10.dp)).background(Color.Black)
    )
}

/** Kartu template di tab Template (cover + nama + tipe + likes). */
@Composable
private fun TemplateCard(t: MaxAdzTemplate, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MzPanel)
            .border(1.dp, MzLine, RoundedCornerShape(10.dp))
            .clickable { onClick() }
    ) {
        if (t.coverUrl.isNotBlank()) {
            CoverImage(t.coverUrl, Modifier.fillMaxWidth().aspectRatio(1f))
        } else {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).background(MzField),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Image, null, tint = MzMuted, modifier = Modifier.size(22.dp)) }
        }
        Column(Modifier.padding(8.dp)) {
            Text(
                t.name.ifBlank { "Template" },
                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (t.type == 1) MzAccent.copy(alpha = 0.2f) else Color(0xFF3D6BFF).copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        if (t.type == 1) "GAMBAR" else "VIDEO",
                        color = if (t.type == 1) MzAccent else Color(0xFF7EA2FF),
                        fontSize = 8.sp, fontWeight = FontWeight.Black
                    )
                }
                Spacer(Modifier.weight(1f))
                Text("♥ ${t.likes}", color = MzMuted, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun HistoryRow(item: MaxAdzRecord, onClick: () -> Unit) {
    val (statusColor, statusLabel) = when {
        item.status == 1 -> MzOk to "SELESAI"
        item.status == 2 -> MzRed to "GAGAL"
        else -> MzAccent to "PROSES"
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MzPanel)
            .border(1.dp, MzLine, RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (item.coverUrl.isNotBlank()) {
            CoverImage(item.coverUrl, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
        } else {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(MzField),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (item.isImage) Icons.Default.Image else Icons.Default.Movie,
                    null, tint = MzMuted, modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.prompt.ifBlank { "(tanpa deskripsi)" },
                color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    (if (item.isImage) listOf(item.modelName, item.ratio, item.quality)
                    else listOf(item.modelName, item.ratio, item.resolution))
                        .filter { it.isNotBlank() }
                        .joinToString(" · ").ifBlank { if (item.isImage) "gambar" else "video" },
                    color = MzMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(prettyDate(item.createdAt), color = MzMuted, fontSize = 9.sp)
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.clip(RoundedCornerShape(999.dp)).background(statusColor.copy(alpha = 0.15f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(statusLabel, color = statusColor, fontSize = 8.sp, fontWeight = FontWeight.Black)
        }
    }
}

/** Toast kecil tanpa import Context tambahan berulang. */
private fun Toast(context: Context, message: String) {
    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
}

/** Kartu "MAXADZ VIDEO" di halaman Generate (di bawah FREEBEAT MUSIC). */
@Composable
fun MaxAdzEntryCard(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF241608), Color(0xFF2A1509), Color(0xFF14100B))))
            .border(1.dp, Brush.linearGradient(listOf(MzAccent, Color(0xFFFF5E2B), Color(0xFFFFB454))), RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                .background(Brush.linearGradient(listOf(MzAccent, Color(0xFFFF5E2B)))),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.Movie, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MAXADZ VIDEO", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(
                    "BETA", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(MzAccent)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Text("Video iklan AI dari prompt & foto produk", color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp)
        }
        Text("BUKA  ›", color = MzAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}
