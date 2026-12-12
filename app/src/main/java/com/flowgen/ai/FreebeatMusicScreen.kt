package com.flowgen.ai

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.FreebeatConfig
import com.flowgen.ai.account.FreebeatModel
import com.flowgen.ai.account.FreebeatMusic
import com.flowgen.ai.account.FreebeatRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FmBg = Color(0xFF08080B)
private val FmPanel = Color(0xFF14131A)
private val FmField = Color(0xFF1B1A22)

/** Buka History langsung di kategori MUSIK (dipakai tombol "Lihat di History"). */
object MusicHistoryNav {
    @Volatile private var pending = false
    fun request() { pending = true }
    fun consume(): Boolean = pending.also { pending = false }
}

/** Halaman Freebeat Music tetap terbuka saat berpindah tab lalu kembali ke Generate. */
internal object FreebeatUiState {
    var open = false
}

private data class MusicPreset(val label: String, val prompt: String)

private val MUSIC_PRESETS = listOf(
    MusicPreset("Lo-fi chill", "Lo-fi hip hop santai, beat lembut, piano jazzy, suasana hujan sore, cocok untuk belajar"),
    MusicPreset("Pop Indonesia", "Lagu pop Indonesia modern yang catchy, vokal hangat, gitar akustik dan synth, tempo sedang"),
    MusicPreset("EDM festival", "EDM festival energik, build-up dramatis, drop besar, synth lead terang, 128 BPM"),
    MusicPreset("Cinematic", "Musik orkestra sinematik epik, string megah, perkusi taiko, nuansa trailer film"),
    MusicPreset("Dangdut koplo", "Dangdut koplo ceria, kendang koplo, suling, bass groovy, cocok untuk joget"),
    MusicPreset("Akustik", "Lagu akustik santai, gitar fingerstyle, vokal lembut, suasana pagi yang tenang"),
    MusicPreset("Rock", "Rock alternatif bertenaga, gitar distorsi, drum keras, vokal penuh emosi"),
    MusicPreset("Jingle iklan", "Jingle iklan 30 detik yang ceria dan mudah diingat, ukulele, tepuk tangan, vokal riang")
)

private const val PREFS = "flowgen_freebeat"
private const val KEY_ACTIVE = "active_music_id"

/**
 * Generate → Freebeat Music. Halaman premium untuk membuat musik memakai sistem
 * Freebeat MCP (porting BLEA-AI): pilih model, tulis gaya/prompt, lirik atau
 * instrumental, lalu generate. Hasil disimpan ke History → MUSIK.
 */
