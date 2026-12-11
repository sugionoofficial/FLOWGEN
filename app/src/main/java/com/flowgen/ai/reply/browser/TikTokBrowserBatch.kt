package com.flowgen.ai.reply.browser

import com.flowgen.ai.reply.ReplyInput
import com.flowgen.ai.reply.ReplyResult
import com.flowgen.ai.reply.TikTokReplyPolicy

/** Frozen, in-memory settings. Never contains TikTok credentials or a FLOWGEN token. */
data class BrowserBatchSettings(
    val model: String,
    val tone: String,
    val language: String,
    val context: String,
    val facts: String,
) {
    fun input(comment: String) = ReplyInput(comment, context, facts, tone, language, model)
}

data class BrowserBatchPlan(
    val account: String,
    val post: String,
    val settings: BrowserBatchSettings,
    val items: List<BrowserJob>,
    val excluded: Int,
    val daily: Int,
    val remainingAtPreview: Int,
    val createdAt: Long,
)

data class BrowserBatchProgress(
    val total: Int,
    val processed: Int = 0,
    val observed: Int = 0,
    val held: Int = 0,
    val phase: String = "checking",
    val waitMillis: Long = 0,
) {
    val pending: Int get() = (total - processed).coerceAtLeast(0)
    fun summary() = "$observed balasan terlihat · $held ditahan/dilewati · $pending belum selesai"
}

data class BrowserBatchBudget(val kind: String, val message: String = "", val waitMillis: Long = 0)

object TikTokBrowserBatchPolicy {
    const val APPROVAL_TTL_MS = 5 * 60_000L
    const val MAX_BATCH = 30

    /** Binds a cached classifier result to ALL AI inputs, not just the comment. */
    fun rulesKey(input: ReplyInput): String = TikTokBrowserPolicy.hash(
        listOf(input.comment, input.postContext, input.brandFacts, input.tone, input.language, input.model)
            .joinToString("") { "${it.length}:$it" }
    )

    private fun validateSettings(settings: BrowserBatchSettings, daily: Int) {
        require(settings.facts.isNotBlank()) { "Isi panduan jawaban / fakta / FAQ sekali sebelum Kirim semua." }
        TikTokReplyPolicy.inputError(settings.input("Validasi"))?.let { error(it) }
        require(daily in 1..30) { "Batas kirim harian harus 1–30." }
    }

    fun prepare(
        account: String, post: String, settings: BrowserBatchSettings, rows: List<BrowserComment>,
        jobs: List<BrowserJob>, attempts: List<BrowserAttempt>, daily: Int, now: Long,
    ): BrowserBatchPlan {
        require(TikTokBrowserPolicy.contextMatches(account, post, account, post)) { "Buka satu postingan milik akun yang dikonfirmasi." }
        validateSettings(settings, daily)
        check(attempts.none { it.at > now }) { "Jam perangkat mundur. Periksa waktu perangkat." }
        val remaining = (daily - attempts.count { it.at / 86_400_000 == now / 86_400_000 }).coerceAtLeast(0)
        check(remaining > 0) { "Batas kirim harian tercapai; Kirim semua tidak dimulai." }
        val known = jobs.groupBy { it.key }
        val duplicates = rows.groupingBy { it.author to it.text }.eachCount()
        val availableSlots = (TikTokBrowserPolicy.MAX_QUEUE - jobs.size).coerceAtLeast(0)
        var newItems = 0
        val items = rows.take(MAX_BATCH).mapNotNull { c ->
            if (TikTokBrowserPolicy.handle(c.author) != c.author || c.author == account || c.replied || !c.replyControl ||
                duplicates[c.author to c.text] != 1 || TikTokReplyPolicy.inputError(settings.input(c.text)) != null) return@mapNotNull null
            val key = TikTokBrowserPolicy.commentKey(account, post, c.author, c.text)
            if (attempts.any { it.key == key }) return@mapNotNull null
            val previous = known[key]
            if (previous != null) {
                if (previous.size != 1 || previous[0].state !in setOf("queued", "review")) return@mapNotNull null
                previous[0].copy(comment = c)
            } else {
                if (newItems >= availableSlots) return@mapNotNull null
                newItems++
                BrowserJob(key, c)
            }
        }
        check(items.isNotEmpty()) { "Tidak ada komentar yang bisa masuk antrean: sudah dibalas/dicoba, dilewati, atau tombol Balas belum dikenali." }
        return BrowserBatchPlan(account, post, settings, items.toList(), (rows.size - items.size).coerceAtLeast(0), daily, remaining, now)
    }

