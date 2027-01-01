package com.flowgen.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flowgen.ai.mail.MailAccount
import com.flowgen.ai.mail.MailAlias
import com.flowgen.ai.mail.MailConfig
import com.flowgen.ai.mail.MailEngine
import com.flowgen.ai.mail.MailMessage
import com.flowgen.ai.mail.MailVault
import com.flowgen.ai.mail.SimpleLogin
import com.flowgen.ai.mail.SimpleLoginAlias
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val MailPanel = Color(0xFF17171C)
private val MailCard = Color(0xFF202027)
private val MailMuted = Color(0xFF96969F)
private val MailCyan = Color(0xFF22D3EE)
private val MailMagenta = Color(0xFFE879F9)
private val MailGreen = Color(0xFF39FF88)
private val MailRed = Color(0xFFFF3B47)
private val MailWarn = Color(0xFFFFB454)

private enum class MailTab(val label: String, val icon: ImageVector) {
    Generate("Generate", Icons.Default.AlternateEmail),
    Inbox("Inbox", Icons.Default.Inbox),
    Alias("Alias", Icons.Default.DeleteOutline),
    Data("Data", Icons.Default.Key)
}

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label disalin: $text", Toast.LENGTH_SHORT).show()
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

private fun fmtDate(ms: Long): String =
    if (ms <= 0) "" else SimpleDateFormat("dd MMM HH:mm", Locale("id", "ID")).format(Date(ms))

/**
 * Tools → Mail. Port "GENERATE MAIL by Sugiono Official" (Tempmail-MCP)
 * ke APK — tanpa server Python:
 *  - Generate : alias Tag+ (user+tag@gmail.com) atau SimpleLogin (acak), lalu
 *               menunggu pesan masuk & menampilkan KODE verifikasi.
 *  - Inbox    : diagnosis inbox asli (Inbox / Spam / Sampah / All Mail).
 *  - Alias    : daftar & hapus alias SimpleLogin (satu / semua) + riwayat Tag+.
 *  - Data     : akun Gmail (App Password) & API key SimpleLogin — terenkripsi
 *               di perangkat ini.
 */
@Composable
internal fun MailToolScreen(padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    var config by remember { mutableStateOf(MailVault.load(context)) }
    var aliases by remember { mutableStateOf(MailVault.aliases(context)) }
    var tab by remember { mutableStateOf(if (config.accounts.isEmpty()) MailTab.Data else MailTab.Generate) }
    var opened by remember { mutableStateOf<Pair<MailAccount, MailMessage>?>(null) }
    // Alias aktif di tab Generate (bertahan saat pindah tab).
    var current by remember { mutableStateOf(aliases.firstOrNull()) }
    val scope = rememberCoroutineScope()

    DisposableEffect(Unit) { onDispose { scope.launch { runCatching { MailEngine.disconnect() } } } }

    fun updateConfig(c: MailConfig) {
        MailVault.save(context, c)
        config = c
    }

    Column(
        Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(9.dp)).clickable { onBack() }.padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.ArrowBack, "Kembali", tint = MailCyan, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text("Kembali ke Alat", color = MailCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        MailHeader(config)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MailTab.entries.forEach { t ->
                val active = t == tab
                Row(
                    Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(9.dp))
                        .background(
                            if (active) Brush.horizontalGradient(listOf(MailMagenta, MailCyan))
                            else Brush.horizontalGradient(listOf(MailPanel, MailPanel))
                        )
                        .clickable { tab = t },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(t.icon, null, tint = if (active) Color(0xFF0B0B10) else Color.White, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        t.label, color = if (active) Color(0xFF0B0B10) else Color.White, fontSize = 10.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1
                    )
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (tab) {
                MailTab.Generate -> MailGenerateTab(
                    config = config,
                    aliases = aliases,
                    current = current,
                    onCurrent = { current = it },
                    onAliasesChanged = { aliases = it },
                    onOpen = { acc, m -> opened = acc to m },
                    onGoData = { tab = MailTab.Data }
                )
                MailTab.Inbox -> MailInboxTab(config, onOpen = { acc, m -> opened = acc to m }, onGoData = { tab = MailTab.Data })
                MailTab.Alias -> MailAliasTab(
                    config = config,
                    aliases = aliases,
                    onAliasesChanged = {
                        aliases = it
                        if (current != null && it.none { a -> a.email.equals(current?.email, true) }) current = it.firstOrNull()
                    },
                    onGoData = { tab = MailTab.Data }
                )
                MailTab.Data -> MailDataTab(config, onChange = { updateConfig(it) })
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    opened?.let { (acc, msg) ->
        MailMessageDialog(account = acc, initial = msg, onDismiss = { opened = null })
    }
}

// ---- Header -------------------------------------------------------------------

@Composable
private fun MailHeader(config: MailConfig) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2A1238), Color(0xFF14141B), Color(0xFF0D2A33))))
            .border(1.dp, Brush.linearGradient(listOf(MailMagenta, MailCyan)), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Brush.linearGradient(listOf(MailMagenta, MailCyan))),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Email, null, tint = Color(0xFF0B0B10), modifier = Modifier.size(17.dp)) }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text("GENERATE MAIL", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
                Text("by Sugiono Official · Tempmail-MCP · Dua Mode Generate", color = MailGreen, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusChip("${config.accounts.size} Gmail", config.accounts.isNotEmpty())
            StatusChip(if (config.simpleLoginKey.isNotBlank()) "SimpleLogin ✓" else "SimpleLogin ✗", config.simpleLoginKey.isNotBlank())
            config.inboxAccount?.let { StatusChip("Inbox: " + it.email.substringBefore('@'), true) }
        }
    }
}