@Composable
fun FreebeatMusicScreen(
    padding: PaddingValues,
    onBack: () -> Unit,
    hasActiveSubscription: Boolean,
    onRequireSubscription: () -> Unit,
    onOpenHistory: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    var config by remember { mutableStateOf<FreebeatConfig?>(null) }
    var configError by remember { mutableStateOf("") }
    var configLoading by remember { mutableStateOf(true) }
    var modelId by remember { mutableStateOf(129) }
    var prompt by remember { mutableStateOf("") }
    var instrumental by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf("") }
    var useDuration by remember { mutableStateOf(false) }
    var duration by remember { mutableFloatStateOf(60f) }
    var submitting by remember { mutableStateOf(false) }
    var activeId by remember { mutableStateOf(prefs.getString(KEY_ACTIVE, null)) }
    var music by remember { mutableStateOf<FreebeatMusic?>(null) }
    var startedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    /** Jumlah karakter lirik yang diterima Freebeat (task dibuat) — tampil di bawah tombol. */
    var sentLyricsLen by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf("") }
    // Kartu premium (bukan dialog generik) saat akun belum berpaket.
    var showPremiumGate by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { FreebeatPlayer.stop() } }
    BackHandler { onBack() }
    if (showPremiumGate) {
        PremiumGateDialog(
            featureName = "Freebeat Music",
            description = "Generate lagu AI dengan vokal, lirik, atau instrumental dari provider Freebeat.",
            onDismiss = { showPremiumGate = false },
            onOpenSubscription = { showPremiumGate = false; onRequireSubscription() }
        )
    }

    fun loadConfig() {
        scope.launch {
            configLoading = true; configError = ""
            runCatching { FreebeatRepository.config() }
                .onSuccess { c ->
                    config = c
                    if (c.models.none { it.id == modelId }) modelId = c.models.firstOrNull { it.id == c.defaultModelId }?.id ?: c.models.firstOrNull()?.id ?: 129
                }
                .onFailure { configError = it.message ?: "Gagal memuat Freebeat." }
            configLoading = false
        }
    }
    LaunchedEffect(Unit) { loadConfig() }

    // Poll status musik yang sedang dibuat (dilanjutkan saat halaman dibuka lagi).
    LaunchedEffect(activeId) {
        val id = activeId ?: return@LaunchedEffect
        var failures = 0
        while (true) {
            val r = runCatching { FreebeatRepository.status(id) }
            r.onSuccess { m ->
                failures = 0
                if (music?.id != m.id) startedAt = runCatching { java.time.OffsetDateTime.parse(m.createdAt).toInstant().toEpochMilli() }.getOrDefault(System.currentTimeMillis())
                music = m
            }.onFailure { failures++ }
            val m = music
            if (m != null && m.id == id && m.done) {
                prefs.edit().remove(KEY_ACTIVE).apply()
                if (m.status == "success") Toast.makeText(context, "Musik selesai dibuat 🎵", Toast.LENGTH_SHORT).show()
                break
            }
            if (failures >= 6) { error = r.exceptionOrNull()?.message ?: "Status musik tidak dapat diperiksa."; break }
            delay(5_000)
        }
    }

    val models = config?.models.orEmpty()
    val selected: FreebeatModel? = models.firstOrNull { it.id == modelId }
    val lyricsAllowed = selected?.supportsLyrics != false
    val instrumentalAllowed = selected?.supportsInstrumental != false
    LaunchedEffect(selected?.id) {
        if (selected != null) {
            if (!instrumentalAllowed) instrumental = false
            if (!lyricsAllowed && !selected.requiresLyrics) {
                instrumental = instrumentalAllowed
                // Model tanpa lirik → kolom lirik disembunyikan; buang teks lirik yang
                // tersisa agar tidak diam-diam terkirim / terlupakan (paritas BLEA).
                if (instrumental) lyrics = ""
            }
            if (selected.requiresLyrics) instrumental = false
        }
    }
    val generating = music?.let { !it.done } ?: (activeId != null)

    fun generate() {
        if (!hasActiveSubscription) { showPremiumGate = true; return }
        val p = prompt.trim()
        when {
            // Mode Instrumental menyembunyikan kolom lirik — jangan kirim lirik tersembunyi diam-diam.
            instrumental && lyrics.isNotBlank() -> {
                error = "Mode Instrumental aktif — lirik (${lyrics.trim().length} karakter) tidak dikirim. Pilih \"Dengan lirik\" untuk memakai lirik."
                return
            }
            p.isEmpty() -> { error = "Tulis gaya / deskripsi musik dulu."; return }
            p.length > 2000 -> { error = "Prompt maksimal 2000 karakter."; return }
            !instrumental && lyrics.length > 12000 -> { error = "Lirik maksimal 12000 karakter."; return }
            selected?.requiresLyrics == true && lyrics.isBlank() -> { error = "Model ${selected?.name.orEmpty()} wajib memakai lirik."; return }
            generating -> { error = "Tunggu musik yang sedang dibuat selesai."; return }
        }
        // Sekali tangkap: lirik hanya dikirim pada mode vokal; jumlahnya dikonfirmasi ke
        // pengguna setelah task diterima Freebeat (bukti lirik benar-benar diteruskan).
        val lyricsToSend = if (instrumental) null else lyrics.trim().ifBlank { null }
        scope.launch {
            submitting = true; error = ""; sentLyricsLen = 0
            FreebeatPlayer.stop()
            runCatching {
                FreebeatRepository.generate(
                    modelId = modelId,
                    prompt = p,
                    lyrics = lyricsToSend,
                    instrumental = instrumental,
                    durationSeconds = if (useDuration && selected?.supportsDuration == true) duration.toInt() else null
                )
            }.onSuccess { id ->
                prefs.edit().putString(KEY_ACTIVE, id).apply()
                startedAt = System.currentTimeMillis()
                sentLyricsLen = lyricsToSend?.length ?: 0
                music = null
                activeId = id
            }.onFailure { error = it.message ?: "Generate musik gagal." }
            submitting = false
        }
    }

    Box(Modifier.fillMaxSize().background(FmBg)) {
        AuroraBackground(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable { onBack() }.padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.ArrowBack, null, tint = FreebeatPink, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("KEMBALI", color = FreebeatPink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "FREEBEAT MUSIC", fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.4.sp,
                    style = TextStyle(brush = Brush.horizontalGradient(listOf(FreebeatPurple, FreebeatPink, FreebeatCyan)))
                )
            }

            HeroCard(config = config, loading = configLoading, generating = generating)

            if (configError.isNotBlank()) {
                InfoStrip(configError, FreebeatPink) { loadConfig() }
            } else if (config != null && config?.providerReady == false) {
                InfoStrip("Provider Freebeat belum siap. Admin perlu login akun Freebeat di Admin Center → Provider → Freebeat.", Color(0xFFFFB454)) { loadConfig() }
            }

            // ---- Model -------------------------------------------------------
            SectionCard(icon = Icons.Default.AutoAwesome, title = "MODEL MUSIK") {
                if (configLoading && models.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = FreebeatPink, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Memuat model Freebeat…", color = FreebeatMuted, fontSize = 10.sp)
                    }
                }
                // Grid 2 kolom: semua model terlihat tanpa geser (v0.5.23: Suno v6 Wild/Mini, Lyria 3.5).
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    models.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            pair.forEach { m -> ModelChip(m, m.id == modelId, Modifier.weight(1f)) { modelId = m.id } }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                selected?.let { m ->
                    val caps = buildList {
                        if (m.supportsLyrics != false) add("Lirik")
                        if (m.supportsInstrumental != false) add("Instrumental")
                        if (m.supportsDuration) add("Atur durasi")
                        if (m.requiresLyrics) add("Wajib lirik")
                    }.joinToString(" · ")
                    Text(caps, color = FreebeatMuted, fontSize = 9.sp)
                }
            }

            // ---- Prompt ------------------------------------------------------
            SectionCard(icon = Icons.Default.GraphicEq, title = "GAYA & DESKRIPSI") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MUSIC_PRESETS.forEach { preset ->
                        Text(
                            preset.label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, FreebeatPurple.copy(alpha = 0.35f), RoundedCornerShape(50))
                                .clickable { prompt = preset.prompt }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                PremiumField(
                    value = prompt, onValueChange = { if (it.length <= 2000) prompt = it },
                    placeholder = "Contoh: lagu pop ceria tentang liburan ke pantai, vokal wanita, gitar akustik, 110 BPM",
                    minLines = 3, maxLines = 6
                )
                Text("${prompt.length}/2000", color = FreebeatMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.End))
            }

            // ---- Lirik / instrumental ----------------------------------------
            SectionCard(icon = Icons.Default.Mic, title = "VOKAL") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    ModeButton("Dengan lirik", Icons.Default.Mic, !instrumental, enabled = lyricsAllowed || selected?.requiresLyrics == true, modifier = Modifier.weight(1f)) { instrumental = false }
                    ModeButton("Instrumental", Icons.Default.Audiotrack, instrumental, enabled = instrumentalAllowed && selected?.requiresLyrics != true, modifier = Modifier.weight(1f)) {
                        // Pilih instrumental → kolom lirik disembunyikan; buang lirik agar
                        // tidak diam-diam terkirim pada mode instrumental (paritas BLEA).
                        instrumental = true
                        lyrics = ""
                    }
                }
                AnimatedVisibility(!instrumental) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PremiumField(
                            value = lyrics, onValueChange = { if (it.length <= 12000) lyrics = it },
                            placeholder = if (selected?.requiresLyrics == true) "Tulis lirik lagu (wajib untuk model ini)…"
                            else "Lirik (opsional). Kosongkan agar AI menulis liriknya sendiri.\n[Verse]\n…\n[Chorus]\n…",
                            minLines = 4, maxLines = 10
                        )
                        Text("${lyrics.length}/12000", color = FreebeatMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.End))
                    }
                }
            }

            // ---- Durasi (hanya model yang mendukung) ---------------------------
            if (selected?.supportsDuration == true) {
                SectionCard(icon = Icons.Default.Timer, title = "DURASI") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (useDuration) "${duration.toInt()} detik" else "Otomatis", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Switch(checked = useDuration, onCheckedChange = { useDuration = it }, colors = SwitchDefaults.colors(checkedTrackColor = FreebeatPink))
                    }
                    if (useDuration) {
                        Slider(
                            value = duration, onValueChange = { duration = it }, valueRange = 10f..300f, steps = 28,
                            colors = SliderDefaults.colors(thumbColor = FreebeatPink, activeTrackColor = FreebeatPink, inactiveTrackColor = Color.White.copy(alpha = 0.1f))
                        )
                    }
                }
            }

            if (error.isNotBlank()) {
                Text(error, color = FreebeatPink, fontSize = 10.sp, lineHeight = 13.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FreebeatPink.copy(alpha = 0.1f)).padding(10.dp))
            }

            GenerateMusicButton(
                busy = submitting,
                enabled = !submitting && !generating && config?.providerReady != false,
                label = when {
                    submitting -> "Mengirim ke Freebeat…"
                    generating -> "Musik sedang dibuat…"
                    else -> "GENERATE MUSIK"
                },
                sub = selected?.let { m -> m.name + (m.credits?.let { " · ${formatCredits(it)} kredit Freebeat" } ?: "") } ?: "",
                onClick = { generate() }
            )
            if (sentLyricsLen > 0) {
                Text(
                    "✓ $sentLyricsLen karakter lirik diteruskan ke Freebeat",
                    color = FreebeatCyan, fontSize = 9.sp, modifier = Modifier.padding(top = 2.dp)
                )
            }

            // ---- Hasil / proses ----------------------------------------------
            val current = music
            if (generating && (current == null || !current.done)) {
                MusicGeneratingCard(startedAt = startedAt, modelName = current?.modelName?.ifBlank { null } ?: selected?.name.orEmpty())
            } else if (current != null && current.status == "success") {
                Text("HASIL", color = FreebeatMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                current.audioUrls.forEachIndexed { i, url ->
                    MusicPlayerCard(
                        key = current.id + "#" + i,
                        url = url,
                        title = current.title.ifBlank { "Freebeat Music" } + if (current.audioUrls.size > 1) " (${i + 1})" else "",
                        subtitle = current.modelName.ifBlank { "Freebeat" } + " · " + current.prompt,
                        coverUrl = current.coverUrl,
                        durationHintMs = current.durationMs,
                        onRefreshUrl = {
                            val fresh = FreebeatRepository.refresh(current.id)
                            music = fresh
                            fresh.audioUrls.getOrNull(i)
                        }
                    )
                }
            } else if (current != null && current.done) {
                Text(
                    current.error.ifBlank { "Generate musik gagal." },
                    color = FreebeatPink, fontSize = 10.sp, lineHeight = 13.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FreebeatPink.copy(alpha = 0.1f)).padding(10.dp)
                )
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FmPanel)
                    .clickable { MusicHistoryNav.request(); onOpenHistory() }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Collections, null, tint = FreebeatCyan, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Semua musik tersimpan di History → MUSIK", color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Text("BUKA  ›", color = FreebeatCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

