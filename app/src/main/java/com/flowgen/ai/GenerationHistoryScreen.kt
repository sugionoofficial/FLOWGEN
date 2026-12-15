package com.flowgen.ai

import android.net.Uri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalUriHandler
import com.flowgen.ai.auth.AuthRepository
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import com.flowgen.ai.account.MaxAdzRecord
import com.flowgen.ai.account.MaxAdzRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

private val HistoryBg = Color(0xFF09090B)
private val HistoryPanel = Color(0xFF17171C)
private val HistoryAccent = Color(0xFFFF3038)
private val HistoryMuted = Color(0xFF96969F)

private data class HistoryEntry(
    val id: String,
    val type: String,
    val prompt: String,
    val status: String,
    val createdAt: String,
    val resultUrls: List<String>,
    val media: List<HistoryMedia> = emptyList(),
    val expired: Boolean = false,
    /** Status tampilan: SUCCESS / CANCELLED / FAILED / PROCESSING / STOPPED / EXPIRED. */
    val displayStatus: String = "",
    /** Tugas Bulk Flow: satu blok yang memuat semua hasil batch. */
    val isBulk: Boolean = false,
    val bulkTarget: Int = 0,
    val bulkBatches: Int = 0,
    val bulkBatchesDone: Int = 0,
    val bulkBatchesFailed: Int = 0,
    val bulkAccounts: Int = 0,
    /** Parameter generate (dipakai ulang lewat tombol USE). */
    val model: String = "",
    val ratio: String = "",
    val output: Int = 1,
    val duration: Int = 0,
    val resolution: String = "",
    val videoMode: String = "",
    val references: List<String> = emptyList(),
    val referenceNames: List<String> = emptyList(),
    /** Freebeat Music: judul, sampul, durasi & mode. */
    val musicTitle: String = "",
    val musicCover: String = "",
    val musicDurationMs: Long = 0L,
    val musicInstrumental: Boolean = false,
    val musicError: String = "",
    /** Freebeat Music: lirik yang dikirim (tersimpan di metadata edge function). */
    val musicLyrics: String = ""
)

/** Ambil parameter generate dari metadata riwayat. */
private fun HistoryEntry.withParams(meta: org.json.JSONObject?): HistoryEntry {
    if (meta == null) return this
    fun strings(key: String) = meta.optJSONArray(key)?.let { a ->
        (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotBlank() && it != "null" } }
    }.orEmpty()
    fun str(key: String) = meta.optString(key).takeUnless { it == "null" }.orEmpty()
    return copy(
        model = meta.optString("model").takeUnless { it.isBlank() || it == "null" } ?: str("model_name"),
        musicTitle = str("title"),
        musicCover = str("cover_url").takeIf { it.startsWith("https://") }.orEmpty(),
        musicDurationMs = meta.optLong("duration_ms", 0L),
        musicInstrumental = meta.optBoolean("instrumental", false),
        musicError = str("error"),
        musicLyrics = str("lyrics"),
        ratio = meta.optString("ratio"),
        output = meta.optInt("output_count", 1).coerceAtLeast(1),
        duration = meta.optString("duration").filter(Char::isDigit).take(3).toIntOrNull() ?: 0,
        resolution = meta.optString("resolution"),
        videoMode = meta.optString("video_mode"),
        references = strings("references"),
        referenceNames = strings("reference_names")
    )
}

/** Permintaan USE untuk halaman Generate dari satu entri riwayat. */
private fun HistoryEntry.toReuseRequest(): FlowReuseRequest = FlowReuseRequest(
    type = type.lowercase(),
    prompt = prompt,
    model = model,
    ratio = ratio,
    output = output.coerceIn(1, 4),
    duration = duration,
    resolution = resolution,
    videoMode = videoMode,
    references = if (expired) emptyList() else references.map(Uri::parse),
    referenceNames = if (expired) emptyList() else referenceNames,
    expired = expired
)

/** Entri riwayat dari record MaxAdz (id diawali "maxadz-" — bukan milik Google Flow). */
private fun MaxAdzRecord.toHistoryEntry(category: String): HistoryEntry {
    val hasResult = resultUrl.isNotBlank()
    val ext = resultUrl.substringBefore('?').substringAfterLast('.', "").lowercase()
        .takeIf { it in setOf("png", "jpg", "jpeg", "webp", "mp4", "m4v", "webm", "mov") }
        ?: if (type == 2) "mp4" else "jpg"
    return HistoryEntry(
        id = "maxadz-$id",
        type = category,
        prompt = prompt,
        status = when (status) { 1 -> "success"; 2 -> "failed"; else -> "processing" },
        createdAt = createdAt,
        resultUrls = if (hasResult) listOf(resultUrl) else emptyList(),
        media = if (hasResult) listOf(
            HistoryMedia(
                key = "maxadz-$id",
                url = resultUrl,
                isVideo = type == 2,
                fileName = "flowgen_maxadz_$id.$ext",
                thumbUrl = coverUrl.takeIf { it.isNotBlank() }
            )
        ) else emptyList(),
        expired = false,
        displayStatus = when (status) { 1 -> "SUCCESS"; 2 -> "FAILED"; else -> "PROCESSING" },
        model = modelName,
        ratio = ratio,
        duration = duration,
        // Gambar MaxAdz memakai kualitas (1K/2K/4K) — tampil di slot resolusi.
        resolution = if (type == 1) quality.ifBlank { resolution } else resolution
    )
}

