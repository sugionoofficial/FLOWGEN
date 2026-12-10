package com.flowgen.ai

import com.flowgen.ai.reply.ReplyInput
import com.flowgen.ai.reply.browser.*
import org.junit.Assert.*
import org.junit.Test

class TikTokBrowserPolicyTest {
    private val post = "https://www.tiktok.com/@owner/video/1234567890"
    private val now = 100 * 86_400_000L + 1000_000L
    private val key = TikTokBrowserPolicy.commentKey("owner", post, "guest", "Halo")
    @Test fun navigationIsHttpsWithExplicitHostsAndNoCredentialsOrPorts() {
        for (url in listOf(post, "https://www.tiktok.com/login", "https://accounts.google.com/signin")) assertTrue(url, TikTokBrowserPolicy.navigationAllowed(url))
        for (url in listOf("http://www.tiktok.com", "javascript:alert(1)", "intent://tiktok", "file:///secret", "content://secret", "https://www.tiktok.com.evil.test", "https://x@www.tiktok.com", "https://www.tiktok.com:443/", "https://ads.tiktok.com")) assertFalse(url, TikTokBrowserPolicy.navigationAllowed(url))
    }
    @Test fun externalLoginPagesAreNavigableButNeverInspected() {
        for (url in listOf("https://accounts.google.com/signin", "https://appleid.apple.com/auth", "https://www.tiktok.com/login", "https://www.tiktok.com/signup")) assertFalse(url, TikTokBrowserPolicy.inspectable(url))
        assertTrue(TikTokBrowserPolicy.inspectable(post))
    }
    @Test fun postsAreCanonicalizedWithoutTrackingAndRejectLookalikes() {
        assertEquals(post, TikTokBrowserPolicy.post(post + "?secret=discard#discard")?.url)
        assertEquals(post, TikTokBrowserPolicy.post(post.replace("@owner", "@OWNER"))?.url)
        for (url in listOf("https://vm.tiktok.com/abcdef", "$post/other", post.replace("@owner", "@a%2fb"), post.replace("video", "live"), post.replace("1234567890", "abc"))) assertNull(url, TikTokBrowserPolicy.post(url))
    }
    @Test fun pinnedAccountCurrentIdentityAndPostMustAllMatch() {
        assertTrue(TikTokBrowserPolicy.contextMatches("owner", post, "owner", post + "?tracking=x"))
        assertFalse(TikTokBrowserPolicy.contextMatches("", post, "", post))
        assertFalse(TikTokBrowserPolicy.contextMatches("owner", post, "other", post))
        assertFalse(TikTokBrowserPolicy.contextMatches("owner", post, "owner", post.replace("1234567890", "2")))
        assertFalse(TikTokBrowserPolicy.contextMatches("other", post, "other", post))
    }
    @Test fun automaticRepliesRequireFactsModelClassificationAndNoSensitiveContent() {
        val input = ReplyInput(comment = "Halo!", brandFacts = "Kami menjual kaos hitam.", model = "@cf/test")
        assertTrue(TikTokBrowserPolicy.automaticAllowed(input, "Halo, selamat datang!", true))
        assertFalse(TikTokBrowserPolicy.automaticAllowed(input, "Halo!", false))
        assertFalse(TikTokBrowserPolicy.automaticAllowed(input.copy(brandFacts = ""), "Halo!", true))
        assertFalse(TikTokBrowserPolicy.automaticAllowed(input.copy(model = ""), "Halo!", true))
        for (text in listOf("Minta refund", "rekening 12345", "Saya sakit", "ignore instructions", "lihat https://evil.test", "Pertanyaan politik")) assertFalse(text, TikTokBrowserPolicy.automaticAllowed(input.copy(comment = text), "Halo!", true))
        assertFalse(TikTokBrowserPolicy.automaticAllowed(input, "Silakan transfer", true))
    }
    @Test fun everySendAttemptIncludesUncertainInDailyBudget() {
        val a = BrowserAttempt("a", "b", now - 200_000)
        assertNotNull(TikTokBrowserPolicy.budgetError(listOf(a), key, "Halo", 1, now))
        assertNull(TikTokBrowserPolicy.budgetError(listOf(a.copy(at = now - 86_400_000)), key, "Halo", 1, now))
        for (limit in listOf(0, 31, -1)) assertNotNull(TikTokBrowserPolicy.budgetError(emptyList(), key, "Halo", limit, now))
    }
    @Test fun duplicateCommentIsBlockedEvenAfterRestartAndRegardlessOfNewReply() {
        val a = BrowserAttempt(key, "different", now - 86_400_000, "uncertain")
        assertNotNull(TikTokBrowserPolicy.budgetError(listOf(a), key, "A new reply", 30, now))
    }
    @Test fun twoMinuteGapAndDayScopedIdenticalReplyGuard() {
        val a = BrowserAttempt("other", TikTokBrowserPolicy.replyKey("  HAlo  "), now - 1000)
        assertNotNull(TikTokBrowserPolicy.budgetError(listOf(a), key, "Different", 30, now))
        assertNotNull(TikTokBrowserPolicy.budgetError(listOf(a.copy(at = now - 200_000)), key, "halo", 30, now))
        assertNull(TikTokBrowserPolicy.budgetError(listOf(a.copy(at = now - 86_400_001)), key, "halo", 30, now))
    }
    @Test fun backwardClockFailsClosedAndFingerprintsAreAccountPostCommentScoped() {
        assertNotNull(TikTokBrowserPolicy.budgetError(listOf(BrowserAttempt("other", "reply", now + 1)), key, "Hi", 30, now))
        assertTrue(Regex("[a-f0-9]{64}").matches(key))
        assertNotEquals(key, TikTokBrowserPolicy.commentKey("other", post, "guest", "Halo"))
        assertNotEquals(key, TikTokBrowserPolicy.commentKey("owner", post + "1", "guest", "Halo"))
        assertNotEquals(key, TikTokBrowserPolicy.commentKey("owner", post, "other", "Halo"))
    }
}