@Composable
private fun StatusChip(text: String, ok: Boolean) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.07f)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (ok) MailGreen else MailMuted))
        Spacer(Modifier.width(4.dp))
        Text(text, color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- Shared bits --------------------------------------------------------------

@Composable
private fun MailBlock(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MailPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(title, color = MailCyan, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.1.sp)
        content()
    }
}

@Composable
private fun GradientButton(
    text: String,
    busy: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier.height(38.dp).clip(RoundedCornerShape(10.dp))
            .background(
                if (enabled) Brush.horizontalGradient(listOf(MailMagenta, MailCyan))
                else Brush.horizontalGradient(listOf(MailCard, MailCard))
            )
            .clickable(enabled = enabled && !busy) { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (busy) {
            CircularProgressIndicator(color = Color(0xFF0B0B10), strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, color = if (enabled) Color(0xFF0B0B10) else MailMuted, fontSize = 12.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun SmallButton(text: String, icon: ImageVector? = null, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(7.dp)).background(MailCard).clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) tint else MailMuted, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = if (enabled) tint else MailMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MailField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    password: Boolean = false,
    singleLine: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label, fontSize = 10.sp) },
        singleLine = singleLine,
        textStyle = TextStyle(fontSize = 12.sp, color = Color.White),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(9.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MailCyan,
            unfocusedBorderColor = Color.White.copy(alpha = 0.12f),
            focusedLabelColor = MailCyan,
            unfocusedLabelColor = MailMuted,
            cursorColor = MailCyan
        )
    )
}

@Composable
private fun AccountPicker(accounts: List<MailAccount>, selected: MailAccount?, onSelect: (MailAccount) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(MailCard)
                .clickable(enabled = accounts.size > 1) { open = true }.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Email, null, tint = MailCyan, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(7.dp))
            Text(selected?.email ?: "Belum ada akun Gmail", color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (accounts.size > 1) Text("▾", color = MailMuted, fontSize = 12.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            accounts.forEach { a ->
                DropdownMenuItem(text = { Text(a.email, fontSize = 12.sp) }, onClick = { open = false; onSelect(a) })
            }
        }
    }
}

@Composable
private fun NeedData(text: String, onGoData: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MailWarn.copy(alpha = 0.1f))
            .border(1.dp, MailWarn.copy(alpha = 0.35f), RoundedCornerShape(10.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = Color.White, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text("DATA ›", color = MailWarn, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.clickable { onGoData() })
    }
}

