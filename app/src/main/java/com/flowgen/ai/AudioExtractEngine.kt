package com.flowgen.ai

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Ambil audio dari video (Tools → Ambil Audio).
 *  - M4A: salin trek AAC apa adanya (kualitas asli); codec lain → encode AAC.
 *  - MP3: decode ke PCM lalu encode LAME (jump3r) CBR 128/192/320 kbps.
 *  - WAV: decode ke PCM 16-bit (tanpa kompresi).
 * Potongan audio tepat di [startMs]..[endMs] (audio tidak terikat keyframe video).
 */
object AudioExtractEngine {
    enum class Format(val ext: String, val mime: String, val label: String) {
        MP3("mp3", "audio/mpeg", "MP3"),
        M4A("m4a", "audio/mp4", "M4A asli"),
        WAV("wav", "audio/wav", "WAV")
    }

    /** Pilihan bitrate MP3 (kbps). */
    val MP3_BITRATES = listOf(128, 192, 320)

    data class SourceInfo(
        val uri: Uri,
        val name: String,
        val durationMs: Long,
        val sizeBytes: Long,
        val hasVideo: Boolean,
        val audioMime: String,
        val sampleRate: Int,
        val channels: Int,
        val bitrate: Int,
        val width: Int,
        val height: Int,
        val rotation: Int
    ) {
        val hasAudio: Boolean get() = audioMime.isNotBlank()
        val displayRatio: Float
            get() {
                val w = if (rotation % 180 == 0) width else height
                val h = if (rotation % 180 == 0) height else width
                return if (w > 0 && h > 0) w.toFloat() / h else 16f / 9f
            }
        val codecLabel: String
            get() = when {
                audioMime.contains("mp4a") -> "AAC"
                audioMime.contains("opus") -> "Opus"
                audioMime.contains("vorbis") -> "Vorbis"
                audioMime.contains("mpeg") -> "MP3"
                audioMime.contains("ac3") -> "AC3"
                audioMime.contains("flac") -> "FLAC"
                audioMime.isBlank() -> "-"
                else -> audioMime.substringAfter('/').uppercase()
            }
    }

    data class Result(val file: File, val format: Format, val durationMs: Long, val lossless: Boolean, val kbps: Int = 0)

    fun outDir(context: Context): File = File(context.filesDir, "audio").apply { mkdirs() }

    /** Hapus hasil lama (> 2 hari). */
    fun cleanup(context: Context) {
        val limit = System.currentTimeMillis() - 2L * 24 * 3600 * 1000
        outDir(context).listFiles()?.forEach { if (it.lastModified() < limit) it.delete() }
    }

