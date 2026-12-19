package com.flowgen.ai

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.text.Spannable
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Base64
import androidx.media3.common.Effect
import androidx.media3.common.OverlaySettings
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import com.flowgen.ai.account.ProviderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

internal enum class ClipCaptionMode {
    LINE, KINETIC_HORMOZI, KINETIC_MRBEAST, KINETIC_MINIMAL, KINETIC_NEON, KINETIC_TYPEWRITER
}

internal enum class ClipSubtitleStyle(
    val label: String,
    val foreground: Int,
    val background: Int,
    val bold: Boolean,
    val mode: ClipCaptionMode = ClipCaptionMode.LINE
) {
    CLEAN("Clean", 0xFFFFFFFF.toInt(), 0xB3000000.toInt(), false),
    BOLD("Bold Kuning", 0xFFFFDE59.toInt(), 0xC9000000.toInt(), true),
    POP("Pop Hijau", 0xFF39FF88.toInt(), 0xD9111111.toInt(), true),
    HORMOZI("Hormozi", 0xFFFFD60A.toInt(), 0xFF000000.toInt(), true, ClipCaptionMode.KINETIC_HORMOZI),
    MRBEAST("MrBeast", 0xFFFFFFFF.toInt(), 0xFFE63946.toInt(), true, ClipCaptionMode.KINETIC_MRBEAST),
    MINIMAL("Minimal", 0xFFEAEAEA.toInt(), 0x66000000, false, ClipCaptionMode.KINETIC_MINIMAL),
    NEON("Neon", 0xFF00E5FF.toInt(), 0xCC12002E.toInt(), true, ClipCaptionMode.KINETIC_NEON),
    TYPEWRITER("Typewriter", 0xFFE0E0E0.toInt(), 0xCC000000.toInt(), false, ClipCaptionMode.KINETIC_TYPEWRITER)
}

/** Transkrip ucapan lengkap: baris subtitle + kata per kata berwaktu. */
internal data class ClipTranscript(
    val subtitles: List<ClipSubtitle>,
    val words: List<ClipWord>
)

/** Same source-timeline cues drive playback and export; export rebases exactly once. */
internal fun clipSubtitleCues(cues: List<ClipSubtitle>, startMs: Long, endMs: Long): List<ClipSubtitle> =
    cues.mapNotNull { cue ->
        val start = maxOf(cue.startMs, startMs)
        val end = minOf(cue.endMs, endMs)
        if (end <= start) null else ClipSubtitle(start - startMs, end - startMs, cue.text)
    }

internal fun subtitleDisplayText(text: String): String = text.trim().split(Regex("\\s+"))
    .chunked(6).joinToString("\n") { it.joinToString(" ") }

/**
 * Effect subtitle untuk ekspor. Mode LINE memakai cue per baris (perilaku lama
 * yang terverifikasi); mode kinetik memakai timing kata per kata dari [words].
 *
 * [outOffsetMs] = 0 untuk item pertama/ekspor tunggal. Untuk item lanjutan pada
 * komposisi multi-segmen, lookup menginterpretasikan waktu sebagai timeline
 * lokal per item lebih dulu, lalu timeline komposisi kontinu (fallback).
 */
