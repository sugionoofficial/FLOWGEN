package com.flowgen.ai.account

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MaxAdzBulkImportPanel(
    visible: Boolean,
    onAccountsChanged: () -> Unit,
    loadSources: suspend () -> List<MaxAdzImportSource> = { MaxAdzRepository.importSources() },
    startImport: suspend (Long, List<MaxAdzImportRow>, Boolean) -> MaxAdzImportStatus = { source, rows, consent -> MaxAdzRepository.startImport(source, rows, consent) },
    readStatus: suspend (String) -> MaxAdzImportStatus = { MaxAdzRepository.importStatus(it) },
    readFile: (suspend (Uri) -> MaxAdzImportFile)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDialog by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<MaxAdzImportFile?>(null) }
    var sources by remember { mutableStateOf<List<MaxAdzImportSource>?>(null) }
    var sourceId by remember { mutableStateOf<Long?>(null) }
    var consent by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var loadingSources by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var sourceError by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<MaxAdzImportStatus?>(null) }
    var jobId by rememberSaveable { mutableStateOf("") }
    var statusError by remember { mutableStateOf("") }
    var statusRefreshing by remember { mutableStateOf(false) }

    fun loadSourceAccounts() {
        if (loadingSources) return
        scope.launch {
            loadingSources = true; sourceError = ""
            try { sources = loadSources() } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
                sourceError = maxAdzImportError(failure.message)
            } finally { loadingSources = false }
        }
    }
    val rows = file?.rows.orEmpty()
    val matching = matchingMaxAdzImportSources(rows, sources.orEmpty())
    LaunchedEffect(rows, sources) {
        if (sourceId == null || matching.none { it.id == sourceId }) sourceId = autoMaxAdzImportSource(rows, sources.orEmpty())
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            reading = true; error = ""; file = null; sourceId = null; consent = false
            try {
                file = withContext(Dispatchers.IO) { readFile?.invoke(uri) ?: readMaxAdzImportFile(context, uri) }
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
                error = failure.message ?: "File CSV tidak bisa dibaca."
            } finally { reading = false }
        }
    }
    fun pick() {
        if (reading || starting) return
        try { picker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }
        catch (_: Exception) { error = "Tidak dapat membuka pemilih file CSV." }
    }

    suspend fun refreshJob(id: String) {
        if (statusRefreshing) return
        statusRefreshing = true
        try {
            val previous = job
            val next = readStatus(id)
            job = next.copy(alreadyStaged = previous?.alreadyStaged == true || next.alreadyStaged)
            statusError = ""
            if (previous == null && next.imported > 0 || previous != null && (previous.imported != next.imported || previous.noCredit != next.noCredit || (previous.running && !next.running))) onAccountsChanged()
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            statusError = maxAdzImportError(failure.message)
        } finally { statusRefreshing = false }
    }
    LaunchedEffect(jobId, visible) {
        if (!visible || jobId.isBlank()) return@LaunchedEffect
        while (true) {
            refreshJob(jobId)
            val current = job
            if (current != null && !current.running) break
            delay(5_000)
        }
    }

    if (!visible) return
    Spacer(Modifier.height(10.dp))
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MzOrange.copy(alpha = 0.12f))
            .border(1.dp, MzOrange.copy(alpha = 0.65f), RoundedCornerShape(9.dp))
            .clickable {
                showDialog = true; error = ""; consent = false
                if (sources == null) loadSourceAccounts()
            }
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag("maxadz_import_open")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.UploadFile, null, tint = MzOrange, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("UPLOAD CSV • IMPOR AKUN MASAL", color = MzOrange, fontSize = 11.sp, fontWeight = FontWeight.Black)
                Text("Akun yang sudah ada tidak diubah. Password tidak diunggah.", color = MzMuted, fontSize = 9.sp)
            }
        }
    }

    if (job == null && statusError.isNotBlank()) Text(statusError, color = MzRed, fontSize = 9.sp, modifier = Modifier.padding(top = 6.dp))
    job?.let { current ->
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MzFieldDark)
                .border(1.dp, MzOutlineDark, RoundedCornerShape(9.dp)).padding(10.dp)
                .testTag("maxadz_import_status"),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (current.state) { "completed" -> "Impor selesai"; "halted" -> "Impor dihentikan"; else -> "Impor sedang berjalan…" },
                    color = if (current.state == "halted") MzRed else MzOrange,
                    fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { scope.launch { refreshJob(current.jobId) } }, enabled = !statusRefreshing, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Refresh, "Perbarui status impor", tint = MzMuted, modifier = Modifier.size(16.dp))
                }
            }
            Text("${current.total} total • ${current.imported} baru • ${current.existing} sudah ada • ${current.pending} menunggu", color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp)
            Text("${current.verifying} sedang dicek • ${current.failed} gagal • ${current.unknown} belum pasti • ${current.noCredit} tanpa kredit", color = MzMuted, fontSize = 9.sp)
            Text("Kredit terverifikasi: ${current.verifiedCredits}", color = MzOrange, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            if (current.alreadyStaged) Text("CSV ini sudah pernah diproses. Status lama ditampilkan; tidak diulang.", color = MzMuted, fontSize = 9.sp)
            if (current.state == "halted") Text(maxAdzImportLastCode(current.lastCode).ifBlank { "Impor dihentikan; akun yang tersisa tidak diulang otomatis." }, color = MzRed, fontSize = 9.sp)
            if (statusError.isNotBlank()) Text(statusError, color = MzRed, fontSize = 9.sp)
        }
    }

    if (showDialog) {
        val canStart = rows.isNotEmpty() && sourceId != null && matching.any { it.id == sourceId } && consent && !starting && !reading
        MaxAdzImportDialog(
            fileName = file?.name.orEmpty(), rows = rows, sources = matching, sourcesLoaded = sources != null,
            selectedSource = sourceId, consent = consent, reading = reading, loadingSources = loadingSources,
            starting = starting, error = error, sourceError = sourceError, canStart = canStart,
            onPick = ::pick, onRetrySources = ::loadSourceAccounts,
            onSource = { sourceId = it; consent = false }, onConsent = { consent = it },
            onDismiss = { if (!starting && !reading) showDialog = false },
            onStart = {
                val source = sourceId
                if (!starting && canStart && source != null) scope.launch {
                    starting = true; error = ""
                    try {
                        val next = startImport(source, rows, consent)
                        job = next; jobId = next.jobId; statusError = ""; showDialog = false
                        file = null; sourceId = null; consent = false
                        onAccountsChanged()
                    } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
                        error = maxAdzImportError(failure.message)
                    } finally { starting = false }
                }
            }
        )
    }
}

