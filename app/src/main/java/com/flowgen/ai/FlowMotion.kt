package com.flowgen.ai

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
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
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Generate MOTION: video referensi hanya dipakai sebagai GERAKAN.
 *
 * 1. [prepare] mengedit video referensi sebelum diunggah ke Google Flow:
 *    trek audio DIHAPUS (Flow menolak membuat/mengedit suara orang di video
 *    yang diunggah) dan durasi dipotong sesuai durasi generate. Audio asli
 *    disimpan terpisah (.m4a) — lossless, tanpa kompres ulang.
 * 2. Setelah Flow selesai, [mergeAudio] menempelkan audio asli itu ke video
 *    hasil (mengganti audio hasil Flow), dipotong sepanjang video hasil.
 */
object FlowMotion {
    private const val DIR = "motion"
    private const val AUTHORITY = "com.flowgen.ai.fileprovider"

    data class Prepared(
        val videoUri: Uri,
        val videoName: String,
        /** Path audio asli (.m4a) — kosong bila video tidak punya audio yang bisa disalin. */
        val audioPath: String,
        val durationMs: Long,
        /** Video sumber & rentang yang diminta (untuk memakai ulang potongan yang sama). */
        val source: Uri = Uri.EMPTY,
        val requestedStartMs: Long = 0L,
        val requestedLengthMs: Long = 0L,
        /** Awal potongan yang benar-benar dipakai (video & audio). */
        val actualStartMs: Long = 0L,
        /** true = potongan tepat di detik yang dipilih. */
        val exact: Boolean = true
    )

    /** Jendela potongan dengan panjang TERKUNCI persis [lengthMs] (ms utuh). */
    data class TrimWindow(val startMs: Long, val endMs: Long) {
        val lengthMs: Long get() = endMs - startMs
    }

    /**
     * Jendela potongan sepanjang tepat [windowMs] mulai sedekat mungkin dengan
     * [requestedStartMs]: start di-clamp ke [0, durasi-jendela] sehingga panjang
     * tidak pernah menyusut di tepi. Null bila video sumber lebih pendek dari
     * jendela (potongan kurang dari yang diminta Flow tidak boleh dikirim).
     */
    fun trimWindow(durationMs: Long, windowMs: Long, requestedStartMs: Long): TrimWindow? {
        if (windowMs <= 0L || durationMs < windowMs) return null
        val start = requestedStartMs.coerceIn(0L, durationMs - windowMs)
        return TrimWindow(start, start + windowMs)
    }

    /**
     * Geseran slider rentang → jendela terkunci. Handle awal digeser = jendela
     * berpindah mengikuti awal baru; handle akhir digeser = jendela berpindah
     * mengikuti akhir baru; badan jendela digeser = berpindah apa adanya.
     * Panjang selalu tepat [windowMs] di posisi mana pun — tidak bisa jadi
     * 9 detik karena handle ditarik masuk atau mentok tepi.
     */
    fun dragTrimWindow(
        durationMs: Long,
        windowMs: Long,
        currentStartMs: Long,
        proposedStartMs: Double,
        proposedEndMs: Double
    ): TrimWindow? {
        val current = trimWindow(durationMs, windowMs, currentStartMs) ?: return null
        val pStart = kotlin.math.round(proposedStartMs).toLong()
        val pEnd = kotlin.math.round(proposedEndMs).toLong()
        val movedStart = kotlin.math.abs(pStart - current.startMs)
        val movedEnd = kotlin.math.abs(pEnd - current.endMs)
        val requested = if (movedEnd > movedStart) pEnd - windowMs else pStart
        return trimWindow(durationMs, windowMs, requested)
    }

    /** Hasil potongan cukup panjang untuk Flow (toleransi ±1 frame di ujung). */
    fun isClipLongEnough(actualMs: Long, requiredMs: Long, toleranceMs: Long = 50L): Boolean =
        actualMs >= requiredMs - toleranceMs

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** Hapus file motion lama (> 2 hari) agar penyimpanan tidak menumpuk. */
    private fun cleanup(context: Context) {
        val limit = System.currentTimeMillis() - 2L * 24 * 3600 * 1000
        dir(context).listFiles()?.forEach { if (it.lastModified() < limit) it.delete() }
    }

