package com.flowgen.ai.reply

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

data class ReplyInput(
    val comment: String = "",
    val postContext: String = "",
    val brandFacts: String = "",
    val tone: String = "friendly",
    val language: String = "id",
    val model: String = ""
)
data class ReplyModel(val code: String, val name: String)
data class ReplyModelList(val models: List<ReplyModel>, val reason: String)
data class ReplyResult(
    val replies: List<String>, val reviewNote: String, val model: String,
    val modelName: String, val remaining: Int? = null, val autoSafe: Boolean = false
)
data class SavedReplyDraft(
    val id: String, val createdAt: Long, val input: ReplyInput,
    val videoUrl: String, val reply: String, val modelName: String
)

object TikTokReplyPolicy {
    const val COMMENT_LIMIT = 2000
    const val CONTEXT_LIMIT = 2000
    const val FACTS_LIMIT = 3000
    const val REPLY_LIMIT = 300 // Editorial limit for this tool, not a claimed TikTok API limit.
    const val HISTORY_LIMIT = 20
    val tones = listOf("friendly" to "Ramah", "casual" to "Santai", "professional" to "Profesional")
    val languages = listOf("id" to "Indonesia", "en" to "English", "auto" to "Ikuti komentar")
    private val controlCharacters = Regex("[\\u0000-\\u0008\\u000b\\u000c\\u000e-\\u001f]")

    fun characterCount(value: String): Int = value.codePointCount(0, value.length)
    fun takeCharacters(value: String, limit: Int): String =
        value.substring(0, value.offsetByCodePoints(0, characterCount(value).coerceAtMost(limit)))

    fun inputError(input: ReplyInput): String? = when {
        input.comment.isBlank() -> "Tempel komentar yang ingin dibalas."
        input.comment.length > COMMENT_LIMIT -> "Komentar maksimal $COMMENT_LIMIT karakter."
        input.postContext.length > CONTEXT_LIMIT -> "Konteks postingan maksimal $CONTEXT_LIMIT karakter."
        input.brandFacts.length > FACTS_LIMIT -> "Fakta produk maksimal $FACTS_LIMIT karakter."
        listOf(input.comment, input.postContext, input.brandFacts).any { controlCharacters.containsMatchIn(it) } -> "Teks mengandung karakter yang tidak didukung."
        tones.none { it.first == input.tone } || languages.none { it.first == input.language } -> "Pilih gaya dan bahasa yang valid."
        input.model.isBlank() -> "Pilih model AI terlebih dahulu."
        else -> null
    }

    fun canCopy(reply: String, reviewed: Boolean): Boolean = reviewed && reply.isNotBlank() &&
        characterCount(reply.trim()) <= REPLY_LIMIT && !controlCharacters.containsMatchIn(reply)

    /** Only explicit TikTok post/short links, never arbitrary or credential URLs.
     * Tracking queries/fragments are discarded. This URL is opened by the USER;
     * it is never fetched by the AI service or sent to the model.
     */
    fun videoUrl(raw: String): String? = runCatching {
        val uri = URI(raw.trim())
        if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.port !in listOf(-1, 443)) return@runCatching null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching null
        val path = uri.rawPath.orEmpty()
        val valid = when (host) {
            "tiktok.com", "www.tiktok.com", "m.tiktok.com" ->
                Regex("/@[A-Za-z0-9._]+/(video|photo)/[0-9]+/?").matches(path) ||
                    Regex("/t/[A-Za-z0-9_-]{5,120}/?").matches(path)
            "vm.tiktok.com", "vt.tiktok.com" -> Regex("/[A-Za-z0-9_-]{5,120}/?").matches(path)
            else -> false
        }
        if (valid) "https://$host$path" else null
    }.getOrNull()

    fun ownerKey(userId: String): String {
        require(userId.isNotBlank()) { "Sesi login tidak valid." }
        return MessageDigest.getInstance("SHA-256").digest(userId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