/** Waktu entri (ISO / "YYYY-MM-DD HH:mm:ss" / dengan offset) → epoch ms. */
private fun epochMillis(value: String): Long {
    if (value.isBlank()) return 0L
    runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }
        .getOrNull()?.let { return it }
    runCatching { java.time.Instant.parse(value).toEpochMilli() }
        .getOrNull()?.let { return it }
    runCatching {
        java.time.LocalDateTime.parse(value.take(19).replace(' ', 'T'))
            .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
    }.getOrNull()?.let { return it }
    return 0L
}

private data class HistoryPage(
    val items: List<HistoryEntry>,
    val total: Int
)

private object GenerationHistoryRepository {
    private val http by lazy { HttpClient(Android) }

    /**
     * Cache riwayat MaxAdz per kategori. Auto-refresh (tiap10 detik) memakai
     * cache ini agar tidak memanggil daftar (pemindaian semua akun aktif)
     * terlalu sering ke MaxAdz — memicu rate limit "terlalu banyak permintaan"
     * yang membuat generate ikut ditolak. Muat ulang manual tetap segar.
     */
    private const val MAXADZ_TTL_MS = 120_000L
    private val maxadzCache = HashMap<String, Pair<Long, List<HistoryEntry>>>()

    suspend fun load(
        category: String,
        page: Int,
        pageSize: Int,
        /** false = auto-refresh (boleh pakai cache MaxAdz); true = muat ulang manual. */
        refreshMaxAdz: Boolean = true
    ): HistoryPage = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login berakhir. Silakan login kembali.")
        val userId = AuthRepository.currentUserId()
            ?: error("ID pengguna tidak ditemukan. Silakan login kembali.")
        check(AuthRepository.isConfigured()) { "Konfigurasi Supabase belum tersedia." }

        val offset = (page - 1) * pageSize
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        // Batch Bulk Flow (metadata.bulk_parent) disembunyikan dari daftar; hasilnya
        // digabung ke dalam blok tugas induknya.
        val query = "select=id,generation_type,prompt,status,result_urls,metadata,created_at,updated_at" +
            "&user_id=eq.${Uri.encode(userId)}" +
            "&generation_type=eq.${Uri.encode(category)}" +
            "&metadata->>bulk_parent=is.null" +
            "&order=created_at.desc&limit=$pageSize&offset=$offset"
        val response = http.get("$base/rest/v1/generation_history?$query") {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            header("Authorization", "Bearer $token")
            header("Accept", "application/json")
            header("Prefer", "count=exact")
        }
        val body = response.bodyAsText()
        check(response.status.isSuccess()) {
            "Gagal memuat History (${response.status.value}). ${body.take(220)}"
        }

