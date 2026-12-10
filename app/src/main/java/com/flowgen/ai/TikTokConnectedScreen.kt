package com.flowgen.ai

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flowgen.ai.auth.AuthRepository
import com.flowgen.ai.reply.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private val TkCyan = Color(0xFF39E4DB)
private val TkMuted = Color(0xFFA5A6B2)
private val TkPink = Color(0xFFFF6688)
private val TkPanel = Color(0xFF17171C)

@Composable
fun TikTokReplyScreen(padding: PaddingValues, onBack: () -> Unit) {
    val uid = AuthRepository.currentUserId()
    val context = LocalContext.current
    var manual by remember { mutableStateOf(false) }
    if (manual) { TikTokDraftScreen(padding) { manual = false }; return }
    if (uid == null) {
        Column(Modifier.padding(padding).padding(20.dp)) { TextButton(onClick = onBack) { Text("Kembali") }; Text("Login diperlukan.") }
        return
    }
    val factory = remember(uid) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = TikTokConnectedViewModel(uid) as T
    } }
    val vm: TikTokConnectedViewModel = viewModel(key = "tiktok-connected:$uid", factory = factory)
    val s by vm.state.collectAsState()
    val status = s.status
    var disconnect by remember { mutableStateOf(false) }
    var jobId by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    BackHandler(onBack = onBack)
    DisposableEffect(lifecycle, vm) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) vm.refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(vm) { while (true) { delay(20_000); if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) vm.refresh() } }
    LaunchedEffect(s.browserUrl) {
        s.browserUrl?.let { url ->
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))); vm.browserOpened() }.onFailure { vm.browserFailed() }
        }
    }
    LazyColumn(Modifier.fillMaxSize().background(Color(0xFF09090B)).padding(padding).imePadding(),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                Column(Modifier.weight(1f)) { Text("TikTok AI Reply", fontSize = 22.sp, fontWeight = FontWeight.Bold); Text("Akun terhubung · kendali tetap di kamu", color = TkMuted, fontSize = 11.sp) }
                IconButton(onClick = vm::refresh, enabled = !s.busy) { Icon(Icons.Default.Refresh, "Muat ulang status", tint = TkCyan) }
            }
        }
        item {
            Surface(shape = RoundedCornerShape(20.dp), color = Color.Transparent) {
                Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF153638), Color(0xFF271723)))).padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(if (status.running) "● BERJALAN · ${if (status.mode == "auto") "OTOMATIS" else "TINJAU DULU"}" else "KONEKSI RESMI TIKTOK", color = TkCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("Hubungkan. Pilih postingan.\nBiarkan AI membantu membalas.", fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold)
                    Text("Komentar dibaca dari akun yang kamu otorisasi, bukan dari link sembarang. Mulai, jeda, dan periksa hasil di sini.", color = Color(0xFFD8D7E1), fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }
        if (s.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = TkCyan) }
        s.error?.let { text -> item { TkNotice(text, true) } }
        s.notice?.let { text -> item { TkNotice(text) } }
        if (s.loaded && !status.ready) item {
            TkCard("Integrasi FLOWGEN belum aktif") {
                Text("App dan izin TikTok Accounts API milik FLOWGEN belum dikonfigurasi/diaktifkan. Hubungkan akun dan pengiriman diblokir, bukan koneksi percobaan.", color = TkMuted, fontSize = 12.sp, lineHeight = 18.sp)
                Text("Admin menyiapkan sekali melalui Admin Center → TikTok. Pengguna tidak perlu membuat developer app, memasukkan cookie, atau menyerahkan password ke FLOWGEN.", color = TkMuted, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
        item {
            TkCard("01  Akun TikTok") {
                Text(if (status.connectionId.isBlank()) "Belum terhubung" else status.displayName, color = Color.White, fontWeight = FontWeight.Bold)
                if (status.connectionId.isNotBlank()) Text("Otorisasi tersimpan aman di server. Posting dan komentar berasal dari akun ini.", color = TkMuted, fontSize = 11.sp)
                if (status.accountError.isNotBlank()) Text(status.accountError, color = TkPink, fontSize = 11.sp)
                Button(onClick = vm::connect, enabled = s.loaded && status.ready && !s.busy, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = TkCyan, contentColor = Color.Black)) {
                    Text(if (status.connectionId.isBlank()) "Hubungkan akun TikTok" else "Otorisasi ulang akun")
                }
                if (status.connectionId.isNotBlank()) TextButton(onClick = { disconnect = true }, enabled = !s.busy) { Text("Putuskan koneksi & hapus data server", color = TkPink, fontSize = 11.sp) }
                Text("Login hanya pada halaman resmi TikTok di browser. Tidak ada token TikTok yang disimpan di APK.", color = TkMuted, fontSize = 10.sp)
            }
        }
        if (status.connectionId.isNotBlank()) {
            item {
                TkCard("02  Pilih postingan · maks. 3") {
                    OutlinedButton(onClick = { vm.loadPosts() }, enabled = status.ready && !s.busy) { Text("Muat postingan akun") }
                    if (s.posts.isEmpty()) Text("Muat daftar postingan dari TikTok untuk memilih. Pilihan aktif: ${s.input.videoIds.size}.", color = TkMuted, fontSize = 11.sp)
                    s.posts.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !s.busy) { vm.togglePost(p.id) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(p.id in s.input.videoIds, { vm.togglePost(p.id) }, enabled = !s.busy && (p.id in s.input.videoIds || s.input.videoIds.size < 3))
                            Column(Modifier.weight(1f)) { Text(p.caption.ifBlank { "Postingan ${p.id}" }, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis); Text(p.id, color = TkMuted, fontSize = 9.sp) }
                        }
                    }
                    if (s.nextCursor != null) TextButton(onClick = { vm.loadPosts(true) }, enabled = !s.busy) { Text("Postingan berikutnya") }
                    if (s.input.videoIds.isNotEmpty()) TextButton(onClick = { vm.edit { it.copy(videoIds = emptySet()) } }, enabled = !s.busy) { Text("Hapus pilihan (${s.input.videoIds.size})", fontSize = 11.sp) }
                }
            }
            item {
                TkCard("03  Aturan balasan") {
                    TkChoices(listOf("review" to "Tinjau dulu", "auto" to "Otomatis"), s.input.mode, !s.busy) { v -> vm.edit { it.copy(mode = v, autoConsent = false) } }
                    Text(if (s.input.mode == "auto") "Hanya komentar baru sejak Mulai. AI mengirim jawaban rutin yang dinilai aman; kasus sensitif/ambigu tetap menunggu tinjauan." else "Komentar diambil dan AI menyusun balasan. Kamu memeriksa dan menekan Kirim ke TikTok.", color = TkMuted, fontSize = 11.sp, lineHeight = 17.sp)
                    OutlinedButton(onClick = { models = true }, enabled = !s.busy && s.models.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(s.models.firstOrNull { it.code == s.input.model }?.name ?: "Pilih model AI aktif", maxLines = 2, fontSize = 11.sp) }
                    if (s.modelReason.isNotBlank()) Text(s.modelReason, color = TkPink, fontSize = 11.sp)
                    Text("Gaya", color = TkMuted, fontSize = 11.sp)
                    TkChoices(listOf("friendly" to "Ramah", "casual" to "Santai", "professional" to "Profesional"), s.input.tone, !s.busy) { v -> vm.edit { it.copy(tone = v) } }
                    Text("Bahasa", color = TkMuted, fontSize = 11.sp)
                    TkChoices(listOf("id" to "Indonesia", "en" to "English", "auto" to "Ikuti komentar"), s.input.language, !s.busy) { v -> vm.edit { it.copy(language = v) } }
                    OutlinedTextField(s.input.facts, { v -> vm.edit { it.copy(facts = v.take(3000)) } }, label = { Text("Fakta produk / FAQ yang boleh dibagikan") }, minLines = 3, enabled = !s.busy, modifier = Modifier.fillMaxWidth(), supportingText = { Text("Jangan masukkan rahasia/data pribadi. ${s.input.facts.length}/3000", fontSize = 10.sp) })
                    OutlinedTextField(s.input.dailyLimit, { v -> vm.edit { it.copy(dailyLimit = v.filter(Char::isDigit).take(2)) } }, label = { Text("Batas kirim harian · 1–30") }, singleLine = true, enabled = !s.busy, modifier = Modifier.fillMaxWidth())
                    TkCheck(s.input.consent, !s.busy, "Saya berhak memproses komentar akun ini dan setuju teks komentar, caption, dan fakta produk dikirim ke provider AI Cloudflare.") { v -> vm.edit { it.copy(consent = v) } }
                    if (s.input.mode == "auto") TkCheck(s.input.autoConsent, !s.busy, "Saya mengizinkan FLOWGEN mengirim balasan AI secara publik pada postingan pilihan, sesuai batas dan aturan di atas, sampai saya menjeda atau memutuskan koneksi.") { v -> vm.edit { it.copy(autoConsent = v) } }
                    Text("Komentar/draf/riwayat mode terhubung disimpan privat di server 30 hari; penanda deduplikasi disimpan sampai koneksi dihapus. Token terenkripsi. Putuskan koneksi untuk menghapus data server, kecuali penghitung kuota anti-spam.", color = TkMuted, fontSize = 10.sp, lineHeight = 15.sp)
                    Button(onClick = vm::start, enabled = status.ready && !s.busy && TikTokConnectedPolicy.canStart(s.input) && s.models.any { it.code == s.input.model }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = TkCyan, contentColor = Color.Black)) {
                        Text(if (status.running) "Simpan & mulai ulang" else if (s.input.mode == "auto") "Mulai balasan otomatis" else "Mulai baca & buat balasan")
                    }
                    if (status.running) OutlinedButton(onClick = vm::pause, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text("Jeda sekarang", color = TkPink) }
                    Text("Berjalan di server meski aplikasi ditutup. Pemindaian ≥5 menit, maks. 60 komentar terbaru/postingan/siklus dan 1 AI/siklus; bukan real-time atau jaminan semua komentar terbaca. Minimal 2 menit antar kiriman; AI 60 permintaan/hari dibagi dengan alat draf. Reset 00:00 UTC.", color = TkMuted, fontSize = 10.sp, lineHeight = 15.sp)
                    Text("Perubahan form belum berlaku sampai disimpan. Jeda tidak menarik kembali kiriman yang sudah dimulai. Balasan yang hasilnya belum pasti tidak dicoba ulang otomatis.", color = TkMuted, fontSize = 10.sp, lineHeight = 15.sp)
                }
            }
            item {
                TkCard("04  Antrean & riwayat") {
                    Text(if (status.running) "Server aktif • ${if (status.mode == "auto") "otomatis" else "tinjau dulu"}" else "Server dijeda", color = if (status.running) TkCyan else TkMuted, fontSize = 12.sp)
                    Text("Sinkron terakhir: ${status.lastPoll.ifBlank { "belum ada" }}", color = TkMuted, fontSize = 10.sp)
                    if (status.warning.isNotBlank()) Text(status.warning, color = TkPink, fontSize = 11.sp)
                    OutlinedButton(onClick = vm::sync, enabled = !s.busy && status.running && status.ready) { Text("Jadwalkan sinkronisasi", fontSize = 11.sp) }
                    Text("100 hasil terbaru • status 'Terkirim' berarti API mengonfirmasi, bukan jaminan visibilitas/moderasi TikTok.", color = TkMuted, fontSize = 10.sp)
                    if (status.jobs.isEmpty()) Text("Belum ada komentar. Pilih postingan, mulai, lalu tunggu sinkronisasi.", color = TkMuted, fontSize = 12.sp)
                }
            }
            items(status.jobs, key = { it.id }) { j ->
                TkCard(tkState(j.state)) {
                    Text(j.comment.ifBlank { "Konten sudah dihapus dari server." }, fontSize = 13.sp)
                    if (j.reply.isNotBlank()) Text("↳ ${j.reply}", color = TkCyan, fontSize = 12.sp)
                    if (j.note.isNotBlank()) Text(j.note, color = TkMuted, fontSize = 10.sp)
                    Text("${j.date.take(19).replace('T', ' ')} UTC · ${j.videoId}", color = TkMuted, fontSize = 9.sp)
                    if (j.replyId.isNotBlank()) Text("ID balasan: ${j.replyId}", color = TkMuted, fontSize = 9.sp)
                    if (j.state in listOf("review", "failed")) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { jobId = j.id }, enabled = !s.busy && status.ready) { Text("Tinjau & kirim", fontSize = 11.sp) }
                        TextButton(onClick = { vm.skip(j.id) }, enabled = !s.busy) { Text("Lewati", fontSize = 11.sp) }
                    }
                    if (j.state == "uncertain") OutlinedButton(onClick = { vm.reconcile(j.id) }, enabled = !s.busy && status.ready) { Text("Periksa hasil · tanpa kirim ulang", fontSize = 11.sp) }
                }
            }
        }
        item { TextButton(onClick = { manual = true }, enabled = !s.busy) { Text("Alat tambahan: draf manual tanpa koneksi", color = TkMuted, fontSize = 11.sp) } }
    }
    if (models) AlertDialog(onDismissRequest = { models = false }, title = { Text("Model aktif") }, text = {
        LazyColumn { items(s.models) { m -> TextButton(onClick = { vm.edit { it.copy(model = m.code) }; models = false }) { Text(m.name, fontSize = 12.sp) } } }
    }, confirmButton = { TextButton(onClick = { models = false }) { Text("Tutup") } })
    if (disconnect) AlertDialog(onDismissRequest = { if (!s.busy) disconnect = false }, title = { Text("Putuskan akun TikTok?") },
        text = { Text("Otomatisasi berhenti. Token, pilihan postingan, komentar dan riwayat server dihapus. Penghitung kuota tetap berlaku. Balasan yang sudah terbit di TikTok tidak dihapus. Jika ada kiriman berjalan, tunggu selesai lalu coba lagi.") },
        confirmButton = { TextButton(onClick = { disconnect = false; vm.disconnect() }, enabled = !s.busy) { Text("Putuskan & hapus", color = TkPink) } }, dismissButton = { TextButton(onClick = { disconnect = false }) { Text("Batal") } })
    status.jobs.firstOrNull { it.id == jobId }?.let { job ->
        var text by remember(job.id, job.reply) { mutableStateOf(job.reply) }
        var reviewed by remember(job.id, job.reply) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!s.busy) jobId = null }, title = { Text("Periksa balasan publik") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(job.comment, fontSize = 12.sp)
                Text(job.note, color = TkMuted, fontSize = 11.sp)
                OutlinedTextField(text, { text = TikTokReplyPolicy.takeCharacters(it, 300); reviewed = false }, enabled = !s.busy && job.state in listOf("review", "failed"), label = { Text("Balasan · maks. 300 karakter") }, minLines = 3)
                TextButton(onClick = { reviewed = false; vm.generate(job.id) }, enabled = !s.busy && s.input.consent && job.state in listOf("review", "failed")) { Text("Buat ulang dengan AI · memakai kuota", fontSize = 11.sp) }
                TkCheck(reviewed, !s.busy, "Saya telah memeriksa fakta/nada dan menyetujui pengiriman balasan ini ke TikTok.") { reviewed = it }
                s.error?.let { Text(it, color = TkPink, fontSize = 11.sp) }
                if (job.state !in listOf("review", "failed")) Text(tkState(job.state), color = TkCyan)
            }
        }, confirmButton = { TextButton(onClick = { vm.send(job, text, reviewed); reviewed = false }, enabled = !s.busy && TikTokConnectedPolicy.canSend(text, reviewed, job.state)) { Text("Kirim ke TikTok") } },
            dismissButton = { TextButton(onClick = { jobId = null }, enabled = !s.busy) { Text("Tutup") } })
    }
}

