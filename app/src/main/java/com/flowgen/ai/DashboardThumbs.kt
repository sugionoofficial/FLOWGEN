package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Thumbnail video contoh Dashboard: frame diambil langsung dari URL video
 * (MediaMetadataRetriever), diperkecil, lalu disimpan di cache memori + disk
 * sehingga hanya diambil sekali per video.
 */
object DashboardThumbs {
    private val memory = object : android.util.LruCache<String, ImageBitmap>(24) {}
    private val gate = Semaphore(2)

    fun cached(url: String): ImageBitmap? = if (url.isBlank()) null else memory.get(url)

    private fun key(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    suspend fun load(context: Context, url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        memory.get(url)?.let { return@withContext it }
        val dir = File(context.cacheDir, "dash_thumbs").apply { mkdirs() }
        val file = File(dir, key(url) + ".jpg")
        if (file.isFile && file.length() > 0) {
            BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()?.let { memory.put(url, it); return@withContext it }
        }
        gate.withPermit {
            val bmp = runCatching { grab(url) }.getOrNull() ?: return@withPermit null
            runCatching { FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) } }
            bmp.asImageBitmap().also { memory.put(url, it) }
        }
    }

    private fun grab(url: String): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            if (url.startsWith("http", ignoreCase = true)) r.setDataSource(url, HashMap()) else r.setDataSource(url)
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            // Hindari frame hitam di awal: ambil ±1 dtk (atau 10% durasi untuk video pendek).
            val atUs = (if (durMs in 1..9_999) durMs / 10 else 1000L) * 1000L
            val frame = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480)
                else r.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull() ?: r.frameAtTime ?: return null
            return scale(frame)
        } finally {
            runCatching { r.release() }
        }
    }

    private fun scale(src: Bitmap): Bitmap {
        val max = 480
        val w = src.width
        val h = src.height
        if (w <= max && h <= max) return src
        val f = max.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(src, (w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1), true)
    }
}
