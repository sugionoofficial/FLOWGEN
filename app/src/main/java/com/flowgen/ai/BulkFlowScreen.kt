package com.flowgen.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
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
    val model: String = BULK_IMAGE_MODELS.first(),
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
    val referenceNames: List<String> = emptyList()
)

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
data class BulkBatch(val index: Int, val item: BulkFlowItem, val output: Int)

/** Model / ratio option sets — mirrors the single-generate Google Flow screen. */
private val BULK_IMAGE_MODELS = listOf("Nano banana 2.1", "Nano banana 2 lite", "Nano banana pro")
private val BULK_VIDEO_MODELS = listOf("Omni 1.1 flash", "Omni 1.2 flash", "Veo 3.1 lite", "Veo 3.1 fast")
private val BULK_IMAGE_RATIOS = listOf("16:9", "4:3", "1:1", "3:4", "9:16")
private val BULK_VIDEO_RATIOS = listOf("16:9", "9:16")

/**
 * Opsi OUTPUT bulk sesuai paket langganan user.
 * - Premium Bulk  → 40 gambar/item
 * - Pertamax Bulk → 120 gambar/item
 * - Turbo Bulk    → tak terbatas, jumlah diketik sendiri (value null)
 * Opsi yang tidak sesuai paket ditampilkan tapi dinonaktifkan (grey out),
 * opsi yang sesuai paket menjadi tercentang (checked).
 */
data class BulkOutputOption(
    val label: String,
    /** Jumlah gambar per item; null artinya bebas diketik (turbo). */
    val value: Int?,
    val note: String,
    val enabled: Boolean,
    val custom: Boolean = value == null
)

/**
 * Menentukan batas maksimal akun Google Flow yang bisa dipakai bulk sesuai paket
 * langganan user. Karena kolom `features` pada subscription_plans belum terisi
 * secara default, kita pakai pemetaan berjenjang berdasarkan kode/nama paket.
 * Pemetaan ini bisa dipindah ke data-driven (features.max_bulk_accounts) nanti.
 */
object BulkFlowConfig {
    const val MAX_SLOTS = GoogleFlowAccountStore.MAX_ACCOUNTS

    /** Opsi output berdasarkan kode/nama paket langganan. */
    fun outputOptions(planCode: String?, planName: String?): List<BulkOutputOption> {
        val raw = listOfNotNull(planCode, planName).joinToString(" ").lowercase()
        val isPremium = raw.contains("premium")
        val isPertamax = raw.contains("pertamax")
        val isTurbo = raw.contains("turbo") || raw.contains("unlimited")
        val all = listOf(
            BulkOutputOption("Premium Bulk 40", 40, "40 gambar", enabled = isPremium),
            BulkOutputOption("Pertamax Bulk 120", 120, "120 gambar", enabled = isPertamax),
            BulkOutputOption("Turbo Bulk", null, "tak terbatas, ketik sendiri", enabled = isTurbo)
        )
        return if (all.none { it.enabled }) emptyList() else all
    }

    /**
     * Maks akun Google Flow untuk bulk sesuai paket langganan.
     *
     * Prioritas:
     * 1. Nilai data-driven dari kolom `subscription_plans.max_bulk_accounts`
     *    ([maxBulkAccounts]) jika tersedia (> 0).
     * 2. Fallback pemetaan berjenjang berdasarkan kode/nama paket, agar tetap
     *    bekerja bila kolom tersebut belum diisi.
     */
    fun maxAccounts(planCode: String?, planName: String?, maxBulkAccounts: Int? = null): Int {
        // Sumber utama: nilai data-driven dari subscription_plans.max_bulk_accounts
        // (diatur admin per paket). Pakai ini bila tersedia (> 0).
        maxBulkAccounts?.takeIf { it > 0 }?.let { return minOf(it, MAX_SLOTS) }
        // Fallback: pemetaan berjenjang berdasarkan kode/nama paket.
        val raw = listOfNotNull(planCode, planName).joinToString(" ").lowercase()
        return when {
            // Turbo / unlimited → semua akun tersedia (tak terbatas).
            raw.contains("turbo") || raw.contains("unlimited") ||
                raw.contains("enterprise") || raw.contains("business") ||
                raw.contains("ultimate") -> MAX_SLOTS
            raw.contains("pro") || raw.contains("premium") || raw.contains("plus") -> 3
            raw.contains("starter") || raw.contains("basic") || raw.contains("lite") -> 1
            // Plan tidak terdeteksi (mis. langganan belum ter-load): jangan batasi
            // akun secara artifisial — izinkan semua slot. Admin dapat menetapkan
            // max_bulk_accounts per paket untuk membatasi bila diperlukan.
            else -> MAX_SLOTS
        }
    }

