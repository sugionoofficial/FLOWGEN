package com.flowgen.ai

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val CsBg = Color(0xFF09090B)
private val CsPanel = Color(0xFF17171C)
private val CsPanelAlt = Color(0xFF22222A)
private val CsAccent = Color(0xFFFF3038)
private val CsMuted = Color(0xFF96969F)
private val CsGreen = Color(0xFF39FF88)

/** Gaya visual character sheet. */
internal enum class CsStyle(val label: String, val desc: String, val prompt: String, val background: String) {
    REALISTIC(
        "Realistis",
        "Seperti foto studio asli",
        "Photorealistic style: looks like a real high-end studio photograph, natural materials and fabric textures, " +
            "realistic proportions, sharp focus, 85mm lens look, soft even softbox lighting.",
        "plain light grey seamless studio backdrop"
    ),
    ANIME(
        "Anime",
        "Model sheet animasi Jepang",
        "Anime style character design model sheet: clean crisp line art, cel shading, vibrant flat colors, " +
            "Japanese animation studio turnaround sheet look.",
        "plain white background"
    ),
    SKETCH(
        "Sketsa",
        "Pensil di atas kertas",
        "Pencil sketch style: hand-drawn graphite line art on white paper, clean confident construction lines, " +
            "light hatching for shading, monochrome concept-art turnaround sheet.",
        "plain white paper background"
    )
}

/** 10 sudut pandang, urut grid 2 baris × 5 kolom. */
internal val CS_VIEWS = listOf(
    "front view", "three-quarter front-left view", "left side profile view", "three-quarter back-left view", "back view",
    "three-quarter back-right view", "right side profile view", "three-quarter front-right view",
    "high-angle view from above", "low-angle view from below"
)
/** Jenis tata letak character sheet (semua 10 panel dalam SATU gambar 16:9). */
internal enum class CsLayout(val label: String, val desc: String, val skill: String, val panels: List<String>) {
    TURNAROUND(
        "10 Sudut", "Grid 2×5 full body", "character_sheet_10",
        listOf("Depan", "3/4 kiri", "Profil kiri", "3/4 blk kiri", "Belakang", "3/4 blk kanan", "Profil kanan", "3/4 kanan", "Atas", "Bawah")
    ),
    HERO(
        "Full Body 1+9", "1 besar + 9 kecil", "character_sheet_hero",
        listOf("UTAMA (besar)", "3/4 kiri", "Profil kiri", "3/4 blk kiri", "Belakang", "3/4 blk kanan", "Profil kanan", "3/4 kanan", "Atas", "Bawah")
    ),
    DETAIL(
        "Wajah 6 + Body 4", "Fokus detail area", "character_sheet_detail",
        listOf("Mata & alis", "Bibir", "Rambut", "Wajah full", "Profil kiri", "Profil kanan", "Dada", "Tangan", "Pinggul", "Full body")
    )
}

/** 9 sudut kecil untuk layout HERO (selain tampilan utama depan). */
private val CS_HERO_SMALL = CS_VIEWS.drop(1)

/** Subjek prompt dari foto referensi / deskripsi. */
private fun csSubject(refCount: Int, description: String): String {
    val desc = description.trim().trimEnd('.')
    return if (refCount > 0) {
        val tags = (1..refCount).joinToString(" and ") { "@image$it" }
        "the character shown in $tags" + if (desc.isNotEmpty()) " ($desc)" else ""
    } else desc.ifEmpty { "an original character" }
}

private fun StringBuilder.csTail(style: CsStyle, extra: String) {
    append(style.prompt)
    val e = extra.trim()
    if (e.isNotEmpty()) append(" Additional details: ").append(e.trimEnd('.')).append('.')
}

/** Prompt sesuai layout terpilih. */
internal fun buildCharacterSheetPrompt(layout: CsLayout, refCount: Int, description: String, style: CsStyle, extra: String): String =
    when (layout) {
        CsLayout.TURNAROUND -> buildCharacterSheetPrompt(refCount, description, style, extra)
        CsLayout.HERO -> buildHeroSheetPrompt(refCount, description, style, extra)
        CsLayout.DETAIL -> buildDetailSheetPrompt(refCount, description, style, extra)
    }