/** Satu baris pesan (dengan KODE bila terdeteksi). */
@Composable
private fun MessageRow(message: MailMessage, onOpen: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MailCard).clickable { onOpen() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(message.from.ifBlank { "(tanpa pengirim)" }, color = MailCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Text(message.folderLabel, color = MailMuted, fontSize = 8.sp, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.06f)).padding(horizontal = 4.dp, vertical = 1.dp))
            Spacer(Modifier.width(5.dp))
            Text(fmtDate(message.date), color = MailMuted, fontSize = 8.sp)
        }
        Text(message.subject.ifBlank { "(tanpa subjek)" }, color = MailWarn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        message.code?.let { code ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("KODE", color = MailGreen, fontSize = 9.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(6.dp))
                Text(code, color = MailGreen, fontSize = 18.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace, letterSpacing = 2.sp)
                Spacer(Modifier.weight(1f))
                SmallButton("COPY", Icons.Default.ContentCopy, MailGreen) { copyText(context, "Kode", code) }
            }
        }
        if (message.loaded && message.plain.isNotBlank()) {
            Text(message.plain.take(220), color = MailMuted, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- Generate -----------------------------------------------------------------

@Composable
private fun MailGenerateTab(
    config: MailConfig,
    aliases: List<MailAlias>,
    current: MailAlias?,
    onCurrent: (MailAlias?) -> Unit,
    onAliasesChanged: (List<MailAlias>) -> Unit,
    onOpen: (MailAccount, MailMessage) -> Unit,
    onGoData: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(if (config.simpleLoginKey.isNotBlank()) "simplelogin" else "tag") }
    var tagAccount by remember(config) { mutableStateOf(config.inboxAccount) }
    var timeoutMin by remember { mutableIntStateOf(5) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var messages by remember(current?.email) { mutableStateOf<List<MailMessage>>(emptyList()) }
    // Alias yang baru dibuat langsung ditunggu; alias lama cukup dicek sekali.
    var watchKey by remember(current?.email) {
        mutableIntStateOf(if (current != null && System.currentTimeMillis() - current.createdAt < 60_000L) 1 else 0)
    }
    var watching by remember { mutableStateOf(false) }
    var watchStart by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var checking by remember { mutableStateOf(false) }

    val accountFor: (MailAlias) -> MailAccount? = { a -> config.account(a.inbox) ?: config.inboxAccount }

    // Tunggu pesan masuk: cek tiap 5 detik sampai pesan baru datang / batas waktu.
    LaunchedEffect(current?.email, watchKey) {
        val alias = current ?: return@LaunchedEffect
        val acc = accountFor(alias) ?: return@LaunchedEffect
        if (watchKey == 0) {
            checking = true
            runCatching { MailEngine.aliasMessages(acc, alias.email) }
                .onSuccess { messages = it; error = "" }
                .onFailure { error = it.message ?: "Gagal membaca inbox." }
            checking = false
            return@LaunchedEffect
        }
        watching = true
        watchStart = System.currentTimeMillis()
        val baseline = messages.size
        var failures = 0
        try {
            while (System.currentTimeMillis() - watchStart < timeoutMin * 60_000L) {
                val r = runCatching { MailEngine.aliasMessages(acc, alias.email) }
                r.onSuccess { list ->
                    failures = 0
                    error = ""
                    val fresh = list.size > messages.size
                    messages = list
                    if (fresh && list.size > baseline) {
                        list.firstOrNull()?.code?.let { copyText(context, "Kode", it) }
                            ?: Toast.makeText(context, "Pesan baru masuk ✉", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure { e ->
                    failures++
                    error = e.message ?: "Gagal membaca inbox."
                }
                if (messages.size > baseline || failures >= 4) break
                delay(5_000)
            }
        } finally {
            watching = false
        }
    }
    LaunchedEffect(watching) { while (watching) { now = System.currentTimeMillis(); delay(1_000) } }

    val tagReady = config.accounts.isNotEmpty()
    val slReady = config.simpleLoginKey.isNotBlank() && config.inboxAccount != null

    if (config.accounts.isEmpty()) {
        NeedData("Tambahkan akun Gmail (email + App Password) dulu. Mode SimpleLogin juga butuh API key.", onGoData)
    }

    MailBlock("PILIH MODE GENERATE") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            ModeCard("TAG + (Gmail)", "user+<tag>@gmail.com", mode == "tag", tagReady, Modifier.weight(1f)) { mode = "tag" }
            ModeCard("SIMPLELOGIN", "acak @simplelogin.co", mode == "simplelogin", slReady, Modifier.weight(1f)) { mode = "simplelogin" }
        }
        if (mode == "tag" && config.accounts.size > 1) {
            AccountPicker(config.accounts, tagAccount) { tagAccount = it }
        }
        if (mode == "simplelogin") {
            Text(
                "Pesan diteruskan SimpleLogin ke inbox asli: " + (config.inboxAccount?.email ?: "(belum diatur)"),
                color = MailMuted, fontSize = 9.sp
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Tunggu pesan", color = MailMuted, fontSize = 10.sp)
            listOf(2, 5, 10).forEach { m ->
                val sel = timeoutMin == m
                Text(
                    "$m menit", color = if (sel) Color(0xFF0B0B10) else Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) MailCyan else MailCard)
                        .clickable { timeoutMin = m }.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
        GradientButton(
            text = if (creating) "Membuat alias…" else "GENERATE ALIAS",
            busy = creating,
            enabled = if (mode == "tag") tagReady else slReady,
            modifier = Modifier.fillMaxWidth()
        ) {
            scope.launch {
                creating = true; error = ""
                runCatching {
                    if (mode == "tag") {
                        val acc = tagAccount ?: config.inboxAccount ?: throw IllegalStateException("Akun Gmail belum ada.")
                        val (email, tag) = MailEngine.tagAlias(acc.email)
                        MailAlias(email, tag, "tag", acc.email, System.currentTimeMillis())
                    } else {
                        val inbox = config.inboxAccount ?: throw IllegalStateException("Inbox asli belum diatur.")
                        val (email, id) = SimpleLogin.create(config.simpleLoginKey, "flowgen")
                        MailAlias(email, id, "simplelogin", inbox.email, System.currentTimeMillis())
                    }
                }.onSuccess { alias ->
                    onAliasesChanged(MailVault.addAlias(context, alias))
                    onCurrent(alias)
                    copyText(context, "Alias", alias.email)
                }.onFailure { error = it.message ?: "Gagal membuat alias." }
                creating = false
            }
        }
        if (error.isNotBlank()) Text(error, color = MailRed, fontSize = 10.sp, lineHeight = 13.sp)
    }

    current?.let { alias ->
        val acc = accountFor(alias)
        MailBlock(if (alias.mode == "tag") "ALIAS · TAG + (GMAIL)" else "ALIAS · SIMPLELOGIN") {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(Brush.horizontalGradient(listOf(MailMagenta.copy(alpha = 0.16f), MailCyan.copy(alpha = 0.12f))))
                    .border(1.dp, MailCyan.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                    .clickable { copyText(context, "Alias", alias.email) }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SelectionContainer(Modifier.weight(1f)) {
                        Text(alias.email, color = MailGreen, fontSize = 15.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    }
                    Icon(Icons.Default.ContentCopy, "Salin", tint = MailGreen, modifier = Modifier.size(16.dp))
                }
                Text("TOKEN ${alias.token.ifBlank { "-" }} · EMAIL ASLI ${alias.inbox}", color = MailMuted, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Daftar website memakai ALIAS di atas — kode verifikasi muncul di bawah.", color = Color.White.copy(alpha = 0.75f), fontSize = 9.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (watching) {
                    WaitingSpinner()
                    val elapsed = ((now - watchStart) / 1000).coerceAtLeast(0)
                    Text("Menunggu pesan… %d:%02d / %d:00".format(elapsed / 60, elapsed % 60, timeoutMin), color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f))
                    SmallButton("STOP", tint = MailRed) { watchKey = 0; watching = false }
                } else {
                    Text(
                        if (messages.isEmpty()) "Belum ada pesan masuk." else "${messages.size} pesan ditemukan.",
                        color = MailMuted, fontSize = 10.sp, modifier = Modifier.weight(1f)
                    )
                    SmallButton("CEK", Icons.Default.Refresh, enabled = !checking && acc != null) {
                        scope.launch {
                            checking = true
                            runCatching { MailEngine.aliasMessages(acc!!, alias.email) }
                                .onSuccess { messages = it; error = "" }
                                .onFailure { error = it.message ?: "Gagal membaca inbox." }
                            checking = false
                        }
                    }
                    SmallButton("TUNGGU", tint = MailCyan, enabled = acc != null) { watchKey++ }
                }
            }
            if (checking) Text("Memeriksa inbox…", color = MailMuted, fontSize = 9.sp)
            if (acc == null) Text("Akun inbox ${alias.inbox} tidak ada lagi di Data.", color = MailRed, fontSize = 10.sp)
            messages.forEach { m -> MessageRow(m) { if (acc != null) onOpen(acc, m) } }
        }
    }

    if (aliases.isNotEmpty()) {
        MailBlock("ALIAS TERAKHIR") {
            aliases.take(8).forEach { a ->
                val sel = a.email.equals(current?.email, true)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (sel) MailCyan.copy(alpha = 0.12f) else MailCard)
                        .clickable { onCurrent(a) }.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (a.mode == "tag") "TAG+" else "SL", color = if (a.mode == "tag") MailMagenta else MailCyan, fontSize = 8.sp, fontWeight = FontWeight.Black, modifier = Modifier.width(30.dp))
                    Column(Modifier.weight(1f)) {
                        Text(a.email, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmtDate(a.createdAt), color = MailMuted, fontSize = 8.sp)
                    }
                    Icon(Icons.Default.ContentCopy, "Salin", tint = MailMuted, modifier = Modifier.size(15.dp).clickable { copyText(context, "Alias", a.email) })
                }
            }
        }
    }
}

@Composable
private fun ModeCard(title: String, sub: String, selected: Boolean, ready: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(if (selected) Brush.linearGradient(listOf(MailMagenta.copy(alpha = 0.35f), MailCyan.copy(alpha = 0.25f))) else Brush.linearGradient(listOf(MailCard, MailCard)))
            .border(1.dp, if (selected) MailCyan else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable { onClick() }.padding(horizontal = 9.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f), maxLines = 1)
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (ready) MailGreen else MailMuted))
        }
        Text(sub, color = MailMuted, fontSize = 8.sp, maxLines = 1)
    }
}

