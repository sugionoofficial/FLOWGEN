package com.flowgen.ai

import android.content.Context
import android.net.Uri

/**
 * Penanda referensi di prompt Google Flow.
 *
 * Google Flow menomori referensi per jenis: foto → @image1, @image2…, video
 * (mp4/mov/…) → @video1, @video2…. Jadi untuk referensi [foto, video] penandanya
 * adalah "@image1" dan "@video1" — BUKAN "@image2" untuk videonya.
 */
object FlowReferenceTags {
    private val videoExt = setOf("mp4", "m4v", "mov", "3gp", "3g2", "avi", "webm", "mkv", "mpeg", "mpg")

    fun isVideoName(name: String): Boolean {
        // Nama staging bisa berakhiran ganda (".mp4.mp4") — cukup ekstensi terakhir.
        val ext = name.trim().substringAfterLast('.', "").lowercase()
        return ext in videoExt
    }

    /** Jenis referensi: MIME dari ContentResolver bila ada, selain itu ekstensi nama file. */
    fun isVideo(context: Context, uri: Uri?, name: String): Boolean {
        val mime = uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }.orEmpty()
        if (mime.startsWith("video/")) return true
        if (mime.startsWith("image/")) return false
        return isVideoName(name)
    }

    /** Penanda untuk setiap referensi, berurutan: foto → @imageN, video → @videoN. */
    fun tags(isVideo: List<Boolean>): List<String> {
        var img = 0
        var vid = 0
        return isVideo.map { video -> if (video) "@video${++vid}" else "@image${++img}" }
    }

    fun tags(context: Context, uris: List<Uri?>, names: List<String>): List<String> =
        tags(names.indices.map { i -> isVideo(context, uris.getOrNull(i), names[i]) })

    /**
     * Prompt lama memakai "@imageN" dengan N = urutan referensi keseluruhan
     * (mis. video di urutan ke-2 → "@image2"). Penanda yang tidak mungkin valid
     * dengan penomoran per jenis (N melebihi jumlah foto) dipetakan ke penanda
     * yang benar untuk referensi ke-N, mis. "@image2" → "@video1".
     */
    fun normalizePrompt(prompt: String, isVideo: List<Boolean>): String {
        if (prompt.isBlank() || isVideo.none { it }) return prompt
        val tags = tags(isVideo)
        val imageCount = isVideo.count { !it }
        return Regex("@image(\\d+)\\b", RegexOption.IGNORE_CASE).replace(prompt) { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            if (n in (imageCount + 1)..tags.size) tags[n - 1] else m.value
        }
    }
}
