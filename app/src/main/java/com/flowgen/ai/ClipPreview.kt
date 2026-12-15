package com.flowgen.ai

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

internal data class ClipPreviewRange(val startMs: Long, val endMs: Long, val title: String)

internal fun clipPreviewMediaItem(uri: Uri, range: ClipPreviewRange): MediaItem =
    MediaItem.Builder().setUri(uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(range.startMs).setEndPositionMs(range.endMs).build()
    ).build()

/** ClippingConfiguration bounds both playback and the seek bar before any download/export. */
@Composable
internal fun ClipPreviewDialog(uri: Uri, range: ClipPreviewRange, subtitles: List<ClipSubtitle>, style: ClipSubtitleStyle, showSubtitles: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var playerError by remember(uri, range) { mutableStateOf<String?>(null) }
    var position by remember(uri, range) { mutableLongStateOf(0L) }
    val player = remember(uri, range) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(clipPreviewMediaItem(uri, range))
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { playerError = "Pratinjau gagal: ${error.errorCodeName}" }
            })
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); player.release() }
    }
    LaunchedEffect(player) {
        while (true) { position = player.currentPosition; delay(50) }
    }
    val cue = if (showSubtitles) subtitles.firstOrNull {
        position + range.startMs >= it.startMs && position + range.startMs < it.endMs
    } else null
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Color(0xFF17171C), modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(range.title.ifBlank { "Pratinjau klip" }, color = Color.White, fontWeight = FontWeight.Bold)
                Text("${"%d:%02d".format(range.startMs / 60000, range.startMs / 1000 % 60)} – ${"%d:%02d".format(range.endMs / 60000, range.endMs / 1000 % 60)} • Belum disimpan", color = Color.LightGray, fontSize = 12.sp)
                Box(Modifier.fillMaxWidth().height(340.dp).background(Color.Black)) {
                    AndroidView(factory = { ctx -> PlayerView(ctx).apply { this.player = player; keepScreenOn = true } },
                        onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
                    if (cue != null) Text(subtitleDisplayText(cue.text),
                        color = Color(style.foreground), fontSize = 16.sp,
                        fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 66.dp, start = 12.dp, end = 12.dp)
                            .background(Color(style.background)).padding(horizontal = 6.dp, vertical = 3.dp))
                }
                playerError?.let { Text(it, color = Color(0xFFFF7779)) }
                Text("Gunakan kontrol pemutar untuk jeda, geser, atau putar ulang klip ini.", color = Color.LightGray, fontSize = 11.sp)
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("SELESAI MENINJAU") }
            }
        }
    }
}
