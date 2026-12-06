package com.flowgen.ai

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.Toast

private val CaBg = Color(0xFF09090B)
private val CaPanel = Color(0xFF17171C)
private val CaPanelAlt = Color(0xFF202027)
private val CaAccent = Color(0xFFFF3038)
private val CaPink = Color(0xFFFF2E93)
private val CaOrange = Color(0xFFFF8A3D)
private val CaMuted = Color(0xFF96969F)
private val CaGreen = Color(0xFF39FF88)
private val CaGold = Color(0xFFFFD27A)
private val CaRed = Color(0xFFFF3B47)

private val CA_SUGGESTIONS = listOf(
    "Buatkan prompt video sinematik pantai saat senja",
    "Perbaiki prompt saya agar lebih detail",
    "Ide 5 konten TikTok tentang kuliner",
    "Terjemahkan prompt ini ke bahasa Inggris"
)

/**
 * Chat AI — ChatGPT dengan tampilan FLOWGEN sendiri. ChatGPT asli berjalan di
 * WebView di belakang UI ini (lihat [ChatGptEngine]).
 */
@Composable
fun ChatAiScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val engine = ChatGptEngine
    val clipboard = LocalClipboardManager.current
    var input by rememberSaveable { mutableStateOf("") }
    var showBrowser by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { engine.warmUp() }
    DisposableEffect(Unit) { onDispose { engine.detach(context) } }
    LaunchedEffect(showBrowser) { engine.setBrowserInteractive(showBrowser) }
    LaunchedEffect(engine.messages.size) { if (engine.messages.isNotEmpty()) listState.animateScrollToItem(0) }

    fun submit(text: String = input) {
        if (text.isBlank() || engine.busy) return
        engine.send(text)
        if (text == input) input = ""
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Box(Modifier.fillMaxSize().background(CaBg).padding(padding)) {
            // ChatGPT asli (di belakang). Tertutup penuh oleh UI FLOWGEN.
            AndroidView(factory = { ctx -> engine.webView(ctx) }, modifier = Modifier.fillMaxSize())

            if (showBrowser) {
                Surface(
                    onClick = { showBrowser = false }, color = CaAccent, shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).height(32.dp)
                ) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Tutup browser", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().background(CaBg)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                ) {
                    ChatHeader(
                        onNewChat = { engine.newChat() },
                        onShowBrowser = if (FlowGenSession.isStaff) ({ showBrowser = true }) else null
                    )
                    if (engine.state == ChatGptEngine.State.NoAccount || engine.state == ChatGptEngine.State.Error) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp))
                                .background(CaRed.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(engine.status, color = Color(0xFFFFB3B8), fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.weight(1f))
                            Surface(onClick = { engine.reconnect() }, color = CaRed.copy(alpha = 0.25f), shape = RoundedCornerShape(7.dp), modifier = Modifier.height(26.dp)) {
                                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Coba lagi", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (engine.messages.isEmpty()) {
                            ChatEmptyState { submit(it) }
                        } else {
                            LazyColumn(
                                state = listState,
                                reverseLayout = true,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(engine.messages.asReversed(), key = { it.id }) { m ->
                                    if (m.fromUser) UserBubble(m.text)
                                    else AssistantMessage(
                                        m,
                                        onCopy = {
                                            clipboard.setText(AnnotatedString(m.text))
                                            Toast.makeText(context, "Jawaban disalin.", Toast.LENGTH_SHORT).show()
                                        },
                                        onRetry = { engine.retryLast() }
                                    )
                                }
                            }
                        }
                    }
                    ChatInputBar(
                        value = input,
                        onChange = { input = it },
                        busy = engine.busy,
                        onSend = { submit() },
                        onStop = { engine.stop() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatHeader(onNewChat: () -> Unit, onShowBrowser: (() -> Unit)?) {
    val engine = ChatGptEngine
    val (dot, label) = when (engine.state) {
        ChatGptEngine.State.Ready -> CaGreen to "ChatGPT · Online"
        ChatGptEngine.State.Connecting, ChatGptEngine.State.Idle -> CaOrange to engine.status.ifBlank { "Menghubungkan…" }
        ChatGptEngine.State.NoAccount -> CaMuted to "Belum ada akun"
        ChatGptEngine.State.Error -> CaRed to "Terputus"
    }
    val inf = rememberInfiniteTransition(label = "hdr")
    val pulse by inf.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "dot")
    Row(
        Modifier.fillMaxWidth().background(CaPanel).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(Brush.linearGradient(listOf(CaAccent, CaPink, CaOrange))),
            contentAlignment = Alignment.Center
        ) { Text("✦", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Chat AI", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(dot.copy(alpha = if (engine.state == ChatGptEngine.State.Ready) 1f else pulse))
                )
                Spacer(Modifier.width(5.dp))
                Text(label, color = CaMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onShowBrowser != null) {
            IconButton(onClick = onShowBrowser, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Visibility, "Lihat browser", tint = CaMuted, modifier = Modifier.size(18.dp))
            }
        }
        Surface(onClick = onNewChat, color = CaPanelAlt, shape = RoundedCornerShape(9.dp), modifier = Modifier.height(30.dp)) {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.EditNote, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Chat baru", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ChatEmptyState(onPick: (String) -> Unit) {
    val inf = rememberInfiniteTransition(label = "empty")
    val glow by inf.animateFloat(0.6f, 1f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier.size(72.dp).alpha(glow).clip(CircleShape)
                .background(Brush.radialGradient(listOf(CaPink.copy(alpha = 0.55f), CaAccent.copy(alpha = 0.18f), Color.Transparent))),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(Brush.linearGradient(listOf(CaAccent, CaPink, CaOrange))),
                contentAlignment = Alignment.Center
            ) { Text("✦", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(12.dp))
        Text("Apa yang bisa saya bantu?", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("Tanya apa saja — prompt, ide konten, terjemahan.", color = CaMuted, fontSize = 11.sp)
        Spacer(Modifier.height(16.dp))
        CA_SUGGESTIONS.forEach { s ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(11.dp)).background(CaPanel)
                    .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(11.dp))
                    .clickable { onPick(s) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✦", color = CaGold, fontSize = 11.sp)
                Spacer(Modifier.width(8.dp))
                Text(s, color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ArrowUpward, null, tint = CaMuted, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun UserBubble(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        SelectionContainer {
            Text(
                text,
                color = Color.White, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.widthIn(max = 300.dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 4.dp))
                    .background(Brush.linearGradient(listOf(CaAccent, CaPink)))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun AssistantMessage(m: ChatMsg, onCopy: () -> Unit, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(Brush.linearGradient(listOf(CaAccent, CaPink, CaOrange))),
            contentAlignment = Alignment.Center
        ) { Text("✦", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                m.error -> {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CaRed.copy(alpha = 0.1f))
                            .border(1.dp, CaRed.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(m.text, color = Color(0xFFFFB3B8), fontSize = 12.sp, lineHeight = 16.sp)
                        Surface(onClick = onRetry, color = CaRed.copy(alpha = 0.25f), shape = RoundedCornerShape(7.dp), modifier = Modifier.height(26.dp)) {
                            Row(Modifier.padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Coba lagi", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                m.text.isBlank() -> TypingIndicator()
                else -> {
                    SelectionContainer { ChatRichText(m.text) }
                    if (m.streaming) {
                        TypingIndicator(small = true)
                    } else {
                        Row(
                            Modifier.clip(RoundedCornerShape(7.dp)).clickable(onClick = onCopy).padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ContentCopy, null, tint = CaMuted, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Salin", color = CaMuted, fontSize = 9.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TypingIndicator(small: Boolean = false) {
    val inf = rememberInfiniteTransition(label = "typing")
    val phase by inf.animateFloat(0f, 3f, infiniteRepeatable(tween(1100)), label = "phase")
    val dot = if (small) 5.dp else 7.dp
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (small) Color.Transparent else CaPanel)
            .padding(horizontal = if (small) 0.dp else 12.dp, vertical = if (small) 2.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) { i ->
            val d = ((phase - i + 3f) % 3f)
            val a = if (d < 1f) 1f - d * 0.6f else 0.35f
            Box(Modifier.size(dot).alpha(a).clip(CircleShape).background(Brush.linearGradient(listOf(CaAccent, CaPink))))
        }
        if (!small) {
            Spacer(Modifier.width(4.dp))
            Text("Sedang mengetik…", color = CaMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun ChatInputBar(value: String, onChange: (String) -> Unit, busy: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(CaPanel).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Box(
            Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).background(CaPanelAlt)
                .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) Text("Tulis pesan…", color = CaMuted, fontSize = 13.sp)
            BasicTextField(
                value = value, onValueChange = { onChange(it.take(8000)) },
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp, lineHeight = 18.sp),
                cursorBrush = SolidColor(CaAccent),
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.width(8.dp))
        val canSend = value.isNotBlank() && !busy
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .background(
                    if (busy) Brush.linearGradient(listOf(CaPanelAlt, CaPanelAlt))
                    else if (canSend) Brush.linearGradient(listOf(CaAccent, CaPink))
                    else Brush.linearGradient(listOf(CaAccent.copy(alpha = 0.3f), CaPink.copy(alpha = 0.3f)))
                )
                .clickable(enabled = busy || canSend) { if (busy) onStop() else onSend() },
            contentAlignment = Alignment.Center
        ) {
            if (busy) {
                CircularProgressIndicator(color = CaAccent, strokeWidth = 2.dp, modifier = Modifier.size(36.dp))
                Icon(Icons.Default.Stop, "Berhenti", tint = Color.White, modifier = Modifier.size(16.dp))
            } else {
                Icon(Icons.Default.ArrowUpward, "Kirim", tint = Color.White, modifier = Modifier.size(19.dp))
            }
        }
    }
}

// ------------------------------------------------------------ markdown ringan

private sealed class MdBlock {
    data class Para(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Bullet(val indent: Int, val marker: String, val text: String) : MdBlock()
    data class Code(val lang: String, val code: String) : MdBlock()
    data class Table(val rows: List<String>) : MdBlock()
    object Rule : MdBlock()
}

private fun parseMd(src: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = src.replace("\r", "").split('\n')
    var i = 0
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out += MdBlock.Para(para.toString().trim()); para.clear() }
    val numRe = Regex("^(\\s*)(\\d+)\\.\\s+(.*)")
    val bulRe = Regex("^(\\s*)[-*•]\\s+(.*)")
    while (i < lines.size) {
        val line = lines[i]
        val t = line.trim()
        when {
            t.startsWith("```") -> {
                flush()
                val lang = t.removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i]); i++
                }
                out += MdBlock.Code(lang, code.toString())
            }
            t.isEmpty() -> flush()
            t == "---" || t == "***" -> { flush(); out += MdBlock.Rule }
            t.startsWith("#") -> {
                flush()
                val level = t.takeWhile { it == '#' }.length.coerceIn(1, 3)
                out += MdBlock.Heading(level, t.drop(level).trim())
            }
            t.startsWith("|") -> {
                flush()
                val rows = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith("|")) { rows += lines[i].trim(); i++ }
                out += MdBlock.Table(rows)
                continue
            }
            numRe.matches(line) -> {
                flush()
                val m = numRe.find(line)!!
                out += MdBlock.Bullet(m.groupValues[1].length / 2, m.groupValues[2] + ".", m.groupValues[3])
            }
            bulRe.matches(line) -> {
                flush()
                val m = bulRe.find(line)!!
                out += MdBlock.Bullet(m.groupValues[1].length / 2, "•", m.groupValues[2])
            }
            else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
        }
        i++
    }
    flush()
    return out
}

private fun mdInline(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        if (s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White)) { append(mdInline(s.substring(i + 2, e))) }
                i = e + 2; continue
            }
        }
        if (s[i] == '`') {
            val e = s.indexOf('`', i + 1)
            if (e > i + 1) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = CaGold, background = Color.White.copy(alpha = 0.08f))) {
                    append(s.substring(i + 1, e))
                }
                i = e + 1; continue
            }
        }
        append(s[i]); i++
    }
}

@Composable
private fun ChatRichText(text: String) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val blocks = remember(text) { parseMd(text) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MdBlock.Para -> Text(mdInline(b.text), color = Color(0xFFE8E8EE), fontSize = 13.sp, lineHeight = 19.sp)
                is MdBlock.Heading -> Text(
                    mdInline(b.text), color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = when (b.level) { 1 -> 17.sp; 2 -> 15.sp; else -> 14.sp }, lineHeight = 21.sp
                )
                is MdBlock.Bullet -> Row(Modifier.padding(start = (b.indent * 14).dp)) {
                    Text(
                        b.marker, color = if (b.marker == "•") CaAccent else CaGold, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.widthIn(min = 16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(mdInline(b.text), color = Color(0xFFE8E8EE), fontSize = 13.sp, lineHeight = 19.sp)
                }
                is MdBlock.Code -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF111116))
                        .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(10.dp))
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(CaPanelAlt).padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(b.lang.ifBlank { "kode" }, color = CaMuted, fontSize = 9.sp, modifier = Modifier.weight(1f))
                        Row(
                            Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                clipboard.setText(AnnotatedString(b.code))
                                Toast.makeText(context, "Kode disalin.", Toast.LENGTH_SHORT).show()
                            }.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ContentCopy, null, tint = CaMuted, modifier = Modifier.size(11.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Salin", color = CaMuted, fontSize = 9.sp)
                        }
                    }
                    Text(
                        b.code, color = Color(0xFFDCE3F0), fontSize = 11.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(10.dp)
                    )
                }
                is MdBlock.Table -> Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(CaPanel)
                        .horizontalScroll(rememberScrollState()).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    b.rows.filterNot { it.replace(Regex("[|:\\-\\s]"), "").isEmpty() }.forEachIndexed { idx, r ->
                        Text(
                            r.trim('|').split('|').joinToString("   │   ") { it.trim() },
                            color = if (idx == 0) Color.White else Color(0xFFE8E8EE),
                            fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 11.sp, fontFamily = FontFamily.Monospace
                        )
                    }
                }
                MdBlock.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))
            }
        }
    }
}