private fun tkState(state: String) = when (state) {
    "queued" -> "Menunggu AI"; "review" -> "Perlu tinjauan"; "sending" -> "Sedang mengirim · jangan ulangi"
    "sent" -> "Terkirim"; "uncertain" -> "Hasil belum pasti"; "failed" -> "Ditolak TikTok"; "skipped" -> "Dilewati"; else -> state
}
@Composable private fun TkCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = TkPanel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(title, color = TkCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold); content() }
    }
}
@Composable private fun TkNotice(text: String, error: Boolean = false) { Surface(color = (if (error) TkPink else TkCyan).copy(alpha = .1f), shape = RoundedCornerShape(12.dp)) { Text(text, Modifier.fillMaxWidth().padding(12.dp), color = if (error) TkPink else TkCyan, fontSize = 12.sp, lineHeight = 18.sp) } }
@Composable private fun TkCheck(checked: Boolean, enabled: Boolean, text: String, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { change(!checked) }, verticalAlignment = Alignment.Top) {
        Checkbox(checked, change, enabled = enabled)
        Text(text, Modifier.weight(1f).padding(top = 11.dp), color = TkMuted, fontSize = 11.sp, lineHeight = 16.sp)
    }
}
@Composable private fun TkChoices(options: List<Pair<String, String>>, selected: String, enabled: Boolean, change: (String) -> Unit) {
    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(options) { (value, label) -> FilterChip(selected == value, { change(value) }, label = { Text(label, fontSize = 10.sp) }, enabled = enabled) }
    }
}

