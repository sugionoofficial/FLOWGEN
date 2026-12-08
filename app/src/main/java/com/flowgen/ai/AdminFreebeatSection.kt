package com.flowgen.ai

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Toll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.FreebeatAccount
import com.flowgen.ai.account.FreebeatRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FbPanel = Color(0xFF17171C)
private val FbCard = Color(0xFF202027)
private val FbMuted = Color(0xFF96969F)
private val FbOk = Color(0xFF39FF88)
private val FbWarn = Color(0xFFFFB454)
private val FbRed = Color(0xFFFF3B47)

/**
 * Admin Center → Provider → Freebeat. Blok ringkas; ditekan → kartu akun Freebeat
 * muncul ke bawah, ditekan lagi → menciut (sama seperti ChatGPT/Cloudflare).
 * Tiap kartu: Login OAuth Freebeat (FreebeatLoginActivity), saldo, ON/OFF, hapus.
 * Akun aktif dipakai bergiliran oleh Freebeat Music (failover bila saldo habis).
 */
@Composable
internal fun FreebeatProviderBlock() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val accounts = remember { mutableStateListOf<FreebeatAccount>() }
    var loading by remember { mutableStateOf(true) }
    var busyId by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var newPendingId by remember { mutableStateOf("") }
    /** Email akun yang kode verifikasinya ditunggu (diisi admin sebelum Login). */
    var watchEmail by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<FreebeatAccount?>(null) }

    fun reload() {
        scope.launch {
            loading = true; error = ""
            runCatching { FreebeatRepository.accounts() }
                .onSuccess { accounts.clear(); accounts.addAll(it) }
                .onFailure { error = it.message ?: "Gagal memuat akun Freebeat." }
            loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }

    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val id = data?.getStringExtra(FreebeatLoginActivity.EXTRA_ACCOUNT_ID).orEmpty()
        val state = data?.getStringExtra(FreebeatLoginActivity.EXTRA_STATE).orEmpty()
        val wasNew = id.isNotEmpty() && id == newPendingId
        newPendingId = ""
        if (res.resultCode == Activity.RESULT_OK && state.isNotEmpty()) {
            scope.launch {
                busyId = id; error = ""; info = ""
                // Callback diproses di server; pastikan hasilnya (tunggu sebentar bila masih pending).
                var result = runCatching { FreebeatRepository.oauthResult(state) }.getOrNull()
                var tries = 0
                while (result?.result == "pending" && tries < 8) {
                    delay(1500); tries++
                    result = runCatching { FreebeatRepository.oauthResult(state) }.getOrNull()
                }
                when (result?.result) {
                    "connected" -> info = "Akun Freebeat ${result?.email.orEmpty()} terhubung & aktif.".replace("  ", " ")
                    "failed" -> {
                        error = result?.message.orEmpty().ifBlank { "Login Freebeat gagal." }
                        if (wasNew) runCatching { FreebeatRepository.delete(id) }
                    }
                    else -> error = "Hasil login belum terbaca. Tekan muat ulang."
                }
                busyId = ""
                reload()
            }
        } else if (wasNew) {
            // Login baru dibatalkan → kartu kosong tidak disisakan.
            scope.launch { runCatching { FreebeatRepository.delete(id) }; reload() }
        }
    }

    fun login(id: String) {
        scope.launch {
            busyId = id; error = ""; info = ""
            // Pantau kode verifikasi untuk email akun ini (banner mail masuk di
            // atas layar + cadangan tombol "ambil kode" di halaman login).
            val target = accounts.firstOrNull { it.id == id }?.email?.takeIf { it.isNotBlank() }
                ?: watchEmail.trim()
            if (target.isNotBlank()) runCatching { com.flowgen.ai.mail.MailWatch.start(context, target) }
            runCatching { FreebeatRepository.oauthStart(id) }
                .onSuccess { start ->
                    runCatching {
                        loginLauncher.launch(
                            FreebeatLoginActivity.intent(context, id, start.authorizeUrl, start.redirectUri, start.state)
                        )
                    }.onFailure { Toast.makeText(context, "Tidak bisa membuka login Freebeat.", Toast.LENGTH_SHORT).show() }
                }
                .onFailure {
                    error = it.message ?: "Gagal memulai login Freebeat."
                    if (id == newPendingId) {
                        newPendingId = ""
                        runCatching { FreebeatRepository.delete(id) }
                        reload()
                    }
                }
            busyId = ""
        }
    }

    fun addAccount() {
        scope.launch {
            busyId = "new"; error = ""; info = ""
            runCatching { FreebeatRepository.create("Freebeat #${accounts.size + 1}") }
                .onSuccess { id -> newPendingId = id; busyId = ""; login(id) }
                .onFailure { error = it.message ?: "Gagal menambah akun."; busyId = "" }
        }
    }

    fun checkBalance(id: String?) {
        scope.launch {
            busyId = id ?: "balance"; error = ""; info = ""
            runCatching { FreebeatRepository.checkBalance(id) }
                .onSuccess { info = "Saldo Freebeat diperbarui." }
                .onFailure { error = it.message ?: "Gagal cek saldo." }
            busyId = ""
            reload()
        }
    }

    val activeCount = accounts.count { it.isActive && it.status == "connected" && it.generateAccess }
    val totalBalance = accounts.filter { it.isActive && it.status == "connected" }.mapNotNull { it.balance }.sum()

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FbPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(FreebeatPurple, FreebeatPink))),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Freebeat", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Freebeat Music · OAuth · ${accounts.size} akun" +
                        (if (accounts.isNotEmpty()) " · $activeCount aktif" else "") +
                        (if (totalBalance > 0) " · ${formatCredits(totalBalance)} kredit" else ""),
                    color = FbMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                if (activeCount > 0) "ON" else "OFF",
                color = if (activeCount > 0) FbOk else FbMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = FbMuted, modifier = Modifier.size(20.dp))
        }

        if (expanded) {
            if (loading && accounts.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = FreebeatPink, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Memuat akun…", color = FbMuted, fontSize = 10.sp)
                }
            } else if (accounts.isEmpty()) {
                Text("Belum ada akun Freebeat. Tekan \"Tambah akun\" lalu login & setujui akses FLOWGEN.", color = FbMuted, fontSize = 10.sp, lineHeight = 13.sp)
            }
            // Email yang sedang didaftarkan (dipakai memantau kode verifikasi dari
            // kotak masuk: kode tampil mengambang di atas layar & tinggal disalin).
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = watchEmail,
                    onValueChange = { watchEmail = it.trim() },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = {
                        Text(
                            "Email akun Freebeat (untuk kode verifikasi)",
                            color = FbMuted.copy(alpha = 0.8f), fontSize = 9.sp
                        )
                    },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp, color = Color.White),
                    shape = RoundedCornerShape(8.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = FreebeatPink,
                        unfocusedBorderColor = Color(0x33FFFFFF),
                        focusedContainerColor = FbCard,
                        unfocusedContainerColor = FbCard,
                        cursorColor = FreebeatPink
                    )
                )
                if (watchEmail.isNotBlank()) {
                    Surface(
                        onClick = {
                            com.flowgen.ai.mail.MailWatch.start(context, watchEmail)
                            info = "Memantau kode verifikasi untuk ${watchEmail.trim()} (30 menit)."
                        },
                        color = FreebeatPink.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.height(34.dp)
                    ) {
                        Box(Modifier.padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
                            Text("PANTAU", color = FreebeatPink, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
            accounts.forEachIndexed { i, a ->
                FreebeatAccountCard(
                    index = i, account = a, busy = busyId == a.id,
                    onLogin = { login(a.id) },
                    onBalance = { checkBalance(a.id) },
                    onToggle = { on ->
                        scope.launch {
                            busyId = a.id; error = ""
                            runCatching { FreebeatRepository.setActive(a.id, on) }
                                .onSuccess { if (i < accounts.size) accounts[i] = a.copy(isActive = on) }
                                .onFailure { error = it.message ?: "Gagal mengubah status." }
                            busyId = ""
                        }
                    },
                    onDelete = { confirmDelete = a }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    onClick = { addAccount() }, enabled = busyId.isEmpty(),
                    color = Color.Transparent, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f).height(32.dp)
                ) {
                    Row(
                        Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(FreebeatPurple, FreebeatPink))),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (busyId == "new") CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                        else Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Tambah akun Freebeat", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    onClick = { checkBalance(null) }, enabled = busyId.isEmpty() && accounts.any { it.status == "connected" },
                    color = FbCard, shape = RoundedCornerShape(8.dp), modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (busyId == "balance") CircularProgressIndicator(color = FreebeatPink, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                        else Icon(Icons.Default.Toll, "Cek saldo", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
                Surface(
                    onClick = { reload() }, color = FbCard, shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (loading) CircularProgressIndicator(color = FreebeatPink, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                        else Icon(Icons.Default.Refresh, "Muat ulang", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
            }
            if (error.isNotBlank()) Text(error, color = FbRed, fontSize = 10.sp, lineHeight = 13.sp)
            if (info.isNotBlank()) Text(info, color = FbOk, fontSize = 10.sp, lineHeight = 13.sp)
            Text(
                "Akun aktif dipakai bergiliran oleh Freebeat Music; bila saldo habis otomatis pindah ke akun lain. Bila sesi berakhir, tekan \"Login ulang\".",
                color = FbMuted, fontSize = 8.sp, lineHeight = 11.sp
            )
        }
    }

    confirmDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = FbPanel,
            title = { Text("Hapus akun Freebeat?", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = { Text(a.email.ifBlank { a.label.ifBlank { "Akun ini" } } + " akan dihapus dari FLOWGEN.", color = FbMuted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        busyId = a.id
                        runCatching { FreebeatRepository.delete(a.id) }.onFailure { error = it.message ?: "Gagal menghapus." }
                        busyId = ""
                        reload()
                    }
                }) { Text("HAPUS", color = FbRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("BATAL", color = Color.White) } }
        )
    }
}

internal fun formatCredits(value: Double): String =
    if (value % 1.0 == 0.0) "%,d".format(value.toLong()) else "%,.1f".format(value)

@Composable
private fun FreebeatAccountCard(
    index: Int,
    account: FreebeatAccount,
    busy: Boolean,
    onLogin: () -> Unit,
    onBalance: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val limited = account.limitedUntil.isNotBlank() && runCatching {
        java.time.OffsetDateTime.parse(account.limitedUntil).toInstant().toEpochMilli() > System.currentTimeMillis()
    }.getOrDefault(false)
    // Freebeat bisa mencabut "connection" OAuth-nya sendiri walau access token
    // kita masih berlaku. Deteksi dari last_error supaya admin tahu harus login ulang.
    val connectionLost = account.lastError.contains("Koneksi akun Freebeat", true)
    val (label, color) = when {
        account.status == "pending" -> "BELUM LOGIN" to FbMuted
        connectionLost -> "PERLU LOGIN ULANG" to FbRed
        account.status == "expired" -> "SESI BERAKHIR" to FbRed
        account.status == "error" -> "ERROR" to FbRed
        !account.generateAccess -> "TANPA IZIN GENERATE" to FbWarn
        limited -> "SALDO HABIS" to FbWarn
        !account.isActive -> "OFF" to FbMuted
        else -> "AKTIF" to FbOk
    }
    val connected = account.status == "connected"
    val needLogin = !connected || connectionLost
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FbCard)
            .border(1.dp, if (label == "AKTIF") FreebeatPink.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val initial = account.email.firstOrNull()?.uppercaseChar()?.toString() ?: "${index + 1}"
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(Brush.linearGradient(listOf(FreebeatPurple, FreebeatPink))),
                contentAlignment = Alignment.Center
            ) { Text(initial, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Email satu baris tegas (softWrap=false): dulu teks panjang terlipat
                // ke bawah sehingga blok akun jadi tinggi dan berantakan.
                Text(
                    account.email.ifBlank { account.label.ifBlank { "Akun Freebeat #${index + 1}" } },
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 4.dp, vertical = 1.dp)) {
                        Text(
                            label, color = color, fontSize = 7.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
                        )
                    }
                    account.balance?.let {
                        Text(
                            "${formatCredits(it)} kredit", color = FreebeatCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.clickable(enabled = connected && !busy, onClick = onBalance)
                        )
                    }
                    if (account.useCount > 0) Text(
                        "${account.useCount}×", color = FbMuted, fontSize = 8.sp,
                        maxLines = 1, softWrap = false
                    )
                }
            }
            if (busy) {
                CircularProgressIndicator(color = FreebeatPink, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            } else {
                // Tombol kanan dibuat ringkas: label teks hanya saat perlu login,
                // selebihnya ikon — supaya email di kiri tetap dapat ruang lega.
                Surface(
                    onClick = onLogin,
                    color = if (needLogin) FreebeatPink else Color.Transparent,
                    shape = RoundedCornerShape(7.dp), modifier = Modifier.height(24.dp)
                ) {
                    Row(
                        Modifier.padding(horizontal = if (needLogin) 8.dp else 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Login, "Login ulang",
                            tint = if (needLogin) Color.White else FreebeatPurple, modifier = Modifier.size(13.dp)
                        )
                        if (needLogin) {
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (account.status == "pending") "Login" else "Login ulang",
                                color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, softWrap = false
                            )
                        }
                    }
                }
                if (connected) {
                    Switch(
                        checked = account.isActive, onCheckedChange = onToggle,
                        colors = SwitchDefaults.colors(checkedTrackColor = FreebeatPink),
                        modifier = Modifier.scale(0.66f).height(22.dp)
                    )
                } else Spacer(Modifier.width(4.dp))
                Box(Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onDelete), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.DeleteOutline, "Hapus", tint = FbMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (connected && !connectionLost) {
            Text(
                when {
                    account.autoRenew -> "Sesi otomatis diperpanjang (refresh token aktif)"
                    account.accessValidSeconds != null ->
                        "Sesi tanpa perpanjangan otomatis · akses berlaku ${account.accessValidSeconds / 60} menit lagi"
                    else -> "Sesi tanpa perpanjangan otomatis — login ulang bila generate ditolak"
                },
                color = if (account.autoRenew) FbMuted else FbWarn,
                fontSize = 7.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
            )
        }
        if (account.lastError.isNotBlank() && label != "AKTIF") {
            Text(account.lastError, color = FbMuted, fontSize = 8.sp, lineHeight = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
