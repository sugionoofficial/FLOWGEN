package com.flowgen.ai

import android.content.Context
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

import com.flowgen.ai.BuildConfig
import com.flowgen.ai.account.DashboardAccountStats
import com.flowgen.ai.account.DashboardRepository
import com.flowgen.ai.account.DashboardVideo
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
    Langganan("Langganan", Icons.Default.VideoLibrary)
}

// ---- Data model ----

data class AdminVideoItem(
    val key: String,
    val title: String,
    val category: String,
    val url: String
)

data class AdminUserItem(
    val userId: String,
    val name: String,
    val email: String,
    val role: String,
    val status: String // active, banned, suspended
)

data class AdminPlan(
    val code: String,
    val name: String,
    val price: String,
    val maxAccounts: Int,
    val description: String
)

data class AdminStats(
    val imageCount: Int,
    val videoCount: Int,
    val musicCount: Int
)

/** Persistent local storage so admin edits survive app restarts. */
object AdminCenterRepository {
    private const val PREF = "flowgen_admin_center"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun readList(context: Context, key: String): JSONArray {
        val raw = prefs(context).getString(key, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }

    private fun writeList(context: Context, key: String, array: JSONArray) {
        prefs(context).edit().putString(key, array.toString()).apply()
    }

    // Videos
    fun loadVideos(context: Context): List<AdminVideoItem> {
        val rows = readList(context, "videos")
        return (0 until rows.length()).mapNotNull { i ->
            val r = rows.optJSONObject(i) ?: return@mapNotNull null
            AdminVideoItem(
                key = r.optString("key", "v$i"),
                title = r.optString("title", ""),
                category = r.optString("category", "vlog"),
                url = r.optString("url", "")
            )
        }
    }

    fun saveVideos(context: Context, videos: List<AdminVideoItem>) {
        val arr = JSONArray()
        videos.forEach { v ->
            arr.put(JSONObject()
                .put("key", v.key)
                .put("title", v.title)
                .put("category", v.category)
                .put("url", v.url))
        }
        writeList(context, "videos", arr)
    }

    // Users
    fun loadUsers(context: Context): List<AdminUserItem> {
        val rows = readList(context, "users")
        return (0 until rows.length()).mapNotNull { i ->
            val r = rows.optJSONObject(i) ?: return@mapNotNull null
            AdminUserItem(
                userId = r.optString("user_id", "u$i"),
                name = r.optString("name", ""),
                email = r.optString("email", ""),
                role = r.optString("role", "user"),
                status = r.optString("status", "active")
            )
        }
    }

    fun saveUsers(context: Context, users: List<AdminUserItem>) {
        val arr = JSONArray()
        users.forEach { u ->
            arr.put(JSONObject()
                .put("user_id", u.userId)
                .put("name", u.name)
                .put("email", u.email)
                .put("role", u.role)
                .put("status", u.status))
        }
        writeList(context, "users", arr)
    }

    // Plans
    fun loadPlans(context: Context): List<AdminPlan> {
        val rows = readList(context, "plans")
        return if (rows.length() == 0) defaultPlans() else (0 until rows.length()).mapNotNull { i ->
            val r = rows.optJSONObject(i) ?: return@mapNotNull null
            AdminPlan(
                code = r.optString("code", ""),
                name = r.optString("name", ""),
                price = r.optString("price", ""),
                maxAccounts = r.optInt("max_accounts", 0),
                description = r.optString("description", "")
            )
        }
    }

    fun savePlans(context: Context, plans: List<AdminPlan>) {
        val arr = JSONArray()
        plans.forEach { p ->
            arr.put(JSONObject()
                .put("code", p.code)
                .put("name", p.name)
                .put("price", p.price)
                .put("max_accounts", p.maxAccounts)
                .put("description", p.description))
        }
        writeList(context, "plans", arr)
    }

    // Stats
    fun loadStats(context: Context): AdminStats {
        val raw = prefs(context).getString("stats", null) ?: return AdminStats(0, 0, 0)
        return runCatching {
            val o = JSONObject(raw)
            AdminStats(o.optInt("image", 0), o.optInt("video", 0), o.optInt("music", 0))
        }.getOrDefault(AdminStats(0, 0, 0))
    }

    fun saveStats(context: Context, stats: AdminStats) {
        prefs(context).edit()
            .putString("stats", JSONObject()
                .put("image", stats.imageCount)
                .put("video", stats.videoCount)
                .put("music", stats.musicCount).toString())
            .apply()
    }

    private fun defaultPlans(): List<AdminPlan> = listOf(
        AdminPlan("premium", "Premium", "Rp 49.000", 10, "10 akun, fitur lengkap generate."),
        AdminPlan("pertamax", "Pertamax", "Rp 99.000", 30, "30 akun, kapasitas lebih besar."),
        AdminPlan("turbo", "Turbo", "Rp 249.000", Int.MAX_VALUE, "Unlimited akun, akses penuh.")
    )

    fun reset(context: Context) {
        prefs(context).edit().clear().apply()
    }
}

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
        Text("Kelola Dashboard, User & Langganan", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)