/** Latar "aurora" lembut bergerak di belakang halaman. */
@Composable
private fun AuroraBackground(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "aurora")
    val shift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "shift")
    Canvas(modifier) {
        drawCircle(
            brush = Brush.radialGradient(listOf(FreebeatPurple.copy(alpha = 0.28f), Color.Transparent), center = Offset(size.width * (0.15f + 0.3f * shift), size.height * 0.08f), radius = size.width * 0.75f),
            radius = size.width * 0.75f, center = Offset(size.width * (0.15f + 0.3f * shift), size.height * 0.08f)
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(FreebeatPink.copy(alpha = 0.18f), Color.Transparent), center = Offset(size.width * (0.95f - 0.3f * shift), size.height * 0.3f), radius = size.width * 0.7f),
            radius = size.width * 0.7f, center = Offset(size.width * (0.95f - 0.3f * shift), size.height * 0.3f)
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(FreebeatCyan.copy(alpha = 0.10f), Color.Transparent), center = Offset(size.width * 0.5f, size.height * (0.75f + 0.1f * shift)), radius = size.width * 0.8f),
            radius = size.width * 0.8f, center = Offset(size.width * 0.5f, size.height * (0.75f + 0.1f * shift))
        )
    }
}

@Composable
private fun HeroCard(config: FreebeatConfig?, loading: Boolean, generating: Boolean) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2B1650), Color(0xFF3A0F2E), Color(0xFF0E2A35))))
            .border(1.dp, Brush.linearGradient(listOf(FreebeatPurple, FreebeatPink, FreebeatCyan)), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(FreebeatPink, FreebeatPurple))),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Freebeat Music", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text("Ubah ide jadi lagu utuh — vokal, lirik & aransemen oleh AI.", color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp)
            }
        }
        MusicEqualizer(active = true, modifier = Modifier.fillMaxWidth().height(26.dp), bars = 34, color = if (generating) FreebeatCyan else FreebeatPink)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            val ready = config?.providerReady == true
            val (dot, label) = when {
                loading && config == null -> FreebeatMuted to "Menghubungkan…"
                ready -> Color(0xFF39FF88) to "Provider siap"
                else -> Color(0xFFFFB454) to "Provider belum siap"
            }
            Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
            Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            config?.let {
                Text("·  ${it.models.size} model", color = Color.White.copy(alpha = 0.7f), fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun InfoStrip(text: String, color: Color, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.1f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(10.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text("ULANGI", color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onRetry() })
    }
}

@Composable
private fun SectionCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(FmPanel.copy(alpha = 0.92f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp)).padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = FreebeatPink, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        content()
    }
}

