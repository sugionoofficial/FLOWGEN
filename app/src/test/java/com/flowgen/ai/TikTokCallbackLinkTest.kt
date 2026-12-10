package com.flowgen.ai

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** JVM UI checks with a real Android clipboard shadow and a non-network browser fake. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class TikTokCallbackLinkTest {
    @get:Rule val compose = createComposeRule()
    private val base = "https://project.supabase.co"
    private val callback = "$base/functions/v1/tiktok-oauth/callback/"
    private val opened = mutableListOf<String>()

    private fun render(value: String = callback, browserMissing: Boolean = false) {
        val browser = object : UriHandler {
            override fun openUri(uri: String) {
                if (browserMissing) throw ActivityNotFoundException("No browser in test")
                opened += uri
            }
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalUriHandler provides browser) {
                    Box(Modifier.width(280.dp)) {
                        TikTokCallbackLink(value, serverBase = base)
                    }
                }
            }
        }
    }

    private fun copiedText(): String {
        val application: Application = RuntimeEnvironment.getApplication()
        val clipboard = application.getSystemService(ClipboardManager::class.java)
        return requireNotNull(clipboard.primaryClip).getItemAt(0).text.toString()
    }

    @Test fun copyButtonCopiesTheWholeCallbackIncludingItsFinalSlash() {
        render()
        compose.onNodeWithTag("tiktok_callback_url").assertTextEquals(callback)
        compose.onNodeWithText("Salin URL").assertIsEnabled().performClick()
        compose.onNodeWithText("URL callback disalin.").assertIsDisplayed()
        assertEquals(callback, copiedText())
        assertTrue(opened.isEmpty())
    }

    @Test fun tappingTheUnderlinedUrlOpensTheExactCallback() {
        render()
        compose.onNodeWithTag("tiktok_callback_url").performClick()
        assertEquals(listOf(callback), opened)
    }

    @Test fun openButtonUsesTheSameExactCallback() {
        render()
        compose.onNodeWithText("Buka URL").assertIsEnabled().performClick()
        assertEquals(listOf(callback), opened)
    }

    @Test fun unavailableBrowserDoesNotCrashOrPreventCopying() {
        render(browserMissing = true)
        compose.onNodeWithText("Buka URL").performClick()
        compose.onNodeWithText("Tidak dapat membuka browser. Gunakan Salin URL.").assertIsDisplayed()
        compose.onNodeWithText("Salin URL").performClick()
        compose.onNodeWithText("URL callback disalin.").assertIsDisplayed()
        assertEquals(callback, copiedText())
        assertTrue(opened.isEmpty())
    }

    @Test fun callbackFromAnotherServerIsNotExposedAsAnAction() {
        render(callback.replace("project.supabase.co", "other.test"))
        compose.onNodeWithText("Salin URL").assertDoesNotExist()
        compose.onNodeWithText("Buka URL").assertDoesNotExist()
        compose.onNodeWithTag("tiktok_callback_url").assertDoesNotExist()
        assertTrue(opened.isEmpty())
    }
}
