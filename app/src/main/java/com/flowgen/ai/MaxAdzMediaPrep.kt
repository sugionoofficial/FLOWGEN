package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Media pendukung halaman MaxAdz: thumbnail hasil generate (kartu hasil +
 * petak riwayat) supaya tidak ada kotak hitam kosong sebelum video diputar.
 * Pemrosesan video/audio referensi tidak dipakai lagi — kiriman generate hanya
 * memakai parameter API MaxAdz (prompt, model, rasio, resolusi/kualitas, durasi,
 * foto referensi).
 */
internal object MaxAdzMediaPrep {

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
}