    /** Activity kelas browser untuk slot tertentu (setiap slot di process terpisah). */
    fun browserActivityClass(slot: Int): Class<*> = when (slot) {
        0 -> GoogleFlowBrowserSlot0Activity::class.java
        1 -> GoogleFlowBrowserSlot1Activity::class.java
        2 -> GoogleFlowBrowserSlot2Activity::class.java
        3 -> GoogleFlowBrowserSlot3Activity::class.java
        4 -> GoogleFlowBrowserSlot4Activity::class.java
        5 -> GoogleFlowBrowserSlot5Activity::class.java
        6 -> GoogleFlowBrowserSlot6Activity::class.java
        else -> GoogleFlowBrowserSlot7Activity::class.java
    }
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

    private var launcher: ((BulkBatch, Int) -> Unit)? = null

    /** Studio mengikat launcher (membuat Intent + startActivityForResult) ke controller. */
    fun bindLauncher(l: ((BulkBatch, Int) -> Unit)?) {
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

    /** Ubah item-item jadi daftar batch berurutan (masing-masing hingga BULK_BATCH_SIZE). */
    private fun buildBatches(items: List<BulkFlowItem>): List<BulkBatch> {
        val list = ArrayList<BulkBatch>()
        var idx = 0
        for (item in items) {
            var remaining = item.resolvedOutput()
            while (remaining > 0) {
                val count = minOf(BULK_BATCH_SIZE, remaining)
                list.add(BulkBatch(idx, item, count))
                idx += 1
                remaining -= count
            }
        }
        return list
    }

    /** Slot untuk batch ke-[index] berdasarkan distribusi round-robin. */
    private fun slotFor(index: Int): Int {
        val s = slots.value
        return if (s.isEmpty()) 0 else s[index % s.size]
    }

    fun start(newItems: List<BulkFlowItem>, newSlots: List<Int>) {
        if (status.value == BulkFlowStatus.RUNNING) return
        val prepared = newItems.filter { it.prompt.isNotBlank() }
        if (prepared.isEmpty() || newSlots.isEmpty()) return
        val all = buildBatches(prepared)
        batches.value = all
        slots.value = newSlots.toList()
        totalTarget.value = all.sumOf { it.output }
        doneImages.value = 0
        results.clear()
        inFlightSlots.value = emptySet()
        slotQueues.clear()
        slotCursor.clear()
        // Distribusi round-robin: batch ke-i ke slot ke-(i % n).
        for ((i, batch) in all.withIndex()) {
            val slot = newSlots[i % newSlots.size]
            slotQueues.getOrPut(slot) { mutableListOf() }.add(i)
        }
        for (slot in newSlots) slotCursor[slot] = 0
        status.value = BulkFlowStatus.RUNNING
        // Luncurkan batch pertama tiap slot secara paralel.
        for (slot in newSlots) launchForSlot(slot)
    }

    /** Luncurkan batch berikutnya untuk [slot] jika ada dan slot sedang bebas. */
    private fun launchForSlot(slot: Int) {
        if (status.value != BulkFlowStatus.RUNNING) return
        if (inFlightSlots.value.contains(slot)) return
        val queue = slotQueues[slot] ?: return
        val pos = slotCursor[slot] ?: 0
        if (pos >= queue.size) return
        val batchIndex = queue[pos]
        val batch = batches.value.getOrNull(batchIndex) ?: return
        val l = launcher ?: return
        slotCursor[slot] = pos + 1
        inFlightSlots.value = inFlightSlots.value + slot
        l.invoke(batch, slot)
    }

    /** Dipanggil saat browser activity kembali (OK = sukses, selain itu = gagal/dibatalkan). */
    fun onBrowserReturned(batchIndex: Int, success: Boolean, urls: List<String>) {
        if (status.value != BulkFlowStatus.RUNNING) return
        if (batchIndex < 0) return
        // Hasil yang sama bisa datang dua kali (broadcast + activity result).
        if (results.any { it.index == batchIndex }) return
        val slot = slotFor(batchIndex)
        inFlightSlots.value = inFlightSlots.value - slot
        results.add(BulkBatchResult(batchIndex, success, slot, urls))
        if (success) doneImages.value += urls.size
        // Ganti hasil yang sudah ada dengan indeks sama (jika re-run) agar tetap berurutan.
        val sorted = results.sortedBy { it.index }
        results.clear()
        results.addAll(sorted)
        // Lanjutkan ke batch berikutnya pada slot ini (masih paralel dengan slot lain).
        launchForSlot(slot)
        if (status.value == BulkFlowStatus.RUNNING && inFlightSlots.value.isEmpty() &&
            results.size >= batches.value.size
        ) {
            status.value = BulkFlowStatus.DONE
        }
    }

    fun cancel() {
        if (status.value != BulkFlowStatus.RUNNING) return
        status.value = BulkFlowStatus.CANCELLED
        inFlightSlots.value = emptySet()
    }

    fun reset() {
        status.value = BulkFlowStatus.IDLE
        totalTarget.value = 0
        doneImages.value = 0
        results.clear()
        inFlightSlots.value = emptySet()
        slotQueues.clear()
        slotCursor.clear()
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
    val maxAccounts = remember(planCode, planName, maxBulkAccounts) {
        minOf(BulkFlowConfig.maxAccounts(planCode, planName, maxBulkAccounts), BulkFlowConfig.MAX_SLOTS)
    }

    // Satu sistem generate tunggal (bukan daftar item #1/#2/#3): satu set
    // parameter, referensi, dan prompt yang di-generate ke semua akun terpilih.
    val item = remember { mutableStateOf(BulkFlowItem()) }
    val selectedSlots = remember { mutableStateListOf<Int>() }
    // Runtime yang berjalan selama proses (detik).
    var elapsedSec by remember { mutableStateOf(0) }
    // Bagian akun Google dibuat kolaps: klik header untuk lihat daftar email.
    var accountsExpanded by remember { mutableStateOf(false) }

    // Opsi OUTPUT sesuai paket langganan (centang = sesuai paket, lain di-grey).
    val outputOptions = remember(planCode, planName) { BulkFlowConfig.outputOptions(planCode, planName) }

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
        BulkFlowController.bindLauncher { batch, slot ->
            val intent = buildBulkTaskIntent(context, slot, batch)
            taskLauncher.launch(intent)
        }
        onDispose { BulkFlowController.bindLauncher(null) }
    }

    // Pilih akun pertama otomatis; bersihkan slot yang sudah tidak ada.
    LaunchedEffect(accounts) {
        selectedSlots.removeAll { slot -> accounts.none { it.slot == slot } }
        if (selectedSlots.isEmpty() && accounts.isNotEmpty()) {
            selectedSlots.add(accounts.first().slot)
        }
    }

    val running = BulkFlowController.isRunning
    val done = BulkFlowController.status.value == BulkFlowStatus.DONE
    val cancelled = BulkFlowController.status.value == BulkFlowStatus.CANCELLED
    val busy = running || done || cancelled

    // Runtime yang berjalan selama proses generate (detik), berhenti saat selesai.
    LaunchedEffect(running) {
        if (running) {
            elapsedSec = 0
            while (BulkFlowController.isRunning) {
                delay(1_000)
                elapsedSec += 1
            }
        }
    }
    val runtimeLabel = String.format("%02d:%02d", elapsedSec / 60, elapsedSec % 60)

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
                notify("Bulk dimulai: $batches batch, $target gambar, $slots akun aktif.")
            }
            BulkFlowStatus.DONE -> {
                val doneCount = BulkFlowController.doneImages.value
                notify("Bulk selesai: $doneCount gambar tersimpan di History.", true)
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
                notify("Batch #${r.index + 1} selesai: ${r.urls.size} gambar.")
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
            val newOnes = uris.filterNot { cur.references.contains(it) }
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
            selectedSlots.add(slot)
            // Syarat generate video: credit minimal 10. Image tetap bisa.
            if (item.value.type == BulkFlowType.VIDEO) {
                val acc = accounts.firstOrNull { it.slot == slot }
                if (acc?.creditNumber?.let { it in 0 until GoogleFlowAccountStore.MIN_CREDIT_FOR_VIDEO } == true) {
                    notify("Credit tidak cukup (${acc.creditNumber} < ${GoogleFlowAccountStore.MIN_CREDIT_FOR_VIDEO}). Akun #${slot + 1} tidak dapat buat video; Image masih tersedia.", true)
                }
            }
        }
    }

    fun runBulk() {
        if (!hasActiveSubscription) {
            onRequireSubscription()
            return
        }
        if (item.value.prompt.isBlank()) return
        // Syarat generate video: setiap akun terpilih minimal credit 10. Image tetap bisa.
        if (item.value.type == BulkFlowType.VIDEO) {
            val lowCredit = selectedSlots.mapNotNull { slot ->
                accounts.firstOrNull { it.slot == slot }
            }.filter { it.creditNumber in 0 until GoogleFlowAccountStore.MIN_CREDIT_FOR_VIDEO }
            if (lowCredit.isNotEmpty()) {
                notify("Credit tidak cukup di akun ${lowCredit.joinToString(", ") { "#" + (it.slot + 1) + " (${it.creditNumber})" }} < ${GoogleFlowAccountStore.MIN_CREDIT_FOR_VIDEO}. Generate video dihentikan; Image masih tersedia.", true)
                return
            }
        }
        BulkFlowController.start(listOf(item.value), selectedSlots.toList())
        elapsedSec = 0
    }

    Column(
        Modifier.fillMaxSize().background(BulkBg).padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onBack, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.ArrowBack, null, tint = BulkAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text("KEMBALI", color = BulkAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text("GOOGLE FLOW", color = BulkAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        Text("BULK FLOW STUDIO", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(
            "Satu sistem generate untuk semua akun terpilih. Centang akun, upload referensi, set parameter — sistem mengerjakan generate dan menampilkan hasil yang sukses di-download.",
            color = BulkMuted, fontSize = 10.sp
        )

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

            Card(colors = CardDefaults.cardColors(containerColor = BulkPanel), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Status + runtime
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (running) {
                            BulkProcessAnimation(modifier = Modifier.size(18.dp))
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
                                color = if (running) BulkAccent else if (done) BulkOk else BulkBad,
                                fontWeight = FontWeight.Bold, fontSize = 12.sp
                            )
                            Text(
                                if (running) "Runtime: $runtimeLabel" else "Dikerjakan oleh sistem",
                                color = BulkMuted, fontSize = 9.sp
                            )
                        }
                        Text("$succ ✓ • $fail ✗", color = BulkMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }

                    // Animasi premium blok kecil selama proses berjalan
                    if (running) {
                        BulkProcessBlocks(
                            activeSlots = BulkFlowController.inFlightSlots.value.size,
                            runtime = runtimeLabel
                        )
                    }

                    // Progress bar
                    if (totalTarget > 0) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = BulkAccent,
                            trackColor = Color(0xFF24242B),
                            strokeCap = StrokeCap.Round
                        )
                        Text(
                            "$doneImages / $totalTarget gambar • $totalBatches batch • " +
                                "${BulkFlowController.inFlightSlots.value.size} akun aktif",
                            color = BulkMuted, fontSize = 9.sp
                        )
                    }

                    // ── LIST HASIL YANG SUKSES DI-DOWNLOAD ───────────────────────
                    if (successResults.isNotEmpty()) {
                        Text("HASIL YANG SUKSES DI-DOWNLOAD (${successResults.size})",
                            color = BulkAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Surface(color = Color(0xFF1B1B22), shape = RoundedCornerShape(10.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                successResults.forEach { r ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.CheckCircle, null, tint = BulkOk, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.size(8.dp))
                                        Text(
                                            "Batch #${r.index + 1} • Akun #${r.slot + 1} • ${r.urls.size} gambar",
                                            color = Color.White, fontSize = 9.sp, modifier = Modifier.weight(1f)
                                        )
                                        Text("✓", color = BulkOk, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    } else if (running) {
                        Text("Sistem sedang mengerjakan… hasil akan muncul di list di bawah saat sukses di-download.",
                            color = BulkMuted, fontSize = 9.sp)
                    }

                    if (done || cancelled) {
                        Text(
                            if (cancelled) "Generate dihentikan. Hasil yang sudah selesai tersimpan di History."
                            else "Semua batch selesai. $doneImages gambar tersimpan di History.",
                            color = BulkMuted, fontSize = 9.sp
                        )
                    }

                    if (running) {
                        TextButton(
                            onClick = { BulkFlowController.cancel() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Stop, null, tint = BulkBad, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.size(5.dp))
                            Text("BATALKAN GENERATE", color = BulkBad, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = {
                                BulkFlowController.reset()
                                elapsedSec = 0
                            },
                            modifier = Modifier.fillMaxWidth().height(38.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BulkPanelAlt),
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            Text("SIAPKAN LAGI", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // ── AKUN GOOGLE FLOW (kolaps: klik header untuk lihat daftar email) ──────
        if (!busy) {
            Card(colors = CardDefaults.cardColors(containerColor = BulkPanel), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { accountsExpanded = !accountsExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.AccountCircle, null, tint = BulkAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("AKUN GOOGLE FLOW", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${selectedSlots.size}/$maxAccounts dipilih", color = BulkAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Icon(
                            Icons.Default.ExpandMore, null, tint = BulkMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (accounts.isEmpty()) {
                        Text(
                            "Belum ada akun. Tambahkan melalui menu AKUN → Google Flow.",
                            color = BulkMuted, fontSize = 10.sp
                        )
                    } else if (accountsExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            accounts.forEach { account ->
                                val checked = selectedSlots.contains(account.slot)
                                val disabled = !checked && selectedSlots.size >= maxAccounts
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(Color(0xFF1A1A20), RoundedCornerShape(8.dp))
                                        .clickable(enabled = !busy && !disabled) { toggleSlot(account.slot) }
                                        .padding(horizontal = 9.dp, vertical = 6.dp),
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
                                        Text("Credit: " + (account.creditNumber.takeIf { it >= 0 }?.toString() ?: "—"), color = BulkAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Text("#${account.slot + 1}", color = BulkMuted, fontSize = 8.sp)
                                }
                            }
                        }
                        Text(
                            "Centang akun mana saja yang akan digunakan (maks $maxAccounts sesuai paket). " +
                                "Satu sistem generate dijalankan ke semua akun terpilih secara paralel.",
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
                outputOptions = outputOptions,
                onChange = ::updateItem,
                onAddReference = {
                    refPicker.launch(arrayOf("image/*", "video/*"))
                }
            )
        }

        // ── Generate ─────────────────────────────────────────────────────────────
        if (!busy) {
            val canGenerate = hasActiveSubscription && selectedSlots.isNotEmpty() &&
                item.value.prompt.isNotBlank()
            Button(
                onClick = ::runBulk,
                enabled = canGenerate,
                modifier = Modifier.fillMaxWidth().height(43.dp),
                contentPadding = PaddingValues(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BulkAccent, disabledContainerColor = Color(0xFF633035)
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("HASILKAN GENERATE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            if (!hasActiveSubscription) {
                Text(
                    "Bulk Flow memerlukan langganan aktif. Lakukan langganan untuk menggunakan skill ini.",
                    color = BulkBad, fontSize = 9.sp
                )
            }
        }
    }
}

/** Animasi premium blok kecil saat generate berjalan. */
@Composable
private fun BulkProcessAnimation(modifier: Modifier = Modifier) {
    val phase = remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            phase.value = 0f
            delay(450)
            phase.value = 1f
            delay(450)
        }
    }
    val size = 10.dp + 4.dp * phase.value
    Box(
        modifier,
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = BulkAccent, shape = RoundedCornerShape(50),
            modifier = Modifier.size(size)
        ) {
            Box(
                Modifier.size(size),
                contentAlignment = Alignment.Center
            ) {
                Text("✓", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Baris blok kecil beranimasi yang mengalir, menunjukkan sistem sedang bekerja. */
@Composable
private fun BulkProcessBlocks(activeSlots: Int, runtime: String) {
    val wave = remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            wave.value = 0f
            delay(700)
            wave.value = 1f
            delay(700)
        }
    }
    val blocks = 16
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(blocks) { i ->
            val phase = (wave.value + i.toFloat() / blocks) % 1f
            val h = 4.dp + (10.dp * phase)
            val alpha = 0.3f + 0.7f * phase
            Spacer(
                Modifier.size(6.dp).height(h)
                    .background(BulkAccent.copy(alpha = alpha), RoundedCornerShape(3.dp))
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            "runtime $runtime • $activeSlots akun aktif",
            color = BulkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold
        )
    }
}

/** Satu sistem generate: tipe, model, rasio, output, referensi, prompt. */
@Composable
private fun BulkGenerateCard(
    item: BulkFlowItem,
    editable: Boolean,
    outputOptions: List<BulkOutputOption>,
    onChange: (BulkFlowItem) -> Unit,
    onAddReference: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = BulkPanel),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Tune, null, tint = BulkAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(7.dp))
                Text("PARAMETER GENERATE", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }

            // Tipe
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(BulkFlowType.IMAGE, BulkFlowType.VIDEO).forEach { option ->
                    FilterChip(
                        selected = item.type == option,
                        onClick = {
                            if (!editable) return@FilterChip
                            val model = if (option == BulkFlowType.IMAGE) BULK_IMAGE_MODELS.first() else BULK_VIDEO_MODELS.first()
                            val ratio = if (option == BulkFlowType.IMAGE) "9:16" else "9:16"
                            onChange(item.copy(type = option, model = model, ratio = ratio))
                        },
                        label = {
                            Text(
                                if (option == BulkFlowType.IMAGE) "Image" else "Video", fontSize = 10.sp
                            )
                        },
                        enabled = editable,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                            selectedLabelColor = Color.White, labelColor = BulkMuted
                        )
                    )
                }
            }

            // Model
            BulkModelDropdown(
                selectedModel = item.model,
                models = if (item.type == BulkFlowType.IMAGE) BULK_IMAGE_MODELS else BULK_VIDEO_MODELS,
                enabled = editable,
                onModelSelected = { onChange(item.copy(model = it)) }
            )

            // Rasio
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                (if (item.type == BulkFlowType.IMAGE) BULK_IMAGE_RATIOS else BULK_VIDEO_RATIOS).forEach { ratio ->
                    FilterChip(
                        selected = item.ratio == ratio,
                        onClick = { if (editable) onChange(item.copy(ratio = ratio)) },
                        label = { Text(ratio, fontSize = 9.sp) },
                        enabled = editable,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                            selectedLabelColor = Color.White, labelColor = BulkMuted
                        )
                    )
                }
            }

            // Output — sesuai paket langganan (centang = sesuai paket, turbo bisa diketik)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("OUTPUT", color = BulkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.size(6.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (outputOptions.isEmpty()) {
                        // Paket tidak dikenal → fallback pilihan 1..4 seperti sebelumnya.
                        (1..4).forEach { out ->
                            FilterChip(
                                selected = item.output == out,
                                onClick = { if (editable) onChange(item.copy(output = out)) },
                                label = { Text(out.toString(), fontSize = 10.sp) },
                                enabled = editable,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                                    selectedLabelColor = Color.White, labelColor = BulkMuted
                                )
                            )
                        }
                    } else {
                        outputOptions.forEach { option ->
                            val selected = option.enabled && when {
                                option.custom -> item.customOutput.isNotBlank() ||
                                    item.output == 0
                                else -> item.output == option.value
                            }
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (!editable || !option.enabled) return@FilterChip
                                    if (option.custom) {
                                        // Turbo: kosongi output chip, biarkan diketik.
                                        onChange(item.copy(output = 0, customOutput = ""))
                                    } else {
                                        onChange(item.copy(output = option.value ?: 1, customOutput = ""))
                                    }
                                },
                                label = { Text(option.label, fontSize = 10.sp) },
                                enabled = editable && option.enabled,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BulkAccent.copy(alpha = 0.2f),
                                    selectedLabelColor = Color.White, labelColor = BulkMuted
                                )
                            )
                        }
                        val turbo = outputOptions.firstOrNull { it.custom }
                        if (turbo != null && (item.customOutput.isNotBlank() || item.output == 0)) {
                            OutlinedTextField(
                                value = item.customOutput,
                                onValueChange = { if (editable) onChange(item.copy(customOutput = it)) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Jumlah gambar (turbo, ketik sendiri)", fontSize = 10.sp) },
                                placeholder = { Text("Misal: 50", fontSize = 10.sp) },
                                singleLine = true,
                                enabled = editable,
                                shape = RoundedCornerShape(10.dp),
                                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = BulkAccent,
                                    unfocusedBorderColor = Color(0xFF44444D),
                                    focusedLabelColor = BulkAccent,
                                    unfocusedLabelColor = BulkMuted
                                )
                            )
                        }
                        val activeNote = outputOptions.firstOrNull {
                            it.enabled && (if (it.custom) item.customOutput.isNotBlank() || item.output == 0
                            else item.output == it.value)
                        }?.note
                        if (activeNote != null) {
                            Text(activeNote, color = BulkMuted, fontSize = 8.sp)
                        }
                    }
                }
            }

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
                label = { Text("Prompt", fontSize = 11.sp) },
                placeholder = { Text("Instruksi gambar/video untuk item ini...", fontSize = 10.sp) },
                minLines = 2,
                maxLines = 4,
                enabled = editable,
                shape = RoundedCornerShape(10.dp)
            )
            Text("${item.prompt.length} karakter", color = BulkMuted, fontSize = 9.sp, modifier = Modifier.align(Alignment.End))
        }
    }
}

