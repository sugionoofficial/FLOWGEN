package com.flowgen.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.account.AdminUserAccount
import com.flowgen.ai.account.AdminUserRepository
import com.flowgen.ai.account.DashboardAccountStats
import com.flowgen.ai.account.DashboardRepository
import com.flowgen.ai.account.DashboardVideo
import com.flowgen.ai.account.SubscriptionAdminRepository
import com.flowgen.ai.account.SubscriptionPlan
import com.flowgen.ai.auth.AuthRepository

private val AdminBg = Color(0xFF09090B)
private val AdminPanel = Color(0xFF17171C)
private val AdminPanelAlt = Color(0xFF202027)
private val AdminAccent = Color(0xFFFF3038)
private val AdminMuted = Color(0xFF96969F)
private val AdminGood = Color(0xFF65D69A)
private val AdminWarn = Color(0xFFFFB454)

/** Admin Center child navigation sections. */
enum class AdminSection(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Dashboard("Dashboard", Icons.Default.Build),
    User("User", Icons.Default.Person),
    Langganan("Langganan", Icons.Default.VideoLibrary),
    Fitur("Fitur", Icons.Default.Info),
    Provider("Provider", Icons.Default.Cloud),
    TikTok("TikTok", Icons.Default.VideoLibrary),
    Mail("Mail", Icons.Default.Email),
    Inspek("Inspek", Icons.Default.BugReport)
}

// ---- Data model ----

data class AdminVideoItem(
    val key: String,
    val title: String,
    val category: String,
    val url: String
)

// ---- Admin Center entry ----

