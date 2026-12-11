package com.flowgen.ai

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.auth.AuthRepository
import com.flowgen.ai.reply.TikTokOAuthReturn

/** Browser is the default. Merely opening this screen never requests OAuth or
 * reads the legacy Accounts API admin configuration. Existing API connections
 * have an explicit maintenance entry so users can pause/disconnect them.
 */
@Composable
fun TikTokReplyScreen(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = AuthRepository.currentUserId()
    val oauth by TikTokOAuthReturn.event.collectAsState()
    var page by remember { mutableStateOf("browser") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(oauth) { if (oauth != null) page = "legacy" }
    when (page) {
        "manual" -> { TikTokDraftScreen(padding) { page = "browser" }; return }
        "legacy" -> { TikTokApiReplyScreen(padding) { page = "browser" }; return }
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Color(0xFF09090B)).padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = onBack) { Text("← Kembali") }
        TikTokBrowserIntro(owner != null && Build.VERSION.SDK_INT >= 28) {
            if (owner != null) runCatching { context.startActivity(TikTokBrowserActivity.intent(context, owner)) }
                .onFailure { error = "Browser belum bisa dibuka. Coba tutup dan buka ulang aplikasi." }
        }
        if (owner == null) Text("Login FLOWGEN untuk memakai alat ini.", color = Color(0xFFFF778F))
        if (Build.VERSION.SDK_INT < 28) Text("Browser sesi terpisah memerlukan Android 9 atau lebih baru. Draf manual tetap tersedia.", color = Color(0xFFFF778F))
        error?.let { Text(it, color = Color(0xFFFF778F)) }
        TextButton(onClick = { page = "manual" }, enabled = owner != null) { Text("Alat tambahan: draf manual") }
        HorizontalDivider()
        Text("Jika sebelumnya menjalankan mode API lama, jeda atau putuskan koneksi itu sebelum memakai browser agar dua mode tidak membalas bersamaan.", color = Color(0xFFA5A6B2), fontSize = 11.sp, lineHeight = 16.sp)
        TextButton(onClick = { page = "legacy" }, enabled = owner != null) { Text("Kelola / putuskan koneksi API lama", fontSize = 11.sp) }
    }
}

@Composable
internal fun TikTokBrowserIntro(enabled: Boolean, onOpen: () -> Unit) {
    Surface(color = Color(0xFF153638), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("TIKTOK AI REPLY · BROWSER", color = Color(0xFF39E4DB), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("Login langsung.\nInspeksi sebelum membalas.", color = Color.White, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
            Text("Tanpa App ID, Secret, domain/email bisnis, atau pendaftaran developer TikTok. FLOWGEN mengoperasikan elemen halaman yang dibuka, bukan endpoint TikTok tidak resmi.", color = Color.White, fontSize = 12.sp, lineHeight = 18.sp)
            Text("1. Login sendiri di TikTok dan buka profilmu.\n2. Tekan Inspeksi, lalu konfirmasikan akun.\n3. Buka postingan sendiri, pilih model dan isi fakta/FAQ.\n4. Tekan Kirim semua dengan AI, lalu setujui satu antrean. AI menyiapkan dan mengirim balasan yang aman; tinjauan satu per satu tetap opsional.", color = Color.White, fontSize = 12.sp, lineHeight = 20.sp)
            Button(onClick = onOpen, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF39E4DB), contentColor = Color.Black)) { Text("Buka browser TikTok") }
            Text("Eksperimental: struktur halaman TikTok dapat berubah atau menolak WebView. Login/identitas/target yang tidak dikenali akan menghentikan proses, bukan dianggap berhasil. Tidak melewati CAPTCHA atau pembatasan platform.", color = Color(0xFFCEDDDD), fontSize = 11.sp, lineHeight = 16.sp)
            Text("Hanya berjalan saat browser aktif pada satu postingan; bukan otomatisasi server 24 jam. Cookie tetap di perangkat. AI tetap memakai layanan Cloudflare FLOWGEN dengan persetujuan teks dan kuota yang sama. Gratis/login-only.", color = Color(0xFFCEDDDD), fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
fun AdminTikTokSection() {
    var legacy by remember { mutableStateOf(false) }
    if (legacy) {
        Column { TextButton(onClick = { legacy = false }) { Text("← Kembali ke mode browser") }; Box(Modifier.weight(1f)) { AdminTikTokApiSection() } }
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("TikTok · mode browser/inspeksi", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Mode utama tidak memerlukan TikTok developer app, App ID, Secret, callback, email bisnis atau pengaktifan API. Pengguna membuka Tools → TikTok AI Reply → Buka browser TikTok.", fontSize = 12.sp, lineHeight = 18.sp)
        Text("Model AI tetap berasal dari Provider Cloudflare yang ON. Login TikTok dan cookie berada di browser terpisah perangkat, tidak disalin ke server. Tidak ada layanan balasan browser yang berjalan di server saat aplikasi ditutup.", fontSize = 12.sp, lineHeight = 18.sp)
        Text("Inspeksi yang tidak cocok akan berhenti. Gunakan Salin inspeksi untuk laporan struktur tanpa isi komentar, data login atau HTML. Keberhasilan tes offline bukan bukti login/kirim nyata; lakukan penerimaan pada akun sendiri dengan persetujuan pemilik.", fontSize = 12.sp, lineHeight = 18.sp)
        HorizontalDivider()
        Text("Konfigurasi API lama dipertahankan hanya untuk pemeliharaan/menonaktifkan integrasi lama. Tidak diperlukan untuk mode browser.", fontSize = 11.sp, color = Color(0xFFA5A6B2))
        OutlinedButton(onClick = { legacy = true }) { Text("Pengaturan API lama (opsional)", fontSize = 11.sp) }
    }
}
