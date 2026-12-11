package com.flowgen.ai

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.flowgen.ai.account.SubscriptionPayment
import com.flowgen.ai.account.SubscriptionPlan
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Actual Compose rendering/navigation with injected synthetic reads only.
 * Never authenticates, loads proof images, approves payments, or calls Supabase. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28], qualifiers = "w360dp-h640dp")
@LooperMode(LooperMode.Mode.PAUSED)
class AdminSubscriptionUiTest {
    @get:Rule val compose = createComposeRule()
    private val plans = listOf("PREMIUM", "PERTAMAX", "TURBO").mapIndexed { index, name ->
        SubscriptionPlan("fixture-$index", name.lowercase(), name, "Paket uji lokal", listOf("25000", "50000", "100000")[index], "IDR", "monthly", true)
    }
    private fun reviewedPayment() = SubscriptionPayment(
        id="fixture-approved", planId="fixture-0", planCode="premium", planName="PAKET UJI",
        amount="25000", currency="IDR", durationDays=30,
        bankName="LOCAL TEST", accountNumber="NOT-A-REAL-ACCOUNT", accountHolder="LOCAL TEST", instructions="Fixture only",
        status="approved", proofPath="not-requested.jpg", payerName="Local fixture", reference="",
        reviewNote="", createdAt="2026-01-01T00:00:00Z", submittedAt="2026-01-01T01:00:00Z", activatedUntil="2026-02-01T00:00:00Z",
        email="buyer@example.test"
    )

    @Test fun subscriptionSectionOpensPackagesWithoutDependingOnThePaymentQueue() {
        var paymentReads=0
        compose.setContent { MaterialTheme {
            AdminSubscriptionHub({}, loadPayments={ paymentReads++; emptyList() }) {
                AdminLanggananSection(loadPlans={ plans })
            }
        } }
        compose.onNodeWithTag("admin_subscription_tab_plans").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithText("3 paket dimuat · 3 aktif").assertIsDisplayed()
        compose.onNodeWithTag("admin_plan_fixture-0").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_list").assertHeightIsAtLeast(100.dp)
        assertEquals(0, paymentReads)
    }

    @Test fun emptyReviewQueueExplainsTheFilterAndCanReturnToPackages() {
        compose.setContent { MaterialTheme {
            AdminSubscriptionHub({}, loadPayments={ emptyList() }) { AdminLanggananSection(loadPlans={ plans }) }
        } }
        compose.onNodeWithTag("admin_subscription_tab_payments").performClick()
        compose.onNodeWithText("Tidak ada pembayaran menunggu verifikasi.").assertIsDisplayed()
        compose.onNodeWithText("Lihat paket langganan").performScrollTo().performClick()
        compose.onNodeWithTag("admin_subscription_tab_plans").assertIsSelected()
        compose.onNodeWithTag("admin_plan_fixture-0").assertIsDisplayed()
    }

    @Test fun approvedHistoryIsReachableEvenWhenNothingIsPending() {
        compose.setContent { MaterialTheme {
            PaymentReviewQueue({}, {}, loadPayments={ listOf(reviewedPayment()) })
        } }
        compose.onNodeWithText("0 menunggu persetujuan · 1 riwayat verifikasi").assertIsDisplayed()
        compose.onNodeWithText("Lihat 1 riwayat verifikasi").performScrollTo().performClick()
        compose.onNodeWithText("buyer@example.test").assertIsDisplayed()
        compose.onNodeWithText("Disetujui").assertIsDisplayed()
        compose.onNodeWithText("Setujui").assertDoesNotExist()
        compose.onNodeWithTag("admin_payments_empty").assertDoesNotExist()
    }

    @Test fun packageFailureIsVisibleAndManualRetryRecoversTheList() {
        var fail=true
        compose.setContent { MaterialTheme {
            AdminLanggananSection(loadPlans={ if(fail) throw IllegalStateException("Sesi uji berakhir. Silakan login kembali.") else plans })
        } }
        compose.onNodeWithTag("admin_plans_error").assertIsDisplayed()
        compose.onNodeWithText("Sesi uji berakhir. Silakan login kembali.").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_empty").assertDoesNotExist()
        compose.runOnIdle { fail=false }
        compose.onNodeWithText("Muat ulang").performClick()
        compose.onNodeWithText("3 paket dimuat · 3 aktif").assertIsDisplayed()
        compose.onNodeWithTag("admin_plan_fixture-0").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_error").assertDoesNotExist()
    }

