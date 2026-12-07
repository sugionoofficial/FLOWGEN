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

/** Gambar dari URL (cover hasil generate). */
@Composable
private fun CoverImage(url: String, modifier: Modifier = Modifier) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, url) {
        value = runCatching {
            val conn = URL(url).openConnection().apply {
                connectTimeout = 15_000
                readTimeout = 20_000
            }
            conn.getInputStream().use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
        }.getOrNull()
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
    var modelId by remember { mutableStateOf("") }
    var ratio by remember { mutableStateOf("9:16") }
    var resolution by remember { mutableStateOf("720p") }
    var duration by remember { mutableStateOf<Int?>(null) }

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
                    if (o.ratios.none { it == ratio }) ratio = o.ratios.firstOrNull() ?: "9:16"
                    if (o.resolutions.none { it == resolution }) resolution = o.resolutions.firstOrNull() ?: "720p"
                    if (duration != null && o.durations.none { it == duration }) duration = o.durations.firstOrNull()
                }
                .onFailure { optionsError = it.message ?: "Gagal memuat konfigurasi MaxAdz." }
            runCatching { MaxAdzRepository.points() }
                .onSuccess { balance = it }
                .onFailure { /* saldo menyusul */ }
            runCatching { MaxAdzRepository.list(1, 15) }
                .onSuccess { history = it }
                .onFailure { if (optionsError.isBlank()) optionsError = it.message ?: "" }
            loading = false
        }
    }
    LaunchedEffect(Unit) { loadBootstrap() }

    fun refreshHistory() {
        scope.launch {
            historyLoading = true
            runCatching { MaxAdzRepository.list(1, 15) }.onSuccess { history = it }
            runCatching { MaxAdzRepository.points() }.onSuccess { balance = it }
            historyLoading = false
        }
    }

    // Estimasi poin otomatis saat parameter berubah (debounce).
    val refCount = if (refBytes != null) 1 else 0
    LaunchedEffect(options, modelId, ratio, resolution, duration, refCount) {
        if (options == null) return@LaunchedEffect
        delay(700)
        runCatching {
            MaxAdzRepository.estimate(
                modelId = modelId.ifBlank { null },
                ratio = ratio,
                resolution = resolution,
                duration = duration,
                refImageCount = refCount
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
                        info = "Video selesai dibuat 🎬"
                        Toast(context, "Video MaxAdz selesai dibuat.")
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
        when {
            p.isEmpty() -> { error = "Tulis deskripsi video iklan dulu."; return }
            p.length > 4000 -> { error = "Prompt maksimal 4000 karakter."; return }
            generating -> { error = "Masih ada video yang diproses. Tunggu selesai dulu."; return }
        }
        scope.launch {
            submitting = true; error = ""; info = ""
            runCatching {
                // 1) Upload foto referensi bila ada → URL permanen MaxAdz.
                val refs = mutableListOf<String>()
                refBytes?.let { b ->
                    refs.add(MaxAdzRepository.upload(b))
                }
                // 2) Submit generate → record_id.
                MaxAdzRepository.submit(
                    prompt = p,
                    modelId = modelId.ifBlank { null },
                    ratio = ratio,
                    resolution = resolution,
                    duration = duration,
                    refImages = refs
                )
            }.onSuccess { submitted ->
                pendingId = submitted.recordId
                pendingAccountId = submitted.accountId
                current = null
                info = "Generate dikirim — poin dibekukan selama proses."
            }.onFailure { error = it.message ?: "Generate video gagal." }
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
                "Video iklan AI dari prompt & foto produk — dikerjakan di balik layar oleh MaxAdz.",
                color = MzMuted, fontSize = 10.sp
            )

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

                // ---- Model ----
                OptionLabel("MODEL")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    opts.models.forEach { m ->
                        Chip(m.name.ifBlank { "Default" }, m.id == modelId) { modelId = m.id }
                    }
                }

                // ---- Rasio / Resolusi / Durasi ----
                OptionLabel("RASIO")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    opts.ratios.forEach { r -> Chip(r, r == ratio) { ratio = r } }
                }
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
                            Text("GENERATE VIDEO", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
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
                                Text("Video sedang dibuat di MaxAdz…", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                                MzVideoPlayer(rec.resultUrl)
                                Text(
                                    rec.prompt.ifBlank { prompt }.take(220),
                                    color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        listOf(rec.modelName, rec.ratio, rec.resolution,
                                            rec.duration.takeIf { it > 0 }?.let { "$it dtk" } ?: "")
                                            .filter { it.isNotBlank() }.joinToString(" · "),
                                        color = MzMuted, fontSize = 9.sp
                                    )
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
                    Text("RIWAYAT VIDEO", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black)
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
                    Text("Belum ada video. Hasil generate akan muncul di sini.", color = MzMuted, fontSize = 10.sp)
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
            ) { Icon(Icons.Default.Movie, null, tint = MzMuted, modifier = Modifier.size(16.dp)) }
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
                    listOf(item.modelName, item.ratio, item.resolution).filter { it.isNotBlank() }
                        .joinToString(" · ").ifBlank { "video" },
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
