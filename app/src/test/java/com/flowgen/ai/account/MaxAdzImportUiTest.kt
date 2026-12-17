package com.flowgen.ai.account

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], qualifiers = "w360dp-h640dp")
@LooperMode(LooperMode.Mode.PAUSED)
class MaxAdzImportUiTest {
    @get:Rule val compose = createComposeRule()

    private fun expand() {
        compose.setContent { MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) { MaxAdzProviderBlock(loadAccounts = { emptyList() }) }
        } }
        compose.onNodeWithText("Kelola akun").performClick()
    }

    @Test fun uploadIsVisibleAndManualFormStartsWithModesEmailThenPassword() {
        expand()
        compose.onNodeWithTag("maxadz_import_open").assertIsDisplayed()
        compose.onNodeWithText("LOGIN", substring = false).assertIsDisplayed()
        compose.onNodeWithText("DAFTAR", substring = false).assertIsDisplayed()
        compose.onNodeWithText("LUPA PASSWORD", substring = false).assertIsDisplayed()
        val modes = compose.onNodeWithTag("maxadz_modes").fetchSemanticsNode().boundsInRoot
        val email = compose.onNodeWithTag("maxadz_email").fetchSemanticsNode().boundsInRoot
        val password = compose.onNodeWithTag("maxadz_password").fetchSemanticsNode().boundsInRoot
        assertTrue(modes.bottom <= email.top)
        assertTrue(email.bottom <= password.top)
        compose.onNodeWithText("ISI EMAIL DULU UNTUK LOGIN DI SITUS", substring = false).assertDoesNotExist()
        compose.onNodeWithTag("maxadz_site_login").assertDoesNotExist()
    }

    @Test fun resetPasswordIsBeforeOtpAndSiteLoginOnlyAppearsWithEmail() {
        expand()
        compose.onNodeWithText("LUPA PASSWORD", substring = false).performClick()
        val email = compose.onNodeWithTag("maxadz_email").fetchSemanticsNode().boundsInRoot
        val password = compose.onNodeWithTag("maxadz_password").fetchSemanticsNode().boundsInRoot
        val code = compose.onNodeWithTag("maxadz_code").fetchSemanticsNode().boundsInRoot
        assertTrue(email.bottom <= password.top)
        assertTrue(password.bottom <= code.top)
        compose.onNodeWithTag("maxadz_email").performTextInput("owner@example.test")
        compose.onNodeWithTag("maxadz_site_login").performScrollTo().assertIsDisplayed()
    }

    @Test fun registrationKeepsPasswordAndConfirmationBeforeOtp() {
        expand()
        compose.onNodeWithText("DAFTAR", substring = false).performClick()
        val email = compose.onNodeWithTag("maxadz_email").fetchSemanticsNode().boundsInRoot
        val password = compose.onNodeWithTag("maxadz_password").fetchSemanticsNode().boundsInRoot
        val confirmation = compose.onNodeWithTag("maxadz_password_confirm").fetchSemanticsNode().boundsInRoot
        val code = compose.onNodeWithTag("maxadz_code").fetchSemanticsNode().boundsInRoot
        assertTrue(email.bottom <= password.top)
        assertTrue(kotlin.math.abs(password.top - confirmation.top) < 1f)
        assertTrue(password.bottom <= code.top)
    }

    @Test fun importRequiresExplicitConsentBeforeStart() {
        var consent by mutableStateOf(false)
        var starts = 0
        val rows = listOf(MaxAdzImportRow("owner@example.test", 300))
        val sources = listOf(MaxAdzImportSource(8, "Sumber", "owner@example.test"))
        compose.setContent { MaterialTheme {
            MaxAdzImportDialog("akun.csv", rows, sources, true, 8, consent, false, false, false, "", "", consent,
                {}, {}, {}, { consent = it }, {}, { starts++ })
        } }
        compose.onNodeWithTag("maxadz_import_start").assertIsNotEnabled()
        compose.onNodeWithTag("maxadz_import_consent").performClick()
        compose.onNodeWithTag("maxadz_import_start").assertIsEnabled().performClick()
        assertEquals(1, starts)
    }

    @Test fun importWithoutMatchingSourceCannotStart() {
        compose.setContent { MaterialTheme {
            MaxAdzImportDialog("akun.csv", listOf(MaxAdzImportRow("new@example.test", 300)), emptyList(), true, null, false,
                false, false, false, "", "", false, {}, {}, {}, {}, {}, {})
        } }
        compose.onNodeWithText("Tidak ada akun sumber yang cocok di CSV. Sertakan email akun aktif yang sudah menyimpan sandi.").assertIsDisplayed()
        compose.onNodeWithTag("maxadz_import_start").assertIsNotEnabled()
    }

    @Test fun heldAccountIsNotActiveAndRecoveryRequiresExplicitConsent() {
        val held = MaxAdzAccount(1, "Held", "held@example.test", 210, "submit_unknown", true, "warning", 0, "")
        val calls = mutableListOf<Pair<Int, Boolean>>()
        compose.setContent { MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MaxAdzProviderBlock(loadAccounts = { listOf(held) }, recoverAccount = { id, consent -> calls.add(id to consent) })
            }
        } }
        compose.onNodeWithText("Kelola akun").performClick()
        compose.onNodeWithText("DITAHAN", substring = false).assertIsDisplayed()
        compose.onNodeWithText("AKTIF", substring = false).assertDoesNotExist()
        compose.onNodeWithTag("maxadz_recover_1").performScrollTo().performClick()
        compose.onNodeWithTag("maxadz_recovery_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("maxadz_recovery_consent").performClick()
        compose.onNodeWithTag("maxadz_recovery_confirm").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(1 to true), calls) }
    }

    @Test fun balanceFailureKeepsCachedCreditAndHeldWarningAndCanRetry() {
        val held = MaxAdzAccount(1, "Held", "held@example.test", 210, "submit_unknown", true, "Status submit belum pasti.", 0, "")
        var attempts = 0
        var loads = 0
        compose.setContent { MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MaxAdzProviderBlock(loadAccounts = { loads++; listOf(held) }, checkBalance = { id ->
                    assertEquals(1, id); attempts++; if (attempts == 1) error("Provider offline") else 255L
                })
            }
        } }
        compose.onNodeWithText("Kelola akun").performClick()
        compose.onNodeWithTag("maxadz_balance_1").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, attempts); assertEquals(1, loads) }
        compose.onNodeWithTag("maxadz_balance_feedback_1").assertTextEquals("Provider offline")
        compose.onNodeWithText("◉ 210 poin", substring = false).assertIsDisplayed()
        compose.onNodeWithText("DITAHAN", substring = false).assertIsDisplayed()
        compose.onNodeWithText("⚠ Status submit belum pasti.", substring = false).assertIsDisplayed()
        compose.onNodeWithTag("maxadz_balance_1").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(2, attempts) }
        compose.onNodeWithTag("maxadz_balance_feedback_1").assertTextEquals("Saldo terverifikasi: 255 poin.")
        compose.onNodeWithText("◉ 255 poin", substring = false).assertIsDisplayed()
        compose.onNodeWithText("DITAHAN", substring = false).assertIsDisplayed()
    }

    @Test fun verifiedZeroUpdatesImmediatelyWithoutClearingHeldStatus() {
        val held = MaxAdzAccount(2, "Held", "held@example.test", 210, "submit_unknown", true, "warning", 0, "")
        var verified = false
        compose.setContent { MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MaxAdzProviderBlock(loadAccounts = { listOf(held.copy(points = if (verified) 0L else 210L)) }, checkBalance = { verified = true; 0L })
            }
        } }
        compose.onNodeWithText("Kelola akun").performClick()
        compose.onNodeWithTag("maxadz_balance_2").performScrollTo().performClick()
        compose.onNodeWithText("◉ 0 poin", substring = false).assertIsDisplayed()
        compose.onNodeWithText("DITAHAN", substring = false).assertIsDisplayed()
    }

    @Test fun balanceShowsLoadingAndDisablesRepeatedRequests() {
        val held = MaxAdzAccount(3, "Held", "held@example.test", 210, "submit_unknown", true, "warning", 0, "")
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        var calls = 0
        compose.setContent { MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MaxAdzProviderBlock(loadAccounts = { listOf(held) }, checkBalance = { calls++; release.await(); 220L })
            }
        } }
        compose.onNodeWithText("Kelola akun").performClick()
        compose.onNodeWithTag("maxadz_balance_3").performScrollTo().performClick()
        compose.onNodeWithTag("maxadz_balance_3").assertIsNotEnabled()
        compose.onNodeWithTag("maxadz_balance_loading_3").assertIsDisplayed()
        compose.runOnIdle { assertEquals(1, calls); release.complete(Unit) }
        compose.onNodeWithTag("maxadz_balance_3").assertIsEnabled()
    }

    @Test fun balanceStaysEnabledDuringListPollingAndQueuesAFreshReload() {
        val held = MaxAdzAccount(4, "Held", "held@example.test", 210, "submit_unknown", true, "warning", 0, "")
        val poll = kotlinx.coroutines.CompletableDeferred<Unit>()
        var loads = 0
        compose.setContent { MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                MaxAdzProviderBlock(loadAccounts = {
                    loads++
                    if (loads == 2) poll.await()
                    listOf(held.copy(points = if (loads >= 3) 255L else 210L))
                }, checkBalance = { 255L })
            }
        } }
        compose.onNodeWithText("Kelola akun").performClick()
        compose.mainClock.advanceTimeBy(15_001)
        compose.runOnIdle { assertEquals(2, loads) }
        compose.onNodeWithText("Memuat akun…").assertIsDisplayed()
        compose.onNodeWithTag("maxadz_balance_4").assertIsEnabled().performClick()
        compose.onNodeWithText("◉ 255 poin", substring = false).assertIsDisplayed()
        compose.runOnIdle { poll.complete(Unit) }
        compose.runOnIdle { assertEquals(3, loads) }
    }
}