@Composable
private fun WaitingSpinner() {
    val t = rememberInfiniteTransition(label = "mail-wait")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "angle")
    Box(
        Modifier.size(16.dp).rotate(angle).clip(CircleShape)
            .border(2.dp, Brush.sweepGradient(listOf(Color.Transparent, MailCyan, MailMagenta)), CircleShape)
    )
}

// ---- Inbox --------------------------------------------------------------------

@Composable
private fun MailInboxTab(config: MailConfig, onOpen: (MailAccount, MailMessage) -> Unit, onGoData: () -> Unit) {
    val scope = rememberCoroutineScope()
    var account by remember(config) { mutableStateOf(config.inboxAccount) }
    var messages by remember { mutableStateOf<List<MailMessage>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var loadedFor by remember { mutableStateOf("") }

    fun load() {
        val acc = account ?: return
        scope.launch {
            loading = true; error = ""
            runCatching { MailEngine.recent(acc, 10) }
                .onSuccess { messages = it; loadedFor = acc.email }
                .onFailure { error = it.message ?: "Gagal membaca inbox." }
            loading = false
        }
    }
    LaunchedEffect(account?.email) { if (account != null && loadedFor != account?.email) load() }

    if (config.accounts.isEmpty()) {
        NeedData("Belum ada akun Gmail. Tambahkan di Data untuk membaca inbox asli.", onGoData)
        return
    }
    MailBlock("INBOX ASLI · DIAGNOSIS") {
        AccountPicker(config.accounts, account) { account = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (loading) "Menghubungi inbox via IMAP…" else "${messages.size} pesan · Inbox, Spam, Sampah & All Mail",
                color = MailMuted, fontSize = 9.sp, modifier = Modifier.weight(1f)
            )
            if (loading) CircularProgressIndicator(color = MailCyan, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            else SmallButton("MUAT ULANG", Icons.Default.Refresh) { load() }
        }
        if (error.isNotBlank()) Text(error, color = MailRed, fontSize = 10.sp, lineHeight = 13.sp)
    }
    val acc = account
    messages.forEach { m -> MessageRow(m) { if (acc != null) onOpen(acc, m) } }
    if (!loading && messages.isEmpty() && error.isBlank() && loadedFor.isNotBlank()) {
        Text("(tidak ada pesan di Inbox/Spam/Sampah/All Mail)", color = MailMuted, fontSize = 10.sp)
    }
}

// ---- Alias (delete) -----------------------------------------------------------

@Composable
private fun MailAliasTab(
    config: MailConfig,
    aliases: List<MailAlias>,
    onAliasesChanged: (List<MailAlias>) -> Unit,
    onGoData: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var slAliases by remember { mutableStateOf<List<SimpleLoginAlias>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var clearMail by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf<String?>(null) } // alias id, "ALL", atau "tag:<email>"

    fun load() {
        if (config.simpleLoginKey.isBlank()) return
        scope.launch {
            loading = true; error = ""
            runCatching { SimpleLogin.aliases(config.simpleLoginKey) }
                .onSuccess { slAliases = it }
                .onFailure { error = it.message ?: "Gagal mengambil daftar alias." }
            loading = false
        }
    }
    LaunchedEffect(config.simpleLoginKey) { load() }

    suspend fun deleteSl(a: SimpleLoginAlias) {
        SimpleLogin.delete(config.simpleLoginKey, a.id)
        if (clearMail) {
            val local = aliases.firstOrNull { it.email.equals(a.email, true) }
            val acc = config.account(local?.inbox) ?: config.inboxAccount
            if (acc != null) runCatching { MailEngine.clearAlias(acc, a.email) }
        }
        onAliasesChanged(MailVault.removeAlias(context, a.email))
    }

    MailBlock("ALIAS SIMPLELOGIN") {
        if (config.simpleLoginKey.isBlank()) {
            NeedData("API key SimpleLogin belum diisi.", onGoData)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (loading) "Mengambil daftar alias…" else "${slAliases.size} alias di akun SimpleLogin",
                    color = MailMuted, fontSize = 9.sp, modifier = Modifier.weight(1f)
                )
                if (loading) CircularProgressIndicator(color = MailCyan, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                else SmallButton("MUAT ULANG", Icons.Default.Refresh) { load() }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = clearMail, onCheckedChange = { clearMail = it },
                    colors = CheckboxDefaults.colors(checkedColor = MailCyan), modifier = Modifier.size(28.dp)
                )
                Text("Bersihkan juga mail alias di inbox asli", color = Color.White, fontSize = 10.sp)
            }
            slAliases.forEach { a ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MailCard).padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(a.email, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "id ${a.id} · ${a.forwards}× diteruskan · ${fmtDate(a.createdAt)}" + if (!a.enabled) " · OFF" else "",
                            color = MailMuted, fontSize = 8.sp, maxLines = 1
                        )
                    }
                    if (busy == a.id) CircularProgressIndicator(color = MailRed, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    else {
                        Icon(Icons.Default.ContentCopy, "Salin", tint = MailMuted, modifier = Modifier.size(15.dp).clickable { copyText(context, "Alias", a.email) })
                        Spacer(Modifier.width(10.dp))
                        Icon(Icons.Default.DeleteOutline, "Hapus", tint = MailRed, modifier = Modifier.size(17.dp).clickable(enabled = busy.isEmpty()) { confirm = a.id })
                    }
                }
            }
            if (slAliases.isNotEmpty()) {
                SmallButton(if (busy == "ALL") "Menghapus semua…" else "HAPUS SEMUA (${slAliases.size})", Icons.Default.DeleteOutline, MailRed, enabled = busy.isEmpty()) { confirm = "ALL" }
            }
            if (error.isNotBlank()) Text(error, color = MailRed, fontSize = 10.sp, lineHeight = 13.sp)
            Text("Akun SimpleLogin gratis dibatasi 10 alias — hapus alias lama agar bisa generate lagi.", color = MailMuted, fontSize = 8.sp)
        }
    }

    val tagAliases = aliases.filter { it.mode == "tag" }
    if (tagAliases.isNotEmpty()) {
        MailBlock("ALIAS TAG + (GMAIL)") {
            Text("Alias Tag+ tidak perlu dihapus di mana pun — hapus hanya membersihkan mailnya dari inbox.", color = MailMuted, fontSize = 8.sp)
            tagAliases.forEach { a ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MailCard).padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(a.email, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmtDate(a.createdAt), color = MailMuted, fontSize = 8.sp)
                    }
                    if (busy == "tag:" + a.email) CircularProgressIndicator(color = MailRed, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    else Icon(Icons.Default.DeleteOutline, "Hapus", tint = MailRed, modifier = Modifier.size(17.dp).clickable(enabled = busy.isEmpty()) { confirm = "tag:" + a.email })
                }
            }
        }
    }

    confirm?.let { target ->
        val label = when {
            target == "ALL" -> "SEMUA ${slAliases.size} alias SimpleLogin"
            target.startsWith("tag:") -> target.removePrefix("tag:")
            else -> slAliases.firstOrNull { it.id == target }?.email ?: target
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = MailPanel,
            title = { Text("Hapus alias?", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "$label akan dihapus" + if (clearMail || target.startsWith("tag:")) " beserta mailnya di inbox asli." else ".",
                    color = MailMuted, fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        error = ""
                        when {
                            target == "ALL" -> {
                                busy = "ALL"
                                var ok = 0
                                for (a in slAliases.toList()) {
                                    if (runCatching { deleteSl(a) }.isSuccess) ok++
                                    delay(600)
                                }
                                toast(context, "$ok alias dihapus.")
                            }
                            target.startsWith("tag:") -> {
                                val email = target.removePrefix("tag:")
                                busy = target
                                val local = aliases.firstOrNull { it.email.equals(email, true) }
                                val acc = config.account(local?.inbox) ?: config.inboxAccount
                                val n = if (acc != null) runCatching { MailEngine.clearAlias(acc, email) }
                                    .onFailure { error = it.message ?: "Gagal membersihkan mail." }.getOrDefault(0) else 0
                                onAliasesChanged(MailVault.removeAlias(context, email))
                                toast(context, "Alias dihapus · $n mail dibersihkan.")
                            }
                            else -> {
                                busy = target
                                slAliases.firstOrNull { it.id == target }?.let { a ->
                                    runCatching { deleteSl(a) }
                                        .onSuccess { toast(context, "Alias ${a.email} dihapus.") }
                                        .onFailure { error = it.message ?: "Gagal menghapus alias." }
                                }
                            }
                        }
                        busy = ""
                        load()
                    }
                }) { Text("HAPUS", color = MailRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("BATAL", color = Color.White) } }
        )
    }
}

