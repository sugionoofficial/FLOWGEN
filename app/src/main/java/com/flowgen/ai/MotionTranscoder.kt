package com.flowgen.ai

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Konversi video AV1/VP9 (mis. Facebook 480p/1080p DASH) ke MP4 H.264 di HP,
 * agar bisa diputar di pemotong dan diterima Google Flow.
 *
 * Decoder merender langsung ke Surface input encoder H.264 (resolusi sama, tanpa
 * GL). Audio (bila ada & didukung MP4) disalin apa adanya.
 */
object MotionTranscoder {

    /** HP punya decoder untuk [mime] (Android 10+ umumnya punya decoder AV1 perangkat lunak). */
    fun canDecode(mime: String): Boolean = runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
    }.getOrDefault(false)

    /** Sisi pendek video (px, mis. 720 untuk "720p") — untuk memilih file cadangan terbaik. */
    fun videoHeight(file: File): Int = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            val f = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            if (f == null) 0 else minOf(f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT))
        } finally { ex.release() }
    }.getOrDefault(0)

    /**
     * Konversi [src] → [out] (H.264). [onProgress] 0..1. Melempar error bila gagal.
     * [shouldStop] dipanggil berkala; true = batalkan.
     */
    fun toH264(src: File, out: File, onProgress: (Float) -> Unit, shouldStop: () -> Boolean = { false }) {
        out.delete()
        val vEx = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            vEx.setDataSource(src.absolutePath)
            val formats = (0 until vEx.trackCount).map { vEx.getTrackFormat(it) }
            val vTrack = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            check(vTrack >= 0) { "trek video tidak ditemukan" }
            val aTrack = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            val vFormat = formats[vTrack]
            val mime = vFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            check(canDecode(mime)) { "HP ini tidak punya decoder " + MotionUrlSource.codecLabel(mime) }
            val width = vFormat.getInteger(MediaFormat.KEY_WIDTH) and 1.inv()
            val height = vFormat.getInteger(MediaFormat.KEY_HEIGHT) and 1.inv()
            check(width > 0 && height > 0) { "ukuran video tidak terbaca" }
            val durationUs = if (vFormat.containsKey(MediaFormat.KEY_DURATION)) vFormat.getLong(MediaFormat.KEY_DURATION) else 0L
            val fps = runCatching { vFormat.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(30).coerceIn(10, 60)
            val bitrate = (width.toLong() * height * fps / 8).coerceIn(1_500_000L, 8_000_000L).toInt()
            val rotation = runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(src.absolutePath)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally { r.release() }
            }.getOrDefault(0)

            val encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = enc
            enc.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = enc.createInputSurface()
            enc.start()
            val dec = MediaCodec.createDecoderByType(mime)
            decoder = dec
            dec.configure(vFormat, surface, null, 0)
            dec.start()
            vEx.selectTrack(vTrack)

            val mx = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            if (rotation != 0) mx.setOrientationHint(rotation)
            var outVideoTrack = -1
            var outAudioTrack = -1

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var lastActivity = System.currentTimeMillis()
            while (!encoderDone) {
                if (shouldStop()) error("dibatalkan")
                if (System.currentTimeMillis() - lastActivity > 20_000L) error("konversi macet")
                // 1. Umpan decoder.
                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val buf = dec.getInputBuffer(inIdx) ?: error("buffer decoder kosong")
                        val size = vEx.readSampleData(buf, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIdx, 0, size, vEx.sampleTime, 0)
                            vEx.advance()
                        }
                        lastActivity = System.currentTimeMillis()
                    }
                }
                // 2. Decoder → Surface encoder.
                if (!decoderDone) {
                    val outIdx = dec.dequeueOutputBuffer(decInfo, 5_000)
                    if (outIdx >= 0) {
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        dec.releaseOutputBuffer(outIdx, decInfo.size > 0)
                        if (eos) {
                            decoderDone = true
                            enc.signalEndOfInputStream()
                        }
                        lastActivity = System.currentTimeMillis()
                    }
                }
                // 3. Encoder → muxer.
                var drained = false
                while (!drained) {
                    val eIdx = enc.dequeueOutputBuffer(encInfo, if (decoderDone) 10_000 else 0)
                    when {
                        eIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> drained = true
                        eIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "format encoder berubah dua kali" }
                            outVideoTrack = mx.addTrack(enc.outputFormat)
                            if (aTrack >= 0) {
                                outAudioTrack = runCatching { mx.addTrack(formats[aTrack]) }.getOrDefault(-1)
                            }
                            mx.start()
                            muxerStarted = true
                        }
                        eIdx >= 0 -> {
                            val data: ByteBuffer = enc.getOutputBuffer(eIdx) ?: error("buffer encoder kosong")
                            val config = (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (!config && encInfo.size > 0 && muxerStarted) {
                                data.position(encInfo.offset)
                                data.limit(encInfo.offset + encInfo.size)
                                mx.writeSampleData(outVideoTrack, data, encInfo)
                                if (durationUs > 0) onProgress((encInfo.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 0.98f))
                            }
                            enc.releaseOutputBuffer(eIdx, false)
                            lastActivity = System.currentTimeMillis()
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { encoderDone = true; drained = true }
                        }
                        else -> drained = true
                    }
                }
            }
            check(muxerStarted) { "encoder tidak menghasilkan video" }
            // 4. Salin audio apa adanya (bila didukung kontainer MP4).
            if (outAudioTrack >= 0) {
                val aEx = MediaExtractor()
                try {
                    aEx.setDataSource(src.absolutePath)
                    aEx.selectTrack(aTrack)
                    val buf = ByteBuffer.allocate(1 shl 20)
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val size = aEx.readSampleData(buf, 0)
                        if (size < 0) break
                        info.set(0, size, aEx.sampleTime, if ((aEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        mx.writeSampleData(outAudioTrack, buf, info)
                        aEx.advance()
                    }
                } finally { aEx.release() }
            }
            onProgress(1f)
        } catch (e: Exception) {
            runCatching { if (muxerStarted) muxer?.stop() }
            muxerStarted = false
            out.delete()
            throw e
        } finally {
            runCatching { decoder?.stop() }; runCatching { decoder?.release() }
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { vEx.release() }
        }
    }

    /**
     * Gabungkan trek video H.264 dari [videoFile] (MP4/WebM hasil rekaman) dengan trek
     * audio [audioSrc] (bila ada & didukung MP4) → [out] MP4. Tanpa encode ulang.
     */
    fun muxWithAudio(videoFile: File, audioSrc: File?, out: File) {
        out.delete()
        val vEx = MediaExtractor()
        var aEx: MediaExtractor? = null
        val mx = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            vEx.setDataSource(videoFile.absolutePath)
            val vTrack = (0 until vEx.trackCount).firstOrNull {
                vEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: error("trek video hasil rekaman tidak terbaca")
            val vFmt = vEx.getTrackFormat(vTrack)
            check(vFmt.getString(MediaFormat.KEY_MIME).orEmpty().contains("avc", true)) { "hasil rekaman bukan H.264" }
            vEx.selectTrack(vTrack)
            val outV = mx.addTrack(vFmt)
            var outA = -1
            if (audioSrc != null && audioSrc.exists()) runCatching {
                val ex = MediaExtractor()
                ex.setDataSource(audioSrc.absolutePath)
                val t = (0 until ex.trackCount).firstOrNull {
                    ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
                }
                if (t == null) { ex.release(); return@runCatching }
                outA = mx.addTrack(ex.getTrackFormat(t))
                ex.selectTrack(t)
                aEx = ex
                Unit
            }.onFailure { runCatching { aEx?.release() }; aEx = null; outA = -1 }
            mx.start()
            started = true
            val buf = ByteBuffer.allocate(8 shl 20)
            val info = MediaCodec.BufferInfo()
            var firstUs = -1L
            var count = 0
            while (true) {
                val size = vEx.readSampleData(buf, 0)
                if (size < 0) break
                val t = vEx.sampleTime
                if (firstUs < 0) firstUs = t
                info.set(0, size, (t - firstUs).coerceAtLeast(0L),
                    if ((vEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mx.writeSampleData(outV, buf, info)
                count++
                vEx.advance()
            }
            check(count > 0) { "hasil rekaman tidak berisi frame" }
            val a = aEx
            if (a != null && outA >= 0) {
                while (true) {
                    val size = a.readSampleData(buf, 0)
                    if (size < 0) break
                    info.set(0, size, a.sampleTime.coerceAtLeast(0L),
                        if ((a.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    mx.writeSampleData(outA, buf, info)
                    a.advance()
                }
            }
            mx.stop()
            started = false
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            runCatching { if (started) mx.stop() }
            runCatching { mx.release() }
            runCatching { vEx.release() }
            runCatching { aEx?.release() }
        }
    }
}
