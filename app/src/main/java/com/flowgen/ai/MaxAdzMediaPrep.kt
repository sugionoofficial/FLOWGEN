package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Persiapan media untuk MaxAdz Video:
 *
 * 1. [closestFrameSec] — video referensi TikTok/Facebook biasanya bergerak cepat.
 *    Frame acuan yang diambil di 20%/65% durasi sering jatuh di pergantian adegan,
 *    sehingga gerakan hasil generate tidak mengikuti video aslinya. Timestamp
 *    yang dipakai sekarang menyesuaikan durasi: di bawah 4 detik diambil di
 *    35%/80%, video pendek 5–15 detik di 30%/75%, video panjang 25%/70%.
 * 2. [ensureAudioTrack] — bila video referensi tidak ber-audio, rekaman audio
 *    referensi ([audioFile]) ditempelkan dulu supaya acuan suara tetap ikut
 *    terkirim lewat @video1 (MaxAdz menyusun ulang audio dari petunjuk prompt).
 * 3. [thumbFile] / [loadThumb] — thumbnail hasil generate (kartu hasil + petak
 *    riwayat) supaya tidak ada lagi kotak hitam kosong sebelum diputar.
 */
internal object MaxAdzMediaPrep {

    /** Timestamp (detik) frame acuan dalam durasi video. */
    fun closestFrameSec(durationMs: Double): List<Double> {
        val sec = (durationMs / 1000.0).takeIf { it.isFinite() && it > 0.3 } ?: 2.0
        val last = (sec - 0.1).coerceAtLeast(0.1)
        val (fa, fb) = when {
            sec < 4.0 -> 0.35 to 0.80
            sec <= 15.0 -> 0.30 to 0.75
            else -> 0.25 to 0.70
        }
        val a = (sec * fa).coerceIn(0.1, last).roundTenth()
        val b = (sec * fb).coerceIn(0.1, last).roundTenth()
        return if (b > a + 0.2) listOf(a, b) else listOf(a)
    }

    private fun Double.roundTenth(): Double = Math.round(this * 10) / 10.0

    /** Nilai angka pada [key]; 0 bila tidak ada (mis. KEY_DURATION jarang terisi). */
    private fun MediaFormat.getLongOrZero(key: String): Long =
        if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(0L) else 0L