/** FLOWGEN config once, never each end user's developer app. Secret is write-only. */
@Composable
fun AdminTikTokSection() {
    val uid = AuthRepository.currentUserId() ?: return
    val scope = rememberCoroutineScope()
    var busy by remember(uid) { mutableStateOf(false) }
    var loaded by remember(uid) { mutableStateOf(false) }
    var enabled by remember(uid) { mutableStateOf(false) }
    var client by remember(uid) { mutableStateOf("") }
    var secret by remember(uid) { mutableStateOf("") }
    var secretSet by remember(uid) { mutableStateOf(false) }
    var url by remember(uid) { mutableStateOf("") }
    var callback by remember(uid) { mutableStateOf("") }
    var approved by remember(uid) { mutableStateOf(false) }
    var message by remember(uid) { mutableStateOf<String?>(null) }
    fun apply(r: JSONObject) { enabled = r.optBoolean("enabled"); client = r.optString("client_id"); url = r.optString("authorize_url"); secretSet = r.optBoolean("secret_set"); callback = r.optString("callback"); loaded = true }
    LaunchedEffect(uid) { busy = true; try { apply(TikTokConnectedRepository.request(uid, "admin_read")) } catch (e: Exception) { message = e.message } finally { busy = false } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Integrasi TikTok FLOWGEN", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Konfigurasi satu app resmi FLOWGEN. Mengaktifkan saklar tidak menggantikan persetujuan TikTok. Pengguna kemudian cukup mengotorisasi akun di browser.", color = TkMuted, fontSize = 12.sp)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it, color = TkPink, fontSize = 12.sp) }
        if (callback.isNotBlank()) {
            Text("Daftarkan TikTok account holder redirect URL persis (termasuk / terakhir):", color = TkMuted, fontSize = 11.sp)
            androidx.compose.foundation.text.selection.SelectionContainer { Text(callback, color = TkCyan, fontSize = 11.sp) }
        }
        Text("Diperlukan: Accounts API disetujui, Get Account Media (video.list), Get Business Comment (comment.list), Manage Account Comment (comment.list.manage). Salin TikTok account holder authorization URL dari My Apps, bukan Advertiser URL/Login Kit.", color = TkMuted, fontSize = 11.sp, lineHeight = 17.sp)
        OutlinedTextField(client, { client = it.take(100) }, label = { Text("App ID FLOWGEN") }, enabled = loaded && !busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(secret, { secret = it.take(1000) }, label = { Text(if (secretSet) "Secret baru (kosong = pertahankan)" else "App Secret") }, visualTransformation = PasswordVisualTransformation(), enabled = loaded && !busy, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Text(if (secretSet) "Secret tersimpan terenkripsi; tidak dikirim balik ke aplikasi." else "Belum ada Secret tersimpan. Jangan kirim Secret melalui chat.", color = TkMuted, fontSize = 10.sp)
        OutlinedTextField(url, { url = it.take(4096) }, label = { Text("TikTok account holder authorization URL") }, minLines = 3, enabled = loaded && !busy, modifier = Modifier.fillMaxWidth())
        TkCheck(approved, loaded && !busy, "Saya memastikan app FLOWGEN dan tiga izin di atas sudah disetujui TikTok, callback terdaftar, logo app tersedia, dan URL ini milik app yang sama.") { approved = it }
        TkCheck(enabled, loaded && !busy, "Aktifkan integrasi untuk pengguna FLOWGEN. Mematikan ini menjeda semua otomatisasi.") { enabled = it }
        Button(onClick = { scope.launch {
            busy = true; message = null
            try {
                val r = TikTokConnectedRepository.request(uid, "admin_save", JSONObject().put("client_id", client.trim()).put("client_secret", secret.trim()).put("authorize_url", url.trim()).put("enabled", enabled).put("approved", approved))
                apply(r); secret = ""; message = "Konfigurasi tersimpan. Koneksi nyata tetap memerlukan otorisasi pengguna dan izin TikTok yang valid."
            } catch (e: Exception) { message = e.message } finally { busy = false }
        } }, enabled = loaded && !busy && (!enabled || approved), modifier = Modifier.fillMaxWidth()) { Text("Simpan konfigurasi FLOWGEN") }
        Text("Uji koneksi, pembacaan, dan satu balasan yang disetujui pemilik pada akun uji resmi sebelum dipakai luas. Jangan memakai komentar publik pengguna lain sebagai tes.", color = TkMuted, fontSize = 11.sp)
    }
}
