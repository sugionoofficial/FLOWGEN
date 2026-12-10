package com.flowgen.ai

import com.flowgen.ai.reply.TikTokCampaignInput
import com.flowgen.ai.reply.TikTokConnectedPolicy
import org.junit.Assert.*
import org.junit.Test

class TikTokConnectedPolicyTest {
    private val base = "https://project.supabase.co"
    @Test fun oauthBrowserUrlMustUseExactServerAndPath() {
        val url = "$base/functions/v1/tiktok-oauth/start/?state=${"a".repeat(64)}"
        assertTrue(TikTokConnectedPolicy.startUrl(url, base))
        for (bad in listOf(url.replace("https:", "http:"), url.replace("project.supabase.co", "evil.test"), url.replace("/start/", "/callback/"), "$url&token=secret", "$url#extra", url.replace("https://", "https://user@"), url.replace(".co/", ".co:443/"))) {
            assertFalse(bad, TikTokConnectedPolicy.startUrl(bad, base))
        }
    }
    @Test fun callbackMustKeepItsExactPathAndFinalSlash() {
        val callback = "$base/functions/v1/tiktok-oauth/callback/"
        assertTrue(TikTokConnectedPolicy.callbackUrl(callback, base))
        assertTrue(TikTokConnectedPolicy.callbackUrl(callback, "$base/"))
        assertFalse(TikTokConnectedPolicy.callbackUrl(callback.dropLast(1), base))
        assertFalse(TikTokConnectedPolicy.callbackUrl(callback.replace("/callback/", "/start/"), base))
    }
    @Test fun callbackActionsCannotOpenOrCopyAnotherOriginOrCredentialBearingUrl() {
        val callback = "$base/functions/v1/tiktok-oauth/callback/"
        for (bad in listOf("", " $callback", "$callback ", callback.replace("https:", "http:"), callback.replace("project.supabase.co", "evil.test"), "$callback?token=secret", "$callback#extra", callback.replace("https://", "https://user@"), callback.replace(".co/", ".co:443/"))) {
            assertFalse(bad, TikTokConnectedPolicy.callbackUrl(bad, base))
        }
    }
    @Test fun callbackCannotBeBuiltFromAnInvalidServerBase() {
        for (bad in listOf("", "http://project.supabase.co", "https://user@project.supabase.co", "https://project.supabase.co:443", "$base/path", "$base?token=secret", "$base#fragment")) {
            assertFalse(bad, TikTokConnectedPolicy.callbackUrl("$bad/functions/v1/tiktok-oauth/callback/", bad))
        }
    }
    @Test fun nativeProofIsRandomAndOnlyItsHashIsSentAtInitiation() {
        val first = TikTokConnectedPolicy.proof(); val second = TikTokConnectedPolicy.proof()
        assertTrue(Regex("[a-f0-9]{64}").matches(first)); assertNotEquals(first, second)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", TikTokConnectedPolicy.hash("abc"))
        assertNotEquals(first, TikTokConnectedPolicy.hash(first))
    }
    @Test fun uncertainAndSendingStatesCanNeverBeRetriedFromUi() {
        for (state in listOf("queued", "sending", "sent", "uncertain", "skipped")) assertFalse(TikTokConnectedPolicy.canSend("Halo", true, state))
        assertTrue(TikTokConnectedPolicy.canSend("Halo", true, "review"))
        assertTrue(TikTokConnectedPolicy.canSend("Halo", true, "failed"))
    }
    @Test fun publicSendRequiresReviewedNonblankValidText() {
        assertFalse(TikTokConnectedPolicy.canSend("Halo", false, "review"))
        assertFalse(TikTokConnectedPolicy.canSend("  ", true, "review"))
        assertFalse(TikTokConnectedPolicy.canSend("A\u0000B", true, "review"))
        assertFalse(TikTokConnectedPolicy.canSend("A\u007fB", true, "review"))
        assertTrue(TikTokConnectedPolicy.canSend("🙂".repeat(300), true, "review"))
        assertFalse(TikTokConnectedPolicy.canSend("🙂".repeat(301), true, "review"))
    }
    @Test fun automaticModeRequiresSeparateConsentAndFacts() {
        val input = TikTokCampaignInput(videoIds = setOf("1001"), model = "@cf/model", consent = true)
        assertTrue(TikTokConnectedPolicy.canStart(input))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(mode = "auto")))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(mode = "auto", facts = "Fakta produk yang benar.")))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(mode = "auto", autoConsent = true)))
        assertTrue(TikTokConnectedPolicy.canStart(input.copy(mode = "auto", facts = "Fakta produk yang benar.", autoConsent = true)))
    }
    @Test fun dailyAndPostCapsApplyToAllUsers() {
        val input = TikTokCampaignInput(videoIds = setOf("1001"), model = "@cf/model", consent = true)
        for (limit in listOf("", "0", "31", "-1", "abc")) assertFalse(TikTokConnectedPolicy.canStart(input.copy(dailyLimit = limit)))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(videoIds = emptySet())))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(videoIds = setOf("1", "2", "3", "4"))))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(consent = false)))
        assertFalse(TikTokConnectedPolicy.canStart(input.copy(model = "")))
    }
}
