package com.flowgen.ai

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class TikTokBrowserIntroTest {
    @get:Rule val compose = createComposeRule()
    @Test fun browserEntryIsExplicitAndDoesNotNeedAnApiConfiguration() {
        var opens = 0
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { TikTokBrowserIntro(true) { opens++ } } } }
        compose.onNodeWithText("Buka browser TikTok").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, opens)
        compose.onNodeWithText("App Secret").assertDoesNotExist()
        compose.onNodeWithText("App ID FLOWGEN").assertDoesNotExist()
    }
    @Test fun browserEntryCanBeDisabledForMissingLoginOrUnsupportedAndroid() {
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { TikTokBrowserIntro(false) {} } } }
        compose.onNodeWithText("Buka browser TikTok").performScrollTo().assertIsNotEnabled()
    }
}
