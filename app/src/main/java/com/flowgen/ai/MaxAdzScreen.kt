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
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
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
import com.flowgen.ai.account.MaxAdzRef
import com.flowgen.ai.account.MaxAdzRepository
import com.flowgen.ai.account.MaxAdzTemplate
import com.flowgen.ai.account.MaxAdzTemplateCategory
import com.flowgen.ai.account.MaxAdzTemplateDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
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

/**
 * Audio referensi (URL unduhan MaxAdz) per record generate. Dipakai menemukan
 * audio acuan saat pengguna meminta hasil video memakai audio referensi.
 */
internal object MaxAdzRefAudioStore {
    private val map = java.util.Collections.synchronizedMap(LinkedHashMap<String, String>())

    fun remember(recordId: String, url: String) {
        if (recordId.isNotBlank() && url.isNotBlank()) map[recordId] = url
    }

    fun get(recordId: String): String? = map[recordId]
}

/** Batas referensi (server MaxAdz: maks 10 gambar; video referensi 1 berkas). */
private const val REF_IMAGE_MAX = 10
private const val REF_VIDEO_MAX_BYTES = 60 * 1024 * 1024

/** Decode foto referensi, diperkecil ke maks 1024 px sisi terpanjang. */
private fun decodeRefBitmap(context: Context, uri: Uri): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
}.getOrNull()

/** Foto referensi: bitmap diperkecil (maks 1024 px) → JPEG untuk diunggah ke MaxAdz. */
private fun readRefImage(context: Context, uri: Uri): MaxAdzRef? {
    val bmp = decodeRefBitmap(context, uri) ?: return null
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
    val bytes = out.toByteArray()
    // Thumbnail kecil untuk UI (10 foto × 1024 px = puluhan MB kalau disimpan utuh).
    val scale = 240f / maxOf(bmp.width, bmp.height).coerceAtLeast(1)
    val thumb = if (scale < 1f) {
        Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
    } else {
        bmp.copy(Bitmap.Config.ARGB_8888, false) ?: bmp
    }
    if (thumb !== bmp) bmp.recycle()
    return MaxAdzRef(
        bytes = bytes,
        mime = "image/jpeg",
        name = "ref-${System.currentTimeMillis()}.jpg",
        isVideo = false,
        preview = thumb,
        label = context.displayName(uri)
    )
}