        val total = response.headers["Content-Range"]
            ?.substringAfter('/', "")
            ?.toIntOrNull() ?: 0
        val array = JSONArray(body)
        val now = java.time.Instant.now()
        data class Raw(val item: org.json.JSONObject, val links: List<String>, val paths: List<String>, val expired: Boolean)
        val raws = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val urls = item.optJSONArray("result_urls") ?: JSONArray()
            val resultLinks = (0 until urls.length()).mapNotNull { urlIndex ->
                when (val value = urls.opt(urlIndex)) {
                    is String -> value.takeIf { it.startsWith("https://") }
                    else -> null
                }
            }
            val metadata = item.optJSONObject("metadata")
            val pathArray = metadata?.optJSONArray("storage_paths") ?: JSONArray()
            val paths = (0 until pathArray.length()).mapNotNull { i -> pathArray.optString(i).takeIf { it.isNotBlank() } }
            val expiresAt = metadata?.optString("expires_at").orEmpty()
            val expired = item.optString("status").equals("expired", true) ||
                (expiresAt.isNotBlank() && runCatching { java.time.Instant.parse(expiresAt).isBefore(now) }.getOrDefault(false))
            Raw(item, resultLinks, paths, expired)
        }
        // Anak batch untuk setiap tugas Bulk Flow di halaman ini.
        val bulkIds = raws.filter { it.item.optJSONObject("metadata")?.optString("kind") == "bulk" }
            .map { it.item.optString("id") }
        val children: Map<String, List<BulkChild>> = runCatching {
            loadBulkChildren(base, token, userId, bulkIds, now)
        }.getOrDefault(emptyMap())
        // Stored links are 24 h signed URLs — create fresh ones from the storage
        // paths (one batch request) so thumbnails keep working.
        val signed = runCatching {
            signPaths(
                base, token,
                raws.filterNot { it.expired }.flatMap { it.paths } +
                    children.values.flatten().filterNot { it.expired }.flatMap { it.paths }
            )
        }.getOrDefault(emptyMap())
        val entries = raws.map { raw ->
            val item = raw.item
            val type = item.optString("generation_type", category)
            val media = if (raw.paths.isNotEmpty()) {
                raw.paths.mapIndexed { i, path ->
                    val name = path.substringAfterLast('/')
                    HistoryMedia(
                        key = path,
                        url = if (raw.expired) null else (signed[path] ?: raw.links.getOrNull(i)),
                        isVideo = isVideoName(name) || type.equals("video", true),
                        fileName = "flowgen_" + item.optString("id").take(8) + "_" + name
                    )
                }
            } else {
                raw.links.mapIndexed { i, link ->
                    val name = Uri.parse(link).lastPathSegment.orEmpty().ifBlank { "hasil_${i + 1}" }
                    HistoryMedia(
                        key = item.optString("id") + "#" + i,
                        url = if (raw.expired) null else link,
                        isVideo = isVideoName(name) || type.equals("video", true),
                        fileName = "flowgen_" + item.optString("id").take(8) + "_" + name
                    )
                }
            }
            val metadata = item.optJSONObject("metadata")
            val status = item.optString("status", "queued")
            if (metadata?.optString("kind") == "bulk") {
                val kids = children[item.optString("id")].orEmpty()
                val bulkMedia = kids.flatMap { kid ->
                    kid.paths.mapIndexed { i, path ->
                        val name = path.substringAfterLast('/')
                        HistoryMedia(
                            key = path,
                            url = if (kid.expired) null else (signed[path] ?: kid.links.getOrNull(i)),
                            isVideo = isVideoName(name) || type.equals("video", true),
                            fileName = "flowgen_bulk_" + item.optString("id").take(8) + "_" + name
                        )
                    }
                }
                HistoryEntry(
                    id = item.optString("id"),
                    type = type,
                    prompt = item.optString("prompt"),
                    status = status,
                    createdAt = item.optString("created_at"),
                    resultUrls = kids.flatMap { it.links },
                    media = bulkMedia,
                    expired = raw.expired && bulkMedia.all { it.url == null },
                    displayStatus = bulkDisplayStatus(status, raw.expired, item, kids, now),
                    isBulk = true,
                    bulkTarget = metadata.optInt("output_count", 0),
                    bulkBatches = metadata.optInt("bulk_batches", kids.size),
                    bulkBatchesDone = kids.count { it.status == "success" },
                    bulkBatchesFailed = kids.count { it.status == "failed" || it.status == "cancelled" },
                    bulkAccounts = metadata.optJSONArray("account_slots")?.length() ?: 0
                ).withParams(metadata)
            } else {
                HistoryEntry(
                    id = item.optString("id"),
                    type = type,
                    prompt = item.optString("prompt"),
                    status = status,
                    createdAt = item.optString("created_at"),
                    resultUrls = raw.links,
                    media = media,
                    expired = raw.expired,
                    displayStatus = singleDisplayStatus(status, raw.expired, item, now)
                ).withParams(metadata)
            }
        }
        // ---- Riwayat MaxAdz digabung sesuai kategori (image/video) ----
        // Auto-refresh memakai cache TTL2 menit; muat ulang manual selalu segar.
        // Gagal / bukan pelanggan (403) → pakai cache lama bila ada.
        val maxadzEntries = if (category == "image" || category == "video") {
            val cached = synchronized(maxadzCache) { maxadzCache[category] }
            val cacheFresh = cached != null && System.currentTimeMillis() - cached.first < MAXADZ_TTL_MS
            if (!refreshMaxAdz && cacheFresh && cached != null) {
                cached.second
            } else {
                val fetched = runCatching {
                    MaxAdzRepository.list(pageNum = 1, pageSize = 50, type = if (category == "image") 1 else 2)
                        .map { it.toHistoryEntry(category) }
                }.getOrNull()
                when {
                    fetched != null -> {
                        synchronized(maxadzCache) {
                            maxadzCache[category] = System.currentTimeMillis() to fetched
                        }
                        fetched
                    }
                    cached != null -> cached.second // gagal → data terakhir lebih baik daripada kosong
                    else -> emptyList()
                }
            }
        } else emptyList()
        val pageEntries = if (page == 1 && maxadzEntries.isNotEmpty()) {
            // Akun MaxAdz ganda bisa mengembalikan record yang sama dua kali →
            // id entri sama → LazyColumn melempar "Key was already used" dan
            // aplikasi tertutup. Satu id = satu entri, urut terbaru dulu.
            (maxadzEntries + entries)
                .distinctBy { it.id }
                .sortedByDescending { epochMillis(it.createdAt) }
        } else entries.distinctBy { it.id }
        // Total ikut entri yang benar-benar tampil (akun ganda tidak menambah hitungan).
        val added = (pageEntries.map { it.id }.toSet() - entries.map { it.id }.toSet()).size
        HistoryPage(pageEntries, total + added)
    }

    private data class BulkChild(
        val status: String,
        val index: Int,
        val links: List<String>,
        val paths: List<String>,
        val expired: Boolean,
        val updatedAt: java.time.Instant?
    )

    private fun parseInstant(value: String): java.time.Instant? =
        runCatching { java.time.OffsetDateTime.parse(value).toInstant() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(value) }.getOrNull()

    /** Baris yang tidak diperbarui selama ini dianggap terhenti (aplikasi ditutup dsb.). */
    private const val STALE_SECONDS = 30 * 60L

    private fun singleDisplayStatus(status: String, expired: Boolean, item: org.json.JSONObject, now: java.time.Instant): String {
        val s = status.lowercase()
        return when {
            s == "processing" || s == "queued" -> {
                val updated = parseInstant(item.optString("updated_at")) ?: parseInstant(item.optString("created_at"))
                if (updated != null && now.epochSecond - updated.epochSecond > STALE_SECONDS) "STOPPED" else "PROCESSING"
            }
            expired && s == "success" -> "EXPIRED"
            s == "expired" -> "EXPIRED"
            s == "success" -> "SUCCESS"
            s == "cancelled" -> "CANCELLED"
            else -> "FAILED"
        }
    }

    private fun bulkDisplayStatus(
        status: String, expired: Boolean, item: org.json.JSONObject,
        kids: List<BulkChild>, now: java.time.Instant
    ): String {
        val s = status.lowercase()
        if (s != "processing" && s != "queued") return singleDisplayStatus(s, expired, item, now)
        val lastActivity = (kids.mapNotNull { it.updatedAt } +
            listOfNotNull(parseInstant(item.optString("updated_at")), parseInstant(item.optString("created_at"))))
            .maxOrNull()
        val recent = lastActivity != null && now.epochSecond - lastActivity.epochSecond <= STALE_SECONDS
        return if (recent) "PROCESSING" else "STOPPED"
    }

    private suspend fun loadBulkChildren(
        base: String, token: String, userId: String, ids: List<String>, now: java.time.Instant
    ): Map<String, List<BulkChild>> {
        if (ids.isEmpty()) return emptyMap()
        val query = "select=status,result_urls,metadata,updated_at" +
            "&user_id=eq.${Uri.encode(userId)}" +
            "&metadata->>bulk_parent=in.(${ids.joinToString(",") { Uri.encode(it) }})" +
            "&order=created_at.asc&limit=2000"
        val response = http.get("$base/rest/v1/generation_history?$query") {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            header("Authorization", "Bearer $token")
            header("Accept", "application/json")
        }
        if (!response.status.isSuccess()) return emptyMap()
        val array = JSONArray(response.bodyAsText())
        val grouped = HashMap<String, MutableList<BulkChild>>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val meta = row.optJSONObject("metadata") ?: continue
            val parent = meta.optString("bulk_parent").takeIf { it.isNotBlank() } ?: continue
            val urls = row.optJSONArray("result_urls") ?: JSONArray()
            val links = (0 until urls.length()).mapNotNull { j -> urls.optString(j).takeIf { it.startsWith("https://") } }
            val pathArray = meta.optJSONArray("storage_paths") ?: JSONArray()
            val paths = (0 until pathArray.length()).mapNotNull { j -> pathArray.optString(j).takeIf { it.isNotBlank() } }
            val expiresAt = meta.optString("expires_at")
            val expired = row.optString("status").equals("expired", true) ||
                (expiresAt.isNotBlank() && runCatching { java.time.Instant.parse(expiresAt).isBefore(now) }.getOrDefault(false))
            grouped.getOrPut(parent) { mutableListOf() }.add(
                BulkChild(
                    status = row.optString("status").lowercase(),
                    index = meta.optInt("bulk_index", Int.MAX_VALUE),
                    links = links,
                    paths = paths,
                    expired = expired,
                    updatedAt = parseInstant(row.optString("updated_at"))
                )
            )
        }
        return grouped.mapValues { (_, list) -> list.sortedBy { it.index } }
    }

    /** Batch-sign storage paths of the private generation-results bucket (1 h). */
    private suspend fun signPaths(base: String, token: String, paths: List<String>): Map<String, String> {
        if (paths.isEmpty()) return emptyMap()
        val payload = org.json.JSONObject()
            .put("expiresIn", 3600)
            .put("paths", JSONArray(paths))
            .toString()
        val response = http.post("$base/storage/v1/object/sign/generation-results") {
            header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        if (!response.status.isSuccess()) return emptyMap()
        val array = JSONArray(response.bodyAsText())
        val result = HashMap<String, String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val path = item.optString("path")
            val signedUrl = item.optString("signedURL").ifBlank { item.optString("signedUrl") }
            if (path.isBlank() || signedUrl.isBlank() || signedUrl == "null" || !item.isNull("error") && item.optString("error").isNotBlank()) continue
            result[path] = when {
                signedUrl.startsWith("http") -> signedUrl
                signedUrl.trimStart('/').startsWith("storage/v1/") -> base + "/" + signedUrl.trimStart('/')
                else -> base + "/storage/v1/" + signedUrl.trimStart('/')
            }
        }
        return result
    }
}