    private class Probe(
        val formats: List<MediaFormat>,
        val videoTrack: Int,
        val audioTrack: Int,
        val webm: Boolean,
        /** Waktu keyframe video terdekat SEBELUM/di awal potongan. */
        val keyframeUs: Long,
        /** Durasi video sumber (ms, 0 bila tidak terbaca). */
        val sourceDurationMs: Long
    )

    private fun probe(context: Context, source: Uri, startUs: Long): Probe {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, source, null)
            val formats = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
            val videoTrack = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            check(videoTrack >= 0) { "File referensi gerakan tidak memiliki trek video." }
            val audioTrack = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            val mime = formats[videoTrack].getString(MediaFormat.KEY_MIME).orEmpty()
            ex.selectTrack(videoTrack)
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val key = ex.sampleTime.takeIf { it >= 0 } ?: 0L
            val sourceDurationMs = formats.filter { it.containsKey(MediaFormat.KEY_DURATION) }
                .maxOfOrNull { it.getLong(MediaFormat.KEY_DURATION) / 1000L } ?: 0L
            return Probe(formats, videoTrack, audioTrack, mime.contains("vp8") || mime.contains("vp9"), key, sourceDurationMs)
        } finally {
            runCatching { ex.release() }
        }
    }

    private fun rotationOf(context: Context, source: Uri): Int = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, source)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally { r.release() }
    }.getOrDefault(0)

    /** Salin lossless satu trek dari [source] mulai [startUs] sepanjang [lengthUs]. */
    private fun copyFrom(context: Context, source: Uri, track: Int, format: MediaFormat, out: File, outputFormat: Int,
                         startUs: Long, lengthUs: Long, rotation: Int, skipBeforeUs: Long = -1L): Pair<Int, Long> {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, source, null)
            return copyTrack(ex, track, format, out, outputFormat, startUs, lengthUs, rotation, skipBeforeUs)
        } finally {
            runCatching { ex.release() }
        }
    }

    /**
     * Potong video TEPAT di [startMs]..[endMs] (encode ulang H.264, tanpa audio)
     * dengan Media3 Transformer — dipakai bila awal potongan tidak jatuh di
     * keyframe (video TikTok/FB sering hanya punya keyframe di detik 0).
     */
    private suspend fun transcodeClip(context: Context, source: Uri, startMs: Long, endMs: Long, out: File, onProgress: (Float) -> Unit) {
        out.delete()
        val item = MediaItem.Builder().setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            ).build()
        val edited = EditedMediaItem.Builder(item).setRemoveAudio(true).build()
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
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (cont.isActive) cont.resume(Unit)
                                }

                                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                    if (cont.isActive) cont.resumeWithException(
                                        IllegalStateException("Potong video gagal (${exportException.errorCodeName})", exportException)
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
        check(out.isFile && out.length() > 0) { "File potongan kosong." }
    }

    /**
     * Siapkan referensi gerakan: potongan [startMs]..[startMs]+[lengthMs] dari video
     * sumber, TANPA audio, + audio asli potongan yang sama (terpisah, .m4a).
     *  - Awal potongan di keyframe → salin lossless (cepat).
     *  - Selain itu → potong TEPAT (encode ulang) agar detik 5–15 benar-benar
     *    5–15, dan audio dipotong dari detik yang sama.
     */
    suspend fun prepare(
        context: Context,
        source: Uri,
        startMs: Long,
        lengthMs: Long,
        taskId: String,
        onProgress: (Float) -> Unit = {}
    ): Prepared = withContext(Dispatchers.IO) {
        cleanup(context)
        val id = taskId.filter { it.isLetterOrDigit() }.take(8).ifBlank { System.currentTimeMillis().toString().takeLast(8) }
            .let { it + "-" + System.currentTimeMillis().toString().takeLast(5) }
        val safeLengthMs = lengthMs.coerceAtLeast(1000L)
        val p = probe(context, source, startMs.coerceAtLeast(0L) * 1000L)
        // Sumber lebih pendek dari potongan yang diminta → jangan kirim
        // potongan kurang (Flow menolak, mis. 9 detik untuk jendela 10 detik).
        check(p.sourceDurationMs <= 0L || p.sourceDurationMs >= safeLengthMs) {
            "Video sumber hanya " + "%.1f".format(p.sourceDurationMs / 1000f) +
                " detik — Motion Control butuh potongan tepat " + (safeLengthMs / 1000L) +
                " detik. Pilih video minimal " + (safeLengthMs / 1000L) + " detik."
        }
        // Start di-clamp agar jendela [start, start+length] selalu utuh di dalam video.
        val safeStartMs = if (p.sourceDurationMs >= safeLengthMs) {
            startMs.coerceIn(0L, p.sourceDurationMs - safeLengthMs)
        } else startMs.coerceAtLeast(0L)
        val startUs = safeStartMs * 1000L
        val lengthUs = safeLengthMs * 1000L
        // Penjaga ujung: potong sedikit lebih panjang agar durasi file hasil
        // tidak jatuh di bawah yang diminta karena timestamp frame terakhir
        // (sampel terakhir 10 dtk @30fps ber-pts 9,967 dtk).
        val cutLengthUs = (safeLengthMs + 150L) * 1000L
        val rotation = rotationOf(context, source)
        val onKeyframe = kotlin.math.abs(p.keyframeUs - startUs) <= 150_000L

        var videoName: String
        var videoOut: File
        var actualStartUs: Long
        var exact = true
        fun lossless(): Pair<File, Long> {
            val ext = if (p.webm) "webm" else "mp4"
            val name = "motion-$id.$ext"
            val f = File(dir(context), name)
            val (written, first) = copyFrom(
                context, source, p.videoTrack, p.formats[p.videoTrack], f,
                if (p.webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                startUs, cutLengthUs, rotation
            )
            check(written > 0) { "Video referensi gerakan tidak dapat dibaca pada rentang yang dipilih." }
            return f to first.coerceAtLeast(0L)
        }
        if (onKeyframe) {
            val (f, first) = lossless()
            videoOut = f; videoName = f.name; actualStartUs = first
            onProgress(1f)
        } else {
            val f = File(dir(context), "motion-$id.mp4")
            val cut = try {
                transcodeClip(context, source, safeStartMs, safeStartMs + safeLengthMs + 150L, f, onProgress)
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                f.delete()
                false
            }
            if (cut) {
                videoOut = f; videoName = f.name; actualStartUs = startUs
            } else {
                // Cadangan: salin lossless dari keyframe sebelumnya (awal bisa lebih awal).
                val (lf, first) = lossless()
                videoOut = lf; videoName = lf.name; actualStartUs = first; exact = false
            }
        }

        var audioPath = ""
        if (p.audioTrack >= 0) {
            val audioOut = File(dir(context), "motion-$id-audio.m4a")
            val ok = runCatching {
                // Audio dipotong dari detik yang SAMA dengan video yang dikirim.
                copyFrom(context, source, p.audioTrack, p.formats[p.audioTrack], audioOut,
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, actualStartUs, lengthUs, 0, actualStartUs).first > 0
            }.getOrDefault(false)
            if (ok) audioPath = audioOut.absolutePath else audioOut.delete()
        }
        val durationMs = runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(videoOut.absolutePath)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally { r.release() }
        }.getOrDefault(0L)
        // Verifikasi akhir: file yang dikirim ke Flow tidak boleh kurang dari
        // durasi yang diminta (toleransi 1 frame) — Flow menolak potongan 9 dtk.
        check(durationMs <= 0L || isClipLongEnough(durationMs, safeLengthMs)) {
            "Potongan hanya " + "%.1f".format(durationMs / 1000f) + " detik, kurang dari " +
                (safeLengthMs / 1000L) + " detik yang diminta Flow. Geser potongan atau pilih video lain."
        }
        val uri = FileProvider.getUriForFile(context, AUTHORITY, videoOut)
        Prepared(
            videoUri = uri, videoName = videoName, audioPath = audioPath, durationMs = durationMs,
            source = source, requestedStartMs = startMs, requestedLengthMs = lengthMs,
            actualStartMs = actualStartUs / 1000L, exact = exact
        )
    }

    /**
     * Salin satu trek (tanpa kompres ulang) dari [startUs] (keyframe sebelumnya)
     * sepanjang [lengthUs] (dihitung dari sampel pertama) ke file baru. Mengembalikan (jumlah sampel, waktu sampel pertama).
     */
    private fun copyTrack(
        extractor: MediaExtractor,
        track: Int,
        format: MediaFormat,
        out: File,
        outputFormat: Int,
        startUs: Long,
        lengthUs: Long,
        rotation: Int,
        /** >= 0: buang sampel sebelum waktu ini (audio: potong tepat, tidak ikut keyframe). */
        skipBeforeUs: Long = -1L
    ): Pair<Int, Long> {
        out.delete()
        val muxer = MediaMuxer(out.path, outputFormat)
        var written = 0
        var firstUs = -1L
        try {
            val dst = muxer.addTrack(format)
            if (rotation != 0) muxer.setOrientationHint(rotation)
            muxer.start()
            for (i in 0 until extractor.trackCount) runCatching { extractor.unselectTrack(i) }
            extractor.selectTrack(track)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(bufferSize(format))
            val info = MediaCodec.BufferInfo()
            var offsetUs = -1L
            while (true) {
                if (extractor.sampleTrackIndex < 0) break
                val t = extractor.sampleTime
                if (skipBeforeUs >= 0 && t < skipBeforeUs - 12_000L) {
                    if (!extractor.advance()) break
                    continue
                }
                if (offsetUs < 0) { offsetUs = t; firstUs = t }
                if (t - offsetUs >= lengthUs) break
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, (t - offsetUs).coerceAtLeast(0), flags)
                muxer.writeSampleData(dst, buffer, info)
                written++
                if (!extractor.advance()) break
            }
            muxer.stop()
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            runCatching { muxer.release() }
            runCatching { extractor.unselectTrack(track) }
        }
        return written to firstUs
    }

    private fun bufferSize(format: MediaFormat): Int {
        var size = 1 shl 20
        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) size = maxOf(size, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
        if (format.containsKey(MediaFormat.KEY_WIDTH) && format.containsKey(MediaFormat.KEY_HEIGHT)) {
            size = maxOf(size, format.getInteger(MediaFormat.KEY_WIDTH) * format.getInteger(MediaFormat.KEY_HEIGHT) * 3 / 2)
        }
        return size + 1024
    }

    /**
     * Tempel audio asli ([audioPath]) ke video hasil Flow. Trek video hasil
     * disalin apa adanya; audio hasil Flow diganti audio asli, dipotong
     * sepanjang video. Mengembalikan file baru (mp4) atau melempar error.
     */
    fun mergeAudio(context: Context, videoFile: File, audioPath: String): File {
        val audioFile = File(audioPath)
        check(audioFile.isFile && audioFile.length() > 0) { "Audio asli referensi gerakan tidak ditemukan." }
        val out = File(context.cacheDir, "motion_merged_${System.currentTimeMillis()}.mp4")
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vEx.setDataSource(videoFile.absolutePath)
            aEx.setDataSource(audioFile.absolutePath)
            val vTrack = (0 until vEx.trackCount).firstOrNull {
                vEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: error("Video hasil tidak memiliki trek video.")
            val aTrack = (0 until aEx.trackCount).firstOrNull {
                aEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: error("File audio asli tidak berisi trek audio.")
            val vFormat = vEx.getTrackFormat(vTrack)
            val aFormat = aEx.getTrackFormat(aTrack)
            var videoDurUs = if (vFormat.containsKey(MediaFormat.KEY_DURATION)) vFormat.getLong(MediaFormat.KEY_DURATION) else 0L
            if (videoDurUs <= 0L) videoDurUs = runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(videoFile.absolutePath)
                    (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
                } finally { r.release() }
            }.getOrDefault(0L)
            if (videoDurUs <= 0L) videoDurUs = Long.MAX_VALUE
            val rotation = runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(videoFile.absolutePath)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally { r.release() }
            }.getOrDefault(0)
            val mx = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            val dv = mx.addTrack(vFormat)
            val da = mx.addTrack(aFormat)
            if (rotation != 0) mx.setOrientationHint(rotation)
            mx.start()
            vEx.selectTrack(vTrack)
            aEx.selectTrack(aTrack)
            val vBuf = ByteBuffer.allocate(bufferSize(vFormat))
            val aBuf = ByteBuffer.allocate(bufferSize(aFormat))
            val info = MediaCodec.BufferInfo()
            var vDone = false
            var aDone = false
            var vOffset = -1L
            var aOffset = -1L
            var videoSamples = 0
            // Tulis berselang-seling menurut waktu agar file ter-interleave rapi.
            while (!vDone || !aDone) {
                val vt = if (vDone || vEx.sampleTrackIndex < 0) Long.MAX_VALUE else vEx.sampleTime
                val at = if (aDone || aEx.sampleTrackIndex < 0) Long.MAX_VALUE else aEx.sampleTime
                if (vt == Long.MAX_VALUE) vDone = true
                if (at == Long.MAX_VALUE) aDone = true
                if (vDone && aDone) break
                val vRel = if (vDone) Long.MAX_VALUE else vt - (if (vOffset < 0) vt else vOffset)
                val aRel = if (aDone) Long.MAX_VALUE else at - (if (aOffset < 0) at else aOffset)
                if (!vDone && vRel <= aRel) {
                    if (vOffset < 0) vOffset = vt
                    vBuf.clear()
                    val size = vEx.readSampleData(vBuf, 0)
                    if (size < 0) { vDone = true; continue }
                    val flags = if ((vEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, size, (vt - vOffset).coerceAtLeast(0), flags)
                    mx.writeSampleData(dv, vBuf, info)
                    videoSamples++
                    if (!vEx.advance()) vDone = true
                } else {
                    if (aOffset < 0) aOffset = at
                    val rel = at - aOffset
                    if (rel > videoDurUs) { aDone = true; continue }
                    aBuf.clear()
                    val size = aEx.readSampleData(aBuf, 0)
                    if (size < 0) { aDone = true; continue }
                    info.set(0, size, rel.coerceAtLeast(0), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    mx.writeSampleData(da, aBuf, info)
                    if (!aEx.advance()) aDone = true
                }
            }
            check(videoSamples > 0) { "Video hasil kosong." }
            mx.stop()
            return out
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            runCatching { muxer?.release() }
            runCatching { vEx.release() }
            runCatching { aEx.release() }
        }
    }

    /** Sumber lokasi/latar hasil Motion. */
    enum class Location { VIDEO, IMAGE }

    /**
     * Timeline gerakan PER DETIK untuk prompt Motion Control — Google Flow.
     *
     * Satu baris beat; dua mode:
     * - **Semua baris berawal rentang eksplisit** (`0-2s: berjalan`) → rentang dipakai apa adanya.
     * - **Selain itu** → baris dibagi rata sepanjang durasi klip [clipSeconds]
     *   (satu baris per detik bila jumlah baris = durasi; rentang eksplisit yang
     *   tercampur dibuang supaya tidak dobel).
     *
     * Tanpa baris → hanya kalimat sinkronisasi durasi. Semua teks Inggris,
     * deskripsi mekanis gerakan (termasuk bibir/mulut, bukan hanya badan).
     */
    fun timelinePrompt(clipSeconds: Int, beats: List<String>): String {
        val dur = clipSeconds.coerceAtLeast(1)
        val lines = beats.map { it.trim() }.filter { it.isNotEmpty() }
        val sync = "Stay in perfect sync with @video1: every second of the $dur-second output " +
            "must mirror the same second of @video1 from start to finish, including the exact mouth and lip " +
            "movement in each frame."
        if (lines.isEmpty()) return sync
        val range = Regex("""^(\d+(?:\.\d+)?)\s*[-–]\s*(\d+(?:\.\d+)?)\s*s?\s*[:.-]?\s+(.+)$""")
        val parsed = lines.map { l -> range.find(l)?.let { m ->
            Triple(m.groupValues[1].toDouble(), m.groupValues[2].toDouble(), m.groupValues[3].trim())
        } }
        val body = if (parsed.all { it != null }) {
            parsed.filterNotNull().joinToString(" ") { (a, b, t) -> "[${fmtT(a)}s - ${fmtT(b)}s] $t." }
        } else {
            val n = lines.size
            lines.mapIndexed { i, raw ->
                val t = range.find(raw)?.groupValues?.get(3)?.trim() ?: raw
                val a = i * dur.toDouble() / n
                val b = (i + 1) * dur.toDouble() / n
                "[${fmtT(a)}s - ${fmtT(b)}s] $t."
            }.joinToString(" ")
        }
        return "Second-by-second motion timeline of @video1 (total ${dur}s): $body $sync"
    }

    /** Format angka detik tanpa locale (1 → "1", 1.666 → "1.7"). */
    private fun fmtT(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format(java.util.Locale.US, "%.1f", v)

    /**
     * Prompt Motion berkualitas (bahasa Inggris, deskripsi mekanis). Gerakan
     * badan, gerakan bibir/mulut & kamera SELALU dari @video1; identitas,
     * outfit dan (sesuai [location]) latar dikunci dari foto karakter/@video1.
     */
    fun motionDirective(imageTags: List<String>, location: Location = Location.VIDEO): String {
        val motion = "Replicate the exact body movement, gestures, pose changes, rhythm and timing of @video1, " +
            "including its camera movement, camera angle, framing and perspective, frame by frame."
        // Bukan hanya badan: bibir/mulut harus sama persis dengan referensi.
        val mouth = "Reproduce the mouth movement of @video1 exactly, frame by frame: the same opening and " +
            "closing of the mouth, the same lip shape and lip contact, the same jaw movement, the same visible " +
            "teeth and tongue, and the same articulation timing when speaking or singing, locked to the same " +
            "frames as in @video1. Add no extra mouth movement; when the mouth is closed or still in @video1, " +
            "keep it closed and still in exactly those frames. Transfer only the mouth movement — never change " +
            "the character's appearance."
        val quality = "Smooth, fluid and natural motion with realistic weight and physics, consistent details in every frame, " +
            "sharp focus, high detail, realistic textures, natural lighting with soft shadows, " +
            "stable shot, no flicker, no warping, no distortion, no extra limbs, no text or watermark."
        if (imageTags.isEmpty()) {
            return "$motion $mouth Keep the same subject, outfit, setting, background and lighting as @video1. $quality"
        }
        val subjects = imageTags.joinToString(" and ")
        val subjectLine = "The main character is exactly $subjects: keep the same appearance, hairstyle, outfit, colors, " +
            "accessories and body proportions as in $subjects throughout the whole clip."
        val place = when (location) {
            Location.VIDEO ->
                "Place the character inside the setting of @video1: use the same location, background, environment, " +
                    "props and lighting as @video1, so the character blends naturally into that scene with matching light, " +
                    "shadows and color grading."
            Location.IMAGE ->
                "Keep the location, background, environment and lighting exactly as shown in ${imageTags.first()}; " +
                    "do not use any scenery or background from @video1 — take only the movement and camera motion from @video1. " +
                    "The character moves naturally within the ${imageTags.first()} scene with consistent perspective and shadows."
        }
        return "Animate $subjects. $motion $mouth $subjectLine $place $quality"
    }

    /** Prompt cadangan paling aman bila Flow menolak prompt pengguna (dicoba otomatis 1x). */
    fun safePrompt(imageTags: List<String>, location: Location = Location.VIDEO): String {
        val base = if (imageTags.isEmpty()) "Follow the exact movement, timing and camera motion of @video1."
        else imageTags.joinToString(" and ") + " moves with the exact same movement, timing and camera motion as in @video1."
        val mouth = " The mouth and lips must match @video1 exactly in every frame: same opening and closing, " +
            "lip shape, jaw movement, visible teeth and tongue, and articulation timing, with no added mouth movement."
        val place = when {
            imageTags.isEmpty() -> ""
            location == Location.VIDEO -> " Use the background and setting of @video1."
            else -> " Keep the background and setting of ${imageTags.first()}."
        }
        return "$base$mouth$place Smooth natural motion, high detail, natural lighting."
    }
}
