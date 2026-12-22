package com.flowgen.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.AiProviderInfo
import com.flowgen.ai.account.AiProviderModel
import com.flowgen.ai.account.ProviderRepository
import kotlinx.coroutines.launch

private val PvPanel = Color(0xFF17171C)
private val PvPanelAlt = Color(0xFF202027)
private val PvAccent = Color(0xFFFF3038)
private val PvMuted = Color(0xFF96969F)
private val PvGreen = Color(0xFF39FF88)
private val PvDeepGreen = Color(0xFF00C46A)
private val PvWarn = Color(0xFFFFB454)
private val PvRed = Color(0xFFFF3B47)

private enum class ModelFilter(val label: String, val category: String?) {
    All("Semua", null),
    Llm("LLM", ProviderRepository.CATEGORY_LLM),
    Vision("Vision", ProviderRepository.CATEGORY_VISION),
    Image("Image", ProviderRepository.CATEGORY_IMAGE)
}

/**
 * Admin Center → Provider. Provider pertama: Cloudflare Workers AI. Owner/Admin
 * mengisi Account ID + API token, menyinkronkan daftar model (LLM, Vision,
 * Image) lalu menyalakan / mematikan tiap model. Model Vision yang ON dipakai
 * alat Metadata.
 */
@Composable
internal fun AdminProviderSection() {
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf<AiProviderInfo?>(null) }
    val models = remember { mutableStateListOf<AiProviderModel>() }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf("") }
    var apiToken by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(ModelFilter.All) }
    var query by remember { mutableStateOf("") }
    val toggling = remember { mutableStateListOf<String>() }
    // Blok provider ringkas (menciut); ditekan → tampil lengkap, ditekan lagi → menciut.
    var expanded by remember { mutableStateOf(false) }

    suspend fun reloadModels(p: AiProviderInfo) {
        val list = ProviderRepository.loadModels(p.id)
        models.clear(); models.addAll(list)
    }

    fun reload() {
        scope.launch {
            loading = true; error = ""
            try {
                val p = ProviderRepository.loadStatus()
                provider = p
                accountId = p.accountId
                reloadModels(p)
            } catch (e: Exception) {
                error = e.message ?: "Gagal memuat provider."
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { reload() }

    fun save(active: Boolean? = null) {
        scope.launch {
            busy = "save"; error = ""; info = ""
            try {
                val p = ProviderRepository.saveProvider(accountId, apiToken.ifBlank { null }, active)
                provider = p
                accountId = p.accountId
                apiToken = ""
                info = if (active != null) (if (active) "Provider Cloudflare ON." else "Provider Cloudflare OFF.") else "Pengaturan Cloudflare tersimpan."
            } catch (e: Exception) {
                error = e.message ?: "Gagal menyimpan."
            } finally {
                busy = ""
            }
        }
    }

    fun sync() {
        scope.launch {
            busy = "sync"; error = ""; info = ""
            try {
                val (p, summary) = ProviderRepository.syncModels()
                provider = p
                reloadModels(p)
                info = "Sinkron selesai: ${summary.first} baru, ${summary.second} diperbarui" +
                    if (summary.third > 0) ", ${summary.third} tidak tersedia lagi (OFF)." else "."
            } catch (e: Exception) {
                error = e.message ?: "Gagal sinkron model."
                runCatching { provider = ProviderRepository.loadStatus() }
            } finally {
                busy = ""
            }
        }
    }

    fun setActive(targets: List<AiProviderModel>, active: Boolean) {
        val ids = targets.filter { it.isActive != active }.map { it.id }
        if (ids.isEmpty()) return
        scope.launch {
            toggling.addAll(ids); error = ""
            try {
                ProviderRepository.setModelsActive(ids, active)
                val set = ids.toSet()
                for (i in models.indices) if (models[i].id in set) models[i] = models[i].copy(isActive = active)
            } catch (e: Exception) {
                error = e.message ?: "Gagal mengubah status model."
            } finally {
                toggling.removeAll(ids.toSet())
            }
        }
    }

    val filtered = models.filter { m ->
        (filter.category == null || filter.category in m.capabilities) &&
            (query.isBlank() || m.name.contains(query, true) || m.code.contains(query, true) || m.task.contains(query, true))
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            // Provider ChatGPT (login Google, banyak akun) — blok ringkas, ditekan → muncul ke bawah.
            item(key = "chatgpt_provider") { ChatGptProviderBlock() }
            item(key = "freebeat_provider") { FreebeatProviderBlock() }
            item(key = "maxadz_provider") { com.flowgen.ai.account.MaxAdzProviderBlock() }
            item(key = "arena_provider") { com.flowgen.ai.account.ArenaProviderBlock() }
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(PvPanel).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFF38020).copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.Cloud, null, tint = Color(0xFFF38020), modifier = Modifier.size(16.dp)) }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(provider?.name?.ifBlank { null } ?: "Cloudflare Workers AI", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "LLM · Vision · Image" + if (models.isNotEmpty()) " · ${models.count { it.isActive }}/${models.size} model ON" else "",
                                color = PvMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        val p = provider
                        if (p != null) {
                            Text(if (p.isActive) "ON" else "OFF", color = if (p.isActive) PvGreen else PvMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(4.dp))
                            Switch(
                                checked = p.isActive,
                                onCheckedChange = { save(active = it) },
                                enabled = busy.isEmpty(),
                                colors = SwitchDefaults.colors(checkedTrackColor = PvDeepGreen),
                                modifier = Modifier.scale(0.72f).height(24.dp)
                            )
                        }
                        Icon(
                            if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (expanded) "Ciutkan" else "Tampilkan semua",
                            tint = PvMuted, modifier = Modifier.size(20.dp)
                        )
                    }
                    if (!expanded) {
                        if (error.isNotBlank()) Text(error, color = PvRed, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        else if (info.isNotBlank()) Text(info, color = PvGreen, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                    if (loading && provider == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = PvAccent, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Memuat provider…", color = PvMuted, fontSize = 10.sp)
                        }
                    }
                    PvField("Account ID", accountId, { accountId = it.trim() }, "32 karakter, dari dashboard Cloudflare")
                    PvField(
                        label = "API Token" + (provider?.takeIf { it.tokenSet }?.let { " · tersimpan ${it.tokenHint}" } ?: " · belum diisi"),
                        value = apiToken,
                        onChange = { apiToken = it.trim() },
                        placeholder = if (provider?.tokenSet == true) "Kosongkan bila tidak diganti" else "Token dengan izin Workers AI",
                        password = !showToken,
                        trailing = {
                            Text(
                                if (showToken) "Sembunyi" else "Lihat", color = PvMuted, fontSize = 9.sp,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        },
                        onTrailing = { showToken = !showToken }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PvButton("Simpan", PvAccent, busy == "save", busy.isEmpty() && !loading, Modifier.weight(1f)) { save() }
                        PvButton("Sinkron Model", PvDeepGreen, busy == "sync", busy.isEmpty() && !loading && provider != null, Modifier.weight(1f), Icons.Default.Sync) { sync() }
                        Surface(onClick = { reload() }, enabled = busy.isEmpty(), color = PvPanelAlt, shape = RoundedCornerShape(8.dp), modifier = Modifier.height(30.dp)) {
                            Box(Modifier.padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Refresh, "Muat ulang", tint = Color.White, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    provider?.let { p ->
                        val synced = p.lastSyncedAt.takeIf { it.isNotBlank() }?.replace('T', ' ')?.take(16)
                        Text(
                            "Sinkron terakhir: ${synced?.let { "$it UTC" } ?: "belum pernah"}",
                            color = PvMuted, fontSize = 9.sp
                        )
                        if (p.lastError.isNotBlank()) Text("Error terakhir: ${p.lastError}", color = PvWarn, fontSize = 9.sp, lineHeight = 12.sp)
                    }
                    if (error.isNotBlank()) Text(error, color = PvRed, fontSize = 10.sp, lineHeight = 13.sp)
                    if (info.isNotBlank()) Text(info, color = PvGreen, fontSize = 10.sp, lineHeight = 13.sp)
                    Text(
                        "API token hanya disimpan di server (tidak pernah dikirim balik ke aplikasi). Model Vision yang ON dipakai alat Metadata.",
                        color = PvMuted, fontSize = 8.sp, lineHeight = 11.sp
                    )
                    }
                }
            }

            if (expanded) {

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    ModelFilter.entries.forEach { f ->
                        val counts = f.category?.let { provider?.counts?.get(it) }
                        val active = models.count { (f.category == null || f.category in it.capabilities) && it.isActive }
                        val total = models.count { f.category == null || f.category in it.capabilities }
                        val label = "${f.label} ${counts?.first ?: active}/${counts?.second ?: total}"
                        Surface(
                            onClick = { filter = f },
                            color = if (filter == f) PvAccent else PvPanel,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f).height(26.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(label, color = Color.White, fontSize = 9.sp, fontWeight = if (filter == f) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                            }
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.weight(1f).height(28.dp).clip(RoundedCornerShape(8.dp)).background(PvPanel).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Search, null, tint = PvMuted, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text("Cari model…", color = PvMuted, fontSize = 10.sp)
                            BasicTextField(
                                value = query, onValueChange = { query = it }, singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 10.sp),
                                cursorBrush = SolidColor(PvAccent), modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    PvMini("ON semua", PvDeepGreen, filtered.isNotEmpty()) { setActive(filtered, true) }
                    PvMini("OFF semua", PvMuted, filtered.isNotEmpty()) { setActive(filtered, false) }
                }
            }

            if (!loading && models.isEmpty()) {
                item {
                    Text(
                        if (provider?.tokenSet == true && provider?.accountId?.isNotBlank() == true)
                            "Belum ada model. Tekan \"Sinkron Model\" untuk mengambil daftar model Cloudflare."
                        else "Isi Account ID & API token Cloudflare, simpan, lalu tekan \"Sinkron Model\".",
                        color = PvMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            } else if (filtered.isEmpty() && models.isNotEmpty()) {
                item { Text("Tidak ada model yang cocok.", color = PvMuted, fontSize = 10.sp) }
            }

            items(filtered, key = { it.id }) { m ->
                ModelRow(m, toggling.contains(m.id)) { setActive(listOf(m), it) }
            }
            }
        }
    }
}

@Composable
private fun ModelRow(m: AiProviderModel, busy: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(PvPanel)
            .border(1.dp, if (m.isActive) PvDeepGreen.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(m.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                m.capabilities.forEach { cap ->
                    val (label, color) = when (cap) {
                        ProviderRepository.CATEGORY_VISION -> "VISION" to Color(0xFF6FB7FF)
                        ProviderRepository.CATEGORY_IMAGE -> "IMAGE" to Color(0xFFD08CFF)
                        else -> "LLM" to PvWarn
                    }
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 4.dp, vertical = 1.dp)) {
                        Text(label, color = color, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (m.removed) Text("TIDAK TERSEDIA", color = PvRed, fontSize = 7.sp, fontWeight = FontWeight.Bold)
            }
            Text(m.code, color = PvMuted, fontSize = 8.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (m.description.isNotBlank()) {
                Text(m.description, color = PvMuted.copy(alpha = 0.8f), fontSize = 8.sp, lineHeight = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(4.dp))
        if (busy) {
            CircularProgressIndicator(color = PvGreen, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        } else {
            Switch(
                checked = m.isActive,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedTrackColor = PvDeepGreen),
                modifier = Modifier.scale(0.68f).height(22.dp)
            )
        }
    }
}

@Composable
private fun PvField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    password: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onTrailing: (() -> Unit)? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = PvMuted, fontSize = 9.sp)
        Row(
            Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(8.dp)).background(PvPanelAlt).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(placeholder, color = PvMuted.copy(alpha = 0.7f), fontSize = 10.sp, maxLines = 1)
                BasicTextField(
                    value = value, onValueChange = onChange, singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(PvAccent),
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (trailing != null && onTrailing != null) {
                Surface(onClick = onTrailing, color = Color.Transparent) { trailing() }
            }
        }
    }
}

@Composable
private fun PvButton(
    label: String,
    color: Color,
    loading: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick, enabled = enabled,
        color = if (enabled || loading) color else color.copy(alpha = 0.4f),
        shape = RoundedCornerShape(8.dp), modifier = modifier.height(30.dp)
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (loading) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(12.dp))
            else if (icon != null) Icon(icon, null, tint = Color.White, modifier = Modifier.size(13.dp))
            if (loading || icon != null) Spacer(Modifier.width(5.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PvMini(label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled,
        color = color.copy(alpha = if (enabled) 0.22f else 0.08f),
        shape = RoundedCornerShape(8.dp), modifier = Modifier.height(28.dp)
    ) {
        Box(Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(label, color = if (color == PvMuted) Color.White else color, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
}