/** Model Freebeat yang baru muncul di katalog MCP (ditandai "BARU"). */
private val FREEBEAT_NEW_MODELS = setOf(193, 195, 196)

@Composable
private fun ModelChip(model: FreebeatModel, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) Brush.linearGradient(listOf(FreebeatPurple.copy(alpha = 0.55f), FreebeatPink.copy(alpha = 0.45f))) else Brush.linearGradient(listOf(FmField, FmField)))
            .border(1.dp, if (selected) FreebeatPink else Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(model.name, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (model.id in FREEBEAT_NEW_MODELS) {
                Spacer(Modifier.width(5.dp))
                Text(
                    "BARU", color = Color.Black, fontSize = 7.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFF39FF88)).padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Text(
            model.credits?.let { "${formatCredits(it)} kredit" } ?: "Model #${model.id}",
            color = if (selected) Color.White.copy(alpha = 0.85f) else FreebeatMuted, fontSize = 8.sp
        )
    }
}

@Composable
private fun ModeButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier.height(38.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) Brush.horizontalGradient(listOf(FreebeatPurple, FreebeatPink)) else Brush.horizontalGradient(listOf(FmField, FmField)))
            .border(1.dp, if (selected) Color.Transparent else Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val tint = if (!enabled) Color.White.copy(alpha = 0.25f) else Color.White
        Icon(icon, null, tint = tint, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PremiumField(value: String, onValueChange: (String) -> Unit, placeholder: String, minLines: Int, maxLines: Int) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, fontSize = 10.sp, color = FreebeatMuted, lineHeight = 13.sp) },
        textStyle = TextStyle(fontSize = 12.sp, color = Color.White, lineHeight = 16.sp),
        minLines = minLines,
        maxLines = maxLines,
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = FreebeatPink,
            unfocusedBorderColor = Color.White.copy(alpha = 0.1f),
            focusedContainerColor = FmField,
            unfocusedContainerColor = FmField,
            cursorColor = FreebeatPink
        )
    )
}

