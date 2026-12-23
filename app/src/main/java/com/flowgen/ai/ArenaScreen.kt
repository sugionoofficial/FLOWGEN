package com.flowgen.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.arena.ArenaAgent
import com.flowgen.ai.arena.ArenaChatMessage
import com.flowgen.ai.arena.ArenaImage
import com.flowgen.ai.arena.ArenaRepository
import com.flowgen.ai.arena.ArenaSpec
import com.flowgen.ai.arena.ArenaVideoSheet
import com.flowgen.ai.arena.arenaFormReady
import com.flowgen.ai.arena.arenaSpec
import com.flowgen.ai.arena.arenaThumbnail
import com.flowgen.ai.arena.arenaVideoContactSheet
import com.flowgen.ai.arena.composeAgentMessage
import com.flowgen.ai.arena.loadArenaImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ArenaBg = Color(0xFF08080B)
private val ArenaPanel = Color(0xFF121216)
private val ArenaPanelAlt = Color(0xFF1C1C23)
private val ArenaBorder = Color(0xFF2A2A33)
private val ArenaAccent = Color(0xFFFF3038)
private val ArenaMuted = Color(0xFF8E8E99)
private val ArenaGreen = Color(0xFF39FF88)

private data class PendingPhoto(val uri: Uri, val image: ArenaImage, val thumb: ImageBitmap?)

/**
 * Arena Workspace — katalog agent dengan **workspace per agent**, bukan chat
 * kosong: tiap agent punya formulir, preset, foto referensi, dan aksi hasil
 * yang jelas. Semua fitur FLOWGEN gratis; yang membatasi hanya kuota harian
 * (pengaman biaya) dan agent khusus staff.
 */
