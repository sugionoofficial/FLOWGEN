package com.flowgen.ai

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray

private val GenerateBg = Color(0xFF09090B)
private val GeneratePanel = Color(0xFF17171C)
private val GenerateAccent = Color(0xFFFF3038)
private val GenerateMuted = Color(0xFF96969F)

@Composable
fun GoogleFlowGenerateScreen(
    padding: PaddingValues,
    onOpenGoogleFlow: () -> Unit,
    enabled: Boolean
) {
    val context = LocalContext.current
    val savedAccounts = remember(context) {
        runCatching {
            val json = JSONArray(
                context.getSharedPreferences("flowgen_machine_accounts", Context.MODE_PRIVATE)
                    .getString("google_flow_accounts", "[]")
            )
            List(json.length()) { index -> json.optString(index) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }
    val selectedAccounts = remember(savedAccounts) {
        mutableStateListOf<String>().apply { addAll(savedAccounts) }
    }
    var prompt by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("Text to Video") }
    var ratio by remember { mutableStateOf("16:9") }
    var outputCount by remember { mutableStateOf("1") }
    var showLaunchConfirmation by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().background(GenerateBg).padding(padding)
            .verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("GENERATE", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black)
            Text("GOOGLE FLOW WORKSPACE", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
            Text("Atur prompt dan akun yang akan digunakan untuk proses pembuatan.", color = GenerateMuted, fontSize = 12.sp)
        }

        if (!enabled) {
            GenerateInfoCard("Google Flow sedang dinonaktifkan", "Aktifkan Google Flow melalui konfigurasi fitur sebelum menggunakan halaman ini.")
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AccountCircle, contentDescription = null, tint = GenerateAccent)
                        Spacer(Modifier.size(8.dp))
                        Text("AKUN GOOGLE FLOW", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Surface(color = GenerateAccent.copy(alpha = 0.13f), shape = RoundedCornerShape(20.dp)) {
                            Text("${selectedAccounts.size} dipilih", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                        }
                    }
                    if (savedAccounts.isEmpty()) {
                        Text("Belum ada akun. Tambahkan akun melalui menu AKUN → Google Flow.", color = GenerateMuted, fontSize = 12.sp)
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                selectedAccounts.clear()
                                selectedAccounts.addAll(savedAccounts)
                            }) {
                                Text("PILIH SEMUA", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { selectedAccounts.clear() }) {
                                Text("KOSONGKAN", color = GenerateMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text("Pilih akun yang akan disiapkan untuk workflow. Sesi browser terpisah dan pemrosesan paralel belum aktif.", color = GenerateMuted, fontSize = 11.sp)
                        savedAccounts.forEach { email ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (selectedAccounts.contains(email)) selectedAccounts.remove(email)
                                    else selectedAccounts.add(email)
                                }.padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = selectedAccounts.contains(email),
                                    onCheckedChange = { checked ->
                                        if (checked && !selectedAccounts.contains(email)) selectedAccounts.add(email)
                                        if (!checked) selectedAccounts.remove(email)
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = GenerateAccent, uncheckedColor = GenerateMuted)
                                )
                                Text(email, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = GenerateAccent)
                        Spacer(Modifier.size(8.dp))
                        Text("PENGATURAN GENERATE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Text("MODE", color = GenerateMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Text to Video", "Image to Video").forEach { option ->
                            FilterChip(
                                selected = mode == option,
                                onClick = { mode = option },
                                label = { Text(option, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GenerateAccent.copy(alpha = 0.18f),
                                    selectedLabelColor = Color.White,
                                    labelColor = GenerateMuted
                                )
                            )
                        }
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Prompt") },
                        placeholder = { Text("Jelaskan video yang ingin dibuat...") },
                        minLines = 4,
                        maxLines = 7,
                        shape = RoundedCornerShape(13.dp)
                    )
                    Text(
                        "${prompt.length} karakter",
                        color = GenerateMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.align(Alignment.End)
                    )
                    Text("ASPECT RATIO", color = GenerateMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("16:9", "9:16", "1:1").forEach { option ->
                            FilterChip(
                                selected = ratio == option,
                                onClick = { ratio = option },
                                label = { Text(option) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GenerateAccent.copy(alpha = 0.18f),
                                    selectedLabelColor = Color.White,
                                    labelColor = GenerateMuted
                                )
                            )
                        }
                    }
                    Text("JUMLAH OUTPUT", color = GenerateMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("1", "2", "3", "4").forEach { option ->
                            FilterChip(
                                selected = outputCount == option,
                                onClick = { outputCount = option },
                                label = { Text(option) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GenerateAccent.copy(alpha = 0.18f),
                                    selectedLabelColor = Color.White,
                                    labelColor = GenerateMuted
                                )
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { showLaunchConfirmation = true },
                enabled = selectedAccounts.isNotEmpty() && prompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GenerateAccent,
                    disabledContainerColor = Color(0xFF633035)
                ),
                shape = RoundedCornerShape(13.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("LANJUT KE GOOGLE FLOW", fontWeight = FontWeight.Bold)
            }
            Text(
                "Tahap ini menyiapkan tampilan kontrol dan pilihan akun. Tombol di atas hanya membuka situs resmi Google Flow; prompt, pilihan akun, dan jumlah output belum dikirim otomatis dan belum menjalankan bulk generate.",
                color = GenerateMuted,
                fontSize = 10.sp,
                lineHeight = 15.sp
            )
            Text(
                "Konfigurasi saat ini: $mode • $ratio • $outputCount output • ${selectedAccounts.size} akun dipilih",
                color = GenerateAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    if (showLaunchConfirmation) {
        AlertDialog(
            onDismissRequest = { showLaunchConfirmation = false },
            containerColor = GeneratePanel,
            title = {
                Text("Periksa konfigurasi", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Akun dipilih: ${selectedAccounts.size}", color = Color.White, fontWeight = FontWeight.SemiBold)
                    selectedAccounts.forEach { email ->
                        Text("• $email", color = GenerateMuted, fontSize = 12.sp)
                    }
                    Text("Mode: $mode", color = Color.White, fontSize = 12.sp)
                    Text("Rasio: $ratio", color = Color.White, fontSize = 12.sp)
                    Text("Jumlah output: $outputCount", color = Color.White, fontSize = 12.sp)
                    Text("Prompt: ${prompt.length} karakter", color = Color.White, fontSize = 12.sp)
                    Text(
                        "Konfirmasi ini hanya membuka situs Google Flow. Pengaturan belum dikirim otomatis.",
                        color = GenerateMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showLaunchConfirmation = false
                    onOpenGoogleFlow()
                }) {
                    Text("BUKA GOOGLE FLOW", color = GenerateAccent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLaunchConfirmation = false }) {
                    Text("KEMBALI", color = GenerateMuted)
                }
            }
        )
    }
}

@Composable
private fun GenerateInfoCard(title: String, description: String) {
    Card(colors = CardDefaults.cardColors(containerColor = GeneratePanel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold)
            Text(description, color = GenerateMuted, fontSize = 12.sp)
        }
    }
}
