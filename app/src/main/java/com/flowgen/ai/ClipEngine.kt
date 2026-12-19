package com.flowgen.ai

import org.json.JSONObject

private const val MIN_HOOK_DURATION_MS = 10_000L
private const val MAX_HOOK_DURATION_MS = 30_000L
private const val MIN_CLIP_DURATION_MS = 5_000L
private const val MAX_CLIP_DURATION_MS = 60_000L

/** Satu kata dari transkrip ucapan (timing kata per kata). */
internal data class ClipWord(val startMs: Long, val endMs: Long, val text: String)

/** Rentang waktu sumber dalam milidetik. */
internal data class ClipRange(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0)
}

/** Hook terbaik yang ditemukan mesin viralitas pada video. */
internal data class ClipHook(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val why: String,
    val score: Int = 0
)

/** Saran klip pendek: rentang waktu + skor viralitas + caption siap posting. */
internal data class ClipSuggestion(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val caption: String,
    val hashtags: List<String>,
    val score: Int,
    val hookType: String = "",
    val why: String = ""
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0)
}

/** Satu baris subtitle berstempel waktu. */
internal data class ClipSubtitle(val startMs: Long, val endMs: Long, val text: String)

/** Rencana jump-cut: jeda hening yang dibuang & rentang yang dipertahankan. */
internal data class ClipJumpCut(
    val removed: List<ClipRange>,
    val kept: List<ClipRange>
)

/** Hasil lengkap mesin clip-discover untuk satu video. */
internal data class ClipAnalysis(
    val summary: String,
    val hooks: List<ClipHook>,
    val clips: List<ClipSuggestion>,
    val subtitles: List<ClipSubtitle>,
    val words: List<ClipWord>,
    val jumpCut: ClipJumpCut,
    val engine: String,
    val noSpeech: Boolean = false
)

/** Ubah respons edge function `clip-discover` menjadi [ClipAnalysis]. */
internal fun parseClipAnalysis(res: JSONObject): ClipAnalysis {
    val durationMs = res.optLong("duration_ms", 0L).coerceAtLeast(0L)
    val minHookMs = if (durationMs in 1L until MIN_HOOK_DURATION_MS) 3_000L else MIN_HOOK_DURATION_MS

    fun rangeOf(o: JSONObject): Pair<Long, Long> {
        val s = o.optLong("start_ms", o.optLong("startMs", -1L))
        val e = o.optLong("end_ms", o.optLong("endMs", -1L))
        return s to e
    }

    val hooks = buildList {
        val arr = res.optJSONArray("hooks") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            if (s < 0 || e <= s) continue
            val durationMsHook = (e - s).coerceAtMost(MAX_HOOK_DURATION_MS)
            if (durationMsHook < minHookMs) continue
            add(
                ClipHook(
                    startMs = s,
                    endMs = s + durationMsHook,
                    title = o.optString("title").trim(),
                    why = o.optString("why").trim(),
                    score = o.optInt("score", 0).coerceIn(0, 100)
                )
            )
        }
    }

    val clips = buildList {
        val arr = res.optJSONArray("clips") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            if (s < 0 || e <= s) continue
            // Guardrail: jangan pernah ekspor klip > 60 detik.
            val boundedEnd = minOf(e, s + MAX_CLIP_DURATION_MS)
            if (boundedEnd - s < MIN_CLIP_DURATION_MS) continue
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
                    endMs = boundedEnd,
                    title = o.optString("title").trim().ifBlank { "Klip tanpa judul" },
                    caption = o.optString("caption").trim(),
                    hashtags = tags,
                    score = o.optInt("score", 0).coerceIn(0, 100),
                    hookType = o.optString("hook_type").trim(),
                    why = o.optString("why").trim()
                )
            )
        }
    }

    val subtitles = buildList {
        val arr = res.optJSONArray("subtitles") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            val text = o.optString("text").trim()
            if (s < 0 || e <= s || text.isEmpty()) continue
            add(ClipSubtitle(s, e, text))
        }
    }

    val words = buildList {
        val arr = res.optJSONArray("words") ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            val text = o.optString("word").trim()
            if (s < 0 || e <= s || text.isEmpty()) continue
            add(ClipWord(s, e, text))
        }
    }

    fun rangesOf(name: String): List<ClipRange> = buildList {
        val jump = res.optJSONObject("jump_cut") ?: return@buildList
        val arr = jump.optJSONArray(name) ?: return@buildList
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val (s, e) = rangeOf(o)
            if (s < 0 || e <= s) continue
            add(ClipRange(s, e))
        }
    }

    return ClipAnalysis(
        summary = res.optString("summary").trim(),
        hooks = hooks,
        clips = clips,
        subtitles = subtitles,
        words = words,
        jumpCut = ClipJumpCut(removed = rangesOf("removed"), kept = rangesOf("kept")),
        engine = res.optString("engine").trim(),
        noSpeech = res.optBoolean("no_speech", false)
    )
}

