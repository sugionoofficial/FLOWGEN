package com.flowgen.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Timeline per detik prompt Motion Control: beat tanpa rentang dibagi rata
 * sepanjang durasi klip; semua baris berawal rentang eksplisit dipakai apa
 * adanya; tanpa baris → hanya kalimat sinkronisasi durasi.
 */
class FlowMotionTimelineTest {

    @Test
    fun emptyBeatsYieldsSyncSentenceOnly() {
        val p = FlowMotion.timelinePrompt(5, listOf("", "   "))
        assertTrue(p.contains("5-second output"))
        assertTrue(p.contains("@video1"))
        assertFalse(p.contains("["))
    }

    @Test
    fun sequentialBeatsSplitEvenlyPerSecond() {
        val p = FlowMotion.timelinePrompt(
            4,
            listOf("berdiri tegak", "angkat tangan kanan", "putar badan ke kiri", "berhenti")
        )
        assertTrue(p.contains("total 4s"))
        assertTrue(p.contains("[0s - 1s] berdiri tegak."))
        assertTrue(p.contains("[1s - 2s] angkat tangan kanan."))
        assertTrue(p.contains("[2s - 3s] putar badan ke kiri."))
        assertTrue(p.contains("[3s - 4s] berhenti."))
        assertTrue(p.contains("every second of the 4-second output"))
    }

    @Test
    fun allExplicitRangesAreUsedAsWritten() {
        val p = FlowMotion.timelinePrompt(6, listOf("0-2s: berjalan", "2-6s: berlari cepat"))
        assertTrue(p.contains("[0s - 2s] berjalan."))
        assertTrue(p.contains("[2s - 6s] berlari cepat."))
        assertTrue(p.contains("total 6s"))
    }

    @Test
    fun mixedLinesFallBackToSequentialAndStripStaleRange() {
        val p = FlowMotion.timelinePrompt(4, listOf("0-2s: berjalan", "berlari"))
        assertTrue(p.contains("[0s - 2s] berjalan."))
        assertTrue(p.contains("[2s - 4s] berlari."))
        // rentang lama tidak boleh tertulis dobel di dalam teks beat
        assertFalse(p.contains("0-2s: berjalan"))
    }

    @Test
    fun fewerBeatsThanSecondsSpanRemainder() {
        val p = FlowMotion.timelinePrompt(8, listOf("mulai", "selesai"))
        assertTrue(p.contains("[0s - 4s] mulai."))
        assertTrue(p.contains("[4s - 8s] selesai."))
    }
}
