package com.flowgen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MotionUrlSourceTest {
    @Test
    fun youtubeWatchShortsAndShortLinksUseYoutubeDownloader() {
        assertEquals("https://savefrom.co.id/youtube-downloader-app", MotionUrlSource.Service.YOUTUBE.pageUrl)
        listOf(
            "https://www.youtube.com/watch?v=abc123",
            "https://m.youtube.com/shorts/abc123",
            "https://youtu.be/abc123?t=15",
            "https://www.youtube-nocookie.com/embed/abc123"
        ).forEach { url ->
            assertEquals(url, MotionUrlSource.Service.YOUTUBE, MotionUrlSource.detect(url))
        }
    }

    @Test
    fun socialServicesRemainDistinctAndDirectVideoLinksStillWork() {
        assertEquals(MotionUrlSource.Service.TIKTOK, MotionUrlSource.detect("https://www.tiktok.com/@user/video/123"))
        assertEquals(MotionUrlSource.Service.FACEBOOK, MotionUrlSource.detect("https://fb.watch/abc123/"))
        assertEquals(MotionUrlSource.Service.DIRECT, MotionUrlSource.detect("https://cdn.example.com/video.mp4"))
        assertNotNull(MotionUrlSource.detect("https://youtube.com/watch?v=abc123")?.pageUrl)
    }
}