    fun validateApproval(plan: BrowserBatchPlan, approved: Boolean, now: Long) {
        require(approved) { "Setujui satu antrean kirim publik terlebih dahulu." }
        require(now >= plan.createdAt && now - plan.createdAt <= APPROVAL_TTL_MS) { "Konfirmasi antrean kedaluwarsa. Tekan Kirim semua lagi untuk membaca ulang halaman." }
        require(TikTokBrowserPolicy.contextMatches(plan.account, plan.post, plan.account, plan.post))
        validateSettings(plan.settings, plan.daily)
        require(plan.items.size in 1..MAX_BATCH && plan.items.map { it.key }.distinct().size == plan.items.size)
        plan.items.forEach { item ->
            require(item.state in setOf("queued", "review") && !item.comment.replied && item.comment.replyControl)
            require(item.comment.author != plan.account && TikTokBrowserPolicy.handle(item.comment.author) == item.comment.author)
            require(TikTokReplyPolicy.inputError(plan.settings.input(item.comment.text)) == null)
            require(item.key == TikTokBrowserPolicy.commentKey(plan.account, plan.post, item.comment.author, item.comment.text))
        }
    }

    fun reusable(job: BrowserJob, input: ReplyInput): Boolean = job.state == "review" &&
        job.rulesKey == rulesKey(input) && TikTokReplyPolicy.canCopy(job.reply, true)

    /** Same local limits as single-send. WAIT is scheduled, never a second click. */
    fun budget(attempts: List<BrowserAttempt>, key: String, reply: String, daily: Int, now: Long): BrowserBatchBudget = when {
        daily !in 1..30 -> BrowserBatchBudget("stop", "Batas harian harus 1–30.")
        attempts.any { it.at > now } -> BrowserBatchBudget("stop", "Jam perangkat mundur. Periksa waktu perangkat.")
        attempts.any { it.key == key } -> BrowserBatchBudget("hold", "Komentar ini sudah pernah dicoba; tidak dikirim ulang.")
        attempts.count { it.at / 86_400_000 == now / 86_400_000 } >= daily -> BrowserBatchBudget("stop", "Batas kirim harian perangkat tercapai (reset 00:00 UTC).")
        attempts.any { it.replyHash == TikTokBrowserPolicy.replyKey(reply) && now - it.at < TikTokBrowserPolicy.DUPLICATE_MS } ->
            BrowserBatchBudget("hold", "Balasan identik sudah dicoba dalam 24 jam; tidak dikirim lagi.")
        attempts.any { now - it.at < TikTokBrowserPolicy.MIN_GAP_MS } -> BrowserBatchBudget(
            "wait", waitMillis = TikTokBrowserPolicy.MIN_GAP_MS - (now - attempts.maxOf { it.at })
        )
        else -> BrowserBatchBudget("allow")
    }
}

/** All side effects are supplied by the foreground Activity; tests use a fake clock/AI/DOM. */
interface BrowserBatchPort {
    fun now(): Long
    fun attempts(): List<BrowserAttempt>
    suspend fun checkContext(plan: BrowserBatchPlan)
    suspend fun draft(input: ReplyInput): ReplyResult
    suspend fun waitForGap(millis: Long)
    /** Must reserve durably, click once and return ONLY after parent-scoped observation. */
    suspend fun send(job: BrowserJob)
    fun update(job: BrowserJob)
    fun progress(value: BrowserBatchProgress, message: String)
}