@Composable
fun GenerationHistoryScreen(
    padding: androidx.compose.foundation.layout.PaddingValues,
    /** Dipanggil setelah USE: buka halaman Generate. */
    onReuse: () -> Unit = {},
    onCheckMetadata: (HistoryMedia) -> Unit = {}
) {
    var category by remember { mutableStateOf(if (MusicHistoryNav.consume()) "music" else "image") }
    var pageSize by remember { mutableIntStateOf(50) }
    var page by remember { mutableIntStateOf(1) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Pair<HistoryEntry, Int>?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val historyPrefs = remember { context.getSharedPreferences("flowgen_history", android.content.Context.MODE_PRIVATE) }
    // Auto refresh tiap 10 detik (ON/OFF, diingat). Default ON.
    var autoRefresh by remember { mutableStateOf(historyPrefs.getBoolean("auto_refresh", true)) }

    val copyPrompt: (HistoryEntry) -> Unit = { entry ->
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("prompt", entry.prompt))
        android.widget.Toast.makeText(context, if (entry.prompt.isBlank()) "Prompt kosong." else "Prompt disalin.", android.widget.Toast.LENGTH_SHORT).show()
    }
    val reuse: (HistoryEntry) -> Unit = { entry ->
        FlowReuse.request(entry.toReuseRequest())
        onReuse()
    }

    preview?.let { (entry, start) ->
        HistoryPreviewDialog(
            items = entry.media,
            startIndex = start,
            title = entry.prompt,
            onDismiss = { preview = null },
            onCheckMetadata = { media -> preview = null; onCheckMetadata(media) }
        )
    }

    LaunchedEffect(category, pageSize, page, reloadKey) {
        loading = true
        error = null
        runCatching { GenerationHistoryRepository.load(category, page, pageSize) }
            .onSuccess {
                entries = it.items
                total = it.total
            }
            .onFailure {
                entries = emptyList()
                total = 0
                error = it.message ?: "Terjadi kesalahan saat memuat riwayat."
            }
        loading = false
    }

    // Auto refresh ON: muat ulang diam-diam tiap 10 detik (tanpa layar loading)
    // agar hasil baru & progres Bulk Flow muncul sendiri. Dijeda saat aplikasi
    // tidak sedang tampil di layar.
    LaunchedEffect(autoRefresh, category, pageSize, page, reloadKey) {
        if (!autoRefresh) return@LaunchedEffect
        val lifecycle = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
        while (true) {
            kotlinx.coroutines.delay(AUTO_REFRESH_MS)
            if (loading) continue
            if (lifecycle != null && !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) continue
            // Auto-refresh: riwayat MaxAdz boleh dari cache (TTL) — jangan
            // memanggil pemindaian semua akun tiap10 detik (anti rate limit).
            runCatching { GenerationHistoryRepository.load(category, page, pageSize, refreshMaxAdz = false) }
                .onSuccess {
                    entries = it.items
                    total = it.total
                    error = null
                }
        }
    }

    val totalPages = maxOf(1, (total + pageSize - 1) / pageSize)
    Column(
        Modifier.fillMaxSize().background(HistoryBg).padding(padding).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("GENERATION HISTORY", color = HistoryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                Text("Riwayat hasil generate", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("$total item tersimpan", color = HistoryMuted, fontSize = 11.sp)
            }
            HistoryAutoRefreshToggle(autoRefresh) {
                autoRefresh = !autoRefresh
                historyPrefs.edit().putBoolean("auto_refresh", autoRefresh).apply()
            }
            Spacer(Modifier.size(6.dp))
            OutlinedButton(
                onClick = { reloadKey++ },
                enabled = !loading,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 7.dp)
            ) { Text("Muat ulang", fontSize = 11.sp) }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            listOf("image" to "IMAGE", "video" to "VIDEO", "music" to "MUSIK").forEach { (value, label) ->
                val selected = category == value
                Button(
                    onClick = { category = value; page = 1 },
                    modifier = Modifier.weight(1f).height(38.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 5.dp, vertical = 0.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (selected) HistoryAccent else HistoryPanel,
                        contentColor = Color.White
                    )
                ) { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tampilkan", color = HistoryMuted, fontSize = 11.sp)
            listOf(50, 100).forEach { size ->
                val selected = pageSize == size
                Surface(
                    onClick = { pageSize = size; page = 1 },
                    color = if (selected) HistoryAccent.copy(alpha = 0.2f) else HistoryPanel,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        "$size / halaman",
                        color = if (selected) Color.White else HistoryMuted,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text("Hal. $page / $totalPages", color = HistoryMuted, fontSize = 10.sp)
        }

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = HistoryAccent, modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                    Text("Memuat riwayat...", color = HistoryMuted, fontSize = 12.sp)
                }
            }
        } else if (error != null) {
            Card(colors = CardDefaults.cardColors(containerColor = HistoryPanel), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("History belum dapat dimuat", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(error.orEmpty(), color = HistoryMuted, fontSize = 11.sp)
                    Button(onClick = { reloadKey++ }, colors = ButtonDefaults.buttonColors(containerColor = HistoryAccent)) {
                        Text("Coba lagi", fontSize = 12.sp)
                    }
                }
            }
        } else if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (category == "image") "Belum ada riwayat image" else if (category == "video") "Belum ada riwayat video" else "Belum ada riwayat musik", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Hasil generate akan muncul di kategori ini.", color = HistoryMuted, fontSize = 11.sp)
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Kunci memakai posisi juga: satu id duplikat tidak boleh mematikan
                // aplikasi ("Key was already used" dari LazyColumn).
                itemsIndexed(entries, key = { index, item -> (item.id.ifBlank { "item" }) + "#" + index }) { index, item ->
                    if (item.type.equals("music", true)) {
                        MusicHistoryCard(item, offsetLabel(page, pageSize, index), onCopy = { copyPrompt(item) })
                    } else if (item.isBulk) {
                        BulkHistoryCard(
                            item, offsetLabel(page, pageSize, index),
                            onCopy = { copyPrompt(item) }, onUse = { reuse(item) },
                            onCheckMetadata = onCheckMetadata
                        ) { start -> preview = item to start }
                    } else {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = HistoryPanel),
                            shape = RoundedCornerShape(13.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("#${offsetLabel(page, pageSize, index)}", color = HistoryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    HistoryStatusPill(item.displayStatus)
                                }
                                Text(item.prompt.ifBlank { "Tanpa prompt" }, color = Color.White, fontSize = 12.sp, maxLines = 3)
                                HistoryParamsLine(item)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.createdAt.replace("T", " ").take(19), color = HistoryMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                    HistoryActionButtons(
                                        onCopy = { copyPrompt(item) },
                                        // USE hanya untuk Google Flow — entri MaxAdz tidak lewat halaman itu.
                                        onUse = if (item.id.startsWith("maxadz-")) null else ({ reuse(item) })
                                    )
                                }
                                if (item.media.isNotEmpty()) {
                                    HistoryMediaGrid(item.media, pending = 0, onCheckMetadata = onCheckMetadata) { start -> preview = item to start }
                                    if (item.expired) {
                                        Text("File hasil sudah dihapus otomatis setelah 24 jam.", color = HistoryMuted, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!loading && totalPages > 1) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { page = (page - 1).coerceAtLeast(1) },
                    enabled = page > 1,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("‹", fontSize = 16.sp) }

                val first = maxOf(1, page - 2)
                val last = minOf(totalPages, page + 2)
                if (first > 1) {
                    PageNumber(1, page == 1) { page = 1 }
                    if (first > 2) Text("…", color = HistoryMuted, modifier = Modifier.padding(horizontal = 2.dp))
                }
                (first..last).forEach { number ->
                    PageNumber(number, page == number) { page = number }
                }
                if (last < totalPages) {
                    if (last < totalPages - 1) Text("…", color = HistoryMuted, modifier = Modifier.padding(horizontal = 2.dp))
                    PageNumber(totalPages, page == totalPages) { page = totalPages }
                }
                OutlinedButton(
                    onClick = { page = (page + 1).coerceAtMost(totalPages) },
                    enabled = page < totalPages,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) { Text("›", fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun PageNumber(number: Int, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) HistoryAccent else HistoryPanel, shape = RoundedCornerShape(8.dp)) {
        Text(
            number.toString(),
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
        )
    }
}

private fun offsetLabel(page: Int, pageSize: Int, index: Int): Int = (page - 1) * pageSize + index + 1

/** Warna status: sukses hijau terang, batal/gagal merah, proses putih beranimasi. */
private val HistoryNeonGreen = Color(0xFF39FF88)
private val HistoryRed = Color(0xFFFF3B47)

@Composable
private fun HistoryStatusPill(status: String) {
    val (label, color) = when (status) {
        "SUCCESS" -> "SUCCESS" to HistoryNeonGreen
        "CANCELLED" -> "CANCEL" to HistoryRed
        "FAILED" -> "GAGAL" to HistoryRed
        "STOPPED" -> "TERHENTI" to HistoryRed
        "PROCESSING" -> "PROCESSING" to Color.White
        "EXPIRED" -> "EXPIRED" to HistoryMuted
        else -> status to HistoryMuted
    }
    val processing = status == "PROCESSING"
    val transition = rememberInfiniteTransition(label = "status")
    val pulse by transition.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    val level = if (processing) pulse else 1f
    Row(
        Modifier
            .background(color.copy(alpha = 0.10f + (if (processing) 0.10f * level else 0.04f)), RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = if (processing) 0.3f + 0.6f * level else 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (processing) {
            HistorySpinner(Modifier.size(11.dp))
        } else {
            Box(Modifier.size(6.dp).background(color, RoundedCornerShape(50)))
        }
        Spacer(Modifier.size(5.dp))
        Text(
            label, color = color.copy(alpha = if (processing) 0.6f + 0.4f * level else 1f),
            fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp
        )
    }
}

/** Cincin putih berputar untuk status PROCESSING. */
@Composable
private fun HistorySpinner(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val rotation by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "rotation"
    )
    Canvas(modifier) {
        val stroke = size.minDimension * 0.18f
        rotate(rotation) {
            drawArc(
                brush = Brush.sweepGradient(listOf(Color.Transparent, Color.White)),
                startAngle = 0f, sweepAngle = 290f, useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(stroke / 2f, stroke / 2f),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
        }
    }
}

/** Grid 4 kolom hasil + petak kilau untuk hasil yang masih diproses. */
@Composable
private fun HistoryMediaGrid(media: List<HistoryMedia>, pending: Int, onCheckMetadata: (HistoryMedia) -> Unit, onOpen: (Int) -> Unit) {
    val startDownload = rememberHistoryDownloadAction()
    val downloads by HistoryDownloads.states.collectAsState()
    val cells: List<HistoryMedia?> = media + List(pending.coerceIn(0, 8)) { null }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cells.chunked(4).forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEachIndexed { col, cell ->
                    if (cell != null) {
                        Column(Modifier.weight(1f)) {
                            HistoryThumbnail(cell, Modifier.fillMaxWidth()) { onOpen(rowIndex * 4 + col) }
                            HistoryResultActions(cell, downloads[cell.key] ?: HistoryDownloadStatus(), startDownload, onCheckMetadata)
                        }
                    } else {
                        HistoryPendingTile(Modifier.weight(1f), rowIndex * 4 + col)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun HistoryPendingTile(modifier: Modifier, index: Int) {
    val transition = rememberInfiniteTransition(label = "pending")
    val shimmer by transition.animateFloat(
        initialValue = -1f, targetValue = 2f,
        animationSpec = infiniteRepeatable(tween(1400, delayMillis = (index % 4) * 120, easing = LinearEasing)),
        label = "shimmer"
    )
    Box(
        modifier.aspectRatio(1f)
            .background(Color(0xFF15151B), RoundedCornerShape(10.dp))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            .drawWithContent {
                drawContent()
                val x = size.width * shimmer
                drawRect(
                    brush = Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.18f), Color.Transparent),
                        start = androidx.compose.ui.geometry.Offset(x - size.width * 0.5f, 0f),
                        end = androidx.compose.ui.geometry.Offset(x + size.width * 0.5f, size.height)
                    )
                )
            },
        contentAlignment = Alignment.Center
    ) {
        HistorySpinner(Modifier.size(14.dp))
    }
}

/** Satu blok untuk seluruh tugas Bulk Flow: semua hasil batch tampil bertahap. */
@Composable
private fun BulkHistoryCard(
    item: HistoryEntry,
    number: Int,
    onCopy: () -> Unit = {},
    onUse: () -> Unit = {},
    onCheckMetadata: (HistoryMedia) -> Unit = {},
    onOpen: (Int) -> Unit
) {
    val status = item.displayStatus
    val accent = when (status) {
        "SUCCESS" -> HistoryNeonGreen
        "CANCELLED", "FAILED", "STOPPED" -> HistoryRed
        "PROCESSING" -> Color.White
        else -> HistoryMuted
    }
    val processing = status == "PROCESSING"
    val transition = rememberInfiniteTransition(label = "bulk-card")
    val glow by transition.animateFloat(
        initialValue = 0.2f, targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow"
    )
    val done = item.media.size
    val target = item.bulkTarget.coerceAtLeast(done)
    val pending = if (processing) (target - done).coerceAtLeast(0) else 0
    Card(
        colors = CardDefaults.cardColors(containerColor = HistoryPanel),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, accent.copy(alpha = if (processing) glow else 0.45f), RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#$number", color = HistoryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.size(6.dp))
                Text(
                    "BULK FLOW", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                    modifier = Modifier.background(HistoryAccent.copy(alpha = 0.25f), RoundedCornerShape(5.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Spacer(Modifier.weight(1f))
                HistoryStatusPill(status)
            }
            Text(item.prompt.ifBlank { "Tanpa prompt" }, color = Color.White, fontSize = 12.sp, maxLines = 3)
            Text(
                "$done / $target hasil • ${item.bulkBatchesDone}/${item.bulkBatches} batch" +
                    (if (item.bulkBatchesFailed > 0) " • ${item.bulkBatchesFailed} gagal" else "") +
                    (if (item.bulkAccounts > 0) " • ${item.bulkAccounts} akun" else ""),
                color = accent.copy(alpha = 0.9f), fontSize = 10.sp, fontWeight = FontWeight.Bold
            )
            if (target > 0) {
                val fraction = (done.toFloat() / target).coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().height(4.dp)
                        .background(Color(0xFF24242B), RoundedCornerShape(50))
                ) {
                    Box(
                        Modifier.fillMaxWidth(fraction).height(4.dp)
                            .background(
                                if (processing) Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.White))
                                else Brush.horizontalGradient(listOf(accent, accent)),
                                RoundedCornerShape(50)
                            )
                    )
                }
            }
            HistoryParamsLine(item)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.createdAt.replace("T", " ").take(19), color = HistoryMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                HistoryActionButtons(onCopy = onCopy, onUse = onUse)
            }
            if (item.media.isNotEmpty() || pending > 0) {
                HistoryMediaGrid(item.media, pending, onCheckMetadata, onOpen)
            } else if (processing) {
                Text("Menunggu hasil pertama dari akun Google Flow…", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
            }
            if (item.expired) {
                Text("File hasil sudah dihapus otomatis setelah 24 jam.", color = HistoryMuted, fontSize = 10.sp)
            }
        }
    }
}

/** Ringkasan parameter generate: model • rasio • resolusi • durasi • output. */
@Composable
private fun HistoryParamsLine(item: HistoryEntry) {
    val parts = listOfNotNull(
        item.model.takeIf { it.isNotBlank() },
        when (item.videoMode) { "frames" -> "Frame Awal–Akhir"; "ingredients" -> "Material"; else -> null },
        item.ratio.takeIf { it.isNotBlank() },
        item.resolution.takeIf { it.isNotBlank() },
        item.duration.takeIf { it > 0 }?.let { "${it}s" },
        "x${item.output}".takeIf { item.model.isNotBlank() },
        item.referenceNames.size.takeIf { it > 0 }?.let { "$it referensi" }
    )
    if (parts.isNotEmpty()) {
        Text(parts.joinToString(" • "), color = HistoryMuted, fontSize = 9.sp, maxLines = 2)
    }
}

/** Tombol COPY (salin prompt) dan USE (pakai ulang di halaman Generate).
 *  USE disembunyikan untuk entri MaxAdz (tidak lewat halaman Generate Flow). */
@Composable
private fun HistoryActionButtons(onCopy: () -> Unit, onUse: (() -> Unit)?) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(onClick = onCopy, color = Color(0xFF26262E), shape = RoundedCornerShape(7.dp)) {
            Text(
                "COPY", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
        if (onUse != null) {
            Surface(onClick = onUse, color = HistoryAccent, shape = RoundedCornerShape(7.dp)) {
                Text(
                    "USE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp)
                )
            }
        }
    }
}

private const val AUTO_REFRESH_MS = 10_000L

/** Saklar auto refresh 10 detik: hijau berdenyut saat ON, abu-abu saat OFF. */
@Composable
private fun HistoryAutoRefreshToggle(on: Boolean, onToggle: () -> Unit) {
    val green = Color(0xFF39FF88)
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "auto-refresh")
    val pulse = transition.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900),
            androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "pulse"
    )
    Surface(
        onClick = onToggle,
        color = if (on) green.copy(alpha = 0.12f) else HistoryPanel,
        shape = RoundedCornerShape(999.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (on) green.copy(alpha = 0.6f) else Color(0xFF34343C))
    ) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.Canvas(Modifier.size(7.dp)) {
                drawCircle(
                    color = if (on) green.copy(alpha = 0.4f + 0.6f * pulse.value) else Color(0xFF5A5A63)
                )
            }
            Spacer(Modifier.size(5.dp))
            Text(
                "AUTO 10s " + if (on) "ON" else "OFF",
                color = if (on) green else HistoryMuted,
                fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp
            )
        }
    }
}

