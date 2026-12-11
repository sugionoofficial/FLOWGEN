package com.flowgen.ai

import com.flowgen.ai.reply.browser.*
import org.junit.Assert.*
import org.junit.Test

class TikTokBrowserBatchPolicyTest {
    private val now = 100 * 86_400_000L + 1_000_000L
    private val post = "https://www.tiktok.com/@owner/video/1234567890"
    private val settings = BrowserBatchSettings("@cf/test", "friendly", "id", "Konten umum.", "Kami membuat konten musik.")
    private fun comment(i: Int) = BrowserComment("guest$i", "Halo $i", false, true)
    private fun job(c: BrowserComment) = BrowserJob(TikTokBrowserPolicy.commentKey("owner", post, c.author, c.text), c)
    private fun plan(rows: List<BrowserComment> = listOf(comment(1)), jobs: List<BrowserJob> = emptyList(), attempts: List<BrowserAttempt> = emptyList(), daily: Int = 10) =
        TikTokBrowserBatchPolicy.prepare("owner", post, settings, rows, jobs, attempts, daily, now)

    @Test fun prepareFreezesOnlyTheCurrentLoadedSnapshotWithoutInventingDrafts() {
        val rows = mutableListOf(comment(1), comment(2))
        val p = plan(rows)
        rows.add(comment(3))
        assertEquals(2, p.items.size)
        assertTrue(p.items.all { it.reply.isEmpty() && it.state == "queued" })
        assertEquals(settings, p.settings)
        assertEquals(10, p.remainingAtPreview)
    }

    @Test fun selfRepliedUnsupportedDuplicateAndPreviouslyAttemptedCommentsAreExcluded() {
        val attempted = comment(6)
        val rows = listOf(comment(1), comment(2).copy(author = "owner"), comment(3).copy(replied = true),
            comment(4).copy(replyControl = false), comment(5), comment(5), attempted)
        val p = plan(rows, attempts = listOf(BrowserAttempt(job(attempted).key, "hash", now - 200_000)))
        assertEquals(listOf(comment(1)), p.items.map { it.comment })
        assertEquals(6, p.excluded)
    }

    @Test fun manuallySkippedAndUncertainJobsNeverReturnToTheBatch() {
        val rows = (1..4).map(::comment)
        val jobs = listOf(job(rows[0]).copy(state = "skipped"), job(rows[1]).copy(state = "uncertain"), job(rows[2]).copy(state = "observed"))
        assertEquals(listOf(rows[3]), plan(rows, jobs).items.map { it.comment })
    }

    @Test fun snapshotAndSessionQueueAreBounded() {
        assertEquals(30, plan((1..40).map(::comment)).items.size)
        val old = (101..149).map { job(comment(it)) }
        assertEquals(1, plan((1..3).map(::comment), old).items.size)
        val full = old + job(comment(1)).copy(state = "review", reply = "Halo")
        assertEquals(listOf(comment(1)), plan(listOf(comment(1), comment(2)), full).items.map { it.comment })
    }

    @Test fun noEligibleCommentsAndFullQueueFailClearly() {
        assertThrows(IllegalStateException::class.java) { plan(listOf(comment(1).copy(replied = true))) }
        assertThrows(IllegalStateException::class.java) { plan(jobs = (101..150).map { job(comment(it)) }) }
    }

