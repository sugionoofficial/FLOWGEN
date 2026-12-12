package com.flowgen.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.config.FeatureKeys
import com.flowgen.ai.config.RemoteConfigRepository
import kotlinx.coroutines.launch

private val AfPanel = Color(0xFF17171C)
private val AfPanelAlt = Color(0xFF202027)
private val AfAccent = Color(0xFFFF3038)
private val AfMuted = Color(0xFF8A8A93)
private val AfOk = Color(0xFF34D399)
private val AfWarn = Color(0xFFFFC46B)
private val AfOff = Color(0xFF6B6B75)

private data class FeatureForm(
    val key: String,
    val label: String,
    val active: Boolean,
    val info: String,
    val maintenance: Boolean,
    val maintenanceMessage: String
)

private fun formsFrom(raw: org.json.JSONObject?): List<FeatureForm> {
    fun active(key: String, def: Boolean) = raw?.optBoolean(key, def) ?: def
    fun info(key: String) = raw?.optString("info_$key", "").orEmpty()
    fun maint(key: String) = raw?.optBoolean("maint_$key", false) ?: false
    fun msg(key: String) = raw?.optString("maint_msg_$key", "").orEmpty()
    return listOf(
        FeatureForm(FeatureKeys.GOOGLE_FLOW, "Google Flow", active(FeatureKeys.GOOGLE_FLOW, true), info(FeatureKeys.GOOGLE_FLOW), maint(FeatureKeys.GOOGLE_FLOW), msg(FeatureKeys.GOOGLE_FLOW)),
        FeatureForm(FeatureKeys.FREEBEAT, "Freebeat Music", active(FeatureKeys.FREEBEAT, true), info(FeatureKeys.FREEBEAT), maint(FeatureKeys.FREEBEAT), msg(FeatureKeys.FREEBEAT)),
        FeatureForm(FeatureKeys.MAXADZ, "MaxAdz", active(FeatureKeys.MAXADZ, true), info(FeatureKeys.MAXADZ), maint(FeatureKeys.MAXADZ), msg(FeatureKeys.MAXADZ))
    )
}

/**
 * Halaman Admin Center: edit informasi fitur aktif dan status maintenance
 * untuk kartu di halaman Generate (Google Flow, Freebeat Music, MaxAdz).
 * Menyimpan ke app_settings › feature_flags (staff-only via RLS).
 */
@Composable
fun AdminFeatureSection() {
    var forms by remember { mutableStateOf<List<FeatureForm>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val raw = RemoteConfigRepository.fetchFeatureFlagsRaw()
        forms = formsFrom(raw)
        if (raw == null) error = "Gagal memuat konfigurasi terbaru — data menampilkan nilai default. Coba simpan ulang setelah koneksi pulih."
    }

    val current = forms
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Fitur & Maintenance",
            color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold
        )
        Text(
            "Atur informasi yang tampil di kartu Generate dan siapkan tampilan maintenance " +
                "untuk Google Flow, Freebeat Music, dan MaxAdz. Saat maintenance aktif, pengguna " +
                "melihat layar premium dan fitur tidak bisa dibuka.",
            color = AfMuted, fontSize = 11.sp, lineHeight = 16.sp
        )

        if (current == null) {
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                Text("Memuat konfigurasi…", color = AfMuted, fontSize = 12.sp)
            }
            return@Column
        }

        current.forEachIndexed { index, form ->
            val statusLabel = when {
                !form.active -> "NONAKTIF"
                form.maintenance -> "PERAWATAN"
                else -> "AKTIF"
            }
            val statusColor = when {
                !form.active -> AfOff
                form.maintenance -> AfWarn
                else -> AfOk
            }
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AfPanel)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(form.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(statusColor.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(statusLabel, color = statusColor, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Fitur aktif", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (form.active) "Kartu bisa diklik sesuai alur normal."
                            else "Kartu tampil nonaktif dan tidak bisa diklik.",
                            color = AfMuted, fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = form.active,
                        enabled = !saving,
                        onCheckedChange = { v ->
                            forms = current.toMutableList().also {
                                it[index] = form.copy(active = v, maintenance = if (v) form.maintenance else false)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = AfAccent,
                            checkedThumbColor = Color.White,
                            uncheckedTrackColor = AfPanelAlt,
                            uncheckedThumbColor = AfMuted
                        )
                    )
                }

                OutlinedTextField(
                    value = form.info,
                    onValueChange = { v ->
                        forms = current.toMutableList().also { it[index] = form.copy(info = v) }
                    },
                    label = { Text("Informasi fitur (tampil di kartu Generate)") },
                    placeholder = { Text("Contoh: Generate Image & Generate Video") },
                    singleLine = true,
                    enabled = !saving && form.active,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Maintenance", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Pengguna melihat tampilan premium — fitur tidak bisa diklik.",
                            color = AfMuted, fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = form.maintenance,
                        enabled = !saving && form.active,
                        onCheckedChange = { v ->
                            forms = current.toMutableList().also { it[index] = form.copy(maintenance = v) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = AfWarn,
                            checkedThumbColor = Color.White,
                            uncheckedTrackColor = AfPanelAlt,
                            uncheckedThumbColor = AfMuted
                        )
                    )
                }

                if (form.maintenance) {
                    OutlinedTextField(
                        value = form.maintenanceMessage,
                        onValueChange = { v ->
                            forms = current.toMutableList().also { it[index] = form.copy(maintenanceMessage = v) }
                        },
                        label = { Text("Pesan maintenance untuk pengguna") },
                        placeholder = { Text("Contoh: Perawatan server hingga 15.00 WIB. Terima kasih atas kesabaran Anda.") },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        error?.let { Text(it, color = AfAccent, fontSize = 11.sp) }
        notice?.let { Text(it, color = AfOk, fontSize = 11.sp) }

        Button(
            onClick = {
                if (saving) return@Button
                val snapshot = current
                saving = true
                error = null
                notice = null
                scope.launch {
                    val edits = mutableMapOf<String, Any?>()
                    snapshot.forEach { f ->
                        edits[f.key] = f.active
                        edits["info_${f.key}"] = f.info.trim()
                        edits["maint_${f.key}"] = f.maintenance
                        edits["maint_msg_${f.key}"] = f.maintenanceMessage.trim()
                    }
                    val ok = RemoteConfigRepository.saveFeatureFlags(edits)
                    saving = false
                    if (ok) {
                        notice = "Tersimpan. Halaman Generate memakai nilai terbaru saat dibuka ulang."
                    } else {
                        error = "Gagal menyimpan — periksa koneksi atau pastikan akun memiliki role staff."
                    }
                }
            },
            enabled = !saving,
            colors = ButtonDefaults.buttonColors(containerColor = AfAccent, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(44.dp)
        ) {
            Text(
                if (saving) "Menyimpan…" else "SIMPAN PERUBAHAN",
                fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp
            )
        }

        Spacer(Modifier.size(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(RoundedCornerShape(999.dp)).background(AfWarn))
            Spacer(Modifier.width(6.dp))
            Text(
                "Maintenance mengalahkan status paket: pelanggan pun melihat layar perawatan.",
                color = AfMuted, fontSize = 9.sp
            )
        }
        Spacer(Modifier.size(24.dp))
    }
}