/** Layout 1 tampilan full body besar + 9 tampilan kecil dalam satu gambar 16:9. */
internal fun buildHeroSheetPrompt(refCount: Int, description: String, style: CsStyle, extra: String): String {
    val subject = csSubject(refCount, description)
    val small = CS_HERO_SMALL.mapIndexed { i, v -> "${i + 2}. $v" }.joinToString(", ")
    return buildString {
        append("Character design reference sheet of $subject. ")
        append("Wide horizontal 16:9 landscape image. ")
        append("ONE single image with exactly 10 views of the same character on a ${style.background}: ")
        append("on the left side, ONE LARGE hero panel taking about 40 percent of the image width and the full image height, ")
        append("showing the character in a full-body front view from head to feet, standing in a confident neutral pose, labeled 1. ")
        append("On the right side, 9 SMALL panels arranged in a neat grid of 3 rows and 3 columns with equal spacing, ")
        append("each showing the whole body from head to feet, left to right and top to bottom: $small. ")
        append("Same neutral standing pose in the small views, arms relaxed slightly away from the body. ")
        append("Exactly the same character in all 10 views: identical outfit, colors, hairstyle, body proportions, accessories and details. ")
        append("Even lighting, clean thin gaps between panels, a small number label 1 to 10 for each view, no other text, no duplicated or missing views. ")
        csTail(style, extra)
    }
}

/** Layout 6 fokus detail kepala + 4 fokus area tubuh dalam satu gambar 16:9. */
internal fun buildDetailSheetPrompt(refCount: Int, description: String, style: CsStyle, extra: String): String {
    val subject = csSubject(refCount, description)
    val head = listOf(
        "extreme close-up of the eyes and eyebrows",
        "extreme close-up of the lips and mouth",
        "close-up of the hair and hairstyle seen from behind at a slight angle",
        "front head-and-shoulders portrait close-up",
        "left side profile head close-up",
        "right side profile head close-up"
    ).mapIndexed { i, v -> "${i + 1}. $v" }.joinToString(", ")
    val body = listOf(
        "close-up of the chest and upper torso area wearing the same outfit",
        "close-up of both hands and fingers",
        "close-up of the waist and hips area wearing the same outfit",
        "full-body front view from head to feet"
    ).mapIndexed { i, v -> "${i + 7}. $v" }.joinToString(", ")
    return buildString {
        append("Character detail reference sheet of $subject. ")
        append("Wide horizontal 16:9 landscape image. ")
        append("ONE single image containing exactly 10 panels of the same character on a ${style.background}, arranged in 2 rows: ")
        append("Top row: 6 equal square detail panels focused on the head, left to right: $head. ")
        append("Bottom row: 4 equal wider panels focused on the body, left to right: $body. ")
        append("Exactly the same character in every panel: identical skin tone, eye color, eyebrow shape, lip shape, hair color and hairstyle, outfit, colors and accessories. ")
        append("Fully clothed, tasteful and non-revealing, neutral relaxed expression and pose, sharp focus on the detail of each panel. ")
        append("Even lighting, clean thin gaps between panels, a small number label 1 to 10 for each panel, no other text, no duplicated or missing panels. ")
        csTail(style, extra)
    }
}

/** Susun prompt character sheet 10 sudut dalam SATU gambar (bukan 5+5). */
internal fun buildCharacterSheetPrompt(refCount: Int, description: String, style: CsStyle, extra: String): String {
    val subject = csSubject(refCount, description)
    val top = CS_VIEWS.take(5).mapIndexed { i, v -> "${i + 1}. $v" }.joinToString(", ")
    val bottom = CS_VIEWS.drop(5).mapIndexed { i, v -> "${i + 6}. $v" }.joinToString(", ")
    return buildString {
        append("Character turnaround reference sheet of $subject. ")
        append("Wide horizontal 16:9 landscape image. ")
        append("ONE single image containing exactly 10 full-body views of the same character, arranged in a neat grid of ")
        append("2 rows and 5 columns with equal spacing, on a ${style.background}. ")
        append("Top row, left to right: $top. ")
        append("Bottom row, left to right: $bottom. ")
        append("Same neutral standing pose in every view, arms relaxed slightly away from the body, the whole body visible from head to feet in each view. ")
        append("Exactly the same character in all 10 views: identical outfit, colors, hairstyle, body proportions, accessories and details. ")
        append("Consistent scale and height across all views, even lighting, a small number label 1 to 10 under each view, no other text, no duplicated or missing views. ")
        csTail(style, extra)
    }
}

private const val CS_MAX_REFS = 3
private val CS_MODELS = listOf("Nano banana pro", "Nano banana 2.1", "Nano banana 2 lite")

/**
 * Skill → Character Sheet 10 Sudut: foto referensi (opsional) + deskripsi →
 * prompt turnaround 10 sudut dalam satu gambar 16:9 → generate di Google Flow.
 */