/** Referensi per item: tambah, daftar, dan penanda @imageN yang menyisip ke prompt. */
@Composable
private fun BulkReferenceSection(
    item: BulkFlowItem,
    editable: Boolean,
    onChange: (BulkFlowItem) -> Unit,
    onAdd: () -> Unit
) {
    if (item.references.isEmpty()) {
        Button(
            onClick = onAdd,
            enabled = editable,
            modifier = Modifier.fillMaxWidth().height(34.dp),
            contentPadding = PaddingValues(6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
            shape = RoundedCornerShape(9.dp)
        ) {
            Icon(Icons.Default.Add, null, modifier = Modifier.size(14.dp), tint = BulkAccent)
            Spacer(Modifier.size(5.dp))
            Text("UPLOAD REFERENSI (dari mana saja)", fontSize = 9.sp)
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item.referenceNames.forEachIndexed { i, name ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Image, null, tint = BulkAccent, modifier = Modifier.size(13.dp))
                Spacer(Modifier.size(5.dp))
                Text(name, color = BulkMuted, fontSize = 9.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            item.referenceNames.forEachIndexed { i, name ->
                val tag = "@image${i + 1}"
                FilterChip(
                    selected = item.prompt.contains(tag, ignoreCase = true),
                    onClick = {
                        if (editable) {
                            val next = if (item.prompt.isBlank()) tag else item.prompt.trimEnd() + " " + tag
                            onChange(item.copy(prompt = next))
                        }
                    },
                    label = { Text("$tag • ${name.take(14)}", fontSize = 8.sp) },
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
            modifier = Modifier.fillMaxWidth().height(32.dp),
            contentPadding = PaddingValues(5.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF292930)),
            shape = RoundedCornerShape(9.dp)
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
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF44444D))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(selectedModel, color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ExpandMore, null, tint = BulkAccent, modifier = Modifier.size(16.dp))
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
private fun buildBulkTaskIntent(context: Context, slot: Int, batch: BulkBatch): Intent {
    val item = batch.item
    val account = GoogleFlowAccountStore.load(context).firstOrNull { it.slot == slot }
    val accountLabel = account?.email?.ifBlank { "Akun #${slot + 1}" } ?: "Akun #${slot + 1}"
    val duration = if (item.type == BulkFlowType.VIDEO) {
        if (item.model.startsWith("Veo")) "8" else "10"
    } else ""
    val taskJson = JSONObject()
        .put("taskId", UUID.randomUUID().toString())
        .put("type", item.type.name)
        .put("model", item.model)
        .put("ratio", item.ratio)
        .put("output", batch.output)
        .put("duration", duration)
        .put("prompt", item.prompt.trim())
        .put("account", accountLabel)
        .put("accountSlot", slot)
        .put("references", JSONArray(item.references.map { it.toString() }))
        .put("referenceNames", JSONArray(item.referenceNames))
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
