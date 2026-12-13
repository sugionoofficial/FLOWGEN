package com.flowgen.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.auth.AuthRepository
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// ── Bulk Flow Studio — palette (mirrors the app's dark theme) ───────────────────
private val BulkBg = Color(0xFF09090B)
private val BulkPanel = Color(0xFF17171C)
private val BulkPanelAlt = Color(0xFF222229)
private val BulkAccent = Color(0xFFFF3038)
private val BulkMuted = Color(0xFF96969F)
private val BulkOk = Color(0xFF3CE08A)
private val BulkBad = Color(0xFFFF7779)

enum class BulkFlowType { IMAGE, VIDEO }

/** One row in the bulk-generate list. */
data class BulkFlowItem(
    val id: String = UUID.randomUUID().toString(),
    val type: BulkFlowType = BulkFlowType.IMAGE,
    val model: String = if (type == BulkFlowType.VIDEO) FlowVideoParams.DEFAULT_MODEL else BULK_IMAGE_MODELS.first(),
    val ratio: String = "9:16",
    val output: Int = 1,
    /**
     * Jumlah output custom untuk Turbo Bulk (tak terbatas). Kosong → pakai
     * [output] (hasil parse chip). Bila diisi, nilainya dipakai sebagai
     * jumlah gambar per item.
     */
    val customOutput: String = "",
    val prompt: String = "",
    val references: List<Uri> = emptyList(),
    val referenceNames: List<String> = emptyList(),
    /** Video: Material (Ingredients) atau Frame awal–akhir (Frames). */
    val videoMode: FlowVideoMode = FlowVideoMode.INGREDIENTS,
    /** Video: resolusi (khusus Omni; Veo kosong). */
    val resolution: String = FlowVideoParams.DEFAULT_RESOLUTION,
    /** Video: durasi detik (Omni 6/10, Veo 8). */
    val duration: Int = FlowVideoParams.defaultDuration(FlowVideoParams.DEFAULT_MODEL)
)

/** Resolusi video valid untuk model item (kosong untuk Veo). */
fun BulkFlowItem.videoResolution(): String = FlowVideoParams.normalizeResolution(model, resolution)

/** Durasi video valid untuk model item. */
fun BulkFlowItem.videoDuration(): Int = FlowVideoParams.normalizeDuration(model, duration)

/** Credit per 1 video untuk parameter item. */
fun BulkFlowItem.videoCreditEach(): Int = FlowVideoParams.creditPerOutput(model, videoResolution(), videoDuration())

/** Resolved output count per item: custom input if valid, else chip value. */
fun BulkFlowItem.resolvedOutput(): Int {
    if (customOutput.isNotBlank()) {
        customOutput.trim().toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    }
    return output.coerceAtLeast(1)
}

enum class BulkFlowStatus { IDLE, RUNNING, DONE, CANCELLED }

/** Jumlah gambar per panggil Google Flow (UI Flow hanya mendukung x1–x4). */
private const val BULK_BATCH_SIZE = 4

/**
 * Satu batch generate: [index] urutan global hasil, [item] sumber item, dan
 * [output] jumlah gambar per panggil (maks [BULK_BATCH_SIZE]). Agar target
 * besar (mis. 40) tercapai, satu item dipecah jadi beberapa batch yang dijalankan
 * berulang sampai kumulatifnya memenuhi target.
 */
data class BulkBatch(val index: Int, val item: BulkFlowItem, val output: Int, val slot: Int = -1)

/** Model / ratio option sets — mirrors the single-generate Google Flow screen. */
private val BULK_IMAGE_MODELS = listOf("Nano banana 2.1", "Nano banana 2 lite", "Nano banana pro")
private val BULK_VIDEO_MODELS = FlowVideoParams.MODELS
private val BULK_IMAGE_RATIOS = listOf("16:9", "4:3", "1:1", "3:4", "9:16")
private val BULK_VIDEO_RATIOS = listOf("16:9", "9:16")

/**
 * Menentukan batas maksimal akun Google Flow yang bisa dipakai bulk sesuai paket
 * langganan user. Karena kolom `features` pada subscription_plans belum terisi
 * secara default, kita pakai pemetaan berjenjang berdasarkan kode/nama paket.
 * Pemetaan ini bisa dipindah ke data-driven (features.max_bulk_accounts) nanti.
 */
object BulkFlowConfig {
    const val MAX_SLOTS = GoogleFlowAccountStore.MAX_ACCOUNTS

    /**
     * Maks akun Google Flow untuk bulk sesuai paket langganan
     * (Premium 10, Pertamax 20, Turbo tanpa batas). Lihat [FlowPlanLimits].
     */
    fun maxAccounts(planCode: String?, planName: String?, maxBulkAccounts: Int? = null): Int =
        FlowPlanLimits.maxAccounts(FlowPlanLimits.tier(planCode, planName), maxBulkAccounts)

    /**
     * Batas maksimal OUTPUT per tugas bulk. null = tanpa batas (Turbo image).
     * - Image: maks akun paket × 4 (Premium 40, Pertamax 80, Turbo tanpa batas).
     * - Video: akun terpilih (credit ≥ 50) × video per akun menurut model
     *   (Omni 1.2 flash ×2, Veo ×5).
     */
    fun maxOutput(
        tier: FlowPlanTier, planMaxAccounts: Int, type: BulkFlowType, model: String,
        selectedCredits: List<Int>, creditPerVideo: Int
    ): Int? =
        when {
            tier == FlowPlanTier.NONE -> 0
            type == BulkFlowType.IMAGE ->
                if (FlowPlanLimits.isUnlimited(tier)) null else planMaxAccounts * FlowPlanLimits.IMAGES_PER_ACCOUNT
            // Video: per akun = min(jatah paket per model, credit akun ÷ credit per video).
            else -> selectedCredits.sumOf { FlowPlanLimits.videosPerAccount(model, it, creditPerVideo) }
        }

    /** Maks browser akun paralel menurut RAM perangkat (≈1,25 browser per GB). */
    fun parallelLimit(context: Context): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val gb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
        return (gb * 1.25).toInt().coerceIn(3, 20)
    }

    /** Activity kelas browser untuk slot tertentu (setiap slot di process terpisah). */
    fun browserActivityClass(slot: Int): Class<*> = FlowSlots.browserActivity(slot)
}

/** Hasil satu batch: [index] urutan global, [slot] akun, [urls] tautan hasil. */
data class BulkBatchResult(
    val index: Int,
    val success: Boolean,
    val slot: Int,
    val urls: List<String>
)

/**
 * Singleton controller untuk menjalankan bulk secara batch dan multi-akun.
 *
 * Satu item dengan target besar (mis. 40) dipecah jadi beberapa [BulkBatch]
 * (masing-masing hingga [BULK_BATCH_SIZE] gambar — batas UI Google Flow). Batch
 * didistribusikan round-robin ke akun slot yang dipilih; tiap slot menjalankan
 * batch-nya berurutan sehingga beberapa akun berjalan **paralel**. Hasil setiap
 * batch dikumpulkan berdasarkan [BulkBatch.index] agar daftar hasil tetap
 * berurutan meski selesai tidak berurutan waktunya. State disimpan di sini agar
 * tetap utuh meskipun studio di-recompose (misal proses direstart).
 */
object BulkFlowController {
    val batches: androidx.compose.runtime.MutableState<List<BulkBatch>> =
        mutableStateOf(emptyList())
    val slots: androidx.compose.runtime.MutableState<List<Int>> = mutableStateOf(emptyList())
    val status: androidx.compose.runtime.MutableState<BulkFlowStatus> =
        mutableStateOf(BulkFlowStatus.IDLE)
    /** Jumlah gambar target seluruh item (kumulatif). */
    val totalTarget: androidx.compose.runtime.MutableState<Int> = mutableStateOf(0)
    /** Jumlah gambar yang sudah selesai (kumulatif). */
    val doneImages: androidx.compose.runtime.MutableState<Int> = mutableStateOf(0)
    val results = mutableStateListOf<BulkBatchResult>()
    /** Slot yang saat ini memiliki activity browser berjalan. */
    val inFlightSlots: androidx.compose.runtime.MutableState<Set<Int>> = mutableStateOf(emptySet())

    /** Slot -> daftar indeks batch yang harus dijalankan (urut). */
    private val slotQueues = mutableMapOf<Int, MutableList<Int>>()
    /** Slot -> posisi berikutnya di slotQueues. */
    private val slotCursor = mutableMapOf<Int, Int>()
    /**
     * Slot -> indeks batch yang sudah dikirim ke browser slot tersebut tetapi
     * belum dilaporkan. Satu browser per akun mengerjakan SEMUA jatah batch-nya
     * berurutan tanpa ditutup-buka ulang; slot baru bebas saat semuanya selesai.
     */
    private val slotPending = mutableMapOf<Int, MutableSet<Int>>()