@Composable
internal fun MaxAdzImportDialog(
    fileName: String,
    rows: List<MaxAdzImportRow>,
    sources: List<MaxAdzImportSource>,
    sourcesLoaded: Boolean,
    selectedSource: Long?,
    consent: Boolean,
    reading: Boolean,
    loadingSources: Boolean,
    starting: Boolean,
    error: String,
    sourceError: String,
    canStart: Boolean,
    onPick: () -> Unit,
    onRetrySources: () -> Unit,
    onSource: (Long) -> Unit,
    onConsent: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onStart: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MzFieldDark, titleContentColor = androidx.compose.ui.graphics.Color.White,
        textContentColor = MzMuted,
        title = { Text("Impor akun MaxAdz", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pilih CSV berisi email akun yang sudah terdaftar di MaxAdz. Maksimal 200 akun; kolom email wajib, kolom reported_credits opsional (jika tidak ada, dicatat 0).", fontSize = 11.sp, lineHeight = 16.sp)
                Text("Contoh: email,reported_credits\nakun@example.com,300", color = MzOrange, fontSize = 10.sp)
                Text("Jangan unggah password atau token. Impor memakai sandi tersimpan dari akun sumber yang emailnya ada di file dan harus aktif. Akun yang sudah ada tidak diubah.", fontSize = 10.sp, lineHeight = 15.sp)
                OutlinedButton(onClick = onPick, enabled = !reading && !starting, modifier = Modifier.testTag("maxadz_import_pick")) {
                    Icon(Icons.Default.UploadFile, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (fileName.isBlank()) "PILIH FILE CSV" else "GANTI FILE CSV", color = MzOrange, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (reading) Text("Membaca CSV…", color = MzOrange, fontSize = 10.sp)
                if (fileName.isNotBlank()) Text(fileName, color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (rows.isNotEmpty()) {
                    Text("${rows.size} email valid", color = MzOrange, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    rows.take(3).forEach { Text(it.email, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (rows.size > 3) Text("+${rows.size - 3} email lainnya", fontSize = 10.sp)
                    Text("Kredit CSV hanya catatan. Saldo aktual diperiksa sebelum akun baru diaktifkan.", fontSize = 9.sp)
                }
                if (loadingSources) Text("Memuat akun sumber…", color = MzOrange, fontSize = 10.sp)
                if (sourceError.isNotBlank()) {
                    Text(sourceError, color = MzRed, fontSize = 10.sp)
                    TextButton(onClick = onRetrySources, enabled = !loadingSources) { Text("COBA LAGI", color = MzOrange, fontSize = 10.sp) }
                }
                if (rows.isNotEmpty() && sourcesLoaded && sourceError.isBlank()) {
                    if (sources.isEmpty()) Text("Tidak ada akun sumber yang cocok di CSV. Sertakan email akun aktif yang sudah menyimpan sandi.", color = MzRed, fontSize = 10.sp)
                    else {
                        Text("Akun sumber (sandi tersimpan):", color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        sources.forEach { source ->
                            Row(Modifier.fillMaxWidth().clickable(enabled = !starting) { onSource(source.id) }.testTag("maxadz_import_source_${source.id}"), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedSource == source.id, onClick = { onSource(source.id) }, enabled = !starting,
                                    colors = RadioButtonDefaults.colors(selectedColor = MzOrange, unselectedColor = MzMuted))
                                Column(Modifier.weight(1f)) {
                                    Text(if (source.label.isBlank()) "ID ${source.id}" else "${source.label} • ID ${source.id}", color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(source.email, color = MzMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().clickable(enabled = !starting) { onConsent(!consent) }.testTag("maxadz_import_consent_row"), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = consent, onCheckedChange = onConsent, enabled = !starting,
                                colors = CheckboxDefaults.colors(checkedColor = MzOrange, uncheckedColor = MzMuted, checkmarkColor = MzInkDark), modifier = Modifier.testTag("maxadz_import_consent"))
                            Text("Saya berwenang dan mengizinkan penggunaan sandi tersimpan akun sumber untuk email di file ini.", color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp, lineHeight = 15.sp)
                        }
                    }
                }
                if (error.isNotBlank()) Text(error, color = MzRed, fontSize = 10.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = onStart, enabled = canStart, modifier = Modifier.testTag("maxadz_import_start")) {
                Text(if (starting) "MEMULAI…" else "MULAI IMPOR", color = if (canStart) MzOrange else MzMuted, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !starting && !reading) { Text("TUTUP", color = MzMuted) } }
    )
}
