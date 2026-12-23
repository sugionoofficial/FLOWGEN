package com.flowgen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class MotionUrlSourceTest {
    @Test
    fun youtubeWatchShortsAndShortLinksUseYoutubeDownloader() {
        assertEquals("https://snapany.com/youtube-video-downloader", MotionUrlSource.Service.YOUTUBE.pageUrl)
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
    fun youtubeShareAndShortsLinksAreCanonicalizedBeforeDownload() {
        assertEquals(
            "https://www.youtube.com/watch?v=DMeIqNq9wvw",
            MotionUrlSource.normalizeTarget("https://youtube.com/shorts/DMeIqNq9wvw?si=AbCdEf123")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc12345",
            MotionUrlSource.normalizeTarget("https://youtu.be/abc12345?si=xyz&t=15")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc12345",
            MotionUrlSource.normalizeTarget("https://m.youtube.com/watch?v=abc12345&si=x&utm_source=share")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc12345",
            MotionUrlSource.normalizeTarget("https://www.youtube.com/embed/abc12345")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc12345",
            MotionUrlSource.normalizeTarget("https://www.youtube.com/live/abc12345?feature=share")
        )
        // URL non-YouTube tidak diubah.
        assertEquals(
            "https://cdn.example.com/video.mp4",
            MotionUrlSource.normalizeTarget("https://cdn.example.com/video.mp4")
        )
        assertEquals(
            "https://www.tiktok.com/@user/video/123",
            MotionUrlSource.normalizeTarget("https://www.tiktok.com/@user/video/123")
        )
    }

    @Test
    fun socialServicesRemainDistinctAndDirectVideoLinksStillWork() {
        assertEquals(MotionUrlSource.Service.TIKTOK, MotionUrlSource.detect("https://www.tiktok.com/@user/video/123"))
        assertEquals(MotionUrlSource.Service.FACEBOOK, MotionUrlSource.detect("https://fb.watch/abc123/"))
        assertEquals(MotionUrlSource.Service.DIRECT, MotionUrlSource.detect("https://cdn.example.com/video.mp4"))
        assertNotNull(MotionUrlSource.detect("https://youtube.com/watch?v=abc123")?.pageUrl)
    }

    @Test
    fun tiktokAndFacebookLinksRouteToTheirDownloaders() {
        // Arena > Bedah Video memakai jalur yang sama dengan Tools.
        listOf(
            "https://www.tiktok.com/@user/video/7300000000000000000",
            "https://vt.tiktok.com/ZSabc123/",
            "https://m.tiktok.com/v/7300000000000000000.html"
        ).forEach { url ->
            assertEquals(url, MotionUrlSource.Service.TIKTOK, MotionUrlSource.detect(url))
        }
        listOf(
            "https://www.facebook.com/watch/?v=1234567890",
            "https://fb.watch/abcDEF123/",
            "https://web.facebook.com/reel/1234567890"
        ).forEach { url ->
            assertEquals(url, MotionUrlSource.Service.FACEBOOK, MotionUrlSource.detect(url))
        }
        // Host lain tetap bisa diunduh sebagai link langsung, teks tanpa URL tidak.
        assertEquals(MotionUrlSource.Service.DIRECT, MotionUrlSource.detect("https://cdn.example.com/video.mp4"))
        assertTrue(MotionUrlSource.detect("bukan sebuah link") == null)
    }
}
