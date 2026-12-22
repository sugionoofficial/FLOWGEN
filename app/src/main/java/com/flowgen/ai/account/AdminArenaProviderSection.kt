package com.flowgen.ai.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.arena.ArenaAdminAgent
import com.flowgen.ai.arena.ArenaAdminRepository
import com.flowgen.ai.arena.ArenaAdminState
import kotlinx.coroutines.launch

private val ArPanel = Color(0xFF17171C)
private val ArPanelAlt = Color(0xFF202027)
private val ArAccent = Color(0xFFFF3038)
private val ArMuted = Color(0xFF96969F)
private val ArGreen = Color(0xFF39FF88)
private val ArWarn = Color(0xFFFFB454)

/**
 * Admin Center → Provider → `Arena API`.
 *
 * Owner/Admin mengisi API key Arena (sekali), menyalakan provider, lalu
 * mengatur saklar + kuota harian tiap agent Arena Workspace. Key hanya dikirim
 * ke edge function `arena-admin` dan disimpan di `provider_secrets`; aplikasi
 * tidak pernah menerimanya kembali (hanya 4 karakter terakhir).
 */
@Composable
fun ArenaProviderBlock() {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<ArenaAdminState?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf("") }
    val quotaDraft = remember { mutableStateMapOf<String, String>() }

    fun apply(next: ArenaAdminState) {
        state = next
        baseUrl = next.baseUrl
        next.agents.forEach { quotaDraft[it.code] = it.dailyLimit.toString() }
    }

    fun reload() {
        scope.launch {
            loading = true
            error = ""
            try {
                apply(ArenaAdminRepository.loadStatus())
            } catch (e: Exception) {
                error = e.message ?: "Gagal memuat status Arena."
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { reload() }

    fun run(tag: String, success: String, block: suspend () -> ArenaAdminState) {
        scope.launch {
            busy = tag
            error = ""
            info = ""
            try {
                apply(block())
                info = success
                apiKey = ""
            } catch (e: Exception) {
                error = e.message ?: "Aksi Arena gagal."
            } finally {
                busy = ""
            }
        }
    }

    val current = state
    val status = when {
        loading -> "memuat…"
        current == null -> "tidak terbaca"
        current.providerActive && current.tokenSet -> "ON · key ${current.tokenHint}"
        current.providerActive -> "ON · key belum ada"
        current.tokenSet -> "OFF · key ${current.tokenHint}"
        else -> "OFF · key belum ada"
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ArPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(ArAccent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.AutoAwesome, null, tint = ArAccent, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.size(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Arena API", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (current?.providerActive == true) "Agent Arena Workspace" else "Aktifkan untuk Arena Workspace",
                    color = ArMuted,
                    fontSize = 9.sp
                )
            }
            Text(
                status,
                color = if (current?.providerActive == true && current.tokenSet) ArGreen else ArWarn,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                tint = ArMuted,
                modifier = Modifier.padding(start = 6.dp).size(18.dp)
            )
        }

        if (error.isNotBlank()) Text(error, color = ArAccent, fontSize = 10.sp)
        if (info.isNotBlank()) Text(info, color = ArGreen, fontSize = 10.sp)

        if (expanded) {
            if (loading && current == null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ArAccent, modifier = Modifier.size(18.dp))
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Provider aktif", color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = current?.providerActive == true,
                    onCheckedChange = { next ->
                        if (busy.isEmpty()) {
                            run("active", if (next) "Provider Arena ON." else "Provider Arena OFF.") {
                                ArenaAdminRepository.saveProvider(isActive = next)
                            }
                        }
                    },
                    enabled = busy.isEmpty() && current != null
                )
            }

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = TextStyle(fontSize = 11.sp, color = Color.White),
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                placeholder = { Text("API key Arena (arena-…)", color = ArMuted, fontSize = 10.sp) },
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showKey) "Sembunyikan key" else "Tampilkan key",
                            tint = ArMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                },
                enabled = busy.isEmpty()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        if (apiKey.isBlank()) {
                            error = "Isi API key Arena dulu."
                        } else {
                            run("key", "API key Arena tersimpan.") {
                                ArenaAdminRepository.saveProvider(apiKey = apiKey)
                            }
                        }
                    },
                    enabled = busy.isEmpty()
                ) { Text("SIMPAN KEY", color = ArAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                TextButton(
                    onClick = {
                        run("clear", "API key Arena dihapus.") {
                            ArenaAdminRepository.saveProvider(clearKey = true, isActive = false)
                        }
                    },
                    enabled = busy.isEmpty() && current?.tokenSet == true
                ) { Text("HAPUS KEY", color = ArMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                Spacer(Modifier.weight(1f))
                Text(
                    if (current?.tokenSet == true) "Key tersimpan ${current.tokenHint}" else "Belum ada key",
                    color = if (current?.tokenSet == true) ArGreen else ArWarn,
                    fontSize = 9.sp
                )
            }

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = TextStyle(fontSize = 11.sp, color = Color.White),
                placeholder = { Text("https://api.arena.ai/v1", color = ArMuted, fontSize = 10.sp) },
                enabled = busy.isEmpty()
            )
            TextButton(
                onClick = {
                    run("base", "Base URL Arena tersimpan.") {
                        ArenaAdminRepository.saveProvider(baseUrl = baseUrl)
                    }
                },
                enabled = busy.isEmpty()
            ) { Text("SIMPAN BASE URL", color = ArMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold) }

            current?.let { infoState ->
                Text(
                    "Hari ini: ${infoState.usage.todayMessages} pesan · ${infoState.totalTokens} token",
                    color = ArMuted,
                    fontSize = 9.sp
                )
                Text("AGENT", color = ArMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                infoState.agents.forEach { agent ->
                    ArenaAgentAdminRow(
                        agent = agent,
                        busy = busy.isNotEmpty(),
                        quota = quotaDraft[agent.code] ?: agent.dailyLimit.toString(),
                        onQuotaChange = { quotaDraft[agent.code] = it },
                        onToggle = { next ->
                            run("agent-${agent.code}", "${agent.name} ${if (next) "ON" else "OFF"}.") {
                                ArenaAdminRepository.saveAgent(agent.code, isActive = next)
                            }
                        },
                        onSaveQuota = {
                            val value = (quotaDraft[agent.code] ?: "").trim().toIntOrNull()
                            if (value == null || value < 0 || value > 1000) {
                                error = "Kuota harus angka 0-1000 (0 = tanpa batas)."
                            } else {
                                run("quota-${agent.code}", "Kuota ${agent.name} = $value.") {
                                    ArenaAdminRepository.saveAgent(agent.code, dailyLimit = value)
                                }
                            }
                        }
                    )
                }
                Text(
                    "Arena memakai satu key untuk semua pengguna. Kuota harian per agent adalah pengaman biaya, " +
                        "bukan batas langganan.",
                    color = ArMuted,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun ArenaAgentAdminRow(
    agent: ArenaAdminAgent,
    busy: Boolean,
    quota: String,
    onQuotaChange: (String) -> Unit,
    onToggle: (Boolean) -> Unit,
    onSaveQuota: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ArPanelAlt).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(agent.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                if (agent.staffOnly) {
                    Text(
                        " STAFF",
                        color = ArAccent,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Text(
                "${agent.modelPreference} · maks ${agent.maxOutputTokens} token",
                color = ArMuted,
                fontSize = 8.sp
            )
        }
        OutlinedTextField(
            value = quota,
            onValueChange = onQuotaChange,
            modifier = Modifier.width(64.dp),
            singleLine = true,
            textStyle = TextStyle(fontSize = 11.sp, color = Color.White),
            enabled = !busy
        )
        TextButton(onClick = onSaveQuota, enabled = !busy) {
            Text("SET", color = ArAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        Switch(
            checked = agent.isActive,
            onCheckedChange = onToggle,
            enabled = !busy
        )
    }
}
