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
    fun parserReadsNormalizedHooksClipsAndSubtitles() {
        val response = org.json.JSONObject()
            .put("frames_analyzed", 4)
            .put("ai", org.json.JSONObject().put("model", "vision-test"))
            .put(
                "parsed",
                org.json.JSONObject()
                    .put("summary", "Ringkasan")
                    .put("hooks", org.json.JSONArray().put(org.json.JSONObject().put("start_ms", 1_000).put("end_ms", 5_000).put("title", "Hook")))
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