@Composable
fun AdminCenterScreen(
    padding: PaddingValues,
    onBack: () -> Unit,
    onSubscriptionChanged: () -> Unit
) {
    var section by remember { mutableStateOf(AdminSection.Dashboard) }

    Column(
        Modifier.fillMaxSize().background(AdminBg).padding(padding).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("ADMIN CENTER", color = AdminAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            TextButton(onClick = onBack) { Text("Kembali", color = Color.White) }
        }
        Text("Kelola workspace FLOWGEN", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)

        // Child navigation
        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            items(AdminSection.entries) { s ->
                val active = section == s
                Surface(
                    onClick = { section = s },
                    color = if (active) AdminAccent else AdminPanel,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.width(78.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(s.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(
                            s.label, color = Color.White, fontSize = 9.sp, maxLines = 1, softWrap = false,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        when (section) {
            AdminSection.Dashboard -> AdminDashboardSection(
                onSubscriptionChanged = onSubscriptionChanged
            )
            AdminSection.User -> AdminUserSection(onSubscriptionChanged = onSubscriptionChanged)
            AdminSection.Langganan -> Box(Modifier.weight(1f).fillMaxWidth()) {
                AdminSubscriptionHub(onSubscriptionChanged) { AdminLanggananSection() }
            }
            AdminSection.Fitur -> Box(Modifier.weight(1f)) { AdminFeatureSection() }
            AdminSection.Provider -> AdminProviderSection()
            AdminSection.TikTok -> Box(Modifier.weight(1f)) { AdminTikTokSection() }
            AdminSection.Mail -> AdminMailSection()
            AdminSection.Inspek -> AdminInspekSection()
        }
    }
}

// ---- Inspek section ----

/**
 * Alat inspeksi untuk Admin/Owner. Tombol kecil "Flow" membuka blok melayang
 * berisi saklar mode layar Google Flow: ON → generate menampilkan halaman
 * Google Flow (untuk melihat langsung di mana otomatisasi tersendat);
 * OFF → generate berjalan di balik layar seperti untuk role user.
 */
@Composable
private fun AdminInspekSection() {
    val context = LocalContext.current
    var flowVisible by remember { mutableStateOf(FlowInspectSettings.flowScreenVisible(context)) }
    var showFlowPopup by remember { mutableStateOf(false) }
    val density = LocalDensity.current

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Alat bantu inspeksi masalah generate.", color = AdminMuted, fontSize = 11.sp)
        Box {
            Surface(
                onClick = { showFlowPopup = !showFlowPopup },
                color = if (showFlowPopup) AdminAccent else AdminPanel,
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                    Text("Flow", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Box(
                        Modifier.size(7.dp).clip(CircleShape)
                            .background(if (flowVisible) AdminGood else AdminMuted)
                    )
                }
            }
            if (showFlowPopup) {
                Popup(
                    alignment = Alignment.TopStart,
                    offset = IntOffset(0, with(density) { 42.dp.roundToPx() }),
                    onDismissRequest = { showFlowPopup = false },
                    properties = PopupProperties(focusable = true)
                ) {
                    Surface(
                        color = AdminPanelAlt,
                        shape = RoundedCornerShape(12.dp),
                        shadowElevation = 10.dp,
                        modifier = Modifier.width(260.dp)
                            .border(1.dp, AdminAccent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("GOOGLE FLOW", color = AdminAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Mode layar Google Flow", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        if (flowVisible) "ON • halaman Flow terbuka saat generate" else "OFF • generate di balik layar",
                                        color = if (flowVisible) AdminGood else AdminMuted, fontSize = 10.sp
                                    )
                                }
                                Switch(
                                    checked = flowVisible,
                                    onCheckedChange = {
                                        flowVisible = it
                                        FlowInspectSettings.setFlowScreenVisible(context, it)
                                    }
                                )
                            }
                            Text(
                                "Hanya berlaku untuk akun Admin/Owner di perangkat ini. Nyalakan untuk melihat langsung " +
                                    "proses generate di Google Flow saat mencari penyebab masalah; matikan lagi setelah selesai.",
                                color = AdminMuted, fontSize = 9.sp, lineHeight = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---- Dashboard section ----

private val VideoCategories = listOf("vlog", "ugc", "motion", "drama", "produk")

@Composable
private fun AdminDashboardSection(onSubscriptionChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<List<DashboardAccountStats>>(emptyList()) }
    var videos by remember { mutableStateOf<List<DashboardVideo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var editingVideo by remember { mutableStateOf<DashboardVideo?>(null) }
    var addingCategory by remember { mutableStateOf<String?>(null) }
    var deletingVideo by remember { mutableStateOf<DashboardVideo?>(null) }
    var videoMessage by remember { mutableStateOf<String?>(null) }
    var videoError by remember { mutableStateOf<String?>(null) }
    var syncingStats by remember { mutableStateOf(false) }
    var statsMessage by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            loading = true
            error = null
            try {
                stats = DashboardRepository.loadAccountStats()
                videos = DashboardRepository.loadVideos()
            } catch (e: Exception) {
                error = e.message ?: "Gagal memuat dashboard."
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (loading) {
            Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AdminAccent)
            }
        } else if (error != null) {
            Card(colors = CardDefaults.cardColors(containerColor = AdminPanel), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Dashboard belum dapat dimuat", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                    Text(error.orEmpty(), color = AdminMuted, fontSize = 12.sp)
                    TextButton(onClick = { reload() }) { Text("Coba lagi", color = AdminAccent) }
                }
            }
        } else {
            AccountProgressCarousel(
                stats = stats,
                syncing = syncingStats,
                message = statsMessage,
                onSync = {
                    if (!syncingStats) scope.launch {
                        syncingStats = true
                        statsMessage = null
                        statsMessage = try {
                            val n = DashboardRepository.syncAccountStats()
                            stats = DashboardRepository.loadAccountStats()
                            onSubscriptionChanged()
                            "$n akun disinkronkan dengan riwayat generate."
                        } catch (e: Exception) {
                            "Sinkron gagal: " + (e.message ?: "coba lagi.")
                        }
                        syncingStats = false
                    }
                }
            )

            // Example videos per category
            Text("Contoh Video (dapat diedit admin/owner)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Upload video dari perangkat (maks 1 menit, ${DashboardRepository.VIDEO_MAX_MB} MB) atau tempel URL video.", color = AdminMuted, fontSize = 11.sp)
            videoError?.let { Text(it, color = AdminAccent, fontSize = 11.sp) }
            videoMessage?.let { Text(it, color = AdminGood, fontSize = 11.sp) }
            VideoCategories.forEach { category ->
                val items = videos.filter { it.category == category }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(category.uppercase(), color = AdminAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("${items.size}", color = AdminMuted, fontSize = 11.sp)
                        IconButton(onClick = { videoError = null; videoMessage = null; addingCategory = category }) {
                            Icon(Icons.Default.Add, contentDescription = "Tambah", tint = AdminAccent)
                        }
                    }
                    if (items.isEmpty()) {
                        Text("Belum ada contoh video untuk kategori ini.", color = AdminMuted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
                    } else {
                        items.forEach { item ->
                            VideoRow(
                                item = AdminVideoItem(item.id, item.title, item.category, item.url),
                                onEdit = { videoError = null; videoMessage = null; editingVideo = item },
                                onDelete = { videoError = null; videoMessage = null; deletingVideo = item }
                            )
                        }
                    }
                }
            }
        }
    }

    addingCategory?.let { category ->
        VideoEditDialog(
            title = "Tambah contoh video",
            initial = null,
            defaultCategory = category,
            categories = VideoCategories,
            onSaved = { saved ->
                videos = videos + saved
                videoMessage = "Contoh video \"${saved.title.ifBlank { "Tanpa judul" }}\" ditambahkan."
                addingCategory = null
            },
            onDismiss = { addingCategory = null }
        )
    }

    editingVideo?.let { item ->
        VideoEditDialog(
            title = "Edit contoh video",
            initial = item,
            defaultCategory = item.category,
            categories = VideoCategories,
            onSaved = { saved ->
                videos = videos.map { if (it.id == saved.id) saved else it }
                videoMessage = "Contoh video \"${saved.title.ifBlank { "Tanpa judul" }}\" diperbarui."
                editingVideo = null
            },
            onDismiss = { editingVideo = null }
        )
    }

    deletingVideo?.let { item ->
        var deleting by remember(item.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!deleting) deletingVideo = null },
            containerColor = AdminPanel,
            title = { Text("Hapus contoh video?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "\"${item.title.ifBlank { "Tanpa judul" }}\" akan dihapus dari Dashboard" +
                        if (DashboardRepository.isUploadedVideo(item.url)) " beserta file videonya." else ".",
                    color = AdminMuted, fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(enabled = !deleting, onClick = {
                    deleting = true
                    scope.launch {
                        try {
                            DashboardRepository.deleteVideo(item.id, item.url)
                            videos = videos.filterNot { it.id == item.id }
                            videoMessage = "Contoh video dihapus."
                        } catch (e: Exception) {
                            videoError = e.message ?: "Gagal menghapus video."
                        }
                        deleting = false
                        deletingVideo = null
                    }
                }) { Text(if (deleting) "Menghapus…" else "Hapus", color = AdminAccent) }
            },
            dismissButton = { TextButton(enabled = !deleting, onClick = { deletingVideo = null }) { Text("Batal", color = AdminMuted) } }
        )
    }
}

/**
 * Progres akun dalam carousel horizontal (geser kiri/kanan) agar daftar akun
 * tidak memanjang ke bawah. Angka dihitung otomatis oleh database dari
 * generation_history (trigger) — tidak lagi diisi manual.
 */
@Composable
private fun AccountProgressCarousel(
    stats: List<DashboardAccountStats>,
    syncing: Boolean,
    message: String?,
    onSync: () -> Unit
) {
    val listState = rememberLazyListState()
    val snap = rememberSnapFlingBehavior(lazyListState = listState)
    val current by remember(stats.size) {
        derivedStateOf {
            if (stats.size > 1 && !listState.canScrollForward) stats.size - 1 else listState.firstVisibleItemIndex
        }
    }
    val totalAll = stats.sumOf { it.total }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("PROGRES AKUN", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                Text(
                    "${stats.size} akun · $totalAll hasil · sinkron otomatis dari riwayat",
                    color = AdminMuted, fontSize = 10.sp
                )
            }
            Surface(
                color = AdminPanelAlt,
                shape = RoundedCornerShape(50),
                modifier = Modifier.height(26.dp).clip(RoundedCornerShape(50)).clickable(enabled = !syncing, onClick = onSync)
            ) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (syncing) {
                        CircularProgressIndicator(color = AdminAccent, strokeWidth = 1.5.dp, modifier = Modifier.size(11.dp))
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = AdminAccent, modifier = Modifier.size(13.dp))
                    }
                    Text(if (syncing) "Sinkron…" else "Sinkron", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        message?.let {
            Text(it, color = if (it.startsWith("Sinkron gagal")) AdminAccent else AdminGood, fontSize = 10.sp)
        }
        if (stats.isEmpty()) {
            Text("Belum ada data akun dashboard.", color = AdminMuted, fontSize = 11.sp)
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Satu akun hampir selebar layar; kartu berikutnya sedikit terlihat
            // sebagai petunjuk bisa digeser.
            val cardWidth = if (stats.size == 1) maxWidth else maxWidth * 0.86f
            LazyRow(
                state = listState,
                flingBehavior = snap,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(stats, key = { it.userId }) { account ->
                    AccountProgressCard(account, totalAll, Modifier.width(cardWidth))
                }
            }
        }
        if (stats.size > 1) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                stats.forEachIndexed { index, _ ->
                    val active = index == current
                    Box(
                        Modifier
                            .padding(horizontal = 2.dp)
                            .size(width = if (active) 14.dp else 5.dp, height = 5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) AdminAccent else AdminPanelAlt)
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text("${(current + 1).coerceAtMost(stats.size)}/${stats.size}", color = AdminMuted, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun AccountProgressCard(account: DashboardAccountStats, totalAll: Int, modifier: Modifier = Modifier) {
    val total = account.total
    val share = if (totalAll > 0) total.toFloat() / totalAll else 0f
    Card(colors = CardDefaults.cardColors(containerColor = AdminPanel), shape = RoundedCornerShape(14.dp), modifier = modifier) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(AdminPanelAlt),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        account.displayName.ifBlank { account.email }.take(1).uppercase().ifBlank { "?" },
                        color = AdminAccent, fontSize = 12.sp, fontWeight = FontWeight.Black
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(account.displayName.ifBlank { "Akun" }, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(account.email, color = AdminMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(total.toString(), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
                    Text("total hasil", color = AdminMuted, fontSize = 9.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatBlock("Gambar", account.imageCount, Icons.Default.Collections, modifier = Modifier.weight(1f))
                StatBlock("Video", account.videoCount, Icons.Default.VideoLibrary, modifier = Modifier.weight(1f))
                StatBlock("Music", account.musicCount, Icons.Default.PlayArrow, modifier = Modifier.weight(1f))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    Text("Kontribusi", color = AdminMuted, fontSize = 9.sp, modifier = Modifier.weight(1f))
                    Text("${(share * 100).toInt()}%", color = AdminMuted, fontSize = 9.sp)
                }
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(AdminPanelAlt)) {
                    if (share > 0f) {
                        Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).height(4.dp).clip(RoundedCornerShape(50)).background(AdminAccent))
                    }
                }
                formatStatsUpdated(account.updatedAt)?.let {
                    Text("Diperbarui $it", color = AdminMuted, fontSize = 9.sp)
                }
            }
        }
    }
}

private fun formatStatsUpdated(iso: String): String? = runCatching {
    if (iso.isBlank()) return null
    val instant = java.time.OffsetDateTime.parse(iso.replace(" ", "T").let { if (it.matches(Regex(".*[+-]\\d{2}$"))) "$it:00" else it }).toInstant()
    java.time.format.DateTimeFormatter.ofPattern("dd MMM HH:mm", java.util.Locale("id", "ID"))
        .withZone(java.time.ZoneId.systemDefault())
        .format(instant)
}.getOrNull()

@Composable
private fun StatBlock(label: String, value: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(
        color = AdminPanelAlt,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Column(Modifier.padding(vertical = 7.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Icon(icon, contentDescription = null, tint = AdminAccent, modifier = Modifier.size(14.dp))
            Text(value.toString(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
            Text(label, color = AdminMuted, fontSize = 9.sp)
        }
    }
}

@Composable
private fun VideoRow(item: AdminVideoItem, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = AdminPanel),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title.ifBlank { "Tanpa judul" }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val uploaded = DashboardRepository.isUploadedVideo(item.url)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(5.dp))
                            .background((if (uploaded) AdminGood else if (item.url.isBlank()) AdminWarn else AdminMuted).copy(alpha = 0.18f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            if (uploaded) "UPLOAD" else if (item.url.isBlank()) "BELUM ADA VIDEO" else "URL",
                            color = if (uploaded) AdminGood else if (item.url.isBlank()) AdminWarn else Color.White,
                            fontSize = 8.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    if (!uploaded && item.url.isNotBlank()) {
                        Text(item.url, color = AdminMuted, fontSize = 10.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AdminAccent) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = AdminWarn) }
        }
    }
}

/** Batas durasi upload contoh video: 1 menit (toleransi 0,5 detik untuk pembulatan container). */
private const val VIDEO_MAX_DURATION_MS = 60_000L
private const val VIDEO_DURATION_TOLERANCE_MS = 500L
private val VideoAllowedMimes = setOf("video/mp4", "video/webm", "video/quicktime", "video/3gpp", "video/x-matroska")

private data class PickedVideo(
    val uri: android.net.Uri,
    val name: String,
    val size: Long,
    val mime: String,
    val durationMs: Long,
    val thumb: androidx.compose.ui.graphics.ImageBitmap?
)

private fun formatVideoDuration(ms: Long): String {
    val totalSec = (ms + 500) / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

private fun formatVideoSize(bytes: Long): String = when {
    bytes <= 0 -> "-"
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

/** Baca info video yang dipilih + validasi (format, ukuran ≤350 MB, durasi ≤1 menit). */
private fun inspectPickedVideo(context: android.content.Context, uri: android.net.Uri): Result<PickedVideo> = runCatching {
    var name = ""
    var size = -1L
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)
        ?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni).orEmpty()
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
    if (size < 0) size = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
    if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "video"
    var mime = context.contentResolver.getType(uri).orEmpty().lowercase()
    if (mime.isBlank() || mime == "application/octet-stream") {
        mime = when (name.substringAfterLast('.', "").lowercase()) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "3gp" -> "video/3gpp"
            "mkv" -> "video/x-matroska"
            else -> mime
        }
    }
    if (mime !in VideoAllowedMimes) error("Format video belum didukung. Gunakan MP4, WebM, MOV, 3GP, atau MKV.")
    if (size == 0L) error("File video kosong.")
    if (size > DashboardRepository.VIDEO_MAX_BYTES) error("Ukuran video ${formatVideoSize(size)} melebihi batas ${DashboardRepository.VIDEO_MAX_MB} MB.")

    val retriever = android.media.MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            ?: error("Durasi video tidak dapat dibaca. Pastikan file adalah video yang valid.")
        if (duration > VIDEO_MAX_DURATION_MS + VIDEO_DURATION_TOLERANCE_MS) {
            error("Durasi video ${formatVideoDuration(duration)} melebihi batas maksimal 1 menit. Potong video terlebih dahulu.")
        }
        val frame = runCatching { retriever.getFrameAtTime(minOf(1_000_000L, duration * 500L)) }.getOrNull()
        val thumb = frame?.let {
            val scale = minOf(1f, 480f / maxOf(it.width, it.height))
            (if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(it, (it.width * scale).toInt().coerceAtLeast(1), (it.height * scale).toInt().coerceAtLeast(1), true) else it)
                .asImageBitmap()
        }
        PickedVideo(uri, name, size, mime, duration, thumb)
    } finally {
        runCatching { retriever.release() }
    }
}

@Composable
private fun VideoEditDialog(
    title: String,
    initial: DashboardVideo?,
    defaultCategory: String,
    categories: List<String>,
    onSaved: (DashboardVideo) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = initial?.id ?: "new"
    var fieldTitle by remember(key) { mutableStateOf(initial?.title.orEmpty()) }
    var fieldCat by remember(key) { mutableStateOf(initial?.category?.takeIf { it in categories } ?: defaultCategory) }
    var fieldUrl by remember(key) { mutableStateOf(initial?.url?.takeUnless { DashboardRepository.isUploadedVideo(it) }.orEmpty()) }
    var picked by remember(key) { mutableStateOf<PickedVideo?>(null) }
    var checking by remember(key) { mutableStateOf(false) }
    var saving by remember(key) { mutableStateOf(false) }
    var uploadProgress by remember(key) { mutableStateOf(0f) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    val existingUploaded = initial?.url?.takeIf { DashboardRepository.isUploadedVideo(it) }
    var keepExistingUpload by remember(key) { mutableStateOf(existingUploaded != null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        checking = true
        error = null
        scope.launch {
            val res = withContext(Dispatchers.IO) { inspectPickedVideo(context, uri) }
            checking = false
            res.onSuccess {
                picked = it
                keepExistingUpload = false
                fieldUrl = ""
                if (fieldTitle.isBlank()) fieldTitle = it.name.substringBeforeLast('.').replace(Regex("[_-]+"), " ").trim().take(80)
            }.onFailure { error = it.message ?: "Video tidak valid." }
        }
    }

    fun save() {
        val video = picked
        val url = fieldUrl.trim()
        if (video == null && !keepExistingUpload && url.isBlank()) {
            error = "Pilih video untuk diunggah atau isi URL video."
            return
        }
        if (video == null && !keepExistingUpload && !(url.startsWith("https://") || url.startsWith("http://"))) {
            error = "URL video harus diawali https://"
            return
        }
        saving = true
        error = null
        uploadProgress = 0f
        scope.launch {
            var uploadedUrl: String? = null
            try {
                val finalUrl = when {
                    video != null -> DashboardRepository.uploadVideo(context, video.uri, video.mime, video.size) { p ->
                        scope.launch(Dispatchers.Main) { uploadProgress = p }
                    }.also { uploadedUrl = it }
                    keepExistingUpload && existingUploaded != null -> existingUploaded
                    else -> url
                }
                val data = DashboardVideo(
                    id = initial?.id.orEmpty(),
                    title = fieldTitle.trim(),
                    category = fieldCat,
                    url = finalUrl
                )
                val saved = if (initial == null) {
                    DashboardRepository.insertVideo(data)
                } else {
                    DashboardRepository.updateVideo(data)
                    data
                }
                // Video unggahan lama diganti → hapus file lamanya dari storage.
                if (existingUploaded != null && existingUploaded != finalUrl) {
                    DashboardRepository.deleteUploadedVideo(existingUploaded)
                }
                saving = false
                onSaved(saved)
            } catch (e: Exception) {
                // Upload berhasil tetapi simpan data gagal → bersihkan file yatim.
                uploadedUrl?.let { DashboardRepository.deleteUploadedVideo(it) }
                saving = false
                error = e.message ?: "Gagal menyimpan contoh video."
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving && !checking) onDismiss() },
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        containerColor = AdminPanel,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = fieldTitle, onValueChange = { fieldTitle = it.take(120) },
                    label = { Text("Judul") }, singleLine = true, enabled = !saving,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Kategori", color = AdminMuted, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    categories.forEach { c ->
                        val active = fieldCat == c
                        Surface(
                            onClick = { if (!saving) fieldCat = c },
                            color = if (active) AdminAccent else AdminPanelAlt,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).height(28.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(c.uppercase(), color = Color.White, fontSize = 9.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                            }
                        }
                    }
                }

                Text("Video (maks 1 menit · ${DashboardRepository.VIDEO_MAX_MB} MB · MP4/WebM/MOV)", color = AdminMuted, fontSize = 11.sp)
                val video = picked
                if (video != null || (keepExistingUpload && existingUploaded != null)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AdminPanelAlt).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.width(72.dp).height(48.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            val thumb = video?.thumb
                            if (thumb != null) {
                                androidx.compose.foundation.Image(thumb, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Default.PlayArrow, null, tint = AdminAccent, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (video != null) {
                                Text(video.name, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text("${formatVideoDuration(video.durationMs)} · ${formatVideoSize(video.size)}", color = AdminGood, fontSize = 10.sp)
                                Text("Siap diunggah", color = AdminMuted, fontSize = 9.sp)
                            } else {
                                Text("Video unggahan saat ini", color = Color.White, fontSize = 11.sp)
                                Text("Tetap dipakai bila tidak diganti", color = AdminMuted, fontSize = 9.sp)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { runCatching { picker.launch(arrayOf("video/*")) }.onFailure { error = "Tidak dapat membuka pemilih file." } },
                        enabled = !saving && !checking,
                        colors = ButtonDefaults.buttonColors(containerColor = AdminAccent),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        if (checking) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                        else Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                checking -> "Memeriksa video…"
                                video != null || (keepExistingUpload && existingUploaded != null) -> "Ganti Video"
                                else -> "Upload Video"
                            },
                            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    if (video != null && !saving) {
                        TextButton(onClick = { picked = null; keepExistingUpload = existingUploaded != null }) {
                            Text("Batalkan", color = AdminMuted, fontSize = 11.sp)
                        }
                    }
                }

                if (video == null && !(keepExistingUpload && existingUploaded != null)) {
                    OutlinedTextField(
                        value = fieldUrl, onValueChange = { fieldUrl = it.trim() },
                        label = { Text("atau URL video (opsional)") }, singleLine = true, enabled = !saving,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (keepExistingUpload && existingUploaded != null && video == null && !saving) {
                    TextButton(onClick = { keepExistingUpload = false }) {
                        Text("Pakai URL video sebagai gantinya", color = AdminMuted, fontSize = 11.sp)
                    }
                }

                if (saving) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { if (video != null) uploadProgress else 1f },
                        color = AdminAccent, trackColor = AdminPanelAlt,
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        if (video != null && uploadProgress < 1f) "Mengunggah video… ${(uploadProgress * 100).toInt()}%" else "Menyimpan…",
                        color = AdminMuted, fontSize = 10.sp
                    )
                }
                error?.let { Text(it, color = AdminAccent, fontSize = 11.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && !checking, onClick = { save() }) {
                Text(if (saving) "Menyimpan…" else "Simpan", color = AdminAccent)
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Batal", color = AdminMuted) }
        }
    )
}

// ---- User section ----

@Composable
private fun AdminUserSection(onSubscriptionChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var users by remember { mutableStateOf<List<AdminUserAccount>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<AdminUserAccount?>(null) }
    var subscriptionTarget by remember { mutableStateOf<AdminUserAccount?>(null) }

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            runCatching { AdminUserRepository.loadUsers() }
                .onSuccess { users = it }
                .onFailure { error = it.message ?: "Gagal memuat daftar user." }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    fun applyStatus(user: AdminUserAccount, status: String, label: String) {
        if (user.userStatus == status) return
        scope.launch {
            busy = true
            message = null
            runCatching { AdminUserRepository.setUserStatus(user.userId, status) }
                .onSuccess {
                    users = users.map { if (it.userId == user.userId) it.copy(userStatus = status) else it }
                    message = "User ${user.email} diubah menjadi $label."
                }
                .onFailure { message = it.message ?: "Gagal mengubah status user." }
            busy = false
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Kelola User", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { refresh() }, enabled = !loading) { Text("Muat ulang", color = AdminAccent) }
        }
        Text("Edit, suspend, banned, hapus user, kelola role, dan kelola langganan.", color = AdminMuted, fontSize = 11.sp)
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Cari nama atau email user") }
        )
        if (loading) {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AdminAccent)
            }
        } else if (error != null) {
            Text(error.orEmpty(), color = AdminWarn, fontSize = 12.sp)
        } else {
            val filtered = users.filter {
                "${it.email} ${it.displayName}".contains(search, ignoreCase = true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Total user: ${users.size}", color = AdminMuted, fontSize = 11.sp)
                Text(
                    "Aktif: ${users.count { it.userStatus == "active" }} • Suspended: ${users.count { it.userStatus == "suspended" }} • Banned: ${users.count { it.userStatus == "banned" }}",
                    color = AdminMuted, fontSize = 11.sp
                )
            }
            if (filtered.isEmpty()) {
                Text("Tidak ada user yang cocok dengan pencarian.", color = AdminMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.userId }) { user ->
                    UserRow(
                        user = user,
                        onEdit = { editing = user },
                        onDelete = { applyStatus(user, "deleted", "dihapus") },
                        onBan = { applyStatus(user, "banned", "banned") },
                        onSuspend = { applyStatus(user, "suspended", "suspended") },
                        onActivate = { applyStatus(user, "active", "aktif") },
                        onManageSubscription = { subscriptionTarget = user }
                    )
                }
            }
        }
        message?.let { Text(it, color = AdminGood, fontSize = 11.sp) }
    }

    editing?.let { user ->
        UserEditDialog(
            title = "Edit user",
            initial = user,
            onConfirm = { updated ->
                scope.launch {
                    busy = true
                    message = null
                    runCatching { AdminUserRepository.updateUser(user.userId, updated.displayName, updated.role) }
                        .onSuccess {
                            users = users.map { if (it.userId == user.userId) it.copy(displayName = updated.displayName, role = updated.role) else it }
                            message = "User ${user.email} berhasil diperbarui."
                        }
                        .onFailure { message = it.message ?: "Gagal memperbarui user." }
                    busy = false
                }
                editing = null
            },
            onDismiss = { editing = null }
        )
    }

    subscriptionTarget?.let { user ->
        UserSubscriptionDialog(
            account = user,
            onConfirm = { status, days, planId ->
                scope.launch {
                    busy = true
                    message = null
                    runCatching { SubscriptionAdminRepository.updateSubscription(user.userId, status, days, planId) }
                        .onSuccess {
                            message = "Langganan ${user.email} berhasil diperbarui."
                            refresh()
                            onSubscriptionChanged()
                        }
                        .onFailure { message = it.message ?: "Gagal memperbarui langganan." }
                    busy = false
                }
                subscriptionTarget = null
            },
            onDismiss = { subscriptionTarget = null }
        )
    }
}

@Composable
private fun UserRow(
    user: AdminUserAccount,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onBan: () -> Unit,
    onSuspend: () -> Unit,
    onActivate: () -> Unit,
    onManageSubscription: () -> Unit
) {
    val statusColor = when (user.userStatus) {
        "active" -> AdminGood
        "banned" -> AdminWarn
        "suspended" -> AdminMuted
        else -> AdminMuted
    }
    val subColor = when {
        user.subscriptionStatus == "active" -> AdminGood
        user.subscriptionStatus == "none" -> AdminMuted
        else -> AdminWarn
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = AdminPanel),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).background(AdminAccent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(user.displayName.take(1).uppercase().ifBlank { "U" }, color = AdminAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(user.displayName.ifBlank { "User" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(user.email.ifBlank { "—" }, color = AdminMuted, fontSize = 11.sp, maxLines = 1)
                }
                Box(
                    Modifier.background(AdminPanelAlt, CircleShape).padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(user.role.uppercase(), color = AdminMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Status", color = AdminMuted, fontSize = 10.sp)
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.background(statusColor.copy(alpha = 0.16f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(user.userStatus.uppercase(), color = statusColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Text("Langganan", color = AdminMuted, fontSize = 10.sp)
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.background(subColor.copy(alpha = 0.16f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(user.subscriptionStatus.uppercase(), color = subColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text("${user.planName} • Berakhir: ${formatExpiry(user.expiresAt)}", color = AdminMuted, fontSize = 10.sp)
            // Tombol aksi ringkas satu baris (tidak memanjang ke bawah), jarak rapat.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (user.userStatus != "active") {
                    AdminMiniButton("Aktifkan", null, AdminGood, enabled = true, onClick = onActivate)
                }
                AdminMiniButton("Banned", Icons.Default.Block, AdminWarn, enabled = user.userStatus != "banned", onClick = onBan)
                AdminMiniButton("Suspend", Icons.Default.Pause, AdminMuted, enabled = user.userStatus != "suspended", onClick = onSuspend)
                Spacer(Modifier.weight(1f))
                AdminMiniIcon(Icons.Default.VideoLibrary, "Kelola langganan", AdminAccent, onManageSubscription)
                AdminMiniIcon(Icons.Default.Edit, "Edit", AdminAccent, onEdit)
                AdminMiniIcon(Icons.Default.Delete, "Hapus", AdminWarn, onDelete)
            }
        }
    }
}

/** Tombol aksi kecil berbingkai (tinggi tetap 28dp, teks satu baris). */
@Composable
private fun AdminMiniButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val c = if (enabled) color else color.copy(alpha = 0.35f)
    Row(
        Modifier.height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, c.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(label, color = c, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}

/** Tombol ikon kecil 30dp (jarak antar ikon rapat). */
@Composable
private fun AdminMiniIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun UserEditDialog(
    title: String,
    initial: AdminUserAccount,
    onConfirm: (AdminUserAccount) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initial.userId) { mutableStateOf(initial.displayName) }
    var role by remember(initial.userId) { mutableStateOf(initial.role) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AdminPanel,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(initial.email, color = AdminMuted, fontSize = 11.sp)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama tampil") }, singleLine = true)
                OutlinedTextField(value = role, onValueChange = { role = it }, label = { Text("Role (user/admin/owner)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(initial.copy(displayName = name, role = role))
            }) { Text("Simpan", color = AdminAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = AdminMuted) } }
    )
}

@Composable
private fun UserSubscriptionDialog(
    account: AdminUserAccount,
    onConfirm: (status: String, days: Int, planId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var status by remember(account.userId) {
        mutableStateOf(if (account.subscriptionStatus in setOf("active", "pending", "expired", "cancelled", "failed")) account.subscriptionStatus else "pending")
    }
    var days by remember(account.userId) { mutableStateOf("30") }
    var localError by remember(account.userId) { mutableStateOf<String?>(null) }
    var plans by remember(account.userId) { mutableStateOf<List<SubscriptionPlan>>(emptyList()) }
    var selectedPlanId by remember(account.userId) { mutableStateOf<String?>(null) }

    LaunchedEffect(account.userId) {
        plans = runCatching { DashboardRepository.loadPlans() }.getOrDefault(emptyList())
        val current = plans.firstOrNull {
            it.name.equals(account.planName, ignoreCase = true) ||
                it.code.equals(account.planName, ignoreCase = true)
        }
        selectedPlanId = current?.id ?: plans.firstOrNull()?.id ?: null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AdminPanel,
        title = { Text("Kelola langganan", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(account.email, color = AdminMuted, fontSize = 12.sp)
                Text("Status langganan", color = Color.White, fontWeight = FontWeight.SemiBold)
                listOf("active", "pending", "expired", "cancelled", "failed").forEach { option ->
                    TextButton(onClick = { status = option }) {
                        Text(if (status == option) "● ${option.uppercase()}" else option.uppercase(), color = if (status == option) AdminAccent else AdminMuted)
                    }
                }
                Text("Paket langganan", color = Color.White, fontWeight = FontWeight.SemiBold)
                if (plans.isEmpty()) {
                    Text("Tidak ada paket yang tersedia.", color = AdminMuted, fontSize = 11.sp)
                } else {
                    plans.forEach { plan ->
                        val selected = selectedPlanId == plan.id
                        Surface(
                            onClick = { selectedPlanId = plan.id },
                            color = if (selected) AdminAccent.copy(alpha = 0.18f) else AdminPanelAlt,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(plan.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    if (selected) {
                                        Text("● Terpilih", color = AdminAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(planPriceLabel(plan), color = AdminMuted, fontSize = 10.sp)
                                plan.description.takeIf { it.isNotBlank() }?.let {
                                    Text(it, color = AdminMuted, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = days,
                    onValueChange = { days = it.filter(Char::isDigit).take(4) },
                    label = { Text("Perpanjang (hari)") },
                    supportingText = { Text("Isi 0 jika hanya mengubah status. Aktivasi baru minimal 1 hari.") },
                    singleLine = true
                )
                localError?.let { Text(it, color = AdminWarn, fontSize = 11.sp) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val dayCount = days.toIntOrNull()
                    if (dayCount == null || dayCount !in 0..3650) {
                        localError = "Masukkan jumlah hari 0 sampai 3650."
                    } else if (status == "active" && account.subscriptionStatus == "none" && dayCount < 1) {
                        localError = "Langganan baru yang aktif minimal 1 hari."
                    } else {
                        onConfirm(status, dayCount, selectedPlanId)
                    }
                }
            ) { Text("Simpan", color = AdminAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = AdminMuted) } }
    )
}

internal fun planPriceLabel(plan: SubscriptionPlan): String {
    val formatted = subscriptionMoney(plan.priceAmount, plan.currency)
    val period = when (plan.billingPeriod.lowercase()) {
        "monthly" -> "bulan"
        "yearly", "year" -> "tahun"
        else -> plan.billingPeriod
    }
    return "$formatted / $period"
}

// ---- Langganan section ----

@Composable
internal fun AdminLanggananSection(
    loadPlans: suspend () -> List<SubscriptionPlan> = { DashboardRepository.loadAllPlans() }
) {
    val scope = rememberCoroutineScope()
    val state = remember { AdminListLoadState<SubscriptionPlan>("Gagal memuat daftar paket. Coba muat ulang.") }
    val plans = state.rows.orEmpty()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<SubscriptionPlan?>(null) }

    fun refresh() { scope.launch { state.refresh(loadPlans) } }
    LaunchedEffect(Unit) { state.refresh(loadPlans) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Kelola Paket Langganan", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { refresh() }, enabled = !state.loading) { Text("Muat ulang", color = AdminAccent) }
        }
        Text("Daftar paket untuk pelanggan. Bukti transfer ada di tab Pembayaran; rekening tujuan di tab Rekening.", color = AdminMuted, fontSize = 11.sp)
        if (state.loaded) Text("${plans.size} paket dimuat · ${plans.count { it.isActive }} aktif", color = AdminMuted, fontSize = 11.sp)
        if (state.loading || (!state.loaded && state.error == null)) {
            Row(Modifier.fillMaxWidth().testTag("admin_plans_loading"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), color = AdminAccent, strokeWidth = 2.dp)
                Text("Memuat paket langganan…", color = AdminMuted, fontSize = 12.sp)
            }
        }
        state.error?.let { error ->
            Box(Modifier.testTag("admin_plans_error")) { MembershipError(error) { refresh() } }
            if (state.loaded) Text("Menampilkan data terakhir; pembaruan belum berhasil.", color = AdminMuted, fontSize = 11.sp)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("admin_plans_list"), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
            if (state.empty) item {
                Text("Belum ada paket langganan di server. Daftar berhasil dimuat; ini bukan kesalahan koneksi.", color = AdminMuted, fontSize = 12.sp, modifier = Modifier.testTag("admin_plans_empty").padding(12.dp))
            }
            items(plans, key = { it.id }) { plan ->
                PlanCard(
                    plan = plan,
                    onEdit = { if (!busy) editing = plan },
                    onDelete = {
                        if (!busy) scope.launch {
                            busy = true
                            message = null
                            runCatching { DashboardRepository.deletePlan(plan.id) }
                                .onSuccess { refresh(); message = "Paket ${plan.name} dihapus." }
                                .onFailure { message = it.message ?: "Gagal menghapus paket." }
                            busy = false
                        }
                    }
                )
            }
        }
        message?.let { Text(it, color = AdminGood, fontSize = 11.sp) }
    }

    editing?.let { plan ->
        PlanEditDialog(
            title = "Edit paket langganan",
            initial = plan,
            onConfirm = { updated ->
                scope.launch {
                    busy = true
                    message = null
                    runCatching { DashboardRepository.savePlan(updated) }
                        .onSuccess {
                            refresh()
                            message = "Paket ${updated.name} disimpan."
                        }
                        .onFailure { message = it.message ?: "Gagal menyimpan paket." }
                    busy = false
                }
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun PlanCard(plan: SubscriptionPlan, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = AdminPanel),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("admin_plan_${plan.id}")
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plan.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(plan.code.uppercase(), color = AdminAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                if (plan.isActive) {
                    Text("AKTIF", color = AdminGood, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(planPriceLabel(plan), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
            plan.description.takeIf { it.isNotBlank() }?.let {
                Text(it, color = AdminMuted, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AdminAccent) }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = AdminWarn) }
            }
        }
    }
}

@Composable
private fun PlanEditDialog(
    title: String,
    initial: SubscriptionPlan,
    onConfirm: (SubscriptionPlan) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var code by remember(initial.id) { mutableStateOf(initial.code) }
    var price by remember(initial.id) { mutableStateOf(initial.priceAmount) }
    var active by remember(initial.id) { mutableStateOf(initial.isActive) }
    var desc by remember(initial.id) { mutableStateOf(initial.description) }
    var maxBulk by remember(initial.id) { mutableStateOf(initial.maxBulkAccounts.toString()) }
    var localError by remember(initial.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AdminPanel,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama paket") }, singleLine = true)
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.lowercase().replace(Regex("[^a-z0-9_]"), "_") },
                    label = { Text("Kode (lowercase)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it.filter(Char::isDigit) },
                    label = { Text("Harga (nominal)") },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Aktif", color = Color.White, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Switch(checked = active, onCheckedChange = { active = it })
                }
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Deskripsi") })
                OutlinedTextField(
                    value = maxBulk,
                    onValueChange = { maxBulk = it.filter(Char::isDigit) },
                    label = { Text("Maks akun bulk (0 = fallback kode/nama)") },
                    singleLine = true
                )
                localError?.let { Text(it, color = AdminWarn, fontSize = 11.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank()) {
                    localError = "Nama paket wajib diisi."
                } else if (code.isBlank()) {
                    localError = "Kode paket wajib diisi."
                } else {
                    onConfirm(initial.copy(
                        code = code,
                        name = name,
                        description = desc,
                        priceAmount = price.ifBlank { "0" },
                        isActive = active,
                        maxBulkAccounts = maxBulk.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    ))
                }
            }) { Text("Simpan", color = AdminAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = AdminMuted) } }
    )
}