@Composable
fun CharacterSheetScreen(
    padding: PaddingValues,
    onStartGoogleFlowGeneration: (String, String) -> Unit,
    hasActiveSubscription: Boolean,
    onRequireSubscription: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val accounts = rememberFlowAccounts(context)
    var slot by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(accounts) {
        if (slot == null || accounts.none { it.slot == slot }) slot = accounts.firstOrNull()?.slot
    }
    val refs = remember { mutableStateListOf<Uri>() }
    val refNames = remember { mutableStateListOf<String>() }
    val thumbs = remember { mutableStateMapOf<Uri, ImageBitmap>() }
    var description by remember { mutableStateOf("") }
    var extra by remember { mutableStateOf("") }
    var style by remember { mutableStateOf(CsStyle.REALISTIC) }
    var layout by remember { mutableStateOf(CsLayout.TURNAROUND) }
    var model by remember { mutableStateOf(CS_MODELS.first()) }
    var output by remember { mutableStateOf(1) }
    var accountMenu by remember { mutableStateOf(false) }
    // Tugas aktif untuk loading premium (dipulihkan saat halaman dibuka ulang).
    val savedTask = remember { CsActiveTask.load(context) }
    var activeTask by remember { mutableStateOf(savedTask?.first) }
    var activeStyle by remember { mutableStateOf(savedTask?.second.orEmpty()) }
    var activeAt by remember { mutableStateOf(savedTask?.third ?: 0L) }
    var loadingHidden by remember { mutableStateOf(false) }
    val genStatus by produceState<FlowGenerateStatusStore.Status?>(null) {
        while (true) {
            value = withContext(Dispatchers.IO) { FlowGenerateStatusStore.read(context) }
            delay(700L)
        }
    }
    LaunchedEffect(savedTask) {
        // Tugas lama yang sudah selesai > 30 menit lalu tidak ditampilkan lagi.
        if (savedTask != null && System.currentTimeMillis() - savedTask.third > 30 * 60_000L) {
            CsActiveTask.clear(context); activeTask = null
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            if (refs.size < CS_MAX_REFS && !refs.contains(uri)) {
                runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                refs.add(uri)
                refNames.add(evDisplayName(context, uri, "referensi.jpg"))
            }
        }
    }
    LaunchedEffect(refs.toList()) {
        refs.filter { it !in thumbs }.forEach { u ->
            withContext(Dispatchers.IO) { csThumb(context, u) }?.let { thumbs[u] = it.asImageBitmap() }
        }
    }

    val prompt = buildCharacterSheetPrompt(layout, refs.size, description, style, extra)
    val canGenerate = slot != null && (refs.isNotEmpty() || description.isNotBlank())

    fun generate() {
        if (!hasActiveSubscription) { onRequireSubscription(); return }
        val account = accounts.firstOrNull { it.slot == slot } ?: run {
            Toast.makeText(context, "Pilih akun Google Flow dulu.", Toast.LENGTH_SHORT).show(); return
        }
        val active = FlowGenerateStatusStore.read(context)?.takeIf { it.isActive() }
        if (active != null && active.slot == account.slot) {
            Toast.makeText(context, "Generate di akun ini masih berjalan. Tunggu hingga selesai atau batalkan dulu.", Toast.LENGTH_LONG).show()
            return
        }
        val newTaskId = java.util.UUID.randomUUID().toString()
        val task = JSONObject()
            .put("taskId", newTaskId)
            .put("type", "IMAGE")
            .put("motion", false)
            .put("motionAudio", "")
            .put("motionSafePrompt", "")
            .put("model", model)
            .put("ratio", "16:9")
            .put("output", output)
            .put("duration", "")
            .put("videoMode", "")
            .put("resolution", "")
            .put("credits", 0)
            .put("frameRoles", JSONArray())
            .put("prompt", prompt)
            .put("skill", layout.skill)
            .put("strictRatio", true)
            .put("account", account.email.ifBlank { "Akun #${account.slot + 1}" })
            .put("accountSlot", account.slot)
            .put("references", JSONArray(refs.map { it.toString() }))
            .put("referenceNames", JSONArray(refNames.toList()))
            .toString()
        onStartGoogleFlowGeneration("slot:${account.slot}", task)
        val taskLabel = "${layout.label} • ${style.label}"
        CsActiveTask.save(context, newTaskId, taskLabel)
        activeTask = newTaskId
        activeStyle = taskLabel
        activeAt = System.currentTimeMillis()
        loadingHidden = false
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
      Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(CsBg).padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Kembali", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text("Character Sheet", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("${layout.label} · 10 panel dalam 1 gambar 16:9 · Google Flow", color = CsMuted, fontSize = 9.sp)
                }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Akun
                CsSection("AKUN GOOGLE FLOW") {
                    if (accounts.isEmpty()) {
                        Text("Belum ada akun. Tambahkan akun Google Flow di menu Akun.", color = CsMuted, fontSize = 10.sp)
                    } else {
                        val cur = accounts.firstOrNull { it.slot == slot }
                        Box {
                            Row(
                                Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp)).background(CsPanelAlt)
                                    .clickable { accountMenu = true }.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        cur?.let { it.email.ifBlank { "Akun #${it.slot + 1} • belum login" } } ?: "Pilih akun",
                                        color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    if (cur != null && cur.credit.isNotBlank()) Text("Credit ${cur.credit}", color = CsGreen, fontSize = 8.sp, maxLines = 1)
                                }
                                Icon(Icons.Default.ArrowDropDown, null, tint = CsMuted, modifier = Modifier.size(20.dp))
                            }
                            DropdownMenu(
                                expanded = accountMenu,
                                onDismissRequest = { accountMenu = false },
                                modifier = Modifier.background(CsPanelAlt)
                            ) {
                                accounts.forEach { a ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(a.email.ifBlank { "Akun #${a.slot + 1} • belum login" }, color = if (a.slot == slot) CsAccent else Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (a.credit.isNotBlank()) Text("Credit ${a.credit}", color = CsMuted, fontSize = 8.sp)
                                            }
                                        },
                                        onClick = { slot = a.slot; accountMenu = false }
                                    )
                                }
                            }
                        }
                    }
                }

                // Referensi
                CsSection("FOTO KARAKTER (OPSIONAL, MAKS $CS_MAX_REFS)") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        refs.forEachIndexed { i, u ->
                            Box(Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                                thumbs[u]?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                                Box(
                                    Modifier.align(Alignment.BottomStart).padding(2.dp).clip(RoundedCornerShape(4.dp))
                                        .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 3.dp)
                                ) { Text("@image${i + 1}", color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.Bold) }
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(2.dp).size(18.dp).clip(RoundedCornerShape(9.dp))
                                        .background(Color.Black.copy(alpha = 0.7f)).clickable {
                                            refs.removeAt(i); refNames.removeAt(i); thumbs.remove(u)
                                        },
                                    contentAlignment = Alignment.Center
                                ) { Icon(Icons.Default.Close, "Hapus", tint = Color.White, modifier = Modifier.size(12.dp)) }
                            }
                        }
                        if (refs.size < CS_MAX_REFS) {
                            Box(
                                Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(CsPanelAlt)
                                    .border(1.dp, CsMuted.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                    .clickable { picker.launch(arrayOf("image/*")) },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.Add, null, tint = CsMuted, modifier = Modifier.size(18.dp))
                                    Text("Foto", color = CsMuted, fontSize = 9.sp)
                                }
                            }
                        }
                    }
                    Text(
                        if (refs.isEmpty()) "Tanpa foto, karakter dibuat dari deskripsi." else "Karakter di foto dijadikan acuan untuk ke-10 panel.",
                        color = CsMuted, fontSize = 9.sp
                    )
                }

                // Deskripsi
                CsSection(if (refs.isEmpty()) "DESKRIPSI KARAKTER (WAJIB)" else "DESKRIPSI KARAKTER (OPSIONAL)") {
                    CsField(description, { description = it.take(600) }, "Contoh: wanita muda, rambut hitam sebahu, jaket kulit merah, celana jeans, sepatu boots", 3)
                    Text("Tambahan (opsional)", color = CsMuted, fontSize = 10.sp)
                    CsField(extra, { extra = it.take(300) }, "Contoh: membawa ransel, ekspresi tersenyum", 2)
                }

                // Jenis sheet
                CsSection("JENIS SHEET") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CsLayout.entries.forEach { l ->
                            Surface(
                                onClick = { layout = l },
                                color = if (layout == l) CsAccent else CsPanelAlt,
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.weight(1f).height(78.dp)
                            ) {
                                Column(
                                    Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    CsLayoutPreview(l, if (layout == l) Color.White else CsMuted)
                                    Spacer(Modifier.height(4.dp))
                                    Text(l.label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(l.desc, color = Color.White.copy(alpha = 0.75f), fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Text(
                        layout.panels.mapIndexed { i, p -> "${i + 1}. $p" }.joinToString(" · "),
                        color = CsMuted, fontSize = 8.sp, lineHeight = 11.sp
                    )
                }

                // Gaya
                CsSection("GAYA") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CsStyle.entries.forEach { s ->
                            Surface(
                                onClick = { style = s },
                                color = if (style == s) CsAccent else CsPanelAlt,
                                shape = RoundedCornerShape(9.dp),
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(s.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(s.desc, color = Color.White.copy(alpha = 0.75f), fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }

                // Model & output
                CsSection("MODEL & JUMLAH") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CS_MODELS.forEach { m -> CsChip(m, model == m) { model = m } }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Output", color = CsMuted, fontSize = 10.sp)
                        (1..4).forEach { n -> CsChip("$n", output == n) { output = n } }
                    }
                    Text("Nano banana pro disarankan agar 10 panel tersusun rapi & konsisten.", color = CsMuted, fontSize = 9.sp)
                }

                Spacer(Modifier.height(6.dp))
            }

            Column(Modifier.fillMaxWidth().background(CsPanel).padding(horizontal = 12.dp, vertical = 8.dp)) {
                val miniTask = activeTask
                if (miniTask != null && loadingHidden) {
                    CharacterSheetMiniProgress(genStatus, miniTask) { loadingHidden = false }
                    Spacer(Modifier.height(6.dp))
                }
                if (!canGenerate) {
                    Text(
                        if (slot == null) "Tambahkan / pilih akun Google Flow." else "Tambahkan foto karakter atau isi deskripsi.",
                        color = CsMuted, fontSize = 9.sp, modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                Surface(
                    onClick = { generate() }, enabled = canGenerate,
                    color = if (canGenerate) CsAccent else CsAccent.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier.fillMaxWidth().height(40.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("GENERATE · ${layout.label.uppercase()} · ${style.label.uppercase()}", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        val overlayTask = activeTask
        if (overlayTask != null && !loadingHidden) {
            CharacterSheetLoadingOverlay(
                padding = padding,
                taskId = overlayTask,
                styleLabel = activeStyle.ifBlank { style.label },
                startedAt = activeAt,
                status = genStatus,
                onCancel = { FlowGenerateStatusStore.requestCancel(context, overlayTask) },
                onHide = { loadingHidden = true },
                onClose = { CsActiveTask.clear(context); activeTask = null; loadingHidden = false }
            )
        }
      }
    }
}

private fun csThumb(context: android.content.Context, uri: Uri): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 160 && bounds.outHeight / (sample * 2) >= 160) sample *= 2
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}.getOrNull()

@Composable
private fun CsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CsPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = CsMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
        content()
    }
}

@Composable
private fun CsChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) CsAccent else CsPanelAlt, shape = RoundedCornerShape(8.dp), modifier = Modifier.height(26.dp)) {
        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
    }
}