    private var launcher: ((List<BulkBatch>, Int) -> Unit)? = null

    /** ID tugas bulk berjalan = id baris induk di History. */
    var bulkId: String = ""
        private set

    /** Studio mengikat launcher (membuat Intent + startActivityForResult) ke controller. */
    fun bindLauncher(l: ((List<BulkBatch>, Int) -> Unit)?) {
        launcher = l
        // Batch yang tertunda saat layar Bulk Flow sempat ditinggalkan
        // diluncurkan lagi begitu launcher tersedia.
        if (l != null && status.value == BulkFlowStatus.RUNNING) {
            for (slot in slots.value) launchForSlot(slot)
        }
    }

    /** Receiver hasil batch didaftarkan sekali per proses (applicationContext). */
    private var resultReceiverRegistered = false

    /**
     * Terima hasil batch langsung dari proses browser tiap akun (broadcast),
     * agar setiap akun segera lanjut ke batch berikutnya secara paralel tanpa
     * menunggu akun lain selesai (activity result ditahan Android sampai layar
     * FLOWGEN aktif kembali).
     */
    fun ensureResultReceiver(context: Context) {
        if (resultReceiverRegistered) return
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                intent ?: return
                onBrowserReturned(
                    intent.getIntExtra(GoogleFlowBrowserActivity.EXTRA_BATCH_INDEX, -1),
                    intent.getBooleanExtra(GoogleFlowBrowserActivity.EXTRA_BULK_SUCCESS, false),
                    intent.getStringArrayListExtra(GoogleFlowBrowserActivity.EXTRA_RESULT_URLS) ?: emptyList()
                )
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                context.applicationContext, receiver,
                android.content.IntentFilter(GoogleFlowBrowserActivity.ACTION_BULK_RESULT),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            resultReceiverRegistered = true
        }
    }

    val isRunning: Boolean get() = status.value == BulkFlowStatus.RUNNING

    /**
     * Pecah target jadi batch (maks [BULK_BATCH_SIZE] per generate) dengan slot
     * akun eksplisit.
     * - IMAGE: batch x4 dibagi round-robin ke akun terpilih.
     * - VIDEO: target dibagi rata per akun dan tiap akun maks
     *   [FlowPlanLimits.videosPerAccount] video (sesuai syarat credit 50),
     *   lalu jatah tiap akun dipecah jadi batch maks x4.
     */
    private fun buildBatches(items: List<BulkFlowItem>, slotList: List<Int>, slotCredits: Map<Int, Int> = emptyMap()): List<BulkBatch> {
        val list = ArrayList<BulkBatch>()
        if (slotList.isEmpty()) return list
        var idx = 0
        for (item in items) {
            val target = item.resolvedOutput()
            if (item.type == BulkFlowType.VIDEO) {
                // Jatah tiap akun = min(jatah paket per model, credit akun ÷ credit per video).
                val cost = item.videoCreditEach()
                val caps = slotList.associateWith { slot ->
                    FlowPlanLimits.videosPerAccount(item.model, slotCredits[slot] ?: -1, cost)
                }
                // Bagi rata (round-robin) tanpa melebihi jatah tiap akun.
                val alloc = slotList.associateWith { 0 }.toMutableMap()
                var toAssign = target.coerceAtMost(caps.values.sum())
                while (toAssign > 0) {
                    var progressed = false
                    for (slot in slotList) {
                        if (toAssign <= 0) break
                        if ((alloc[slot] ?: 0) < (caps[slot] ?: 0)) {
                            alloc[slot] = (alloc[slot] ?: 0) + 1
                            toAssign -= 1
                            progressed = true
                        }
                    }
                    if (!progressed) break
                }
                // Alokasi per slot, lalu susun batch berselang-seling antar akun
                // agar semua akun mulai bersamaan.
                val remaining = slotList.map { slot -> slot to (alloc[slot] ?: 0) }
                    .filter { it.second > 0 }.toMutableList()
                while (remaining.isNotEmpty()) {
                    val iterator = remaining.listIterator()
                    while (iterator.hasNext()) {
                        val (slot, left) = iterator.next()
                        val count = minOf(BULK_BATCH_SIZE, left)
                        list.add(BulkBatch(idx, item, count, slot))
                        idx += 1
                        if (left - count > 0) iterator.set(slot to (left - count)) else iterator.remove()
                    }
                }
            } else {
                var remaining = target
                var n = 0
                while (remaining > 0) {
                    val count = minOf(BULK_BATCH_SIZE, remaining)
                    list.add(BulkBatch(idx, item, count, slotList[n % slotList.size]))
                    idx += 1
                    n += 1
                    remaining -= count
                }
            }
        }
        return list
    }

    /** Slot akun untuk batch ke-[index]. */
    private fun slotFor(index: Int): Int {
        batches.value.getOrNull(index)?.slot?.takeIf { it >= 0 }?.let { return it }
        val s = slots.value
        return if (s.isEmpty()) 0 else s[index % s.size]
    }

    /**
     * Maks browser akun yang berjalan bersamaan. Semua akun terpilih tetap
     * dipakai; bila melebihi kapasitas RAM perangkat, sisanya mulai otomatis
     * begitu ada akun yang selesai (mencegah Android mematikan browser).
     */
    var maxParallel: Int = Int.MAX_VALUE
        private set

    fun start(newItems: List<BulkFlowItem>, newSlots: List<Int>, parallelLimit: Int = Int.MAX_VALUE, slotCredits: Map<Int, Int> = emptyMap()) {
        if (status.value == BulkFlowStatus.RUNNING) return
        val prepared = newItems.filter { it.prompt.isNotBlank() }
        if (prepared.isEmpty() || newSlots.isEmpty()) return
        maxParallel = parallelLimit.coerceAtLeast(1)
        bulkId = UUID.randomUUID().toString()
        val all = buildBatches(prepared, newSlots, slotCredits)
        batches.value = all
        slots.value = newSlots.toList()
        totalTarget.value = all.sumOf { it.output }
        doneImages.value = 0
        results.clear()
        inFlightSlots.value = emptySet()
        slotQueues.clear()
        slotCursor.clear()
        slotPending.clear()
        // Antrian per slot sesuai slot eksplisit tiap batch.
        for ((i, batch) in all.withIndex()) {
            val slot = if (batch.slot >= 0) batch.slot else newSlots[i % newSlots.size]
            slotQueues.getOrPut(slot) { mutableListOf() }.add(i)
        }
        for (slot in newSlots) slotCursor[slot] = 0
        status.value = BulkFlowStatus.RUNNING
        // Satu blok History untuk seluruh tugas bulk.
        BulkHistory.createParent(prepared.first(), bulkId, totalTarget.value, all.size, newSlots)
        // Luncurkan batch pertama tiap slot secara paralel.
        for (slot in newSlots) launchForSlot(slot)
    }

    /** Luncurkan batch berikutnya untuk [slot] jika ada dan slot sedang bebas. */
    private fun launchForSlot(slot: Int) {
        if (status.value != BulkFlowStatus.RUNNING) return
        if (inFlightSlots.value.contains(slot)) return
        if (inFlightSlots.value.size >= maxParallel) return
        val queue = slotQueues[slot] ?: return
        val pos = slotCursor[slot] ?: 0
        if (pos >= queue.size) return
        val l = launcher ?: return
        // Kirim seluruh sisa jatah batch akun ini ke SATU browser: browser tetap
        // terbuka dan langsung lanjut ke batch berikutnya (tanpa membuka proses,
        // activity, dan WebView baru untuk tiap 4 gambar).
        val chunk = queue.subList(pos, queue.size).mapNotNull { batches.value.getOrNull(it) }
        if (chunk.isEmpty()) return
        slotCursor[slot] = queue.size
        slotPending[slot] = chunk.map { it.index }.toMutableSet()
        inFlightSlots.value = inFlightSlots.value + slot
        l.invoke(chunk, slot)
    }

    /** Dipanggil saat browser activity kembali (OK = sukses, selain itu = gagal/dibatalkan). */
    fun onBrowserReturned(batchIndex: Int, success: Boolean, urls: List<String>) {
        if (status.value != BulkFlowStatus.RUNNING) return
        if (batchIndex < 0) return
        // Hasil yang sama bisa datang dua kali (broadcast + activity result).
        if (results.any { it.index == batchIndex }) return
        val slot = slotFor(batchIndex)
        val pending = slotPending[slot]
        pending?.remove(batchIndex)
        if (pending.isNullOrEmpty()) {
            slotPending.remove(slot)
            inFlightSlots.value = inFlightSlots.value - slot
        }
        results.add(BulkBatchResult(batchIndex, success, slot, urls))
        if (success) doneImages.value += urls.size
        // Ganti hasil yang sudah ada dengan indeks sama (jika re-run) agar tetap berurutan.
        val sorted = results.sortedBy { it.index }
        results.clear()
        results.addAll(sorted)
        // Lanjutkan ke batch berikutnya pada slot ini (masih paralel dengan slot
        // lain), lalu isi kapasitas yang kosong dengan akun yang masih antre.
        launchForSlot(slot)
        for (other in slots.value) launchForSlot(other)
        if (status.value == BulkFlowStatus.RUNNING && inFlightSlots.value.isEmpty() &&
            results.size >= batches.value.size
        ) {
            status.value = BulkFlowStatus.DONE
            BulkHistory.finishParent(
                bulkId,
                if (results.any { it.success }) "success" else "failed",
                doneImages.value
            )
        }
    }

    fun cancel(context: Context) {
        if (status.value != BulkFlowStatus.RUNNING) return
        status.value = BulkFlowStatus.CANCELLED
        inFlightSlots.value = emptySet()
        // Hentikan juga batch yang sedang berjalan di browser akun.
        FlowGenerateStatusStore.requestBulkCancel(context.applicationContext, bulkId)
        BulkHistory.finishParent(bulkId, "cancelled", doneImages.value)
    }

    fun reset() {
        status.value = BulkFlowStatus.IDLE
        totalTarget.value = 0
        doneImages.value = 0
        results.clear()
        inFlightSlots.value = emptySet()
        slotQueues.clear()
        slotCursor.clear()
        slotPending.clear()
        batches.value = emptyList()
        slots.value = emptyList()
    }
}

