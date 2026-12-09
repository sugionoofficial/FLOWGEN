package com.flowgen.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val AccountBg = Color(0xFF09090B)
private val AccountPanel = Color(0xFF17171C)
private val AccountAccent = Color(0xFFFF3038)
private val AccountMuted = Color(0xFF96969F)

@Composable
fun AccountHubScreen(
    padding: androidx.compose.foundation.layout.PaddingValues,
    onOpenGoogleFlow: () -> Unit
) {
    val context = LocalContext.current
    val accounts = rememberFlowAccounts(context)
    var googleFlowSelected by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingDeleteSlot by remember { mutableStateOf<Int?>(null) }

    fun browserIntent(account: GoogleFlowAccount, clearSession: Boolean = false, signinOnly: Boolean = false): Intent {
        val activityClass = FlowSlots.browserActivity(account.slot)
        return Intent(context, activityClass).apply {
            putExtra(GoogleFlowBrowserActivity.EXTRA_EMAIL, account.email)
            putExtra(GoogleFlowBrowserActivity.EXTRA_CLEAR_SESSION, clearSession)
            putExtra(GoogleFlowBrowserActivity.EXTRA_SIGNIN_ONLY, signinOnly)
        }
    }

    val deleteSessionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val slot = pendingDeleteSlot
        if (result.resultCode == Activity.RESULT_OK && slot != null) {
            GoogleFlowAccountStore.removeBySlot(context, slot)
            message = "Akun dan data sesi browser berhasil dihapus."
        } else if (slot != null) {
            message = "Sesi belum berhasil dibersihkan. Akun tetap disimpan."
        }
        pendingDeleteSlot = null
    }

    // Tangkap hasil saat browser Google Flow kembali agar email/credit yang
    // baru disimpan di sesi langsung muncul di daftar akun.
    var lastLaunchedSlot by remember { mutableStateOf<Int?>(null) }
    val browserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        // Browser slot closed → read email + credit of that account in the
        // background (after its process released the browser activity).
        lastLaunchedSlot?.let { GoogleFlowAccountSync.syncSlot(context, it, delayMs = 3_000L, force = true) }
        lastLaunchedSlot = null
    }

    // Opening the Google Flow account list refreshes every account in the background.
    LaunchedEffect(googleFlowSelected) {
        if (googleFlowSelected) GoogleFlowAccountSync.syncAll(context)
    }
    // Live status of the background sync (written by the account processes).
    var syncStatus by remember { mutableStateOf(org.json.JSONObject()) }
    LaunchedEffect(googleFlowSelected) {
        while (googleFlowSelected) {
            syncStatus = GoogleFlowAccountSync.readStatus(context)
            kotlinx.coroutines.delay(1_500L)
        }
    }

    Column(
        Modifier.fillMaxSize().background(AccountBg).padding(padding)
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!googleFlowSelected) {
            Text("AKUN", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Text("Pilih mesin yang ingin dikelola. Setiap mesin dapat memiliki daftar akun tersendiri.", color = AccountMuted, fontSize = 11.sp)
            // Grid 2 kolom: setiap baris memuat 2 fitur akun (mesin). Slot kedua
            // disiapkan untuk mesin berikutnya.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    modifier = Modifier.weight(1f).clickable { googleFlowSelected = true },
                    colors = CardDefaults.cardColors(containerColor = AccountPanel),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier.size(32.dp).background(AccountAccent.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = AccountAccent, modifier = Modifier.size(20.dp))
                        }
                        Text("GOOGLE FLOW", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(accounts.size.toString() + " akun tersimpan", color = AccountAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = AccountPanel.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier.size(32.dp).background(AccountMuted.copy(alpha = 0.12f), RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null, tint = AccountMuted, modifier = Modifier.size(20.dp))
                        }
                        Text("SEGERA HADIR", color = AccountMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Mesin berikutnya", color = AccountMuted, fontSize = 10.sp)
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { googleFlowSelected = false }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Kembali", tint = Color.White)
                }
                Column {
                    Text("GOOGLE FLOW", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    Text("PENGELOLAAN AKUN", color = AccountAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                }
            }
            Text("Setiap akun dibuka dalam proses browser dan penyimpanan WebView yang terpisah.", color = AccountMuted, fontSize = 11.sp)
            run {
                val tier = FlowPlanLimits.currentTier()
                val planMax = FlowPlanLimits.currentMaxAccounts()
                val limitLabel = if (FlowPlanLimits.isUnlimited(tier)) "tanpa batas" else "maks $planMax"
                Text(
                    if (tier == FlowPlanTier.NONE)
                        "${accounts.size} akun terdaftar • Tanpa paket: maks $planMax akun Google"
                    else
                        "${accounts.size} akun terdaftar • Paket ${tier.label}: $limitLabel",
                    color = AccountAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold
                )
            }
            Button(
                onClick = {
                    message = null
                    // Batas akun sesuai paket langganan (Premium 10, Pertamax 20, Turbo tanpa batas).
                    val planMax = FlowPlanLimits.currentMaxAccounts()
                    if (accounts.size >= planMax) {
                        val tier = FlowPlanLimits.currentTier()
                        message = if (tier == FlowPlanTier.NONE)
                            "Akun gratis hanya bisa menambah $planMax akun Google. Berlangganan paket untuk menambah lebih banyak akun."
                        else
                            "Paket ${tier.label} maksimal $planMax akun Google Flow. Upgrade paket untuk menambah akun."
                        return@Button
                    }
                    val (account, error) = GoogleFlowAccountStore.create(context)
                    if (account == null) message = error
                    else {
                        // Langsung ke kartu login Google; setelah login sukses
                        // kembali ke FLOWGEN tanpa menampilkan halaman depan Flow.
                        lastLaunchedSlot = account.slot
                        browserLauncher.launch(browserIntent(account, signinOnly = true))
                    }
                },
                modifier = Modifier.fillMaxWidth().height(38.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccountAccent),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Tambah akun Google", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            if (accounts.isEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = AccountPanel), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.AccountCircle, contentDescription = null, tint = AccountMuted, modifier = Modifier.size(34.dp))
                        Text("Belum ada akun", color = Color.White, fontWeight = FontWeight.Bold)
                        Text("Tekan Tambah akun Google untuk membuat slot akun dan lanjut login.", color = AccountMuted, fontSize = 12.sp)
                    }
                }
            } else {
                accounts.forEach { account ->
                    Card(colors = CardDefaults.cardColors(containerColor = AccountPanel), shape = RoundedCornerShape(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null, tint = AccountAccent, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.size(8.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    account.email.ifBlank { "Akun #${account.slot + 1}" },
                                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "Credit: " + (account.creditNumber.takeIf { it >= 0 }?.toString() ?: "—") +
                                        "  •  Slot " + (account.slot + 1) + (if (account.email.isBlank()) " • belum login" else ""),
                                    color = AccountAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1
                                )
                                val st = syncStatus.optJSONObject(account.slot.toString())
                                if (st != null) {
                                    val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(st.optLong("t")))
                                    Text(
                                        "Sinkron $time: " + st.optString("msg"),
                                        color = if (st.optString("phase") == "OK") Color(0xFF7BE0A0) else Color(0xFFFFC46B),
                                        fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            TextButton(
                                enabled = account in accounts.take(FlowPlanLimits.currentMaxAccounts()),
                                onClick = {
                                    lastLaunchedSlot = account.slot
                                    browserLauncher.launch(browserIntent(account))
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("Buka", color = AccountAccent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            IconButton(
                                onClick = {
                                    pendingDeleteSlot = account.slot
                                    deleteSessionLauncher.launch(browserIntent(account, clearSession = true))
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Hapus akun dan sesi", tint = Color(0xFFFF777D), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            if (accounts.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = {
                        GoogleFlowAccountSync.syncAll(context, force = true)
                        message = "Sinkron email & credit dimulai di balik layar…"
                    }, modifier = Modifier.weight(1f)) {
                        Text("SINKRON SEKARANG", color = AccountAccent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    TextButton(onClick = {
                        val log = GoogleFlowAccountSync.readStatus(context).toString(2)
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("FLOWGEN sync log", log))
                        message = "Log sinkron disalin. Tempelkan ke chat untuk dianalisis."
                    }, modifier = Modifier.weight(1f)) {
                        Text("SALIN LOG SINKRON", color = AccountMuted, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }
            if (!message.isNullOrBlank()) {
                Text(message.orEmpty(), color = AccountAccent, fontSize = 11.sp)
            }
            Surface(color = Color(0xFF241A1B), shape = RoundedCornerShape(12.dp)) {
                Text(
                    "Login dilakukan di WebView internal FLOWGEN. Cookie dan penyimpanan browser dipisahkan per akun melalui proses Android yang berbeda. Google dapat membatasi login pada WebView tertanam; jika ditolak, FLOWGEN tidak mencoba melewati pembatasan tersebut.",
                    color = Color(0xFFFFC4C6),
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }

}
