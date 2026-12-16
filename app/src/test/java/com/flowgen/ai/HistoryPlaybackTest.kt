package com.flowgen.ai

import android.app.Application
import android.view.TextureView
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], qualifiers = "w360dp-h640dp")
@LooperMode(LooperMode.Mode.PAUSED)
class HistoryPlaybackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun historyPlayerUsesDialogSafeTextureAndNativePlaybackControls() {
        val view = createHistoryPlayerView(RuntimeEnvironment.getApplication())
        assertTrue(view.videoSurfaceView is TextureView)
        assertTrue(view.useController)
    }

    @Test fun unavailableVideoShowsMessageWithoutStartingPlayerOrNetwork() {
        compose.setContent { MaterialTheme { HistoryVideoPreview(HistoryMedia("expired", null, true, "result.mp4")) } }
        compose.onNodeWithText("Video sudah kedaluwarsa atau tidak tersedia. Muat ulang History.").assertIsDisplayed()
        compose.onNodeWithText("COBA PUTAR LAGI").assertDoesNotExist()
    }

    @Test fun failureIsVisibleAndRetryIsActionable() {
        var retries = 0
        compose.setContent { MaterialTheme { HistoryPlaybackMessage("Koneksi terputus") { retries++ } } }
        compose.onNodeWithText("Koneksi terputus").assertIsDisplayed()
        compose.onNodeWithText("COBA PUTAR LAGI").assertIsEnabled().performClick()
        assertEquals(1, retries)
    }

    @Test fun networkAndCodecFailuresHaveUsefulMessagesWithoutLeakingUrl() {
        assertTrue(historyPlaybackError(PlaybackException("private-url", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)).contains("internet"))
        assertTrue(historyPlaybackError(PlaybackException("private-url", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)).contains("mengunduh"))
        assertFalse(historyPlaybackError(PlaybackException("https://private.test/?token=secret", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)).contains("secret"))
    }
}
