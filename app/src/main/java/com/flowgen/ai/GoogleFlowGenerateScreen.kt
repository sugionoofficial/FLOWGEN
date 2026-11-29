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
import androidx.compose.material.icons.filled.ArrowBack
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
    var showFlowWorkspace by remember { mutableStateOf(false) }

    if (!showFlowWorkspace) {
        Column(
            Modifier.fillMaxSize().background(GenerateBg).padding(padding)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("GENERATE", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Pilih mesin yang ingin digunakan.", color = GenerateMuted, fontSize = 11.sp)

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { showFlowWorkspace = true },
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(13.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(34.dp).background(
                            GenerateAccent.copy(alpha = 0.14f),
                            RoundedCornerShape(9.dp)
                        ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = GenerateAccent, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("FLOW", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (enabled) "Google Flow • Video Generator" else "Google Flow sedang dinonaktifkan",
                            color = GenerateMuted,
                            fontSize = 10.sp
                        )
                    }
                    Text("BUKA  ›", color = if (enabled) GenerateAccent else GenerateMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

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
            .verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { showFlowWorkspace = false },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = null, tint = GenerateAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text("KEMBALI", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text("GOOGLE FLOW", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }

        if (!enabled) {
            GenerateInfoCard("Google Flow dinonaktifkan", "Aktifkan fitur Google Flow melalui konfigurasi aplikasi.")
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.AccountCircle, contentDescription = null, tint = GenerateAccent, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("AKUN", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Surface(color = GenerateAccent.copy(alpha = 0.13f), shape = RoundedCornerShape(20.dp)) {
                            Text("${selectedAccounts.size} dipilih", color = GenerateAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                        }
                    }
                    if (savedAccounts.isEmpty()) {
                        Text("Belum ada akun. Tambahkan melalui menu AKUN → Google Flow.", color = GenerateMuted, fontSize = 10.sp)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    selectedAccounts.clear()
                                    selectedAccounts.addAll(savedAccounts)
                                },
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp)
                            ) { Text("PILIH SEMUA", color = GenerateAccent, fontSize = 9.sp) }
                            TextButton(
                                onClick = { selectedAccounts.clear() },
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp)
                            ) { Text("KOSONGKAN", color = GenerateMuted, fontSize = 9.sp) }
                        }
                        Text("Pilih akun untuk disiapkan. Sesi browser terpisah dan bulk generate belum aktif.", color = GenerateMuted, fontSize = 9.sp)
                        savedAccounts.forEach { email ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (selectedAccounts.contains(email)) selectedAccounts.remove(email)
                                    else selectedAccounts.add(email)
                                }.padding(vertical = 0.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = selectedAccounts.contains(email),
                                    onCheckedChange = { checked ->
                                        if (checked && !selectedAccounts.contains(email)) selectedAccounts.add(email)
                                        if (!checked) selectedAccounts.remove(email)
                                    },
                                    modifier = Modifier.size(30.dp),
                                    colors = CheckboxDefaults.colors(checkedColor = GenerateAccent, uncheckedColor = GenerateMuted)
                                )
                                Text(email, color = Color.White, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = GenerateAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("PENGATURAN", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    CompactSectionLabel("MODE")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Text to Video", "Image to Video").forEach { option ->
                            FilterChip(
                                selected = mode == option,
                                onClick = { mode = option },
                                label = { Text(option, fontSize = 9.sp) },
                                modifier = Modifier.height(30.dp),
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
                        label = { Text("Prompt", fontSize = 11.sp) },
                        placeholder = { Text("Deskripsikan video...", fontSize = 11.sp) },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(10.dp)
                    )
                    Text("${prompt.length} karakter", color = GenerateMuted, fontSize = 9.sp, modifier = Modifier.align(Alignment.End))
                    CompactSectionLabel("ASPECT RATIO")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("16:9", "9:16", "1:1").forEach { option ->
                            FilterChip(
                                selected = ratio == option,
                                onClick = { ratio = option },
                                label = { Text(option, fontSize = 9.sp) },
                                modifier = Modifier.height(29.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GenerateAccent.copy(alpha = 0.18f),
                                    selectedLabelColor = Color.White,
                                    labelColor = GenerateMuted
                                )
                            )
                        }
                    }
                    CompactSectionLabel("JUMLAH OUTPUT")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("1", "2", "3", "4").forEach { option ->
                            FilterChip(
                                selected = outputCount == option,
                                onClick = { outputCount = option },
                                label = { Text(option, fontSize = 9.sp) },
                                modifier = Modifier.height(29.dp),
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
                modifier = Modifier.fillMaxWidth().height(42.dp),
                contentPadding = PaddingValues(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GenerateAccent,
                    disabledContainerColor = Color(0xFF633035)
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("LANJUT KE GOOGLE FLOW", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "Pengaturan belum dikirim otomatis. Tombol hanya membuka situs resmi Google Flow; bulk generate belum aktif.",
                color = GenerateMuted,
                fontSize = 9.sp,
                lineHeight = 12.sp
            )
            Text(
                "$mode • $ratio • $outputCount output • ${selectedAccounts.size} akun",
                color = GenerateAccent,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    if (showLaunchConfirmation) {
        AlertDialog(
            onDismissRequest = { showLaunchConfirmation = false },
            containerColor = GeneratePanel,
            title = { Text("Periksa konfigurasi", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Akun dipilih: ${selectedAccounts.size}", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                    selectedAccounts.forEach { email -> Text("• $email", color = GenerateMuted, fontSize = 10.sp) }
                    Text("Mode: $mode", color = Color.White, fontSize = 10.sp)
                    Text("Rasio: $ratio", color = Color.White, fontSize = 10.sp)
                    Text("Jumlah output: $outputCount", color = Color.White, fontSize = 10.sp)
                    Text("Prompt: ${prompt.length} karakter", color = Color.White, fontSize = 10.sp)
                    Text("Konfirmasi hanya membuka situs Google Flow. Pengaturan belum dikirim otomatis.", color = GenerateMuted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showLaunchConfirmation = false
                    onOpenGoogleFlow()
                }) { Text("BUKA GOOGLE FLOW", color = GenerateAccent, fontWeight = FontWeight.Bold, fontSize = 11.sp) }
            },
            dismissButton = {
                TextButton(onClick = { showLaunchConfirmation = false }) {
                    Text("KEMBALI", color = GenerateMuted, fontSize = 11.sp)
                }
            }
        )
    }
}

@Composable
private fun CompactSectionLabel(label: String) {
    Text(label, color = GenerateMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
}

@Composable
private fun GenerateInfoCard(title: String, description: String) {
    Card(colors = CardDefaults.cardColors(containerColor = GeneratePanel), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(description, color = GenerateMuted, fontSize = 10.sp)
        }
    }
}
