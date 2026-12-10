package com.flowgen.ai

import android.app.Application
import com.flowgen.ai.reply.TikTokReplyPolicy
import com.flowgen.ai.reply.browser.TikTokBrowserLedger
import com.flowgen.ai.reply.browser.TikTokBrowserPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class TikTokBrowserLedgerTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val owner = UUID.randomUUID().toString()
    private val key = TikTokBrowserPolicy.hash("test-comment")
    private fun path() = File(context.noBackupFilesDir, "tiktok-browser-ledger-${TikTokReplyPolicy.ownerKey(owner)}.json")
    @Test fun reservationIsDurableBeforeSendAndSurvivesRecreation() {
        TikTokBrowserLedger(context, owner).reserve(key, "Hello", 10)
        val second = TikTokBrowserLedger(context, owner)
        assertEquals("uncertain", second.load().single().state)
        assertThrows(IllegalStateException::class.java) { second.reserve(key, "New reply", 30) }
        second.observed(key)
        assertEquals("observed", TikTokBrowserLedger(context, owner).load().single().state)
        assertFalse(path().readText().contains("Hello"))
        assertFalse(path().readText().contains("test-comment"))
    }
    @Test fun aDifferentFlowgenUserCannotLoadAnotherUsersLedger() {
        TikTokBrowserLedger(context, owner).reserve(key, "Hello", 10)
        assertTrue(TikTokBrowserLedger(context, UUID.randomUUID().toString()).load().isEmpty())
    }
    @Test fun malformedLedgerIsNotSilentlyResetToAnEmptySendBudget() {
        path().writeText("broken data")
        assertThrows(Exception::class.java) { TikTokBrowserLedger(context, owner).load() }
        assertThrows(Exception::class.java) { TikTokBrowserLedger(context, owner).reserve(key, "Hello", 10) }
        assertEquals("broken data", path().readText())
    }
    @Test fun atomicBackupIsRecoveredRatherThanTreatedAsNoHistory() {
        TikTokBrowserLedger(context, owner).reserve(key, "Hello", 10)
        assertTrue(path().renameTo(File(path().path + ".bak")))
        assertEquals(key, TikTokBrowserLedger(context, owner).load().single().key)
    }
}
