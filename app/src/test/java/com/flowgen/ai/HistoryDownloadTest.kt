package com.flowgen.ai

import android.app.DownloadManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [28], qualifiers = "w360dp-h640dp")
@LooperMode(LooperMode.Mode.PAUSED)
class HistoryDownloadTest {
    @get:Rule val compose = createComposeRule()
    private val media = HistoryMedia("result", "https://cdn.test/original.mp4", true, "result.mp4", "https://cdn.test/thumbnail.jpg")

    @Test fun narrowTileKeepsBothDownloadAndMetadataActionsWithOriginalMedia() {
        var downloaded: HistoryMedia? = null
        var checked: HistoryMedia? = null
        compose.setContent { MaterialTheme {
            Column(Modifier.width(78.dp)) {
                HistoryResultActions(media, HistoryDownloadStatus(), { downloaded = it }, { checked = it })
            }
        } }
        compose.onNodeWithText("Unduh").assertIsDisplayed().assertIsEnabled().performClick()
        compose.onNodeWithText("Check Metadata").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(media, downloaded); assertEquals(media, checked)
        assertNotEquals(media.thumbUrl, downloaded?.url)
    }

    @Test fun inFlightDownloadIsDisabledAndShowsProgress() {
        compose.setContent { MaterialTheme { HistoryDownloadButton(media, HistoryDownloadStatus(true, "Unduh 45%")) { error("duplicate") } } }
        compose.onNodeWithText("Unduh 45%").assertIsNotEnabled()
    }

    @Test fun failedDownloadCanBeRetriedAndReasonIsVisible() {
        var selected: HistoryMedia? = null
        compose.setContent { MaterialTheme { HistoryDownloadButton(media, HistoryDownloadStatus(label = "Coba lagi", error = "Koneksi terputus")) { selected = it } } }
        compose.onNodeWithText("Koneksi terputus").assertIsDisplayed()
        compose.onNodeWithText("Coba lagi").assertIsEnabled().performClick()
        assertEquals(media, selected)
    }

    @Test fun expiredAndBlankUrlsCannotBeDownloaded() {
        compose.setContent { MaterialTheme { Column {
            HistoryDownloadButton(media.copy(url = null)) { error("expired") }
            HistoryDownloadButton(media.copy(url = "  ")) { error("blank") }
        } } }
        compose.onAllNodesWithText("Unduh").assertCountEquals(2)
        compose.onAllNodesWithText("Unduh")[0].assertIsNotEnabled()
        compose.onAllNodesWithText("Unduh")[1].assertIsNotEnabled()
    }

    @Test fun requestUsesOriginalBytesUrlCdnHeadersAndCorrectMime() {
        val request = shadowOf(historyDownloadRequest(media, media.url!!, "result-unique.mp4"))
        assertEquals(media.url, request.uri.toString())
        assertEquals("video/mp4", request.mimeType)
        assertEquals(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED, request.notificationVisibility)
        val headers = request.requestHeaders.associate { it.first to it.second }
        assertEquals(HISTORY_DOWNLOAD_UA, headers["User-Agent"])
        assertEquals("https://maxadz.com/", headers["Referer"])
        assertFalse(headers.containsKey("Authorization"))
    }

    @Test fun signedUrlRefreshOnlyTargetsOwnBucketAndHost() {
        val base = "https://project.supabase.co"
        val path = "/storage/v1/object/sign/generation-results/user/task/file%20name.mp4"
        assertEquals("user/task/file name.mp4", historyStoragePath("$base$path?token=old", base))
        assertNull(historyStoragePath("https://evil.test$path?token=old", base))
        assertNull(historyStoragePath("https://project.supabase.co.evil.test$path", base))
        assertNull(historyStoragePath("http://project.supabase.co$path", base))
        assertNull(historyStoragePath("$base/storage/v1/object/sign/other-bucket/file", base))
        assertNull(historyStoragePath("$base/storage/v1/object/sign/generation-results/a/%2E%2E/file", base))
    }

    @Test fun repeatDownloadNamesAreSafeUniqueAndKeepExtension() {
        val name = historyDownloadName("../../hasil video.mp4")
        assertTrue(name.endsWith(".mp4")); assertFalse(name.contains('/')); assertFalse(name.contains(' '))
        assertNotEquals(name, historyDownloadName("../../hasil video.mp4"))
        assertTrue(historyDownloadFailure(403).contains("kedaluwarsa"))
        assertTrue(historyDownloadFailure(404).contains("tidak tersedia"))
        assertTrue(historyDownloadFailure(DownloadManager.ERROR_INSUFFICIENT_SPACE).contains("penyimpanan"))
    }
}
