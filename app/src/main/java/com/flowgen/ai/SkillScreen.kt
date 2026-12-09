package com.flowgen.ai

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.PersonPin
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SkillBg = Color(0xFF09090B)
private val SkillPanel = Color(0xFF17171C)
private val SkillAccent = Color(0xFFFF3038)
private val SkillMuted = Color(0xFF96969F)

/**
 * Halaman **Skill** — pustaka skill yang dapat diaktifkan untuk alur kerja generate.
 * Setiap skill ditampilkan sebagai "tombol kecil" dalam baris; skill lain dapat
 * ditambah sejajar dengannya nanti. Saat ini menampilkan **Bulk Flow** yang
 * khusus untuk provider Google Flow.
 */
@Composable
fun SkillScreen(
    padding: PaddingValues,
    planCode: String? = null,
    planName: String? = null,
    maxBulkAccounts: Int? = null,
    hasActiveSubscription: Boolean = true,
    premiumUnlocked: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onStartGoogleFlowGeneration: (String, String) -> Unit = { _, _ -> }
) {
    if (!hasActiveSubscription) {
        PremiumLockedScreen(
            title = "Skill", featureName = "Skill Studio",
            description = "Bulk Flow dan Character Sheet tersedia untuk pelanggan aktif. Google Flow biasa dan semua Tools tetap gratis.",
            modifier = Modifier.padding(padding), onOpenSubscription = onRequireSubscription
        )
        return
    }
    var openBulk by rememberSaveable { mutableStateOf(false) }
    var openSheet by rememberSaveable { mutableStateOf(false) }
    if (openSheet && !premiumUnlocked) {
        // Character Sheet juga fitur premium: tampilkan kartu paket.
        BackHandler { openSheet = false }
        PremiumLockedScreen(
            title = "Character Sheet 10 Sudut",
            featureName = "Character Sheet",
            description = "Buat character sheet 10 sudut (realistis / anime / sketsa) untuk referensi konsisten.",
            modifier = Modifier.padding(padding),
            onOpenSubscription = { openSheet = false; onRequireSubscription() }
        )
        return
    }
    if (openSheet) {
        CharacterSheetScreen(
            padding = padding,
            onStartGoogleFlowGeneration = onStartGoogleFlowGeneration,
            hasActiveSubscription = hasActiveSubscription,
            onRequireSubscription = onRequireSubscription,
            onBack = { openSheet = false }
        )
        return
    }
    val context = LocalContext.current

    // Bulk Flow Studio dirender sebagai halaman penuh tersendiri — BUKAN di dalam
    // Column yang bisa di-scroll. Studio punya verticalScroll sendiri; menaruhnya
    // di dalam parent verticalScroll menyebabkan IllegalStateException
    // ("measured with an infinity maximum height constraints") → aplikasi keluar.
    if (openBulk && !premiumUnlocked) {
        // Bulk Flow khusus pelanggan paket: tampilkan kartu premium + daftar paket.
        BackHandler { openBulk = false }
        PremiumLockedScreen(
            title = "Bulk Flow",
            featureName = "Bulk Flow",
            description = "Jalankan generate Google Flow massal dari banyak akun sekaligus dalam satu antrean.",
            modifier = Modifier.padding(padding),
            onOpenSubscription = { openBulk = false; onRequireSubscription() }
        )
        return
    }
    if (openBulk) {
        val closeBulk: () -> Unit = {
            if (BulkFlowController.isRunning) {
                android.widget.Toast.makeText(
                    context,
                    "Bulk sedang berjalan. Batalkan bulk terlebih dahulu untuk kembali.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                openBulk = false
            }
        }
        BackHandler(onBack = closeBulk)
        BulkFlowScreen(
            padding = padding,
            planCode = planCode,
            planName = planName,
            maxBulkAccounts = maxBulkAccounts,
            hasActiveSubscription = hasActiveSubscription,
            onRequireSubscription = onRequireSubscription,
            onBack = closeBulk
        )
        return
    }

    Column(
        Modifier.fillMaxSize().background(SkillBg).padding(padding)
            .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SKILL", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "Pustaka skill yang dapat Anda aktifkan untuk alur kerja generate.",
            color = SkillMuted, fontSize = 11.sp
        )

        Text("SKILL TERSEDIA", color = SkillAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)

        // Baris tombol skill kecil — skill lain bisa ditambah sejajar di sini.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SkillTile(
                title = "BULK FLOW",
                subtitle = if (premiumUnlocked) "Google Flow • daftar" else "Khusus pelanggan paket",
                icon = Icons.Default.VideoLibrary,
                locked = !premiumUnlocked,
                onClick = { openBulk = true }
            )
        }
        SkillTile(
            title = "CHARACTER SHEET 10 SUDUT",
            subtitle = if (premiumUnlocked) "Google Flow • realistis / anime / sketsa" else "Khusus pelanggan paket",
            icon = Icons.Default.PersonPin,
            locked = !premiumUnlocked,
            onClick = { openSheet = true }
        )

        Text(
            "Skill lain akan tersedia dan tampil sejajar di sini.",
            color = SkillMuted, fontSize = 10.sp
        )
    }
}

/** Tombol/kartu skill kecil — pola yang bisa direplikasi untuk skill baru. */
@Composable
private fun SkillTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    locked: Boolean = false,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = SkillPanel),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(34.dp).background(SkillAccent.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            ) {
                Icon(icon, contentDescription = null, tint = SkillAccent, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.size(11.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = SkillMuted, fontSize = 10.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(
                if (locked) "PREMIUM ›" else "BUKA ›",
                color = SkillAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold
            )
        }
    }
}
