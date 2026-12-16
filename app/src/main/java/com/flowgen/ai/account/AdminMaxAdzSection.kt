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
import androidx.lifecycle.repeatOnLifecycle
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
import com.flowgen.ai.AdminListLoadState
import kotlinx.coroutines.launch

private val MzOrange = Color(0xFFFF8A1F)
private val MzMuted = Color(0xFF9C948A)
private val MzRed = Color(0xFFFF5A47)
private val MzFieldDark = Color(0xFF15120E)
private val MzOutlineDark = Color(0xFF2A2621)
private val MzInkDark = Color(0xFF1A1206)

/**
 * Admin Center → Provider → MaxAdz: daftar, tambah, aktifkan, hapus, dan
 * cek saldo akun MaxAdz. Kredensial dikirim langsung ke edge function `maxadz`
 * dan disimpan di database — tidak pernah menyentuh log aplikasi.
 */
@Composable
fun MaxAdzProviderBlock() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val accountLoad = remember { AdminListLoadState<MaxAdzAccount>("Gagal memuat akun MaxAdz. Coba lagi.") }
    val accounts = accountLoad.rows.orEmpty()
    var initialLoadStarted by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<Int?>(null) }
    var actionError by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    /** Konfirmasi sandi (mode daftar). */
    var password2 by remember { mutableStateOf("") }
    /** Kode undangan opsional (mode daftar). */
    var inviteCode by remember { mutableStateOf("") }
    // Cara tambah akun: login (email+sandi), daftar (OTP), atau lupa sandi (reset OTP).
    var mode by remember { mutableStateOf("login") }        // login | register | reset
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

    // Memuat pool akun admin dari Supabase; bukan percobaan login MaxAdz.
    fun load() {
        scope.launch {
            accountLoad.refresh { MaxAdzRepository.accounts() }
        }
    }

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(expanded, lifecycle) {
        if (expanded) lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                kotlinx.coroutines.delay(15_000)
                if (!submitting && busyId == null) accountLoad.refresh { MaxAdzRepository.accounts() }
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1A130C))
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MaxAdz", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(
                if (expanded) "Sembunyikan" else "Kelola akun",
                color = MzOrange, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable {
                    expanded = !expanded
                    if (expanded && !initialLoadStarted) {
                        initialLoadStarted = true
                        load()
                    }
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
            "Akun MaxAdz dipakai semua pelanggan untuk generate video iklan. Kredit <50 terverifikasi: pindah akun dan hapus otomatis; tugas berjalan diselesaikan dahulu.",
            color = MzMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp)
        )

        if (expanded) {
            Spacer(Modifier.height(12.dp))
            if (accountLoad.loading) {
                Text("Memuat akun…", color = MzMuted, fontSize = 11.sp)
            }
            accountLoad.error?.let { listError ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(listError, color = MzRed, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(MzFieldDark)
                            .clickable(enabled = !accountLoad.loading) { load() }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text("COBA LAGI", color = MzOrange, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            accounts.forEach { acc ->
                val idBusy = busyId == acc.id
                // Kartu akun ringkas: tiap baris memakai weight(1f)+ellipsis supaya
                // teks tidak pernah turun baris, dan tombol aksi tidak memaksa
                // IconButton 40dp yang membalik teks "Nonaktifkan" ke bawah.
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (acc.isActive) Color(0xFF201A12) else Color(0xFF14110D))
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                    Spacer(Modifier.width(7.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        // Baris 1: nama akun + lencana AKTIF.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                acc.label.ifBlank { acc.email },
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (acc.isActive) {
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    "AKTIF", color = Color(0xFF39FF88), fontSize = 7.sp,
                                    fontWeight = FontWeight.Black, maxLines = 1, softWrap = false
                                )
                            }
                        }
                        // Baris 2: email (menyerap sisa lebar) + saldo poin tetap satu baris.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                acc.email, color = MzMuted, fontSize = 10.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            acc.points?.let {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "◉ $it poin", color = MzOrange, fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false
                                )
                            }
                        }
                        // Baris 3: pemakaian — "terakhir" di-ellipsis bila sempit.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "dipakai ${acc.useCount}×", color = MzMuted, fontSize = 9.sp,
                                maxLines = 1, softWrap = false
                            )
                            if (acc.lastUsedAt.isNotBlank()) {
                                Text(
                                    "terakhir ${acc.lastUsedAt.take(16).replace('T', ' ')}",
                                    color = MzMuted, fontSize = 9.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                            if (acc.status.equals("active", true) && !acc.isActive) {
                                Text(
                                    "· belum aktif", color = Color(0xFFFFB454), fontSize = 9.sp,
                                    maxLines = 1, softWrap = false
                                )
                            }
                        }
                        if (acc.lastError.isNotBlank()) {
                            Text(
                                "⚠ ${acc.lastError.take(80)}", color = MzRed, fontSize = 9.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    // Cek saldo.
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !idBusy && !accountLoad.loading) {
                                busyId = acc.id
                                scope.launch {
                                    runCatching { MaxAdzRepository.checkBalance(acc.id) }
                                        .onSuccess {
                                            Toast.makeText(context, "Saldo MaxAdz diperbarui.", Toast.LENGTH_SHORT).show()
                                            load()
                                        }
                                        .onFailure { Toast.makeText(context, it.message ?: "Cek saldo gagal.", Toast.LENGTH_LONG).show() }
                                    busyId = null
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Refresh, "Cek saldo", tint = MzOrange, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    // Aktifkan / Nonaktifkan — chip pendek, softWrap=false (tidak turun baris).
                    Box(
                        Modifier.clip(RoundedCornerShape(7.dp))
                            .background(
                                if (acc.isActive) MzOrange.copy(alpha = 0.12f)
                                else Color(0xFF39FF88).copy(alpha = 0.12f)
                            )
                            .border(
                                1.dp,
                                if (acc.isActive) MzOrange.copy(alpha = 0.45f)
                                else Color(0xFF39FF88).copy(alpha = 0.45f),
                                RoundedCornerShape(7.dp)
                            )
                            .clickable(enabled = !idBusy) {
                                busyId = acc.id
                                scope.launch {
                                    runCatching { MaxAdzRepository.setActive(acc.id, !acc.isActive) }
                                        .onFailure { Toast.makeText(context, it.message ?: "Gagal mengubah status.", Toast.LENGTH_LONG).show() }
                                    load()
                                    busyId = null
                                }
                            }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (acc.isActive) "Nonaktifkan" else "Aktifkan",
                            color = if (acc.isActive) MzMuted else Color(0xFF39FF88),
                            fontSize = 8.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, softWrap = false
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    // Hapus.
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !idBusy) {
                                busyId = acc.id
                                scope.launch {
                                    runCatching { MaxAdzRepository.delete(acc.id) }
                                        .onFailure { Toast.makeText(context, it.message ?: "Gagal menghapus akun.", Toast.LENGTH_LONG).show() }
                                    load()
                                    busyId = null
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.DeleteOutline, "Hapus", tint = MzRed, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if (accountLoad.empty) {
                Text(
                    "Belum ada akun MaxAdz. Tambahkan satu di bawah — semua generate video akan memakai akun ini.",
                    color = MzMuted, fontSize = 11.sp
                )
            }
            if (actionError.isNotBlank()) {
                Text(actionError, color = MzRed, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }

            Spacer(Modifier.height(12.dp))
            // Pintasan: login lewat situs resmi (WebView) — token divalidasi
            // server lalu disimpan ke Supabase (tanpa password).
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                    .background(if (email.isNotBlank()) MzOrange.copy(alpha = 0.12f) else MzFieldDark)
                    .border(1.dp, if (email.isNotBlank()) MzOrange else MzOutlineDark, RoundedCornerShape(9.dp))
                    .clickable(enabled = email.isNotBlank() && !savingSession) { showSiteLogin = true }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Language, null,
                        tint = if (email.isNotBlank()) MzOrange else MzMuted,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (email.isNotBlank()) "LOGIN DI SITUS RESMI MAXADZ"
                        else "ISI EMAIL DULU UNTUK LOGIN DI SITUS",
                        color = if (email.isNotBlank()) MzOrange else MzMuted,
                        fontSize = 10.sp, fontWeight = FontWeight.Black
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            // Email bersama untuk semua cara tambah akun.
            OutlinedTextField(
                value = email, onValueChange = { email = it },
                label = { Text("Email akun MaxAdz", fontSize = 10.sp) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                colors = darkFieldColors()
            )
            Text(
                "Login situs: gunakan email yang sama. Jika situs sudah masuk akun lain, keluar dulu. Hanya sesi yang disimpan; sandi tidak dikirim ke Supabase lewat cara ini.",
                color = MzMuted, fontSize = 9.sp, modifier = Modifier.padding(top = 3.dp)
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MzChip("Login", mode == "login") { mode = "login"; code = "" }
                MzChip("Daftar", mode == "register") { mode = "register"; code = "" }
                MzChip("Lupa sandi", mode == "reset") { mode = "reset"; code = "" }
            }
            Spacer(Modifier.height(6.dp))
            when (mode) {
                "login" -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("Sandi", fontSize = 10.sp) },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f), colors = darkFieldColors()
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(9.dp))
                            .background(if (email.isNotBlank() && password.isNotBlank() && !submitting) MzOrange else MzOrange.copy(alpha = 0.4f))
                            .clickable(enabled = email.isNotBlank() && password.isNotBlank() && !submitting) {
                                scope.launch {
                                    actionError = ""
                                    submitting = true
                                    try {
                                        runCatching {
                                            MaxAdzRepository.create(
                                                label = email.trim().substringBefore('@'),
                                                email = email.trim(),
                                                password = password
                                            )
                                        }.onSuccess {
                                            email = ""; password = ""
                                            Toast.makeText(context, "Akun MaxAdz ditambahkan & diuji.", Toast.LENGTH_SHORT).show()
                                            load()
                                        }.onFailure { actionError = it.message ?: "Gagal menambahkan akun." }
                                    } finally {
                                        submitting = false
                                    }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 11.dp)
                    ) {
                        Text(if (submitting) "MEMPROSES…" else "MASUK", color = MzInkDark, fontSize = 11.sp, fontWeight = FontWeight.Black)
                    }
                    IconButton(onClick = { load() }, enabled = !accountLoad.loading) {
                        Icon(Icons.Default.Refresh, "Muat ulang", tint = MzMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }
            "register" -> {
                // ---- Daftar: sandi + konfirmasi + kode verifikasi + kode undangan ----
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = password, onValueChange = { password = it },
                        label = { Text("Kata sandi (min 6)", fontSize = 10.sp) },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f), colors = darkFieldColors()
                    )
                    OutlinedTextField(
                        value = password2, onValueChange = { password2 = it },
                        label = { Text("Ulangi sandi", fontSize = 10.sp) },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f), colors = darkFieldColors()
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = code, onValueChange = { code = it },
                        label = { Text("Kode verifikasi", fontSize = 10.sp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        colors = darkFieldColors()
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(9.dp))
                            .background(if (cooldown > 0 || sendingCode) MzOrange.copy(alpha = 0.45f) else MzOrange)
                            .clickable(enabled = email.isNotBlank() && cooldown == 0 && !sendingCode && !submitting) {
                                scope.launch {
                                    actionError = ""; sendingCode = true
                                    runCatching { MaxAdzRepository.sendCode(email.trim(), "register") }
                                        .onSuccess {
                                            cooldown = 60
                                            Toast.makeText(context, "Kode verifikasi dikirim ke email MaxAdz.", Toast.LENGTH_SHORT).show()
                                        }
                                        .onFailure { actionError = it.message ?: "Gagal mengirim kode." }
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
                            color = MzInkDark, fontSize = 10.sp, fontWeight = FontWeight.Black
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = inviteCode, onValueChange = { inviteCode = it },
                    label = { Text("Kode undangan (opsional)", fontSize = 10.sp) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    colors = darkFieldColors()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Belum punya akun? Minta kode verifikasi ke email, isi sandi + ulangi sandi, lalu Daftar.",
                    color = MzMuted, fontSize = 9.sp
                )
                Spacer(Modifier.height(6.dp))
                val registerEnabled = email.isNotBlank() && code.isNotBlank() &&
                    password.length >= 6 && password == password2 && !submitting
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                        .background(if (registerEnabled) MzOrange else MzOrange.copy(alpha = 0.4f))
                        .clickable(enabled = registerEnabled) {
                            scope.launch {
                                actionError = ""
                                submitting = true
                                try {
                                    runCatching {
                                        MaxAdzRepository.create(
                                            label = email.trim().substringBefore('@'),
                                            email = email.trim(),
                                            password = password,
                                            verificationCode = code.trim(),
                                            purpose = "register",
                                            inviteCode = inviteCode.trim()
                                        )
                                    }.onSuccess {
                                        email = ""; password = ""; password2 = ""; code = ""; inviteCode = ""
                                        Toast.makeText(context, "Akun MaxAdz terdaftar via OTP ✓", Toast.LENGTH_SHORT).show()
                                        load()
                                    }.onFailure { actionError = it.message ?: "Gagal mendaftar akun MaxAdz." }
                                } finally {
                                    submitting = false
                                }
                            }
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (submitting) "MEMPROSES…" else "DAFTAR & SIMPAN", color = MzInkDark, fontSize = 11.sp, fontWeight = FontWeight.Black)
                }
            }
            else -> {
                // ---- Lupa sandi: reset password via OTP ----
                Text(
                    "Punya akun tapi lupa sandi? Minta kode, masukkan kode + sandi baru (kosongkan sandi untuk acak).",
                    color = MzMuted, fontSize = 9.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = code, onValueChange = { code = it },
                        label = { Text("Kode verifikasi", fontSize = 10.sp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        colors = darkFieldColors()
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(9.dp))
                            .background(if (cooldown > 0 || sendingCode) MzOrange.copy(alpha = 0.45f) else MzOrange)
                            .clickable(enabled = email.isNotBlank() && cooldown == 0 && !sendingCode && !submitting) {
                                scope.launch {
                                    actionError = ""; sendingCode = true
                                    runCatching { MaxAdzRepository.sendCode(email.trim(), "reset") }
                                        .onSuccess {
                                            cooldown = 60
                                            Toast.makeText(context, "Kode verifikasi dikirim ke email MaxAdz.", Toast.LENGTH_SHORT).show()
                                        }
                                        .onFailure { actionError = it.message ?: "Gagal mengirim kode." }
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
                            color = MzInkDark, fontSize = 10.sp, fontWeight = FontWeight.Black
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text("Sandi baru (opsional — kosongkan untuk acak)", fontSize = 10.sp) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(), colors = darkFieldColors()
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                        .background(if (email.isNotBlank() && code.isNotBlank() && !submitting) MzOrange else MzOrange.copy(alpha = 0.4f))
                        .clickable(enabled = email.isNotBlank() && code.isNotBlank() && !submitting) {
                            scope.launch {
                                actionError = ""
                                submitting = true
                                try {
                                    val pwd = password.ifBlank {
                                        java.util.UUID.randomUUID().toString().replace("-", "").take(16)
                                    }
                                    runCatching {
                                        MaxAdzRepository.create(
                                            label = email.trim().substringBefore('@'),
                                            email = email.trim(),
                                            password = pwd,
                                            verificationCode = code.trim(),
                                            purpose = "reset"
                                        )
                                    }.onSuccess {
                                        email = ""; password = ""; code = ""
                                        Toast.makeText(context, "Sandi direset & akun tersimpan ✓", Toast.LENGTH_SHORT).show()
                                        load()
                                    }.onFailure { actionError = it.message ?: "Gagal reset sandi." }
                                } finally {
                                    submitting = false
                                }
                            }
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (submitting) "MEMPROSES…" else "SIMPAN SANDI BARU", color = MzInkDark, fontSize = 11.sp, fontWeight = FontWeight.Black)
                }
                Text(
                    "Kode dikirim ke inbox email MaxAdz (cek juga folder spam).",
                    color = MzMuted, fontSize = 9.sp
                )
            }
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
                            label = email.trim().substringBefore('@'),
                            email = email.trim(),
                            accessToken = accessToken,
                            refreshToken = refreshToken
                        )
                    }.onSuccess {
                        Toast.makeText(context, "Sesi MaxAdz tersimpan ✓", Toast.LENGTH_SHORT).show()
                        showSiteLogin = false
                        email = ""; password = ""; password2 = ""; code = ""; inviteCode = ""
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
