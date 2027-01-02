package com.flowgen.ai

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Ambil video dari link TikTok / Facebook / YouTube (atau link .mp4 langsung):
 * kolom link + UNDUH → proses unduh di balik layar (loading), lalu [onDownloaded].
 * Dipakai di Tools (Potong Video & Ambil Gambar, Ambil Audio).
 */
@Composable
fun VideoUrlImportRow(
    enabled: Boolean,
    accent: Color,
    muted: Color,
    // Tool Ambil Audio: hasil audio saja (link musik/sound TikTok → MP3) diterima.
    allowAudioOnly: Boolean = false,
    onDownloaded: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    var url by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf<String?>(null) }
    val service = MotionUrlSource.detect(MotionUrlSource.extractUrl(url))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = enabled && downloading == null,
                leadingIcon = { Icon(Icons.Default.Link, null, tint = muted, modifier = Modifier.size(15.dp)) },
                placeholder = { Text("…atau tempel link TikTok / Facebook / YouTube", fontSize = 9.sp, color = muted) },
                textStyle = TextStyle(fontSize = 10.sp, color = Color.White),
                shape = RoundedCornerShape(8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = Color(0xFF33333A),
                    cursorColor = accent
                )
            )
            Spacer(Modifier.size(5.dp))
            Button(
                onClick = { downloading = MotionUrlSource.extractUrl(url) },
                enabled = enabled && service != null && downloading == null,
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, disabledContainerColor = Color(0xFF3A2A2C)),
                shape = RoundedCornerShape(8.dp)
            ) { Text("UNDUH", fontSize = 9.sp, fontWeight = FontWeight.Bold) }
        }
        if (url.isNotBlank()) {
            Text(
                if (service == null) "Link tidak dikenali — tempel link yang diawali https://" else "Terdeteksi: " + service.label,
                color = if (service == null) Color(0xFFFF7779) else muted,
                fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
    downloading?.let { u ->
        MotionUrlDownloadDialog(
            url = u,
            // Browser layanan hanya terlihat untuk Admin/Owner dengan mode layar Google Flow ON.
            showBrowser = FlowGenSession.isStaff && FlowInspectSettings.flowScreenVisible(context),
            allowAudioOnly = allowAudioOnly,
            onDone = { uri, name ->
                downloading = null
                url = ""
                onDownloaded(uri, name)
            },
            onCancel = { downloading = null }
        )
    }
}