object TikTokBrowserBatchRunner {
    suspend fun run(plan: BrowserBatchPlan, approved: Boolean, port: BrowserBatchPort): BrowserBatchProgress {
        TikTokBrowserBatchPolicy.validateApproval(plan, approved, port.now())
        var progress = BrowserBatchProgress(plan.items.size)
        port.progress(progress, "AI memproses ${progress.total} komentar dalam antrean yang disetujui…")
        for (item in plan.items) {
            port.checkContext(plan)
            val attempts = port.attempts()
            check(attempts.none { it.at > port.now() }) { "Jam perangkat mundur. Antrean dihentikan." }
            if (attempts.count { it.at / 86_400_000 == port.now() / 86_400_000 } >= plan.daily) {
                progress = progress.copy(phase = "limited")
                port.progress(progress, "Batas kirim harian tercapai. ${progress.summary()}")
                return progress
            }
            val previous = attempts.firstOrNull { it.key == item.key }
            if (previous != null) {
                port.update(item.copy(state = previous.state, note = "Pernah dicoba; tidak dikirim ulang."))
                progress = progress.copy(processed = progress.processed + 1, held = progress.held + 1)
                port.progress(progress, "Komentar yang sudah dicoba dilewati. ${progress.summary()}")
                continue
            }
            val input = plan.settings.input(item.comment.text)
            val job = if (TikTokBrowserBatchPolicy.reusable(item, input)) item else {
                progress = progress.copy(phase = "drafting")
                port.progress(progress, "AI menyusun balasan ${progress.processed + 1}/${progress.total}…")
                val result = port.draft(input)
                port.checkContext(plan)
                check(result.model == input.model) { "Model AI berubah. Antrean dihentikan." }
                val reply = result.replies.firstOrNull()?.trim().orEmpty()
                check(TikTokReplyPolicy.canCopy(reply, true)) { "AI belum menghasilkan balasan yang valid. Antrean dihentikan." }
                item.copy(reply = reply, state = "review", note = result.reviewNote,
                    autoSafe = TikTokBrowserPolicy.automaticAllowed(input, reply, result.autoSafe),
                    rulesKey = TikTokBrowserBatchPolicy.rulesKey(input))
            }
            port.update(job)
            if (!TikTokBrowserPolicy.automaticAllowed(input, job.reply, job.autoSafe)) {
                port.update(job.copy(autoSafe = false, note = "Ditahan: AI/pemeriksaan lokal belum menyatakan aman untuk kirim otomatis. ${job.note}".take(600)))
                progress = progress.copy(processed = progress.processed + 1, held = progress.held + 1, phase = "checking")
                port.progress(progress, "Balasan ditahan, tanpa klik Kirim. ${progress.summary()}")
                continue
            }
            while (true) {
                port.checkContext(plan)
                val decision = TikTokBrowserBatchPolicy.budget(port.attempts(), job.key, job.reply, plan.daily, port.now())
                when (decision.kind) {
                    "stop" -> {
                        progress = progress.copy(phase = "limited")
                        port.progress(progress, "${decision.message} ${progress.summary()}")
                        return progress
                    }
                    "hold" -> {
                        port.update(job.copy(note = "Ditahan: ${decision.message}"))
                        progress = progress.copy(processed = progress.processed + 1, held = progress.held + 1, phase = "checking")
                        port.progress(progress, "${decision.message} ${progress.summary()}")
                        break
                    }
                    "wait" -> {
                        progress = progress.copy(phase = "waiting", waitMillis = decision.waitMillis)
                        port.progress(progress, "Menunggu jeda antar kiriman (${(decision.waitMillis + 999) / 1000} dtk). AI melanjutkan sendiri setelah jeda.")
                        port.waitForGap(decision.waitMillis)
                    }
                    "allow" -> {
                        progress = progress.copy(phase = "sending", waitMillis = 0)
                        port.progress(progress, "Mengirim balasan ${progress.processed + 1}/${progress.total} satu kali…")
                        // No catch/retry: pause, CAPTCHA, ambiguous DOM or uncertain delivery
                        // aborts the entire remaining batch through the Activity's epoch guard.
                        port.send(job)
                        progress = progress.copy(processed = progress.processed + 1, observed = progress.observed + 1, phase = "checking")
                        port.progress(progress, "Balasan terlihat di halaman. ${progress.summary()}")
                        break
                    }
                    else -> error("Keputusan batas kirim tidak valid.")
                }
            }
        }
        progress = progress.copy(phase = "complete", waitMillis = 0)
        port.progress(progress, "Antrean selesai. ${progress.summary()}")
        return progress
    }
}
