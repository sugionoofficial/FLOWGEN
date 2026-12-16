package com.flowgen.ai

import android.content.Context
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException

/** No session/cookie headers: only the signing request may carry app credentials. */
internal fun historyPlaybackHttpFactory(): DefaultHttpDataSource.Factory = DefaultHttpDataSource.Factory()
    .setUserAgent(HISTORY_DOWNLOAD_UA)
    .setDefaultRequestProperties(mapOf("Referer" to "https://maxadz.com/"))
    .setConnectTimeoutMs(20_000)
    .setReadTimeoutMs(30_000)

internal fun createHistoryVideoPlayer(context: Context): ExoPlayer = ExoPlayer.Builder(context)
    .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, historyPlaybackHttpFactory())))
    .build()

/** TextureView is important inside a Compose Dialog + scroll container (no separate surface window). */
internal fun createHistoryPlayerView(context: Context): PlayerView =
    LayoutInflater.from(context).inflate(R.layout.history_video_player, null, false) as PlayerView

internal fun historyPlaybackError(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        when (status) {
            401, 403 -> "Akses video ditolak atau tautan kedaluwarsa. Coba lagi untuk memperbarui tautan, atau muat ulang History."
            404, 410 -> "Video sudah tidak tersedia di server. File yang dihapus setelah 24 jam tidak dapat diputar kembali."
            else -> "Server video tidak dapat diakses${status?.let { " (HTTP $it)" }.orEmpty()}. Coba lagi."
        }
    }
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Koneksi video terputus. Periksa internet lalu coba lagi."
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "Format video tidak didukung pemutar perangkat ini. Anda masih dapat mengunduh video."
    else -> "Video gagal diputar (${error.errorCodeName}). Coba lagi atau unduh videonya."
}

@Composable
internal fun HistoryPlaybackMessage(message: String, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, color = Color.White, fontSize = 12.sp)
        if (onRetry != null) Button(onClick = onRetry) { Text("COBA PUTAR LAGI") }
    }
}

@Composable
internal fun HistoryVideoPreview(media: HistoryMedia) {
    var attempt by remember(media.key, media.url) { mutableIntStateOf(0) }
    key(media.key, media.url, attempt) {
        var url by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val unavailable = media.url.isNullOrBlank()
        LaunchedEffect(media.key, media.url, attempt) {
            if (!unavailable) {
                try { url = refreshHistoryMediaUrl(media) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "Tautan video tidak dapat dimuat. Coba lagi." }
            }
        }
        when {
            unavailable -> HistoryPlaybackMessage("Video sudah kedaluwarsa atau tidak tersedia. Muat ulang History.")
            error != null -> HistoryPlaybackMessage(error!!) { attempt++ }
            url != null -> key(url) { HistoryReadyVideo(url!!) { attempt++ } }
            else -> Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color(0xFFFF3038), modifier = Modifier.size(28.dp))
                Text("Menyiapkan video…", color = Color.LightGray, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun HistoryReadyVideo(url: String, onRetry: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(url, lifecycle) { createHistoryVideoPlayer(context) }
    var loading by remember(player) { mutableStateOf(true) }
    var playing by remember(player) { mutableStateOf(false) }
    var ended by remember(player) { mutableStateOf(false) }
    var error by remember(player) { mutableStateOf<String?>(null) }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                ended = state == Player.STATE_ENDED
            }
            override fun onPlayerError(failure: PlaybackException) { loading = false; error = historyPlaybackError(failure) }
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    Column(Modifier.fillMaxWidth().background(Color.Black)) {
        Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
            AndroidView(factory = { ctx -> createHistoryPlayerView(ctx).apply { this.player = player } },
                update = { it.keepScreenOn = playing }, onRelease = { it.player = null }, modifier = Modifier.fillMaxSize())
            if (loading && error == null) CircularProgressIndicator(color = Color(0xFFFF3038), modifier = Modifier.size(32.dp))
        }
        if (error != null) HistoryPlaybackMessage(error!!, onRetry)
        else TextButton(onClick = {
            if (ended) player.seekTo(0L)
            if (player.isPlaying) player.pause() else player.play()
        }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null, tint = Color.White)
            Text(if (playing) "JEDA" else if (ended) "PUTAR ULANG" else "PUTAR VIDEO", color = Color.White)
        }
    }
}
