package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.view.Surface
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Putar mundur sebagian video [startMs, endMs] → MP4 baru (H.264 + AAC).
 * Video: frame diambil dari belakang (MediaMetadataRetriever) lalu di-encode ulang.
 * Audio: didekode ke PCM, dibalik per-frame, lalu di-encode AAC.
 */
internal object VideoReverser {
    private const val TIMEOUT_US = 10_000L
    private const val MAX_LONG_SIDE = 1920

    private class EncodedSample(val data: ByteArray, val ptsUs: Long)
    private class ReversedAudio(val format: MediaFormat, val samples: List<EncodedSample>)

    /** @return true bila hasil memiliki audio. */
    fun reverse(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
        out: File,
        cancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): Boolean {
        val pcm = File(context.cacheDir, "ev_rev_${System.nanoTime()}.pcm")
        try {
            val audio = try {
                reverseAudio(context, uri, startMs * 1000L, endMs * 1000L, pcm, cancelled)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            onProgress(0.1f)
            reverseVideo(context, uri, startMs, endMs, out, audio, cancelled) { onProgress(0.1f + 0.9f * it) }
            return audio != null
        } finally {
            pcm.delete()
        }
    }

    private fun checkCancel(cancelled: () -> Boolean) {
        if (cancelled()) throw CancellationException("Dibatalkan")
    }

    /* ----------------------------- AUDIO ----------------------------- */

    private fun reverseAudio(
        context: Context,
        uri: Uri,
        startUs: Long,
        endUs: Long,
        pcmFile: File,
        cancelled: () -> Boolean
    ): ReversedAudio? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            var track = -1
            var inFmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; inFmt = f; break }
            }
            val fmtIn: MediaFormat = inFmt ?: return null
            if (track < 0) return null
            ex.selectTrack(track)
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var sampleRate = fmtIn.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmtIn.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false

            return RandomAccessFile(pcmFile, "rw").use { raf ->
                raf.setLength(0)
                val dec = MediaCodec.createDecoderByType(fmtIn.getString(MediaFormat.KEY_MIME)!!)
                try {
                    dec.configure(fmtIn, null, null, 0)
                    dec.start()
                    val info = MediaCodec.BufferInfo()
                    var inDone = false
                    var outDone = false
                    var idle = 0
                    while (!outDone) {
                        checkCancel(cancelled)
                        if (!inDone) {
                            val ii = dec.dequeueInputBuffer(TIMEOUT_US)
                            if (ii >= 0) {
                                val buf = dec.getInputBuffer(ii)!!
                                val n = ex.readSampleData(buf, 0)
                                val t = ex.sampleTime
                                if (n < 0 || t > endUs) {
                                    dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inDone = true
                                } else {
                                    dec.queueInputBuffer(ii, 0, n, t, 0)
                                    ex.advance()
                                }
                            }
                        }
                        val oi = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val f = dec.outputFormat
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        } else if (oi >= 0) {
                            idle = 0
                            if (info.size > 0) {
                                val buf = dec.getOutputBuffer(oi)!!
                                buf.order(ByteOrder.nativeOrder())
                                val bps = if (floatPcm) 4 else 2
                                val frameBytes = bps * channels
                                val frames = info.size / frameBytes
                                val t0 = info.presentationTimeUs
                                val first = if (t0 < startUs) ((startUs - t0) * sampleRate / 1_000_000L).toInt().coerceIn(0, frames) else 0
                                val endRel = (endUs - t0) * sampleRate / 1_000_000L
                                val last = if (endRel < frames) endRel.coerceIn(0L, frames.toLong()).toInt() else frames
                                if (last > first) {
                                    val outBytes = ByteArray((last - first) * channels * 2)
                                    val ob = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)
                                    buf.position(info.offset + first * frameBytes)
                                    repeat((last - first) * channels) {
                                        if (floatPcm) ob.putShort((buf.getFloat().coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
                                        else ob.putShort(buf.getShort())
                                    }
                                    raf.write(outBytes)
                                }
                            }
                            dec.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        } else if (inDone && ++idle > 500) {
                            outDone = true
                        }
                    }
                } finally {
                    runCatching { dec.stop() }
                    dec.release()
                }

                val frameBytes = 2 * channels
                val totalFrames = raf.length() / frameBytes
                if (totalFrames <= 0) return null

                val encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                }
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                val samples = ArrayList<EncodedSample>()
                var outFormat: MediaFormat? = null
                try {
                    enc.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    enc.start()
                    val info = MediaCodec.BufferInfo()
                    var framesLeft = totalFrames
                    var framesFed = 0L
                    var inDone = false
                    var outDone = false
                    var idle = 0
                    while (!outDone) {
                        checkCancel(cancelled)
                        if (!inDone) {
                            val ii = enc.dequeueInputBuffer(TIMEOUT_US)
                            if (ii >= 0) {
                                val buf = enc.getInputBuffer(ii)!!
                                buf.clear()
                                val pts = framesFed * 1_000_000L / sampleRate
                                if (framesLeft <= 0) {
                                    enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inDone = true
                                } else {
                                    val n = minOf(framesLeft, (buf.capacity() / frameBytes).toLong(), 2048L).toInt()
                                    val startFrame = framesLeft - n
                                    val chunk = ByteArray(n * frameBytes)
                                    raf.seek(startFrame * frameBytes)
                                    raf.readFully(chunk)
                                    val rev = ByteArray(chunk.size)
                                    for (f in 0 until n) System.arraycopy(chunk, f * frameBytes, rev, (n - 1 - f) * frameBytes, frameBytes)
                                    buf.put(rev)
                                    enc.queueInputBuffer(ii, 0, rev.size, pts, 0)
                                    framesFed += n
                                    framesLeft -= n
                                }
                            }
                        }
                        val oi = enc.dequeueOutputBuffer(info, TIMEOUT_US)
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            outFormat = enc.outputFormat
                        } else if (oi >= 0) {
                            idle = 0
                            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (!isConfig && info.size > 0) {
                                val buf = enc.getOutputBuffer(oi)!!
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                val data = ByteArray(info.size)
                                buf.get(data)
                                samples += EncodedSample(data, info.presentationTimeUs)
                            }
                            enc.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        } else if (inDone && ++idle > 500) {
                            outDone = true
                        }
                    }
                } finally {
                    runCatching { enc.stop() }
                    enc.release()
                }
                val fmt = outFormat ?: return null
                if (samples.isEmpty()) return null
                ReversedAudio(fmt, samples)
            }
        } finally {
            ex.release()
        }
    }

    /* ----------------------------- VIDEO ----------------------------- */

    private fun probeFps(context: Context, uri: Uri): Float? = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?.takeIf { it.containsKey(MediaFormat.KEY_FRAME_RATE) }
                ?.let { f -> runCatching { f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrElse { f.getFloat(MediaFormat.KEY_FRAME_RATE) } }
        } finally {
            ex.release()
        }
    }.getOrNull()

    private fun reverseVideo(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
        out: File,
        audio: ReversedAudio?,
        cancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ) {
        val mmr = MediaMetadataRetriever()
        var enc: MediaCodec? = null
        var surface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxStarted = false
        var vTrack = -1
        var encW = 0
        var encH = 0
        var outFrames = 0L
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        try {
            mmr.setDataSource(context, uri)
            val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val srcW = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val srcH = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val count = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0
            } else 0
            var fps = if (count > 0 && durMs > 0) count * 1000f / durMs else 0f
            if (fps < 5f || fps > 120f) fps = probeFps(context, uri)?.takeIf { it in 5f..120f } ?: 30f
            val s = startMs.coerceIn(0L, (durMs - 1).coerceAtLeast(0L))
            val e = endMs.coerceIn(s + 1, durMs.coerceAtLeast(s + 1))
            val totalFrames = (((e - s) * fps) / 1000f).roundToInt().coerceAtLeast(1)
            val frameUs = (1_000_000f / fps).toLong().coerceAtLeast(1L)

            fun drain(eos: Boolean) {
                val codec = enc ?: return
                val mx = muxer ?: return
                val info = MediaCodec.BufferInfo()
                var waits = 0
                while (true) {
                    val oi = codec.dequeueOutputBuffer(info, if (eos) TIMEOUT_US else 2_000L)
                    if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!eos || ++waits > 500) return
                    } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxStarted) {
                            vTrack = mx.addTrack(codec.outputFormat)
                            val aTrack = audio?.let { mx.addTrack(it.format) } ?: -1
                            mx.start()
                            muxStarted = true
                            if (audio != null && aTrack >= 0) {
                                val ai = MediaCodec.BufferInfo()
                                for (smp in audio.samples) {
                                    ai.set(0, smp.data.size, smp.ptsUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                                    mx.writeSampleData(aTrack, ByteBuffer.wrap(smp.data), ai)
                                }
                            }
                        }
                    } else if (oi >= 0) {
                        waits = 0
                        val buf = codec.getOutputBuffer(oi)
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!isConfig && info.size > 0 && muxStarted && buf != null) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val vi = MediaCodec.BufferInfo()
                            vi.set(info.offset, info.size, outFrames * frameUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                            mx.writeSampleData(vTrack, buf, vi)
                            outFrames++
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }

            fun setup(bw: Int, bh: Int) {
                var w = bw
                var h = bh
                val long = maxOf(w, h)
                if (long > MAX_LONG_SIDE) {
                    val k = MAX_LONG_SIDE.toFloat() / long
                    w = (w * k).roundToInt(); h = (h * k).roundToInt()
                }
                w = (w / 2 * 2).coerceAtLeast(2); h = (h / 2 * 2).coerceAtLeast(2)
                fun tryConfigure(cw: Int, ch: Int): MediaCodec {
                    val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, cw, ch).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, (cw * ch * fps * 0.14f).toInt().coerceIn(2_000_000, 20_000_000))
                        setInteger(MediaFormat.KEY_FRAME_RATE, fps.roundToInt().coerceIn(1, 120))
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    try {
                        c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    } catch (ex: Exception) {
                        c.release(); throw ex
                    }
                    encW = cw; encH = ch
                    return c
                }
                val codec = try {
                    tryConfigure(w, h)
                } catch (_: Exception) {
                    // Fallback: kelipatan 16, maksimal 1280.
                    val k = minOf(1f, 1280f / maxOf(w, h))
                    tryConfigure(((w * k).roundToInt() / 16 * 16).coerceAtLeast(16), ((h * k).roundToInt() / 16 * 16).coerceAtLeast(16))
                }
                surface = codec.createInputSurface()
                codec.start()
                enc = codec
                muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }

            var done = 0
            fun consume(b: Bitmap) {
                checkCancel(cancelled)
                if (enc == null) setup(b.width, b.height)
                val sf = surface ?: return
                val canvas: Canvas = try {
                    sf.lockHardwareCanvas()
                } catch (_: Exception) {
                    sf.lockCanvas(null)
                }
                try {
                    canvas.drawColor(android.graphics.Color.BLACK)
                    val k = minOf(encW.toFloat() / b.width, encH.toFloat() / b.height)
                    val dw = b.width * k
                    val dh = b.height * k
                    val l = (encW - dw) / 2f
                    val t = (encH - dh) / 2f
                    canvas.drawBitmap(b, null, RectF(l, t, l + dw, t + dh), paint)
                } finally {
                    sf.unlockCanvasAndPost(canvas)
                }
                drain(false)
                done++
                onProgress((done.toFloat() / totalFrames).coerceAtMost(1f))
            }

            // Mode waktu (fallback / Android 8): ambil frame tepat per langkah dari belakang.
            fun byTime(fromEndMs: Long) {
                val n = (((fromEndMs - s) * fps) / 1000f).roundToInt().coerceAtLeast(0)
                var last: Bitmap? = null
                for (i in 0 until n) {
                    checkCancel(cancelled)
                    val tMs = fromEndMs - ((i + 0.5f) * 1000f / fps)
                    val b = mmr.getFrameAtTime((tMs * 1000f).toLong().coerceAtLeast(0L), MediaMetadataRetriever.OPTION_CLOSEST)
                    if (b != null) {
                        last?.recycle()
                        last = b
                    }
                    last?.let { consume(it) }
                }
                last?.recycle()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && count > 0) {
                val startIdx = ((s * fps) / 1000f).toInt().coerceIn(0, count - 1)
                val endIdx = (((e * fps) / 1000f).toInt() - 1).coerceIn(startIdx, count - 1)
                val batch = if (srcW.toLong() * srcH > 2_200_000L) 3 else 8
                val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.RGB_565 }
                var hi = endIdx
                while (hi >= startIdx) {
                    checkCancel(cancelled)
                    val lo = maxOf(startIdx, hi - batch + 1)
                    val frames = try {
                        mmr.getFramesAtIndex(lo, hi - lo + 1, params)
                    } catch (ex: Exception) {
                        if (ex is CancellationException) throw ex
                        null
                    }
                    if (frames.isNullOrEmpty()) {
                        // Index tidak didukung file ini → lanjut dengan mode waktu.
                        byTime(((hi + 1) * 1000f / fps).toLong().coerceAtMost(e))
                        break
                    }
                    for (b in frames.asReversed()) {
                        consume(b)
                        b.recycle()
                    }
                    hi = lo - 1
                }
            } else {
                byTime(e)
            }

            val codec = enc ?: error("Tidak ada frame video yang dapat dibalik.")
            codec.signalEndOfInputStream()
            drain(true)
            if (!muxStarted || outFrames == 0L) error("Gagal membuat video terbalik.")
            muxer?.stop()
        } finally {
            runCatching { enc?.stop() }
            runCatching { enc?.release() }
            runCatching { surface?.release() }
            runCatching { muxer?.release() }
            runCatching { mmr.release() }
        }
    }
}
