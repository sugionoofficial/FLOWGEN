package com.flowgen.ai

import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ClipMediaRangeInstrumentedTest {
    @Test
    fun exportUsesNonZeroTimelineRangeInsteadOfPreviousKeyframePrefix() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(context.cacheDir, "clip_timeline_source.mp4")
        var output: File? = null

        try {
            createTimelineVideo(source)
            val (startMs, previousSyncMs) = chooseNonKeyframeStart(source)
            val endMs = startMs + 10_000L
            assertTrue(
                "Fixture must place the chosen start at least 750ms after a sync frame; previous sync was ${previousSyncMs}ms",
                previousSyncMs <= startMs - 750L
            )

            val (cut, extension) = trimVideoAccurate(context, Uri.fromFile(source), startMs, endMs)
            output = cut
            assertEquals("mp4", extension)

            val durationMs = videoDurationMs(cut)
            assertTrue(
                "Expected a ${endMs - startMs}ms cut, got ${durationMs}ms",
                abs(durationMs - (endMs - startMs)) <= 500L
            )
            val firstFrameBrightness = centerBrightness(cut, 0L)
            assertTrue(
                "The first output frame should match the fixture's middle-brightness segment, got $firstFrameBrightness",
                firstFrameBrightness in 70..170
            )
            val lastFrameBrightness = centerBrightness(cut, (durationMs - 200L).coerceAtLeast(0L))
            assertTrue(
                "The last output frame should match the fixture's bright segment after the selected end, got $lastFrameBrightness",
                lastFrameBrightness >= 170
            )
        } finally {
            output?.delete()
            source.delete()
        }
    }

    private fun createTimelineVideo(file: File) {
        // Keep the 40-second timeline, distant sync frame, selected range,
        // and all duration/brightness assertions unchanged. A smaller fixture
        // avoids starving Media3's 25s no-output watchdog during preroll on a
        // software-rendered, shared CI emulator (ERROR_CODE_MUXING_TIMEOUT).
        val width = 160
        val height = 128
        val frameRate = 2
        val durationSeconds = 40
        val frameCount = frameRate * durationSeconds
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val preferredFormats = listOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
        )
        val encoderInfo = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .firstNotNullOfOrNull { info ->
                if (!info.isEncoder || info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@firstNotNullOfOrNull null
                val caps = info.getCapabilitiesForType(mime)
                val format = preferredFormats.firstOrNull { it in caps.colorFormats.toList() }
                format?.let { info to it }
            } ?: error("No AVC encoder with a supported YUV420 input format is available.")

        file.delete()
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, encoderInfo.second)
            setInteger(MediaFormat.KEY_BIT_RATE, 500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            // Make the selected point deliberately non-keyframe for the regression test.
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 60)
        }
        val encoder = MediaCodec.createByCodecName(encoderInfo.first.name)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var videoTrack = -1

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            var frameIndex = 0
            var inputEnded = false
            var outputEnded = false
            val info = MediaCodec.BufferInfo()

            while (!outputEnded) {
                if (!inputEnded) {
                    val inputIndex = encoder.dequeueInputBuffer(10_000L)
                    if (inputIndex >= 0) {
                        if (frameIndex < frameCount) {
                            val second = frameIndex / frameRate
                            val luma = when {
                                second < 20 -> 40
                                second < 30 -> 120
                                else -> 210
                            }
                            val size = fillInputFrame(encoder, inputIndex, encoderInfo.second, width, height, luma)
                            val presentationTimeUs = frameIndex * 1_000_000L / frameRate
                            encoder.queueInputBuffer(inputIndex, 0, size, presentationTimeUs, 0)
                            frameIndex++
                        } else {
                            val eosTimeUs = frameIndex * 1_000_000L / frameRate
                            encoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                eosTimeUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEnded = true
                        }
                    }
                }

                when (val outputIndex = encoder.dequeueOutputBuffer(info, 10_000L)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER, MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted) { "Encoder changed output format more than once." }
                        videoTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    else -> if (outputIndex >= 0) {
                        val encoded = encoder.getOutputBuffer(outputIndex)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted && videoTrack >= 0) { "Muxer did not start before encoded samples arrived." }
                            val encodedBuffer = checkNotNull(encoded) { "Encoder returned a null output buffer." }
                            encodedBuffer.position(info.offset)
                            encodedBuffer.limit(info.offset + info.size)
                            muxer.writeSampleData(videoTrack, encodedBuffer, info)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputEnded = true
                        encoder.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
            check(muxerStarted && file.length() > 0L) { "Could not create the source MP4 fixture." }
        } finally {
            runCatching { encoder.stop() }
            encoder.release()
            if (muxerStarted) runCatching { muxer.stop() }
            muxer.release()
        }
    }

    private fun fillInputFrame(
        encoder: MediaCodec,
        inputIndex: Int,
        colorFormat: Int,
        width: Int,
        height: Int,
        luma: Int
    ): Int {
        val chromaSize = width * height / 4
        val y = luma.toByte()
        val neutralChroma = 128.toByte()
        if (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible) {
            val image = checkNotNull(encoder.getInputImage(inputIndex)) { "Flexible YUV input image is unavailable." }
            try {
                fillPlane(image.planes[0], width, height, y)
                fillPlane(image.planes[1], width / 2, height / 2, neutralChroma)
                fillPlane(image.planes[2], width / 2, height / 2, neutralChroma)
            } finally {
                image.close()
            }
            return width * height + 2 * chromaSize
        }

        val buffer = checkNotNull(encoder.getInputBuffer(inputIndex)) { "Encoder input buffer is unavailable." }
        buffer.clear()
        repeat(width * height) { buffer.put(y) }
        when (colorFormat) {
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar -> {
                repeat(chromaSize) { buffer.put(neutralChroma) }
                repeat(chromaSize) { buffer.put(neutralChroma) }
            }
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar -> {
                repeat(chromaSize) {
                    buffer.put(neutralChroma)
                    buffer.put(neutralChroma)
                }
            }
            else -> error("Unsupported test YUV format: $colorFormat")
        }
        return buffer.position()
    }

    private fun fillPlane(plane: Image.Plane, width: Int, height: Int, value: Byte) {
        val buffer = plane.buffer
        for (row in 0 until height) {
            val rowStart = row * plane.rowStride
            for (column in 0 until width) {
                buffer.put(rowStart + column * plane.pixelStride, value)
            }
        }
    }

    private fun chooseNonKeyframeStart(file: File): Pair<Long, Long> {
        for (startMs in 22_000L..29_800L step 200L) {
            val previousSyncMs = previousVideoSyncMs(file, startMs)
            if (startMs - previousSyncMs >= 750L) return startMs to previousSyncMs
        }
        error("Generated source has no sufficiently distant non-keyframe start in the bright timeline segment.")
    }

    private fun previousVideoSyncMs(file: File, requestedStartMs: Long): Long {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: error("Generated source has no video track.")
            extractor.selectTrack(track)
            extractor.seekTo(requestedStartMs * 1_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            check(extractor.sampleTrackIndex == track) { "Could not seek to a source video sync frame." }
            check(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) { "Seek did not land on a sync frame." }
            extractor.sampleTime / 1_000L
        } finally {
            extractor.release()
        }
    }

    private fun videoDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    }

    private fun centerBrightness(file: File, timeMs: Long): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val frame = checkNotNull(retriever.getFrameAtTime(timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST)) {
                "Could not decode the exported frame."
            }
            try {
                val pixel = frame.getPixel(frame.width / 2, frame.height / 2)
                (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3
            } finally {
                frame.recycle()
            }
        } finally {
            retriever.release()
        }
    }
}
