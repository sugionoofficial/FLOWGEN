package com.flowgen.ai

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.Image
import java.io.File

/**
 * Fixture video timeline bersama untuk instrumented test.
 * Dipindah dari ClipMediaRangeInstrumentedTest saat tool Clip dihapus (v0.5.104);
 * masih dipakai HistoryPlaybackInstrumentedTest.
 */
internal fun createTimelineVideoFixture(file: File) {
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
                        val size = fillTimelineInputFrame(encoder, inputIndex, encoderInfo.second, width, height, luma)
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

private fun fillTimelineInputFrame(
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
