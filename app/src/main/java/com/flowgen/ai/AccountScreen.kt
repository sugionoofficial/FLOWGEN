package com.flowgen.ai

import android.content.Context
import org.json.JSONArray
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val AccountBg = Color(0xFF09090B)
private val AccountPanel = Color(0xFF17171C)
private val AccountAccent = Color(0xFFFF3038)
private val AccountMuted = Color(0xFF96969F)

@Composable
fun AccountHubScreen(padding: androidx.compose.foundation.layout.PaddingValues, onOpenGoogleFlow: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.getSharedPreferences("flowgen_machine_accounts", Context.MODE_PRIVATE)
    }
    val accounts = remember {
        mutableStateListOf<String>().apply {
            val saved = runCatching {
                val json = JSONArray(preferences.getString("google_flow_accounts", "[]"))
                List(json.length()) { index -> json.optString(index) }
                    .filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
            addAll(saved)
        }
    }
    var googleFlowSelected by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var newEmail by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    fun persistAccounts() {
        val json = JSONArray()
        accounts.forEach { json.put(it) }
        preferences.edit().putString("google_flow_accounts", json.toString()).apply()
    }

    Column(
        Modifier.fillMaxSize().background(AccountBg).padding(padding)
            .verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (!googleFlowSelected) {
            Text("AKUN", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black)
            Text("Pilih mesin yang ingin dikelola. Setiap mesin dapat memiliki daftar akun tersendiri.", color = AccountMuted, fontSize = 13.sp)
            Card(
                modifier = Modifier.fillMaxWidth().clickable { googleFlowSelected = true },
                colors = CardDefaults.cardColors(containerColor = AccountPanel),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(52.dp).background(AccountAccent.copy(alpha = 0.14f), RoundedCornerShape(15.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = AccountAccent, modifier = Modifier.size(30.dp))
                    }
                    Spacer(Modifier.size(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("GOOGLE FLOW", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("Kelola daftar akun Google Flow", color = AccountMuted, fontSize = 12.sp)
                        Text("${accounts.size} akun tersimpan", color = AccountAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Icon(Icons.Default.ArrowBack, contentDescription = "Buka Google Flow", tint = AccountMuted)
                }
            }
            Text("Mesin lain dapat ditambahkan pada tahap pengembangan berikutnya.", color = AccountMuted, fontSize = 12.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { googleFlowSelected = false }) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Kembali", tint = Color.White)
                }
                Column {
                    Text("GOOGLE FLOW", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                    Text("PENGELOLAAN AKUN", color = AccountAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                }
            }
            Text("Daftar akun Google yang ingin Anda gunakan untuk membuka Google Flow.", color = AccountMuted, fontSize = 13.sp)
            Button(
                onClick = { newEmail = ""; message = null; showAddDialog = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AccountAccent),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.AccountCircle, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Tambah akun Google", fontWeight = FontWeight.Bold)
            }
            if (accounts.isEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = AccountPanel), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.AccountCircle, contentDescription = null, tint = AccountMuted, modifier = Modifier.size(34.dp))
                        Text("Belum ada akun", color = Color.White, fontWeight = FontWeight.Bold)
                        Text("Tambahkan email akun Google untuk membuat daftar akun.", color = AccountMuted, fontSize = 12.sp)
                    }
                }
            } else {
                accounts.forEachIndexed { index, email ->
                    Card(colors = CardDefaults.cardColors(containerColor = AccountPanel), shape = RoundedCornerShape(16.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null, tint = AccountAccent, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.size(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(email, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Ketuk Buka untuk masuk ke Google Flow", color = AccountMuted, fontSize = 10.sp)
                            }
                            TextButton(onClick = onOpenGoogleFlow) {
                                Text("Buka", color = AccountAccent, fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = {
                                accounts.removeAt(index)
                                persistAccounts()
                            }) {
                                Icon(Icons.Default.Delete, contentDescription = "Hapus akun", tint = Color(0xFFFF777D))
                            }
                        }
                    }
                }
            }
            Surface(color = Color(0xFF241A1B), shape = RoundedCornerShape(12.dp)) {
                Text(
                    "Catatan keamanan: FLOWGEN hanya menyimpan alamat email sebagai label daftar. Password dan kode verifikasi Google tidak disimpan. Login dan sesi Google tetap dikelola oleh browser.",
                    color = Color(0xFFFFC4C6),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(13.dp)
                )
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = AccountPanel,
            title = { Text("Tambah akun Google", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Masukkan alamat email sebagai identitas akun. Login Google dilakukan setelah akun ditambahkan.", color = AccountMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = newEmail,
                        onValueChange = { newEmail = it; message = null },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Email Google") }
                    )
                    message?.let { Text(it, color = Color(0xFFFF777D), fontSize = 11.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val email = newEmail.trim()
                    when {
                        !android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() -> message = "Format email tidak valid."
                        accounts.any { it.equals(email, ignoreCase = true) } -> message = "Email ini sudah ada dalam daftar."
                        else -> {
                            accounts.add(email)
                            persistAccounts()
                            showAddDialog = false
                            newEmail = ""
                        }
                    }
                }) { Text("Simpan", color = AccountAccent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Batal", color = AccountMuted) }
            }
        )
    }
}
