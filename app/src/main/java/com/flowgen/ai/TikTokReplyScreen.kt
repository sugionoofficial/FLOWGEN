package com.flowgen.ai

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flowgen.ai.auth.AuthRepository
import com.flowgen.ai.reply.*
import java.text.DateFormat
import java.util.Date

private val ReplyBg = Color(0xFF09090B)
private val ReplyPanel = Color(0xFF17171C)
private val ReplyMuted = Color(0xFFA5A6B2)
private val ReplyCyan = Color(0xFF39E4DB)
private val ReplyPink = Color(0xFFFF557C)

@Composable
fun TikTokDraftScreen(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val userId = AuthRepository.currentUserId()
    if (userId == null) {
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp)) {
            TextButton(onClick = onBack) { Text("Kembali") }
            Text("Login untuk menggunakan TikTok AI Reply.")
        }
        return
    }
    val factory = remember(userId) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                TikTokReplyViewModel(context.applicationContext as Application, userId) as T
        }
    }
    val vm: TikTokReplyViewModel = viewModel(key = "tiktok-reply:$userId", factory = factory)
    val s by vm.state.collectAsState()
    val locked = s.busy || s.historyBusy
    var showModels by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    BackHandler { if (!locked) onBack() }
    LaunchedEffect(s.result) { if (s.result != null) { withFrameNanos { }; scroll.animateScrollTo(scroll.maxValue) } }

    Column(
        Modifier.fillMaxSize().background(ReplyBg).padding(padding).imePadding()
            .verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = !locked) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
            Column(Modifier.weight(1f)) {
                Text("TikTok AI Reply", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("Draf cerdas. Tetap dalam kendalimu.", color = ReplyMuted, fontSize = 11.sp)
            }
            IconButton(onClick = { showHistory = true }, enabled = !locked) {
                Icon(Icons.Default.History, "Riwayat draf lokal", tint = ReplyCyan)
            }
        }
        Surface(shape = RoundedCornerShape(20.dp), color = Color.Transparent,
            border = BorderStroke(1.dp, ReplyCyan.copy(alpha = .3f))) {
            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF153638), Color(0xFF211827))))
                .padding(17.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.ChatBubbleOutline, null, tint = ReplyCyan, modifier = Modifier.size(22.dp))
                    Text("MODE DRAF / REVIEW", color = ReplyCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                }
                Text("Balas lebih relevan,\nbukan sekadar cepat.", fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                Text("Tempel komentar → buat draf → periksa → salin ke TikTok.", color = Color(0xFFD8D7E1), fontSize = 12.sp)
                Text("Alat tambahan ini hanya membuat draf manual. Untuk mengambil komentar dan mengirim balasan dari akun terhubung, kembali ke halaman utama TikTok AI Reply.",
                    color = ReplyMuted, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }

        ReplySection("01", "Komentar & konteks") {
            ReplyField(s.input.comment, { value -> vm.setInput { it.copy(comment = value) } }, "Komentar yang akan dibalas *",
                "Contoh: Kak, tersedia warna hitam?", TikTokReplyPolicy.COMMENT_LIMIT, !locked, minLines = 3)
            ReplyField(s.input.postContext, { value -> vm.setInput { it.copy(postContext = value) } }, "Konteks postingan (opsional)",
                "Caption atau ringkasan video. AI tidak membaca video dari link.", TikTokReplyPolicy.CONTEXT_LIMIT, !locked)
            ReplyField(s.input.brandFacts, { value -> vm.setInput { it.copy(brandFacts = value) } }, "Fakta produk / FAQ (opsional)",
                "Harga resmi, pilihan warna, kebijakan toko. Isi hanya fakta yang boleh dibagikan.", TikTokReplyPolicy.FACTS_LIMIT, !locked)
            OutlinedTextField(
                value = s.videoUrl, onValueChange = vm::setVideoUrl, enabled = !locked,
                label = { Text("Link postingan TikTok (opsional)", fontSize = 12.sp) },
                placeholder = { Text("https://www.tiktok.com/@akun/video/…", fontSize = 11.sp) },
                supportingText = { Text(if (s.videoUrl.isNotBlank() && TikTokReplyPolicy.videoUrl(s.videoUrl) == null)
                    "Gunakan link https postingan atau link pendek TikTok yang valid."
                    else "Hanya untuk dibuka manual; link tidak dikirim ke model AI.", fontSize = 10.sp) },
                isError = s.videoUrl.isNotBlank() && TikTokReplyPolicy.videoUrl(s.videoUrl) == null,
                singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), colors = replyFieldColors()
            )
        }

        ReplySection("02", "Atur suara balasan") {
            Text("Model AI", color = ReplyMuted, fontSize = 11.sp)
            OutlinedButton(onClick = { showModels = true }, enabled = !locked && !s.modelsLoading && s.models.isNotEmpty(),
                shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (s.modelsLoading) "Memuat model…" else s.models.firstOrNull { it.code == s.input.model }?.name
                        ?: s.result?.modelName ?: "Pilih model aktif", color = Color.White, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Default.ExpandMore, null, tint = ReplyCyan)
            }
            s.modelError?.let { Text(it, color = ReplyPink, fontSize = 11.sp, lineHeight = 16.sp) }
            TextButton(onClick = vm::reloadModels, enabled = !locked && !s.modelsLoading, contentPadding = PaddingValues(0.dp)) {
                Icon(Icons.Default.Refresh, null, Modifier.size(15.dp)); Spacer(Modifier.width(6.dp)); Text("Muat ulang model", fontSize = 11.sp)
            }
            ReplyChoices("Gaya", TikTokReplyPolicy.tones, s.input.tone, !locked) { value -> vm.setInput { it.copy(tone = value) } }
            ReplyChoices("Bahasa", TikTokReplyPolicy.languages, s.input.language, !locked) { value -> vm.setInput { it.copy(language = value) } }
        }

        Row(Modifier.fillMaxWidth().clickable(enabled = !locked) { vm.setConsent(!s.consent) }, verticalAlignment = Alignment.Top) {
            Checkbox(s.consent, { vm.setConsent(it) }, enabled = !locked, colors = CheckboxDefaults.colors(checkedColor = ReplyCyan))
            Column(Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Saya berhak memproses komentar ini dan setuju mengirim teks/konteksnya ke provider AI Cloudflare.", fontSize = 11.sp, lineHeight = 16.sp)
                Text("Hindari data pribadi atau rahasia. FLOWGEN tidak menyimpan isi draf di database server. Riwayat lokal hanya disimpan jika kamu memilih Simpan.", color = ReplyMuted, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
        s.error?.let { ReplyNotice(it, isError = true) }
        Button(onClick = vm::generate,
            enabled = !locked && !s.modelsLoading && s.models.any { it.code == s.input.model } && s.consent && s.input.comment.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ReplyCyan, contentColor = ReplyBg)) {
            if (s.busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = ReplyBg); Spacer(Modifier.width(10.dp)) }
            else { Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp)); Spacer(Modifier.width(10.dp)) }
            Text(if (s.busy) "Menyusun draf…" else if (s.result != null) "Buat alternatif baru" else "Buat draf balasan", fontWeight = FontWeight.Bold)
        }
        Text("Gratis untuk semua akun • Maks. 60 permintaan AI/hari, 4/menit (reset 00:00 UTC). Kuota provider digunakan bersama. Percobaan yang sudah dikirim ke AI tetap dihitung bila gagal.",
            color = ReplyMuted, fontSize = 10.sp, lineHeight = 15.sp)

        s.result?.let { result ->
            ReplySection("03", "Periksa sebelum digunakan") {
                Text("DRAF • BELUM DIKIRIM", color = ReplyCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                Text(result.modelName + (result.remaining?.let { " • Sisa $it permintaan hari ini" } ?: ""), color = ReplyMuted, fontSize = 10.sp)
                result.replies.forEachIndexed { index, text ->
                    Surface(onClick = { vm.selectReply(index) }, enabled = !locked,
                        color = if (s.selected == index) ReplyCyan.copy(alpha = .08f) else ReplyBg,
                        border = BorderStroke(1.dp, if (s.selected == index) ReplyCyan.copy(alpha = .6f) else Color(0xFF303039)),
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("ALTERNATIF ${index + 1}", fontSize = 9.sp, color = ReplyCyan, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                if (s.selected == index) Icon(Icons.Default.CheckCircle, "Dipilih", Modifier.size(16.dp), tint = ReplyCyan)
                            }
                            Text(text, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                }
                if (result.reviewNote.isNotBlank()) Text("Catatan AI: ${result.reviewNote}", color = Color(0xFFF3CE88), fontSize = 11.sp, lineHeight = 16.sp)
                OutlinedTextField(value = s.editedReply, onValueChange = vm::editReply, enabled = !locked,
                    label = { Text("Edit balasan pilihan", fontSize = 12.sp) }, minLines = 3, maxLines = 7,
                    supportingText = { Text("${TikTokReplyPolicy.characterCount(s.editedReply)} / ${TikTokReplyPolicy.REPLY_LIMIT} karakter • batas ringkas alat ini", fontSize = 10.sp) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), colors = replyFieldColors())
                Row(Modifier.fillMaxWidth().clickable(enabled = !locked) { vm.setReviewed(!s.reviewed) }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(s.reviewed, vm::setReviewed, enabled = !locked, colors = CheckboxDefaults.colors(checkedColor = ReplyCyan))
                    Text("Saya sudah memeriksa fakta dan nada balasan ini.", fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (TikTokReplyPolicy.canCopy(s.editedReply, s.reviewed)) {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Draf balasan TikTok", s.editedReply.trim()))
                            vm.copied()
                        }
                    }, enabled = !locked && TikTokReplyPolicy.canCopy(s.editedReply, s.reviewed), modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = ReplyCyan, contentColor = ReplyBg)) {
                        Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Salin", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = vm::saveDraft, enabled = !locked && !s.historyLoading && TikTokReplyPolicy.canCopy(s.editedReply, s.reviewed), modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Default.Save, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(if (s.historyBusy) "Menyimpan…" else "Simpan", fontSize = 12.sp)
                    }
                }
                val safeUrl = TikTokReplyPolicy.videoUrl(s.videoUrl)
                if (safeUrl != null) OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))) }
                        .onFailure { Toast.makeText(context, "Tidak ada aplikasi untuk membuka link ini.", Toast.LENGTH_SHORT).show() }
                }, enabled = !locked, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Default.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Buka postingan • kirim manual", fontSize = 12.sp)
                }
                Text("Menyalin atau membuka postingan tidak mengirim balasan. Kamu tetap perlu menempel dan menekan kirim di TikTok.", color = ReplyMuted, fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
        s.notice?.let { ReplyNotice(it) }
        s.historyError?.let { ReplyNotice(it, isError = true) }
        if (s.result != null) TextButton(onClick = vm::clearComment, enabled = !locked, modifier = Modifier.fillMaxWidth()) { Text("Tulis komentar berikutnya", color = ReplyCyan) }
        TextButton(onClick = { showHistory = true }, enabled = !locked, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.History, null, Modifier.size(17.dp)); Spacer(Modifier.width(8.dp)); Text("Draf tersimpan di perangkat (${s.history.size}/20)", fontSize = 12.sp)
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showModels) AlertDialog(onDismissRequest = { showModels = false }, containerColor = ReplyPanel,
        title = { Text("Pilih model AI", fontSize = 18.sp) },
        text = { LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text("Hanya model LLM yang ON di Admin Center → Provider. Tidak ada pergantian model otomatis.", color = ReplyMuted, fontSize = 11.sp) }
            items(s.models, key = { it.code }) { model ->
                Surface(onClick = { vm.setInput { it.copy(model = model.code) }; showModels = false }, color = if (s.input.model == model.code) ReplyCyan.copy(alpha = .1f) else ReplyBg, shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(model.name, fontSize = 12.sp, color = if (s.input.model == model.code) ReplyCyan else Color.White)
                        Text(model.code, fontSize = 9.sp, color = ReplyMuted)
                    }
                }
            }
        } }, confirmButton = { TextButton(onClick = { showModels = false }) { Text("Tutup") } })

    if (showHistory) AlertDialog(onDismissRequest = { showHistory = false }, containerColor = ReplyPanel,
        title = { Text("Draf lokal", fontSize = 18.sp) },
        text = { LazyColumn(Modifier.heightIn(max = 450.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text("Hanya akun ini, di perangkat ini. Maksimal 20 draf terbaru; tersimpan terenkripsi, tidak disinkronkan ke server. Tidak ada status terkirim.", color = ReplyMuted, fontSize = 11.sp, lineHeight = 16.sp) }
            if (s.historyLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = ReplyCyan) }
            if (s.history.isEmpty() && !s.historyLoading) item { Text("Belum ada draf tersimpan. Gunakan tombol Simpan setelah memeriksa balasan.", fontSize = 12.sp) }
            s.historyError?.let { error -> item { Text(error, color = ReplyPink, fontSize = 11.sp) } }
            items(s.history, key = { it.id }) { draft ->
                Surface(color = ReplyBg, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(draft.createdAt)), color = ReplyMuted, fontSize = 9.sp)
                        Text(draft.input.comment, fontSize = 11.sp, color = ReplyMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(draft.reply, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { vm.restoreDraft(draft); showHistory = false }, enabled = !locked) { Text("Buka draf", color = ReplyCyan, fontSize = 11.sp) }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { vm.deleteHistory(draft.id) }, enabled = !s.historyBusy) { Icon(Icons.Default.DeleteOutline, "Hapus draf", tint = ReplyPink, modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
            }
        } },
        dismissButton = { if (s.history.isNotEmpty() || s.historyError != null) TextButton(onClick = { confirmClear = true }, enabled = !s.historyBusy) { Text("Hapus semua", color = ReplyPink) } },
        confirmButton = { TextButton(onClick = { showHistory = false }) { Text("Tutup") } })
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, containerColor = ReplyPanel,
        title = { Text("Hapus seluruh draf lokal?") }, text = { Text("Draf tersimpan milik akun ini akan dihapus dari perangkat. Tidak ada komentar TikTok yang dihapus.") },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Batal") } },
        confirmButton = { TextButton(onClick = { vm.deleteHistory(); confirmClear = false }) { Text("Hapus", color = ReplyPink) } })
}