@Composable
private fun CsField(value: String, onChange: (String) -> Unit, placeholder: String, lines: Int) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CsPanelAlt).padding(horizontal = 9.dp, vertical = 7.dp)
    ) {
        if (value.isEmpty()) Text(placeholder, color = CsMuted, fontSize = 11.sp, lineHeight = 14.sp)
        BasicTextField(
            value = value, onValueChange = onChange,
            minLines = lines, maxLines = lines + 3,
            textStyle = TextStyle(color = Color.White, fontSize = 11.sp, lineHeight = 14.sp),
            cursorBrush = SolidColor(CsAccent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Miniatur tata letak 16:9 untuk tombol pilihan jenis sheet. */
@Composable
private fun CsLayoutPreview(layout: CsLayout, tint: Color) {
    val cell = tint.copy(alpha = 0.55f)
    val gap = 1.5.dp
    Box(
        Modifier.width(48.dp).height(27.dp).clip(RoundedCornerShape(3.dp))
            .border(1.dp, tint.copy(alpha = 0.7f), RoundedCornerShape(3.dp)).padding(2.dp)
    ) {
        when (layout) {
            CsLayout.TURNAROUND -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(2) {
                    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(5) { Box(Modifier.weight(1f).fillMaxHeight().background(cell, RoundedCornerShape(1.dp))) }
                    }
                }
            }
            CsLayout.HERO -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Box(Modifier.weight(0.4f).fillMaxHeight().background(tint.copy(alpha = 0.85f), RoundedCornerShape(1.dp)))
                Column(Modifier.weight(0.6f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(3) {
                        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            repeat(3) { Box(Modifier.weight(1f).fillMaxHeight().background(cell, RoundedCornerShape(1.dp))) }
                        }
                    }
                }
            }
            CsLayout.DETAIL -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(6) { Box(Modifier.weight(1f).fillMaxHeight().background(tint.copy(alpha = 0.8f), RoundedCornerShape(1.dp))) }
                }
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(4) { Box(Modifier.weight(1f).fillMaxHeight().background(cell, RoundedCornerShape(1.dp))) }
                }
            }
        }
    }
}
