package com.flowgen.ai

import com.flowgen.ai.reply.ReplyInput
import com.flowgen.ai.reply.ReplyResult
import com.flowgen.ai.reply.browser.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TikTokBrowserBatchRunnerTest {
    private val baseNow = 100 * 86_400_000L + 1_000_000L
    private val post = "https://www.tiktok.com/@owner/video/1234567890"
    private val settings = BrowserBatchSettings("@cf/test", "friendly", "id", "Konten umum.", "Kami membuat konten musik.")
    private fun rows(n: Int = 3) = (1..n).map { BrowserComment("guest$it", "Halo $it", false, true) }
    private fun job(c: BrowserComment) = BrowserJob(TikTokBrowserPolicy.commentKey("owner", post, c.author, c.text), c)
    private fun plan(n: Int = 3, jobs: List<BrowserJob> = emptyList(), daily: Int = 10, attempts: List<BrowserAttempt> = emptyList(), rules: BrowserBatchSettings = settings) =
        TikTokBrowserBatchPolicy.prepare("owner", post, rules, rows(n), jobs, attempts, daily, baseNow)
    private fun result(input: ReplyInput, safe: Boolean = true, reply: String = "Terima kasih untuk ${input.comment}!") =
        ReplyResult(listOf(reply), "Pemeriksaan contoh", input.model, "Model uji", autoSafe = safe)

    private inner class FakePort : BrowserBatchPort {
        var clock = baseNow
        val history = mutableListOf<BrowserAttempt>()
        val ai = mutableListOf<ReplyInput>()
        val sent = mutableListOf<BrowserJob>()
        val sentAt = mutableListOf<Long>()
        val waits = mutableListOf<Long>()
        val updates = mutableMapOf<String, BrowserJob>()
        val progress = mutableListOf<BrowserBatchProgress>()
        var checks = 0
        var contextValid = true
        var cancelOnWait = false
        var failAfterReservation = false
        var aiAnswer: (ReplyInput) -> ReplyResult = { result(it) }
        override fun now() = clock
        override fun attempts() = history.toList()
        override suspend fun checkContext(plan: BrowserBatchPlan) {
            checks++
            check(contextValid) { "account/post/challenge changed" }
        }
        override suspend fun draft(input: ReplyInput): ReplyResult { ai += input; return aiAnswer(input) }
        override suspend fun waitForGap(millis: Long) {
            waits += millis
            if (cancelOnWait) throw CancellationException("User paused/backgrounded")
            clock += millis
        }
        override suspend fun send(job: BrowserJob) {
            // Models the pre-existing durable reservation contract, with no TikTok call.
            assertNull(TikTokBrowserPolicy.budgetError(history, job.key, job.reply, 30, clock))
            history += BrowserAttempt(job.key, TikTokBrowserPolicy.replyKey(job.reply), clock)
            sent += job; sentAt += clock
            if (failAfterReservation) error("uncertain delivery")
            history[history.lastIndex] = history.last().copy(state = "observed")
            updates[job.key] = job.copy(state = "observed")
        }
        override fun update(job: BrowserJob) { updates[job.key] = job }
        override fun progress(value: BrowserBatchProgress, message: String) { progress += value }
    }

    private fun run(plan: BrowserBatchPlan, port: FakePort, approved: Boolean = true) =
        runBlocking { TikTokBrowserBatchRunner.run(plan, approved, port) }

    @Test fun oneApprovalGeneratesAndSendsTheWholeFrozenQueueInOrderThenStops() {
        val p = plan(); val f = FakePort()
        val end = run(p, f)
        assertEquals(3, f.ai.size)
        assertEquals(p.items.map { it.key }, f.sent.map { it.key })
        assertEquals(3, end.observed); assertEquals(3, end.processed); assertEquals(0, end.pending)
        assertEquals("complete", end.phase)
        assertEquals(listOf(120_000L, 120_000L), f.waits)
        assertTrue(f.sentAt.zipWithNext().all { (a, b) -> b - a >= TikTokBrowserPolicy.MIN_GAP_MS })
        assertEquals(3, f.sent.map { it.key }.distinct().size)
    }

    @Test fun noApprovalMeansNoContextReadNoAiAndNoSend() {
        val f = FakePort()
        assertThrows(IllegalArgumentException::class.java) { run(plan(), f, approved = false) }
        assertEquals(0, f.checks); assertTrue(f.ai.isEmpty()); assertTrue(f.sent.isEmpty())
    }

    @Test fun unsafeClassificationIsHeldWhileOtherSafeItemsContinueWithoutIndividualApproval() {
        val f = FakePort(); f.aiAnswer = { result(it, safe = it.comment != "Halo 2") }
        val end = run(plan(), f)
        assertEquals(listOf("Halo 1", "Halo 3"), f.sent.map { it.comment.text })
        assertEquals(2, end.observed); assertEquals(1, end.held)
        assertTrue(f.updates.getValue(job(rows()[1]).key).note.startsWith("Ditahan:"))
    }

    @Test fun localSensitiveContentGateStillHoldsAnAiMarkedSafeReply() {
        val f = FakePort(); f.aiAnswer = { result(it, reply = "Silakan transfer uang") }
        val end = run(plan(1), f)
        assertEquals(1, end.held); assertTrue(f.sent.isEmpty())
    }

    @Test fun matchingCachedSafeDraftIsSentWithoutAnotherAiCall() {
        val c = rows(1).single(); val input = settings.input(c.text)
        val cached = job(c).copy(state = "review", reply = "Halo, terima kasih!", autoSafe = true, rulesKey = TikTokBrowserBatchPolicy.rulesKey(input))
        val f = FakePort(); val end = run(plan(1, jobs = listOf(cached)), f)
        assertTrue(f.ai.isEmpty()); assertEquals(1, end.observed)
        assertEquals(cached.reply, f.sent.single().reply)
    }

    @Test fun matchingUnsafeDraftIsHeldWithoutRerollingTheClassifier() {
        val c = rows(1).single(); val input = settings.input(c.text)
        val cached = job(c).copy(state = "review", reply = "Perlu pemeriksaan.", autoSafe = false, rulesKey = TikTokBrowserBatchPolicy.rulesKey(input))
        val f = FakePort(); val end = run(plan(1, jobs = listOf(cached)), f)
        assertTrue(f.ai.isEmpty()); assertTrue(f.sent.isEmpty()); assertEquals(1, end.held)
    }

    @Test fun changedSettingsInvalidateAnOlderSafeClassification() {
        val c = rows(1).single()
        val cached = job(c).copy(state = "review", reply = "Jawaban lama", autoSafe = true, rulesKey = TikTokBrowserBatchPolicy.rulesKey(settings.input(c.text)))
        val changed = settings.copy(facts = "Informasi baru yang benar.")
        val f = FakePort(); f.aiAnswer = { result(it, safe = false) }
        val end = run(plan(1, jobs = listOf(cached), rules = changed), f)
        assertEquals(changed.facts, f.ai.single().brandFacts)
        assertTrue(f.sent.isEmpty()); assertEquals(1, end.held)
    }

    @Test fun dailyBudgetStopsTheRemainderWithoutExtraAiCalls() {
        val previous = BrowserAttempt("older", "otherhash", baseNow - 200_000, "uncertain")
        val f = FakePort(); f.history += previous
        val end = run(plan(daily = 2, attempts = listOf(previous)), f)
        assertEquals(1, f.ai.size); assertEquals(1, f.sent.size)
        assertEquals("limited", end.phase); assertEquals(2, end.pending)
    }

    @Test fun identicalRepliesAreHeldWithoutSpamOrAnUnnecessaryWait() {
        val f = FakePort(); f.aiAnswer = { result(it, reply = "Terima kasih!") }
        val end = run(plan(), f)
        assertEquals(1, f.sent.size); assertEquals(2, end.held); assertTrue(f.waits.isEmpty())
    }

    @Test fun cancellationDuringSendGapStopsTheRemainingQueue() {
        val f = FakePort(); f.cancelOnWait = true
        assertThrows(CancellationException::class.java) { run(plan(), f) }
        assertEquals(1, f.sent.size)
        assertEquals("observed", f.history.single().state)
        assertEquals("waiting", f.progress.last().phase)
    }

    @Test fun uncertainOutcomeStopsImmediatelyAndNeverRetriesTheClick() {
        val f = FakePort(); f.failAfterReservation = true
        assertThrows(IllegalStateException::class.java) { run(plan(), f) }
        assertEquals(1, f.sent.size); assertEquals(1, f.ai.size)
        assertEquals("uncertain", f.history.single().state)
        assertEquals(0, f.progress.last().observed)
    }

    @Test fun contextChangeAfterAiDiscardsTheDraftBeforeAnySend() {
        val f = FakePort(); f.aiAnswer = { f.contextValid = false; result(it) }
        assertThrows(IllegalStateException::class.java) { run(plan(), f) }
        assertEquals(1, f.ai.size); assertTrue(f.sent.isEmpty()); assertTrue(f.updates.isEmpty())
    }

    @Test fun wrongModelOrProviderFailureStopsWithoutFallbackOrRetry() {
        val wrong = FakePort(); wrong.aiAnswer = { result(it).copy(model = "@cf/other") }
        assertThrows(IllegalStateException::class.java) { run(plan(), wrong) }
        assertEquals(1, wrong.ai.size); assertTrue(wrong.sent.isEmpty())
        val failed = FakePort(); failed.aiAnswer = { error("Provider unavailable") }
        assertThrows(IllegalStateException::class.java) { run(plan(), failed) }
        assertEquals(1, failed.ai.size); assertTrue(failed.sent.isEmpty())
    }

    @Test fun anAttemptAddedAfterConfirmationIsSkippedWithoutAiOrResending() {
        val p = plan(); val f = FakePort()
        f.history += BrowserAttempt(p.items[0].key, "oldreply", baseNow - 200_000, "uncertain")
        val end = run(p, f)
        assertEquals(listOf("Halo 2", "Halo 3"), f.ai.map { it.comment })
        assertEquals(2, f.sent.size); assertEquals(1, end.held)
        assertEquals("uncertain", f.updates.getValue(p.items[0].key).state)
    }
}
