package com.flowgen.ai

import com.flowgen.ai.reply.ReplyInput
import com.flowgen.ai.reply.TikTokReplyPolicy as Policy
import org.junit.Assert.*
import org.junit.Test

class TikTokReplyPolicyTest {
    @Test fun acceptsOnlyExplicitHttpsTikTokPostLinks() {
        assertEquals("https://www.tiktok.com/@shop/video/123456789", Policy.videoUrl("https://www.tiktok.com/@shop/video/123456789?tracking=removed#fragment"))
        assertEquals("https://vt.tiktok.com/ZSabc123/", Policy.videoUrl(" https://vt.tiktok.com/ZSabc123/ "))
        assertEquals("https://tiktok.com/t/ZSabc123/", Policy.videoUrl("https://tiktok.com/t/ZSabc123/"))
        assertNotNull(Policy.videoUrl("https://www.tiktok.com/@shop/photo/123456"))
    }
    @Test fun rejectsCredentialUrlsLookalikesPortsScriptsAndArbitraryPaths() {
        listOf("http://www.tiktok.com/@shop/video/123", "https://tiktok.com.evil.invalid/@shop/video/123",
            "https://tiktok.com@evil.invalid/@shop/video/123", "https://evil@tiktok.com/@shop/video/123",
            "https://www.tiktok.com:8443/@shop/video/123", "javascript:alert(1)", "file:///etc/passwd",
            "https://www.tiktok.com/login?redirect=elsewhere", "https://evil.tiktok.com/@shop/video/123",
            "https://www.tiktok.com/@shop/video/123/../../login", "https://www.tiktok.com/@shop/video/%31%32%33",
            "https://vt.tiktok.com/", "not a link").forEach { assertNull(it, Policy.videoUrl(it)) }
    }
    @Test fun commentContextAndFactsAreBounded() {
        val valid = ReplyInput(comment = "Tersedia?", model = "test-model")
        assertNull(Policy.inputError(valid))
        assertNotNull(Policy.inputError(valid.copy(comment = " ")))
        assertNotNull(Policy.inputError(valid.copy(comment = "a".repeat(2001))))
        assertNotNull(Policy.inputError(valid.copy(postContext = "a".repeat(2001))))
        assertNotNull(Policy.inputError(valid.copy(brandFacts = "a".repeat(3001))))
        assertNotNull(Policy.inputError(valid.copy(comment = "a\u0000b")))
        assertNull(Policy.inputError(valid.copy(comment = "a".repeat(2000), postContext = "b".repeat(2000), brandFacts = "c".repeat(3000))))
    }
    @Test fun modelToneAndLanguageMustBeExplicitAndSupported() {
        val valid = ReplyInput(comment = "Halo", model = "test-model")
        assertNotNull(Policy.inputError(valid.copy(model = "")))
        assertNotNull(Policy.inputError(valid.copy(tone = "__proto__")))
        assertNotNull(Policy.inputError(valid.copy(language = "constructor")))
        Policy.tones.forEach { tone -> Policy.languages.forEach { language ->
            assertNull(Policy.inputError(valid.copy(tone = tone.first, language = language.first)))
        } }
    }
    @Test fun copyRequiresHumanReviewAndNonBlankShortReply() {
        assertFalse(Policy.canCopy("Terima kasih!", false))
        assertFalse(Policy.canCopy(" ", true))
        assertFalse(Policy.canCopy("x".repeat(301), true))
        assertFalse(Policy.canCopy("abc\u0000def", true))
        assertTrue(Policy.canCopy("Terima kasih!", true))
    }
    @Test fun emojiLimitsCountCodePointsWithoutSplittingSurrogates() {
        val text = "😀".repeat(301)
        assertEquals(301, Policy.characterCount(text))
        val truncated = Policy.takeCharacters(text, 300)
        assertEquals("😀".repeat(300), truncated)
        assertTrue(Policy.canCopy(truncated, true))
        assertFalse(Policy.canCopy(text, true))
    }
    @Test fun historyPartitionUsesStableDistinctSafeUserKeys() {
        val a = Policy.ownerKey("user-a")
        val b = Policy.ownerKey("user-b")
        assertEquals(a, Policy.ownerKey("user-a"))
        assertNotEquals(a, b)
        assertTrue(a.matches(Regex("[a-f0-9]{64}")))
        assertTrue(Policy.ownerKey("../arbitrary/user").matches(Regex("[a-f0-9]{64}")))
        assertEquals(20, Policy.HISTORY_LIMIT)
    }
}
