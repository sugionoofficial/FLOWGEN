package com.flowgen.ai

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.reply.TikTokConnectedPolicy

/** Public registration URL only. Copy/open never saves settings or starts OAuth. */
@Composable
internal fun TikTokCallbackLink(
    callback: String,
    modifier: Modifier = Modifier,
    serverBase: String = BuildConfig.SUPABASE_URL
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var notice by remember(callback) { mutableStateOf<String?>(null) }
    var actionFailed by remember(callback) { mutableStateOf(false) }
    val valid = remember(callback, serverBase) { TikTokConnectedPolicy.callbackUrl(callback, serverBase) }
    val cyan = Color(0xFF39E4DB)
    val muted = Color(0xFFA5A6B2)
    val error = Color(0xFFFF6688)

    fun openCallback() {
        runCatching { uriHandler.openUri(callback) }
            .onSuccess { notice = null; actionFailed = false }
            .onFailure {
                notice = "Tidak dapat membuka browser. Gunakan Salin URL."
                actionFailed = true
            }
    }
    fun copyCallback() {
        runCatching {
            val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
            // Preserve the entire exact URL, including its final slash. Never copy app secrets.
            clipboard.setPrimaryClip(ClipData.newPlainText("Callback TikTok FLOWGEN", callback))
        }.onSuccess {
            notice = "URL callback disalin."
            actionFailed = false
        }.onFailure {
            notice = "Tidak dapat menyalin URL. Coba lagi."
            actionFailed = true
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!valid) {
            Text("URL callback belum tersedia atau tidak sesuai server FLOWGEN. Muat ulang pengaturan.", color = error, fontSize = 12.sp)
        } else {
            Text("Daftarkan TikTok account holder redirect URL persis (termasuk / terakhir):", color = muted, fontSize = 11.sp)
            Text(
                text = callback,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("tiktok_callback_url")
                    .clickable(role = Role.Button, onClickLabel = "Buka URL callback TikTok", onClick = ::openCallback)
                    .padding(vertical = 8.dp),
                color = cyan, fontSize = 12.sp, lineHeight = 18.sp,
                textDecoration = TextDecoration.Underline
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = ::copyCallback,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color.Black)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Salin URL", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = ::openCallback,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Buka URL", fontSize = 12.sp)
                }
            }
            notice?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = if (actionFailed) error else cyan, fontSize = 12.sp)
            }
            Text(
                "Ini URL pengalihan untuk didaftarkan di portal TikTok, bukan tautan login. Dibuka langsung tanpa proses otorisasi dapat menampilkan pesan otorisasi tidak valid. Hubungkan akun melalui Tools → TikTok AI Reply.",
                color = muted, fontSize = 11.sp, lineHeight = 17.sp
            )
        }
    }
}