    /** true bila berkas video punya trek audio (AAC/Opus/…). */
    fun hasAudio(file: File): Boolean = runCatching {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            (0 until ex.trackCount).any {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            }
        } finally {
            runCatching { ex.release() }
        }
    }.getOrDefault(false)

    /** Durasi berkas media (ms); 0 bila tidak terbaca. */
    fun durationMs(file: File): Long = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            runCatching { r.release() }
        }
    }.getOrDefault(0L)

    /**
     * Salin ulang video [video] + audio apa adanya (tanpa encode) → [out].
     * Dipakai untuk menempelkan audio referensi ke video referensi yang senyap
     * (mis. hasil unduhan Facebook tanpa trek suara).
     */
    fun withAudio(video: File, audio: File, out: File): Boolean = runCatching {
        out.delete()
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            vEx.setDataSource(video.absolutePath)
            val vTrack = (0 until vEx.trackCount).firstOrNull {
                vEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: error("trek video tidak ada")
            val vFormat = vEx.getTrackFormat(vTrack)
            vEx.selectTrack(vTrack)

            aEx.setDataSource(audio.absolutePath)
            val aTrack = (0 until aEx.trackCount).firstOrNull {
                aEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: return false
            val aFormat = aEx.getTrackFormat(aTrack)
            // MP4 hanya menerima trek audio yang kompatibel (AAC/Opus/AC3).
            val audioMime = aFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val supported = audioMime.contains("mp4a", true) || audioMime.contains("opus", true) ||
                audioMime.contains("ac3", true) || audioMime.contains("eac3", true)
            if (!supported) return false
            aEx.selectTrack(aTrack)

            val mx = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            runCatching {
                val rotation = MediaMetadataRetriever().let { r ->
                    try {
                        r.setDataSource(video.absolutePath)
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    } finally { runCatching { r.release() } }
                }
                if (rotation != 0) mx.setOrientationHint(rotation)
            }
            val outV = mx.addTrack(vFormat)
            val outA = mx.addTrack(aFormat)
            mx.start()
            started = true

            val buf = ByteBuffer.allocate(4 shl 20)
            val info = MediaCodec.BufferInfo()
            // Trek video disalin pertama (termasuk semua sampel); audio menyusul.
            var vBase = -1L
            while (true) {
                val size = vEx.readSampleData(buf, 0)
                if (size < 0) break
                val t = vEx.sampleTime
                if (vBase < 0) vBase = t
                info.set(
                    0, size, (t - vBase).coerceAtLeast(0L),
                    if ((vEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                )
                mx.writeSampleData(outV, buf, info)
                if (!vEx.advance()) break
            }
            // Audio dipotong sepanjang video agar hasil tidak "menggantung".
            val videoUs = vFormat.getLongOrZero(MediaFormat.KEY_DURATION).takeIf { it > 0 } ?: Long.MAX_VALUE
            var aBase = -1L
            while (true) {
                val size = aEx.readSampleData(buf, 0)
                if (size < 0) break
                val t = aEx.sampleTime
                if (aBase < 0) aBase = t
                if (aBase >= 0 && (t - aBase) > videoUs) break
                info.set(
                    0, size, (t - aBase).coerceAtLeast(0L),
                    if ((aEx.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                )
                mx.writeSampleData(outA, buf, info)
                if (!aEx.advance()) break
            }
            mx.stop()
            started = false
            true
        } finally {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { vEx.release() }
            runCatching { aEx.release() }
        }
    }.getOrElse {
        runCatching { out.delete() }
        false
    }

    /** Salin trek audio [video] apa adanya → [out] (.m4a). false = tidak ada audio kompatibel. */
    fun audioTrackFile(video: File, out: File): Boolean = runCatching {
        out.delete()
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            ex.setDataSource(video.absolutePath)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: return false
            val format = ex.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val mp4Friendly = mime.contains("mp4a", true) || mime.contains("opus", true) ||
                mime.contains("ac3", true) || mime.contains("eac3", true)
            if (!mp4Friendly) return false
            ex.selectTrack(track)
            val mx = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            val dst = mx.addTrack(format)
            mx.start()
            started = true
            val maxInput = runCatching { format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(256 * 1024)
            val buf = ByteBuffer.allocate(maxInput.coerceAtLeast(64 * 1024))
            val info = MediaCodec.BufferInfo()
            var base = -1L
            while (true) {
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                val t = ex.sampleTime
                if (base < 0) base = t
                info.set(0, size, (t - base).coerceAtLeast(0L), MediaCodec.BUFFER_FLAG_KEY_FRAME)
                mx.writeSampleData(dst, buf, info)
                if (!ex.advance()) break
            }
            mx.stop()
            started = false
            out.length() > 0
        } finally {
            runCatching { if (started) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { ex.release() }
        }
    }.getOrElse {
        runCatching { out.delete() }
        false
    }

    /** Unduh berkas media ke [out]; null bila gagal. */
    fun download(url: String, out: File, onProgress: (Float) -> Unit = {}): File? = runCatching {
        out.delete()
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
            )
            setRequestProperty("Referer", "https://maxadz.com/")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
            conn.inputStream.use { input ->
                FileOutputStream(out).use { o ->
                    val buf = ByteArray(256 * 1024)
                    var copied = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        o.write(buf, 0, n)
                        copied += n
                        if (total > 0) onProgress((copied.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            out.takeIf { it.length() > 0 }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    // ---- Thumbnail hasil generate ------------------------------------------
    private fun key(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun dir(context: Context): File = File(context.cacheDir, "maxadz_thumb").apply { mkdirs() }

    /** Berkas thumbnail tersimpan (JPEG) bila sudah pernah dibuat. */
    fun thumbFile(context: Context, url: String): File? {
        if (url.isBlank()) return null
        val f = File(dir(context), key(url) + ".jpg")
        return f.takeIf { it.isFile && it.length() > 0 }
    }

    /**
     * Ambil frame dari URL video langsung (MediaMetadataRetriever bisa membaca
     * https), simpan ke cache, lalu kembalikan bitmapnya. Dipakai kartu hasil
     * dan petak riwayat MaxAdz agar tidak tampil hitam kosong.
     */
    suspend fun loadThumb(context: Context, url: String, maxPx: Int = 480): Bitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (url.isBlank()) return@withContext null
            thumbFile(context, url)?.let { f ->
                android.graphics.BitmapFactory.decodeFile(f.absolutePath)?.let { return@withContext it }
            }
            val frame = grab(url) ?: return@withContext null
            val scaled = scale(frame, maxPx)
            runCatching { FileOutputStream(File(dir(context), key(url) + ".jpg")).use { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
            scaled
        }

    private fun grab(url: String): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            if (url.startsWith("http", ignoreCase = true)) {
                // Header browser: CDN MaxAdz menolak User-Agent bawaan Android.
                r.setDataSource(url, mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"))
            } else {
                r.setDataSource(url)
            }
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val atUs = (if (durMs in 1..9_999) durMs / 10 else 1_000L) * 1_000L
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480)
                } else r.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull() ?: runCatching { r.frameAtTime }.getOrNull()
        } finally {
            runCatching { r.release() }
        }
    }

    private fun scale(src: Bitmap, max: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= max && h <= max) return src
        val f = max.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(src, (w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1), true)
    }

    /** Nama berkas aman dari URL (dipakai saat mengunduh hasil). */
    fun safeName(url: String, fallbackExt: String): String {
        val clean = url.substringBefore('?')
        val ext = clean.substringAfterLast('.', "").lowercase()
            .takeIf { it in setOf("png", "jpg", "jpeg", "webp", "mp4", "m4v", "webm", "mov") } ?: fallbackExt
        return ext
    }
}
