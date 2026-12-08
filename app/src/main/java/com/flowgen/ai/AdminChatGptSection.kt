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
import androidx.compose.material.icons.filled.Refresh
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
import com.flowgen.ai.account.ChatGptAccount
import com.flowgen.ai.account.ChatGptRepository
import kotlinx.coroutines.launch

private val GptGreen = Color(0xFF10A37F)
private val GptPanel = Color(0xFF17171C)
private val GptCard = Color(0xFF202027)
private val GptMuted = Color(0xFF96969F)
private val GptOk = Color(0xFF39FF88)
private val GptWarn = Color(0xFFFFB454)
private val GptRed = Color(0xFFFF3B47)

/**
 * Admin Center → Provider → ChatGPT. Blok ringkas; ditekan → daftar kartu login
 * akun ChatGPT muncul ke bawah (sama seperti Cloudflare), ditekan lagi → menciut.
 * Tiap kartu: login Google seperti biasa (ChatGptLoginActivity), ON/OFF, hapus.
 */
@Composable
internal fun ChatGptProviderBlock() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val accounts = remember { mutableStateListOf<ChatGptAccount>() }
    var loading by remember { mutableStateOf(true) }
    var busyId by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var newPendingId by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<ChatGptAccount?>(null) }

    fun reload() {
        scope.launch {
            loading = true; error = ""
            runCatching { ChatGptRepository.list() }
                .onSuccess { accounts.clear(); accounts.addAll(it) }
                .onFailure { error = it.message ?: "Gagal memuat akun ChatGPT." }
            loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }

    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val id = data?.getStringExtra(ChatGptLoginActivity.EXTRA_ACCOUNT_ID).orEmpty()
        val wasNew = id.isNotEmpty() && id == newPendingId
        newPendingId = ""
        if (res.resultCode == Activity.RESULT_OK && data != null && id.isNotEmpty()) {
            val email = data.getStringExtra(ChatGptLoginActivity.EXTRA_EMAIL).orEmpty()
            val cookies = data.getStringExtra(ChatGptLoginActivity.EXTRA_COOKIES).orEmpty()
            scope.launch {
                busyId = id; error = ""; info = ""
                runCatching { ChatGptRepository.saveSession(id, email, cookies) }
                    .onSuccess { info = "Akun ChatGPT $email tersimpan & aktif." }
                    .onFailure { error = it.message ?: "Gagal menyimpan sesi ChatGPT." }
                busyId = ""
                reload()
            }
        } else if (wasNew) {
            // Login baru dibatalkan → kartu kosong tidak disisakan.
            scope.launch { runCatching { ChatGptRepository.delete(id) }; reload() }
        }
    }

    fun login(id: String) {
        runCatching { loginLauncher.launch(ChatGptLoginActivity.intent(context, id)) }
            .onFailure { Toast.makeText(context, "Tidak bisa membuka login ChatGPT.", Toast.LENGTH_SHORT).show() }
    }

    fun addAccount() {
        scope.launch {
            busyId = "new"; error = ""; info = ""
            runCatching { ChatGptRepository.create("ChatGPT #${accounts.size + 1}") }
                .onSuccess { id -> newPendingId = id; login(id) }
                .onFailure { error = it.message ?: "Gagal menambah akun." }
            busyId = ""
        }
    }

    val activeCount = accounts.count { it.isActive && it.status == "active" && it.hasSession }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(GptPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(GptGreen.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) { Text("✦", color = GptGreen, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("ChatGPT", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Chat-GPT · Login Google · ${accounts.size} akun" + if (accounts.isNotEmpty()) " · $activeCount aktif" else "",
                    color = GptMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                if (activeCount > 0) "ON" else "OFF",
                color = if (activeCount > 0) GptOk else GptMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = GptMuted, modifier = Modifier.size(20.dp))
        }

        if (expanded) {
            if (loading && accounts.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = GptGreen, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Memuat akun…", color = GptMuted, fontSize = 10.sp)
                }
            } else if (accounts.isEmpty()) {
                Text("Belum ada akun ChatGPT. Tekan \"Tambah akun\" lalu login dengan Google.", color = GptMuted, fontSize = 10.sp, lineHeight = 13.sp)
            }
            accounts.forEachIndexed { i, a ->
                ChatGptAccountCard(
                    index = i, account = a, busy = busyId == a.id,
                    onLogin = { login(a.id) },
                    onToggle = { on ->
                        scope.launch {
                            busyId = a.id; error = ""
                            runCatching { ChatGptRepository.setActive(a.id, on) }
                                .onSuccess { accounts[i] = a.copy(isActive = on) }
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
                    color = GptGreen, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f).height(32.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        if (busyId == "new") CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
                        else Icon(Icons.Default.Add, null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Tambah akun ChatGPT", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    onClick = { reload() }, color = GptCard, shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (loading) CircularProgressIndicator(color = GptGreen, strokeWidth = 2.dp, modifier = Modifier.size(13.dp))
                        else Icon(Icons.Default.Refresh, "Muat ulang", tint = Color.White, modifier = Modifier.size(15.dp))
                    }
                }
            }
            if (error.isNotBlank()) Text(error, color = GptRed, fontSize = 10.sp, lineHeight = 13.sp)
            if (info.isNotBlank()) Text(info, color = GptOk, fontSize = 10.sp, lineHeight = 13.sp)
            Text(
                "Akun yang aktif dipakai bergiliran oleh Chat-GPT. Bila sesi berakhir, tekan \"Login ulang\".",
                color = GptMuted, fontSize = 8.sp, lineHeight = 11.sp
            )
        }
    }

    confirmDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = GptPanel,
            title = { Text("Hapus akun ChatGPT?", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = { Text(a.email.ifBlank { a.label.ifBlank { "Akun ini" } } + " akan dihapus dari FLOWGEN.", color = GptMuted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch {
                        busyId = a.id
                        runCatching { ChatGptRepository.delete(a.id) }.onFailure { error = it.message ?: "Gagal menghapus." }
                        busyId = ""
                        reload()
                    }
                }) { Text("HAPUS", color = GptRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("BATAL", color = Color.White) } }
        )
    }
}

@Composable
private fun ChatGptAccountCard(
    index: Int,
    account: ChatGptAccount,
    busy: Boolean,
    onLogin: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val limited = account.limitedUntil.isNotBlank() && runCatching {
        java.time.OffsetDateTime.parse(account.limitedUntil).toInstant().toEpochMilli() > System.currentTimeMillis()
    }.getOrDefault(false)
    val (label, color) = when {
        !account.hasSession || account.status == "pending" -> "BELUM LOGIN" to GptMuted
        account.status == "expired" -> "SESI BERAKHIR" to GptRed
        account.status == "error" -> "ERROR" to GptRed
        limited -> "LIMIT" to GptWarn
        !account.isActive -> "OFF" to GptMuted
        else -> "AKTIF" to GptOk
    }
    val needLogin = !account.hasSession || account.status != "active"
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(GptCard)
            .border(1.dp, if (label == "AKTIF") GptGreen.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(10.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val initial = account.email.firstOrNull()?.uppercaseChar()?.toString() ?: "${index + 1}"
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(Brush.linearGradient(listOf(GptGreen, Color(0xFF0B6E56)))),
            contentAlignment = Alignment.Center
        ) { Text(initial, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                account.email.ifBlank { account.label.ifBlank { "Akun ChatGPT #${index + 1}" } },
                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                    Text(label, color = color, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
                if (account.useCount > 0) Text("${account.useCount}× dipakai", color = GptMuted, fontSize = 8.sp)
            }
        }
        if (busy) {
            CircularProgressIndicator(color = GptGreen, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        } else {
            Surface(
                onClick = onLogin,
                color = if (needLogin) GptGreen else GptGreen.copy(alpha = 0.16f),
                shape = RoundedCornerShape(7.dp), modifier = Modifier.height(26.dp)
            ) {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Login, null, tint = if (needLogin) Color.White else GptGreen, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (account.hasSession) "Login ulang" else "Login",
                        color = if (needLogin) Color.White else GptGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
            if (account.hasSession) {
                Switch(
                    checked = account.isActive, onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(checkedTrackColor = GptGreen),
                    modifier = Modifier.scale(0.66f).height(22.dp)
                )
            } else Spacer(Modifier.width(4.dp))
            Box(Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onDelete), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.DeleteOutline, "Hapus", tint = GptMuted, modifier = Modifier.size(16.dp))
            }
        }
    }
}
