package com.flowgen.ai

import android.net.Uri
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
import kotlinx.coroutines.Dispatchers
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
    val expired: Boolean = false
)

private data class HistoryPage(
    val items: List<HistoryEntry>,
    val total: Int
)

private object GenerationHistoryRepository {
    private val http by lazy { HttpClient(Android) }

    suspend fun load(category: String, page: Int, pageSize: Int): HistoryPage = withContext(Dispatchers.IO) {
        val token = AuthRepository.currentAccessToken()
            ?: error("Sesi login berakhir. Silakan login kembali.")
        val userId = AuthRepository.currentUserId()
            ?: error("ID pengguna tidak ditemukan. Silakan login kembali.")
        check(AuthRepository.isConfigured()) { "Konfigurasi Supabase belum tersedia." }

        val offset = (page - 1) * pageSize
        val base = BuildConfig.SUPABASE_URL.trimEnd('/')
        val query = "select=id,generation_type,prompt,status,result_urls,metadata,created_at" +
            "&user_id=eq.${Uri.encode(userId)}" +
            "&generation_type=eq.${Uri.encode(category)}" +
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
        // Stored links are 24 h signed URLs — create fresh ones from the storage
        // paths (one batch request) so thumbnails keep working.
        val signed = runCatching {
            signPaths(base, token, raws.filterNot { it.expired }.flatMap { it.paths })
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
            HistoryEntry(
                id = item.optString("id"),
                type = type,
                prompt = item.optString("prompt"),
                status = item.optString("status", "queued"),
                createdAt = item.optString("created_at"),
                resultUrls = raw.links,
                media = media,
                expired = raw.expired
            )
        }
        HistoryPage(entries, total)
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
fun GenerationHistoryScreen(padding: androidx.compose.foundation.layout.PaddingValues) {
    var category by remember { mutableStateOf("image") }
    var pageSize by remember { mutableIntStateOf(50) }
    var page by remember { mutableIntStateOf(1) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Pair<HistoryEntry, Int>?>(null) }

    preview?.let { (entry, start) ->
        HistoryPreviewDialog(
            items = entry.media,
            startIndex = start,
            title = entry.prompt,
            onDismiss = { preview = null }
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
                itemsIndexed(entries, key = { _, item -> item.id }) { index, item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = HistoryPanel),
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("#${offsetLabel(page, pageSize, index)}", color = HistoryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                val statusText = if (item.status.equals("expired", true)) "EXPIRED" else item.status.uppercase()
                                Text(statusText, color = if (statusText == "EXPIRED") HistoryMuted else HistoryAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(item.prompt.ifBlank { "Tanpa prompt" }, color = Color.White, fontSize = 12.sp, maxLines = 3)
                            Text(item.createdAt.replace("T", " ").take(19), color = HistoryMuted, fontSize = 10.sp)
                            if (item.media.isNotEmpty()) {
                                item.media.chunked(4).forEachIndexed { rowIndex, row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEachIndexed { col, media ->
                                            HistoryThumbnail(media, Modifier.weight(1f)) {
                                                preview = item to (rowIndex * 4 + col)
                                            }
                                        }
                                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                                if (item.expired) {
                                    Text("File hasil sudah dihapus otomatis setelah 24 jam.", color = HistoryMuted, fontSize = 10.sp)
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
