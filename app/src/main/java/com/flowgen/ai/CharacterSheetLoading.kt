package com.flowgen.ai

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.exp

private val LdBg = Color(0xFF07070A)
private val LdPanel = Color(0xFF141419)
private val LdRed = Color(0xFFFF3038)
private val LdOrange = Color(0xFFFF8A3D)
private val LdPink = Color(0xFFFF2E93)
private val LdGold = Color(0xFFFFD27A)
private val LdGreen = Color(0xFF39FF88)
private val LdMuted = Color(0xFF9A9AA4)

/** Tugas Character Sheet aktif — disimpan agar progres tetap tampil saat halaman dibuka ulang. */
internal object CsActiveTask {
    private const val PREFS = "cs_skill_task"
    fun save(context: Context, taskId: String, style: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("task", taskId).putString("style", style)
            .putLong("at", System.currentTimeMillis()).apply()
    }
    fun load(context: Context): Triple<String, String, Long>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = p.getString("task", null) ?: return null
        return Triple(id, p.getString("style", "").orEmpty(), p.getLong("at", 0L))
    }
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

/** Tahap + rentang progres (awal, akhir) tiap tahap. */
private val CS_PHASES = listOf(
    Triple("Siapkan", 0.02f, 0.12f),
    Triple("Upload foto", 0.12f, 0.30f),
    Triple("Atur 16:9", 0.30f, 0.40f),
    Triple("Generate", 0.40f, 0.88f),
    Triple("Simpan", 0.88f, 0.99f)
)

private fun csPhaseOf(s: FlowGenerateStatusStore.Status): Int {
    val t = s.title.lowercase()
    return when {
        listOf("unduh", "hasil tersimpan", "membuka hasil", "menyimpan", "menu hasil", "tugas selesai").any { t.contains(it) } -> 4
        listOf("generate", "validasi", "memvalidasi").any { t.contains(it) } -> 3
        listOf("parameter", "setelan", "rasio", "menutup menu", "mode frames").any { t.contains(it) } -> 2
        listOf("referensi", "unggah", "upload", "pemilih file", "persetujuan", "opsi upload", "tombol + ").any { t.contains(it) } -> 1
        else -> 0
    }
}

private fun csFlowPercent(s: FlowGenerateStatusStore.Status): Int? =
    Regex("sedang dibuat (\\d{1,3})%").find(s.detail)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 100)

/**
 * Loading premium Character Sheet: cincin progres bergradien + kilau berputar,
 * grid 10 sudut (2×5) yang menyala satu per satu mengikuti progres, langkah
 * tahapan, status langsung dari Google Flow, waktu berjalan, BATAL / sembunyikan.
 */
