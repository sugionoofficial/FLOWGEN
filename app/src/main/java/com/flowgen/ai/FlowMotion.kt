package com.flowgen.ai

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.nio.ByteBuffer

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
        val durationMs: Long
    )

    private fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** Hapus file motion lama (> 2 hari) agar penyimpanan tidak menumpuk. */
    private fun cleanup(context: Context) {
        val limit = System.currentTimeMillis() - 2L * 24 * 3600 * 1000
        dir(context).listFiles()?.forEach { if (it.lastModified() < limit) it.delete() }
    }

    /**
     * Siapkan referensi gerakan: potongan [startMs]..[startMs]+[lengthMs] dari video
     * sumber, TANPA audio, + audio asli potongan yang sama (terpisah).
     * Potong lossless: awal klip mengikuti keyframe terdekat sebelum [startMs].
     * Dijalankan di thread latar (Dispatchers.IO).
     */
    fun prepare(context: Context, source: Uri, startMs: Long, lengthMs: Long, taskId: String): Prepared {
        cleanup(context)
        val id = taskId.filter { it.isLetterOrDigit() }.take(8).ifBlank { System.currentTimeMillis().toString().takeLast(8) }
        val startUs = startMs.coerceAtLeast(0L) * 1000L
        val lengthUs = lengthMs.coerceAtLeast(1000L) * 1000L
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, source, null)
            val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val videoTrack = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
            check(videoTrack >= 0) { "File referensi gerakan tidak memiliki trek video." }
            val audioTrack = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            val videoMime = formats[videoTrack].getString(MediaFormat.KEY_MIME).orEmpty()
            val webm = videoMime.contains("vp8") || videoMime.contains("vp9")
            val ext = if (webm) "webm" else "mp4"
            val videoName = "motion-$id.$ext"
            val videoOut = File(dir(context), videoName)
            val rotation = runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, source)
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                } finally { r.release() }
            }.getOrDefault(0)
            val (written, videoFirstUs) = copyTrack(
                extractor, videoTrack, formats[videoTrack], videoOut,
                if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                startUs, lengthUs, rotation
            )
            check(written > 0) { "Video referensi gerakan tidak dapat dibaca pada rentang yang dipilih." }
            var audioPath = ""
            if (audioTrack >= 0) {
                val audioOut = File(dir(context), "motion-$id-audio.m4a")
                val ok = runCatching {
                    // Audio mulai di waktu keyframe video yang sama agar tetap sinkron.
                    copyTrack(extractor, audioTrack, formats[audioTrack], audioOut, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                        videoFirstUs.coerceAtLeast(0L), lengthUs, 0).first > 0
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
            val uri = FileProvider.getUriForFile(context, AUTHORITY, videoOut)
            return Prepared(uri, videoName, audioPath, durationMs)
        } finally {
            runCatching { extractor.release() }
        }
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
        rotation: Int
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
     * Prompt Motion berkualitas (bahasa Inggris, netral kebijakan — tanpa kata
     * person/face/identity/voice/lip sync). Gerakan & kamera SELALU dari @video1;
     * lokasi/latar dari @video1 atau dari foto karakter sesuai [location].
     */
    fun motionDirective(imageTags: List<String>, location: Location = Location.VIDEO): String {
        val motion = "Replicate the exact body movement, gestures, pose changes, rhythm and timing of @video1, " +
            "including its camera movement, camera angle, framing and perspective, frame by frame."
        val quality = "Smooth, fluid and natural motion with realistic weight and physics, consistent details in every frame, " +
            "sharp focus, high detail, realistic textures, natural lighting with soft shadows, cinematic 4K quality, " +
            "stable shot, no flicker, no warping, no distortion, no extra limbs, no text or watermark."
        if (imageTags.isEmpty()) {
            return "$motion Keep the same subject, outfit, setting, background and lighting as @video1. $quality"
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
        return "Animate $subjects. $motion $subjectLine $place $quality"
    }

    /** Prompt cadangan paling aman bila Flow menolak prompt pengguna (dicoba otomatis 1x). */
    fun safePrompt(imageTags: List<String>, location: Location = Location.VIDEO): String {
        val base = if (imageTags.isEmpty()) "Follow the exact movement, timing and camera motion of @video1."
        else imageTags.joinToString(" and ") + " moves with the exact same movement, timing and camera motion as in @video1."
        val place = when {
            imageTags.isEmpty() -> ""
            location == Location.VIDEO -> " Use the background and setting of @video1."
            else -> " Keep the background and setting of ${imageTags.first()}."
        }
        return "$base$place Smooth natural motion, high detail, cinematic lighting."
    }
}
