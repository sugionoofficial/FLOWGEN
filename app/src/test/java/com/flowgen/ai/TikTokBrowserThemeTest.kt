package com.flowgen.ai

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import kotlin.math.max
import kotlin.math.min

/** Actual Compose text-layout colors, not visibility-only assertions. No WebView/network/login. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class TikTokBrowserThemeTest {
    @get:Rule val compose = createComposeRule()

    private fun textColor(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
        assertTrue("No text layout for $text", layouts.isNotEmpty())
        return layouts.first().layoutInput.style.color.also { assertNotEquals(Color.Unspecified, it) }
    }

    private fun contrast(name: String, foreground: Color, background: Color) {
        assertEquals("$name must be opaque", 1f, foreground.alpha, 0f)
        val high = max(foreground.luminance(), background.luminance())
        val low = min(foreground.luminance(), background.luminance())
        val ratio = (high + 0.05f) / (low + 0.05f)
        assertTrue("$name contrast $ratio is below 4.5:1", ratio >= 4.5f)
    }

    private fun assertRootTextOverridesBlackParent() {
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(LocalContentColor provides Color.Black) {
                    TikTokBrowserTheme {
                        Column {
                            Text("TikTok · Browser")
                            Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                                Text("Akun dipilih: @contoh")
                                Text("Antrean / riwayat sesi")
                            }
                        }
                    }
                }
            }
        }
        listOf("TikTok · Browser", "Akun dipilih: @contoh", "Antrean / riwayat sesi").forEach {
            assertEquals(TikTokBrowserColors.onBackground, textColor(it))
            contrast(it, textColor(it), TikTokBrowserColors.surface)
        }
    }

    @Test @Config(qualifiers = "notnight")
    fun headerAccountAndQueueTextStayReadableInSystemLightMode() = assertRootTextOverridesBlackParent()

    @Test @Config(qualifiers = "night")
    fun headerAccountAndQueueTextStayReadableInSystemDarkMode() = assertRootTextOverridesBlackParent()

    @Test fun nativePaletteMeetsNormalTextContrastOnEveryBrowserBackground() {
        listOf(TikTokBrowserColors.background, TikTokBrowserColors.surface, TikTokBrowserColors.surfaceVariant).forEach { background ->
            contrast("Main text", TikTokBrowserColors.onSurface, background)
            contrast("Help/status labels", TikTokBrowserColors.onSurfaceVariant, background)
            contrast("Accent/status text", TikTokBrowserColors.primary, background)
        }
        contrast("Primary button", TikTokBrowserColors.onPrimary, TikTokBrowserColors.primary)
    }

    @Test fun replyCardProvidesReadableCommentAndReplyTextEvenWithAnInheritedBlackColor() {
        compose.setContent {
            TikTokBrowserTheme {
                CompositionLocalProvider(LocalContentColor provides Color.Black) {
                    TikTokBrowserReplyCard {
                        Column { Text("Komentar contoh"); Text("Balasan contoh") }
                    }
                }
            }
        }
        listOf("Komentar contoh", "Balasan contoh").forEach {
            assertEquals(TikTokBrowserColors.onSurface, textColor(it))
            contrast(it, textColor(it), TikTokBrowserColors.surfaceVariant)
        }
    }

    @Test fun startupErrorHasReadableTextAndAWorkingCloseButton() {
        var closed = false
        compose.setContent { TikTokBrowserUnavailable("Browser belum tersedia.") { closed = true } }
        assertEquals(TikTokBrowserColors.onBackground, textColor("Browser belum tersedia."))
        contrast("Startup error", textColor("Browser belum tersedia."), TikTokBrowserColors.background)
        assertEquals(TikTokBrowserColors.onPrimary, textColor("Tutup"))
        compose.onNodeWithText("Tutup").performClick()
        assertTrue(closed)
    }

    @Test fun inputAndLabelUseReadableThemeColors() {
        compose.setContent {
            TikTokBrowserTheme {
                Column {
                    OutlinedTextField(value = "Teks contoh", onValueChange = {}, label = { Text("Konteks postingan") })
                }
            }
        }
        assertEquals(TikTokBrowserColors.onSurface, textColor("Teks contoh"))
        contrast("Input text", textColor("Teks contoh"), TikTokBrowserColors.surface)
        contrast("Input label", textColor("Konteks postingan"), TikTokBrowserColors.surface)
    }

    @Test fun primaryButtonKeepsDarkContrastingTextAndDisabledControlsStayDisabled() {
        compose.setContent {
            TikTokBrowserTheme {
                Column {
                    Button(onClick = {}) { Text("Mulai") }
                    Button(onClick = {}, enabled = false) { Text("Belum siap") }
                }
            }
        }
        assertEquals(TikTokBrowserColors.onPrimary, textColor("Mulai"))
        contrast("Action button", textColor("Mulai"), TikTokBrowserColors.primary)
        compose.onNodeWithText("Belum siap").assertIsNotEnabled()
    }

    @Test fun reviewDialogTitleAndBodyStayReadable() {
        compose.setContent {
            TikTokBrowserTheme {
                AlertDialog(
                    onDismissRequest = {},
                    title = { Text("Setujui satu balasan") },
                    text = { Text("Periksa fakta sebelum mengirim.") },
                    confirmButton = { TextButton(onClick = {}) { Text("Tinjau") } },
                )
            }
        }
        contrast("Dialog title", textColor("Setujui satu balasan"), TikTokBrowserColors.surfaceContainerHigh)
        contrast("Dialog body", textColor("Periksa fakta sebelum mengirim."), TikTokBrowserColors.surfaceContainerHigh)
    }
}