internal fun clipSubtitleEffects(
    cues: List<ClipSubtitle>,
    startMs: Long,
    endMs: Long,
    width: Int,
    height: Int,
    style: ClipSubtitleStyle,
    words: List<ClipWord> = emptyList(),
    outOffsetMs: Long = 0L
): List<Effect> {
    val local = clipSubtitleCues(cues, startMs, endMs)
    if (local.isEmpty()) return emptyList()
    val size = (minOf(width, height).coerceAtLeast(240) * 0.045f).toInt().coerceAtLeast(14)
    if (style.mode == ClipCaptionMode.LINE || words.isEmpty()) {
        val labels = local.map { cue ->
            SpannableString(subtitleDisplayText(cue.text)).apply {
                setSpan(AbsoluteSizeSpan(size), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(style.foreground), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(BackgroundColorSpan(style.background), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(if (style.bold) Typeface.BOLD else Typeface.NORMAL), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val empty = SpannableString(" ")
        val settings = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.72f).build()
        val overlay = object : TextOverlay() {
            private fun cueIndexAt(t: Long): Int =
                local.indexOfFirst { t in it.startMs until it.endMs }

            override fun getText(presentationTimeUs: Long): SpannableString {
                val t = (presentationTimeUs / 1000).coerceAtLeast(0L)
                var index = cueIndexAt(t)
                if (index < 0 && outOffsetMs > 0L) index = cueIndexAt(t - outOffsetMs)
                return if (index < 0) empty else labels[index]
            }
            override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
        }
        return listOf(OverlayEffect(listOf(overlay)))
    }

    // Mode kinetik: blok kata dengan kata berjalan disorot per gaya.
    val cueWords = clipCaptionCues(words, startMs, endMs)
    if (cueWords.isEmpty()) return emptyList()
    val empty = SpannableString(" ")
    val settings = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.72f).build()
    val overlay = object : TextOverlay() {
        private fun cueAt(t: Long): List<ClipWord>? =
            cueWords.firstOrNull { c -> t in (c.first().startMs - startMs) until (c.last().endMs - startMs) }

        override fun getText(presentationTimeUs: Long): SpannableString {
            val t = (presentationTimeUs / 1000).coerceAtLeast(0L)
            var cue = cueAt(t)
            var lookupT = t
            if (cue == null && outOffsetMs > 0L) {
                cue = cueAt(t - outOffsetMs)
                lookupT = t - outOffsetMs
            }
            if (cue == null) return empty
            val first = cue.first().startMs - startMs
            val active = cue.indexOfLast { it.startMs - startMs <= lookupT }.coerceAtLeast(0)
            return kineticSpannable(cue, active, first, style, size)
        }
        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
    }
    return listOf(OverlayEffect(listOf(overlay)))
}

/** Susun teks caption kinetik dari satu blok kata dengan sorotan kata aktif. */
internal fun kineticSpannable(
    cue: List<ClipWord>,
    activeIndex: Int,
    firstWordStartMs: Long,
    style: ClipSubtitleStyle,
    size: Int
): SpannableString {
    val visible = if (style.mode == ClipCaptionMode.KINETIC_TYPEWRITER) cue.take(activeIndex + 1) else cue
    if (visible.isEmpty()) return SpannableString(" ")
    val upper = style.mode == ClipCaptionMode.KINETIC_HORMOZI || style.mode == ClipCaptionMode.KINETIC_MRBEAST
    val texts = visible.map { if (upper) it.text.uppercase() else it.text }
    val joined = texts.joinToString(" ")
    val spannable = SpannableString(joined)
    var cursor = 0
    texts.forEachIndexed { i, wordText ->
        val start = cursor
        val end = cursor + wordText.length
        val isActive = i == activeIndex
        val fg = when {
            style.mode == ClipCaptionMode.KINETIC_HORMOZI && isActive -> 0xFF000000.toInt()
            style.mode == ClipCaptionMode.KINETIC_HORMOZI -> 0xFFFFFFFF.toInt()
            style.mode == ClipCaptionMode.KINETIC_MRBEAST -> MRBEAST_COLORS[i % MRBEAST_COLORS.size]
            style.mode == ClipCaptionMode.KINETIC_MINIMAL && isActive -> 0xFFFFD60A.toInt()
            style.mode == ClipCaptionMode.KINETIC_MINIMAL -> 0xFFFFFFFF.toInt()
            style.mode == ClipCaptionMode.KINETIC_NEON && isActive -> 0xFFFF2FD6.toInt()
            style.mode == ClipCaptionMode.KINETIC_NEON -> 0xFF00E5FF.toInt()
            style.mode == ClipCaptionMode.KINETIC_TYPEWRITER && isActive -> 0xFFFFFFFF.toInt()
            style.mode == ClipCaptionMode.KINETIC_TYPEWRITER -> 0xFFB0B0B8.toInt()
            else -> style.foreground
        }
        val bg = when {
            style.mode == ClipCaptionMode.KINETIC_HORMOZI && isActive -> 0xFFFFD60A.toInt()
            style.mode == ClipCaptionMode.KINETIC_HORMOZI -> 0xE6000000.toInt()
            style.mode == ClipCaptionMode.KINETIC_MRBEAST -> 0xE6000000.toInt()
            style.mode == ClipCaptionMode.KINETIC_NEON && isActive -> 0xCC2A0038.toInt()
            style.mode == ClipCaptionMode.KINETIC_NEON -> 0x99000014.toInt()
            style.mode == ClipCaptionMode.KINETIC_TYPEWRITER -> 0xB3000000.toInt()
            style.mode == ClipCaptionMode.KINETIC_MINIMAL && isActive -> 0xB3000000.toInt()
            else -> 0x00000000
        }
        val scale = if (isActive && (style.mode == ClipCaptionMode.KINETIC_MRBEAST || style.mode == ClipCaptionMode.KINETIC_NEON)) {
            (size * 1.25f).toInt()
        } else {
            size
        }
        spannable.setSpan(AbsoluteSizeSpan(scale), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        spannable.setSpan(ForegroundColorSpan(fg), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (bg != 0) spannable.setSpan(BackgroundColorSpan(bg), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        val bold = style.mode == ClipCaptionMode.KINETIC_HORMOZI ||
            style.mode == ClipCaptionMode.KINETIC_MRBEAST ||
            (isActive && style.mode != ClipCaptionMode.KINETIC_TYPEWRITER) ||
            style.bold
        spannable.setSpan(StyleSpan(if (bold) Typeface.BOLD else Typeface.NORMAL), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        cursor = end + 1
    }
    return spannable
}

private val MRBEAST_COLORS = intArrayOf(
    0xFFFFFFFF.toInt(), 0xFFFFD60A.toInt(), 0xFF39FF88.toInt(), 0xFFFF2FD6.toInt(), 0xFF00E5FF.toInt()
)

/** Interpolasi timing kata dari baris subtitle (fallback bila server tanpa words). */
internal fun interpolateWordsLocally(subtitles: List<ClipSubtitle>): List<ClipWord> {
    val out = mutableListOf<ClipWord>()
    for (seg in subtitles) {
        val tokens = seg.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) continue
        val span = (seg.endMs - seg.startMs).coerceAtLeast(1L)
        val weights = tokens.map { it.replace(Regex("[^\\p{L}\\p{N}]"), "").length.coerceAtLeast(1) }
        val total = weights.sum().coerceAtLeast(1)
        var cursor = seg.startMs
        tokens.forEachIndexed { i, token ->
            val w = (weights[i].toLong() * span) / total
            val end = if (i == tokens.size - 1) seg.endMs else (cursor + w).coerceAtMost(seg.endMs)
            out += ClipWord(cursor, maxOf(cursor + 1L, end), token)
            cursor = end
        }
    }
    return out
}

/** Decode exact audio chunks, upload compressed speech, and always delete temporary audio. */
internal suspend fun transcribeClipAudio(context: Context, uri: Uri, onProgress: (String) -> Unit): ClipTranscript {
    val source = withContext(Dispatchers.IO) { AudioExtractEngine.probe(context, uri) }
    check(source.hasAudio) { "Video tidak memiliki trek audio; clip discovery berbasis ucapan tidak dapat dijalankan." }
    val all = mutableListOf<ClipSubtitle>()
    val allWords = mutableListOf<ClipWord>()
    var offset = 0L
    var start = 0L
    while (start < source.durationMs) {
        coroutineContext.ensureActive()
        val end = minOf(start + 30_000L, source.durationMs)
        // Decoder requires at least 100 ms; don't upload a rounded metadata tail.
        if (end - start < 100L) break
        onProgress("Mentranskripsikan ucapan ${start / 1000}–${end / 1000} / ${source.durationMs / 1000} detik…")
        val audio = AudioExtractEngine.extract(context, source, start, end, AudioExtractEngine.Format.MP3, 128) {}
        try {
            val encoded = withContext(Dispatchers.IO) {
                check(audio.file.length() <= 1_500_000) { "Potongan audio terlalu besar untuk transkripsi." }
                Base64.encodeToString(audio.file.readBytes(), Base64.NO_WRAP)
            }
            val response = ProviderRepository.clipTranscribe(JSONObject().put("audio", encoded).put("duration_ms", end - start))
            val cues = response.optJSONArray("subtitles")
            if (cues != null) for (i in 0 until cues.length()) {
                val cue = cues.optJSONObject(i) ?: continue
                val s = cue.optLong("start_ms").coerceIn(0, end - start)
                val e = cue.optLong("end_ms").coerceIn(s, end - start)
                val text = cue.optString("text").trim()
                if (e > s && text.isNotEmpty()) all += ClipSubtitle(offset + s, offset + e, text)
            }
            val wordArr = response.optJSONArray("words")
            if (wordArr != null) for (i in 0 until wordArr.length()) {
                val w = wordArr.optJSONObject(i) ?: continue
                val s = w.optLong("start_ms").coerceIn(0, end - start)
                val e = w.optLong("end_ms").coerceIn(s, end - start)
                val text = w.optString("word").trim()
                if (e > s && text.isNotEmpty()) allWords += ClipWord(offset + s, offset + e, text)
            }
        } finally { audio.file.delete() }
        offset += end - start
        start = end
    }
    val words = if (allWords.isNotEmpty()) allWords else interpolateWordsLocally(all)
    return ClipTranscript(subtitles = all, words = words)
}