    fun probe(context: Context, uri: Uri): SourceInfo {
        var name = "video"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: name
                    size = if (c.isNull(1)) -1L else c.getLong(1)
                }
            }
        }
        var durationMs = 0L
        var w = 0
        var h = 0
        var rot = 0
        runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally { r.release() }
        }
        var hasVideo = false
        var audioMime = ""
        var sr = 0
        var ch = 0
        var br = 0
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) hasVideo = true
                if (mime.startsWith("audio/") && audioMime.isBlank()) {
                    audioMime = mime
                    sr = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(0)
                    ch = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
                    br = runCatching { f.getInteger(MediaFormat.KEY_BIT_RATE) }.getOrDefault(0)
                }
                if (durationMs <= 0L && f.containsKey(MediaFormat.KEY_DURATION)) {
                    durationMs = maxOf(durationMs, f.getLong(MediaFormat.KEY_DURATION) / 1000L)
                }
            }
        } finally {
            runCatching { ex.release() }
        }
        check(durationMs > 0L) { "Durasi video tidak terbaca." }
        return SourceInfo(uri, name, durationMs, size, hasVideo, audioMime, sr, ch, br, w, h, rot)
    }

    private fun audioTrack(ex: MediaExtractor): Int =
        (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            ?: throw IllegalStateException("Video ini tidak memiliki audio.")

    /** Nama file hasil berdasarkan nama video sumber. */
    fun outName(sourceName: String, format: Format): String {
        val base = sourceName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').take(40).ifBlank { "video" }
        return "audio_${base}_" + System.currentTimeMillis().toString().takeLast(6) + "." + format.ext
    }

    suspend fun extract(
        context: Context,
        src: SourceInfo,
        startMs: Long,
        endMs: Long,
        format: Format,
        mp3Kbps: Int = 320,
        onProgress: (Float) -> Unit
    ): Result = withContext(Dispatchers.IO) {
        cleanup(context)
        check(src.hasAudio) { "Video ini tidak memiliki audio." }
        val s = startMs.coerceIn(0L, src.durationMs)
        val e = endMs.coerceIn(s + 100L, maxOf(src.durationMs, s + 100L))
        val out = File(outDir(context), outName(src.name, format))
        when (format) {
            Format.WAV -> {
                decodePcm(context, src.uri, s * 1000L, e * 1000L, WavSink(out), onProgress)
                Result(out, format, e - s, true)
            }
            Format.MP3 -> {
                decodePcm(context, src.uri, s * 1000L, e * 1000L, Mp3Sink(out, mp3Kbps), onProgress)
                Result(out, format, e - s, false, mp3Kbps)
            }
            Format.M4A -> {
                val copied = src.audioMime.contains("mp4a") && runCatching {
                    copyAac(context, src.uri, s * 1000L, e * 1000L, out, onProgress)
                }.isSuccess
                if (!copied) {
                    out.delete()
                    transcodeAac(context, src.uri, s, e, out, onProgress)
                }
                Result(out, format, e - s, copied)
            }
        }
    }

    /** Salin sampel AAC apa adanya (tanpa encode ulang) ke .m4a. */
    private fun copyAac(context: Context, uri: Uri, startUs: Long, endUs: Long, out: File, onProgress: (Float) -> Unit) {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = audioTrack(ex)
            val format = ex.getTrackFormat(track)
            ex.selectTrack(track)
            out.delete()
            val mx = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            val dst = mx.addTrack(format)
            mx.start()
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val bufSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 256 * 1024
            val buffer = ByteBuffer.allocate(bufSize.coerceAtLeast(64 * 1024))
            val info = MediaCodec.BufferInfo()
            var offset = -1L
            var written = 0
            val span = (endUs - startUs).coerceAtLeast(1L)
            while (true) {
                if (ex.sampleTrackIndex < 0) break
                val t = ex.sampleTime
                if (t < startUs - 12_000L) { if (!ex.advance()) break; continue }
                if (t >= endUs) break
                if (offset < 0) offset = t
                buffer.clear()
                val size = ex.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(0, size, (t - offset).coerceAtLeast(0L), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                mx.writeSampleData(dst, buffer, info)
                written++
                if (written % 40 == 0) onProgress(((t - startUs).toFloat() / span).coerceIn(0f, 1f))
                if (!ex.advance()) break
            }
            check(written > 0) { "Tidak ada audio pada rentang yang dipilih." }
            mx.stop()
            onProgress(1f)
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            runCatching { muxer?.release() }
            runCatching { ex.release() }
        }
    }

    /** Audio codec lain (Opus/Vorbis/MP3…) → AAC .m4a dengan Media3 Transformer. */
    private suspend fun transcodeAac(context: Context, uri: Uri, startMs: Long, endMs: Long, out: File, onProgress: (Float) -> Unit) {
        val item = MediaItem.Builder().setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build()
            ).build()
        val edited = EditedMediaItem.Builder(item).setRemoveVideo(true).build()
        withContext(Dispatchers.Main) {
            coroutineScope {
                var transformer: Transformer? = null
                val poll = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        delay(300)
                        val t = transformer ?: continue
                        if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { cont ->
                        val t = Transformer.Builder(context.applicationContext)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (cont.isActive) cont.resume(Unit)
                                }

                                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                    if (cont.isActive) cont.resumeWithException(
                                        IllegalStateException("Ambil audio gagal (${exportException.errorCodeName})", exportException)
                                    )
                                }
                            })
                            .build()
                        transformer = t
                        cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { runCatching { t.cancel() } } }
                        t.start(edited, out.absolutePath)
                    }
                } finally {
                    poll.cancel()
                }
            }
        }
        check(out.isFile && out.length() > 0) { "File audio kosong." }
        onProgress(1f)
    }

    /** Penerima PCM 16-bit little-endian hasil decode. */
    private interface PcmSink {
        fun begin(sampleRate: Int, channels: Int)
        fun write(pcm: ByteArray, off: Int, len: Int)
        fun finish()
        fun abort()
    }

    /** WAV PCM 16-bit (tanpa kompresi). */
    private class WavSink(private val out: File) : PcmSink {
        private var raf: RandomAccessFile? = null
        private var rate = 44100
        private var ch = 2
        private var bytes = 0L
        override fun begin(sampleRate: Int, channels: Int) {
            rate = sampleRate; ch = channels
            out.delete()
            raf = RandomAccessFile(out, "rw").also { it.setLength(0); it.write(ByteArray(44)) }
        }
        override fun write(pcm: ByteArray, off: Int, len: Int) { raf?.write(pcm, off, len); bytes += len }
        override fun finish() {
            val f = raf ?: return
            f.seek(0)
            f.write(AudioExtractEngine.wavHeader(bytes, rate, ch))
            f.close()
            raf = null
        }
        override fun abort() { runCatching { raf?.close() }; raf = null; out.delete() }
    }

    /** MP3 CBR dengan LAME (jump3r, Java murni). */
    private class Mp3Sink(private val out: File, private val kbps: Int) : PcmSink {
        private var lame: Lame? = null
        private var gfp: LameGlobalFlags? = null
        private var os: BufferedOutputStream? = null
        private var inCh = 2
        private var mp3buf = ByteArray(16 * 1024)
        override fun begin(sampleRate: Int, channels: Int) {
            inCh = channels.coerceAtLeast(1)
            val l = Lame()
            val ga = GainAnalysis()
            val bs = BitStream()
            val p = Presets()
            val qupvt = QuantizePVT()
            val qu = Quantize()
            val vbr = VBRTag()
            val ver = Version()
            val id3 = ID3Tag()
            val rv = Reservoir()
            val tak = Takehiro()
            val mpg = MPGLib()
            val intf = Interface()
            val common = Common()
            l.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
            bs.setModules(ga, mpg, ver, vbr)
            id3.setModules(bs, ver)
            p.setModules(l)
            qu.setModules(bs, rv, qupvt, tak)
            qupvt.setModules(tak, rv, l.enc.psy)
            rv.setModules(bs)
            tak.setModules(qupvt)
            vbr.setModules(l, bs, ver)
            mpg.setModules(intf, common)
            intf.setModules(vbr, common)
            val g = l.lame_init()
            g.num_channels = if (inCh >= 2) 2 else 1
            g.in_samplerate = sampleRate
            if (sampleRate > 48000) g.out_samplerate = 48000
            g.brate = if (sampleRate < 32000) kbps.coerceAtMost(160) else kbps
            g.quality = 5
            id3.id3tag_init(g)
            g.write_id3tag_automatic = false
            g.bWriteVbrTag = false
            val rc = l.lame_init_params(g)
            check(rc >= 0) { "Encoder MP3 menolak format audio ini ($sampleRate Hz, $channels ch)." }
            lame = l
            gfp = g
            out.delete()
            os = BufferedOutputStream(FileOutputStream(out), 256 * 1024)
        }

        override fun write(pcm: ByteArray, off: Int, len: Int) {
            val l = lame ?: return
            val g = gfp ?: return
            val bpf = inCh * 2
            val frames = len / bpf
            if (frames <= 0) return
            val left = IntArray(frames)
            val right = IntArray(frames)
            for (i in 0 until frames) {
                val b = off + i * bpf
                val lv = ((pcm[b].toInt() and 0xff) or (pcm[b + 1].toInt() shl 8)).toShort().toInt()
                val rv = if (inCh >= 2) ((pcm[b + 2].toInt() and 0xff) or (pcm[b + 3].toInt() shl 8)).toShort().toInt() else lv
                // LAME versi Java mengharapkan sampel 16-bit di 16 bit atas.
                left[i] = lv shl 16
                right[i] = rv shl 16
            }
            val need = (frames * 5) / 4 + 7200
            if (mp3buf.size < need) mp3buf = ByteArray(need)
            val n = l.lame_encode_buffer_int(g, left, right, frames, mp3buf, 0, mp3buf.size)
            check(n >= 0) { "Encode MP3 gagal ($n)." }
            if (n > 0) os?.write(mp3buf, 0, n)
        }

        override fun finish() {
            val l = lame ?: return
            val g = gfp ?: return
            if (mp3buf.size < 7200) mp3buf = ByteArray(7200)
            val n = l.lame_encode_flush(g, mp3buf, 0, mp3buf.size)
            if (n > 0) os?.write(mp3buf, 0, n)
            runCatching { l.lame_close(g) }
            os?.close()
            os = null
            lame = null
        }

        override fun abort() {
            runCatching { os?.close() }
            os = null
            runCatching { gfp?.let { lame?.lame_close(it) } }
            lame = null
            out.delete()
        }
    }

    /** Decode audio → PCM 16-bit ke [sink], dipotong tepat per sampel. */
    private fun decodePcm(context: Context, uri: Uri, startUs: Long, endUs: Long, sink: PcmSink, onProgress: (Float) -> Unit) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var begun = false
        try {
            ex.setDataSource(context, uri, null)
            val track = audioTrack(ex)
            val format = ex.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            ex.selectTrack(track)
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            var sampleRate = runCatching { format.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
            var channels = runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)
            var pcmFloat = false
            var dataBytes = 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val span = (endUs - startUs).coerceAtLeast(1L)
            var lastReport = 0L
            var chunk = ByteArray(0)
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx)!!
                        val size = ex.readSampleData(buf, 0)
                        val t = ex.sampleTime
                        if (size < 0 || t > endUs + 200_000L) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, size, t, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = c.outputFormat
                        sampleRate = runCatching { of.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(sampleRate)
                        channels = runCatching { of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(channels)
                        pcmFloat = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                            runCatching { of.getInteger(MediaFormat.KEY_PCM_ENCODING) }.getOrDefault(2) == 4
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val ob = c.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            if (chunk.size < info.size) chunk = ByteArray(info.size)
                            ob.get(chunk, 0, info.size)
                            val inBpf = channels * (if (pcmFloat) 4 else 2)
                            val frames = info.size / inBpf
                            val pts = info.presentationTimeUs
                            val skip = if (pts < startUs) (((startUs - pts) * sampleRate + 999_999L) / 1_000_000L).toInt() else 0
                            val untilEnd = if (endUs > pts) ((endUs - pts) * sampleRate / 1_000_000L).toInt() else 0
                            val keepEnd = minOf(frames, untilEnd)
                            if (keepEnd > skip) {
                                if (!begun) { sink.begin(sampleRate, channels); begun = true }
                                if (pcmFloat) {
                                    val bytes = floatTo16(chunk, skip * inBpf, (keepEnd - skip) * inBpf)
                                    sink.write(bytes, 0, bytes.size)
                                    dataBytes += bytes.size
                                } else {
                                    sink.write(chunk, skip * inBpf, (keepEnd - skip) * inBpf)
                                    dataBytes += (keepEnd - skip) * inBpf
                                }
                            }
                            if (pts + frames * 1_000_000L / sampleRate.coerceAtLeast(1) >= endUs) outputDone = true
                            if (pts - lastReport > 250_000L) {
                                lastReport = pts
                                onProgress(((pts - startUs).toFloat() / span).coerceIn(0f, 1f))
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            check(dataBytes > 0) { "Tidak ada audio pada rentang yang dipilih." }
            sink.finish()
            onProgress(1f)
        } catch (e: Exception) {
            sink.abort()
            throw e
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }

    private fun floatTo16(src: ByteArray, off: Int, len: Int): ByteArray {
        val inBuf = ByteBuffer.wrap(src, off, len).order(ByteOrder.LITTLE_ENDIAN)
        val n = len / 4
        val outBuf = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) {
            val v = (inBuf.float.coerceIn(-1f, 1f) * 32767f).toInt()
            outBuf.putShort(v.toShort())
        }
        return outBuf.array()
    }

    private fun wavHeader(dataBytes: Long, sampleRate: Int, channels: Int): ByteArray {
        val b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        val byteRate = sampleRate * channels * 2
        b.put("RIFF".toByteArray()); b.putInt((36 + dataBytes).toInt())
        b.put("WAVE".toByteArray()); b.put("fmt ".toByteArray())
        b.putInt(16); b.putShort(1); b.putShort(channels.toShort())
        b.putInt(sampleRate); b.putInt(byteRate); b.putShort((channels * 2).toShort()); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataBytes.toInt())
        return b.array()
    }

    /** Simpan ke Music/FLOWGEN. Mengembalikan lokasi. */
    fun saveToMusic(context: Context, file: File, format: Format): String {
        val dir = Environment.DIRECTORY_MUSIC
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, format.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/FLOWGEN")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Penyimpanan menolak menyimpan file.")
            try {
                resolver.openOutputStream(uri)?.use { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
                    ?: throw IllegalStateException("Tidak dapat menulis file.")
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return "$dir/FLOWGEN/${file.name}"
        }
        val target = runCatching {
            @Suppress("DEPRECATION")
            File(Environment.getExternalStoragePublicDirectory(dir), "FLOWGEN").apply { mkdirs() }
                .let { d -> File(d, file.name).also { t -> FileOutputStream(t).use { o -> file.inputStream().use { it.copyTo(o) } } } }
        }.getOrElse {
            File(context.getExternalFilesDir(dir), "FLOWGEN").apply { mkdirs() }
                .let { d -> File(d, file.name).also { t -> file.copyTo(t, overwrite = true) } }
        }
        runCatching { MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(format.mime), null) }
        return target.absolutePath
    }
}
