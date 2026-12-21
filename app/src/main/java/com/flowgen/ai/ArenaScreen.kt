package com.flowgen.ai

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Send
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.arena.ArenaAgent
import com.flowgen.ai.arena.ArenaChatMessage
import com.flowgen.ai.arena.ArenaRepository
import kotlinx.coroutines.launch

private val ArenaBg = Color(0xFF09090B)
private val ArenaPanel = Color(0xFF17171C)
private val ArenaBorder = Color(0xFF26262E)
private val ArenaAccent = Color(0xFFFF3038)
private val ArenaMuted = Color(0xFF96969F)

/**
 * Arena Workspace — katalog agent AI yang bisa dinyalakan/dimatikan pengguna.
 *
 * Semua fitur FLOWGEN gratis (tanpa langganan), jadi tidak ada kunci plan di
 * layar ini. Yang membatasi hanya kuota harian (pengaman biaya token) dan
 * agent khusus staff. Hasil agent selalu draf: tidak ada tombol yang langsung
 * menjalankan generate Flow.
 */
@Composable
fun ArenaScreen(
    padding: PaddingValues,
    staff: Boolean = false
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

    val active = opened
    if (active != null) {
        ArenaChat(agent = active, padding = padding, onBack = { opened = null })
        return
    }

    Column(Modifier.fillMaxSize().background(ArenaBg).padding(padding)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(
                "ARENA WORKSPACE",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.2.sp
            )
            Spacer(Modifier.size(4.dp))
            Text(
                "Pilih agent yang kamu butuhkan. Semua gratis — agent hanya membuat draf, kamu tetap yang menekan Generate.",
                color = ArenaMuted,
                fontSize = 11.sp
            )
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ArenaAccent)
            }

            failure != null -> Column(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(failure.orEmpty(), color = ArenaAccent, fontSize = 12.sp)
                TextButton(onClick = { reloadKey += 1 }) { Text("COBA LAGI", color = Color.White, fontSize = 11.sp) }
            }

            agents.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Belum ada agent yang aktif.", color = ArenaMuted, fontSize = 12.sp)
            }

            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(agents) { agent ->
                    ArenaAgentCard(
                        agent = agent,
                        staff = staff,
                        onToggle = { next ->
                            scope.launch {
                                runCatching { ArenaRepository.setEnabled(agent.code, next) }
                                    .onSuccess {
                                        agents = agents.map { item ->
                                            if (item.code == agent.code) item.copy(enabled = next) else item
                                        }
                                        if (active?.code == agent.code) opened = opened?.copy(enabled = next)
                                    }
                                    .onFailure { failure = it.message ?: "Gagal menyimpan saklar agent." }
                            }
                        },
                        onOpen = { opened = agent }
                    )
                }
                item {
                    Text(
                        "Hasil agent berupa draf teks. Tidak ada agent yang bisa menekan Generate, " +
                            "mengubah akun, atau mengirim media keluar dari FLOWGEN.",
                        color = ArenaMuted,
                        fontSize = 9.sp,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                }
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
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .background(ArenaPanel, RoundedCornerShape(16.dp))
            .border(1.dp, ArenaBorder, RoundedCornerShape(16.dp))
            .clickable { onOpen() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(40.dp).background(ArenaAccent.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(arenaIcon(agent.icon), contentDescription = agent.name, tint = ArenaAccent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(agent.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (agent.staffOnly) {
                    Spacer(Modifier.size(6.dp))
                    Text("STAFF", color = ArenaAccent, fontSize = 8.sp, fontWeight = FontWeight.Black)
                }
            }
            if (agent.description.isNotBlank()) {
                Text(agent.description, color = ArenaMuted, fontSize = 10.sp, maxLines = 2)
            }
            Spacer(Modifier.size(2.dp))
            Text(
                listOf(agent.quotaLabel, agent.scopeLabel).filter { it.isNotBlank() }.joinToString(" · "),
                color = ArenaMuted,
                fontSize = 9.sp
            )
        }
        Switch(
            checked = agent.enabled,
            onCheckedChange = onToggle,
            enabled = !agent.staffOnly || staff
        )
    }
}

@Composable
private fun ArenaChat(
    agent: ArenaAgent,
    padding: PaddingValues,
    onBack: () -> Unit
) {
    val messages = remember(agent.code) { mutableStateListOf<ArenaChatMessage>() }
    var input by remember(agent.code) { mutableStateOf("") }
    var sending by remember(agent.code) { mutableStateOf(false) }
    var failure by remember(agent.code) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    BackHandler(onBack = onBack)
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending || !agent.enabled) return
        input = ""
        failure = null
        sending = true
        val history = messages.toList()
        messages.add(ArenaChatMessage(fromUser = true, text = text))
        messages.add(ArenaChatMessage(fromUser = false, text = ""))
        scope.launch {
            runCatching {
                ArenaRepository.chat(agent, text, history) { delta ->
                    val last = messages.lastOrNull()
                    if (last != null && !last.fromUser) {
                        messages[messages.lastIndex] = last.copy(text = last.text + delta)
                    }
                }
            }.onFailure {
                failure = it.message ?: "Arena gagal memproses pesan."
                val last = messages.lastOrNull()
                if (last != null && !last.fromUser && last.text.isBlank()) {
                    messages.removeAt(messages.lastIndex)
                }
            }
            sending = false
        }
    }

    Column(Modifier.fillMaxSize().background(ArenaBg).padding(padding)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Kembali", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(agent.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(agent.quotaLabel, color = ArenaMuted, fontSize = 10.sp)
            }
        }

        if (!agent.enabled) {
            Text(
                "Agent ini masih OFF. Nyalakan saklarnya di katalog Arena dulu.",
                color = ArenaAccent,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        agent.description.ifBlank { "Tulis pesan untuk memulai." },
                        color = ArenaMuted,
                        fontSize = 12.sp
                    )
                }
            }
            items(messages.size) { index -> ArenaBubble(messages[index]) }
        }

        failure?.let {
            Text(
                it,
                color = ArenaAccent,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Tulis pesan…", fontSize = 12.sp) },
                maxLines = 4,
                enabled = !sending && agent.enabled
            )
            Spacer(Modifier.size(8.dp))
            IconButton(
                onClick = { send() },
                enabled = !sending && agent.enabled && input.isNotBlank()
            ) {
                Icon(
                    Icons.Default.Send,
                    contentDescription = "Kirim",
                    tint = if (sending || input.isBlank()) ArenaMuted else ArenaAccent
                )
            }
        }
    }
}

@Composable
private fun ArenaBubble(message: ArenaChatMessage) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            Modifier
                .widthIn(max = 300.dp)
                .background(
                    if (message.fromUser) ArenaAccent.copy(alpha = 0.18f) else ArenaPanel,
                    RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Text(message.text.ifBlank { "…" }, color = Color.White, fontSize = 12.sp)
        }
    }
}

private fun arenaIcon(icon: String): ImageVector = when (icon) {
    "movie" -> Icons.Default.Movie
    "lightbulb" -> Icons.Default.Lightbulb
    "help" -> Icons.Default.HelpOutline
    "content_cut" -> Icons.Default.ContentCut
    "auto_stories" -> Icons.Default.AutoStories
    "folder" -> Icons.Default.Folder
    "insights" -> Icons.Default.Insights
    else -> Icons.Default.AutoAwesome
}