@Composable
private fun GenerateMusicButton(busy: Boolean, enabled: Boolean, label: String, sub: String, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "btn")
    val shine by t.animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing)), label = "shine")
    Box(
        Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(14.dp))
            .background(
                if (enabled) Brush.horizontalGradient(listOf(FreebeatPurple, FreebeatPink, Color(0xFFFF7A59)))
                else Brush.horizontalGradient(listOf(Color(0xFF2A2833), Color(0xFF2A2833)))
            )
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (enabled) {
            Canvas(Modifier.fillMaxSize()) {
                val x = size.width * shine
                drawRect(
                    brush = Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
                        start = Offset(x - size.width * 0.2f, 0f), end = Offset(x + size.width * 0.2f, size.height)
                    )
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                else Icon(Icons.Default.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
            }
            if (sub.isNotBlank()) Text(sub, color = Color.White.copy(alpha = 0.78f), fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Animasi premium saat musik dibuat: piringan berputar + cincin progres + fase. */
@Composable
private fun MusicGeneratingCard(startedAt: Long, modelName: String) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    val elapsed = ((now - startedAt).coerceAtLeast(0L)) / 1000f
    // Estimasi: mendekati 95% sekitar 3 menit (lagu Freebeat umumnya 1–3 menit).
    val progress = (0.95f * (1f - kotlin.math.exp(-elapsed / 70f))).coerceIn(0.02f, 0.95f)
    val phases = listOf("Menyusun melodi…", "Mengaransemen instrumen…", "Merekam vokal…", "Mixing & mastering…", "Finalisasi lagu…")
    val phase = phases[(progress / 0.95f * phases.size).toInt().coerceIn(0, phases.size - 1)]
    val t = rememberInfiniteTransition(label = "gen")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "angle")
    val pulse by t.animateFloat(0.6f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF1A1426), Color(0xFF0F0F15))))
            .border(1.dp, Brush.linearGradient(listOf(FreebeatPurple, FreebeatPink, FreebeatCyan)), RoundedCornerShape(18.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 8.dp.toPx()
                drawArc(
                    color = Color.White.copy(alpha = 0.07f), startAngle = 0f, sweepAngle = 360f, useCenter = false,
                    topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke)
                )
                drawArc(
                    brush = Brush.sweepGradient(listOf(FreebeatPurple, FreebeatPink, FreebeatCyan, FreebeatPurple)),
                    startAngle = -90f, sweepAngle = 360f * progress, useCenter = false,
                    topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
            }
            // Piringan hitam berputar.
            Box(
                Modifier.size(112.dp).rotate(angle).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Color(0xFF2C2C36), Color(0xFF0A0A0E), Color(0xFF1E1E26), Color(0xFF0A0A0E)))),
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    for (r in 1..5) drawCircle(Color.White.copy(alpha = 0.05f), radius = size.minDimension / 2f * (0.45f + r * 0.1f), style = Stroke(1f))
                    drawArc(
                        color = Color.White.copy(alpha = 0.12f), startAngle = 20f, sweepAngle = 40f, useCenter = false,
                        topLeft = Offset(size.width * 0.12f, size.height * 0.12f), size = Size(size.width * 0.76f, size.height * 0.76f), style = Stroke(3f)
                    )
                }
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(Brush.linearGradient(listOf(FreebeatPink, FreebeatPurple))),
                    contentAlignment = Alignment.Center
                ) { Box(Modifier.size(6.dp).clip(CircleShape).background(FmBg)) }
            }
        }
        Text("${(progress * 100).toInt()}%", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        Text(phase, color = Color.White.copy(alpha = pulse), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        MusicEqualizer(active = true, modifier = Modifier.fillMaxWidth().height(22.dp), bars = 30, color = FreebeatCyan)
        Text(
            (if (modelName.isNotBlank()) "$modelName · " else "") + "berjalan ${formatTime((elapsed * 1000).toLong())}",
            color = FreebeatMuted, fontSize = 9.sp, textAlign = TextAlign.Center
        )
        Text("Boleh tinggalkan halaman ini — hasil otomatis masuk History → MUSIK.", color = FreebeatMuted, fontSize = 8.sp, textAlign = TextAlign.Center)
    }
}

