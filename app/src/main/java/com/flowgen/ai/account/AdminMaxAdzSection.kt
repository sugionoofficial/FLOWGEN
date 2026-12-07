package com.flowgen.ai.account

import android.widget.Toast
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val MzOrange = Color(0xFFFF8A1F)
private val MzMuted = Color(0xFF9C948A)
private val MzRed = Color(0xFFFF5A47)
private val MzFieldDark = Color(0xFF15120E)
private val MzOutlineDark = Color(0xFF2A2621)
private val MzInkDark = Color(0xFF1A1206)

/**
 * Admin Center → Provider → MaxAdz Video: daftar, tambah, aktifkan, hapus, dan
 * cek saldo akun MaxAdz. Kredensial dikirim langsung ke edge function `maxadz`
 * dan disimpan di database — tidak pernah menyentuh log aplikasi.
 */
@Composable
fun MaxAdzProviderBlock() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf<List<MaxAdzAccount>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf("") }

    var label by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    // Mode tambah akun: password (uji login) atau OTP email MaxAdz.
    var mode by remember { mutableStateOf("password") }        // password | otp
    var otpPurpose by remember { mutableStateOf("reset") }     // reset (akun ada) | register (akun baru)
    var code by remember { mutableStateOf("") }
    var cooldown by remember { mutableStateOf(0) }
    var sendingCode by remember { mutableStateOf(false) }
    // Kartu login situs resmi MaxAdz (WebView) + status penyimpanan sesi.
    var showSiteLogin by remember { mutableStateOf(false) }
    var savingSession by remember { mutableStateOf(false) }

    // Hitung mundur anti-spam setelah kirim kode OTP.
    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            kotlinx.coroutines.delay(1_000)
            cooldown -= 1
        }
    }

    fun load() {
        scope.launch {
            loading = true; error = ""
            runCatching { MaxAdzRepository.accounts() }
                .onSuccess { accounts = it }
                .onFailure { error = it.message ?: "Gagal memuat akun MaxAdz." }
            loading = false
        }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1A130C))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MaxAdz Video", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                if (expanded) "Sembunyikan" else "Kelola akun",
                color = MzOrange, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable {
                    expanded = !expanded
                    if (expanded && accounts.isEmpty()) load()
                }
            )
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MzOrange,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            "Akun MaxAdz dipakai semua pelanggan untuk generate video iklan. Saldo poin ditampilkan per akun.",
            color = MzMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp)
        )

        if (expanded) {
            Spacer(Modifier.height(12.dp))
            if (loading) {
                Text("Memuat akun…", color = MzMuted, fontSize = 11.sp)
            }
            if (error.isNotBlank()) {
                Text(error, color = MzRed, fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            accounts.forEach { acc ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (acc.isActive) Color(0xFF201A12) else Color(0xFF14110D))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(7.dp).clip(RoundedCornerShape(999.dp))
                                    .background(
                                        when {
                                            acc.status.equals("disabled", true) -> MzMuted
                                            acc.isActive -> Color(0xFF39FF88)
                                            else -> Color(0xFFFFB454)
                                        }
                                    )
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                acc.label.ifBlank { acc.email },
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if (acc.isActive) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "AKTIF", color = Color(0xFF39FF88), fontSize = 7.sp, fontWeight = FontWeight.Black
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(acc.email, color = MzMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            acc.points?.let { Text("◉ $it poin", color = MzOrange, fontSize = 10.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("dipakai ${acc.useCount}×", color = MzMuted, fontSize = 9.sp)
                            if (acc.lastUsedAt.isNotBlank()) {
                                Text("terakhir ${acc.lastUsedAt.take(16).replace('T', ' ')}", color = MzMuted, fontSize = 9.sp)
                            }
                            if (acc.status.equals("active", true) && !acc.isActive) {
                                Text("· belum aktif", color = Color(0xFFFFB454), fontSize = 9.sp)
                            }
                        }
                        if (acc.lastError.isNotBlank()) {
                            Text("⚠ ${acc.lastError.take(80)}", color = MzRed, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    val idBusy = busyId == acc.id
                    IconButton(
                        onClick = {
                            if (idBusy) return@IconButton
                            busyId = acc.id
                            scope.launch {
                                runCatching { MaxAdzRepository.checkBalance(acc.id) }
                                    .onSuccess {
                                        Toast.makeText(context, "Saldo MaxAdz diperbarui.", Toast.LENGTH_SHORT).show()
                                        runCatching { MaxAdzRepository.accounts() }.onSuccess { accounts = it }
                                    }
                                    .onFailure { Toast.makeText(context, it.message ?: "Cek saldo gagal.", Toast.LENGTH_LONG).show() }
                                busyId = null
                            }
                        },
                        enabled = !checking
                    ) {
                        Icon(Icons.Default.Refresh, "Cek saldo", tint = MzOrange, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = {
                            if (idBusy) return@IconButton
                            busyId = acc.id
                            scope.launch {
                                runCatching { MaxAdzRepository.setActive(acc.id, !acc.isActive) }
                                    .onFailure { Toast.makeText(context, it.message ?: "Gagal mengubah status.", Toast.LENGTH_LONG).show() }
                                runCatching { MaxAdzRepository.accounts() }.onSuccess { accounts = it }
                                busyId = null
                            }
                        }
                    ) {
                        Text(
                            if (acc.isActive) "Nonaktifkan" else "Aktifkan",
                            color = if (acc.isActive) MzMuted else Color(0xFF39FF88),
                            fontSize = 9.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = {
                            if (idBusy) return@IconButton
                            busyId = acc.id
                            scope.launch {
                                runCatching { MaxAdzRepository.delete(acc.id) }
                                    .onFailure { Toast.makeText(context, it.message ?: "Gagal menghapus akun.", Toast.LENGTH_LONG).show() }
                                runCatching { MaxAdzRepository.accounts() }.onSuccess { accounts = it }
                                busyId = null
                            }
                        }
                    ) {
                        Icon(Icons.Default.DeleteOutline, "Hapus", tint = MzRed, modifier = Modifier.size(17.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (accounts.isEmpty() && !loading) {
                Text(
                    "Belum ada akun MaxAdz. Tambahkan satu di bawah — semua generate video akan memakai akun ini.",
                    color = MzMuted, fontSize = 11.sp
                )
            }

            Spacer(Modifier.height(14.dp))
            // Cara utama: login langsung di situs resmi MaxAdz lewat WebView,
            // token hasil login disimpan ke Supabase (tanpa password).
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (email.isNotBlank()) MzOrange.copy(alpha = 0.12f) else MzFieldDark)
                    .border(1.dp, if (email.isNotBlank()) MzOrange else MzOutlineDark, RoundedCornerShape(10.dp))
                    .clickable(enabled = email.isNotBlank() && !savingSession) { showSiteLogin = true }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Language, null,
                        tint = if (email.isNotBlank()) MzOrange else MzMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        if (email.isNotBlank()) "LOGIN LEWAT SITUS RESMI MAXADZ"
                        else "ISI EMAIL DULU, LALU LOGIN DI SITUS",
                        color = if (email.isNotBlank()) MzOrange else MzMuted,
                        fontSize = 11.sp, fontWeight = FontWeight.Black
                    )
                }
            }
            Text(
                "Cara paling andal: isi email di bawah, buka situs resmi, login seperti biasa, lalu tekan SIMPAN SESI — token divalidasi server lalu disimpan ke Supabase.",
                color = MzMuted, fontSize = 9.sp, modifier = Modifier.padding(top = 4.dp)
            )
            Spacer(Modifier.height(8.dp))
            // Alternatif: login server-side (password / OTP email).
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MzChip("Password", mode == "password") { mode = "password"; code = "" }
                MzChip("OTP email", mode == "otp") { mode = "otp" }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label, onValueChange = { label = it },
                    label = { Text("Label", fontSize = 10.sp) },
                    singleLine = true, modifier = Modifier.weight(1f),
                    colors = darkFieldColors()
                )
                OutlinedTextField(
                    value = email, onValueChange = { email = it },
                    label = { Text("Email akun MaxAdz", fontSize = 10.sp) },
                    singleLine = true, modifier = Modifier.weight(1.6f),
                    colors = darkFieldColors()
                )
            }
            Spacer(Modifier.height(8.dp))
            if (mode == "password") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("Password", fontSize = 10.sp) },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1.6f), colors = darkFieldColors()
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(MzOrange)
                            .clickable(enabled = email.isNotBlank() && password.isNotBlank()) {
                                scope.launch {
                                    error = ""
                                    runCatching {
                                        MaxAdzRepository.create(
                                            label = label.ifBlank { email.substringBefore('@') },
                                            email = email.trim(),
                                            password = password
                                        )
                                    }.onSuccess {
                                        label = ""; email = ""; password = ""
                                        Toast.makeText(context, "Akun MaxAdz ditambahkan & diuji.", Toast.LENGTH_SHORT).show()
                                        load()
                                    }.onFailure { error = it.message ?: "Gagal menambahkan akun." }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        Text("TAMBAH AKUN", color = MzInkDark, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    }
                    IconButton(onClick = { checking = true; load(); checking = false }) {
                        Icon(Icons.Default.Refresh, "Muat ulang", tint = MzMuted, modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                // ---- OTP email MaxAdz ----
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MzChip("Akun baru (daftar)", otpPurpose == "register") { otpPurpose = "register" }
                    MzChip("Lupa password (reset)", otpPurpose == "reset") { otpPurpose = "reset" }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (otpPurpose == "register") {
                        "Belum punya akun MaxAdz? Isi password (min 6), lalu minta kode — akun dibuat + langsung tersimpan."
                    } else {
                        "Sudah punya akun tapi lupa password? Kode OTP mereset password lama (password baru diisi di bawah, kosongkan untuk acak)."
                    },
                    color = MzMuted, fontSize = 9.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = {
                            Text(
                                if (otpPurpose == "register") "Password baru (min 6)" else "Password baru (opsional)",
                                fontSize = 10.sp
                            )
                        },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1.6f), colors = darkFieldColors()
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp))
                            .background(if (cooldown > 0 || sendingCode) MzOrange.copy(alpha = 0.45f) else MzOrange)
                            .clickable(enabled = email.isNotBlank() && cooldown == 0 && !sendingCode) {
                                scope.launch {
                                    error = ""; sendingCode = true
                                    runCatching { MaxAdzRepository.sendCode(email.trim(), otpPurpose) }
                                        .onSuccess {
                                            cooldown = 60
                                            Toast.makeText(context, "Kode OTP dikirim ke email MaxAdz.", Toast.LENGTH_SHORT).show()
                                        }
                                        .onFailure { error = it.message ?: "Gagal mengirim kode OTP." }
                                    sendingCode = false
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp)
                    ) {
                        Text(
                            when {
                                sendingCode -> "MENGIRIM…"
                                cooldown > 0 -> "KIRIM ULANG ${cooldown}s"
                                else -> "KIRIM KODE"
                            },
                            color = MzInkDark, fontSize = 11.sp, fontWeight = FontWeight.Black
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = code, onValueChange = { code = it },
                        label = { Text("Kode OTP dari email", fontSize = 10.sp) },
                        singleLine = true, modifier = Modifier.weight(1.6f),
                        colors = darkFieldColors()
                    )
                    val saveEnabled = email.isNotBlank() && code.isNotBlank() &&
                        (otpPurpose != "register" || password.length >= 6)
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp))
                            .background(if (saveEnabled) MzOrange else MzOrange.copy(alpha = 0.4f))
                            .clickable(enabled = saveEnabled) {
                                scope.launch {
                                    error = ""
                                    val pwd = when {
                                        otpPurpose == "register" -> password
                                        password.isNotBlank() -> password
                                        else -> java.util.UUID.randomUUID().toString()
                                            .replace("-", "").take(16)
                                    }
                                    runCatching {
                                        MaxAdzRepository.create(
                                            label = label.ifBlank { email.substringBefore('@') },
                                            email = email.trim(),
                                            password = pwd,
                                            verificationCode = code.trim(),
                                            purpose = otpPurpose
                                        )
                                    }.onSuccess {
                                        label = ""; email = ""; password = ""; code = ""
                                        Toast.makeText(
                                            context,
                                            if (otpPurpose == "register") "Akun MaxAdz terdaftar via OTP ✓"
                                            else "Password direset & akun tersimpan ✓",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        load()
                                    }.onFailure { error = it.message ?: "Gagal menyimpan akun via OTP." }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        Text("SIMPAN AKUN", color = MzInkDark, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    }
                }
                Text(
                    "Kode dikirim ke inbox email MaxAdz (cek juga folder spam).",
                    color = MzMuted, fontSize = 9.sp
                )
            }
        }
    }

    // Kartu login situs resmi MaxAdz (WebView penuh).
    if (showSiteLogin && email.isNotBlank()) {
        MaxAdzSiteLoginDialog(
            saving = savingSession,
            onDismiss = { showSiteLogin = false },
            onSave = { accessToken, refreshToken ->
                scope.launch {
                    savingSession = true
                    runCatching {
                        MaxAdzRepository.saveSession(
                            label = label.ifBlank { email.substringBefore('@') },
                            email = email.trim(),
                            accessToken = accessToken,
                            refreshToken = refreshToken
                        )
                    }.onSuccess {
                        Toast.makeText(context, "Sesi MaxAdz tersimpan ✓", Toast.LENGTH_SHORT).show()
                        showSiteLogin = false
                        label = ""; email = ""; password = ""; code = ""
                        load()
                    }.onFailure {
                        Toast.makeText(context, it.message ?: "Gagal menyimpan sesi MaxAdz.", Toast.LENGTH_LONG).show()
                    }
                    savingSession = false
                }
            }
        )
    }
}

@Composable
private fun darkFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MzOrange,
    unfocusedBorderColor = MzOutlineDark,
    focusedContainerColor = MzFieldDark,
    unfocusedContainerColor = MzFieldDark,
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedLabelColor = MzOrange,
    unfocusedLabelColor = MzMuted,
    cursorColor = MzOrange
)

/** Chip pilihan mode/purpose pada form tambah akun MaxAdz. */
@Composable
private fun MzChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (selected) MzOrange else MzFieldDark)
            .border(1.dp, if (selected) MzOrange else MzOutlineDark, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 5.dp)
    ) {
        Text(
            label,
            color = if (selected) MzInkDark else Color.White,
            fontSize = 10.sp, fontWeight = FontWeight.Bold
        )
    }
}
