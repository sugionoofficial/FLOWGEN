package com.flowgen.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.reply.browser.BrowserBatchPlan
import com.flowgen.ai.reply.browser.BrowserBatchProgress

@Composable
internal fun TikTokBrowserBatchAction(enabled: Boolean, hint: String, onPrepare: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = onPrepare, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag("tiktok_batch_prepare")) {
            Text("Kirim semua dengan AI")
        }
        Text(hint, fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun TikTokBrowserBatchConfirmation(plan: BrowserBatchPlan, onCancel: () -> Unit, onConfirm: (Boolean) -> Unit) {
    var approved by remember(plan) { mutableStateOf(false) }
    var submitted by remember(plan) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("AI membalas satu antrean") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${plan.items.size} komentar · akun @${plan.account}", fontWeight = FontWeight.Bold)
                Text(plan.post, fontSize = 11.sp)
                Text("AI akan membuat dan mengirim balasan yang lolos pemeriksaan. Tidak perlu membuka atau menyetujui setiap draf.")
                Text("Hanya komentar dalam antrean ini, termasuk komentar lama yang sudah dimuat. Komentar baru sesudah konfirmasi tidak ditambahkan. ${plan.excluded} komentar lain tidak masuk antrean.", fontSize = 12.sp)
                Text("Sisa batas hari ini: ${plan.remainingAtPreview}/${plan.daily} upaya. Kiriman berurutan, minimal 2 menit sekali. Model: ${plan.settings.model}", fontSize = 12.sp)
                Text("Kasus sensitif/ambigu ditahan. CAPTCHA, pergantian akun/halaman, aplikasi tidak aktif atau hasil kirim belum pasti akan menghentikan antrean. Tidak mencoba ulang kiriman yang belum pasti.", fontSize = 12.sp)
                Row {
                    Checkbox(checked = approved, onCheckedChange = { approved = it }, modifier = Modifier.testTag("tiktok_batch_consent"))
                    Text("Saya mengizinkan AI membuat dan mengirim balasan publik untuk antrean ini tanpa persetujuan per komentar.", Modifier.weight(1f).padding(top = 10.dp), fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (approved && !submitted) { submitted = true; onConfirm(true) } }, enabled = approved && !submitted, modifier = Modifier.testTag("tiktok_batch_confirm")) {
                Text("Jalankan AI & kirim semua")
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Batal") } },
    )
}

@Composable
internal fun TikTokBrowserBatchStatus(progress: BrowserBatchProgress) {
    Column(Modifier.fillMaxWidth().testTag("tiktok_batch_status"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Antrean AI · ${progress.processed}/${progress.total} selesai diproses", fontWeight = FontWeight.Bold)
        Text(progress.summary(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (progress.phase) {
            "waiting" -> Text("Jeda ${(progress.waitMillis + 999) / 1000} dtk; AI melanjutkan sendiri.", fontSize = 12.sp)
            "paused" -> Text("Dijeda. Periksa status tiap upaya; hasil belum pasti tidak dikirim ulang.", fontSize = 12.sp)
            "limited" -> Text("Batas antrean tercapai; sisa komentar belum diproses.", fontSize = 12.sp)
            "complete" -> Text("Antrean ini selesai. Yang ditahan tidak dikirim otomatis.", fontSize = 12.sp)
        }
    }
}