        // Child navigation
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AdminSection.entries.forEach { s ->
                val active = section == s
                Surface(
                    onClick = { section = s },
                    color = if (active) AdminAccent else AdminPanel,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(s.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text(s.label, color = Color.White, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }

        when (section) {
            AdminSection.Dashboard -> AdminDashboardSection(
                onSubscriptionChanged = onSubscriptionChanged
            )
            AdminSection.User -> AdminUserSection()
            AdminSection.Langganan -> AdminLanggananSection()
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
    var addingVideo by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<DashboardAccountStats?>(null) }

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

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            // Per-account: each account shows 3 stat blocks in a row
            if (stats.isEmpty()) {
                Text("Belum ada data akun dashboard.", color = AdminMuted, fontSize = 12.sp)
            }
            stats.forEach { account ->
                Card(colors = CardDefaults.cardColors(containerColor = AdminPanel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(account.displayName.ifBlank { "Akun" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(account.email, color = AdminMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = { editingAccount = account }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit statistik", tint = AdminAccent)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatBlock("Gambar", account.imageCount, Icons.Default.Collections, modifier = Modifier.weight(1f))
                            StatBlock("Video", account.videoCount, Icons.Default.VideoLibrary, modifier = Modifier.weight(1f))
                            StatBlock("Music", account.musicCount, Icons.Default.PlayArrow, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            // Example videos per category
            Text("Contoh Video (dapat diedit admin/owner)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            VideoCategories.forEach { category ->
                val items = videos.filter { it.category == category }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(category.uppercase(), color = AdminAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("${items.size}", color = AdminMuted, fontSize = 11.sp)
                        IconButton(onClick = { addingVideo = true }) {
                            Icon(Icons.Default.Add, contentDescription = "Tambah", tint = AdminAccent)
                        }
                    }
                    if (items.isEmpty()) {
                        Text("Belum ada contoh video untuk kategori ini.", color = AdminMuted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
                    } else {
                        items.forEach { item ->
                            VideoRow(
                                item = AdminVideoItem(item.id, item.title, item.category, item.url),
                                onEdit = { editingVideo = item },
                                onDelete = {
                                    scope.launch {
                                        try {
                                            DashboardRepository.deleteVideo(item.id)
                                            videos = videos.filterNot { it.id == item.id }
                                        } catch (_: Exception) { }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (editingAccount != null) {
        val account = editingAccount!!
        var img by remember(account.userId) { mutableStateOf(account.imageCount.toString()) }
        var vid by remember(account.userId) { mutableStateOf(account.videoCount.toString()) }
        var mus by remember(account.userId) { mutableStateOf(account.musicCount.toString()) }
        AlertDialog(
            onDismissRequest = { editingAccount = null },
            containerColor = AdminPanel,
            title = { Text("Edit statistik akun", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(account.email, color = AdminMuted, fontSize = 12.sp)
                    OutlinedTextField(value = img, onValueChange = { img = it.filter(Char::isDigit).take(5) }, label = { Text("Total generate gambar") }, singleLine = true)
                    OutlinedTextField(value = vid, onValueChange = { vid = it.filter(Char::isDigit).take(5) }, label = { Text("Total generate video") }, singleLine = true)
                    OutlinedTextField(value = mus, onValueChange = { mus = it.filter(Char::isDigit).take(5) }, label = { Text("Total generate music") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            DashboardRepository.updateAccountStats(
                                userId = account.userId,
                                displayName = account.displayName,
                                email = account.email,
                                imageCount = img.toIntOrNull() ?: 0,
                                videoCount = vid.toIntOrNull() ?: 0,
                                musicCount = mus.toIntOrNull() ?: 0
                            )
                            stats = stats.map { if (it.userId == account.userId) account.copy(imageCount = img.toIntOrNull() ?: 0, videoCount = vid.toIntOrNull() ?: 0, musicCount = mus.toIntOrNull() ?: 0) else it }
                            onSubscriptionChanged()
                        } catch (_: Exception) { }
                    }
                    editingAccount = null
                }) { Text("Simpan", color = AdminAccent) }
            },
            dismissButton = { TextButton(onClick = { editingAccount = null }) { Text("Batal", color = AdminMuted) } }
        )
    }

    if (addingVideo) {
        VideoEditDialog(
            title = "Tambah contoh video",
            initial = AdminVideoItem(key = "v${System.currentTimeMillis()}", title = "", category = VideoCategories.first(), url = ""),
            categories = VideoCategories,
            onConfirm = { item ->
                scope.launch {
                    try {
                        DashboardRepository.insertVideo(DashboardVideo(id = item.key, title = item.title, category = item.category, url = item.url))
                        videos = videos + DashboardVideo(id = item.key, title = item.title, category = item.category, url = item.url)
                    } catch (_: Exception) { }
                }
                addingVideo = false
            },
            onDismiss = { addingVideo = false }
        )
    }

    editingVideo?.let { item ->
        VideoEditDialog(
            title = "Edit contoh video",
            initial = AdminVideoItem(item.id, item.title, item.category, item.url),
            categories = VideoCategories,
            onConfirm = { updated ->
                scope.launch {
                    try {
                        DashboardRepository.updateVideo(DashboardVideo(id = item.id, title = updated.title, category = updated.category, url = updated.url))
                        videos = videos.map { if (it.id == item.id) it.copy(title = updated.title, category = updated.category, url = updated.url) else it }
                    } catch (_: Exception) { }
                }
                editingVideo = null
            },
            onDismiss = { editingVideo = null }
        )
    }
}

@Composable
private fun StatBlock(label: String, value: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = AdminPanel),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null, tint = AdminAccent, modifier = Modifier.size(20.dp))
            Text(value.toString(), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Text(label, color = AdminMuted, fontSize = 11.sp)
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
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title.ifBlank { "Tanpa judul" }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(item.url.ifBlank { "—" }, color = AdminMuted, fontSize = 11.sp, maxLines = 1)
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AdminAccent) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = AdminWarn) }
        }
    }
}

@Composable
private fun VideoEditDialog(
    title: String,
    initial: AdminVideoItem,
    categories: List<String>,
    onConfirm: (AdminVideoItem) -> Unit,
    onDismiss: () -> Unit
) {
    var fieldTitle by remember(initial.key) { mutableStateOf(initial.title) }
    var fieldCat by remember(initial.key) { mutableStateOf(initial.category) }
    var fieldUrl by remember(initial.key) { mutableStateOf(initial.url) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AdminPanel,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = fieldTitle, onValueChange = { fieldTitle = it }, label = { Text("Judul") }, singleLine = true)
                OutlinedTextField(value = fieldCat, onValueChange = { fieldCat = it }, label = { Text("Kategori (${categories.joinToString()})") }, singleLine = true)
                OutlinedTextField(value = fieldUrl, onValueChange = { fieldUrl = it }, label = { Text("URL video") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(initial.copy(title = fieldTitle, category = fieldCat, url = fieldUrl))
            }) { Text("Simpan", color = AdminAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = AdminMuted) } }
    )
}

// ---- User section ----

@Composable
private fun AdminUserSection() {
    val context = LocalContext.current
    var users by remember { mutableStateOf(AdminCenterRepository.loadUsers(context)) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AdminUserItem?>(null) }

    fun persist(list: List<AdminUserItem>) {
        users = list
        AdminCenterRepository.saveUsers(context, list)
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Kelola User", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { adding = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Tambah", color = AdminAccent)
            }
        }
        if (users.isEmpty()) {
            Text("Belum ada akun user. Klik Tambah untuk membuat akun baru.", color = AdminMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(users, key = { it.userId }) { user ->
                    UserRow(
                        user = user,
                        onEdit = { editing = user },
                        onDelete = { persist(users.filterNot { it.userId == user.userId }) },
                        onBan = { persist(users.map { if (it.userId == user.userId) it.copy(status = "banned") else it }) },
                        onSuspend = { persist(users.map { if (it.userId == user.userId) it.copy(status = "suspended") else it }) },
                        onActivate = { persist(users.map { if (it.userId == user.userId) it.copy(status = "active") else it }) }
                    )
                }
            }
        }
    }

    if (adding) {
        UserEditDialog(
            title = "Tambah user",
            initial = AdminUserItem(userId = "u${System.currentTimeMillis()}", name = "", email = "", role = "user", status = "active"),
            onConfirm = { persist(users + it); adding = false },
            onDismiss = { adding = false }
        )
    }
    editing?.let { user ->
        UserEditDialog(
            title = "Edit user",
            initial = user,
            onConfirm = { updated -> persist(users.map { if (it.userId == user.userId) updated else it }); editing = null },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun UserRow(
    user: AdminUserItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onBan: () -> Unit,
    onSuspend: () -> Unit,
    onActivate: () -> Unit
) {
    val statusColor = when (user.status) {
        "active" -> AdminGood
        "banned" -> AdminWarn
        "suspended" -> AdminMuted
        else -> AdminMuted
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = AdminPanel),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(user.name.ifBlank { "User" }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(user.status.uppercase(), color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Text(user.email.ifBlank { "—" }, color = AdminMuted, fontSize = 12.sp)
            Text("Role: ${user.role.uppercase()}", color = AdminMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (user.status != "active") {
                    OutlinedButton(onClick = onActivate, modifier = Modifier.weight(1f)) { Text("Aktifkan", color = AdminGood, fontSize = 11.sp) }
                }
                OutlinedButton(onClick = onBan, enabled = user.status != "banned", modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Banned", color = AdminWarn, fontSize = 11.sp)
                }
                OutlinedButton(onClick = onSuspend, enabled = user.status != "suspended", modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Suspend", color = AdminMuted, fontSize = 11.sp)
                }
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AdminAccent) }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = AdminWarn) }
            }
        }
    }
}

@Composable
private fun UserEditDialog(
    title: String,
    initial: AdminUserItem,
    onConfirm: (AdminUserItem) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initial.userId) { mutableStateOf(initial.name) }
    var email by remember(initial.userId) { mutableStateOf(initial.email) }
    var role by remember(initial.userId) { mutableStateOf(initial.role) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AdminPanel,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama") }, singleLine = true)
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true)
                OutlinedTextField(value = role, onValueChange = { role = it }, label = { Text("Role (user/admin/owner)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(initial.copy(name = name, email = email, role = role))
            }) { Text("Simpan", color = AdminAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = AdminMuted) } }
    )
}

// ---- Langganan section ----

@Composable
private fun AdminLanggananSection() {
    val context = LocalContext.current
    var plans by remember { mutableStateOf(AdminCenterRepository.loadPlans(context)) }
    var editing by remember { mutableStateOf<AdminPlan?>(null) }

    fun persist(list: List<AdminPlan>) {
        plans = list
        AdminCenterRepository.savePlans(context, list)
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Kelola Paket Langganan", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("Tampilan kartu ini muncul di menu Langganan pada navigasi.", color = AdminMuted, fontSize = 12.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(plans, key = { it.code }) { plan ->
                PlanCard(
                    plan = plan,
                    onEdit = { editing = plan },
                    onDelete = { persist(plans.filterNot { it.code == plan.code }) }
                )
            }
        }
    }