@Composable
private fun ReplySection(number: String, title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = ReplyPanel, shape = RoundedCornerShape(17.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(number, color = ReplyCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun replyFieldColors() = OutlinedTextFieldDefaults.colors(focusedBorderColor = ReplyCyan,
    unfocusedBorderColor = Color(0xFF383844), cursorColor = ReplyCyan, focusedLabelColor = ReplyCyan)

@Composable
private fun ReplyField(value: String, onChange: (String) -> Unit, label: String, hint: String, max: Int, enabled: Boolean, minLines: Int = 2) {
    OutlinedTextField(value = value, onValueChange = { if (it.length <= max) onChange(it) }, enabled = enabled,
        label = { Text(label, fontSize = 12.sp) }, placeholder = { Text(hint, fontSize = 11.sp, lineHeight = 16.sp) },
        supportingText = { Text("${value.length} / $max", fontSize = 10.sp) }, minLines = minLines, maxLines = 6,
        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(), colors = replyFieldColors())
}

@Composable
private fun ReplyChoices(label: String, choices: List<Pair<String,String>>, selected: String, enabled: Boolean, onSelect: (String) -> Unit) {
    Text(label, color = ReplyMuted, fontSize = 11.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { (key, name) ->
            Surface(onClick = { onSelect(key) }, enabled = enabled,
                color = if (key == selected) ReplyCyan.copy(alpha = .12f) else ReplyBg,
                shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, if (key == selected) ReplyCyan.copy(alpha = .5f) else Color(0xFF35353F)),
                modifier = Modifier.weight(1f)) {
                Box(Modifier.heightIn(min = 44.dp).padding(horizontal = 5.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(name, fontSize = 10.sp, color = if (key == selected) ReplyCyan else ReplyMuted)
                }
            }
        }
    }
}

@Composable
private fun ReplyNotice(text: String, isError: Boolean = false) {
    Surface(color = (if (isError) ReplyPink else ReplyCyan).copy(alpha = .08f), shape = RoundedCornerShape(12.dp)) {
        Text(text, Modifier.fillMaxWidth().padding(12.dp), color = if (isError) ReplyPink else ReplyCyan, fontSize = 11.sp, lineHeight = 17.sp)
    }
}
