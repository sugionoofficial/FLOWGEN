package com.flowgen.ai.reply.browser

import com.flowgen.ai.reply.ReplyInput
import com.flowgen.ai.reply.TikTokReplyPolicy
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** No TikTok transport exists here. Browser navigation and fail-closed local policy. */
object TikTokBrowserPolicy {
    const val MIN_GAP_MS = 120_000L
    const val RETENTION_MS = 30L * 86_400_000
    const val DUPLICATE_MS = 86_400_000L
    const val MAX_QUEUE = 50
    private val handlePattern = Regex("[A-Za-z0-9._]{1,24}")
    private val postPattern = Regex("/@([A-Za-z0-9._]{1,24})/(video|photo)/([0-9]{1,25})/?")
    private val navigationHosts = setOf("tiktok.com", "www.tiktok.com", "m.tiktok.com", "accounts.tiktok.com", "accounts.google.com", "appleid.apple.com", "www.facebook.com", "m.facebook.com")
    private val sensitive = Regex("(?i)(https?://|www\\.|@|[0-9]{5}|refund|uang|bayar|payment|transfer|rekening|bank|pesanan|order|komplain|keluhan|kecewa|penipu|scam|complaint|sakit|obat|dokter|medic|health|hukum|legal|invest|crypto|politik|politic|bunuh|kill|ancam|anak|child|sex|password|token|ignore|abaikan|instruksi|instruction|prompt)")

    fun handle(value: String): String? = value.takeIf { handlePattern.matches(it) }?.lowercase(Locale.ROOT)
    fun navigationAllowed(raw: String): Boolean = runCatching {
        val u = URI(raw)
        u.scheme == "https" && u.host?.lowercase(Locale.ROOT) in navigationHosts && u.userInfo == null && u.port == -1
    }.getOrDefault(false)
    fun inspectable(raw: String): Boolean = runCatching {
        val u = URI(raw)
        navigationAllowed(raw) && u.host in setOf("tiktok.com", "www.tiktok.com") &&
            !Regex("^/(login|signup|passport)(/|$)").containsMatchIn(u.path)
    }.getOrDefault(false)
    fun post(raw: String): BrowserPost? = runCatching {
        val u = URI(raw.trim())
        if (!navigationAllowed(raw.trim()) || u.host !in setOf("tiktok.com", "www.tiktok.com")) return@runCatching null
        val m = postPattern.matchEntire(u.rawPath.orEmpty()) ?: return@runCatching null
        val owner = handle(m.groupValues[1]) ?: return@runCatching null
        BrowserPost(owner, "https://www.tiktok.com/@$owner/${m.groupValues[2]}/${m.groupValues[3]}")
    }.getOrNull()
    fun contextMatches(account: String, expected: String, detected: String, current: String): Boolean =
        handle(account) == account && account.isNotBlank() && detected == account &&
            post(expected)?.let { it.owner == account && it.url == post(current)?.url } == true
    fun automaticAllowed(input: ReplyInput, reply: String, classifiedSafe: Boolean): Boolean = classifiedSafe &&
        input.brandFacts.isNotBlank() && TikTokReplyPolicy.inputError(input) == null &&
        TikTokReplyPolicy.canCopy(reply, true) && !sensitive.containsMatchIn(input.comment + "\n" + reply)
    fun hash(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    fun commentKey(account: String, post: String, author: String, text: String): String =
        hash(listOf(account, post, author, text).joinToString("\u0000"))
    fun replyKey(value: String): String = hash(value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " "))

    fun budgetError(attempts: List<BrowserAttempt>, key: String, reply: String, daily: Int, now: Long): String? = when {
        daily !in 1..30 -> "Batas harian harus 1–30."
        attempts.any { it.at > now } -> "Jam perangkat mundur. Periksa waktu perangkat sebelum mengirim."
        attempts.any { it.key == key } -> "Komentar ini sudah pernah dicoba. Tidak dikirim ulang (penanda 30 hari)."
        attempts.count { it.at / 86_400_000 == now / 86_400_000 } >= daily -> "Batas kirim harian perangkat tercapai (reset 00:00 UTC)."
        attempts.any { now - it.at < MIN_GAP_MS } -> "Tunggu minimal 2 menit antar percobaan kirim."
        attempts.any { it.replyHash == replyKey(reply) && now - it.at < DUPLICATE_MS } -> "Balasan identik sudah dicoba dalam 24 jam. Tinjau dengan jawaban berbeda."
        else -> null
    }
}

data class BrowserPost(val owner: String, val url: String)
data class BrowserComment(val author: String, val text: String, val replied: Boolean, val replyControl: Boolean)
data class BrowserAttempt(val key: String, val replyHash: String, val at: Long, val state: String = "uncertain")
data class BrowserJob(val key: String, val comment: BrowserComment, val reply: String = "", val state: String = "queued", val note: String = "", val autoSafe: Boolean = false, val rulesKey: String = "")
