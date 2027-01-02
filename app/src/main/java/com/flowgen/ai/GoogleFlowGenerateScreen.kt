package com.flowgen.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import org.json.JSONArray
import org.json.JSONObject

private val GenerateBg = Color(0xFF09090B)
private val GeneratePanel = Color(0xFF17171C)
private val GenerateAccent = Color(0xFFFF3038)
private val GenerateMuted = Color(0xFF96969F)
/** Hijau terang untuk proses yang sedang berjalan. */
private val GenerateProcessGreen = Color(0xFF39FF88)

private enum class FlowGenerateType { IMAGE, VIDEO, MOTION }

@Composable
fun GoogleFlowGenerateScreen(
    padding: PaddingValues,
    onStartGoogleFlowGeneration: (String, String) -> Unit,
    enabled: Boolean,
    updateAvailable: Boolean = false,
    onUpdateClick: () -> Unit = {},
    hasActiveSubscription: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onOpenFreebeat: () -> Unit = {},
    onOpenMaxAdz: () -> Unit = {},
    premiumUnlocked: Boolean = true,
    googleFlowInfo: String = "",
    googleFlowMaintenance: Boolean = false,
    googleFlowMaintenanceMessage: String = "",
    freebeatInfo: String = "",
    freebeatActive: Boolean = true,
    freebeatMaintenance: Boolean = false,
    freebeatMaintenanceMessage: String = "",
    maxAdzInfo: String = "",
    maxAdzActive: Boolean = true,
    maxAdzMaintenance: Boolean = false,
    maxAdzMaintenanceMessage: String = ""
) {
    val context = LocalContext.current
    val generateStatus by produceState<FlowGenerateStatusStore.Status?>(null) {
        while (true) {
            value = FlowGenerateStatusStore.read(context)
            delay(1_000L)
        }
    }
    Box(Modifier.fillMaxSize()) {
        GoogleFlowGenerateContent(
            padding = padding,
            onStartGoogleFlowGeneration = { ref, json ->
                val active = generateStatus?.takeIf { it.isActive() }
                val slot = runCatching { JSONObject(json).optInt("accountSlot", -1) }.getOrDefault(-1)
                if (active != null && active.slot == slot) {
                    android.widget.Toast.makeText(
                        context,
                        "Generate di akun ini masih berjalan. Tunggu hingga selesai atau batalkan dulu.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                } else {
                    onStartGoogleFlowGeneration(ref, json)
                }
            },
            enabled = enabled,
            updateAvailable = updateAvailable,
            onUpdateClick = onUpdateClick,
            hasActiveSubscription = hasActiveSubscription,
            onRequireSubscription = onRequireSubscription,
            onOpenFreebeat = onOpenFreebeat,
            onOpenMaxAdz = onOpenMaxAdz,
            premiumUnlocked = premiumUnlocked,
            googleFlowInfo = googleFlowInfo,
            googleFlowMaintenance = googleFlowMaintenance,
            googleFlowMaintenanceMessage = googleFlowMaintenanceMessage,
            freebeatInfo = freebeatInfo,
            freebeatActive = freebeatActive,
            freebeatMaintenance = freebeatMaintenance,
            freebeatMaintenanceMessage = freebeatMaintenanceMessage,
            maxAdzInfo = maxAdzInfo,
            maxAdzActive = maxAdzActive,
            maxAdzMaintenance = maxAdzMaintenance,
            maxAdzMaintenanceMessage = maxAdzMaintenanceMessage
        )
        FlowGenerateStatusOverlay(
            status = generateStatus,
            modifier = Modifier.align(Alignment.BottomCenter).padding(padding)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}

/**
 * Notifikasi bawah layar Generate: progres saat generate berjalan di balik layar,
 * lalu notifikasi hasil untuk SETIAP generate yang selesai (berhasil / gagal /
 * dibatalkan). Notifikasi akhir tampil sekali per tugas (diingat di prefs).
 */
@Composable
private fun FlowGenerateStatusOverlay(status: FlowGenerateStatusStore.Status?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("flow_generate_notify", Context.MODE_PRIVATE) }
    var notice by remember { mutableStateOf<FlowGenerateStatusStore.Status?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(1_000L) }
    }
    LaunchedEffect(status?.taskId, status?.state) {
        val s = status ?: return@LaunchedEffect
        if (s.running || s.taskId.isBlank()) return@LaunchedEffect
        val key = s.taskId + ":" + s.state
        val fresh = System.currentTimeMillis() - s.updatedAt < 10 * 60_000L
        if (!fresh || prefs.getString("last", "") == key) return@LaunchedEffect
        prefs.edit().putString("last", key).apply()
        notice = s
        delay(if (s.state == "success") 7_000L else 10_000L)
        if (notice?.taskId == s.taskId) notice = null
    }
    val running = status?.takeIf { it.isActive(now) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        notice?.let { n ->
            val ok = n.state == "success"
            val tint = when {
                ok -> Color(0xFF34D399)
                n.state == "cancelled" -> Color(0xFFFFC46B)
                else -> GenerateAccent
            }
            val title = when {
                ok -> "Generate berhasil"
                n.state == "cancelled" -> "Generate dibatalkan"
                else -> "Generate gagal"
            }
            val detail = when {
                ok -> (if (n.results > 0) "${n.results} hasil" else "Hasil") + " tersimpan di History • Akun #${n.slot + 1}"
                else -> n.title.ifBlank { n.detail }
            }
            Surface(
                color = Color(0xFF1B1B21), shape = RoundedCornerShape(12.dp),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth().clickable { notice = null }
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                        null, tint = tint, modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.size(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(detail, color = GenerateMuted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("✕", color = GenerateMuted, fontSize = 12.sp)
                }
            }
        }
        running?.let { r ->
            val elapsed = ((now - r.startedAt).coerceAtLeast(0L) / 1000L)
            Surface(
                color = Color(0xFF111A15), shape = RoundedCornerShape(12.dp),
                shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, GenerateProcessGreen.copy(alpha = 0.45f))
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = GenerateProcessGreen, trackColor = GenerateProcessGreen.copy(alpha = 0.15f), strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Generate berjalan" + (if (r.headless) " di balik layar" else ""),
                                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                "  " + "%d:%02d".format(elapsed / 60, elapsed % 60),
                                color = GenerateProcessGreen, fontSize = 11.sp, fontWeight = FontWeight.Black
                            )
                        }
                        Text(r.title, color = GenerateProcessGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (r.detail.isNotBlank()) {
                            Text(r.detail, color = GenerateMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(
                        onClick = { FlowGenerateStatusStore.requestCancel(context, r.taskId) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) { Text("BATAL", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun GoogleFlowGenerateContent(
    padding: PaddingValues,
    onStartGoogleFlowGeneration: (String, String) -> Unit,
    enabled: Boolean,
    updateAvailable: Boolean,
    onUpdateClick: () -> Unit,
    hasActiveSubscription: Boolean,
    onRequireSubscription: () -> Unit,
    onOpenFreebeat: () -> Unit,
    onOpenMaxAdz: () -> Unit,
    premiumUnlocked: Boolean = true,
    googleFlowInfo: String = "",
    googleFlowMaintenance: Boolean = false,
    googleFlowMaintenanceMessage: String = "",
    freebeatInfo: String = "",
    freebeatActive: Boolean = true,
    freebeatMaintenance: Boolean = false,
    freebeatMaintenanceMessage: String = "",
    maxAdzInfo: String = "",
    maxAdzActive: Boolean = true,
    maxAdzMaintenance: Boolean = false,
    maxAdzMaintenanceMessage: String = ""
) {
    // Tombol USE di History langsung membuka workspace Google Flow.
    var showFlowWorkspace by remember { mutableStateOf(FlowReuse.pending != null) }
    var showMaintenance by remember { mutableStateOf(false) }
    val pendingReuse = FlowReuse.pending
    LaunchedEffect(pendingReuse) {
        if (pendingReuse != null && enabled && !googleFlowMaintenance) showFlowWorkspace = true
    }

    // Maintenance Google Flow: tampilan premium, workspace tidak bisa dibuka.
    if (showMaintenance) {
        FeatureMaintenanceScreen(
            featureName = "Google Flow",
            message = googleFlowMaintenanceMessage,
            accent = listOf(Color(0xFFFFC46B), Color(0xFFFF8A3D)),
            onBack = { showMaintenance = false },
            padding = padding
        )
        return
    }

    if (!showFlowWorkspace) {
        Column(
            Modifier.fillMaxSize().background(GenerateBg).padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("GENERATE", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (updateAvailable) {
                    Text(
                        text = "Pembaruan tersedia",
                        color = Color(0xFFFFC46B),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clickable { onUpdateClick() }
                            .background(Color(0x33FFC46B), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                if (premiumUnlocked) "Pilih jenis generasi: Google Flow, Freebeat Music, atau MaxAdz."
                else "Google Flow gratis • 1 akun. Freebeat & MaxAdz khusus pelanggan.",
                color = GenerateMuted, fontSize = 11.sp
            )
            Card(
                modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) {
                    if (googleFlowMaintenance) showMaintenance = true else showFlowWorkspace = true
                },
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PlayArrow, null, tint = if (googleFlowMaintenance && enabled) Color(0xFFFFC46B) else GenerateAccent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("GOOGLE FLOW", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            if (enabled && googleFlowMaintenance) {
                                Spacer(Modifier.size(6.dp))
                                Box(
                                    Modifier.clip(RoundedCornerShape(50))
                                        .background(Color(0xFFFFC46B))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) { Text("PERAWATAN", color = Color(0xFF14100B), fontSize = 7.sp, fontWeight = FontWeight.Black) }
                            }
                        }
                        Text(
                            when {
                                !enabled -> "Google Flow sedang dinonaktifkan"
                                googleFlowMaintenance -> googleFlowMaintenanceMessage.trim()
                                    .ifBlank { "Sedang dalam perawatan — kembali sebentar lagi" }
                                googleFlowInfo.isNotBlank() -> googleFlowInfo.trim()
                                !hasActiveSubscription -> "GRATIS • Generate gambar & video dengan 1 akun"
                                else -> "Generate Image & Generate Video"
                            },
                            color = if (enabled && googleFlowMaintenance) Color(0xFFFFC46B) else GenerateMuted,
                            fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        when {
                            !enabled -> "NONAKTIF  ›"
                            googleFlowMaintenance -> "PERAWATAN  ›"
                            else -> "BUKA  ›"
                        },
                        color = when {
                            !enabled -> GenerateMuted
                            googleFlowMaintenance -> Color(0xFFFFC46B)
                            else -> GenerateAccent
                        },
                        fontSize = 9.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
            FreebeatEntryCard(
                onClick = onOpenFreebeat,
                locked = !premiumUnlocked,
                active = freebeatActive,
                maintenance = freebeatMaintenance,
                maintenanceMessage = freebeatMaintenanceMessage,
                info = freebeatInfo
            )
            Spacer(Modifier.height(6.dp))
            MaxAdzEntryCard(
                onClick = onOpenMaxAdz,
                locked = !premiumUnlocked,
                active = maxAdzActive,
                maintenance = maxAdzMaintenance,
                maintenanceMessage = maxAdzMaintenanceMessage,
                info = maxAdzInfo
            )
        }
        return
    }

    val context = LocalContext.current
    val savedAccounts = rememberFlowAccounts(context).take(FlowPlanLimits.currentMaxAccounts())
    val selectedAccounts = remember {
        mutableStateListOf<Int>().apply { savedAccounts.firstOrNull()?.let { add(it.slot) } }
    }
    val availableAccountSlots = savedAccounts.map { it.slot }
    LaunchedEffect(availableAccountSlots) {
        val retained = selectedAccounts.firstOrNull { it in availableAccountSlots }
        if (retained == null && savedAccounts.isNotEmpty()) {
            selectedAccounts.clear()
            selectedAccounts.add(savedAccounts.first().slot)
        } else if (retained != null && selectedAccounts.singleOrNull() != retained) {
            selectedAccounts.clear()
            selectedAccounts.add(retained)
        } else if (savedAccounts.isEmpty()) {
            selectedAccounts.clear()
        }
    }
    // Bagian akun Google dibuat kolaps: klik header untuk lihat daftar email.
    var accountsExpanded by remember { mutableStateOf(false) }
    var type by remember { mutableStateOf(FlowGenerateType.IMAGE) }
    var imageModel by remember { mutableStateOf("Nano banana 2.1") }
    var videoModel by remember { mutableStateOf(FlowVideoParams.DEFAULT_MODEL) }
    var videoMode by remember { mutableStateOf(FlowVideoMode.INGREDIENTS) }
    // Mode Frame Awal–Akhir: frame awal wajib, frame akhir opsional.
    var frameStartUri by remember { mutableStateOf<Uri?>(null) }
    var frameStartName by remember { mutableStateOf("") }
    var frameEndUri by remember { mutableStateOf<Uri?>(null) }
    var frameEndName by remember { mutableStateOf("") }
    var imageRatio by remember { mutableStateOf("9:16") }
    var videoRatio by remember { mutableStateOf(FlowVideoParams.DEFAULT_RATIO) }
    var imageOutput by remember { mutableStateOf(1) }
    var videoOutput by remember { mutableStateOf(1) }
    var videoResolution by remember { mutableStateOf(FlowVideoParams.DEFAULT_RESOLUTION) }
    var videoDurationSel by remember { mutableStateOf(FlowVideoParams.defaultDuration(FlowVideoParams.DEFAULT_MODEL)) }
    var prompt by remember { mutableStateOf("") }
    /** Menu chip mana yang sedang terbuka di kartu prompt ("" = tertutup). */
    var chipMenu by remember { mutableStateOf("") }
    val references = remember { mutableStateListOf<Uri>() }
    val referenceNames = remember { mutableStateListOf<String>() }
    // ===== MOTION: video referensi hanya untuk gerakan =====
    var motionUri by remember { mutableStateOf<Uri?>(null) }
    var motionName by remember { mutableStateOf("") }
    var motionKeepAudio by remember { mutableStateOf(true) }
    // Lokasi/latar hasil Motion: dari video gerakan atau dari foto karakter.
    var motionLocation by remember { mutableStateOf(FlowMotion.Location.VIDEO) }
    var motionPreparing by remember { mutableStateOf(false) }
    // Video gerakan dari URL (TikTok/Facebook) + potongan (mulai, panjang) sebelum generate.
    var motionUrl by remember { mutableStateOf("") }
    var motionUrlDownloading by remember { mutableStateOf<String?>(null) }
    var motionStartMs by remember { mutableStateOf(0L) }
    var motionLengthMs by remember { mutableStateOf(0L) }
    // Rincian gerakan per detik (opsional): satu baris per beat → prompt timeline.
    var motionBeats by remember { mutableStateOf("") }
    // Hasil "POTONG VIDEO": file potongan yang dikirim ke Google Flow.
    var motionCut by remember { mutableStateOf<FlowMotion.Prepared?>(null) }
    var motionCutProgress by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    val motionPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            motionUri = uri
            motionName = resolveReferenceDisplayName(context, uri)
            motionStartMs = 0L
            motionLengthMs = 0L
        }
    }
    // Generate Gambar / Video hanya menerima FOTO. Video (mp4) khusus Generate Motion
    // (dipilih lewat VIDEO GERAKAN), jadi file video yang terpilih ditolak.
    fun addImageReferences(uris: List<Uri>) {
        var rejected = 0
        uris.forEach { uri ->
            if (references.contains(uri)) return@forEach
            val name = resolveReferenceDisplayName(context, uri)
            if (FlowReferenceTags.isVideo(context, uri, name)) { rejected++; return@forEach }
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            references.add(uri)
            referenceNames.add(name)
        }
        if (rejected > 0) {
            android.widget.Toast.makeText(
                context,
                "Video/MP4 tidak bisa dipakai sebagai referensi. Video hanya untuk Motion Control.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }
    val imageReferencePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> addImageReferences(uris) }

    val referencePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> addImageReferences(uris) }

    val frameStartPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            frameStartUri = uri
            frameStartName = resolveReferenceDisplayName(context, uri)
        }
    }
    val frameEndPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            frameEndUri = uri
            frameEndName = resolveReferenceDisplayName(context, uri)
        }
    }

    // ===== USE dari History: pakai ulang parameter + prompt =====
    // Foto referensi yang sudah expired / tidak bisa dibaca lagi dikosongkan.
    LaunchedEffect(pendingReuse) {
        val req = FlowReuse.consume() ?: return@LaunchedEffect
        val imageModels = listOf("Nano banana 2.1", "Nano banana 2 lite", "Nano banana pro")
        val imageRatios = listOf("16:9", "4:3", "1:1", "3:4", "9:16")
        fun pick(list: List<String>, value: String) = list.firstOrNull { it.equals(value.trim(), ignoreCase = true) }
        when (req.type) {
            "video" -> {
                type = FlowGenerateType.VIDEO
                val m = FlowVideoParams.normalizeModel(req.model)
                videoModel = m
                pick(FlowVideoParams.RATIOS, req.ratio)?.let { videoRatio = it }
                videoOutput = req.output.coerceIn(1, 4)
                videoResolution = FlowVideoParams.normalizeResolution(m, req.resolution)
                videoDurationSel = FlowVideoParams.normalizeDuration(m, req.duration)
                videoMode = if (req.videoMode.equals("frames", true)) FlowVideoMode.FRAMES else FlowVideoMode.INGREDIENTS
            }
            "image" -> {
                type = FlowGenerateType.IMAGE
                pick(imageModels, req.model)?.let { imageModel = it }
                pick(imageRatios, req.ratio)?.let { imageRatio = it }
                imageOutput = req.output.coerceIn(1, 4)
            }
        }
        prompt = req.prompt
        references.clear(); referenceNames.clear()
        frameStartUri = null; frameStartName = ""; frameEndUri = null; frameEndName = ""
        val readable = if (req.expired) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            req.references.mapIndexedNotNull { i, uri ->
                if (FlowReuse.isReadable(context, uri)) uri to (req.referenceNames.getOrNull(i)?.takeIf { it.isNotBlank() }
                    ?: resolveReferenceDisplayName(context, uri)) else null
            }
        }
        if (req.type == "video" && req.videoMode.equals("frames", true)) {
            readable.getOrNull(0)?.let { (u, n) -> frameStartUri = u; frameStartName = n }
            readable.getOrNull(1)?.let { (u, n) -> frameEndUri = u; frameEndName = n }
        } else {
            // Referensi video (mp4) tidak dipakai di Generate Gambar / Video.
            readable.filterNot { (u, n) -> FlowReferenceTags.isVideo(context, u, n) }
                .forEach { (u, n) -> references.add(u); referenceNames.add(n) }
        }
        val dropped = maxOf(req.references.size, req.referenceNames.size) - readable.size
        val msg = buildString {
            append(
                when (req.type) {
                    "music" -> "Generate musik belum tersedia di halaman ini — prompt dipakai ulang."
                    else -> "Parameter & prompt dari History dipakai ulang."
                }
            )
            if (req.type == "video" && FlowVideoParams.supportedModel(req.model) == null) {
                append(" Model lama tidak tersedia; dipilih ${FlowVideoParams.DEFAULT_MODEL}. Periksa kembali parameter dan credit sebelum Generate.")
            }
            if (dropped > 0) append(" Foto referensi sudah expired, dikosongkan.")
        }
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
    }

    val isMotion = type == FlowGenerateType.MOTION
    LaunchedEffect(isMotion, videoModel, videoOutput) {
        val model = FlowVideoParams.normalizeModel(videoModel, isMotion)
        if (model != videoModel) videoModel = model
        if (isMotion && videoOutput != FlowVideoParams.MOTION_OUTPUT) videoOutput = FlowVideoParams.MOTION_OUTPUT
    }
    val models = if (type == FlowGenerateType.IMAGE) {
        listOf("Nano banana 2.1", "Nano banana 2 lite", "Nano banana pro")
    } else {
        FlowVideoParams.modelsFor(isMotion)
    }
    val ratios = if (type == FlowGenerateType.IMAGE) {
        listOf("16:9", "4:3", "1:1", "3:4", "9:16")
    } else {
        FlowVideoParams.RATIOS
    }
    val activeVideoModel = if (isMotion) FlowVideoParams.normalizeModel(videoModel, motion = true) else videoModel
    val videoRes = FlowVideoParams.normalizeResolution(activeVideoModel, videoResolution)
    val videoDuration = FlowVideoParams.normalizeDuration(activeVideoModel, videoDurationSel, isMotion)
    val videoCreditEach = FlowVideoParams.creditPerOutput(activeVideoModel, videoRes, videoDuration, isMotion)
    val videoCreditTotal = FlowVideoParams.totalCredit(activeVideoModel, videoRes, videoDuration, videoOutput, isMotion)
    val requiredCredit = if (type != FlowGenerateType.IMAGE) videoCreditTotal else 0
    val activeCredit = savedAccounts.firstOrNull { it.slot == selectedAccounts.firstOrNull() }?.creditNumber ?: -1
    fun affordable(model: String, res: String, dur: Int, out: Int): Boolean =
        activeCredit < 0 || FlowVideoParams.totalCredit(model, res, dur, out, isMotion) <= activeCredit
    val videoAffordable = affordable(activeVideoModel, videoRes, videoDuration, videoOutput)
    LaunchedEffect(activeCredit, activeVideoModel, videoRes, videoDuration, videoOutput, isMotion) {
        if (activeCredit >= 0 && !videoAffordable) {
            FlowVideoParams.fitToCredit(
                FlowVideoParams.Selection(activeVideoModel, videoRes, videoDuration, videoOutput), activeCredit, motion = isMotion
            )?.let { fit ->
                videoModel = fit.model
                if (fit.resolution.isNotBlank()) videoResolution = fit.resolution
                videoDurationSel = fit.duration
                videoOutput = fit.output
            }
        }
    }
    val framesMode = type == FlowGenerateType.VIDEO && videoMode == FlowVideoMode.FRAMES
    val selectedModel = if (type == FlowGenerateType.IMAGE) imageModel else activeVideoModel
    val selectedRatio = if (type == FlowGenerateType.IMAGE) imageRatio else videoRatio
    val durationInfo = when {
        type == FlowGenerateType.IMAGE -> "Output gambar • resolusi mengikuti model Google Flow"
        isMotion -> "Motion Control • $videoRes • $videoDuration detik • rasio $videoRatio • $videoCreditTotal kredit" +
            (if (activeCredit >= 0) " (akun: $activeCredit)" else "")
        else -> videoModel + (if (videoRes.isNotBlank()) " • $videoRes" else "") + " • $videoDuration detik • Credit: $videoCreditEach × $videoOutput = $videoCreditTotal" +
            (if (activeCredit >= 0) " (akun: $activeCredit)" else "")
    }

    Column(
        Modifier.fillMaxSize().background(GenerateBg).padding(padding)
            .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      // Ringkas: matikan ruang sentuh minimum 48dp bawaan chip agar jarak rapat.
      CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showFlowWorkspace = false }, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp), modifier = Modifier.height(28.dp)) {
                Icon(Icons.Default.ArrowBack, null, tint = GenerateAccent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.size(4.dp))
                Text("KEMBALI", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text("GOOGLE FLOW", color = GenerateAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }

        if (!enabled) {
            GenerateInfoCard("Google Flow dinonaktifkan", "Aktifkan fitur Google Flow melalui konfigurasi aplikasi.")
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, GenerateAccent.copy(alpha = 0.45f))
            ) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { accountsExpanded = !accountsExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.AccountCircle, null, tint = GenerateAccent, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("AKUN GOOGLE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${selectedAccounts.size} dipilih", color = GenerateAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Icon(
                            Icons.Default.ExpandMore, null, tint = GenerateMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    if (savedAccounts.isEmpty()) {
                        Text("Belum ada akun. Tambahkan melalui menu AKUN → Google Flow.", color = GenerateMuted, fontSize = 10.sp)
                    } else if (accountsExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            savedAccounts.forEach { account ->
                                val accountLabel = account.email.ifBlank { "Akun #${account.slot + 1} • belum login" }
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(Color(0xFF1A1A20), RoundedCornerShape(8.dp))
                                        .clickable {
                                            selectedAccounts.clear()
                                            selectedAccounts.add(account.slot)
                                            if (type != FlowGenerateType.IMAGE &&
                                                account.creditNumber in 0 until requiredCredit) {
                                                val selection = if (isMotion) "$videoRes • $videoDuration detik" else "$videoModel × $videoOutput"
                                                val suggestion = if (isMotion && videoRes == "720p" && account.creditNumber >= 10) {
                                                    "Pilih 360p atau akun lain."
                                                } else if (isMotion) {
                                                    "Pilih akun lain."
                                                } else {
                                                    "Pilih model/output lain."
                                                }
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "Credit tidak cukup (${account.creditNumber} < $requiredCredit untuk $selection). $suggestion",
                                                    android.widget.Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = if (selectedAccounts.contains(account.slot)) GenerateAccent else Color(0xFF33333A),
                                        shape = RoundedCornerShape(50)
                                    ) { Box(Modifier.size(10.dp)) }
                                    Spacer(Modifier.size(8.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(accountLabel, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("Credit: " + (account.creditNumber.takeIf { it >= 0 }?.toString() ?: "—"), color = GenerateAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Text("#${account.slot + 1}", color = GenerateMuted, fontSize = 8.sp)
                                }
                            }
                        }
                        Text("Klik header untuk menyembunyikan daftar email.", color = GenerateMuted, fontSize = 8.sp)
                    } else {
                        val selectedAccount = savedAccounts.firstOrNull { it.slot == selectedAccounts.firstOrNull() }
                        val selectedLabel = selectedAccount?.let {
                            it.email.ifBlank { "Akun #${it.slot + 1} • belum login" }
                        } ?: "Pilih akun"
                        val selectedCredit = selectedAccount?.creditNumber?.takeIf { it >= 0 }?.toString() ?: "—"
                        Text(
                            "$selectedLabel  •  Credit: $selectedCredit  •  klik untuk melihat daftar",
                            color = GenerateMuted, fontSize = 9.sp
                        )
                    }
                }
                    Text(durationInfo, color = GenerateMuted, fontSize = 8.sp)
                    if (isMotion) {
                        MotionSlotRow(
                            name = motionName,
                            onPick = { motionPicker.launch(arrayOf("video/mp4")) },
                            onClear = { motionUri = null; motionName = ""; motionStartMs = 0L; motionLengthMs = 0L }
                        )
                        val urlService = MotionUrlSource.detect(MotionUrlSource.extractUrl(motionUrl))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = motionUrl,
                                onValueChange = { motionUrl = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("…atau tempel link TikTok / Facebook", fontSize = 9.sp) },
                                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 10.sp),
                                shape = RoundedCornerShape(8.dp)
                            )
                            Spacer(Modifier.size(5.dp))
                            Button(
                                onClick = { motionUrlDownloading = MotionUrlSource.extractUrl(motionUrl) },
                                enabled = urlService != null && motionUrlDownloading == null,
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GenerateAccent),
                                shape = RoundedCornerShape(8.dp)
                            ) { Text("UNDUH", fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                        }
                        if (motionUrl.isNotBlank() && urlService == null) {
                            Text("Link tidak dikenali — gunakan URL https://", color = Color(0xFFFF7779), fontSize = 7.sp)
                        }
                        motionUrlDownloading?.let { u ->
                            MotionUrlDownloadDialog(
                                url = u,
                                // Browser layanan hanya terlihat untuk Admin/Owner dengan mode inspeksi ON;
                                // selain itu seluruh proses di balik layar (hanya loading).
                                showBrowser = FlowGenSession.isStaff && FlowInspectSettings.flowScreenVisible(context),
                                onDone = { uri, name ->
                                    motionUri = uri
                                    motionName = name
                                    motionStartMs = 0L
                                    motionLengthMs = 0L
                                    motionUrlDownloading = null
                                    motionUrl = ""
                                    android.widget.Toast.makeText(context, "Video berhasil diunduh.", android.widget.Toast.LENGTH_SHORT).show()
                                },
                                onCancel = { motionUrlDownloading = null }
                            )
                        }
                        // Panel potong SELALU tampil di Motion (placeholder bila video belum ada).
                        MotionTrimPanel(
                            uri = motionUri,
                            maxLengthMs = videoDuration * 1000L,
                            cut = motionCut,
                            cutting = motionPreparing,
                            cutProgress = motionCutProgress,
                            onCut = cut@{
                                val src = motionUri ?: return@cut
                                if (motionPreparing) return@cut
                                val st = motionStartMs
                                // Panjang potongan selalu tepat durasi generate (10 dtk).
                                val len = videoDuration * 1000L
                                if (motionLengthMs in 1L until len) {
                                    android.widget.Toast.makeText(context, "Video sumber kurang dari " + videoDuration + " detik — Motion Control butuh potongan tepat " + videoDuration + " detik. Pilih video yang lebih panjang.", android.widget.Toast.LENGTH_LONG).show()
                                    return@cut
                                }
                                motionPreparing = true
                                motionCutProgress = 0f
                                scope.launch {
                                    val res = runCatching {
                                        FlowMotion.prepare(context, src, st, len, "cut") { p -> motionCutProgress = p }
                                    }
                                    motionPreparing = false
                                    res.onSuccess { p -> motionCut = p }.onFailure { e ->
                                        android.widget.Toast.makeText(context, "Gagal memotong video: " + (e.message ?: "format tidak didukung"), android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        ) { s0, len ->
                            motionStartMs = s0
                            motionLengthMs = len
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("TEMPEL SUARA ASLI KE HASIL", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(if (motionKeepAudio) "Audio video referensi menggantikan audio hasil Flow" else "Audio hasil Flow dipertahankan", color = GenerateMuted, fontSize = 8.sp)
                            }
                            Switch(
                                checked = motionKeepAudio,
                                onCheckedChange = { motionKeepAudio = it },
                                modifier = Modifier.height(22.dp),
                                colors = SwitchDefaults.colors(checkedTrackColor = GenerateAccent)
                            )
                        }
                        OutlinedTextField(
                            value = motionBeats,
                            onValueChange = { motionBeats = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("DETAIL GERAKAN PER DETIK (OPSIONAL)", fontSize = 9.sp) },
                            placeholder = {
                                Text(
                                    "satu baris per detik/beat, mis.:\nberdiri tegak\nangkat tangan kanan\nputar badan ke kiri",
                                    fontSize = 9.sp
                                )
                            },
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 11.sp),
                            minLines = 2,
                            maxLines = 6,
                            shape = RoundedCornerShape(8.dp)
                        )
                        Text("Satu baris per beat. Rentang waktu opsional: 0-2s: …", color = GenerateMuted, fontSize = 8.sp)
                        Button(
                            onClick = { imageReferencePicker.launch(arrayOf("image/*")) },
                            modifier = Modifier.fillMaxWidth().height(30.dp),
                            contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.size(5.dp))
                            Text("FOTO KARAKTER (OPSIONAL)", fontSize = 9.sp)
                        }
                        val motionImages = referenceNames.indices.filter { !FlowReferenceTags.isVideo(context, references.getOrNull(it), referenceNames[it]) }
                        motionImages.forEachIndexed { n, index ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Image, null, tint = GenerateAccent, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.size(5.dp))
                                Text("@image${n + 1} • " + referenceNames[index], color = GenerateMuted, fontSize = 9.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = {
                                    references.removeAt(index)
                                    referenceNames.removeAt(index)
                                }, contentPadding = PaddingValues(2.dp)) { Text("HAPUS", color = GenerateAccent, fontSize = 8.sp) }
                            }
                        }
                        val hasMotionImage = motionImages.isNotEmpty()
                        val effectiveLocation = if (hasMotionImage) motionLocation else FlowMotion.Location.VIDEO
                        Text("LOKASI / LATAR HASIL", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        MotionLocationCheck(
                            checked = effectiveLocation == FlowMotion.Location.VIDEO,
                            enabled = true,
                            title = "Lokasi dari VIDEO",
                            desc = "Karakter dipindah ke latar, lingkungan & cahaya video gerakan",
                            onCheck = { motionLocation = FlowMotion.Location.VIDEO }
                        )
                        MotionLocationCheck(
                            checked = effectiveLocation == FlowMotion.Location.IMAGE,
                            enabled = hasMotionImage,
                            title = "Lokasi dari GAMBAR",
                            desc = if (hasMotionImage) "Latar foto karakter (@image1) dipertahankan, hanya gerakan dari video"
                                else "Tambahkan FOTO KARAKTER dulu untuk memakai latar dari gambar",
                            onCheck = { motionLocation = FlowMotion.Location.IMAGE }
                        )
                    }
                    if (framesMode) {
                        FrameSlotRow(
                            label = "FRAME AWAL",
                            required = true,
                            name = frameStartName,
                            onPick = { frameStartPicker.launch(arrayOf("image/*")) },
                            onClear = { frameStartUri = null; frameStartName = "" }
                        )
                        FrameSlotRow(
                            label = "FRAME AKHIR",
                            required = false,
                            name = frameEndName,
                            onPick = { frameEndPicker.launch(arrayOf("image/*")) },
                            onClear = { frameEndUri = null; frameEndName = "" }
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x33FFFFFF)))
                    // ---- Kartu prompt kecil: referensi + prompt + chip parameter + Generate ----
                    Card(
                        colors = CardDefaults.cardColors(containerColor = GeneratePanel),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GenerateAccent.copy(alpha = 0.45f))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Baris referensi: tile "+ Referensi" + thumbnail
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!isMotion && !framesMode) {
                                    Column(
                                        Modifier.size(56.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                                            .clickable { referencePicker.launch(arrayOf("image/*")) },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Icon(Icons.Default.Add, "Tambah referensi", tint = GenerateMuted, modifier = Modifier.size(15.dp))
                                        Text("Referensi", color = GenerateMuted, fontSize = 7.sp)
                                    }
                                }
                                referenceNames.forEachIndexed { index, name ->
                                    Box(Modifier.size(56.dp)) {
                                        Box(
                                            Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                                                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(8.dp))
                                        ) {
                                            RefThumb(references.getOrNull(index))
                                            val refTags = FlowReferenceTags.tags(context, references.toList(), referenceNames.toList())
                                            Box(
                                                Modifier.align(Alignment.BottomStart)
                                                    .background(Color.Black.copy(alpha = 0.6f))
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            ) {
                                                Text(refTags.getOrNull(index) ?: "@image${index + 1}", color = GenerateAccent, fontSize = 7.sp, fontWeight = FontWeight.Black)
                                            }
                                        }
                                        Box(
                                            Modifier.align(Alignment.TopEnd).size(18.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Color.Black.copy(alpha = 0.72f))
                                                .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                                                .clickable {
                                                    references.removeAt(index)
                                                    referenceNames.removeAt(index)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Default.Close, "Hapus referensi ${index + 1}", tint = Color.White, modifier = Modifier.size(11.dp))
                                        }
                                    }
                                }
                            }
                            if (referenceNames.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val refTags = FlowReferenceTags.tags(context, references.toList(), referenceNames.toList())
                                    referenceNames.forEachIndexed { index, name ->
                                        val tag = refTags.getOrNull(index) ?: "@image${index + 1}"
                                        FilterChip(
                                            selected = prompt.contains(tag, ignoreCase = true),
                                            onClick = { prompt = if (prompt.isBlank()) tag else prompt.trimEnd() + " " + tag },
                                            label = { Text("$tag • ${name.take(14)}", fontSize = 9.sp) },
                                            modifier = Modifier.height(24.dp),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = GenerateAccent.copy(alpha = 0.2f),
                                                selectedLabelColor = Color.White,
                                                labelColor = GenerateMuted
                                            )
                                        )
                                    }
                                }
                            }

                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Prompt", fontSize = 10.sp) },
                        placeholder = { Text(if (isMotion) "Tulis instruksi tambahan untuk gerakan..." else "Tulis instruksi gambar atau video...", fontSize = 10.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp),
                        minLines = 2,
                        maxLines = 5,
                        shape = RoundedCornerShape(8.dp)
                    )
                            // Pemisah
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x33FFFFFF)))
                            // Baris bawah: chip parameter + counter
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box {
                                        FlowMiniChip(text = "Akun • ${if (activeCredit >= 0) activeCredit else "—"}") { chipMenu = "akun" }
                                        DropdownMenu(expanded = chipMenu == "akun", onDismissRequest = { chipMenu = "" }) {
                                            savedAccounts.forEach { a ->
                                                DropdownMenuItem(
                                                    text = {
                                                        val label = a.email.ifBlank { "Akun #${a.slot + 1}" } +
                                                            " • Credit " + (a.creditNumber.takeIf { it >= 0 }?.toString() ?: "—") +
                                                            (if (a.slot == selectedAccounts.firstOrNull()) "  ✓" else "")
                                                        Text(label, fontSize = 10.sp, color = if (a.slot == selectedAccounts.firstOrNull()) GenerateAccent else Color.White)
                                                    },
                                                    onClick = { selectedAccounts.clear(); selectedAccounts.add(a.slot); chipMenu = "" }
                                                )
                                            }
                                        }
                                    }
                                    Box {
                                        FlowMiniChip(text = when (type) { FlowGenerateType.IMAGE -> "Gambar"; FlowGenerateType.VIDEO -> "Video"; FlowGenerateType.MOTION -> "Motion" }) { chipMenu = "jenis" }
                                        DropdownMenu(expanded = chipMenu == "jenis", onDismissRequest = { chipMenu = "" }) {
                                            listOf(FlowGenerateType.IMAGE to "Generate Image", FlowGenerateType.VIDEO to "Generate Video", FlowGenerateType.MOTION to "Motion Control").forEach { (t, label) ->
                                                DropdownMenuItem(
                                                    text = { Text(label + if (t == type) "  ✓" else "", fontSize = 10.sp, color = if (t == type) GenerateAccent else Color.White) },
                                                    onClick = { type = t; chipMenu = "" }
                                                )
                                            }
                                        }
                                    }
                                    Box {
                                        // Motion menyembunyikan identitas model (lihat juga durationInfo).
                                        FlowMiniChip(text = if (isMotion) "Motion" else selectedModel.take(16)) { chipMenu = "model" }
                                        DropdownMenu(expanded = chipMenu == "model", onDismissRequest = { chipMenu = "" }) {
                                            models.forEach { m ->
                                                val en = type == FlowGenerateType.IMAGE || activeCredit < 0 || FlowVideoParams.minCredit(m) <= activeCredit
                                                DropdownMenuItem(
                                                    text = { Text(m + if (m == selectedModel) "  ✓" else "", fontSize = 10.sp, color = if (!en) GenerateMuted else if (m == selectedModel) GenerateAccent else Color.White) },
                                                    enabled = en,
                                                    onClick = {
                                                        if (type == FlowGenerateType.IMAGE) imageModel = m else {
                                                            videoModel = m
                                                            videoResolution = FlowVideoParams.normalizeResolution(m, videoResolution)
                                                            videoDurationSel = FlowVideoParams.normalizeDuration(m, videoDurationSel)
                                                        }
                                                        chipMenu = ""
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    Box {
                                        FlowMiniChip(text = if (type == FlowGenerateType.IMAGE) selectedRatio else "${selectedRatio} · ${videoRes}") { chipMenu = "spec" }
                                        DropdownMenu(expanded = chipMenu == "spec", onDismissRequest = { chipMenu = "" }) {
                                            ratios.forEach { r ->
                                                DropdownMenuItem(
                                                    text = { Text("Rasio $r" + if (r == selectedRatio) "  ✓" else "", fontSize = 10.sp, color = if (r == selectedRatio) GenerateAccent else Color.White) },
                                                    onClick = {
                                                        if (type == FlowGenerateType.IMAGE) imageRatio = r else videoRatio = r
                                                        chipMenu = ""
                                                    }
                                                )
                                            }
                                            if (type != FlowGenerateType.IMAGE) {
                                                FlowVideoParams.resolutionsFor(activeVideoModel).forEach { res ->
                                                    DropdownMenuItem(
                                                        text = { Text("Res $res" + if (res == videoRes) "  ✓" else "", fontSize = 10.sp, color = if (res == videoRes) GenerateAccent else Color.White) },
                                                        onClick = { videoResolution = res; chipMenu = "" }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (type != FlowGenerateType.IMAGE) {
                                        Box {
                                            FlowMiniChip(text = "${videoDuration}s") { chipMenu = "dur" }
                                            DropdownMenu(expanded = chipMenu == "dur", onDismissRequest = { chipMenu = "" }) {
                                                FlowVideoParams.durationsFor(activeVideoModel).forEach { d ->
                                                    DropdownMenuItem(
                                                        text = { Text("$d detik" + if (d == videoDuration) "  ✓" else "", fontSize = 10.sp, color = if (d == videoDuration) GenerateAccent else Color.White) },
                                                        onClick = { videoDurationSel = d; chipMenu = "" }
                                                    )
                                                }
                                            }
                                        }
                                        Box {
                                            FlowMiniChip(text = "×${if (type == FlowGenerateType.IMAGE) imageOutput else videoOutput}") { chipMenu = "out" }
                                            DropdownMenu(expanded = chipMenu == "out", onDismissRequest = { chipMenu = "" }) {
                                                // Gambar boleh sampai x4; video & motion hanya x1.
                                                val outRange = if (type == FlowGenerateType.IMAGE) (1..4) else (1..1)
                                                outRange.forEach { o ->
                                                    val cur = if (type == FlowGenerateType.IMAGE) imageOutput else videoOutput
                                                    DropdownMenuItem(
                                                        text = { Text("×$o" + if (o == cur) "  ✓" else "", fontSize = 10.sp, color = if (o == cur) GenerateAccent else Color.White) },
                                                        onClick = {
                                                            if (type == FlowGenerateType.IMAGE) imageOutput = o else videoOutput = o
                                                            chipMenu = ""
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    FlowMiniChip(text = "@ Ref ${referenceNames.size}") { }
                                }
                                Spacer(Modifier.width(6.dp))
                                Text("${prompt.length} karakter", color = GenerateMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }

            Button(
                onClick = {
                    val selectedAccount = savedAccounts.firstOrNull { it.slot == selectedAccounts.firstOrNull() }
                    val selectedAccountCredit = selectedAccount?.creditNumber ?: -1
                    if (type != FlowGenerateType.IMAGE && selectedAccountCredit in 0 until requiredCredit) {
                        val selection = if (isMotion) "$videoRes • $videoDuration detik" else "$videoModel × $videoOutput"
                        val suggestion = if (isMotion && videoRes == "720p" && selectedAccountCredit >= 10) {
                            "Pilih 360p atau akun lain."
                        } else if (isMotion) {
                            "Pilih akun lain."
                        } else {
                            "Pilih model/output lain."
                        }
                        android.widget.Toast.makeText(
                            context,
                            "Credit tidak cukup ($selectedAccountCredit < $requiredCredit untuk $selection). $suggestion",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        return@Button
                    }
                    if (framesMode && frameStartUri == null) {
                        android.widget.Toast.makeText(context, "Pilih FRAME AWAL dulu untuk mode Frame Awal–Akhir.", android.widget.Toast.LENGTH_LONG).show()
                        return@Button
                    }
                    val accountRef = selectedAccount?.let { "slot:${it.slot}" }.orEmpty()
                    val newTaskId = java.util.UUID.randomUUID().toString()
                    fun buildTask(taskRefs: List<Uri>, taskRefNames: List<String>, taskPrompt: String, motionAudio: String, motionSafe: String = ""): String = JSONObject()
                        .put("taskId", newTaskId)
                        .put("type", if (type == FlowGenerateType.MOTION) FlowGenerateType.VIDEO.name else type.name)
                        .put("motion", type == FlowGenerateType.MOTION)
                        .put("motionAudio", motionAudio)
                        .put("motionSafePrompt", motionSafe)
                        .put("model", selectedModel)
                        .put("ratio", selectedRatio)
                        .put("output", when {
                            type == FlowGenerateType.IMAGE -> imageOutput
                            isMotion -> FlowVideoParams.MOTION_OUTPUT
                            else -> videoOutput
                        })
                        .put("duration", if (type != FlowGenerateType.IMAGE) videoDuration.toString() else "")
                        .put("videoMode", when (type) { FlowGenerateType.VIDEO -> videoMode.code; FlowGenerateType.MOTION -> FlowVideoMode.INGREDIENTS.code; else -> "" })
                        .put("resolution", if (type != FlowGenerateType.IMAGE) videoRes else "")
                        .put("credits", if (type != FlowGenerateType.IMAGE) videoCreditTotal else 0)
                        .put("frameRoles", JSONArray(if (framesMode) listOfNotNull(frameStartUri?.let { "start" }, frameEndUri?.let { "end" }) else emptyList<String>()))
                        .put("prompt", taskPrompt)
                        .put("account", selectedAccount?.let { it.email.ifBlank { "Akun #${it.slot + 1}" } }.orEmpty())
                        .put("accountSlot", selectedAccount?.slot ?: -1)
                        .put("references", JSONArray(taskRefs.map { it.toString() }))
                        .put("referenceNames", JSONArray(taskRefNames))
                        .toString()
                    if (type == FlowGenerateType.MOTION) {
                        val source = motionUri
                        if (source == null) {
                            android.widget.Toast.makeText(context, "Pilih VIDEO GERAKAN dulu untuk Motion Control.", android.widget.Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        val imgIdx = referenceNames.indices.filter { !FlowReferenceTags.isVideo(context, references.getOrNull(it), referenceNames[it]) }
                        val imgUris = imgIdx.map { references[it] }
                        val imgNames = imgIdx.map { referenceNames[it] }
                        val location = if (imgIdx.isNotEmpty()) motionLocation else FlowMotion.Location.VIDEO
                        val directive = FlowMotion.motionDirective(imgIdx.indices.map { "@image${it + 1}" }, location)
                        // Timeline per detik (beat user, opsional) + sinkronisasi durasi klip —
                        // membuat Flow mengikuti gerakan referensi detik demi detik.
                        val clipSec = videoDuration
                        val timeline = FlowMotion.timelinePrompt(clipSec, motionBeats.lines())
                        val finalPrompt = (prompt.trim() + " " + timeline + " " + directive).trim()
                        val keepAudio = motionKeepAudio
                        val cutStart = motionStartMs
                        // Panjang potongan selalu tepat durasi generate (10 dtk),
                        // tidak mengikuti geseran slider yang bisa menyusut.
                        val cutLen = videoDuration * 1000L
                        if (motionLengthMs in 1L until cutLen) {
                            android.widget.Toast.makeText(context, "Video sumber kurang dari " + videoDuration + " detik — Motion Control butuh potongan tepat " + videoDuration + " detik. Pilih video yang lebih panjang.", android.widget.Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        // Pakai potongan dari tombol POTONG VIDEO bila rentangnya sama; selain itu potong otomatis.
                        val ready = motionCut?.takeIf {
                            it.source == source && kotlin.math.abs(it.requestedStartMs - cutStart) < 50L &&
                                kotlin.math.abs(it.requestedLengthMs - cutLen) < 50L
                        }
                        motionPreparing = true
                        motionCutProgress = 0f
                        scope.launch {
                            val prepared = if (ready != null) Result.success(ready) else runCatching {
                                FlowMotion.prepare(context, source, cutStart, cutLen, newTaskId) { p -> motionCutProgress = p }
                            }
                            prepared.onSuccess { p -> motionCut = p }
                            motionPreparing = false
                            prepared.onSuccess { p ->
                                if (keepAudio && p.audioPath.isBlank()) {
                                    android.widget.Toast.makeText(context, "Video gerakan tidak punya audio yang bisa disalin — hasil memakai audio Flow.", android.widget.Toast.LENGTH_LONG).show()
                                }
                                // Video gerakan (tanpa audio) = @video1; foto karakter = @image1…
                                onStartGoogleFlowGeneration(
                                    accountRef,
                                    buildTask(listOf(p.videoUri) + imgUris, listOf(p.videoName) + imgNames, finalPrompt, if (keepAudio) p.audioPath else "",
                                        FlowMotion.safePrompt(imgIdx.indices.map { "@image${it + 1}" }, location))
                                )
                            }.onFailure { e ->
                                android.widget.Toast.makeText(context, "Gagal menyiapkan video gerakan: " + (e.message ?: "format tidak didukung"), android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                        return@Button
                    }
                    // Hanya foto: video (mp4) khusus Generate Motion.
                    val imageRefIdx = referenceNames.indices.filter { !FlowReferenceTags.isVideo(context, references.getOrNull(it), referenceNames[it]) }
                    val taskRefs: List<Uri> = if (framesMode) listOfNotNull(frameStartUri, frameEndUri) else imageRefIdx.map { references[it] }
                    val taskRefNames: List<String> = if (framesMode) {
                        listOfNotNull(frameStartUri?.let { frameStartName }, frameEndUri?.let { frameEndName })
                    } else imageRefIdx.map { referenceNames[it] }
                    onStartGoogleFlowGeneration(accountRef, buildTask(taskRefs, taskRefNames, prompt.trim(), ""))
                },
                enabled = selectedAccounts.isNotEmpty() && !motionPreparing &&
                    (if (type == FlowGenerateType.MOTION) motionUri != null else prompt.isNotBlank()),
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GenerateAccent, disabledContainerColor = Color(0xFF633035)),
                shape = RoundedCornerShape(9.dp)
            ) {
                if (motionPreparing) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(Modifier.size(6.dp))
                    Text("MEMOTONG VIDEO GERAKAN… " + (motionCutProgress.coerceIn(0f, 1f) * 100).toInt() + "%", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (type == FlowGenerateType.MOTION) "GENERATE MOTION CONTROL" else "GENERATE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
                        }
                    }
                }
            }
            // Ruang untuk notifikasi/progres di bagian bawah layar.
            Spacer(Modifier.height(64.dp))
        }
      }
    }
}

private fun resolveReferenceDisplayName(context: Context, uri: Uri): String {
    val displayName = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else null
        }
    }.getOrNull()
    return displayName?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "File referensi"
}

@Composable
private fun ModelDropdown(
    selectedModel: String,
    models: List<String>,
    isEnabled: (String) -> Boolean = { true },
    note: (String) -> String = { "" },
    onModelSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable { expanded = true },
            color = Color(0xFF222229),
            shape = RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF44444D))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(selectedModel, color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Text("⌄", color = GenerateAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(Color(0xFF222229))
        ) {
            models.forEach { model ->
                val ok = isEnabled(model)
                val extra = note(model)
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(model, color = if (!ok) Color(0xFF5A5A62) else if (model == selectedModel) GenerateAccent else Color.White, fontSize = 11.sp)
                            if (extra.isNotBlank()) Text(extra, color = if (ok) GenerateMuted else Color(0xFFFF7779), fontSize = 8.sp)
                        }
                    },
                    enabled = ok,
                    onClick = {
                        onModelSelected(model)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun FrameSlotRow(label: String, required: Boolean, name: String, onPick: () -> Unit, onClear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF1F1F25), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Image, null, tint = if (name.isNotBlank()) GenerateAccent else GenerateMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.size(6.dp))
        Column(Modifier.weight(1f)) {
            Text(label + if (required) " • wajib" else " • opsional", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(name.ifBlank { "Belum dipilih" }, color = GenerateMuted, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (name.isNotBlank()) {
            TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)) {
                Text("HAPUS", color = GenerateMuted, fontSize = 8.sp)
            }
        }
        TextButton(onClick = onPick, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)) {
            Text(if (name.isBlank()) "PILIH" else "GANTI", color = GenerateAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun MotionLocationCheck(checked: Boolean, enabled: Boolean, title: String, desc: String, onCheck: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (checked) Color(0xFF3A1A1D) else Color(0xFF1F1F25), RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onCheck() }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Checkbox(
                checked = checked,
                onCheckedChange = { if (it) onCheck() },
                enabled = enabled,
                modifier = Modifier.size(28.dp),
                colors = CheckboxDefaults.colors(checkedColor = GenerateAccent, checkmarkColor = Color.White)
            )
        }
        Spacer(Modifier.size(4.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Color.White else GenerateMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(desc, color = GenerateMuted, fontSize = 7.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MotionSlotRow(name: String, onPick: () -> Unit, onClear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF1F1F25), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Movie, null, tint = if (name.isNotBlank()) GenerateAccent else GenerateMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.size(6.dp))
        Column(Modifier.weight(1f)) {
            Text("VIDEO GERAKAN • wajib (@video1)", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(name.ifBlank { "Belum dipilih — hanya gerakannya yang dipakai" }, color = GenerateMuted, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (name.isNotBlank()) {
            TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)) {
                Text("HAPUS", color = GenerateMuted, fontSize = 8.sp)
            }
        }
        TextButton(onClick = onPick, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)) {
            Text(if (name.isBlank()) "PILIH" else "GANTI", color = GenerateAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CompactSectionLabel(label: String) {
    Text(label, color = GenerateMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
}

@Composable
private fun GenerateInfoCard(title: String, description: String) {
    Card(colors = CardDefaults.cardColors(containerColor = GeneratePanel), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(description, color = GenerateMuted, fontSize = 10.sp)
        }
    }
}

/** Chip kecil pada baris bawah kartu prompt Google Flow. */
@Composable
private fun FlowMiniChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(Color(0xFF292930))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Thumbnail foto referensi lokal (decode di IO, versi kecil). */
@Composable
private fun RefThumb(uri: Uri?) {
    val context = LocalContext.current
    val bmp by produceState<android.graphics.Bitmap?>(initialValue = null, uri) {
        value = if (uri == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { ins ->
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeStream(ins, null, bounds)
                    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                    if (maxDim <= 0) return@runCatching null
                    val sample = maxOf(1, Integer.highestOneBit(maxDim / 112))
                    context.contentResolver.openInputStream(uri)?.use { ins2 ->
                        android.graphics.BitmapFactory.decodeStream(ins2, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                    }
                }
            }.getOrNull()
        }
    }
    if (bmp != null) {
        Image(bmp!!.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.fillMaxSize().background(Color(0xFF292930)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Image, null, tint = GenerateMuted, modifier = Modifier.size(18.dp))
        }
    }
}
