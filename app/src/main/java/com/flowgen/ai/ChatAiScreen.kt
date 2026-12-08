package com.flowgen.ai

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Chat-GPT — halaman ChatGPT asli ditampilkan langsung (tanpa desain FLOWGEN).
 * Sesi akun dipinjam dari server (Admin Center → Provider → ChatGPT, dirotasi)
 * oleh [ChatGptEngine]; selama menghubungkan hanya tampil layar memuat.
 */
@Composable
fun ChatAiScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val engine = ChatGptEngine

    // Lampiran ChatGPT (upload foto / file).
    val single = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        engine.deliverFiles(uri?.let { listOf(it) })
    }
    val multiple = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        engine.deliverFiles(uris)
    }
    DisposableEffect(Unit) {
        engine.fileChooser = { many ->
            runCatching { if (many) multiple.launch("*/*") else single.launch("*/*") }
                .onFailure { engine.deliverFiles(null) }
        }
        engine.setBrowserInteractive(true)
        onDispose {
            engine.fileChooser = null
            engine.deliverFiles(null)
            engine.detach(context)
        }
    }
    LaunchedEffect(Unit) { engine.warmUp() }
    BackHandler(enabled = engine.state == ChatGptEngine.State.Ready) {
        if (!engine.goBack()) engine.reloadPage()
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF212121)).padding(padding)) {
        AndroidView(factory = { ctx -> engine.webView(ctx) }, modifier = Modifier.fillMaxSize())

        if (engine.state != ChatGptEngine.State.Ready) {
            val failed = engine.state == ChatGptEngine.State.NoAccount || engine.state == ChatGptEngine.State.Error
            Column(
                Modifier.fillMaxSize().background(Color(0xFF212121))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (!failed) {
                    CircularProgressIndicator(color = Color(0xFF10A37F), strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("Membuka ChatGPT…", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(engine.status.ifBlank { "Menghubungkan akun…" }, color = Color(0xFFB4B4B4), fontSize = 11.sp, textAlign = TextAlign.Center)
                } else {
                    Text("ChatGPT belum tersedia", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(engine.status, color = Color(0xFFB4B4B4), fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 15.sp)
                    Spacer(Modifier.height(14.dp))
                    Surface(
                        onClick = { engine.reconnect() }, color = Color(0xFF10A37F), shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Refresh, null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Coba lagi", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