/**
 * Studio khusus untuk skill **Bulk Flow** — hanya provider Google Flow.
 * Menampilkan generate dengan sistem daftar; setiap item dijalankan berurutan
 * pada akun slot yang dipilih (round-robin) dan hasilnya masuk History.
 */
@Composable
fun BulkFlowScreen(
    padding: PaddingValues,
    planCode: String? = null,
    planName: String? = null,
    maxBulkAccounts: Int? = null,
    hasActiveSubscription: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val accounts = rememberFlowAccounts(context)
    val planTier = remember(planCode, planName) { FlowPlanLimits.tier(planCode, planName) }
    val maxAccounts = remember(planCode, planName, maxBulkAccounts) {
        minOf(BulkFlowConfig.maxAccounts(planCode, planName, maxBulkAccounts), BulkFlowConfig.MAX_SLOTS)
    }

    // Satu sistem generate tunggal (bukan daftar item #1/#2/#3): satu set
    // parameter, referensi, dan prompt yang di-generate ke semua akun terpilih.
    val item = remember { mutableStateOf(BulkFlowItem()) }
    // Migrate only while editing. Never swap the model of an in-flight batch.
    LaunchedEffect(item.value.type, item.value.model) {
        val current = item.value
        if (current.type == BulkFlowType.VIDEO && !BulkFlowController.isRunning) {
            val model = FlowVideoParams.normalizeModel(current.model)
            if (model != current.model) item.value = current.copy(model = model,
                resolution = FlowVideoParams.normalizeResolution(model, current.resolution),
                duration = FlowVideoParams.normalizeDuration(model, current.duration))
        }
    }
    val selectedSlots = remember { mutableStateListOf<Int>() }
    // Runtime yang berjalan selama proses (detik).
    // Dibaca hanya di composable kecil (badge/teks) agar layar tidak
    // di-recompose penuh tiap detik — penyebab animasi tersendat.
    val elapsedState = remember { mutableIntStateOf(0) }
    // Bagian akun Google dibuat kolaps: klik header untuk lihat daftar email.
    var accountsExpanded by remember { mutableStateOf(false) }


    // Bind launcher ke controller dan bangun Intent per batch.
    val taskLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val urls = result.data?.getStringArrayListExtra(GoogleFlowBrowserActivity.EXTRA_RESULT_URLS)
            ?: emptyList()
        BulkFlowController.onBrowserReturned(
            result.data?.getIntExtra(GoogleFlowBrowserActivity.EXTRA_BATCH_INDEX, -1) ?: -1,
            result.resultCode == android.app.Activity.RESULT_OK,
            urls
        )
    }

    DisposableEffect(Unit) {
        BulkFlowController.ensureResultReceiver(context)
        BulkFlowController.bindLauncher { chunk, slot ->
            val intent = buildBulkTaskIntent(context, slot, chunk)
            taskLauncher.launch(intent)
        }
        onDispose { BulkFlowController.bindLauncher(null) }
    }

    // Pilih akun pertama otomatis; bersihkan slot yang sudah tidak ada.
    // Syarat bulk VIDEO: credit akun ≥ 50 — akun di bawahnya tidak bisa dipilih.
    // IMAGE gratis (free credit): semua akun bisa dipilih, termasuk credit 0.
    LaunchedEffect(accounts, item.value.type) {
        if (BulkFlowController.isRunning) return@LaunchedEffect
        selectedSlots.removeAll { slot ->
            accounts.firstOrNull { it.slot == slot }?.let { !FlowPlanLimits.bulkEligible(it, item.value.type) } ?: true
        }
        if (selectedSlots.isEmpty()) {
            accounts.firstOrNull { FlowPlanLimits.bulkEligible(it, item.value.type) }?.let { selectedSlots.add(it.slot) }
        }
    }
    val eligibleSelected = selectedSlots.count { slot ->
        accounts.firstOrNull { it.slot == slot }?.let { FlowPlanLimits.bulkEligible(it, item.value.type) } == true
    }
    val selectedCredits = selectedSlots.mapNotNull { slot ->
        accounts.firstOrNull { it.slot == slot }?.takeIf { FlowPlanLimits.bulkEligible(it, item.value.type) }?.creditNumber
    }
    val maxOutput = BulkFlowConfig.maxOutput(
        planTier, maxAccounts, item.value.type, item.value.model, selectedCredits, item.value.videoCreditEach()
    )
    // Credit terbesar di antara akun terpilih — dipakai untuk menentukan pilihan
    // model/resolusi/durasi video yang masih bisa dipilih (-1 = belum ada akun).
    val creditCap = selectedCredits.maxOrNull() ?: -1

    val running = BulkFlowController.isRunning
    val done = BulkFlowController.status.value == BulkFlowStatus.DONE
    val cancelled = BulkFlowController.status.value == BulkFlowStatus.CANCELLED
    val busy = running || done || cancelled

    // Runtime yang berjalan selama proses generate (detik), berhenti saat selesai.
    LaunchedEffect(running) {
        if (running) {
            elapsedState.intValue = 0
            while (BulkFlowController.isRunning) {
                delay(1_000)
                elapsedState.intValue += 1
            }
        }
    }

    // Info proses per akun (ditulis proses browser tiap slot) untuk blok loading.
    val slotStatuses by produceState(emptyMap<Int, FlowGenerateStatusStore.BulkSlotStatus>(), running) {
        value = emptyMap()
        while (BulkFlowController.isRunning) {
            val id = BulkFlowController.bulkId
            val slotsNow = BulkFlowController.inFlightSlots.value
            // Baca file status di thread IO — jangan bebani main thread (animasi).
            val next = withContext(Dispatchers.IO) {
                slotsNow.mapNotNull { slot ->
                    FlowGenerateStatusStore.readBulk(context, slot)?.takeIf { it.bulkId == id }?.let { slot to it }
                }.toMap()
            }
            if (next != value) value = next
            delay(1_000)
        }
    }

    // ── Notifikasi (Toast) untuk event-event penting selama bulk berjalan ──────
    // Memberi feedback saat bulk mulai, setiap batch selesai/gagal, bulk selesai,
    // dan bulk dihentikan — agar pengguna yang berada di layar Bulk Flow selalu
    // diberi tahu kemajuan proses yang berjalan di background.
    fun notify(message: String, long: Boolean = false) {
        android.widget.Toast.makeText(
            context, message,
            android.widget.Toast.LENGTH_LONG.takeIf { long } ?: android.widget.Toast.LENGTH_SHORT
        ).show()
    }
    // Status berubah → notifikasi awal / akhir.
    LaunchedEffect(BulkFlowController.status.value) {
        when (BulkFlowController.status.value) {
            BulkFlowStatus.RUNNING -> {
                val batches = BulkFlowController.batches.value.size
                val target = BulkFlowController.totalTarget.value
                val slots = BulkFlowController.slots.value.size
                notify("Bulk dimulai: $batches batch, $target hasil, $slots akun.")
            }
            BulkFlowStatus.DONE -> {
                val doneCount = BulkFlowController.doneImages.value
                notify("Bulk selesai: $doneCount hasil tersimpan di History.", true)
            }
            BulkFlowStatus.CANCELLED -> {
                notify("Bulk dihentikan. Hasil yang sudah selesai tersimpan di History.")
            }
            else -> {}
        }
    }
    // Setiap batch kembali → notifikasi hasil batch tersebut (sukses/gagal).
    val lastNotifiedResults = remember { mutableStateOf(0) }
    LaunchedEffect(BulkFlowController.results.size) {
        val size = BulkFlowController.results.size
        if (size > 0 && size != lastNotifiedResults.value) {
            val r = BulkFlowController.results.last()
            if (r.success) {
                notify("Batch #${r.index + 1} selesai: ${r.urls.size} hasil.")
            } else {
                notify("Batch #${r.index + 1} gagal pada akun slot ${r.slot + 1}.")
            }
            lastNotifiedResults.value = size
        }
    }

    // Ref picker (satu launcher untuk satu sistem generate tunggal).
    val refPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val cur = item.value
            // Hanya foto: video (mp4) khusus Generate Motion.
            val picked = uris.filterNot { cur.references.contains(it) }
            val newOnes = picked.filterNot { FlowReferenceTags.isVideo(context, it, resolveReferenceDisplayName(context, it)) }
            if (newOnes.size < picked.size) {
                android.widget.Toast.makeText(
                    context,
                    "Video/MP4 tidak bisa dipakai sebagai referensi. Video hanya untuk Motion Control.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            // Izin baca permanen agar referensi bisa dipakai ulang dari History (USE).
            newOnes.forEach { uri ->
                runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            if (newOnes.isNotEmpty()) {
                val mergedRefs = (cur.references + newOnes).toList()
                val mergedNames = (cur.referenceNames + newOnes.map { resolveReferenceDisplayName(context, it) })
                    .toList()
                item.value = cur.copy(references = mergedRefs, referenceNames = mergedNames)
            }
        }
    }

    fun updateItem(newItem: BulkFlowItem) {
        item.value = newItem
    }

    fun toggleSlot(slot: Int) {
        if (running) return
        val existing = selectedSlots.contains(slot)
        if (existing) {
            selectedSlots.remove(slot)
        } else {
            if (selectedSlots.size >= maxAccounts) return
            val acc = accounts.firstOrNull { it.slot == slot } ?: return
            if (!FlowPlanLimits.bulkEligible(acc, item.value.type)) {
                notify("Akun #${slot + 1} tidak bisa dipilih: credit minimal ${FlowPlanLimits.MIN_BULK_CREDIT} untuk Bulk Flow video.", true)
                return
            }
            selectedSlots.add(slot)
        }
    }

    fun runBulk() {
        if (!hasActiveSubscription) {
            onRequireSubscription()
            return
        }
        if (item.value.prompt.isBlank()) return
        // Syarat bulk VIDEO: setiap akun terpilih minimal credit 50 (IMAGE gratis — semua akun lolos).
        val chosen = selectedSlots.mapNotNull { slot -> accounts.firstOrNull { it.slot == slot } }
        val lowCredit = chosen.filterNot { FlowPlanLimits.bulkEligible(it, item.value.type) }
        if (lowCredit.isNotEmpty()) {
            notify("Credit akun ${lowCredit.joinToString(", ") { "#" + (it.slot + 1) }} di bawah ${FlowPlanLimits.MIN_BULK_CREDIT}. Bulk dihentikan.", true)
            return
        }
        if (chosen.isEmpty()) {
            notify(
                if (item.value.type == BulkFlowType.VIDEO)
                    "Pilih minimal 1 akun dengan credit ≥ ${FlowPlanLimits.MIN_BULK_CREDIT}."
                else "Pilih minimal 1 akun.",
                true
            )
            return
        }
        val requested = item.value.resolvedOutput()
        val limit = maxOutput
        if (limit != null && limit <= 0) {
            notify("Paket langganan belum mendukung Bulk Flow.", true)
            return
        }
        val target = if (limit == null) requested else requested.coerceAtMost(limit)
        if (target != requested) notify("Output disesuaikan ke maksimal $target sesuai paket & akun.")
        val cur = item.value
        if (cur.type == BulkFlowType.VIDEO && cur.videoMode == FlowVideoMode.FRAMES && cur.references.isEmpty()) {
            notify("Mode Frame Awal–Akhir: upload minimal 1 foto (referensi 1 = frame awal, 2 = frame akhir).", true)
            return
        }
        if (cur.type == BulkFlowType.VIDEO) {
            val cost = cur.videoCreditEach()
            val poor = chosen.filter { it.creditNumber in 0 until cost }
            if (poor.size == chosen.size) {
                notify("Credit akun tidak cukup untuk ${cur.model} (${cost} credit per video).", true)
                return
            }
        }
        val runItem = cur.copy(output = target, customOutput = target.toString())
        BulkFlowController.start(
            listOf(runItem), chosen.map { it.slot }, BulkFlowConfig.parallelLimit(context),
            chosen.associate { it.slot to it.creditNumber }
        )
        elapsedState.intValue = 0
    }

    // Ringkas: matikan ruang sentuh minimum 48dp bawaan chip/tombol agar rapat.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
    Column(
        Modifier.fillMaxSize().background(BulkBg).padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onBack, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp)
            ) {
                Icon(Icons.Default.ArrowBack, null, tint = BulkAccent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.size(4.dp))
                Text("KEMBALI", color = BulkAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text("GOOGLE FLOW", color = BulkAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        Text("BULK FLOW STUDIO", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)

        // ── PROSES GENERATE (saat berjalan / selesai) ────────────────────────────
        // Satu sistem generate: tampilkan proses yang sedang dikerjakan sistem
        // dengan animasi premium blok kecil + runtime yang berjalan, dan di bawahnya
        // list hasil yang sudah sukses di-download oleh sistem.
        if (busy) {
            val totalBatches = BulkFlowController.batches.value.size
            val totalTarget = BulkFlowController.totalTarget.value
            val doneImages = BulkFlowController.doneImages.value
            val progress = if (totalTarget == 0) 0f else (doneImages.toFloat() / totalTarget.coerceAtLeast(1))
            val succ = BulkFlowController.results.count { it.success }
            val fail = BulkFlowController.results.count { !it.success }
            // Hasil yang sudah sukses di-download, diurutkan sesuai urutan batch.
            val successResults = BulkFlowController.results.filter { it.success }.sortedBy { it.index }

            Card(colors = CardDefaults.cardColors(containerColor = BulkPanel), shape = RoundedCornerShape(10.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Status + runtime
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (running) {
                            BulkProcessAnimation(modifier = Modifier.size(22.dp))
                        } else {
                            Icon(
                                Icons.Default.Tune, null, tint = if (done) BulkOk else BulkBad,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.size(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (running) "MENJALANKAN GENERATE" else if (done) "SELESAI" else "DIBATALKAN",
                                color = if (running) BulkNeonGreen else if (done) BulkOk else BulkBad,
                                fontWeight = FontWeight.Bold, fontSize = 11.sp
                            )
                            if (running) {
                                Spacer(Modifier.height(3.dp))
                                BulkRuntimeBadge(runtime = { formatRuntime(elapsedState.intValue) }, running = true)
                            } else {
                                Text("Runtime ${formatRuntime(elapsedState.intValue)} • dikerjakan oleh sistem", color = BulkNeonGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text("$succ ✓ • $fail ✗", color = BulkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }

                    // Animasi premium blok kecil selama proses berjalan
                    if (running) {
                        val finishedIndexes = BulkFlowController.results.map { it.index }.toSet()
                        val processes = BulkFlowController.inFlightSlots.value.sorted().map { slot ->
                            val account = accounts.firstOrNull { it.slot == slot }
                            // Status batch sebelumnya di slot yang sama = batch baru sedang disiapkan.
                            val st = slotStatuses[slot]?.takeIf { it.batchIndex !in finishedIndexes }
                            BulkProcessInfo(
                                slot = slot,
                                account = account?.email?.ifBlank { null } ?: "Akun #${slot + 1}",
                                batch = st?.batchIndex ?: -1,
                                title = st?.title?.ifBlank { null } ?: "Menyiapkan browser",
                                detail = st?.detail.orEmpty().ifBlank { "Membuka Google Flow di balik layar…" },
                                startedAt = st?.startedAt ?: 0L
                            )
                        }
                        BulkProcessBlocks(
                            activeSlots = BulkFlowController.inFlightSlots.value.size,
                            runtime = { formatRuntime(elapsedState.intValue) },
                            tick = { elapsedState.intValue },
                            processes = processes
                        )
                    }

                    // Progress bar
                    if (totalTarget > 0) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = if (running) BulkNeonGreen else if (done) BulkOk else BulkBad,
                            trackColor = Color(0xFF24242B),
                            strokeCap = StrokeCap.Round
                        )
                        Text(
                            "$doneImages / $totalTarget hasil • $totalBatches batch • " +
                                "${BulkFlowController.inFlightSlots.value.size} akun aktif",
                            color = BulkMuted, fontSize = 9.sp
                        )
                    }

                    // ── LIST HASIL YANG SUKSES DI-DOWNLOAD ───────────────────────
                    if (successResults.isNotEmpty()) {
                        Text("HASIL YANG SUKSES DI-DOWNLOAD (${successResults.size})",
                            color = BulkAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Surface(color = Color(0xFF1B1B22), shape = RoundedCornerShape(8.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                successResults.forEach { r ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.CheckCircle, null, tint = BulkOk, modifier = Modifier.size(12.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text(
                                            "Batch #${r.index + 1} • Akun #${r.slot + 1} • ${r.urls.size} hasil",
                                            color = Color.White, fontSize = 9.sp, modifier = Modifier.weight(1f)
                                        )
                                        Text("✓", color = BulkOk, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    if (done || cancelled) {
                        Text(
                            if (cancelled) "Generate dihentikan. Hasil yang sudah selesai tersimpan di History."
                            else "Semua batch selesai. $doneImages hasil tersimpan di History.",
                            color = BulkMuted, fontSize = 9.sp
                        )
                    }

                    if (running) {
                        TextButton(
                            onClick = { BulkFlowController.cancel(context) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Icon(Icons.Default.Stop, null, tint = BulkBad, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.size(5.dp))
                            Text("BATALKAN GENERATE", color = BulkBad, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = {
                                BulkFlowController.reset()
                                elapsedState.intValue = 0
                            },
                            modifier = Modifier.fillMaxWidth().height(32.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BulkPanelAlt),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("SIAPKAN LAGI", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // ── AKUN GOOGLE FLOW (kolaps: klik header untuk lihat daftar email) ──────
        if (!busy) {
            Card(colors = CardDefaults.cardColors(containerColor = BulkPanel), shape = RoundedCornerShape(10.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { accountsExpanded = !accountsExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.AccountCircle, null, tint = BulkAccent, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("AKUN GOOGLE FLOW", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${selectedSlots.size}/${if (FlowPlanLimits.isUnlimited(planTier)) "∞" else maxAccounts.toString()} dipilih", color = BulkAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Icon(
                            Icons.Default.ExpandMore, null, tint = BulkMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    if (accounts.isEmpty()) {
                        Text(
                            "Belum ada akun. Tambahkan melalui menu AKUN → Google Flow.",
                            color = BulkMuted, fontSize = 10.sp
                        )
                    } else if (accountsExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            accounts.forEach { account ->
                                val checked = selectedSlots.contains(account.slot)
                                val eligible = FlowPlanLimits.bulkEligible(account, item.value.type)
                                val disabled = !eligible || (!checked && selectedSlots.size >= maxAccounts)
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(Color(0xFF1A1A20), RoundedCornerShape(8.dp))
                                        .clickable(enabled = !busy && !disabled) { toggleSlot(account.slot) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Checkbox
                                    Surface(
                                        color = if (checked) BulkAccent else Color(0xFF33333A),
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        if (checked) {
                                            Text("✓", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                                                modifier = Modifier.size(10.dp))
                                        } else {
                                            Box(Modifier.size(10.dp))
                                        }
                                    }
                                    Spacer(Modifier.size(8.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            account.email.ifBlank { "Akun #${account.slot + 1} • belum login" },
                                            color = if (disabled) BulkMuted else Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "Credit: " + (account.creditNumber.takeIf { it >= 0 }?.toString() ?: "—") +
                                                if (!eligible) "  •  min ${FlowPlanLimits.MIN_BULK_CREDIT}, tidak bisa dipilih" else "",
                                            color = if (eligible) BulkAccent else BulkMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text("#${account.slot + 1}", color = BulkMuted, fontSize = 8.sp)
                                }
                            }
                        }
                        Text(
                            "Centang akun mana saja yang akan digunakan (maks ${if (FlowPlanLimits.isUnlimited(planTier)) "tanpa batas" else maxAccounts.toString()} sesuai paket). " +
                                if (item.value.type == BulkFlowType.VIDEO)
                                    "Hanya akun dengan credit ≥ ${FlowPlanLimits.MIN_BULK_CREDIT} yang bisa dipilih."
                                else "Generate image gratis (free credit) — semua akun bisa dipilih, termasuk credit 0.",
                            color = BulkMuted, fontSize = 8.sp
                        )
                    } else {
                        val firstLabel = accounts.firstOrNull()?.let {
                            it.email.ifBlank { "Akun #${it.slot + 1} • belum login" }
                        } ?: ""
                        Text(
                            "$firstLabel  •  Credit: " + (accounts.firstOrNull()?.creditNumber?.takeIf { it >= 0 }?.toString() ?: "—") + "  •  klik untuk melihat daftar akun",
                            color = BulkMuted, fontSize = 9.sp
                        )
                    }
                }
            }
        }

        // ── SATTU SISTEM GENERATE (parameter tunggal) ───────────────────────────
        if (!busy) {
            BulkGenerateCard(
                item = item.value,
                editable = true,
                planTier = planTier,
                planMaxAccounts = maxAccounts,
                eligibleSelected = eligibleSelected,
                maxOutput = maxOutput,
                creditCap = creditCap,
                onChange = ::updateItem,
                onAddReference = {
                    refPicker.launch(arrayOf("image/*"))
                }
            )
        }

        // ── Generate ─────────────────────────────────────────────────────────────
        if (!busy) {
            val canGenerate = hasActiveSubscription && eligibleSelected > 0 &&
                item.value.prompt.isNotBlank() && (maxOutput == null || maxOutput > 0)
            Button(
                onClick = ::runBulk,
                enabled = canGenerate,
                modifier = Modifier.fillMaxWidth().height(38.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BulkAccent, disabledContainerColor = Color(0xFF633035)
                ),
                shape = RoundedCornerShape(9.dp)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.size(6.dp))
                Text("HASILKAN GENERATE", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            if (!hasActiveSubscription) {
                Text(
                    "Bulk Flow khusus pelanggan paket. Buka halaman Skill → Bulk Flow untuk melihat paket langganan.",
                    color = BulkBad, fontSize = 9.sp
                )
            }
        }
    }
    }
}

/** Hijau terang untuk runtime & status sukses. */
private val BulkNeonGreen = Color(0xFF39FF88)
private val BulkNeonDeep = Color(0xFF00C46A)

/** Info proses satu akun yang sedang bekerja (untuk blok loading). */
private data class BulkProcessInfo(
    val slot: Int,
    val account: String,
    val batch: Int,
    val title: String,
    val detail: String,
    /** Waktu mulai batch (ms); 0 = belum ada status. */
    val startedAt: Long
)

private fun formatRuntime(sec: Int) = String.format("%02d:%02d", sec / 60, sec % 60)

private const val TWO_PI = (2 * Math.PI).toFloat()

/*
 * Catatan performa animasi: semua nilai animasi dibaca HANYA di fase gambar
 * (Canvas / drawBehind / graphicsLayer), bukan saat komposisi. Dengan begitu
 * tiap frame cukup menggambar ulang, tanpa recompose teks & layout — animasi
 * mulus 60 fps meski banyak browser akun berjalan di latar.
 */

/** Cincin gradien berputar (loading premium) dengan inti berdenyut. */
@Composable
private fun BulkProcessAnimation(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "bulk-ring")
    val rotation = transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "rotation"
    )
    val pulse = transition.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse"
    )
    val ringBrush = remember { Brush.sweepGradient(listOf(Color.Transparent, BulkNeonDeep, BulkNeonGreen, Color.White)) }
    Canvas(modifier) {
        val stroke = size.minDimension * 0.14f
        val inset = stroke / 2f
        val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
        drawCircle(color = Color.White.copy(alpha = 0.08f), radius = size.minDimension / 2f - inset, style = Stroke(stroke))
        rotate(rotation.value) {
            drawArc(
                brush = ringBrush,
                startAngle = 0f, sweepAngle = 300f, useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset), size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
        }
        val p = pulse.value
        drawCircle(color = BulkNeonGreen.copy(alpha = 0.35f + 0.5f * p), radius = size.minDimension * 0.16f * (0.8f + 0.4f * p))
    }
}

/** Runtime hijau terang dengan titik berdenyut & teks berpendar. */
@Composable
private fun BulkRuntimeBadge(runtime: () -> String, running: Boolean) {
    val transition = rememberInfiniteTransition(label = "runtime")
    val glow = transition.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow"
    )
    fun level() = if (running) glow.value else 1f
    Row(
        Modifier
            .drawBehind {
                val l = level()
                val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = BulkNeonGreen.copy(alpha = 0.10f + 0.08f * l), cornerRadius = radius)
                val sw = 1.dp.toPx()
                drawRoundRect(
                    color = BulkNeonGreen.copy(alpha = 0.35f + 0.5f * l),
                    topLeft = androidx.compose.ui.geometry.Offset(sw / 2f, sw / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw),
                    cornerRadius = radius, style = Stroke(sw)
                )
            }
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(8.dp)) {
            val l = level()
            drawCircle(
                color = BulkNeonGreen.copy(alpha = 0.5f + 0.5f * l),
                radius = size.minDimension / 2f * (0.75f + 0.25f * l)
            )
        }
        Spacer(Modifier.size(5.dp))
        Text(
            "RUNTIME " + runtime(),
            color = BulkNeonGreen,
            fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 0.6.sp,
            modifier = Modifier.graphicsLayer { alpha = 0.75f + 0.25f * level() }
        )
    }
}

/** Lama batch berjalan; hanya teks kecil ini yang diperbarui tiap detik. */
@Composable
private fun BulkElapsedText(startedAt: Long, tick: () -> Int) {
    tick() // berlangganan detak per detik
    val sec = if (startedAt <= 0L) 0 else ((System.currentTimeMillis() - startedAt).coerceAtLeast(0L) / 1000L).toInt()
    Text(
        String.format("%d:%02d", sec / 60, sec % 60),
        color = BulkNeonGreen, fontSize = 9.sp, fontWeight = FontWeight.Black
    )
}

/**
 * Panel proses premium: equalizer gelombang bergradien, garis kilau yang
 * menyapu, penanda akun aktif yang berdenyut bergantian, dan info proses
 * tiap akun.
 */
@Composable
private fun BulkProcessBlocks(
    activeSlots: Int,
    runtime: () -> String,
    tick: () -> Int,
    processes: List<BulkProcessInfo> = emptyList()
) {
    val transition = rememberInfiniteTransition(label = "bulk-wave")
    // Satu putaran fase = 2π; semua turunan memakai kelipatan bulat agar
    // tidak ada lompatan saat animasi mengulang.
    val phase = transition.animateFloat(
        initialValue = 0f, targetValue = TWO_PI,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)),
        label = "phase"
    )
    val sweep = transition.animateFloat(
        initialValue = -0.3f, targetValue = 1.3f,
        animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing)),
        label = "sweep"
    )
    val barBrush = remember {
        Brush.verticalGradient(listOf(Color(0xFFB8FFD6), BulkNeonGreen, BulkNeonDeep.copy(alpha = 0.35f)))
    }
    val panelBrush = remember { Brush.verticalGradient(listOf(Color(0xFF1D1D25), Color(0xFF131318))) }
    val context = LocalContext.current
    // Tombol INSPEK per akun hanya untuk role owner/admin.
    val canInspect = FlowGenSession.isStaff
    Column(
        Modifier.fillMaxWidth()
            .drawBehind {
                val radius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx(), 12.dp.toPx())
                drawRoundRect(brush = panelBrush, cornerRadius = radius)
                val sw = 1.dp.toPx()
                val glow = (kotlin.math.sin(phase.value) + 1f) / 2f
                drawRoundRect(
                    color = BulkNeonGreen.copy(alpha = 0.25f + 0.15f * glow),
                    topLeft = androidx.compose.ui.geometry.Offset(sw / 2f, sw / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw),
                    cornerRadius = radius, style = Stroke(sw)
                )
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val ph = phase.value
            val bars = 28
            val gap = size.width / bars
            val barWidth = gap * 0.55f
            val corner = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f, barWidth / 2f)
            for (i in 0 until bars) {
                val wave = (kotlin.math.sin(ph + i * 0.45f) + 1f) / 2f
                val wave2 = (kotlin.math.sin(ph * 2f - i * 0.3f) + 1f) / 2f
                val h = size.height * (0.18f + 0.82f * (0.65f * wave + 0.35f * wave2))
                val x = i * gap + (gap - barWidth) / 2f
                drawRoundRect(
                    brush = barBrush,
                    topLeft = androidx.compose.ui.geometry.Offset(x, size.height - h),
                    size = androidx.compose.ui.geometry.Size(barWidth, h),
                    cornerRadius = corner
                )
            }
            // Kilau putih yang menyapu dari kiri ke kanan (mulai & berakhir di luar panel).
            val cx = size.width * sweep.value
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
                    startX = cx - size.width * 0.12f, endX = cx + size.width * 0.12f
                )
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val shown = activeSlots.coerceIn(0, 10)
            if (shown > 0) {
                Canvas(Modifier.size(width = (18 * shown).dp, height = 6.dp)) {
                    val ph = phase.value
                    val w = 14.dp.toPx()
                    val step = 18.dp.toPx()
                    val corner = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    for (i in 0 until shown) {
                        val a = (kotlin.math.sin(ph * 2f - i * 0.8f) + 1f) / 2f
                        drawRoundRect(
                            color = BulkNeonGreen.copy(alpha = 0.3f + 0.7f * a),
                            topLeft = androidx.compose.ui.geometry.Offset(i * step, 0f),
                            size = androidx.compose.ui.geometry.Size(w, size.height),
                            cornerRadius = corner
                        )
                    }
                }
            }
            Text(
                "$activeSlots akun bekerja",
                color = Color.White.copy(alpha = 0.85f), fontSize = 9.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            BulkRuntimeBadge(runtime, running = true)
        }
        // Informasi proses yang sedang berlangsung di tiap akun (seperti di
        // halaman Generate Google Flow): tahap, detail, dan lama batch.
        if (processes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                processes.take(MAX_PROCESS_ROWS).forEachIndexed { i, p ->
                    fun rowGlow() = (kotlin.math.sin(phase.value * 2f - i * 0.9f) + 1f) / 2f
                    Row(
                        Modifier.fillMaxWidth()
                            .drawBehind {
                                val radius = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx(), 8.dp.toPx())
                                drawRoundRect(color = Color(0xFF0F1A14), cornerRadius = radius)
                                val sw = 1.dp.toPx()
                                drawRoundRect(
                                    color = BulkNeonGreen.copy(alpha = 0.12f + 0.18f * rowGlow()),
                                    topLeft = androidx.compose.ui.geometry.Offset(sw / 2f, sw / 2f),
                                    size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw),
                                    cornerRadius = radius, style = Stroke(sw)
                                )
                            }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BulkMiniSpinner(Modifier.size(12.dp)) { phase.value + i * 0.7f }
                        Spacer(Modifier.size(7.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    p.account + (if (p.batch >= 0) " • Batch #${p.batch + 1}" else ""),
                                    color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                BulkElapsedText(p.startedAt, tick)
                            }
                            Text(
                                p.title, color = BulkNeonGreen,
                                fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.graphicsLayer { alpha = 0.75f + 0.25f * rowGlow() }
                            )
                            Text(
                                p.detail, color = BulkMuted, fontSize = 8.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (canInspect) {
                            Spacer(Modifier.size(6.dp))
                            BulkInspectChip {
                                context.sendBroadcast(
                                    android.content.Intent(GoogleFlowBrowserActivity.ACTION_BULK_INSPECT)
                                        .setPackage(context.packageName)
                                        .putExtra(GoogleFlowBrowserActivity.EXTRA_BULK_SLOT, p.slot)
                                        .putExtra(GoogleFlowBrowserActivity.EXTRA_INSPECT_SHOW, true)
                                )
                                if (p.startedAt <= 0L) {
                                    android.widget.Toast.makeText(
                                        context, "Browser akun ini belum siap, coba lagi sebentar.",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                }
                if (processes.size > MAX_PROCESS_ROWS) {
                    Text(
                        "+${processes.size - MAX_PROCESS_ROWS} akun lain sedang bekerja",
                        color = BulkMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

private const val MAX_PROCESS_ROWS = 8

/** Tombol kecil INSPEK (owner/admin): tampilkan browser akun + log langkah. */
@Composable
private fun BulkInspectChip(onClick: () -> Unit) {
    Box(
        Modifier.height(20.dp)
            .border(1.dp, Color(0xFF8CC8FF).copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .background(Color(0xFF16222E), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text("🔍 INSPEK", color = Color(0xFF8CC8FF), fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

/** Busur hijau kecil berputar untuk tiap baris proses akun. */
@Composable
private fun BulkMiniSpinner(modifier: Modifier, phase: () -> Float) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.18f
        val inset = stroke / 2f
        drawCircle(color = BulkNeonGreen.copy(alpha = 0.15f), radius = size.minDimension / 2f - inset, style = Stroke(stroke))
        drawArc(
            color = BulkNeonGreen,
            startAngle = Math.toDegrees(phase().toDouble() * 2.0).toFloat(), sweepAngle = 110f, useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round)
        )
    }
}

/** Satu sistem generate: tipe, model, rasio, output, referensi, prompt. */
@Composable
private fun BulkGenerateCard(
    item: BulkFlowItem,
    editable: Boolean,
    planTier: FlowPlanTier,
    planMaxAccounts: Int,
    eligibleSelected: Int,
    maxOutput: Int?,
    creditCap: Int = -1,
    onChange: (BulkFlowItem) -> Unit,
    onAddReference: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = BulkPanel),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Tune, null, tint = BulkAccent, modifier = Modifier.size(13.dp))
                Spacer(Modifier.size(6.dp))
                Text("PARAMETER GENERATE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            }

            // Tipe
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(BulkFlowType.IMAGE, BulkFlowType.VIDEO).forEach { option ->
                    FilterChip(
                        selected = item.type == option,
                        onClick = {
                            if (!editable) return@FilterChip
                            val model = if (option == BulkFlowType.IMAGE) BULK_IMAGE_MODELS.first() else BULK_VIDEO_MODELS.first()
                            val ratio = if (option == BulkFlowType.IMAGE) "9:16" else "9:16"
                            onChange(
                                item.copy(
                                    type = option, model = model, ratio = ratio,
                                    resolution = FlowVideoParams.DEFAULT_RESOLUTION,
                                    duration = FlowVideoParams.defaultDuration(model)
                                )
                            )
                        },
                        label = {
                            Text(
                                if (option == BulkFlowType.IMAGE) "Image" else "Video", fontSize = 9.sp
                            )
                        },
                        enabled = editable,
                        modifier = Modifier.height(26.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                            selectedLabelColor = Color.White, labelColor = BulkMuted
                        )
                    )
                }
            }

            val isVideo = item.type == BulkFlowType.VIDEO
            fun canAfford(model: String, res: String, dur: Int) =
                creditCap < 0 || FlowVideoParams.creditPerOutput(model, res, dur) <= creditCap
            // Mode video (Material / Frame awal–akhir)
            if (isVideo) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FlowVideoMode.values().forEach { mode ->
                        FilterChip(
                            selected = item.videoMode == mode,
                            onClick = { if (editable) onChange(item.copy(videoMode = mode)) },
                            label = { Text(mode.label, fontSize = 9.sp) },
                            enabled = editable,
                            modifier = Modifier.height(24.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                                selectedLabelColor = Color.White, labelColor = BulkMuted
                            )
                        )
                    }
                }
            }

            // Model
            BulkModelDropdown(
                selectedModel = item.model,
                models = if (item.type == BulkFlowType.IMAGE) BULK_IMAGE_MODELS else BULK_VIDEO_MODELS,
                enabled = editable,
                onModelSelected = { model ->
                    if (isVideo && creditCap >= 0 && FlowVideoParams.minCredit(model) > creditCap) return@BulkModelDropdown
                    if (isVideo) {
                        var res = FlowVideoParams.normalizeResolution(model, item.resolution)
                        var dur = FlowVideoParams.normalizeDuration(model, item.duration)
                        if (!canAfford(model, res, dur)) {
                            FlowVideoParams.fitToCredit(FlowVideoParams.Selection(model, res, dur, 1), creditCap, 1)?.let {
                                if (it.model == model) { res = it.resolution.ifBlank { res }; dur = it.duration }
                            }
                        }
                        onChange(item.copy(model = model, resolution = res.ifBlank { item.resolution }, duration = dur))
                    } else onChange(item.copy(model = model))
                }
            )

            // Rasio
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                (if (item.type == BulkFlowType.IMAGE) BULK_IMAGE_RATIOS else BULK_VIDEO_RATIOS).forEach { ratio ->
                    FilterChip(
                        selected = item.ratio == ratio,
                        onClick = { if (editable) onChange(item.copy(ratio = ratio)) },
                        label = { Text(ratio, fontSize = 9.sp) },
                        enabled = editable,
                        modifier = Modifier.height(24.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                            selectedLabelColor = Color.White, labelColor = BulkMuted
                        )
                    )
                }
            }

            // Resolusi (khusus Omni) • Durasi — pilihan yang creditnya kurang tidak bisa dipilih.
            if (isVideo) {
                val res = item.videoResolution()
                val dur = item.videoDuration()
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    FlowVideoParams.resolutionsFor(item.model).forEach { r ->
                        val ok = canAfford(item.model, r, dur)
                        FilterChip(
                            selected = res == r,
                            onClick = { if (editable && ok) onChange(item.copy(resolution = r)) },
                            label = { Text(r, fontSize = 9.sp) },
                            enabled = editable && ok,
                            modifier = Modifier.height(24.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                                selectedLabelColor = Color.White, labelColor = BulkMuted
                            )
                        )
                    }
                    FlowVideoParams.durationsFor(item.model).forEach { d ->
                        val ok = canAfford(item.model, res, d)
                        FilterChip(
                            selected = dur == d,
                            onClick = { if (editable && ok) onChange(item.copy(duration = d)) },
                            label = { Text("${d}s", fontSize = 9.sp) },
                            enabled = editable && ok,
                            modifier = Modifier.height(24.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                                selectedLabelColor = Color.White, labelColor = BulkMuted
                            )
                        )
                    }
                    Text(
                        "${item.videoCreditEach()} credit/video" + if (FlowVideoParams.isVeo(item.model)) " • Veo tanpa resolusi" else "",
                        color = BulkAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Output — satu kartu sesuai paket langganan pengguna, jumlah bisa diisi 1..maks.
            BulkOutputCard(
                item = item,
                editable = editable,
                planTier = planTier,
                planMaxAccounts = planMaxAccounts,
                eligibleSelected = eligibleSelected,
                maxOutput = maxOutput,
                onChange = onChange
            )

            // Referensi
            BulkReferenceSection(
                item = item,
                editable = editable,
                onChange = onChange,
                onAdd = onAddReference
            )

            // Prompt
            OutlinedTextField(
                value = item.prompt,
                onValueChange = { if (editable) onChange(item.copy(prompt = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Prompt", fontSize = 10.sp) },
                placeholder = { Text("Instruksi gambar/video untuk item ini...", fontSize = 10.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp),
                minLines = 2,
                maxLines = 4,
                enabled = editable,
                shape = RoundedCornerShape(8.dp)
            )
            Text("${item.prompt.length} karakter", color = BulkMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.End))
        }
    }
}

/**
 * Kartu OUTPUT tunggal sesuai paket langganan. Jumlah hasil per tugas bisa
 * diisi sendiri mulai 1 sampai batas paket:
 * - Image: maks akun paket × 4 (Turbo tanpa batas).
 * - Video: akun terpilih (credit ≥ 50) × video per akun menurut model.
 */
@Composable
private fun BulkOutputCard(
    item: BulkFlowItem,
    editable: Boolean,
    planTier: FlowPlanTier,
    planMaxAccounts: Int,
    eligibleSelected: Int,
    maxOutput: Int?,
    onChange: (BulkFlowItem) -> Unit
) {
    val isVideo = item.type == BulkFlowType.VIDEO
    val unit = if (isVideo) "video" else "gambar"
    val current = item.customOutput.trim().toIntOrNull() ?: item.output
    // Jaga nilai tetap di rentang 1..maks saat batas berubah (ganti model/akun).
    LaunchedEffect(maxOutput, item.type) {
        if (maxOutput != null && maxOutput > 0 && current > maxOutput) {
            onChange(item.copy(output = maxOutput, customOutput = maxOutput.toString()))
        } else if (current < 1 && (maxOutput == null || maxOutput > 0)) {
            onChange(item.copy(output = 1, customOutput = "1"))
        }
    }
    val enabledInput = editable && (maxOutput == null || maxOutput > 0)
    val planLabel = if (planTier == FlowPlanTier.NONE) "TANPA PAKET" else "${planTier.label} BULK"
    val limitLabel = when {
        planTier == FlowPlanTier.NONE -> "berlangganan dulu"
        maxOutput == null -> "maks ∞"
        else -> "maks $maxOutput $unit"
    }
    fun set(v: Int) = onChange(item.copy(output = v, customOutput = v.toString()))
    // Satu baris ringkas setinggi chip rasio: OUTPUT [−][ n ][+]  PAKET • maks.
    Row(
        Modifier.fillMaxWidth()
            .border(1.dp, BulkAccent.copy(alpha = 0.45f), RoundedCornerShape(7.dp))
            .background(Color(0xFF1B1B22), RoundedCornerShape(7.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("OUTPUT", color = BulkMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.size(6.dp))
        BulkStepButton("−", enabledInput && current > 1) { set((current - 1).coerceAtLeast(1)) }
        androidx.compose.foundation.text.BasicTextField(
            value = item.customOutput.ifBlank { if (item.output > 0) item.output.toString() else "" },
            onValueChange = { raw ->
                if (!enabledInput) return@BasicTextField
                val digits = raw.filter { it.isDigit() }.take(6)
                val parsed = digits.toIntOrNull()
                val clamped = parsed?.let { v -> if (maxOutput != null) v.coerceAtMost(maxOutput) else v }
                onChange(item.copy(output = clamped?.coerceAtLeast(1) ?: item.output, customOutput = clamped?.toString() ?: digits))
            },
            enabled = enabledInput,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(BulkAccent),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
            ),
            modifier = Modifier.padding(horizontal = 3.dp).size(width = 42.dp, height = 20.dp)
                .background(Color(0xFF26262E), RoundedCornerShape(5.dp))
                .padding(top = 2.dp)
        )
        BulkStepButton("+", enabledInput && (maxOutput == null || current < maxOutput)) {
            set((current + 1).let { if (maxOutput != null) it.coerceAtMost(maxOutput) else it })
        }
        Spacer(Modifier.size(6.dp))
        Text(
            "$planLabel • $limitLabel",
            color = if (planTier == FlowPlanTier.NONE) BulkMuted else BulkAccent,
            fontSize = 8.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        Icon(
            Icons.Default.CheckCircle, null,
            tint = if (planTier == FlowPlanTier.NONE) BulkMuted else BulkOk, modifier = Modifier.size(11.dp)
        )
    }
    if (isVideo) {
        Text(
            if (eligibleSelected == 0 && planTier != FlowPlanTier.NONE)
                "Pilih akun dengan credit ≥ ${FlowPlanLimits.MIN_BULK_CREDIT} untuk menentukan jumlah video."
            else "$eligibleSelected akun • maks ${FlowPlanLimits.videosPerAccount(item.model)} video/akun " +
                "(Omni 1.2 ×2 • Veo ×5) dan ≤ credit akun ÷ ${item.videoCreditEach()} credit/video",
            color = if (eligibleSelected == 0 && planTier != FlowPlanTier.NONE) BulkBad else BulkMuted,
            fontSize = 8.sp
        )
    }
}

/** Tombol kecil − / + untuk jumlah output. */
@Composable
private fun BulkStepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(20.dp)
            .background(if (enabled) Color(0xFF2E2E36) else Color(0xFF202026), RoundedCornerShape(5.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (enabled) Color.White else BulkMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Referensi per item: tambah, daftar, dan penanda @imageN / @videoN yang menyisip ke prompt. */
@Composable
private fun BulkReferenceSection(
    item: BulkFlowItem,
    editable: Boolean,
    onChange: (BulkFlowItem) -> Unit,
    onAdd: () -> Unit
) {
    val framesMode = item.type == BulkFlowType.VIDEO && item.videoMode == FlowVideoMode.FRAMES
    if (item.references.isEmpty()) {
        Button(
            onClick = onAdd,
            enabled = editable,
            modifier = Modifier.fillMaxWidth().height(30.dp),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Icon(Icons.Default.Add, null, modifier = Modifier.size(13.dp), tint = BulkAccent)
            Spacer(Modifier.size(5.dp))
            Text(if (framesMode) "UPLOAD FRAME AWAL (lalu frame akhir, opsional)" else "UPLOAD FOTO REFERENSI", fontSize = 9.sp)
        }
        return
    }
    if (framesMode) {
        Text("Mode Frame: foto 1 = frame awal, foto 2 = frame akhir (foto lain diabaikan).", color = BulkMuted, fontSize = 8.sp)
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        item.referenceNames.forEachIndexed { i, name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Image, null, tint = BulkAccent, modifier = Modifier.size(13.dp))
                Spacer(Modifier.size(5.dp))
                val prefix = if (framesMode) when (i) { 0 -> "FRAME AWAL • "; 1 -> "FRAME AKHIR • "; else -> "(diabaikan) " } else ""
                Text(prefix + name, color = BulkMuted, fontSize = 9.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(
                    onClick = {
                        if (editable) onChange(
                            item.copy(
                                references = item.references.filterIndexed { idx, _ -> idx != i },
                                referenceNames = item.referenceNames.filterIndexed { idx, _ -> idx != i }
                            )
                        )
                    },
                    contentPadding = PaddingValues(2.dp)
                ) { Text("HAPUS", color = BulkAccent, fontSize = 8.sp) }
            }
        }
        Text("SIAPKAN PENANDA", color = BulkMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val refTags = FlowReferenceTags.tags(LocalContext.current, item.references, item.referenceNames)
            item.referenceNames.forEachIndexed { i, name ->
                val tag = refTags.getOrNull(i) ?: "@image${i + 1}"
                FilterChip(
                    selected = item.prompt.contains(tag, ignoreCase = true),
                    onClick = {
                        if (editable) {
                            val next = if (item.prompt.isBlank()) tag else item.prompt.trimEnd() + " " + tag
                            onChange(item.copy(prompt = next))
                        }
                    },
                    label = { Text("$tag • ${name.take(14)}", fontSize = 8.sp) },
                    modifier = Modifier.height(24.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                        selectedLabelColor = Color.White, labelColor = BulkMuted
                    )
                )
            }
        }
        Button(
            onClick = onAdd,
            enabled = editable,
            modifier = Modifier.fillMaxWidth().height(28.dp),
            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text("TAMBAH REFERENSI LAIN", fontSize = 9.sp)
        }
    }
}

@Composable
private fun BulkModelDropdown(
    selectedModel: String,
    models: List<String>,
    enabled: Boolean,
    onModelSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { expanded = true },
            color = Color(0xFF222229),
            shape = RoundedCornerShape(8.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF44444D))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(selectedModel, color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ExpandMore, null, tint = BulkAccent, modifier = Modifier.size(14.dp))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(Color(0xFF222229))
        ) {
            models.forEach { model ->
                DropdownMenuItem(
                    text = {
                        Text(
                            model,
                            color = if (model == selectedModel) BulkAccent else Color.White,
                            fontSize = 11.sp
                        )
                    },
                    onClick = {
                        onModelSelected(model)
                        expanded = false
                    }
                )
            }
        }
    }
}

/** Membangun Intent browser activity untuk satu batch dengan akun slot tertentu. */
private fun buildBulkTaskIntent(context: Context, slot: Int, chunk: List<BulkBatch>): Intent {
    val batch = chunk.first()
    val item = batch.item
    // Batch berikutnya untuk akun ini — dikerjakan di browser yang sama.
    val queue = JSONArray().apply {
        chunk.drop(1).forEach { put(JSONObject().put("index", it.index).put("output", it.output)) }
    }
    val account = GoogleFlowAccountStore.load(context).firstOrNull { it.slot == slot }
    val accountLabel = account?.email?.ifBlank { "Akun #${slot + 1}" } ?: "Akun #${slot + 1}"
    val isVideo = item.type == BulkFlowType.VIDEO
    val duration = if (isVideo) item.videoDuration().toString() else ""
    val framesMode = isVideo && item.videoMode == FlowVideoMode.FRAMES
    // Mode Frames: foto 1 = frame awal, foto 2 = frame akhir.
    // Hanya foto: video (mp4) khusus Generate Motion.
    val imgIdx = item.references.indices.filter { !FlowReferenceTags.isVideo(context, item.references[it], item.referenceNames.getOrNull(it).orEmpty()) }
    val imgRefs = imgIdx.map { item.references[it] }
    val imgNames = imgIdx.map { item.referenceNames.getOrNull(it).orEmpty() }
    val refs = if (framesMode) imgRefs.take(2) else imgRefs
    val refNames = if (framesMode) imgNames.take(2) else imgNames
    val taskJson = JSONObject()
        .put("taskId", UUID.randomUUID().toString())
        .put("bulkId", BulkFlowController.bulkId)
        .put("type", item.type.name)
        .put("model", item.model)
        .put("ratio", item.ratio)
        .put("output", batch.output)
        .put("duration", duration)
        // Video: mode Material (Ingredients) + resolusi 720p seperti halaman Generate.
        .put("videoMode", if (isVideo) item.videoMode.code else "")
        .put("resolution", if (isVideo) item.videoResolution() else "")
        .put("credits", if (isVideo) item.videoCreditEach() * batch.output else 0)
        .put("prompt", item.prompt.trim())
        .put("account", accountLabel)
        .put("accountSlot", slot)
        .put("references", JSONArray(refs.map { it.toString() }))
        .put("referenceNames", JSONArray(refNames))
        .put("queue", queue)
        .toString()
    return Intent(context, BulkFlowConfig.browserActivityClass(slot))
        .putExtra(GoogleFlowBrowserActivity.EXTRA_EMAIL, account?.email.orEmpty())
        .putExtra(GoogleFlowBrowserActivity.EXTRA_TASK_JSON, taskJson)
        .putExtra(GoogleFlowBrowserActivity.EXTRA_APP_USER_ID, AuthRepository.currentUserId().orEmpty())
        .putExtra(GoogleFlowBrowserActivity.EXTRA_APP_ACCESS_TOKEN, AuthRepository.currentAccessToken().orEmpty())
        // Batch metadata — activity mengembalikan ini saat selesai agar controller
        // dapat mengumpulkan hasil secara berurutan.
        .putExtra(GoogleFlowBrowserActivity.EXTRA_BATCH_INDEX, batch.index)
        .putExtra(GoogleFlowBrowserActivity.EXTRA_HEADLESS, true)
}

private fun resolveReferenceDisplayName(context: Context, uri: Uri): String {
    val displayName = runCatching {
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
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
