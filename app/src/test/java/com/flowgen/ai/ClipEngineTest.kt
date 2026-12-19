package com.flowgen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ClipEngineTest {
    @Test
    fun spokenSubtitlesAreClampedAndRebasedOnceForSelectedClip() {
        val cues = listOf(ClipSubtitle(0, 1000, "before"), ClipSubtitle(9500, 11500, "cross start"),
            ClipSubtitle(12000, 13000, "inside"), ClipSubtitle(19000, 21000, "cross end"), ClipSubtitle(20000, 22000, "after"))
        assertEquals(listOf(ClipSubtitle(0, 1500, "cross start"), ClipSubtitle(2000, 3000, "inside"), ClipSubtitle(9000, 10000, "cross end")),
            clipSubtitleCues(cues, 10000, 20000))
        assertTrue(clipSubtitleCues(cues, 30000, 40000).isEmpty())
        assertTrue(clipSubtitleEffects(emptyList(), 0, 1000, 1080, 1920, ClipSubtitleStyle.CLEAN).isEmpty())
    }

    @Test
    fun subtitleTemplatesAreDistinctAndWrapLongSpeech() {
        assertEquals(
            ClipSubtitleStyle.entries.size,
            ClipSubtitleStyle.entries.map { Triple(it.foreground, it.background, it.bold) }.distinct().size
        )
        assertEquals("satu dua tiga empat lima enam\ntujuh delapan", subtitleDisplayText("satu dua tiga empat lima enam tujuh delapan"))
    }

    @Test
    fun subtitleFormatsAreReadyToCopyAsSrtOrVtt() {
        val subtitles = listOf(
            ClipSubtitle(1_250, 2_500, "Halo dunia"),
            ClipSubtitle(3_000, 4_250, "Klip berikutnya")
        )

        assertEquals(
            "1\n00:00:01,250 --> 00:00:02,500\nHalo dunia\n\n" +
                "2\n00:00:03,000 --> 00:00:04,250\nKlip berikutnya\n\n",
            buildSrt(subtitles)
        )
        assertEquals(
            "WEBVTT\n\n00:00:01.250 --> 00:00:02.500\nHalo dunia\n\n" +
                "00:00:03.000 --> 00:00:04.250\nKlip berikutnya\n\n",
            buildVtt(subtitles)
        )
    }

    @Test
    fun parserEnforcesHookDurationOfTenToThirtySeconds() {
        val response = org.json.JSONObject().put("duration_ms", 100_000L).put(
            "hooks",
            org.json.JSONArray()
                .put(org.json.JSONObject().put("start_ms", 1_000).put("end_ms", 9_000).put("title", "Terlalu singkat"))
                .put(org.json.JSONObject().put("start_ms", 20_000).put("end_ms", 32_000).put("title", "Valid"))
                .put(org.json.JSONObject().put("start_ms", 40_000).put("end_ms", 90_000).put("title", "Terlalu panjang"))
        )

        val hooks = parseClipAnalysis(response).hooks
        assertEquals(2, hooks.size)
        assertEquals(20_000L, hooks[0].startMs)
        assertEquals(32_000L, hooks[0].endMs)
        assertEquals(40_000L, hooks[1].startMs)
        assertEquals(70_000L, hooks[1].endMs)
        assertTrue(hooks.all { it.endMs - it.startMs in 10_000L..30_000L })
    }

    @Test
    fun parserAcceptsShortVideoHooksLimitedBySourceDuration() {
        val response = org.json.JSONObject().put("duration_ms", 8_000L).put(
            "hooks",
            org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 0).put("end_ms", 8_000).put("title", "Hook penuh"))
        )
        assertEquals(1, parseClipAnalysis(response).hooks.size)
    }

    @Test
    fun parserReadsNormalizedHooksClipsSubtitlesWordsAndJumpCut() {
        val response = org.json.JSONObject()
            .put("duration_ms", 60_000L)
            .put("engine", "flowgen-clip-transcript-v1")
            .put("no_speech", false)
            .put("summary", "Ringkasan")
            .put(
                "hooks",
                org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 1_000).put("end_ms", 11_000).put("title", "Hook"))
            )
            .put(
                "clips",
                org.json.JSONArray().put(
                    org.json.JSONObject().put("start_ms", 2_000).put("end_ms", 12_000).put("title", "Klip")
                        .put("score", 91).put("hook_type", "Curiosity Gap").put("why", "menarik")
                )
            )
            .put(
                "subtitles",
                org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 0).put("end_ms", 1_000).put("text", "Teks"))
            )
            .put(
                "words",
                org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 0).put("end_ms", 400).put("word", "Teks"))
            )
            .put(
                "jump_cut",
                org.json.JSONObject()
                    .put("removed", org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 5_000).put("end_ms", 6_000)))
                    .put("kept", org.json.JSONArray()
                        .put(org.json.JSONObject().put("start_ms", 0).put("end_ms", 5_000))
                        .put(org.json.JSONObject().put("start_ms", 6_000).put("end_ms", 60_000)))
            )

        val parsed = parseClipAnalysis(response)
        assertEquals("Ringkasan", parsed.summary)
        assertEquals("flowgen-clip-transcript-v1", parsed.engine)
        assertEquals(1, parsed.hooks.size)
        assertEquals(1, parsed.clips.size)
        assertEquals(91, parsed.clips.single().score)
        assertEquals("Curiosity Gap", parsed.clips.single().hookType)
        assertEquals("menarik", parsed.clips.single().why)
        assertEquals("Teks", parsed.subtitles.single().text)
        assertEquals("Teks", parsed.words.single().text)
        assertEquals(1, parsed.jumpCut.removed.size)
        assertEquals(2, parsed.jumpCut.kept.size)
    }

    @Test
    fun clipExportSpansMergeKeptRangesAndFallBackToFullClip() {
        val clip = ClipRange(10_000, 30_000)
        val jump = ClipJumpCut(
            removed = listOf(ClipRange(12_000, 14_000)),
            kept = listOf(ClipRange(0, 12_000), ClipRange(14_000, 60_000))
        )
        assertEquals(listOf(ClipRange(10_000, 12_000), ClipRange(14_000, 30_000)), clipExportSpans(clip, jump, true))
        // Non-overlapping fragments yang berdekatan digabung; fragmen < 120 ms dibuang.
        val tiny = ClipJumpCut(
            removed = emptyList(),
            kept = listOf(ClipRange(10_000, 15_000), ClipRange(15_050, 15_100), ClipRange(15_100, 30_000))
        )
        assertEquals(listOf(ClipRange(10_000, 30_000)), clipExportSpans(clip, tiny, true))
        // Disabled / kosong -> rentang penuh.
        assertEquals(listOf(clip), clipExportSpans(clip, jump, false))
        assertEquals(listOf(clip), clipExportSpans(clip, null, true))
        val empty = ClipJumpCut(removed = listOf(ClipRange(11_000, 29_000)), kept = emptyList())
        assertEquals(listOf(clip), clipExportSpans(clip, empty, true))
    }

    @Test
    fun captionCuesGroupWordsAndRespectGaps() {
        val words = listOf(
            ClipWord(0, 200, "satu"), ClipWord(300, 500, "dua"), ClipWord(600, 800, "tiga"),
            ClipWord(2_500, 2_800, "empat"), ClipWord(2_900, 3_100, "lima")
        )
        val cues = clipCaptionCues(words, 0, 4_000, maxWords = 5, maxGapMs = 1_200)
        assertEquals(2, cues.size)
        assertEquals(listOf("satu", "dua", "tiga"), cues[0].map { it.text })
        assertEquals(listOf("empat", "lima"), cues[1].map { it.text })
        assertTrue(clipCaptionCues(words, 10_000, 20_000).isEmpty())
    }

    @Test
    fun computeCropRectKeepsVerticalAspectAndClampsToFrame() {
        // Sumber 16:9 -> rasio piksel crop 9:16, terpusat dengan margin zoom.
        val centered = computeCropRect(0.5f, 0.5f, 1920, 1080)
        assertEquals(9f / 16f, centered.width * 1920f / (centered.height * 1080f), 0.02f)
        assertTrue(centered.height in 0.8f..1f)
        assertTrue(centered.left >= 0f && centered.right <= 1f)
        // Subjek di tepi kanan: rect tetap di dalam frame.
        val edge = computeCropRect(0.99f, 0.5f, 1920, 1080)
        assertTrue(edge.left >= -0.001f)
        assertEquals(1f, edge.right, 0.01f)
        // Sumber portrait 9:16: crop hampir memenuhi frame.
        val portrait = computeCropRect(0.5f, 0.5f, 1080, 1920)
        assertTrue(portrait.width > 0.8f && portrait.height > 0.8f)
    }

    @Test
    fun interpolateWordsLocallyNeverLeavesItsSegment() {
        val words = interpolateWordsLocally(listOf(ClipSubtitle(1_000, 2_000, "Halo dunia")))
        assertEquals(2, words.size)
        assertEquals(1_000L, words[0].startMs)
        assertEquals(2_000L, words[1].endMs)
        assertTrue(words.all { it.startMs >= 1_000L && it.endMs <= 2_000L && it.endMs > it.startMs })
    }

    @Test
    fun kineticSpannableHighlightsActiveWord() {
        val cue = listOf(ClipWord(0, 300, "halo"), ClipWord(350, 700, "dunia"))
        val text = kineticSpannable(cue, 1, 0L, ClipSubtitleStyle.HORMOZI, 18)
        assertEquals("HALO DUNIA", text.toString())
        val spans = text.getSpans(0, text.length, android.text.style.CharacterStyle::class.java)
        assertTrue(spans.isNotEmpty())
    }
}