    @Test fun factsValidSettingsOwnedPostAndDailyLimitAreRequired() {
        for (bad in listOf(settings.copy(facts = ""), settings.copy(model = ""), settings.copy(tone = "invalid"), settings.copy(context = "x".repeat(2001)))) {
            assertThrows(Exception::class.java) { TikTokBrowserBatchPolicy.prepare("owner", post, bad, listOf(comment(1)), emptyList(), emptyList(), 10, now) }
        }
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.prepare("other", post, settings, listOf(comment(1)), emptyList(), emptyList(), 10, now) }
        for (n in listOf(0, 31)) assertThrows(IllegalArgumentException::class.java) { plan(daily = n) }
    }

    @Test fun quotaAndBackwardClockBlockPreparationIncludingUncertainAttempts() {
        val previous = BrowserAttempt("other", "hash", now - 200_000, "uncertain")
        assertThrows(IllegalStateException::class.java) { plan(attempts = listOf(previous), daily = 1) }
        assertThrows(IllegalStateException::class.java) { plan(attempts = listOf(previous.copy(at = now + 1))) }
        assertEquals(1, plan(attempts = listOf(previous), daily = 2).remainingAtPreview)
    }

    @Test fun explicitApprovalAndFreshSnapshotAreRequiredBeforeAnyRun() {
        val p = plan()
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.validateApproval(p, false, now) }
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.validateApproval(p, true, now - 1) }
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.validateApproval(p, true, now + TikTokBrowserBatchPolicy.APPROVAL_TTL_MS + 1) }
        TikTokBrowserBatchPolicy.validateApproval(p, true, now)
    }

    @Test fun tamperedTargetAndRepeatedTargetAreRejectedBeforeRun() {
        val p = plan()
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.validateApproval(p.copy(items = p.items + p.items), true, now) }
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.validateApproval(p.copy(items = listOf(p.items[0].copy(key = "wrong"))), true, now) }
        assertThrows(IllegalArgumentException::class.java) { TikTokBrowserBatchPolicy.validateApproval(p.copy(post = post.replace("1234567890", "2")), true, now) }
    }

    @Test fun cachedDraftRequiresAllOriginalInputsAndAValidReply() {
        val c = comment(1); val input = settings.input(c.text)
        val draft = job(c).copy(state = "review", reply = "Terima kasih!", autoSafe = true, rulesKey = TikTokBrowserBatchPolicy.rulesKey(input))
        assertTrue(TikTokBrowserBatchPolicy.reusable(draft, input))
        for (changed in listOf(input.copy(model = "@cf/other"), input.copy(tone = "casual"), input.copy(language = "en"),
            input.copy(brandFacts = "Fakta lain"), input.copy(postContext = "Konteks lain"), input.copy(comment = "Komentar lain"))) {
            assertFalse(TikTokBrowserBatchPolicy.reusable(draft, changed))
        }
        assertFalse(TikTokBrowserBatchPolicy.reusable(draft.copy(reply = ""), input))
        assertFalse(TikTokBrowserBatchPolicy.reusable(draft.copy(rulesKey = ""), input))
        assertFalse(TikTokBrowserBatchPolicy.reusable(draft.copy(state = "observed"), input))
    }

    @Test fun cachedUnsafeClassificationIsReusableButNeverMadeAutomaticallySafe() {
        val c = comment(1); val input = settings.input(c.text)
        val draft = job(c).copy(state = "review", reply = "Terima kasih!", autoSafe = false, rulesKey = TikTokBrowserBatchPolicy.rulesKey(input))
        assertTrue(TikTokBrowserBatchPolicy.reusable(draft, input))
        assertFalse(TikTokBrowserPolicy.automaticAllowed(input, draft.reply, draft.autoSafe))
    }

    @Test fun budgetDistinguishesWaitHoldAndStopWithoutRemovingAnySendLimits() {
        val p = BrowserAttempt("other", TikTokBrowserPolicy.replyKey("Halo"), now - 1_000, "uncertain")
        assertEquals("wait", TikTokBrowserBatchPolicy.budget(listOf(p), "new", "Berbeda", 10, now).kind)
        assertEquals(119_000L, TikTokBrowserBatchPolicy.budget(listOf(p), "new", "Berbeda", 10, now).waitMillis)
        assertEquals("hold", TikTokBrowserBatchPolicy.budget(listOf(p), "other", "Berbeda", 10, now).kind)
        assertEquals("hold", TikTokBrowserBatchPolicy.budget(listOf(p), "new", "  HALO ", 10, now).kind)
        assertEquals("stop", TikTokBrowserBatchPolicy.budget(listOf(p), "new", "Berbeda", 1, now).kind)
        assertEquals("stop", TikTokBrowserBatchPolicy.budget(listOf(p.copy(at = now + 1)), "new", "Berbeda", 10, now).kind)
        assertEquals("allow", TikTokBrowserBatchPolicy.budget(listOf(p.copy(at = now - 200_000)), "new", "Berbeda", 10, now).kind)
        assertEquals("allow", TikTokBrowserBatchPolicy.budget(listOf(p.copy(at = now - 86_400_001)), "new", "Halo", 10, now).kind)
    }
}