    editing?.let { plan ->
        PlanEditDialog(
            title = "Edit paket langganan",
            initial = plan,
            onConfirm = { updated -> persist(plans.map { if (it.code == plan.code) updated else it }); editing = null },
            onDismiss = { editing = null }
        )
    }
}

@Composable
private fun PlanCard(plan: AdminPlan, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = AdminPanel),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(plan.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(plan.code.uppercase(), color = AdminAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Text(plan.price, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Text(
                if (plan.maxAccounts == Int.MAX_VALUE) "Unlimited akun" else "${plan.maxAccounts} akun",
                color = AdminMuted, fontSize = 12.sp
            )
            Text(plan.description, color = AdminMuted, fontSize = 12.sp)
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
    initial: AdminPlan,
    onConfirm: (AdminPlan) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initial.code) { mutableStateOf(initial.name) }
    var price by remember(initial.code) { mutableStateOf(initial.price) }
    var max by remember(initial.code) { mutableStateOf(if (initial.maxAccounts == Int.MAX_VALUE) "0" else initial.maxAccounts.toString()) }
    var desc by remember(initial.code) { mutableStateOf(initial.description) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AdminPanel,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama paket") }, singleLine = true)
                OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text("Harga") }, singleLine = true)
                OutlinedTextField(
                    value = max,
                    onValueChange = { max = it.filter(Char::isDigit).take(5) },
                    label = { Text("Jumlah akun (0 = unlimited)") },
                    singleLine = true
                )
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Deskripsi") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val maxVal = max.toIntOrNull() ?: 0
                onConfirm(initial.copy(name = name, price = price, maxAccounts = if (maxVal == 0) Int.MAX_VALUE else maxVal, description = desc))
            }) { Text("Simpan", color = AdminAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = AdminMuted) } }
    )
}
