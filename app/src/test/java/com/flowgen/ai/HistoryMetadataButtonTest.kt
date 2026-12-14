package com.flowgen.ai

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Callback-only UI tests: no network, authentication, or provider requests. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], qualifiers = "w360dp-h640dp")
@LooperMode(LooperMode.Mode.PAUSED)
class HistoryMetadataButtonTest {
    @get:Rule val compose = createComposeRule()

    private fun checkOriginalResult(isVideo: Boolean) {
        val media = HistoryMedia("result", "https://example.test/original", isVideo, if (isVideo) "result.mp4" else "result.png", "https://example.test/thumbnail.jpg")
        var selected: HistoryMedia? = null
        compose.setContent { MaterialTheme { HistoryCheckMetadataButton(media) { selected = it } } }
        compose.onNodeWithText("Check Metadata").assertIsEnabled().assertHasClickAction().performClick()
        assertEquals(media, selected)
        assertEquals("https://example.test/original", selected?.url)
    }

    @Test fun imageOpensMetadataWithOriginalNotThumbnail() = checkOriginalResult(false)
    @Test fun videoOpensMetadataWithOriginalNotThumbnail() = checkOriginalResult(true)

    @Test fun expiredResultCannotOpenMetadata() {
        val expired = HistoryMedia("expired", null, false, "expired.png")
        compose.setContent { MaterialTheme { HistoryCheckMetadataButton(expired) { error("must not navigate") } } }
        compose.onNodeWithText("Check Metadata").assertIsNotEnabled()
    }
}