@Composable
internal fun CharacterSheetLoadingOverlay(
    padding: PaddingValues,
    taskId: String,
    styleLabel: String,
    startedAt: Long,
    status: FlowGenerateStatusStore.Status?,
    onCancel: () -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit
) {
    val mine = status?.takeIf { it.taskId == taskId }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(250L) } }

    val finished = mine != null && !mine.running
    val stale = mine != null && mine.running && !mine.isActive(now)
    val neverStarted = mine == null && now - startedAt > 120_000L
    val success = mine?.state == "success"
    val failed = (finished && !success) || stale || neverStarted

    // Progres monoton: tahap → rentang; di dalam tahap merayap (eksponensial)
    // atau memakai persen asli Google Flow saat generate berjalan.
    var phase by remember(taskId) { mutableStateOf(0) }
    var phaseAt by remember(taskId) { mutableLongStateOf(startedAt) }
    var best by remember(taskId) { mutableFloatStateOf(0.02f) }
    val newPhase = mine?.let { csPhaseOf(it) } ?: 0
    if (newPhase > phase) { phase = newPhase; phaseAt = now }
    val (_, lo, hi) = CS_PHASES[phase]
    val pct = mine?.let { csFlowPercent(it) }
    val target = when {
        success -> 1f
        phase == 3 && pct != null -> lo + (hi - lo) * (pct / 100f)
        else -> {
            val tau = if (phase == 3) 55_000f else 22_000f
            lo + (hi - lo) * 0.9f * (1f - exp(-(now - phaseAt).coerceAtLeast(0L) / tau))
        }
    }
    if (target > best) best = target
    val progress by animateFloatAsState(best, tween(650, easing = FastOutSlowInEasing), label = "csProgress")

    val inf = rememberInfiniteTransition(label = "csLoad")
    val spin by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(2200, easing = LinearEasing)), label = "spin")
    val spinSlow by inf.animateFloat(360f, 0f, infiniteRepeatable(tween(5200, easing = LinearEasing)), label = "spinSlow")
    val pulse by inf.animateFloat(0.55f, 1f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
    val shimmer by inf.animateFloat(-0.6f, 1.6f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "shimmer")

    BackHandler { if (finished || failed) onClose() else onHide() }

    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(LdBg.copy(alpha = 0.97f), Color(0xFF0E0A12).copy(alpha = 0.98f))))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(padding)
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("CHARACTER SHEET", color = LdGold, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text("10 sudut • $styleLabel • 16:9", color = LdMuted, fontSize = 10.sp)
                }
                val el = ((if (finished) (mine?.updatedAt ?: now) else now) - (mine?.startedAt ?: startedAt)).coerceAtLeast(0L) / 1000L
                Surface(color = LdPanel, shape = RoundedCornerShape(50), border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))) {
                    Text(
                        "%d:%02d".format(el / 60, el % 60),
                        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.weight(0.6f))

            // Cincin progres
            Box(Modifier.size(210.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 11.dp.toPx()
                    val r = size.minDimension / 2f - stroke * 2.2f
                    val glowCol = when { success -> LdGreen; failed -> LdRed; else -> LdPink }
                    drawCircle(
                        Brush.radialGradient(listOf(glowCol.copy(alpha = 0.30f * pulse), Color.Transparent), center, size.minDimension / 2f),
                        radius = size.minDimension / 2f
                    )
                    drawCircle(Color.White.copy(alpha = 0.06f), radius = r, style = Stroke(stroke))
                    val tl = Offset(center.x - r, center.y - r)
                    val sz = Size(r * 2, r * 2)
                    rotate(-90f) {
                        drawArc(
                            brush = if (success) Brush.sweepGradient(listOf(LdGreen, Color(0xFF7CFFC0), LdGreen))
                            else Brush.sweepGradient(listOf(LdOrange, LdRed, LdPink, LdGold, LdOrange)),
                            startAngle = 0f, sweepAngle = 360f * progress.coerceIn(0.01f, 1f), useCenter = false,
                            topLeft = tl, size = sz, style = Stroke(stroke, cap = StrokeCap.Round)
                        )
                    }
                    if (!finished && !failed) {
                        val r2 = r + stroke * 1.35f
                        rotate(spin) {
                            drawArc(
                                brush = Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.85f))),
                                startAngle = 0f, sweepAngle = 70f, useCenter = false,
                                topLeft = Offset(center.x - r2, center.y - r2), size = Size(r2 * 2, r2 * 2),
                                style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                        val r3 = r - stroke * 1.4f
                        rotate(spinSlow) {
                            for (k in 0 until 3) {
                                drawArc(
                                    color = LdGold.copy(alpha = 0.35f), startAngle = k * 120f, sweepAngle = 38f, useCenter = false,
                                    topLeft = Offset(center.x - r3, center.y - r3), size = Size(r3 * 2, r3 * 2),
                                    style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                        }
                    }
                }
                when {
                    success -> Icon(Icons.Default.CheckCircle, null, tint = LdGreen, modifier = Modifier.size((64f * (0.92f + 0.08f * pulse)).dp))
                    failed -> Icon(Icons.Default.ErrorOutline, null, tint = LdRed, modifier = Modifier.size(60.dp))
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${(progress * 100).toInt().coerceIn(1, 99)}%", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black)
                        Text(CS_PHASES[phase].first.uppercase(), color = LdGold, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Grid 10 sudut yang menyala mengikuti progres
            val lit = if (success) 10 else (progress * 10f).toInt().coerceIn(0, 10)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(LdPanel)
                    .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(0, 5).forEach { start ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (start until start + 5).forEach { i ->
                            val on = i < lit
                            val active = i == lit && !finished && !failed
                            Box(
                                Modifier.weight(1f).aspectRatio(0.62f).clip(RoundedCornerShape(7.dp))
                                    .background(
                                        when {
                                            on -> Brush.verticalGradient(listOf(LdRed.copy(alpha = 0.85f), LdPink.copy(alpha = 0.65f)))
                                            active -> Brush.linearGradient(
                                                listOf(Color.White.copy(alpha = 0.04f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.04f)),
                                                start = Offset(shimmer * 160f, 0f), end = Offset(shimmer * 160f + 90f, 160f)
                                            )
                                            else -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.05f), Color.White.copy(alpha = 0.03f)))
                                        }
                                    )
                                    .border(1.dp, if (active) LdGold.copy(alpha = 0.6f * pulse) else Color.Transparent, RoundedCornerShape(7.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "${i + 1}", color = if (on) Color.White else LdMuted.copy(alpha = 0.6f),
                                    fontSize = 11.sp, fontWeight = FontWeight.Black,
                                    modifier = Modifier.alpha(if (active) pulse else 1f)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Langkah
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CS_PHASES.forEachIndexed { i, ph ->
                    val done = success || i < phase
                    val cur = i == phase && !success && !failed
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(20.dp).clip(CircleShape)
                                .background(
                                    when {
                                        done -> LdGreen
                                        cur -> LdRed.copy(alpha = 0.25f + 0.35f * pulse)
                                        else -> Color.White.copy(alpha = 0.07f)
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (done) Icon(Icons.Default.Check, null, tint = Color.Black, modifier = Modifier.size(13.dp))
                            else Text("${i + 1}", color = if (cur) Color.White else LdMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            ph.first, color = if (done || cur) Color.White else LdMuted, fontSize = 8.sp,
                            fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal, maxLines = 1, textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Status langsung
            val headline = when {
                success -> "Character sheet selesai!"
                neverStarted -> "Proses belum dimulai"
                stale -> "Proses berhenti"
                finished && mine?.state == "cancelled" -> "Dibatalkan"
                finished -> "Generate gagal"
                mine == null -> "Memulai Google Flow…"
                else -> mine.title
            }
            val sub = when {
                success -> (if ((mine?.results ?: 0) > 0) "${mine!!.results} hasil" else "Hasil") + " tersimpan di History."
                neverStarted -> "Browser Google Flow tidak merespons. Coba generate lagi."
                stale -> "Proses Google Flow tidak memperbarui status. Coba generate lagi."
                finished -> mine?.title?.takeIf { it.isNotBlank() && it != headline } ?: mine?.detail.orEmpty()
                mine == null -> "Menyiapkan akun & project…"
                else -> mine.detail
            }
            Text(
                headline, color = when { success -> LdGreen; failed -> LdRed; else -> Color.White },
                fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(sub, color = LdMuted, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 13.sp)
            }

            Spacer(Modifier.weight(1f))

            // Tombol
            if (finished || failed) {
                CsLdButton("TUTUP", if (success) LdGreen else LdRed, if (success) Color.Black else Color.White, Modifier.fillMaxWidth(), onClose)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CsLdButton("SEMBUNYIKAN", LdPanel, Color.White, Modifier.weight(1f), onHide)
                    CsLdButton("BATAL", LdRed.copy(alpha = 0.18f), LdRed, Modifier.weight(1f), onCancel)
                }
                Spacer(Modifier.height(6.dp))
                Text("Proses tetap berjalan di balik layar bila disembunyikan.", color = LdMuted.copy(alpha = 0.7f), fontSize = 8.sp)
            }
        }
    }
}

@Composable
private fun CsLdButton(label: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, color = bg, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), modifier = modifier.height(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        }
    }
}

/** Bilah mini saat loading disembunyikan — ketuk untuk membuka lagi. */
@Composable
internal fun CharacterSheetMiniProgress(status: FlowGenerateStatusStore.Status?, taskId: String, onOpen: () -> Unit) {
    val mine = status?.takeIf { it.taskId == taskId }
    val inf = rememberInfiniteTransition(label = "csMini")
    val shimmer by inf.animateFloat(-0.3f, 1.3f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "miniSh")
    val done = mine != null && !mine.running
    Surface(
        onClick = onOpen, color = Color(0xFF16101A), shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, (if (mine?.state == "success") LdGreen else LdPink).copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        mine?.state == "success" -> "Character sheet selesai ✓"
                        done -> "Character sheet berhenti"
                        else -> "Membuat character sheet…"
                    },
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                )
                Text("BUKA", color = LdGold, fontSize = 10.sp, fontWeight = FontWeight.Black)
            }
            Text(mine?.title ?: "Memulai Google Flow…", color = LdMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.07f))) {
                if (!done) {
                    Box(
                        Modifier.fillMaxWidth().height(3.dp).background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, LdRed, LdPink, Color.Transparent),
                                startX = shimmer * 900f - 300f, endX = shimmer * 900f + 300f
                            )
                        )
                    )
                } else {
                    Box(Modifier.fillMaxWidth().height(3.dp).background(if (mine?.state == "success") LdGreen else LdRed))
                }
            }
        }
    }
}
