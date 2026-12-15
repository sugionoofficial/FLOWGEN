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

internal enum class ClipSubtitleStyle(val label: String, val foreground: Int, val background: Int, val bold: Boolean) {
    CLEAN("Clean", 0xFFFFFFFF.toInt(), 0xB3000000.toInt(), false),
    BOLD("Bold Kuning", 0xFFFFDE59.toInt(), 0xC9000000.toInt(), true),
    POP("Pop Hijau", 0xFF39FF88.toInt(), 0xD9111111.toInt(), true)
}

/** Same source-timeline cues drive playback and export; export rebases exactly once. */
internal fun clipSubtitleCues(cues: List<ClipSubtitle>, startMs: Long, endMs: Long): List<ClipSubtitle> =
    cues.mapNotNull { cue ->
        val start = maxOf(cue.startMs, startMs)
        val end = minOf(cue.endMs, endMs)
        if (end <= start) null else ClipSubtitle(start - startMs, end - startMs, cue.text)
    }

internal fun subtitleDisplayText(text: String): String = text.trim().split(Regex("\\s+"))
    .chunked(6).joinToString("\n") { it.joinToString(" ") }

internal fun clipSubtitleEffects(cues: List<ClipSubtitle>, startMs: Long, endMs: Long, width: Int, height: Int, style: ClipSubtitleStyle): List<Effect> {
    val local = clipSubtitleCues(cues, startMs, endMs)
    if (local.isEmpty()) return emptyList()
    val size = (minOf(width, height).coerceAtLeast(240) * 0.045f).toInt().coerceAtLeast(14)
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
        override fun getText(presentationTimeUs: Long): SpannableString {
            val index = local.indexOfFirst { presentationTimeUs / 1000 >= it.startMs && presentationTimeUs / 1000 < it.endMs }
            return if (index < 0) empty else labels[index]
        }
        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
    }
    return listOf(OverlayEffect(listOf(overlay)))
}

/** Decode exact audio chunks, upload compressed speech, and always delete temporary audio. */
internal suspend fun transcribeClipAudio(context: Context, uri: Uri, onProgress: (String) -> Unit): List<ClipSubtitle> {
    val source = withContext(Dispatchers.IO) { AudioExtractEngine.probe(context, uri) }
    check(source.hasAudio) { "Video tidak memiliki trek audio; subtitle ucapan tidak dapat dibuat." }
    val all = mutableListOf<ClipSubtitle>()
    var start = 0L
    while (start < source.durationMs) {
        coroutineContext.ensureActive()
        val end = minOf(start + 30_000L, source.durationMs)
        // Decoder requires at least 100 ms; don't upload a rounded metadata tail.
        if (end - start < 100L) break
        onProgress("Mengisi subtitle ucapan ${start / 1000}–${end / 1000} / ${source.durationMs / 1000} detik…")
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
                if (e > s && text.isNotEmpty()) all += ClipSubtitle(start + s, start + e, text)
            }
        } finally { audio.file.delete() }
        start = end
    }
    return all
}