// ---- Data ---------------------------------------------------------------------

@Composable
private fun MailDataTab(config: MailConfig, onChange: (MailConfig) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var key by remember(config.simpleLoginKey) { mutableStateOf(config.simpleLoginKey) }
    var keyBusy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<MailAccount?>(null) }

    MailBlock("AKUN GMAIL (INBOX ASLI)") {
        if (config.accounts.isEmpty()) {
            Text("Belum ada akun. Tambahkan Gmail + App Password di bawah.", color = MailMuted, fontSize = 10.sp)
        }
        config.accounts.forEach { a ->
            val isInbox = config.inboxAccount?.email.equals(a.email, true)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MailCard)
                    .border(1.dp, if (isInbox) MailCyan.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (isInbox) Icons.Default.Star else Icons.Default.StarBorder, "Jadikan inbox asli",
                    tint = if (isInbox) MailWarn else MailMuted,
                    modifier = Modifier.size(18.dp).clickable { onChange(config.copy(realInbox = a.email)) }
                )
                Spacer(Modifier.width(7.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.email, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (isInbox) "INBOX ASLI · " else "") + "App Password ••••" + a.appPassword.takeLast(4),
                        color = if (isInbox) MailCyan else MailMuted, fontSize = 8.sp
                    )
                }
                if (testing == a.email) CircularProgressIndicator(color = MailCyan, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                else SmallButton("TES", Icons.Default.CheckCircle, MailGreen, enabled = testing.isEmpty()) {
                    scope.launch {
                        testing = a.email; error = ""; info = ""
                        runCatching { MailEngine.test(a) }
                            .onSuccess { info = "✓ IMAP ${a.email} OK · $it pesan di Inbox." }
                            .onFailure { error = it.message ?: "Tes IMAP gagal." }
                        testing = ""
                    }
                }
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Default.DeleteOutline, "Hapus", tint = MailRed, modifier = Modifier.size(17.dp).clickable { confirmDelete = a })
            }
        }
        Text("TAMBAH AKUN", color = MailMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        MailField(email, { email = it.trim() }, "Email Gmail")
        MailField(password, { password = it.replace(" ", "") }, "App Password (16 karakter, tanpa spasi)", password = true)
        GradientButton(
            text = if (adding) "Mengetes login IMAP…" else "TAMBAH & TES",
            busy = adding,
            enabled = email.contains('@') && password.length >= 8,
            modifier = Modifier.fillMaxWidth()
        ) {
            val acc = MailAccount(email.trim().lowercase(), password.replace(" ", ""))
            scope.launch {
                adding = true; error = ""; info = ""
                runCatching { MailEngine.test(acc) }
                    .onSuccess { n ->
                        val others = config.accounts.filterNot { it.email.equals(acc.email, true) }
                        onChange(config.copy(accounts = others + acc, realInbox = config.realInbox.ifBlank { acc.email }))
                        info = "✓ ${acc.email} ditambahkan · $n pesan di Inbox."
                        email = ""; password = ""
                    }
                    .onFailure { error = it.message ?: "Login IMAP gagal." }
                adding = false
            }
        }
        Text(
            "App Password dibuat di myaccount.google.com/apppasswords (wajib verifikasi 2 langkah). Bintang ★ = inbox asli tujuan forward SimpleLogin.",
            color = MailMuted, fontSize = 8.sp, lineHeight = 11.sp
        )
        SmallButton("BUKA APP PASSWORDS", Icons.Default.OpenInNew, MailCyan) {
            runCatching { uri.openUri("https://myaccount.google.com/apppasswords") }
        }
    }

    MailBlock("API KEY SIMPLELOGIN") {
        MailField(key, { key = it.trim() }, "API key", password = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            GradientButton(
                text = if (keyBusy) "Mengecek…" else "SIMPAN & TES", busy = keyBusy,
                enabled = key.isNotBlank(), modifier = Modifier.weight(1f)
            ) {
                scope.launch {
                    keyBusy = true; error = ""; info = ""
                    runCatching { SimpleLogin.user(key) }
                        .onSuccess { u ->
                            onChange(config.copy(simpleLoginKey = key))
                            info = "✓ SimpleLogin ${u.email.ifBlank { u.name }} · " + if (u.premium) "Premium" else "Gratis (maks 10 alias)"
                        }
                        .onFailure { error = it.message ?: "API key tidak valid." }
                    keyBusy = false
                }
            }
            if (config.simpleLoginKey.isNotBlank()) {
                SmallButton("HAPUS KEY", tint = MailRed) { onChange(config.copy(simpleLoginKey = "")); key = "" }
            }
        }
        Text("Ambil API key di app.simplelogin.io → Settings → API Keys.", color = MailMuted, fontSize = 8.sp)
        SmallButton("BUKA SIMPLELOGIN", Icons.Default.OpenInNew, MailCyan) {
            runCatching { uri.openUri("https://app.simplelogin.io/dashboard/api_key") }
        }
    }

    if (error.isNotBlank()) Text(error, color = MailRed, fontSize = 10.sp, lineHeight = 13.sp)
    if (info.isNotBlank()) Text(info, color = MailGreen, fontSize = 10.sp, lineHeight = 13.sp)
    Text(
        "🔒 App Password & API key disimpan terenkripsi (Android Keystore) hanya di perangkat ini.",
        color = MailMuted, fontSize = 8.sp
    )

    confirmDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = MailPanel,
            title = { Text("Hapus akun Gmail?", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = { Text("${a.email} akan dihapus dari Mail di perangkat ini.", color = MailMuted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    val left = config.accounts.filterNot { it.email.equals(a.email, true) }
                    onChange(
                        config.copy(
                            accounts = left,
                            realInbox = if (config.realInbox.equals(a.email, true)) left.firstOrNull()?.email.orEmpty() else config.realInbox
                        )
                    )
                    Toast.makeText(context, "${a.email} dihapus.", Toast.LENGTH_SHORT).show()
                }) { Text("HAPUS", color = MailRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("BATAL", color = Color.White) } }
        )
    }
}

