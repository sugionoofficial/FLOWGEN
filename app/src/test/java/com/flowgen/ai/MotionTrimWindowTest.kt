package com.flowgen.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Jendela potongan Motion terkunci tepat 10 detik di posisi mana pun:
 * menggeser handle awal/akhir/badan jendela hanya memindahkan posisi,
 * panjang tidak pernah menyusut jadi 9 detik yang ditolak Flow.
 */
class MotionTrimWindowTest {

    private val window = 10_000L

    @Test
    fun windowAtStartMiddleAndEndIsExactlyTenSeconds() {
        val dur = 60_000L
        assertEquals(FlowMotion.TrimWindow(0L, 10_000L), FlowMotion.trimWindow(dur, window, 0L))
        assertEquals(FlowMotion.TrimWindow(25_000L, 35_000L), FlowMotion.trimWindow(dur, window, 25_000L))
        assertEquals(FlowMotion.TrimWindow(50_000L, 60_000L), FlowMotion.trimWindow(dur, window, 50_000L))
    }

    @Test
    fun startIsClampedSoWindowNeverShrinksAtEdges() {
        val dur = 60_000L
        // Minta mulai sebelum 0 / sesudah durasi-10dtk → jendela tetap utuh 10 dtk.
        assertEquals(FlowMotion.TrimWindow(0L, 10_000L), FlowMotion.trimWindow(dur, window, -5_000L))
        assertEquals(FlowMotion.TrimWindow(50_000L, 60_000L), FlowMotion.trimWindow(dur, window, 58_000L))
        assertEquals(FlowMotion.TrimWindow(50_000L, 60_000L), FlowMotion.trimWindow(dur, window, 60_000L))
    }

    @Test
    fun draggingStartHandleInwardMovesWindowInsteadOfShrinking() {
        // Handle awal ditarik masuk (0..10dtk → usul 3..10dtk = 7dtk):
        // jendela berpindah jadi 3..13dtk, tetap 10 detik.
        val w = FlowMotion.dragTrimWindow(60_000L, window, 0L, 3_000.0, 10_000.0)
        assertEquals(FlowMotion.TrimWindow(3_000L, 13_000L), w)
    }

    @Test
    fun draggingEndHandleInwardMovesWindowInsteadOfShrinking() {
        // Handle akhir ditarik masuk (20..30dtk → usul 20..29dtk = 9dtk):
        // jendela berpindah jadi 19..29dtk, tetap 10 detik.
        val w = FlowMotion.dragTrimWindow(60_000L, window, 20_000L, 20_000.0, 29_000.0)
        assertEquals(FlowMotion.TrimWindow(19_000L, 29_000L), w)
    }

    @Test
    fun draggingWindowBodyKeepsLength() {
        val w = FlowMotion.dragTrimWindow(60_000L, window, 10_000L, 12_345.0, 22_345.0)
        assertEquals(FlowMotion.TrimWindow(12_345L, 22_345L), w)
        assertEquals(window, w!!.lengthMs)
    }

    @Test
    fun draggingPastEdgesClampsWithoutShrinking() {
        // Geser ke ujung akhir melewati batas → mentok di durasi-10dtk.
        assertEquals(
            FlowMotion.TrimWindow(50_000L, 60_000L),
            FlowMotion.dragTrimWindow(60_000L, window, 45_000L, 55_000.0, 65_000.0)
        )
        // Handle akhir ditarik jauh ke kiri melewati awal → tetap 10 detik di awal.
        assertEquals(
            FlowMotion.TrimWindow(0L, 10_000L),
            FlowMotion.dragTrimWindow(60_000L, window, 0L, 0.0, 1_000.0)
        )
    }

    @Test
    fun fractionalDragRoundsToWholeMsKeepingExactLength() {
        val w = FlowMotion.dragTrimWindow(60_000L, window, 0L, 1_234.6, 10_000.0)
        assertEquals(FlowMotion.TrimWindow(1_235L, 11_235L), w)
        assertEquals(window, w!!.lengthMs)
    }

    @Test
    fun sourceExactlyTenSecondsFits() {
        assertEquals(
            FlowMotion.TrimWindow(0L, 10_000L),
            FlowMotion.trimWindow(10_000L, window, 3_000L)
        )
    }

    @Test
    fun sourceShorterThanTenSecondsIsRejected() {
        assertNull(FlowMotion.trimWindow(9_000L, window, 0L))
        assertNull(FlowMotion.trimWindow(9_999L, window, 0L))
        assertNull(FlowMotion.dragTrimWindow(9_500L, window, 0L, 0.0, 9_500.0))
    }

    @Test
    fun clipLengthVerificationAllowsOneFrameToleranceOnly() {
        assertTrue(FlowMotion.isClipLongEnough(10_000L, window))
        assertTrue(FlowMotion.isClipLongEnough(10_150L, window))
        assertTrue(FlowMotion.isClipLongEnough(9_967L, window))
        assertFalse(FlowMotion.isClipLongEnough(9_900L, window))
        assertFalse(FlowMotion.isClipLongEnough(9_000L, window))
    }

    @Test
    fun motionPromptTransfersExactMouthMovement() {
        val p = FlowMotion.motionDirective(listOf("@image1"), FlowMotion.Location.VIDEO)
        assertTrue(p.contains("mouth movement of @video1 exactly"))
        assertTrue(p.contains("lip shape and lip contact"))
        assertTrue(p.contains("jaw movement"))
        assertTrue(p.contains("visible teeth and tongue"))
        assertTrue(p.contains("articulation timing"))
        assertTrue(p.contains("Add no extra mouth movement"))
        // Identitas target tetap dikunci, buzzword generik tidak dipakai.
        assertTrue(p.contains("same appearance"))
        assertFalse(p.contains("cinematic"))
    }

    @Test
    fun safePromptAlsoTransfersExactMouthMovement() {
        val p = FlowMotion.safePrompt(listOf("@image1"), FlowMotion.Location.IMAGE)
        assertTrue(p.contains("mouth and lips must match @video1 exactly"))
        assertTrue(p.contains("no added mouth movement"))
    }
}