/**
 * Rentang ekspor untuk satu klip: gabungkan [ClipJumpCut.kept] dengan rentang
 * klip bila jump-cut aktif, buang fragmen < 120 ms, dan fallback ke rentang
 * penuh bila hasilnya kosong.
 */
internal fun clipExportSpans(range: ClipRange, jumpCut: ClipJumpCut?, enabled: Boolean): List<ClipRange> {
    if (!enabled || jumpCut == null || jumpCut.kept.isEmpty()) return listOf(range)
    val spans = jumpCut.kept
        .map { ClipRange(maxOf(it.startMs, range.startMs), minOf(it.endMs, range.endMs)) }
        .filter { it.durationMs >= 120L }
        .sortedBy { it.startMs }
    if (spans.isEmpty()) return listOf(range)
    val merged = mutableListOf<ClipRange>()
    for (span in spans) {
        val last = merged.lastOrNull()
        // Jembatani celah mikro (≤ 150 ms) sisa fragmen yang dibuang supaya
        // ekspor tidak memotong glitch; jeda jump-cut asli (≥ 350 ms) tetap
        // menjadi potongan nyata.
        if (last != null && span.startMs <= last.endMs + 150L) {
            merged[merged.size - 1] = ClipRange(last.startMs, maxOf(last.endMs, span.endMs))
        } else {
            merged += span
        }
    }
    return merged
}

/**
 * Cue caption kinetik dari kata per kata: kelompokkan maksimal [maxWords] kata
 * yang berdekatan (jeda < [maxGapMs]) menjadi satu blok tampilan.
 */
internal fun clipCaptionCues(
    words: List<ClipWord>,
    startMs: Long,
    endMs: Long,
    maxWords: Int = 5,
    maxGapMs: Long = 1_200L
): List<List<ClipWord>> {
    val inside = words.filter { it.endMs > startMs && it.startMs < endMs }
    if (inside.isEmpty()) return emptyList()
    val cues = mutableListOf<List<ClipWord>>()
    var current = mutableListOf<ClipWord>()
    for (w in inside) {
        val gap = current.lastOrNull()?.let { w.startMs - it.endMs } ?: 0L
        if (current.size >= maxWords || (current.isNotEmpty() && gap > maxGapMs)) {
            cues += current
            current = mutableListOf()
        }
        current += w
    }
    if (current.isNotEmpty()) cues += current
    return cues
}

/**
 * Rect crop ternormalisasi (0..1 koordinat sumber, y dari atas) untuk reframe.
 */
internal data class ClipCropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * Hitung rect crop 9:16 yang mengikuti subjek pada [centerX]/[centerY]
 * (ternormalisasi 0..1). [margin] > 1 memberi napas di sekitar subjek.
 */
internal fun computeCropRect(
    centerX: Float,
    centerY: Float = 0.5f,
    sourceWidth: Int,
    sourceHeight: Int,
    targetAspect: Float = 9f / 16f,
    margin: Float = 1.15f
): ClipCropRect {
    val m = margin.coerceIn(1f, 2f)
    var wNorm = (targetAspect * sourceHeight.toFloat() / sourceWidth.coerceAtLeast(1)).coerceAtMost(1f)
    var hNorm = ((1f / targetAspect) * sourceWidth.toFloat() / sourceHeight.coerceAtLeast(1)).coerceAtMost(1f)
    wNorm = (wNorm / m).coerceAtMost(1f)
    hNorm = (hNorm / m).coerceAtMost(1f)
    val halfW = (wNorm / 2f).coerceIn(0f, 0.5f)
    val halfH = (hNorm / 2f).coerceIn(0f, 0.5f)
    val cx = centerX.coerceIn(halfW, 1f - halfW)
    val cy = centerY.coerceIn(halfH, 1f - halfH)
    return ClipCropRect(
        left = (cx - wNorm / 2f).coerceIn(0f, 1f),
        top = (cy - hNorm / 2f).coerceIn(0f, 1f),
        right = (cx + wNorm / 2f).coerceIn(0f, 1f),
        bottom = (cy + hNorm / 2f).coerceIn(0f, 1f)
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
