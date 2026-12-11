package com.flowgen.ai

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.flowgen.ai.reply.browser.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class TikTokBrowserBatchUiTest {
    @get:Rule val compose = createComposeRule()
    private fun plan() = TikTokBrowserBatchPolicy.prepare(
        "owner", "https://www.tiktok.com/@owner/video/1234567890",
        BrowserBatchSettings("@cf/test", "friendly", "id", "Konten umum", "Informasi kanal musik"),
        listOf(BrowserComment("guest", "Halo!", false, true)), emptyList(), emptyList(), 10, 1_000_000L,
    )

    @Test fun onePublicSendConsentEnablesOneBatchWithoutPerCommentControls() {
        var starts = 0
        compose.setContent { TikTokBrowserTheme { TikTokBrowserBatchConfirmation(plan(), onCancel = {}) { approved -> assertTrue(approved); starts++ } } }
        compose.onNodeWithTag("tiktok_batch_confirm").assertIsNotEnabled()
        assertEquals(0, starts)
        compose.onNodeWithTag("tiktok_batch_consent").performScrollTo().performClick()
        compose.onNodeWithTag("tiktok_batch_confirm").assertIsEnabled().performClick()
        assertEquals(1, starts)
        compose.onNodeWithTag("tiktok_batch_confirm").assertIsNotEnabled()
        compose.onNodeWithText("Tinjau & kirim").assertDoesNotExist()
    }

    @Test fun cancellingNeverInvokesTheBatchRunner() {
        var starts = 0; var cancels = 0
        compose.setContent { TikTokBrowserTheme { TikTokBrowserBatchConfirmation(plan(), onCancel = { cancels++ }) { starts++ } } }
        compose.onNodeWithText("Batal").performClick()
        assertEquals(1, cancels); assertEquals(0, starts)
    }

    @Test fun aChangedPlanRequiresFreshConsent() {
        val current = mutableStateOf(plan())
        compose.setContent { TikTokBrowserTheme { TikTokBrowserBatchConfirmation(current.value, onCancel = {}) {} } }
        compose.onNodeWithTag("tiktok_batch_consent").performScrollTo().performClick()
        compose.onNodeWithTag("tiktok_batch_confirm").assertIsEnabled()
        compose.runOnIdle { current.value = current.value.copy(createdAt = current.value.createdAt + 1) }
        compose.onNodeWithTag("tiktok_batch_confirm").assertIsNotEnabled()
    }

    @Test fun unavailableBatchButtonExplainsTheMissingRequirement() {
        var prepares = 0
        compose.setContent { TikTokBrowserTheme { TikTokBrowserBatchAction(false, "Isi fakta/FAQ terlebih dahulu.") { prepares++ } } }
        compose.onNodeWithText("Kirim semua dengan AI").assertIsNotEnabled()
        compose.onNodeWithText("Isi fakta/FAQ terlebih dahulu.").assertIsDisplayed()
        assertEquals(0, prepares)
    }

    @Test fun progressDistinguishesObservedHeldAndUnfinishedInsteadOfClaimingEverythingWasSent() {
        val progress = BrowserBatchProgress(3, processed = 1, observed = 0, held = 1, phase = "paused")
        compose.setContent { TikTokBrowserTheme { TikTokBrowserBatchStatus(progress) } }
        compose.onNodeWithText("Antrean AI · 1/3 selesai diproses").assertIsDisplayed()
        compose.onNodeWithText("0 balasan terlihat · 1 ditahan/dilewati · 2 belum selesai").assertIsDisplayed()
        compose.onNodeWithText("Dijeda. Periksa status tiap upaya; hasil belum pasti tidak dikirim ulang.").assertIsDisplayed()
    }
}