// ---- Message dialog -----------------------------------------------------------

@Composable
private fun MailMessageDialog(account: MailAccount, initial: MailMessage, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    var message by remember(initial.key) { mutableStateOf(initial) }
    var error by remember(initial.key) { mutableStateOf("") }
    LaunchedEffect(initial.key) {
        if (!initial.loaded) {
            runCatching { MailEngine.open(account, initial) }
                .onSuccess { message = it }
                .onFailure { error = it.message ?: "Gagal memuat pesan." }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxWidth(0.94f).heightIn(max = 620.dp).clip(RoundedCornerShape(16.dp)).background(MailPanel)
                .border(1.dp, Brush.linearGradient(listOf(MailMagenta, MailCyan)), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PESAN · ${message.folderLabel.uppercase()}", color = MailCyan, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                Text("✕", color = MailMuted, fontSize = 16.sp, modifier = Modifier.clickable { onDismiss() }.padding(4.dp))
            }
            Text(message.subject.ifBlank { "(tanpa subjek)" }, color = MailWarn, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("Dari: " + message.from, color = Color.White, fontSize = 10.sp)
            if (message.to.isNotBlank()) Text("Ke: " + message.to, color = MailMuted, fontSize = 9.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(fmtDate(message.date), color = MailMuted, fontSize = 9.sp)
            if (!message.loaded && error.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = MailCyan, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Memuat isi pesan…", color = MailMuted, fontSize = 10.sp)
                }
            }
            if (error.isNotBlank()) Text(error, color = MailRed, fontSize = 10.sp)
            message.code?.let { code ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(Brush.horizontalGradient(listOf(MailGreen.copy(alpha = 0.16f), MailCyan.copy(alpha = 0.10f))))
                        .border(1.dp, MailGreen.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .clickable { copyText(context, "Kode", code) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("KODE VERIFIKASI", color = MailGreen, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        Text(code, color = MailGreen, fontSize = 24.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace, letterSpacing = 3.sp)
                    }
                    Icon(Icons.Default.ContentCopy, "Salin", tint = MailGreen, modifier = Modifier.size(20.dp))
                }
            }
            message.links.forEach { link ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MailCard)
                        .clickable { runCatching { uri.openUri(link) } }.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.OpenInNew, null, tint = MailCyan, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(link, color = MailCyan, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.ContentCopy, "Salin link", tint = MailMuted, modifier = Modifier.size(13.dp).clickable { copyText(context, "Link", link) })
                }
            }
            if (message.loaded) {
                Box(
                    Modifier.fillMaxWidth().weight(1f, fill = false).clip(RoundedCornerShape(10.dp)).background(MailCard)
                        .verticalScroll(rememberScrollState()).padding(10.dp)
                ) {
                    SelectionContainer {
                        Text(
                            message.plain.ifBlank { "(isi kosong)" }.take(12_000),
                            color = Color.White.copy(alpha = 0.88f), fontSize = 11.sp, lineHeight = 15.sp
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (message.plain.isNotBlank()) SmallButton("SALIN ISI", Icons.Default.ContentCopy) { copyText(context, "Isi", message.plain.take(5_000)) }
                Spacer(Modifier.weight(1f))
                SmallButton("TUTUP") { onDismiss() }
            }
        }
    }
}
