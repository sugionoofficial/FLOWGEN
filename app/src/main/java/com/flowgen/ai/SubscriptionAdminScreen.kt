package com.flowgen.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.DashboardRepository
import com.flowgen.ai.account.SubscriptionAccount
import com.flowgen.ai.account.SubscriptionAdminRepository
import com.flowgen.ai.account.SubscriptionPlan
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AdminBg = Color(0xFF09090B)
private val AdminPanel = Color(0xFF17171C)
private val AdminAccent = Color(0xFFFF3038)
private val AdminMuted = Color(0xFF96969F)

@Composable
fun SubscriptionAdminScreen(
    padding: PaddingValues,
    onBack: () -> Unit,
    onSubscriptionChanged: () -> Unit
) {
    var accounts by remember { mutableStateOf<List<SubscriptionAccount>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<SubscriptionAccount?>(null) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            runCatching { SubscriptionAdminRepository.loadAccounts() }
                .onSuccess { accounts = it }
                .onFailure { error = it.message ?: "Gagal memuat daftar akun." }
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        Modifier.fillMaxSize().background(AdminBg).padding(padding).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("SUBSCRIPTION CONTROL", color = AdminAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = onBack) { Text("Kembali", color = Color.White) }
        }
        Text("Kelola Langganan", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Text("Admin dan Owner dapat mengubah status serta memperpanjang masa aktif semua akun.", color = AdminMuted, fontSize = 12.sp)
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Cari email atau nama akun") }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Total akun: ${accounts.size}", color = AdminMuted, fontSize = 12.sp)
            TextButton(onClick = { refresh() }, enabled = !loading) { Text("Muat ulang", color = AdminAccent) }
        }
        if (loading) {
            CircularProgressIndicator(color = AdminAccent)
        } else if (error != null) {
            Text(error.orEmpty(), color = Color(0xFFFFB454), fontSize = 12.sp)
        } else {
            val filtered = accounts.filter {
                "${it.email} ${it.displayName} ${it.role}".contains(search, ignoreCase = true)
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.userId }) { account ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = AdminPanel),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(account.displayName.ifBlank { account.email.substringBefore("@") }, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(account.email, color = AdminMuted, fontSize = 12.sp)
                            Text("ROLE: ${account.role.uppercase(Locale.ROOT)}", color = AdminMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            val visibleStatus = if (account.status == "active" && isExpired(account.expiresAt)) "EXPIRED" else account.status.uppercase(Locale.ROOT)
                            Text("Status: $visibleStatus", color = if (visibleStatus == "ACTIVE") Color(0xFF65D69A) else Color(0xFFFFB454), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Paket: ${account.planName}", color = AdminMuted, fontSize = 11.sp)
                            Text("Berakhir: ${formatExpiry(account.expiresAt)}", color = AdminMuted, fontSize = 11.sp)
                            Button(
                                onClick = { selected = account },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = AdminAccent),
                                enabled = !busy
                            ) { Text("Kelola Langganan", color = Color.White) }
                        }
                    }
                }
                if (filtered.isEmpty()) item {
                    Text("Tidak ada akun yang cocok dengan pencarian.", color = AdminMuted, fontSize = 12.sp)
                }
            }
        }
        message?.let { Text(it, color = Color(0xFF65D69A), fontSize = 12.sp) }
    }

    selected?.let { account ->
        var status by remember(account.userId) {
            mutableStateOf(if (account.status in setOf("active", "pending", "expired", "cancelled", "failed")) account.status else "active")
        }
        var days by remember(account.userId) { mutableStateOf("30") }
        var localError by remember(account.userId) { mutableStateOf<String?>(null) }
        var plans by remember(account.userId) { mutableStateOf<List<SubscriptionPlan>>(emptyList()) }
        var selectedPlanId by remember(account.userId) { mutableStateOf<String?>(null) }

        LaunchedEffect(account.userId) {
            plans = runCatching { DashboardRepository.loadPlans() }.getOrDefault(emptyList())
            val current = plans.firstOrNull {
                it.name.equals(account.planName, ignoreCase = true) ||
                    it.code.equals(account.planName, ignoreCase = true)
            }
            selectedPlanId = current?.id ?: plans.firstOrNull()?.id ?: null
        }

        AlertDialog(
            onDismissRequest = { if (!busy) selected = null },
            containerColor = AdminPanel,
            title = { Text("Kelola langganan", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(account.email, color = AdminMuted, fontSize = 12.sp)
                    Text("Status langganan", color = Color.White, fontWeight = FontWeight.SemiBold)
                    listOf("active", "pending", "expired", "cancelled", "failed").forEach { option ->
                        TextButton(onClick = { status = option }) {
                            Text(if (status == option) "● ${option.uppercase(Locale.ROOT)}" else option.uppercase(Locale.ROOT), color = if (status == option) AdminAccent else AdminMuted)
                        }
                    }
                    Text("Paket langganan", color = Color.White, fontWeight = FontWeight.SemiBold)
                    if (plans.isEmpty()) {
                        Text("Tidak ada paket yang tersedia.", color = AdminMuted, fontSize = 11.sp)
                    } else {
                        plans.forEach { plan ->
                            val selected = selectedPlanId == plan.id
                            Surface(
                                onClick = { selectedPlanId = plan.id },
                                color = if (selected) AdminAccent.copy(alpha = 0.18f) else AdminPanel,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(plan.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        if (selected) {
                                            Text("● Terpilih", color = AdminAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Text(planPriceLabel(plan), color = AdminMuted, fontSize = 10.sp)
                                    plan.description.takeIf { it.isNotBlank() }?.let {
                                        Text(it, color = AdminMuted, fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = days,
                        onValueChange = { days = it.filter(Char::isDigit).take(4) },
                        label = { Text("Perpanjang (hari)") },
                        supportingText = { Text("Isi 0 jika hanya mengubah status. Aktivasi baru minimal 1 hari.") },
                        singleLine = true
                    )
                    localError?.let { Text(it, color = Color(0xFFFFB454), fontSize = 11.sp) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val dayCount = days.toIntOrNull()
                        if (dayCount == null || dayCount !in 0..3650) {
                            localError = "Masukkan jumlah hari 0 sampai 3650."
                        } else if (status == "active" && account.status == "none" && dayCount < 1) {
                            localError = "Langganan baru yang aktif minimal 1 hari."
                        } else {
                            scope.launch {
                                busy = true
                                localError = null
                                runCatching {
                                    SubscriptionAdminRepository.updateSubscription(account.userId, status, dayCount, selectedPlanId)
                                }.onSuccess {
                                    selected = null
                                    message = "Langganan ${account.email} berhasil diperbarui."
                                    refresh()
                                    onSubscriptionChanged()
                                }.onFailure {
                                    localError = it.message ?: "Gagal memperbarui langganan."
                                }
                                busy = false
                            }
                        }
                    }
                ) { if (busy) CircularProgressIndicator(color = AdminAccent, modifier = Modifier.height(18.dp)) else Text("Simpan", color = AdminAccent) }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }, enabled = !busy) { Text("Batal", color = AdminMuted) }
            }
        )
    }
}

private fun isExpired(value: String?): Boolean = runCatching {
    value.isNullOrBlank() || !OffsetDateTime.parse(value).isAfter(OffsetDateTime.now())
}.getOrDefault(true)

internal fun formatExpiry(value: String?): String {
    if (value.isNullOrBlank()) return "—"
    return runCatching {
        OffsetDateTime.parse(value).format(DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale("id", "ID")))
    }.getOrElse { value }
}