/**
 * Kartu riwayat Freebeat Music: sampul, judul, model, pemutar play/pause + unduh.
 * Baris yang masih diproses dipantau langsung lewat Freebeat (status), dan URL
 * audio yang kedaluwarsa bisa diperbarui (refresh).
 */
@Composable
private fun MusicHistoryCard(item: HistoryEntry, number: Int, onCopy: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var live by remember(item.id) { mutableStateOf<com.flowgen.ai.account.FreebeatMusic?>(null) }
    var refreshing by remember(item.id) { mutableStateOf(false) }
    val rawStatus = (live?.status ?: item.status).lowercase()
    val processing = rawStatus == "processing" || rawStatus == "queued"
    val display = when {
        live == null -> item.displayStatus
        processing -> "PROCESSING"
        rawStatus == "success" -> "SUCCESS"
        rawStatus == "cancelled" -> "CANCELLED"
        rawStatus == "expired" -> "EXPIRED"
        else -> "FAILED"
    }
    // Pantau baris yang masih diproses (juga yang "terhenti" karena aplikasi ditutup).
    LaunchedEffect(item.id, processing) {
        if (!processing) return@LaunchedEffect
        var failures = 0
        while (failures < 6) {
            runCatching { com.flowgen.ai.account.FreebeatRepository.status(item.id) }
                .onSuccess { live = it; failures = 0; if (it.done) return@LaunchedEffect }
                .onFailure { failures++ }
            kotlinx.coroutines.delay(6_000L)
        }
    }
    val urls = live?.audioUrls?.takeIf { it.isNotEmpty() } ?: item.resultUrls
    val title = live?.title?.ifBlank { null } ?: item.musicTitle
    val cover = live?.coverUrl?.ifBlank { null } ?: item.musicCover
    val model = live?.modelName?.ifBlank { null } ?: item.model
    val duration = live?.durationMs?.takeIf { it > 0 } ?: item.musicDurationMs
    val errorText = live?.error?.ifBlank { null } ?: item.musicError

    Card(
        colors = CardDefaults.cardColors(containerColor = HistoryPanel),
        shape = RoundedCornerShape(13.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("#$number", color = FreebeatPink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.size(6.dp))
                Text("FREEBEAT", color = FreebeatCyan, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                Spacer(Modifier.weight(1f))
                HistoryStatusPill(display)
            }
            Text(item.prompt.ifBlank { "Tanpa prompt" }, color = Color.White, fontSize = 12.sp, maxLines = 3)
            if (item.musicLyrics.isNotBlank()) {
                Text(
                    "LIRIK TERKIRIM · ${item.musicLyrics.length} KARAKTER",
                    color = FreebeatCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp
                )
                Text(
                    item.musicLyrics,
                    color = HistoryMuted, fontSize = 10.sp, lineHeight = 13.sp,
                    maxLines = 6, overflow = TextOverflow.Ellipsis
                )
            }
            val parts = listOfNotNull(
                model.takeIf { it.isNotBlank() },
                if (item.musicInstrumental) "Instrumental" else "Vokal",
                duration.takeIf { it > 0 }?.let { formatTime(it) }
            )
            Text(parts.joinToString(" • "), color = HistoryMuted, fontSize = 9.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.createdAt.replace("T", " ").take(19), color = HistoryMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                if (rawStatus == "success") {
                    Surface(
                        onClick = {
                            if (!refreshing) scope.launch {
                                refreshing = true
                                runCatching { com.flowgen.ai.account.FreebeatRepository.refresh(item.id) }
                                    .onSuccess {
                                        live = it
                                        android.widget.Toast.makeText(context, "URL audio diperbarui.", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    .onFailure {
                                        android.widget.Toast.makeText(context, it.message ?: "Gagal memperbarui URL.", android.widget.Toast.LENGTH_LONG).show()
                                    }
                                refreshing = false
                            }
                        },
                        color = Color(0xFF26262E), shape = RoundedCornerShape(7.dp)
                    ) {
                        Text(
                            if (refreshing) "MEMPERBARUI…" else "REFRESH URL", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(Modifier.size(5.dp))
                }
                Surface(onClick = onCopy, color = Color(0xFF26262E), shape = RoundedCornerShape(7.dp)) {
                    Text(
                        "COPY", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
            when {
                rawStatus == "success" && urls.isNotEmpty() -> urls.forEachIndexed { i, url ->
                    androidx.compose.runtime.key(url) {
                        MusicPlayerCard(
                            key = item.id + "#" + i,
                            url = url,
                            title = title.ifBlank { "Freebeat Music" } + if (urls.size > 1) " (${i + 1})" else "",
                            subtitle = model.ifBlank { "Freebeat" },
                            coverUrl = cover,
                            durationHintMs = duration,
                            onRefreshUrl = {
                                val fresh = com.flowgen.ai.account.FreebeatRepository.refresh(item.id)
                                live = fresh
                                fresh.audioUrls.getOrNull(i)
                            }
                        )
                    }
                }
                processing -> Row(
                    Modifier.fillMaxWidth().background(Color(0xFF1C1626), RoundedCornerShape(10.dp)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MusicCover(cover, spinning = true, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Musik sedang dibuat Freebeat…", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        MusicEqualizer(active = true, modifier = Modifier.fillMaxWidth().height(14.dp), bars = 22, color = FreebeatCyan)
                    }
                }
                rawStatus != "success" && errorText.isNotBlank() ->
                    Text(errorText, color = HistoryRed, fontSize = 10.sp, maxLines = 3)
            }
        }
    }
}
