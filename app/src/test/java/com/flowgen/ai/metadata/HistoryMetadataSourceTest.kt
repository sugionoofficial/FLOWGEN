package com.flowgen.ai.metadata

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException

class HistoryMetadataSourceTest {
    @Test fun copiesOriginalBytesWithoutReencoding() {
        val original = ByteArray(150_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        HistoryMetadataSource.copyBounded(ByteArrayInputStream(original), output, original.size.toLong())
        assertArrayEquals(original, output.toByteArray())
    }

    @Test fun rejectsOversizedStreamsEvenWithoutContentLength() {
        val output = ByteArrayOutputStream()
        assertThrows(IllegalStateException::class.java) {
            HistoryMetadataSource.copyBounded(ByteArrayInputStream(ByteArray(70_000)), output, 65_536)
        }
        assertEquals(65_536, output.size())
    }

    @Test fun rejectsEmptyFiles() {
        assertThrows(IllegalStateException::class.java) {
            HistoryMetadataSource.copyBounded(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), 100)
        }
    }

    @Test fun acceptsFilesExactlyAtTheSizeLimit() {
        val output = ByteArrayOutputStream()
        HistoryMetadataSource.copyBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 3)
        assertArrayEquals(byteArrayOf(1, 2, 3), output.toByteArray())
    }

    @Test fun stopsWhenScreenIsCancelled() {
        val output = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            HistoryMetadataSource.copyBounded(ByteArrayInputStream(ByteArray(100)), output, 100) {
                throw CancellationException("screen closed")
            }
        }
        assertEquals(0, output.size())
    }
}
