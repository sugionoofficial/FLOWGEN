package com.flowgen.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdminListLoadStateTest {
    private fun state() = AdminListLoadState<String>("Gagal memuat data. Coba lagi.")

    @Test fun unknownIsNotAnEmptySuccessfulResult() {
        val s = state()
        assertFalse(s.loaded)
        assertFalse(s.empty)
        assertNull(s.rows)
        assertNull(s.error)
    }

    @Test fun successfulEmptyResponseHasAnExplicitEmptyState() = runBlocking {
        val s = state()
        s.refresh { emptyList() }
        assertTrue(s.loaded)
        assertTrue(s.empty)
        assertFalse(s.loading)
        assertNull(s.error)
    }

    @Test fun failedRefreshOfPreviouslyEmptyListShowsErrorNotEmptyState() = runBlocking {
        val s = state()
        s.refresh { emptyList() }
        assertTrue(s.empty)

        s.refresh { throw IllegalStateException("Gateway database membatasi permintaan.") }
        assertTrue(s.loaded)
        assertFalse(s.empty)
        assertEquals("Gateway database membatasi permintaan.", s.error)

        s.refresh { emptyList() }
        assertTrue(s.empty)
        assertNull(s.error)
    }

    @Test fun networkOrSessionFailureIsNeverSilentlyConvertedIntoEmptyData() = runBlocking {
        val s = state()
        s.refresh { throw IllegalStateException("Sesi berakhir. Silakan login kembali.") }
        assertFalse(s.loaded)
        assertFalse(s.empty)
        assertFalse(s.loading)
        assertEquals("Sesi berakhir. Silakan login kembali.", s.error)
    }

    @Test fun missingOrBlankExceptionMessageHasAVisibleFallback() = runBlocking {
        for (message in listOf(null, "", "   ")) {
            val s = state()
            s.refresh { throw IllegalStateException(message) }
            assertEquals("Gagal memuat data. Coba lagi.", s.error)
            assertFalse(s.empty)
        }
    }

    @Test fun refreshFailurePreservesTheLastSuccessfulSnapshot() = runBlocking {
        val s = state()
        s.refresh { listOf("PREMIUM", "PERTAMAX", "TURBO") }
        s.refresh { throw IllegalStateException("Jaringan terputus") }
        assertEquals(listOf("PREMIUM", "PERTAMAX", "TURBO"), s.rows)
        assertTrue(s.loaded)
        assertEquals("Jaringan terputus", s.error)
        s.refresh { listOf("PREMIUM") }
        assertEquals(listOf("PREMIUM"), s.rows)
        assertNull(s.error)
    }

    @Test fun repeatedRefreshDoesNotOverlapOrOverwriteANewerRequest() = runBlocking {
        val s = state()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        val job = launch {
            s.refresh { calls++; started.complete(Unit); finish.await(); listOf("first") }
        }
        started.await()
        s.refresh { calls++; listOf("duplicate") }
        assertEquals(1, calls)
        assertTrue(s.loading)
        assertFalse(s.empty)
        finish.complete(Unit)
        job.join()
        assertEquals(listOf("first"), s.rows)
    }

    @Test fun leavingTheTabPropagatesCancellationInsteadOfShowingAFakeError() {
        val s = state()
        assertThrows(CancellationException::class.java) {
            runBlocking { s.refresh { throw CancellationException("Tab left") } }
        }
        assertFalse(s.loading)
        assertNull(s.error)
        assertNull(s.rows)
        assertFalse(s.empty)
    }

    @Test fun loadingAnEarlierEmptyResultIsNotAnEmptySuccessWhileInFlight() = runBlocking {
        val s = state()
        s.refresh { emptyList() }
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val job = launch { s.refresh { started.complete(Unit); finish.await(); listOf("loaded") } }
        started.await()
        assertFalse(s.empty)
        assertTrue(s.loading)
        finish.complete(Unit)
        job.join()
        assertEquals(listOf("loaded"), s.rows)
    }

    @Test fun loadedRowsAreASnapshotNotAMutableCallerOwnedList() = runBlocking {
        val s = state()
        val input = mutableListOf("PREMIUM")
        s.refresh { input }
        input.clear()
        assertEquals(listOf("PREMIUM"), s.rows)
        assertFalse(s.empty)
    }

    @Test fun updateRowsAppliesAConfirmedChangeWithoutClearingTheSnapshot() = runBlocking {
        val s = state()
        s.updateRows { listOf("not loaded") }
        assertFalse(s.loaded)
        s.refresh { listOf("cached", "other") }
        s.updateRows { rows -> rows.map { if (it == "cached") "verified" else it } }
        assertEquals(listOf("verified", "other"), s.rows)
        assertFalse(s.loading)
        assertNull(s.error)
    }
}
