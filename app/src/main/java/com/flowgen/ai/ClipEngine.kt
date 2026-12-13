package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream

private const val MIN_HOOK_DURATION_MS = 10_000L
private const val MAX_HOOK_DURATION_MS = 30_000L

/** Satu frame video yang dikirim ke model AI (data URL JPEG). */
internal data class ClipFrame(val tMs: Long, val dataUrl: String)

/** Hook terbaik yang ditemukan AI pada video. */
internal data class ClipHook(val startMs: Long, val endMs: Long, val title: String, val why: String)

/** Saran klip pendek dari AI: rentang waktu + caption siap posting. */
internal data class ClipSuggestion(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val caption: String,
    val hashtags: List<String>,
    val score: Int
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0)
}

/** Satu baris subtitle berstempel waktu. */
internal data class ClipSubtitle(val startMs: Long, val endMs: Long, val text: String)

/** Hasil lengkap analisis AI untuk satu video. */
internal data class ClipAnalysis(
    val summary: String,
    val hooks: List<ClipHook>,
    val clips: List<ClipSuggestion>,
    val subtitles: List<ClipSubtitle>,
    val model: String,
    val framesAnalyzed: Int
)

/** Ambil [count] frame merata dari awal sampai akhir video, diperkecil untuk AI. */
internal fun sampleFramesForAi(
    context: Context,
    uri: Uri,
    durationMs: Long,
    count: Int = 12,
    maxDim: Int = 512
): List<ClipFrame> {
    if (durationMs <= 0) return emptyList()
    val n = count.coerceIn(1, 12)
    val times = if (n == 1) {
        listOf(durationMs / 2)
    } else {
        // Hindari frame tepat di detik 0 dan akhir (sering hitam/kosong).
        val margin = (durationMs * 0.02).toLong().coerceAtLeast(200L)
        val span = (durationMs - margin * 2).coerceAtLeast(1L)
        (0 until n).map { i -> margin + (span * i / (n - 1)) }
    }
    return times.mapNotNull { t ->
        val bmp = grabFrame(context, uri, t, maxDim) ?: return@mapNotNull null
        val scaled = scaleToMaxDim(bmp, maxDim)
        val dataUrl = jpegDataUrl(scaled)
        if (scaled !== bmp) scaled.recycle()
        if (bmp !== scaled) bmp.recycle()
        dataUrl?.let { ClipFrame(t, it) }
    }
}

private fun scaleToMaxDim(bmp: Bitmap, maxDim: Int): Bitmap {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return bmp
    val longest = maxOf(w, h)
    if (longest <= maxDim) return bmp
    val ratio = maxDim.toFloat() / longest
    val nw = (w * ratio).toInt().coerceAtLeast(1)
    val nh = (h * ratio).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bmp, nw, nh, true)
}

private fun jpegDataUrl(bmp: Bitmap): String? {
    val out = ByteArrayOutputStream()
    if (!bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)) return null
    val bytes = out.toByteArray()
    if (bytes.isEmpty()) return null
    return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}

/** Ubah respons edge function `clip-analyze` menjadi [ClipAnalysis]. */
internal fun parseClipAnalysis(res: JSONObject): ClipAnalysis {
    val parsed = res.optJSONObject("parsed") ?: JSONObject()
    val ai = res.optJSONObject("ai") ?: JSONObject()

    fun rangeOf(o: JSONObject): Pair<Long, Long> {
        val s = o.optLong("start_ms", o.optLong("startMs", -1L))
        val e = o.optLong("end_ms", o.optLong("endMs", -1L))
        return s to e
    }

    val hooks = buildList {
        val arr = parsed.optJSONArray("hooks") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            if (s < 0 || e <= s) continue
            val durationMs = (e - s).coerceAtMost(MAX_HOOK_DURATION_MS)
            if (durationMs < MIN_HOOK_DURATION_MS) continue
            add(ClipHook(s, s + durationMs, o.optString("title").trim(), o.optString("why").trim()))
        }
    }
    val clips = buildList {
        val arr = parsed.optJSONArray("clips") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            if (s < 0 || e <= s) continue
            val tags = buildList {
                val t = o.optJSONArray("hashtags")
                if (t != null) for (j in 0 until t.length()) {
                    val tag = t.optString(j).trim().removePrefix("#")
                    if (tag.isNotEmpty()) add(tag)
                }
            }
            add(
                ClipSuggestion(
                    startMs = s,
                    endMs = e,
                    title = o.optString("title").trim().ifBlank { "Klip tanpa judul" },
                    caption = o.optString("caption").trim(),
                    hashtags = tags,
                    score = o.optInt("score", 0).coerceIn(0, 100)
                )
            )
        }
    }
    val subtitles = buildList {
        val arr = parsed.optJSONArray("subtitles") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            val text = o.optString("text").trim()
            if (s < 0 || e <= s || text.isEmpty()) continue
            add(ClipSubtitle(s, e, text))
        }
    }
    return ClipAnalysis(
        summary = parsed.optString("summary").trim(),
        hooks = hooks,
        clips = clips,
        subtitles = subtitles,
        model = ai.optString("model").trim(),
        framesAnalyzed = res.optInt("frames_analyzed", 0)
    )
}

/** 00:00:02,500 — format stempel waktu SRT. */
internal fun srtTime(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val h = t / 3_600_000
    val m = (t / 60_000) % 60
    val s = (t / 1000) % 60
    val milli = t % 1000
    return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
}

/** 00:00:02.500 — format stempel waktu WebVTT. */
internal fun vttTime(ms: Long): String = srtTime(ms).replace(',', '.')

/** Seluruh subtitle sebagai berkas SRT siap tempel/simpan. */
internal fun buildSrt(subtitles: List<ClipSubtitle>): String = buildString {
    subtitles.forEachIndexed { i, s ->
        append(i + 1).append('\n')
        append(srtTime(s.startMs)).append(" --> ").append(srtTime(s.endMs)).append('\n')
        append(s.text).append("\n\n")
    }
}

/** Seluruh subtitle sebagai berkas WebVTT siap tempel/simpan. */
internal fun buildVtt(subtitles: List<ClipSubtitle>): String = buildString {
    append("WEBVTT\n\n")
    subtitles.forEach { s ->
        append(vttTime(s.startMs)).append(" --> ").append(vttTime(s.endMs)).append('\n')
        append(s.text).append("\n\n")
    }
}