/** Kartu "FREEBEAT MUSIC" di halaman Generate (di bawah GOOGLE FLOW). */
@Composable
fun FreebeatEntryCard(
    onClick: () -> Unit,
    locked: Boolean = false,
    active: Boolean = true,
    maintenance: Boolean = false,
    maintenanceMessage: String = "",
    info: String = ""
) {
    val accent = when {
        !active -> Color(0xFF6B6B75)
        maintenance -> Color(0xFFFFC46B)
        locked -> Color(0xFFFF3038)
        else -> FreebeatPink
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF241536), Color(0xFF2A1022), Color(0xFF0F2229))))
            .border(1.dp, Brush.linearGradient(listOf(accent, FreebeatPurple, FreebeatCyan)), RoundedCornerShape(10.dp))
            .clickable(enabled = active) { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(Brush.linearGradient(listOf(accent, FreebeatPurple))),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(14.dp)) }
        Spacer(Modifier.size(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FREEBEAT MUSIC", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                val badge = when {
                    !active -> "NONAKTIF"
                    maintenance -> "PERAWATAN"
                    locked -> "PREMIUM"
                    else -> "NEW"
                }
                Text(
                    badge,
                    color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(accent)
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Text(
                when {
                    !active -> "Freebeat Music sedang dinonaktifkan"
                    maintenance -> maintenanceMessage.trim().ifBlank { "Sedang dalam perawatan — kembali sebentar lagi" }
                    locked -> "Khusus pelanggan paket — lihat paket langganan"
                    info.isNotBlank() -> info.trim()
                    else -> "Generate lagu AI — vokal, lirik & instrumental"
                },
                color = if (maintenance && active) Color(0xFFFFC46B) else Color.White.copy(alpha = 0.65f),
                fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            when {
                !active -> "NONAKTIF  ›"
                maintenance -> "PERAWATAN  ›"
                locked -> "PAKET  ›"
                else -> "BUKA  ›"
            },
            color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold
        )
    }
}