    @Test fun aRealEmptyPlanResponseIsClearlyDifferentFromLoadingOrFailure() {
        compose.setContent { MaterialTheme { AdminLanggananSection(loadPlans={ emptyList() }) } }
        compose.onNodeWithTag("admin_plans_empty").assertIsDisplayed()
        compose.onNodeWithText("0 paket dimuat · 0 aktif").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_loading").assertDoesNotExist()
        compose.onNodeWithTag("admin_plans_error").assertDoesNotExist()
    }

    @Test fun initialRequestDisplaysLoadingRatherThanAnEmptyPageOrZeroCount() {
        val result=CompletableDeferred<List<SubscriptionPlan>>()
        compose.setContent { MaterialTheme { AdminLanggananSection(loadPlans={ result.await() }) } }
        compose.onNodeWithText("Memuat paket langganan…").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_loading").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_empty").assertDoesNotExist()
        compose.onNodeWithText("0 paket dimuat · 0 aktif").assertDoesNotExist()
        compose.runOnIdle { result.complete(plans) }
        compose.onNodeWithText("3 paket dimuat · 3 aktif").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_loading").assertDoesNotExist()
    }

    @Test fun refreshErrorKeepsExistingPackagesAndLabelsThemAsLastKnownData() {
        var fail=false
        compose.setContent { MaterialTheme {
            AdminLanggananSection(loadPlans={ if(fail) throw IllegalStateException("Koneksi uji terputus") else plans })
        } }
        compose.onNodeWithTag("admin_plan_fixture-0").assertIsDisplayed()
        compose.runOnIdle { fail=true }
        compose.onNodeWithText("Muat ulang").performClick()
        compose.onNodeWithText("Menampilkan data terakhir; pembaruan belum berhasil.").assertIsDisplayed()
        compose.onNodeWithTag("admin_plan_fixture-0").assertIsDisplayed()
        compose.onNodeWithTag("admin_plans_empty").assertDoesNotExist()
    }

    @Test fun failedPaymentRequestCannotClaimThatThereAreNoPayments() {
        compose.setContent { MaterialTheme {
            PaymentReviewQueue({}, {}, loadPayments={ throw IllegalStateException() })
        } }
        compose.onNodeWithTag("admin_payments_error").assertIsDisplayed()
        compose.onNodeWithText("Gagal memuat pembayaran. Coba muat ulang.").assertIsDisplayed()
        compose.onNodeWithTag("admin_payments_empty").assertDoesNotExist()
        compose.onNodeWithText("0 menunggu persetujuan · 0 riwayat verifikasi").assertDoesNotExist()
    }

    @Test fun boundedAdminViewportKeepsThePlanListVisibleAndScrollable() {
        compose.setContent { MaterialTheme {
            Column(Modifier.width(360.dp).height(560.dp)) {
                Text("ADMIN CENTER")
                Spacer(Modifier.height(120.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AdminSubscriptionHub({}, loadPayments={ emptyList() }) { AdminLanggananSection(loadPlans={ plans }) }
                }
            }
        } }
        compose.onNodeWithTag("admin_plans_list").assertHeightIsAtLeast(60.dp)
        compose.onNodeWithTag("admin_plans_list").performScrollToNode(hasText("TURBO"))
        compose.onNodeWithTag("admin_plan_fixture-2").assertIsDisplayed()
    }

    @Test fun selectedSubtabSurvivesSavedStateRestoration() {
        val restoration=StateRestorationTester(compose)
        restoration.setContent { MaterialTheme {
            AdminSubscriptionHub({}, loadPayments={ emptyList() }) { AdminLanggananSection(loadPlans={ plans }) }
        } }
        compose.onNodeWithTag("admin_subscription_tab_payments").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("admin_subscription_tab_payments").assertIsSelected()
        compose.onNodeWithText("Tidak ada pembayaran menunggu verifikasi.").assertIsDisplayed()
    }
}
