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
        assertEquals(3, ClipSubtitleStyle.entries.map { it.foreground to it.bold }.distinct().size)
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
        val response = org.json.JSONObject().put(
            "parsed",
            org.json.JSONObject().put(
                "hooks",
                org.json.JSONArray()
                    .put(org.json.JSONObject().put("start_ms", 1_000).put("end_ms", 9_000).put("title", "Terlalu singkat"))
                    .put(org.json.JSONObject().put("start_ms", 20_000).put("end_ms", 32_000).put("title", "Valid"))
                    .put(org.json.JSONObject().put("start_ms", 40_000).put("end_ms", 90_000).put("title", "Terlalu panjang"))
            )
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
    fun parserReadsNormalizedHooksClipsAndSubtitles() {
        val response = org.json.JSONObject()
            .put("frames_analyzed", 4)
            .put("ai", org.json.JSONObject().put("model", "vision-test"))
            .put(
                "parsed",
                org.json.JSONObject()
                    .put("summary", "Ringkasan")
                    .put("hooks", org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 1_000).put("end_ms", 11_000).put("title", "Hook")))
                    .put("clips", org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 2_000).put("end_ms", 12_000).put("title", "Klip").put("score", 91)))
                    .put("subtitles", org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 0).put("end_ms", 1_000).put("text", "Teks")))
            )

        val parsed = parseClipAnalysis(response)
        assertEquals("Ringkasan", parsed.summary)
        assertEquals(1, parsed.hooks.size)
        assertEquals(1, parsed.clips.size)
        assertEquals(91, parsed.clips.single().score)
        assertEquals("Teks", parsed.subtitles.single().text)
        assertTrue(parsed.framesAnalyzed == 4)
    }
}