@Composable
fun ArenaScreen(
    padding: PaddingValues,
    staff: Boolean = false,
    onOpenTool: (String) -> Unit = {}
) {
    var agents by remember { mutableStateOf<List<ArenaAgent>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf<ArenaAgent?>(null) }
    var reloadKey by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reloadKey) {
        loading = true
        failure = null
        runCatching { ArenaRepository.loadAgents() }
            .onSuccess { agents = it }
            .onFailure { failure = it.message ?: "Gagal memuat Arena Workspace." }
        loading = false
    }

    fun updateAgent(updated: ArenaAgent) {
        agents = agents.map { if (it.code == updated.code) updated else it }
        if (opened?.code == updated.code) opened = updated
    }

    val active = opened
    if (active != null) {
        ArenaWorkspace(
            agent = active,
            staff = staff,
            padding = padding,
            onBack = { opened = null },
            onAgentChanged = { updateAgent(it) },
            onOpenTool = onOpenTool
        )
        return
    }

    Column(Modifier.fillMaxSize().background(ArenaBg).padding(padding)) {
        ArenaHero(agentCount = agents.size, activeCount = agents.count { it.enabled })

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ArenaAccent, modifier = Modifier.size(22.dp))
            }

            failure != null -> Column(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(failure.orEmpty(), color = ArenaAccent, fontSize = 12.sp)
                TextButton(onClick = { reloadKey += 1 }) {
                    Text("COBA LAGI", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            agents.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Belum ada agent yang aktif.", color = ArenaMuted, fontSize = 12.sp)
            }

            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(agents) { agent ->
                    ArenaAgentCard(
                        agent = agent,
                        staff = staff,
                        onToggle = { next ->
                            scope.launch {
                                runCatching { ArenaRepository.setEnabled(agent.code, next) }
                                    .onSuccess { updateAgent(agent.copy(enabled = next)) }
                                    .onFailure { failure = it.message ?: "Gagal menyimpan saklar agent." }
                            }
                        },
                        onOpen = { opened = agent }
                    )
                }
                item {
                    Text(
                        "Setiap agent punya formulir sendiri dan hanya menghasilkan draf. " +
                            "Tidak ada agent yang bisa menekan Generate, mengubah akun, atau mengunggah media.",
                        color = ArenaMuted,
                        fontSize = 9.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ArenaHero(agentCount: Int, activeCount: Int) {
    Box(Modifier.fillMaxWidth().height(136.dp)) {
        Box(
            Modifier.matchParentSize().background(
                Brush.linearGradient(listOf(Color(0xFF3B0A10), Color(0xFF120A12), ArenaBg))
            )
        )
        Box(
            Modifier.size(220.dp).align(Alignment.TopEnd).background(
                Brush.radialGradient(listOf(ArenaAccent.copy(alpha = 0.28f), Color.Transparent))
            )
        )
        Column(
            Modifier.align(Alignment.BottomStart).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "ARENA WORKSPACE",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.6.sp
            )
            Text(
                "Pilih agent, isi formulirnya, dapatkan hasil terstruktur. Semua gratis.",
                color = Color(0xFFC9C9D2),
                fontSize = 11.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ArenaChip("$agentCount agent")
                ArenaChip("$activeCount aktif")
                ArenaChip("tanpa langganan")
            }
        }
    }
}

@Composable
private fun ArenaAgentCard(
    agent: ArenaAgent,
    staff: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpen: () -> Unit
) {
    val spec = remember(agent.code) { arenaSpec(agent.code) }
    val accent = Color(spec.accent)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.22f), ArenaPanel)))
            .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(18.dp))
            .clickable { onOpen() }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(accent.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(arenaIcon(agent.icon), contentDescription = agent.name, tint = accent, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(agent.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (agent.staffOnly) {
                        Spacer(Modifier.width(6.dp))
                        Text("STAFF", color = ArenaAccent, fontSize = 8.sp, fontWeight = FontWeight.Black)
                    }
                }
                Text(spec.tagline, color = ArenaMuted, fontSize = 10.sp)
            }
            ArenaStatusPill(
                enabled = agent.enabled,
                clickable = !agent.staffOnly || staff,
                onClick = { onToggle(!agent.enabled) }
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ArenaChip(agent.quotaLabel)
            if (agent.scopeLabel.isNotBlank()) ArenaChip(agent.scopeLabel.take(30))
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (agent.enabled) "Siap dipakai" else "Aktifkan untuk membuka",
                color = if (agent.enabled) accent else ArenaMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            Text("BUKA  ›", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ArenaWorkspace(
    agent: ArenaAgent,
    staff: Boolean,
    padding: PaddingValues,
    onBack: () -> Unit,
    onAgentChanged: (ArenaAgent) -> Unit,
    onOpenTool: (String) -> Unit
) {
    val context = LocalContext.current
    val spec = remember(agent.code) { arenaSpec(agent.code) }
    val accent = Color(spec.accent)
    val scope = rememberCoroutineScope()
    val values = remember(agent.code) { mutableStateMapOf<String, String>() }
    val photos = remember(agent.code) { mutableStateListOf<PendingPhoto>() }
    var videoSheet by remember(agent.code) { mutableStateOf<ArenaVideoSheet?>(null) }
    var readingVideo by remember(agent.code) { mutableStateOf(false) }
    var showVideoLink by remember(agent.code) { mutableStateOf(false) }
    val messages = remember(agent.code) { mutableStateListOf<ArenaChatMessage>() }
    var attachedHistory by remember(agent.code) { mutableStateOf("") }
    var attaching by remember(agent.code) { mutableStateOf(false) }
    var running by remember(agent.code) { mutableStateOf(false) }
    var failure by remember(agent.code) { mutableStateOf<String?>(null) }
    var copied by remember(agent.code) { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    fun copy(text: String) {
        val manager = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("FLOWGEN Arena", text))
        copied = true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val room = (spec.maxImages - photos.size).coerceAtLeast(0)
            if (room == 0) {
                failure = "Maksimal ${spec.maxImages} foto referensi."
                return@launch
            }
            if (uris.size > room) failure = "Hanya ${spec.maxImages} foto pertama yang dipakai."
            uris.take(room).forEach { uri ->
                val image = withContext(Dispatchers.IO) { loadArenaImage(context, uri) }
                val thumb = withContext(Dispatchers.IO) { arenaThumbnail(context, uri) }
                if (image == null) {
                    failure = "Satu foto gagal dibaca (maks 1,5 MB per foto)."
                } else {
                    photos.add(PendingPhoto(uri, image, thumb?.asImageBitmap()))
                }
            }
        }
    }

    fun loadVideoSheet(uri: Uri) {
        scope.launch {
            readingVideo = true
            failure = null
            val sheet = withContext(Dispatchers.IO) { arenaVideoContactSheet(context, uri, spec.videoFrames) }
            readingVideo = false
            if (sheet == null) {
                failure = "Video tidak bisa dibaca. Pakai video minimal 1 detik (MP4/MOV/MKV)."
            } else {
                videoSheet = sheet
                showVideoLink = false
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        loadVideoSheet(uri)
    }

    fun run() {
        if (!agent.enabled) {
            failure = "Agent masih OFF. Nyalakan dulu di katalog Arena."
            return
        }
        if (running) return
        if (spec.videoFrames > 0 && videoSheet == null) {
            failure = "Pilih video yang mau dibedah dulu."
            return
        }
        if (!arenaFormReady(spec, values)) {
            failure = "Lengkapi kolom wajib dulu."
            return
        }
        val message = composeAgentMessage(spec, values)
        if (message.isBlank()) {
            failure = "Isi minimal satu kolom."
            return
        }
        val outgoing = (listOfNotNull(videoSheet?.image) + photos.map { it.image }).take(3)
        val history = messages.toList()
        failure = null
        copied = false
        running = true
        messages.add(ArenaChatMessage(fromUser = true, text = message))
        messages.add(ArenaChatMessage(fromUser = false, text = ""))
        scope.launch {
            runCatching {
                ArenaRepository.chat(
                    agent = agent,
                    message = message,
                    history = history,
                    context = attachedHistory.ifBlank { null },
                    images = outgoing
                ) { delta ->
                    val last = messages.lastOrNull()
                    if (last != null && !last.fromUser) {
                        messages[messages.lastIndex] = last.copy(text = last.text + delta)
                    }
                }
            }.onFailure {
                failure = it.message ?: "Arena gagal memproses permintaan."
                val last = messages.lastOrNull()
                if (last != null && !last.fromUser && last.text.isBlank()) {
                    messages.removeAt(messages.lastIndex)
                }
            }
            running = false
            photos.clear()
            videoSheet = null
        }
    }

    Column(Modifier.fillMaxSize().background(ArenaBg).padding(padding)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Kembali", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(agent.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(spec.tagline, color = ArenaMuted, fontSize = 10.sp)
            }
            ArenaStatusPill(
                enabled = agent.enabled,
                clickable = !agent.staffOnly || staff,
                onClick = {
                    val next = !agent.enabled
                    scope.launch {
                        runCatching { ArenaRepository.setEnabled(agent.code, next) }
                            .onSuccess { onAgentChanged(agent.copy(enabled = next)) }
                            .onFailure { failure = it.message ?: "Gagal menyimpan saklar agent." }
                    }
                }
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "hero") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.28f), ArenaPanel)))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(spec.tagline.uppercase(), color = accent, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                    Text(spec.intro, color = Color(0xFFDDDDE4), fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ArenaChip(agent.quotaLabel)
                        if (agent.scopeLabel.isNotBlank()) ArenaChip(agent.scopeLabel)
                    }
                }
            }

            item(key = "form") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(ArenaPanel)
                        .border(1.dp, ArenaBorder, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("FORMULIR", color = ArenaMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)

                    spec.fields.forEach { field ->
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(field.label.uppercase(), color = Color(0xFFBFBFC9), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                if (!field.required) Text(" · opsional", color = ArenaMuted, fontSize = 8.sp)
                            }
                            OutlinedTextField(
                                value = values[field.key].orEmpty(),
                                onValueChange = { values[field.key] = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text(field.hint, color = ArenaMuted, fontSize = 11.sp) },
                                textStyle = TextStyle(fontSize = 12.sp, color = Color.White),
                                maxLines = if (field.multiline) 5 else 1,
                                singleLine = !field.multiline,
                                colors = OutlinedTextFieldDefaults.colors(
                                    unfocusedBorderColor = ArenaBorder,
                                    focusedBorderColor = accent,
                                    unfocusedContainerColor = ArenaPanelAlt,
                                    focusedContainerColor = ArenaPanelAlt
                                ),
                                enabled = !running
                            )
                            if (field.presets.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    field.presets.forEach { preset ->
                                        ArenaActionChip(preset, accent) {
                                            values[field.key] = preset
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (spec.historyContext) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (attachedHistory.isBlank()) "Belum ada History terlampir" else "History terlampir (${attachedHistory.lines().size} baris)",
                                color = if (attachedHistory.isBlank()) ArenaMuted else ArenaGreen,
                                fontSize = 9.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    if (!attaching) {
                                        attaching = true
                                        failure = null
                                        scope.launch {
                                            runCatching { ArenaRepository.recentHistoryContext() }
                                                .onSuccess {
                                                    if (it.isBlank()) failure = "Belum ada riwayat yang bisa dilampirkan."
                                                    else attachedHistory = it
                                                }
                                                .onFailure { failure = it.message ?: "Gagal membaca riwayat." }
                                            attaching = false
                                        }
                                    }
                                },
                                enabled = !attaching && !running
                            ) {
                                Text(
                                    if (attaching) "MEMBACA…" else if (attachedHistory.isBlank()) "LAMPIRKAN HISTORY" else "PERBARUI",
                                    color = accent,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (spec.videoFrames > 0) {
                        Text(
                            (spec.videoLabel ?: "Video yang dibedah").uppercase(),
                            color = Color(0xFFBFBFC9),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val sheet = videoSheet
                        if (sheet == null) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ArenaPanelAlt)
                                    .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                    .clickable(enabled = !running && !readingVideo) { videoPicker.launch(arrayOf("video/*")) },
                                contentAlignment = Alignment.Center
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = "Pilih video",
                                        tint = accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (readingVideo) "MEMBACA FRAME…" else "PILIH VIDEO · ${spec.videoFrames} FRAME OTOMATIS",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 0.6.sp
                                    )
                                }
                            }
                            Text(
                                if (showVideoLink) "TUTUP IMPORT LINK" else "…ATAU TEMPEL LINK TIKTOK / FB / YOUTUBE",
                                color = accent,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !running && !readingVideo) {
                                        showVideoLink = !showVideoLink
                                    }
                                    .padding(vertical = 6.dp)
                            )
                            if (showVideoLink) {
                                VideoUrlImportRow(
                                    enabled = !running && !readingVideo,
                                    accent = accent,
                                    muted = ArenaMuted,
                                    onDownloaded = { uri, _ -> loadVideoSheet(uri) }
                                )
                            }
                        } else {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ArenaPanelAlt)
                                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.Black)
                                ) {
                                    Image(
                                        bitmap = sheet.thumb.asImageBitmap(),
                                        contentDescription = "Contact sheet video",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${sheet.frameCount} frame · ${sheet.durationLabel}",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "dikirim sebagai satu contact sheet",
                                        color = ArenaMuted,
                                        fontSize = 8.sp
                                    )
                                }
                                TextButton(onClick = { videoSheet = null }, enabled = !running) {
                                    Text("GANTI", color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    val imageLabel = spec.imageLabel
                    if (imageLabel != null) {
                        Text(imageLabel.uppercase(), color = Color(0xFFBFBFC9), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            photos.forEachIndexed { index, photo ->
                                Box(Modifier.size(66.dp)) {
                                    Box(
                                        Modifier
                                            .size(66.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(ArenaPanelAlt)
                                            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                    ) {
                                        photo.thumb?.let {
                                            Image(
                                                bitmap = it,
                                                contentDescription = "Foto referensi ${index + 1}",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF2B0A0D))
                                            .clickable { photos.removeAt(index) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Hapus foto", tint = Color.White, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                            if (photos.size < spec.maxImages) {
                                Box(
                                    Modifier
                                        .size(66.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(ArenaPanelAlt)
                                        .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                        .clickable(enabled = !running) { picker.launch(arrayOf("image/*")) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Tambah foto", tint = accent, modifier = Modifier.size(20.dp))
                                }
                            }
                            if (photos.isNotEmpty()) {
                                Text("dikirim sekali pakai", color = ArenaMuted, fontSize = 8.sp, modifier = Modifier.padding(start = 2.dp))
                            }
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.horizontalGradient(
                                    if (agent.enabled && !running) listOf(accent, accent.copy(alpha = 0.75f))
                                    else listOf(ArenaPanelAlt, ArenaPanelAlt)
                                )
                            )
                            .clickable(enabled = agent.enabled && !running) { run() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (running) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("MEMPROSES…", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                            }
                        } else {
                            Text(
                                if (agent.enabled) spec.primaryAction else "AGENT OFF",
                                color = if (agent.enabled) Color.White else ArenaMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.sp
                            )
                        }
                    }
                }
            }

            failure?.let { message ->
                item(key = "error") {
                    Text(message, color = ArenaAccent, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }

            if (messages.isNotEmpty()) {
                item(key = "hasil-header") {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("HASIL", color = ArenaMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${messages.count { !it.fromUser }} jawaban", color = ArenaMuted, fontSize = 9.sp)
                    }
                }
                items(messages.size) { index ->
                    ArenaMessageCard(
                        message = messages[index],
                        accent = accent,
                        spec = spec,
                        copied = copied,
                        onCopy = { text -> copy(text) },
                        onOpenTool = onOpenTool
                    )
                }
            }

            item(key = "footer") {
                Text(
                    "Agent hanya menulis draf. Periksa hasilnya sebelum dipakai — konsen Google Flow tetap di layar Generate.",
                    color = ArenaMuted,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun ArenaMessageCard(
    message: ArenaChatMessage,
    accent: Color,
    spec: ArenaSpec,
    copied: Boolean,
    onCopy: (String) -> Unit,
    onOpenTool: (String) -> Unit
) {
    if (message.fromUser) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ArenaPanelAlt)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text("›", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.width(6.dp))
            Text(message.text, color = Color(0xFFB9B9C4), fontSize = 10.sp, maxLines = 5)
        }
        return
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(ArenaPanel)
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            message.text.ifBlank { "…" },
            color = Color.White,
            fontSize = 12.sp
        )
        if (message.text.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onCopy(message.text) }) {
                    Text(
                        if (copied) "TERSALIN" else "SALIN HASIL",
                        color = accent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                val toolId = spec.toolId
                if (toolId != null) {
                    TextButton(onClick = { onOpenTool(toolId) }) {
                        Text(spec.toolLabel ?: "BUKA ALAT", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArenaStatusPill(enabled: Boolean, clickable: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) ArenaGreen.copy(alpha = 0.16f) else Color(0xFF2A2A33))
            .then(if (clickable) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            if (enabled) "ON" else "OFF",
            color = if (enabled) ArenaGreen else ArenaMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.8.sp
        )
    }
}

@Composable
private fun ArenaChip(label: String) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF23232B))
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(label, color = Color(0xFFB9B9C4), fontSize = 9.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ArenaActionChip(label: String, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(label, color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

private fun arenaIcon(icon: String): ImageVector = when (icon) {
    "movie" -> Icons.Default.Movie
    "play" -> Icons.Default.PlayArrow
    "lightbulb" -> Icons.Default.Lightbulb
    "help" -> Icons.Default.HelpOutline
    "content_cut" -> Icons.Default.ContentCut
    "auto_stories" -> Icons.Default.AutoStories
    "folder" -> Icons.Default.Folder
    "insights" -> Icons.Default.Insights
    else -> Icons.Default.AutoAwesome
}
