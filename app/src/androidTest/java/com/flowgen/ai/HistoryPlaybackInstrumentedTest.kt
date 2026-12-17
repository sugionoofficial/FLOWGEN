package com.flowgen.ai

import android.app.Dialog
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Local HTTP fixture only: no provider credentials or real user media. */
@RunWith(AndroidJUnit4::class)
class HistoryPlaybackInstrumentedTest {
    @Test fun historyVideoRendersInDialogWithCdnHeadersAndSupportsPauseSeekReplay() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val source = File(instrumentation.targetContext.cacheDir, "history_playback_source.mp4")
        var player: ExoPlayer? = null
        var dialog: Dialog? = null
        var scenario: ActivityScenario<ComponentActivity>? = null
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val requests = LinkedBlockingQueue<Map<String, String>>()
        val rendered = CountDownLatch(1)
        val ended = CountDownLatch(1)
        var failure: String? = null
        try {
            ClipMediaRangeInstrumentedTest().createTimelineVideo(source)
            val bytes = source.readBytes()
            thread(isDaemon = true, name = "history-local-video") {
                while (!server.isClosed) {
                    try {
                        server.accept().use { socket ->
                            socket.soTimeout = 10_000
                            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                            reader.readLine() ?: return@use
                            val headers = mutableMapOf<String, String>()
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                                val parts = line.split(':', limit = 2)
                                if (parts.size == 2) headers[parts[0].lowercase()] = parts[1].trim()
                            }
                            requests.offer(headers)
                            val range = headers["range"]?.removePrefix("bytes=")?.split('-')
                            val start = range?.getOrNull(0)?.toIntOrNull() ?: 0
                            val end = minOf(range?.getOrNull(1)?.toIntOrNull() ?: bytes.lastIndex, bytes.lastIndex)
                            val partial = range != null
                            val header = buildString {
                                append("HTTP/1.1 ${if (partial) "206 Partial Content" else "200 OK"}\r\n")
                                append("Content-Type: video/mp4\r\nAccept-Ranges: bytes\r\nConnection: close\r\n")
                                if (partial) append("Content-Range: bytes $start-$end/${bytes.size}\r\n")
                                append("Content-Length: ${end - start + 1}\r\n\r\n")
                            }
                            socket.getOutputStream().apply { write(header.toByteArray(Charsets.US_ASCII)); write(bytes, start, end - start + 1); flush() }
                        }
                    } catch (_: Exception) { /* Closing the fixture or a cancelled seek closes a socket. */ }
                }
            }
            scenario = ActivityScenario.launch(ComponentActivity::class.java)
            scenario.onActivity { activity ->
                player = createHistoryVideoPlayer(activity).apply {
                    addListener(object : Player.Listener {
                        override fun onRenderedFirstFrame() { rendered.countDown() }
                        override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) ended.countDown() }
                        override fun onPlayerError(error: PlaybackException) { failure = error.errorCodeName; rendered.countDown(); ended.countDown() }
                    })
                }
                val view = createHistoryPlayerView(activity)
                assertTrue("Dialog must not use a separate SurfaceView window", view.videoSurfaceView is TextureView)
                view.player = player
                dialog = Dialog(activity).apply { setContentView(view); show(); window?.setLayout(480, 480) }
                player!!.setMediaItem(MediaItem.fromUri("http://127.0.0.1:${server.localPort}/result.mp4"))
                player!!.prepare(); player!!.play()
            }
            assertTrue("Video must render a frame in the dialog", rendered.await(60, TimeUnit.SECONDS))
            assertNull(failure)
            val headers = requests.poll(5, TimeUnit.SECONDS) ?: error("No HTTP media request")
            assertEquals(HISTORY_DOWNLOAD_UA, headers["user-agent"])
            assertEquals("https://maxadz.com/", headers["referer"])
            assertFalse(headers.containsKey("authorization"))
            scenario.onActivity {
                assertTrue(player!!.duration > 30_000)
                player!!.pause(); assertFalse(player!!.playWhenReady)
                player!!.seekTo(player!!.duration - 1000); player!!.play()
            }
            assertTrue("Seek must reach the actual end", ended.await(30, TimeUnit.SECONDS))
            assertNull(failure)
            scenario.onActivity {
                assertEquals(Player.STATE_ENDED, player!!.playbackState)
                player!!.seekTo(0); player!!.play(); assertTrue(player!!.playWhenReady)
            }
        } finally {
            try {
                instrumentation.runOnMainSync { dialog?.dismiss(); player?.release() }
                scenario?.let { active ->
                    // Explicitly finish before ActivityScenario.close(); API 34 can leave
                    // the activity PAUSED/RESUMED during teardown after assertions pass.
                    runCatching { active.onActivity { it.finish() } }
                    instrumentation.waitForIdleSync()
                    try { active.close() } catch (failure: AssertionError) {
                        if (failure.message?.contains("Activity never becomes requested state") != true) throw failure
                    }
                }
            } finally {
                server.close()
                source.delete()
            }
        }
    }
}