private fun Context.displayName(uri: Uri): String = runCatching {
    contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "berkas"

/** Video referensi: dibaca apa adanya (tanpa transcode) → diunggah ke MaxAdz. */
private fun readRefVideo(context: Context, uri: Uri): Result<MaxAdzRef> = runCatching {
    val name = context.displayName(uri)
    val mime = (context.contentResolver.getType(uri) ?: "video/mp4").lowercase().let {
        if (it.startsWith("video/")) it else "video/mp4"
    }
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: error("Video referensi tidak bisa dibaca.")
    require(bytes.size <= REF_VIDEO_MAX_BYTES) {
        "Video referensi terlalu besar (${bytes.size / 1048576} MB). Maks 60 MB — potong dulu videonya."
    }
    val ext = when {
        mime.contains("quicktime") -> "mov"
        mime.contains("webm") -> "webm"
        mime.contains("3gpp") -> "3gp"
        else -> "mp4"
    }
    MaxAdzRef(
        bytes = bytes,
        mime = mime,
        name = "ref-${System.currentTimeMillis()}.$ext",
        isVideo = true,
        preview = null,
        label = name
    )
}

/**
 * Video referensi → 2 URL gambar: frame diambil lewat FFmpeg MaxAdz
 * (`/ffmpeg/frames/extract`, dijalankan edge function). MaxAdz belum menerima
 * berkas video mentah di /creation/submit, jadi adegan/gerakan video diwakili
 * oleh frame acuannya. Durasi diambil dari `/ffmpeg/videos/info`.
 */
private suspend fun videoRefFrameUrls(video: MaxAdzRef): List<String> {
    val info = MaxAdzRepository.videoInfo(video.bytes, video.name, video.mime)
    val durationMs = (info["durationMillis"] as? Number)?.toDouble()
        ?: ((info["videoDurationSec"] as? Number)?.toDouble() ?: 0.0) * 1000
    val timestamps = MaxAdzMediaPrep.closestFrameSec(durationMs)
    val frames = MaxAdzRepository.extractFrames(video.bytes, video.name, video.mime, timestamps)
    require(frames.isNotEmpty()) {
        "Tidak ada frame yang bisa diambil dari video referensi. Coba video lain (MP4, < 60 MB)."
    }
    return frames.take(2)
}

/**
 * Video referensi diberi trek audio:
 *  1. [audio] dari pengguna (rekaman/berkas audio) → ditempelkan.
 *  2. bila tidak ada: audio video itu sendiri disalin sebagai acuan terpisah
 *     (untuk dikirim ke MaxAdz bersama frame acuan).
 * Kembalikan berkas video (MP4 dengan audio) atau null bila tidak ada audio.
 */
private suspend fun prepareRefAudio(
    context: Context,
    video: MaxAdzRef,
    audio: MaxAdzRef?,
    tag: Long
): Pair<MaxAdzRef, File?>? = withContext(Dispatchers.IO) {
        runCatching {
            val work = File(context.cacheDir, "maxadz-ref-${tag % 100}").apply { mkdirs() }
            work.listFiles()?.forEach { runCatching { it.delete() } }
            val videoFile = File(work, "ref-video.mp4").apply { writeBytes(video.bytes) }
            val audioOut = File(work, "ref-audio.m4a")

            // 1) Audio pilihan pengguna.
            if (audio != null) {
                val audioSrc = File(work, "user-audio" + audio.name.substringAfterLast('.', "").let { if (it.isBlank()) ".m4a" else ".$it" })
                audioSrc.writeBytes(audio.bytes)
                val audioOnly = when {
                    MaxAdzMediaPrep.audioTrackFile(audioSrc, audioOut) -> audioOut
                    else -> audioSrc.takeIf { it.extension.lowercase() in setOf("m4a", "mp4", "aac") }
                }
                val merged = File(work, "ref-video-audio.mp4")
                if (audioOnly != null && MaxAdzMediaPrep.withAudio(videoFile, audioOnly, merged)) {
                    return@runCatching video.copy(
                        bytes = merged.readBytes(),
                        mime = "video/mp4",
                        name = "ref-${tag}.mp4",
                        label = video.label + " · +audio"
                    ) to audioOnly
                }
            }

            // 2) Audio bawaan video referensi.
            if (MaxAdzMediaPrep.audioTrackFile(videoFile, audioOut)) video to audioOut else null
        }.getOrNull()
    }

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
    /** Foto referensi yang ditambahkan pengguna — bisa lebih dari satu (maks [REF_IMAGE_MAX]). */
    var refImages by remember { mutableStateOf<List<MaxAdzRef>>(emptyList()) }
    /** Video referensi (hanya tab Video) — dipakai sebagai acuan gerakan/adegan via frame. */
    var refVideo by remember { mutableStateOf<MaxAdzRef?>(null) }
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
    /** Teks tahap di overlay loading premium (upload/frame/submit). */
    var playingLabel by remember { mutableStateOf("") }
    /** Dropdown pemilihan model (premium). */
    var modelMenuOpen by remember { mutableStateOf(false) }
    /** Template yang diketuk → kartu mengambang pratinjau (video autoplay). */
    var tplPreview by remember { mutableStateOf<MaxAdzTemplate?>(null) }
    /** Detail template di dalam kartu mengambang (null = masih memuat). */
    var tplDetail by remember { mutableStateOf<MaxAdzTemplateDetail?>(null) }
    var tplDetailLoading by remember { mutableStateOf(false) }
    var tplDetailError by remember { mutableStateOf("") }
    /** Penanda referensi yang ditambahkan otomatis, supaya bisa dilepas lagi. */
    var autoTags by remember { mutableStateOf<List<String>>(emptyList()) }
    /** Link TikTok/Facebook untuk video referensi + status unduhannya. */
    var refVideoUrl by remember { mutableStateOf("") }
    var refVideoUrlFor by remember { mutableStateOf<String?>(null) }
    var refVideoUrlBusy by remember { mutableStateOf(false) }
    /** Overlay loading disembunyikan pengguna (polling tetap jalan). */
    var overlayDismissed by remember { mutableStateOf(false) }
    /**
     * Audio referensi untuk @video1. Video FB/TikTok kerap tanpa trek suara —
     * tanpa audio acuan, hasil generate selalu memakai musik bawaan model.
     */
    var refAudio by remember { mutableStateOf<MaxAdzRef?>(null) }
    var refAudioBusy by remember { mutableStateOf(false) }
    /** Record yang sedang diproses "pakai audio referensi" (+ label tahapnya). */
    var audioFixBusy by remember { mutableStateOf("") }
    var audioFixLabel by remember { mutableStateOf("") }

    // Tombol kembali: tutup kartu mengambang dulu, baru keluar halaman.
    BackHandler {
        if (tplPreview != null) { tplPreview = null; tplDetail = null } else onBack()
    }

    fun loadBootstrap() {
        scope.launch {
            loading = true; optionsError = ""
            runCatching { MaxAdzRepository.options() }
                .onSuccess { o ->
                    options = o
                    if (o.models.none { it.id == modelId }) modelId = o.models.firstOrNull()?.id ?: ""
                    if (o.imageModels.none { it.id == imageModelId }) imageModelId = o.imageModels.firstOrNull()?.id ?: ""
                    // Nilai awal mengikuti batasan model default (bukan gabungan semua model).
                    val vSpec = o.specOf(modelId, video = true)
                    val iSpec = o.specOf(imageModelId, video = false)
                    ratio = (iSpec ?: vSpec)?.clampRatio(ratio)
                        ?: o.ratios.firstOrNull() ?: "9:16"
                    resolution = vSpec?.clampResolution(resolution)
                        ?: o.resolutions.firstOrNull() ?: "720p"
                    quality = iSpec?.clampQuality(quality) ?: o.qualities.firstOrNull() ?: "1K"
                    if (duration != null) {
                        duration = vSpec?.clampDuration(duration)
                            ?: o.durations.firstOrNull()
                    }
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

    // ---- Penanda referensi otomatis: @gambar1… / @video1 ----------------------
    /** Singkronkan penanda di prompt dengan referensi yang benar-benar terpasang. */
    fun syncTags() {
        val imgs = (templateRefs.size + refImages.size).coerceAtMost(REF_IMAGE_MAX)
        // Video referensi hanya berlaku di tab Video — tab Gambar memakai fotonya saja.
        val vids = if (genTab == "video" && refVideo != null) 1 else 0
        if (prompt.isNotBlank()) prompt = MaxAdzRefTags.normalize(prompt, imgs, vids)
        autoTags = MaxAdzRefTags.tags(imgs, vids)
    }

    /** Tambahkan penanda [tag] di kursor/akhir prompt (dipakai tombol penanda). */
    fun insertTag(tag: String) {
        val p = prompt.trimEnd()
        prompt = when {
            p.isEmpty() -> tag
            MaxAdzRefTags.present(p).contains(tag) -> p
            else -> "$p $tag "
        }
    }

    /**
     * Terapkan preset template ke form. [templateImages] = foto referensi dari
     * template (menggantikan foto template sebelumnya, foto milik pengguna tetap).
     */
    fun applyTemplate(
        type: Int,
        id: String,
        name: String,
        templatePrompt: String,
        model: String,
        tRatio: String,
        tQuality: String,
        tResolution: String,
        tDuration: Int,
        templateImages: List<String>
    ) {
        val isImage = type == 1
        val shownName = name.ifBlank { "Template" }
        templateId = id
        templateName = shownName
        if (templatePrompt.isNotBlank()) prompt = templatePrompt
        if (model.isNotBlank()) {
            if (isImage) imageModelId = model else modelId = model
        }
        // Preset template ditapis dengan batasan model template itu: template lama
        // bisa membawa rasio/resolusi/durasi yang tidak ada lagi di SKU model.
        val spec = options?.specOf(if (isImage) imageModelId else modelId, !isImage)
        if (tRatio.isNotBlank()) ratio = spec?.clampRatio(tRatio) ?: tRatio
        if (isImage) {
            if (tQuality.isNotBlank()) quality = spec?.clampQuality(tQuality) ?: tQuality
        } else {
            if (tResolution.isNotBlank()) resolution = spec?.clampResolution(tResolution) ?: tResolution
            if (tDuration > 0) duration = spec?.clampDuration(tDuration) ?: tDuration
        }
        // Foto acuan milik pengguna tetap; foto dari template diganti yang baru.
        // Referensi template ditaruh paling depan, jadi penandanya @gambar1… dst.
        val refCap = options?.maxRefImagesFor(if (isImage) imageModelId else modelId, !isImage) ?: REF_IMAGE_MAX
        templateRefs = templateImages.filter { it.startsWith("http") }
            .take((refCap - refImages.size).coerceAtLeast(0))
        error = ""; estimate = null
        genTab = if (isImage) "gambar" else "video"
        syncTags()
        refreshHistory()
        info = "Template \"$shownName\" terpasang — cek form lalu tekan Generate."
        Toast(context, "Template siap dipakai ✓")
    }

    fun openTemplatePreview(t: MaxAdzTemplate) {
        tplPreview = t
        tplDetail = null
        tplDetailError = ""
        tplDetailLoading = true
        scope.launch {
            runCatching { MaxAdzRepository.templateDetail(t.id) }
                .onSuccess { tplDetail = it }
                .onFailure { tplDetailError = it.message ?: "Gagal memuat detail template." }
            tplDetailLoading = false
        }
    }

    /** "Gunakan" di kartu mengambang → langsung ke halaman generate yang sesuai. */
    fun useTemplatePreview() {
        val t = tplPreview ?: return
        val d = tplDetail
        applyTemplate(
            type = d?.type?.takeIf { it == 1 || it == 2 } ?: t.type,
            id = d?.id?.ifBlank { t.id } ?: t.id,
            name = d?.name?.ifBlank { t.name } ?: t.name,
            templatePrompt = d?.prompt.orEmpty(),
            model = d?.modelId.orEmpty(),
            tRatio = d?.ratio.orEmpty(),
            tQuality = d?.quality.orEmpty(),
            tResolution = d?.resolution.orEmpty(),
            tDuration = d?.duration ?: 0,
            templateImages = d?.refImages.orEmpty()
        )
        tplPreview = null
        tplDetail = null
    }

    // Ganti tab → rapikan pilihan rasio agar tetap valid untuk jenis generate itu.
    fun switchTab(tab: String) {
        genTab = tab
        error = ""; info = ""; estimate = null
        val o = options ?: return
        val video = tab != "gambar"
        val list = o.ratiosFor(if (video) modelId else imageModelId, video)
        if (list.isNotEmpty() && list.none { it == ratio }) ratio = list.first()
        if (tab != "template") refreshHistory()
    }



    // ---- Parameter EFEKTIF mengikuti batasan model terpilih ------------------
    // MaxAdz memvalidasi kiriman terhadap model yang dipilih (ratio, resolution,
    // quality, rentang durasi). Chip di UI dan nilai yang dikirim harus memakai
    // daftar per model ini, bukan gabungan semua model.
    val isImageTab = genTab == "gambar"
    val activeModelId = if (isImageTab) imageModelId else modelId
    val ratioOptions = options?.ratiosFor(activeModelId, !isImageTab) ?: emptyList()
    val resolutionOptions = if (isImageTab) emptyList() else (options?.resolutionsFor(activeModelId) ?: emptyList())
    val qualityOptions = if (isImageTab) (options?.qualitiesFor(activeModelId) ?: emptyList()) else emptyList()
    // Model yang hanya mendukung SATU durasi tetap (mis. 8 dtk) tetap perlu
    // ditampilkan, jadi chip muncul bila ada info durasi (walau cuma satu nilai).
    val durationOptions = if (isImageTab) emptyList() else (options?.durationsFor(activeModelId) ?: emptyList())
    val modelSpec = options?.specOf(activeModelId, !isImageTab)
    val effRatio = modelSpec?.clampRatio(ratio) ?: ratio
    val effResolution = if (isImageTab) null else (modelSpec?.clampResolution(resolution) ?: resolution)
    val effQuality = if (isImageTab) (modelSpec?.clampQuality(quality) ?: quality) else null
    val effDuration = if (isImageTab) null else (modelSpec?.clampDuration(duration) ?: duration)

    // Estimasi poin otomatis saat parameter berubah (debounce).
    // refImageCount: ≥1 = image-to-image (harga berbeda dari text-to-image) — jumlah foto ikut dihitung.
    val refCount = (templateRefs.size + refImages.size).coerceAtMost(REF_IMAGE_MAX).coerceAtMost(modelSpec?.maxRefImages?.takeIf { it > 0 } ?: REF_IMAGE_MAX)
    LaunchedEffect(options, genTab, modelId, imageModelId, ratio, quality, resolution, duration, refCount) {
        if (options == null || genTab == "template") return@LaunchedEffect
        delay(700)
        val img = genTab == "gambar"
        runCatching {
            MaxAdzRepository.estimate(
                modelId = (if (img) imageModelId else modelId).ifBlank { null },
                ratio = effRatio,
                resolution = if (img) null else effResolution,
                duration = if (img) null else effDuration,
                refImageCount = refCount,
                mode = if (img) 1 else 2,
                quality = if (img) effQuality else null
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
                    overlayDismissed = false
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
    /** Video referensi hanya berlaku di tab Video — tab Gambar memakai fotonya saja. */
    val hasVideoRef = genTab == "video" && refVideo != null

    /** Audio acuan (@video1) — rekaman/berkas audio agar hasil ikut nada referensi. */
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                refAudioBusy = true
                val picked = withContext(Dispatchers.IO) {
                    runCatching {
                        val name = context.displayName(uri)
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("Audio tidak bisa dibaca.")
                        require(bytes.size <= 30 * 1024 * 1024) { "Audio terlalu besar (maks 30 MB)." }
                        MaxAdzRef(
                            bytes = bytes,
                            mime = "audio/m4a",
                            name = if (name.contains('.')) name else "audio.m4a",
                            isVideo = false,
                            preview = null,
                            label = name
                        )
                    }
                }
                picked.onSuccess {
                    refAudio = it
                    error = ""
                    info = "Audio acuan siap — ikut terkirim bersama @video1."
                }.onFailure { error = it.message ?: "Audio tidak bisa dipakai." }
                refAudioBusy = false
            }
        }
    }

    /** Tambah 1..n foto referensi (multi-pilih dari galeri/dokumen). */
    fun addRefImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val room = REF_IMAGE_MAX - templateRefs.size - refImages.size
            if (room <= 0) {
                error = "Maksimal $REF_IMAGE_MAX foto referensi (termasuk dari template)."
                return@launch
            }
            val picked = withContext(Dispatchers.IO) { uris.take(room).mapNotNull { readRefImage(context, it) } }
            if (picked.isEmpty()) {
                error = "Gambar referensi tidak bisa dibaca."
            } else {
                refImages = refImages + picked
                error = ""
                syncTags()
                info = if (uris.size > room) "Hanya $room foto pertama yang dipakai (maks $REF_IMAGE_MAX)."
                else "Foto referensi ditambahkan — penanda ${MaxAdzRefTags.imageTag(templateRefs.size + refImages.size - 1)} siap dipakai di prompt."
            }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        addRefImages(uris)
    }

    fun pickRefVideo(uri: Uri) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { readRefVideo(context, uri) }
            r.onSuccess {
                refVideo = it; refAudio = null; error = ""
                syncTags()
                info = "Video referensi siap — dirujuk sebagai @video1, frame acuannya diambil saat Generate."
            }
                .onFailure { error = it.message ?: "Video referensi tidak bisa dibaca." }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pickRefVideo(uri)
    }

    /**
     * Video hasil unduhan link TikTok/Facebook (WebView layanan) → video referensi.
     * Format AV1/VP9 dikonversi ke H.264 agar bisa diputar & diterima MaxAdz.
     */
    fun importRefVideo(uri: Uri, url: String) {
        scope.launch {
            refVideoUrlBusy = true
            info = "Menyiapkan video referensi dari link…"
            // Video panjang (TikTok/FB sering > 60 MB) dipendekkan dulu di HP.
            playingLabel = "Menyiapkan video referensi…"
            overlayDismissed = false
            val r = runCatching {
                val raw = withContext(Dispatchers.IO) {
                    buildList {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.File(context.cacheDir, "maxadz-import-src-${System.currentTimeMillis()}.mp4")
                            out.outputStream().use { o -> input.copyTo(o, 256 * 1024) }
                            add(out)
                        }
                    }
                }.firstOrNull() ?: error("Video hasil unduhan tidak bisa dibaca.")
                try {
                    val mime = MotionUrlSource.videoMime(raw)
                    val mp4 = if (mime.isNotBlank() && !MotionUrlSource.isCompatibleMime(mime)) {
                        playingLabel = "Mengubah ${MotionUrlSource.codecLabel(mime)} → MP4 H.264…"
                        require(MotionTranscoder.canDecode(mime)) {
                            "Video berformat ${MotionUrlSource.codecLabel(mime)} dan HP ini tidak bisa mengonversinya. Pilih video lain."
                        }
                        val converted = java.io.File(context.cacheDir, "maxadz-import-h264-${System.currentTimeMillis()}.mp4")
                        withContext(Dispatchers.IO) { MotionTranscoder.toH264(raw, converted, { }) }
                        raw.delete()
                        converted
                    } else raw
                    if (mp4.length() > REF_VIDEO_MAX_BYTES) {
                        error(
                            "Video ${mp4.length() / 1048576} MB, melebihi batas 60 MB. " +
                                "Pakai video yang lebih pendek (≤ 30 detik) lalu coba lagi."
                        )
                    }
                    MaxAdzRef(
                        bytes = withContext(Dispatchers.IO) { mp4.readBytes() },
                        mime = "video/mp4",
                        name = "ref-${System.currentTimeMillis()}.mp4",
                        isVideo = true,
                        preview = withContext(Dispatchers.IO) {
                            runCatching {
                                val mmr = android.media.MediaMetadataRetriever()
                                try {
                                    mmr.setDataSource(mp4.absolutePath)
                                    mmr.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                } finally { mmr.release() }
                            }.getOrNull()
                        },
                        label = context.displayName(uri).let { if (it == "berkas") "video dari link" else it },
                        fromUrl = url
                    )
                } finally {
                    runCatching { if (raw.exists()) raw.delete() }
                }
            }
            playingLabel = ""
            refVideoUrlBusy = false
            r.onSuccess {
                refVideo = it
                refVideoUrl = ""
                error = ""
                syncTags()
                info = "Video referensi dari link siap — dirujuk @video1, frame acuannya diambil saat generate."
            }.onFailure {
                error = it.message ?: "Video dari link tidak bisa dipakai."
                info = ""
            }
        }
    }

    fun generate() {
        if (!hasActiveSubscription) { onRequireSubscription(); return }
        val img = genTab == "gambar"
        // Batas referensi model terpilih (model tertentu lebih ketat dari 10).
        val refCap = opts?.maxRefImagesFor(if (img) imageModelId else modelId, !img) ?: REF_IMAGE_MAX
        val videoRef = if (img) null else refVideo
        // Penanda @gambarN / @video1 dirapikan lebih dulu: yang terkirim harus
        // selalu cocok dengan referensi yang ikut di-submit (tidak ada nomor yatim).
        if (prompt.isNotBlank()) prompt = MaxAdzRefTags.normalize(
            prompt,
            (templateRefs.size + refImages.size).coerceAtMost(REF_IMAGE_MAX),
            if (videoRef != null) 1 else 0
        )
        val p = prompt.trim()
        when {
            p.isEmpty() -> { error = if (img) "Tulis deskripsi gambar dulu." else "Tulis deskripsi video iklan dulu."; return }
            p.length > 4000 -> { error = "Prompt maksimal 4000 karakter."; return }
            (templateRefs.size + refImages.size) > refCap ->
                { error = "Model ini menerima maksimal $refCap foto referensi — lepas ${templateRefs.size + refImages.size - refCap} foto dulu."; return }
            generating -> { error = "Masih ada generate yang diproses. Tunggu selesai dulu."; return }
        }
        overlayDismissed = false
        scope.launch {
            submitting = true; error = ""; info = ""
            // Audio referensi yang terkirim (URL MaxAdz) — diingat per record.
            var audioRefUrl: String? = null
            runCatching {
                // 1) Susun referensi: preset template + foto pengguna + frame video referensi.
                val refs = mutableListOf<String>()
                templateRefs.filter { it.startsWith("http") }.forEach { refs.add(it) }
                for (ref in refImages) {
                    refs.add(MaxAdzRepository.upload(ref.bytes, ref.mime, ref.name))
                }
                var video = videoRef
                if (video != null && refs.size < refCap) {
                    // Audio referensi: tempel audio pilihan pengguna ke video, atau
                    // pakai audio bawaan video supaya acuan suara ikut terkirim.
                    playingLabel = "Menyiapkan audio referensi…"
                    val prepared = prepareRefAudio(context, video, refAudio, System.currentTimeMillis())
                    if (prepared != null) {
                        video = prepared.first
                        val audioFile = prepared.second
                        if (audioFile != null && audioFile.length() > 0) {
                            audioRefUrl = runCatching {
                                MaxAdzRepository.upload(audioFile.readBytes(), "audio/mp4", "ref-audio.m4a")
                            }.getOrNull()
                        }
                    }
                    playingLabel = "Mengambil frame dari video referensi…"
                    videoRefFrameUrls(video).forEach { u -> if (refs.size < refCap) refs.add(u) }
                }
                playingLabel = "Mengirim ke MaxAdz…"
                // 2) Submit generate (1=gambar, 2=video) → record_id.
                MaxAdzRepository.submit(
                    prompt = p,
                    modelId = (if (img) imageModelId else modelId).ifBlank { null },
                    ratio = effRatio,
                    resolution = if (img) null else effResolution,
                    duration = if (img) null else effDuration,
                    refImages = refs,
                    mode = if (img) 1 else 2,
                    quality = if (img) effQuality else null,
                    templateId = templateId.ifBlank { null }
                )
            }.onSuccess { submitted ->
                pendingId = submitted.recordId
                pendingAccountId = submitted.accountId
                // Ingat audio referensi record ini (dipakai saat merapikan hasil).
                if (audioRefUrl != null) MaxAdzRefAudioStore.remember(submitted.recordId, audioRefUrl)
                current = null
                info = if (img) "Generate gambar dikirim — poin dibekukan selama proses."
 else "Generate video dikirim — poin dibekukan selama proses."
            }.onFailure { error = it.message ?: if (img) "Generate gambar gagal." else "Generate video gagal." }
            submitting = false
            playingLabel = ""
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
                Text("MAXADZ", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black)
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
                                    "Preset terisi di form — ketuk tab Video/Gambar untuk generate.",
                                    color = MzMuted, fontSize = 9.sp
                                )
                            }
                            Icon(
                                Icons.Default.Close, "Lepas template",
                                tint = MzMuted,
                                modifier = Modifier.size(15.dp).clickable {
                                    templateId = ""; templateName = ""; templateRefs = emptyList()
                                    syncTags()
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
                                // Ketuk kartu → kartu mengambang: video autoplay + tombol Gunakan.
                                TemplateCard(t, Modifier.weight(1f)) { openTemplatePreview(t) }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                } else {
                // ---- Prompt ----
                if (autoTags.isNotEmpty()) ReferenceTagStrip(
                    tags = autoTags,
                    prompt = prompt,
                    onInsert = { tag -> insertTag(tag) }
                )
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
                if (autoTags.isNotEmpty()) Text(
                    "Penanda " + autoTags.joinToString(" ") +
                        " mengikuti urutan referensi terpasang — sisipkan ke prompt dengan mengetuk chip di atas.",
                    color = MzMuted, fontSize = 9.sp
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
                                syncTags()
                            }
                        )
                    }
                }

                // ---- Referensi gambar (multi, maks 10) ----
                OptionLabel("FOTO REFERENSI")
                val totalRefs = templateRefs.size + refImages.size
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (totalRefs == 0) {
                        Text(
                            "Belum ada foto. Tambah 1–$REF_IMAGE_MAX foto acuan (produk, model, gaya).",
                            color = MzMuted, fontSize = 9.sp
                        )
                    } else {
                        Text(
                            "$totalRefs foto terpasang" +
                                (if (templateRefs.isNotEmpty()) " · ${templateRefs.size} dari template" else ""),
                            color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    if (templateRefs.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Foto dari template — bisa dilepas bila tidak ingin hasil meniru template.",
                                color = MzMuted, fontSize = 9.sp, modifier = Modifier.weight(1f)
                            )
                            Text(
                                "HAPUS SEMUA", color = MzRed, fontSize = 9.sp, fontWeight = FontWeight.Black,
                                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                    .border(1.dp, MzRed.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                                    .clickable {
                                        // Foto template dilepas; preset prompt/model tetap ada.
                                        templateRefs = emptyList()
                                        syncTags()
                                        info = "Foto template dilepas — prompt & preset tetap terpasang."
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            templateRefs.forEachIndexed { tplIndex, url ->
                                Box(Modifier.size(56.dp)) {
                                    Box(
                                        Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                                            .border(1.dp, MzAccent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                    ) {
                                        CoverImage(url, Modifier.fillMaxSize())
                                        Box(
                                            Modifier.align(Alignment.BottomStart)
                                                .background(Color.Black.copy(alpha = 0.6f))
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                MaxAdzRefTags.imageTag(tplIndex),
                                                color = MzAccent, fontSize = 7.sp, fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                    // Hapus satu foto template — nomor penanda lain ikut bergeser.
                                    Box(
                                        Modifier.align(Alignment.TopEnd).size(18.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color.Black.copy(alpha = 0.72f))
                                            .border(1.dp, MzLine, RoundedCornerShape(999.dp))
                                            .clickable {
                                                templateRefs = templateRefs.filterIndexed { i, _ -> i != tplIndex }
                                                syncTags()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Close, "Hapus foto template ${tplIndex + 1}",
                                            tint = Color.White, modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (refImages.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            refImages.forEachIndexed { index, ref ->
                                Box(Modifier.size(56.dp)) {
                                    Box(
                                        Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                                            .border(1.dp, MzLine, RoundedCornerShape(8.dp))
                                    ) {
                                        val preview = ref.preview
                                        if (preview != null) {
                                            Image(
                                                preview.asImageBitmap(), contentDescription = null,
                                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Box(Modifier.fillMaxSize().background(MzField), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.Image, null, tint = MzMuted, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        Box(
                                            Modifier.align(Alignment.BottomStart)
                                                .clip(RoundedCornerShape(topEnd = 6.dp))
                                                .background(Color.Black.copy(alpha = 0.6f))
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                MaxAdzRefTags.imageTag(templateRefs.size + index),
                                                color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                    Box(
                                        Modifier.align(Alignment.TopEnd).size(18.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Color.Black.copy(alpha = 0.72f))
                                            .border(1.dp, MzLine, RoundedCornerShape(999.dp))
                                            .clickable {
                                                refImages = refImages.filterIndexed { i, _ -> i != index }
                                                syncTags()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Close, "Hapus foto ${index + 1}", tint = Color.White, modifier = Modifier.size(11.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (totalRefs < REF_IMAGE_MAX) {
                        Row(
                            Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, MzLine, RoundedCornerShape(8.dp))
                                .clickable { imagePicker.launch(arrayOf("image/*")) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.AddPhotoAlternate, null, tint = MzAccent, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (totalRefs == 0) "Tambah foto referensi" else "Tambah foto lagi",
                                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("$totalRefs/$REF_IMAGE_MAX", color = MzMuted, fontSize = 9.sp)
                        }
                    }
                }

                // ---- Video referensi (hanya tab Video) ----
                if (genTab == "video") {
                    OptionLabel("VIDEO REFERENSI")
                    val video = refVideo
                    if (video != null) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MzPanel)
                                .border(1.dp, Color(0xFF3D6BFF).copy(alpha = 0.6f), RoundedCornerShape(9.dp))
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                Modifier.size(34.dp).clip(RoundedCornerShape(7.dp))
                                    .background(Color(0xFF3D6BFF).copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) { Icon(Icons.Default.Movie, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(17.dp)) }
                            val thumb = video.preview
                            if (thumb != null) {
                                Image(
                                    thumb.asImageBitmap(), contentDescription = null,
                                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(7.dp)),
                                    contentScale = ContentScale.Crop
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    video.label.ifBlank { "Video referensi" }, color = Color.White,
                                    fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${video.sizeText}" + (if (video.fromUrl.isNotBlank()) " · dari link" else "") +
                                        " · dirujuk @video1 · 2 frame acuan diambil saat generate",
                                    color = MzMuted, fontSize = 9.sp
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (refAudio != null) "Audio acuan: ${refAudio!!.label.take(16)}"
                                        else "Audio: dari video (atau pilih audio acuan)",
                                        color = if (refAudio != null) MzAccent else MzMuted,
                                        fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (refAudio != null) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            "hapus", color = MzMuted, fontSize = 8.sp,
                                            modifier = Modifier.clickable { refAudio = null }
                                        )
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (refAudioBusy) "…" else "pilih audio",
                                        color = MzAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable(enabled = !refAudioBusy) {
                                            audioPicker.launch(arrayOf("audio/*", "video/*"))
                                        }
                                    )
                                }
                            }
                            Icon(
                                Icons.Default.Close, "Hapus video referensi",
                                tint = MzMuted,
                                modifier = Modifier.size(17.dp).clickable { refVideo = null; refAudio = null; syncTags() }
                            )
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, MzLine, RoundedCornerShape(8.dp))
                                    .clickable(enabled = !refVideoUrlBusy) { videoPicker.launch(arrayOf("video/*")) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Movie, null, tint = Color(0xFF7EA2FF), modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Unggah video referensi", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.weight(1f))
                            Text("MP4 · maks 60 MB", color = MzMuted, fontSize = 9.sp)
                        }
                        // ---- Dari link TikTok / Facebook ----
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = refVideoUrl,
                                onValueChange = { refVideoUrl = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                enabled = !refVideoUrlBusy,
                                leadingIcon = {
                                    Icon(Icons.Default.Link, null, tint = MzMuted, modifier = Modifier.size(15.dp))
                                },
                                placeholder = {
                                    Text("…atau tempel link TikTok / Facebook / .mp4", color = MzMuted.copy(alpha = 0.7f), fontSize = 10.sp)
                                },
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, color = Color.White),
                                shape = RoundedCornerShape(8.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF7EA2FF),
                                    unfocusedBorderColor = MzLine,
                                    focusedContainerColor = MzField,
                                    unfocusedContainerColor = MzField,
                                    cursorColor = Color(0xFF7EA2FF)
                                )
                            )
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (refVideoUrl.trim().startsWith("http") && !refVideoUrlBusy)
                                            Brush.linearGradient(listOf(Color(0xFF3D6BFF), Color(0xFF7EA2FF)))
                                        else Brush.linearGradient(listOf(MzField, MzField))
                                    )
                                    .clickable(enabled = refVideoUrl.trim().startsWith("http") && !refVideoUrlBusy) {
                                        refVideoUrlFor = MotionUrlSource.extractUrl(refVideoUrl)
                                    }
                                    .padding(horizontal = 11.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (refVideoUrlBusy) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                                } else {
                                    Text("AMBIL", color = if (refVideoUrl.trim().startsWith("http")) Color.White else MzMuted, fontSize = 10.sp, fontWeight = FontWeight.Black)
                                }
                            }
                        }
                        if (refVideoUrl.isNotBlank()) {
                            Text(
                                if (!refVideoUrl.trim().startsWith("http")) "Link tidak dikenali — tempel link TikTok/Facebook atau URL video yang diawali https://"
                                else "Terdeteksi: " + (MotionUrlSource.detect(MotionUrlSource.extractUrl(refVideoUrl))?.label ?: "link video langsung") + " · diunduh lalu diubah ke MP4 H.264",
                                color = if (!refVideoUrl.trim().startsWith("http")) MzRed else MzMuted,
                                fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                        // ---- Audio acuan (opsional) ----
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, MzLine, RoundedCornerShape(8.dp))
                                    .clickable(enabled = !refAudioBusy) { audioPicker.launch(arrayOf("audio/*", "video/*")) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (refAudioBusy) {
                                    CircularProgressIndicator(color = MzAccent, strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                                } else {
                                    Icon(Icons.Default.MusicNote, null, tint = MzAccent, modifier = Modifier.size(14.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (refAudio != null) "Ganti audio acuan" else "Audio acuan (opsional)",
                                    color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold
                                )
                            }
                            if (refAudio != null) {
                                Text(
                                    refAudio!!.label.take(18), color = MzMuted, fontSize = 9.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    Icons.Default.Close, "Hapus audio acuan", tint = MzMuted,
                                    modifier = Modifier.size(15.dp).clickable { refAudio = null }
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                        Text(
                            "Acuan gerakan: MaxAdz belum menerima video mentah — dikirim 2 frame kunci (30% & 75% durasi) " +
                                "plus prompt @video1. Karena itu gerakan yang dihasilkan mirip, bukan salinan persis. " +
                                "Audio acuan (opsional) ikut dikirim supaya hasil memakai nada/energi yang sama; " +
                                "tanpa itu model memakai musik bawaannya.",
                            color = MzMuted, fontSize = 9.sp, lineHeight = 12.sp
                        )
                    }
                }

                // ---- Model: dropdown premium (per jenis generate) ----
                val modelList = if (genTab == "gambar") opts.imageModels else opts.models
                val selectedModelId = if (genTab == "gambar") imageModelId else modelId
                val selectedModel = modelList.firstOrNull { it.id == selectedModelId } ?: modelList.firstOrNull()
                OptionLabel(if (genTab == "gambar") "MODEL GAMBAR" else "MODEL VIDEO")
                Box {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF231A10), MzField, Color(0xFF1A1409)))
                            )
                            .border(1.dp, MzAccent.copy(alpha = 0.55f), RoundedCornerShape(11.dp))
                            .clickable { modelMenuOpen = true }
                            .padding(horizontal = 11.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(24.dp).clip(RoundedCornerShape(7.dp))
                                .background(Brush.linearGradient(listOf(MzAccent, Color(0xFFFF5E2B)))),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(13.dp)) }
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                selectedModel?.name?.ifBlank { "Model default" } ?: "Model default",
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (modelList.size > 1) "Ketuk untuk ganti model · ${modelList.size} tersedia"
                                else "Model aktif",
                                color = MzMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Default.ExpandMore, null, tint = MzAccent, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = modelMenuOpen,
                        onDismissRequest = { modelMenuOpen = false },
                        modifier = Modifier
                            .background(Color(0xFF17130E))
                            .border(1.dp, MzAccent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    ) {
                        modelList.forEach { m ->
                            val active = m.id == selectedModel?.id
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            Modifier.size(6.dp).clip(RoundedCornerShape(999.dp))
                                                .background(if (active) MzAccent else Color.Transparent)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            m.name.ifBlank { "Default" },
                                            color = if (active) MzAccent else Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                },
                                onClick = {
                                    if (genTab == "gambar") imageModelId = m.id else modelId = m.id
                                    modelMenuOpen = false
                                    // Rasio/resolusi/kualitas/durasi ikut batasan model baru.
                                    val next = opts.specOf(m.id, genTab != "gambar")
                                    if (next != null) {
                                        next.clampRatio(ratio)?.let { ratio = it }
                                        if (genTab != "gambar") {
                                            next.clampResolution(resolution)?.let { resolution = it }
                                            val clamped = next.clampDuration(duration)
                                            duration = if (duration == null) null else clamped
                                        } else {
                                            next.clampQuality(quality)?.let { quality = it }
                                        }
                                    }
                                    estimate = null
                                }
                            )
                        }
                    }
                }

                // ---- Rasio / Resolusi / Durasi (video) · Rasio + Kualitas (gambar) ----
                // Daftar chip = batasan model terpilih (bukan gabungan semua model).
                OptionLabel("RASIO")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ratioOptions.forEach { r ->
                        Chip(r, r == effRatio) { ratio = r }
                    }
                }
                if (genTab == "gambar") {
                    if (qualityOptions.isNotEmpty()) {
                        OptionLabel("KUALITAS")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            qualityOptions.forEach { q -> Chip(q, q == effQuality) { quality = q } }
                        }
                    }
                } else {
                    if (resolutionOptions.isNotEmpty()) {
                        OptionLabel("RESOLUSI")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            resolutionOptions.forEach { r -> Chip(r, r == effResolution) { resolution = r } }
                        }
                    }
                    if (durationOptions.isNotEmpty()) {
                        OptionLabel("DURASI")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            durationOptions.forEach { d ->
                                Chip("${d} dtk", d == effDuration) { duration = if (duration == d) null else d }
                            }
                        }
                    }
                }
                // Info batasan model terpilih (durasi & referensi) — transparan ke pengguna.
                if (!isImageTab && modelSpec != null && (durationOptions.isNotEmpty() || modelSpec.maxRefImages > 0)) {
                    Text(
                        buildList {
                            if (durationOptions.isNotEmpty() && modelSpec.minDuration != null) {
                                add(
                                    if (modelSpec.minDuration == modelSpec.maxDuration) "durasi ${modelSpec.minDuration} dtk"
                                    else "durasi ${modelSpec.minDuration}–${modelSpec.maxDuration} dtk"
                                )
                            }
                            if (modelSpec.maxRefImages > 0) add("maks ${modelSpec.maxRefImages} foto referensi")
                            if (modelSpec.capabilities.isNotEmpty()) add(modelSpec.capabilities.joinToString(" · "))
                        }.joinToString(" · "),
                        color = MzMuted, fontSize = 9.sp
                    )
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

                // ---- Tombol generate (gradien premium) ----
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
                        .background(
                            if (submitting || generating) {
                                Brush.linearGradient(
                                    listOf(MzAccent.copy(alpha = 0.5f), Color(0xFFFF5E2B).copy(alpha = 0.5f))
                                )
                            } else {
                                Brush.linearGradient(listOf(MzAccent, Color(0xFFFF5E2B), MzAccent))
                            }
                        )
                        .clickable(enabled = !submitting && !generating) { generate() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (submitting) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("MENYIAPKAN…", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        } else if (generating) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("MEMPROSES…", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        } else {
                            Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(16.dp))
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
                                    // Audio hasil tidak otomatis sama dengan referensi:
                                    // tawarkan tempel-audio-referensi ke video hasil.
                                    val audioUrl = MaxAdzRefAudioStore.get(rec.id)
                                    val audioBusy = audioFixBusy == rec.id
                                    if (!rec.isImage && audioUrl != null) {
                                        Surface(
                                            onClick = {
                                                if (!audioBusy) {
                                                    audioFixBusy = rec.id
                                                    audioFixLabel = "Mengunduh video hasil…"
                                                    scope.launch {
                                                        runCatching {
                                                            withContext(Dispatchers.IO) {
                                                                val dir = java.io.File(context.cacheDir, "maxadz-audio-fix").apply { mkdirs() }
                                                                val work = java.io.File(dir, "rec-${rec.id.hashCode() % 1000}").apply { mkdirs() }
                                                                work.listFiles()?.forEach { runCatching { it.delete() } }
                                                                val videoFile = MaxAdzMediaPrep.download(rec.resultUrl, java.io.File(work, "result.mp4"))
                                                                    ?: error("Video hasil tidak bisa diunduh.")
                                                                audioFixLabel = "Mengunduh audio referensi…"
                                                                val audioFile = MaxAdzMediaPrep.download(audioUrl, java.io.File(work, "ref.m4a"))
                                                                    ?: error("Audio referensi tidak bisa diunduh.")
                                                                audioFixLabel = "Menempelkan audio referensi…"
                                                                val out = java.io.File(work, "result-audio.mp4")
                                                                require(MaxAdzMediaPrep.withAudio(videoFile, audioFile, out)) {
                                                                    "Audio referensi tidak kompatibel dengan video hasil."
                                                                }
                                                                val saved = saveToGalleryFile(
                                                                    context, out,
                                                                    "flowgen_maxadz_${rec.id}_audio.mp4",
                                                                    "video/mp4", isVideo = true
                                                                )
                                                                saved
                                                            }
                                                        }.onSuccess { where ->
                                                            Toast(context, "Video dengan audio referensi disimpan: $where")
                                                        }.onFailure {
                                                            Toast(context, it.message ?: "Gagal menempelkan audio referensi.")
                                                        }
                                                        audioFixBusy = ""
                                                        audioFixLabel = ""
                                                    }
                                                }
                                            },
                                            color = MzAccent.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.height(26.dp)
                                        ) {
                                            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                if (audioBusy) {
                                                    CircularProgressIndicator(color = MzAccent, strokeWidth = 2.dp, modifier = Modifier.size(11.dp))
                                                } else {
                                                    Icon(Icons.Default.MusicNote, null, tint = MzAccent, modifier = Modifier.size(12.dp))
                                                }
                                                Spacer(Modifier.width(4.dp))
                                                Text(
                                                    if (audioBusy) "AUDIO…" else "PAKAI AUDIO REF",
                                                    color = MzAccent, fontSize = 9.sp, fontWeight = FontWeight.Black
                                                )
                                            }
                                        }
                                    }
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

        // ---- Overlay loading premium (proses generate) ----
        if ((submitting || generating || refVideoUrlBusy) && !overlayDismissed) {
            PremiumGeneratingOverlay(
                title = when {
                    refVideoUrlBusy -> "Menyiapkan video referensi"
                    submitting -> "Menyiapkan permintaan"
                    genTab == "gambar" -> "Melukis gambar iklan"
                    else -> "Merender video iklan"
                },
                stage = playingLabel.ifBlank {
                    when {
                        refVideoUrlBusy -> "Memeriksa format video · konversi H.264 bila perlu"
                        submitting -> "Mengunggah referensi & memvalidasi model…"
                        else -> "Antrian MaxAdz · hasil muncul otomatis di bawah"
                    }
                },
                points = estimate?.points,
                onDismiss = { overlayDismissed = true }
            )
        }

        // ---- Unduh video referensi dari link (TikTok / Facebook / mp4) ----
        refVideoUrlFor?.let { url ->
            MotionUrlDownloadDialog(
                url = url,
                // Browser layanan hanya terlihat untuk staf dengan mode layar Google Flow ON.
                showBrowser = FlowGenSession.isStaff && FlowInspectSettings.flowScreenVisible(context),
                onDone = { uri, name ->
                    refVideoUrlFor = null
                    importRefVideo(uri, url)
                },
                onCancel = { refVideoUrlFor = null }
            )
        }

        // ---- Kartu mengambang template (video autoplay + tombol Gunakan) ----
        tplPreview?.let { t ->
            TemplatePreviewSheet(
                template = t,
                detail = tplDetail,
                loading = tplDetailLoading,
                error = tplDetailError,
                onDismiss = { tplPreview = null; tplDetail = null; tplDetailError = "" },
                onUse = { useTemplatePreview() }
            )
        }
    }
}

/** Animasi loading premium: halo berdenyut + cincin berputar + teks tahap. */
@Composable
private fun PremiumGeneratingOverlay(
    title: String,
    stage: String,
    points: Long?,
    onDismiss: () -> Unit
) {
    val t = rememberInfiniteTransition(label = "mz-premium")
    val spin by t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1900, easing = LinearEasing))
    )
    val pulse by t.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )
    val shimmer by t.animateFloat(
        initialValue = -0.45f,
        targetValue = 1.45f,
        animationSpec = infiniteRepeatable(tween(1700, easing = LinearEasing))
    )
    Box(
        Modifier.fillMaxSize().background(Color(0xE60B0906)).clickable(enabled = true) {},
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(horizontal = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
                // Halo berdenyut
                Box(
                    Modifier.size(112.dp).scale(pulse).clip(RoundedCornerShape(999.dp))
                        .background(
                            Brush.radialGradient(
                                listOf(MzAccent.copy(alpha = 0.34f), MzAccent.copy(alpha = 0.05f), Color.Transparent)
                            )
                        )
                )
                // Cincin gradien berputar
                Box(
                    Modifier.size(78.dp).rotate(spin).clip(RoundedCornerShape(999.dp))
                        .background(
                            Brush.sweepGradient(
                                listOf(Color.Transparent, MzAccent.copy(alpha = 0.85f), Color(0xFFFF5E2B), Color.Transparent)
                            )
                        )
                )
                // Inti gelap + ikon
                Box(
                    Modifier.size(66.dp).clip(RoundedCornerShape(999.dp)).background(MzBg)
                        .border(1.dp, MzAccent.copy(alpha = 0.45f), RoundedCornerShape(999.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = MzAccent, modifier = Modifier.size(26.dp))
                }
            }
            Text(
                title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black,
                letterSpacing = 0.4.sp
            )
            Text(
                stage, color = MzMuted, fontSize = 10.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            // Bar shimmer
            Box(
                Modifier.fillMaxWidth(0.72f).height(4.dp).clip(RoundedCornerShape(999.dp))
                    .background(MzAccent.copy(alpha = 0.16f))
            ) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(0.42f).offset(
                        x = (shimmer * 240).dp
                    ).clip(RoundedCornerShape(999.dp))
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, MzAccent, Color.Transparent)))
                )
            }
            if (points != null && points > 0) {
                Text("◉ $points poin dibekukan sementara", color = MzAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "Boleh tinggalkan halaman ini — buka lagi untuk melihat hasilnya.",
                color = MzMuted, fontSize = 9.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Text(
                "Sembunyikan", color = MzMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .border(1.dp, MzLine, RoundedCornerShape(999.dp))
                    .clickable { onDismiss() }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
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

/**
 * Pemutar video MaxAdz. [autoPlayLoop] dipakai kartu pratinjau template: video
 * langsung jalan (senyap tidak dipaksakan — MaxAdz butuh audio untuk cek musik,
 * jadi audio dibiarkan apa adanya) dan berulang terus.
 */
@Composable
private fun MzVideoPlayer(
    url: String,
    modifier: Modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f),
    showController: Boolean = true,
    autoPlayLoop: Boolean = false
) {
    // Poster: frame video diambil lebih dulu supaya tidak ada kotak hitam kosong
    // sementara video di-buffer. Poster hilang begitu frame pertama dirender.
    val ctx = LocalContext.current
    var poster by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var videoView by remember(url) { mutableStateOf<VideoView?>(null) }
    var rendering by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        if (poster == null) MaxAdzMediaPrep.loadThumb(ctx, url, 720)?.let { poster = it.asImageBitmap() }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
        AndroidView(
            factory = { c ->
                VideoView(c).apply {
                    tag = url
                    if (showController) {
                        val controller = MediaController(c)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                    }
                    setOnPreparedListener { player ->
                        player.isLooping = autoPlayLoop
                        if (autoPlayLoop) player.start()
                    }
                    setOnCompletionListener { v -> if (autoPlayLoop) v.start() }
                    setOnInfoListener { _, what, _ ->
                        if (what == android.media.MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) rendering = true
                        true
                    }
                    videoView = this
                    setVideoURI(Uri.parse(url))
                }
            },
            update = { view ->
                if (view.tag != url) {
                    view.tag = url
                    view.setVideoURI(Uri.parse(url))
                    if (autoPlayLoop) view.start()
                }
            },
            onRelease = { view -> runCatching { view.stopPlayback() } },
            modifier = Modifier.fillMaxSize()
        )
        val still = poster
        if (still != null && !rendering) {
            Image(still, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        // Tombol putar besar di tengah: petunjuk jelas ini video + mulai langsung.
        if (!rendering) {
            Box(
                Modifier.align(Alignment.Center).size(46.dp).clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                    .clickable { runCatching { videoView?.start() } },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, "Putar video", tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/** Chip penanda referensi (@gambar1 / @video1) — ketuk untuk menyisip ke prompt. */
@Composable
private fun ReferenceTagStrip(tags: List<String>, prompt: String, onInsert: (String) -> Unit) {
    val present = MaxAdzRefTags.present(prompt).toSet()
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        tags.forEach { tag ->
            val used = tag in present
            Row(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(if (used) MzAccent.copy(alpha = 0.18f) else MzField)
                    .border(
                        1.dp,
                        if (used) MzAccent.copy(alpha = 0.8f) else MzLine,
                        RoundedCornerShape(999.dp)
                    )
                    .clickable { onInsert(tag) }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    tag,
                    color = if (used) MzAccent else Color.White,
                    fontSize = 10.sp, fontWeight = FontWeight.Bold
                )
                if (!used) {
                    Spacer(Modifier.width(4.dp))
                    Text("+", color = MzMuted, fontSize = 10.sp, fontWeight = FontWeight.Black)
                }
            }
        }
    }
}

/**
 * Kartu mengambang pratinjau template: video autoplay (atau gambar cover), lalu
 * tombol GUNAKAN yang langsung membuka halaman generate video/gambar dengan preset
 * sudah terisi. Ketuk latar gelap atau tombol tutup untuk kembali ke daftar.
 */
@Composable
private fun TemplatePreviewSheet(
    template: MaxAdzTemplate,
    detail: MaxAdzTemplateDetail?,
    loading: Boolean,
    error: String,
    onDismiss: () -> Unit,
    onUse: () -> Unit
) {
    val type = detail?.type?.takeIf { it == 1 || it == 2 } ?: template.type
    val isImage = type == 1
    val videoUrl = template.playableVideoUrl
    val coverUrl = detail?.refImages?.firstOrNull().orEmpty().ifBlank { template.coverUrl }
    // Rasio media: ikuti preset template (9:16 paling umum), fallback 9:16 / 1:1.
    val ratio = detail?.ratio?.takeIf { it.contains(":") }?.let { ratioFloat(it) }
        ?: if (isImage) 1f else 9f / 16f
    val t = rememberInfiniteTransition(label = "mz-tpl-sheet")
    val glow by t.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )

    Box(
        Modifier.fillMaxSize().background(Color(0xF00B0906))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(18.dp))
                .background(MzPanel)
                .border(
                    1.dp,
                    Brush.linearGradient(listOf(MzAccent.copy(alpha = glow), Color(0xFFFF5E2B).copy(alpha = glow))),
                    RoundedCornerShape(18.dp)
                )
                // Ketukan di dalam kartu jangan menutup kartu.
                .clickable(enabled = true) {}
                .verticalScroll(rememberScrollState())
        ) {
            // ---- Media: video autoplay / gambar cover ----
            Box(
                Modifier.fillMaxWidth()
                    .aspectRatio(ratio.coerceIn(0.62f, 1.9f))
                    .background(Color.Black)
            ) {
                when {
                    videoUrl.isNotBlank() -> MzVideoPlayer(
                        videoUrl,
                        modifier = Modifier.fillMaxSize(),
                        showController = false,
                        autoPlayLoop = true
                    )
                    coverUrl.isNotBlank() -> CoverImage(coverUrl, Modifier.fillMaxSize())
                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Image, null, tint = MzMuted, modifier = Modifier.size(34.dp))
                    }
                }
                // Label tipe + indikator autoplay
                Row(
                    Modifier.align(Alignment.TopStart).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(if (isImage) MzAccent.copy(alpha = 0.9f) else Color(0xFF3D6BFF).copy(alpha = 0.9f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            if (isImage) "TEMPLATE GAMBAR" else "TEMPLATE VIDEO",
                            color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Black
                        )
                    }
                    if (!isImage && videoUrl.isNotBlank()) {
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.PlayArrow, null, tint = MzOk, modifier = Modifier.size(10.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("AUTOPLAY", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
                Box(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).size(26.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(1.dp, MzLine, RoundedCornerShape(999.dp))
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Close, "Tutup pratinjau", tint = Color.White, modifier = Modifier.size(14.dp)) }
            }

            // ---- Info + tombol Gunakan ----
            Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(
                    detail?.name?.ifBlank { template.name } ?: template.name.ifBlank { "Template" },
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = MzAccent, strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(7.dp))
                        Text("Memuat preset template…", color = MzMuted, fontSize = 10.sp)
                    }
                }
                if (error.isNotBlank()) {
                    Text(error, color = MzRed, fontSize = 10.sp)
                }
                detail?.let { d ->
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            d.modelId,
                            if (isImage) d.quality else d.resolution,
                            d.ratio,
                            if (!isImage && d.duration > 0) "${d.duration} dtk" else ""
                        ).filter { it.isNotBlank() }.forEach { meta ->
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp)).background(MzField)
                                    .border(1.dp, MzLine, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) { Text(meta, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    if (d.refImages.isNotEmpty()) {
                        Text(
                            "${d.refImages.size} foto acuan template · penanda @gambar1…",
                            color = MzMuted, fontSize = 9.sp
                        )
                        // Template gambar: tampilkan semua foto acuannya (urut = nomor penanda).
                        if (isImage) {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                d.refImages.forEachIndexed { i, url ->
                                    Box(
                                        Modifier.size(52.dp).clip(RoundedCornerShape(8.dp))
                                            .border(1.dp, MzAccent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                    ) {
                                        CoverImage(url, Modifier.fillMaxSize())
                                        Box(
                                            Modifier.align(Alignment.BottomEnd)
                                                .background(Color.Black.copy(alpha = 0.6f))
                                                .padding(horizontal = 3.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                MaxAdzRefTags.imageTag(i),
                                                color = MzAccent, fontSize = 7.sp, fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (d.prompt.isNotBlank()) {
                        Text("PROMPT PRESET", color = MzMuted, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        Text(
                            d.prompt, color = Color.White.copy(alpha = 0.85f), fontSize = 10.sp, maxLines = 6,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                // Tombol utama: buka halaman generate dengan preset terpasang.
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
                        .background(
                            if (loading) Brush.linearGradient(
                                listOf(MzAccent.copy(alpha = 0.45f), Color(0xFFFF5E2B).copy(alpha = 0.45f))
                            ) else Brush.linearGradient(listOf(MzAccent, Color(0xFFFF5E2B), MzAccent))
                        )
                        .clickable(enabled = !loading && error.isBlank()) { onUse() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (loading) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("MENYIAPKAN…", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        } else {
                            Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (isImage) "GUNAKAN — GENERATE GAMBAR" else "GUNAKAN — GENERATE VIDEO",
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
                Text(
                    "Preset (prompt, model, rasio, foto acuan) langsung terisi di halaman generate. " +
                        "Penanda @gambar1/@video1 ikut tersinkron.",
                    color = MzMuted, fontSize = 9.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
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
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                CoverImage(t.coverUrl, Modifier.fillMaxSize())
                if (t.type != 1) {
                    Box(
                        Modifier.align(Alignment.Center).size(30.dp).clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.5f))
                            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(999.dp)),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Default.PlayArrow, "Pratinjau video", tint = Color.White, modifier = Modifier.size(16.dp)) }
                }
            }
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
        // Thumbnail: cover dari MaxAdz, atau frame video itu sendiri (banyak
        // video MaxAdz tanpa coverUrl → dulu tampil kotak abu-abu kosong).
        val ctx = LocalContext.current
        var frameThumb by remember(item.id, item.resultUrl) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(item.id, item.coverUrl, item.resultUrl) {
            if (item.coverUrl.isBlank() && item.resultUrl.isNotBlank() && !item.isImage) {
                MaxAdzMediaPrep.loadThumb(ctx, item.resultUrl, 200)?.let { frameThumb = it.asImageBitmap() }
            }
        }
        val thumb = frameThumb
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(MzField),
            contentAlignment = Alignment.Center
        ) {
            when {
                item.coverUrl.isNotBlank() -> CoverImage(item.coverUrl, Modifier.fillMaxSize())
                thumb != null -> Image(
                    thumb, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                else -> Icon(
                    if (item.isImage) Icons.Default.Image else Icons.Default.Movie,
                    null, tint = MzMuted, modifier = Modifier.size(16.dp)
                )
            }
            if (!item.isImage) {
                Box(
                    Modifier.align(Alignment.Center).size(16.dp).clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(11.dp)) }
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

/** Kartu "MAXADZ" di halaman Generate (di bawah FREEBEAT MUSIC). */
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
                Text("MAXADZ", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(
                    "BETA", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(MzAccent)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Text(
                "Video & gambar iklan AI dari prompt, foto, atau video referensi",
                color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp
            )
        }
        Text("BUKA  ›", color = MzAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}
