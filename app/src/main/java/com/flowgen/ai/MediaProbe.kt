package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException

/**
 * Probe media bersama (dipakai Upscale & Character Sheet).
 * Dipindah dari mesin Edit Video saat tool itu dihapus (v0.5.104).
 */
internal data class EvClip(
    val id: Long,
    val uri: Uri,
    val name: String,
    val isImage: Boolean,
    val mime: String,
    /** Durasi sumber (video). Untuk foto = 0. */
    val durationMs: Long,
    /** Dimensi tampilan (sudah memperhitungkan rotasi). */
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val startMs: Long = 0L,
    val endMs: Long = durationMs,
    val speed: Float = 1f,
    /** 0f..3f — 1f = asli, 3f = 300%. */
    val volume: Float = 1f,
    val reverse: Boolean = false,
    /** Lama tampil foto. */
    val imageMs: Long = 3000L
) {
    /** Durasi klip di hasil akhir. */
    val outMs: Long get() = if (isImage) imageMs else ((endMs - startMs).coerceAtLeast(1L) / speed).toLong()
internal fun evDisplayName(context: Context, uri: Uri, fallback: String): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull() ?: fallback

/** Baca info klip (video / foto). Dipanggil di Dispatchers.IO. */
internal fun evProbeClip(context: Context, uri: Uri, isImage: Boolean): EvClip {
    val mime = context.contentResolver.getType(uri) ?: if (isImage) "image/jpeg" else "video/mp4"
    val name = evDisplayName(context, uri, if (isImage) "foto" else "video")
    val id = System.nanoTime()
    if (isImage) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var w = opts.outWidth; var h = opts.outHeight
        val orient = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        if (orient == ExifInterface.ORIENTATION_ROTATE_90 || orient == ExifInterface.ORIENTATION_ROTATE_270 ||
            orient == ExifInterface.ORIENTATION_TRANSPOSE || orient == ExifInterface.ORIENTATION_TRANSVERSE
        ) { val t = w; w = h; h = t }
        if (w <= 0 || h <= 0) error("Foto tidak dapat dibaca: $name")
        return EvClip(id, uri, name, true, mime, 0L, w, h, hasAudio = false)
    }
    val mmr = MediaMetadataRetriever()
    try {
        mmr.setDataSource(context, uri)
        val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val w0 = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val h0 = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val hasAudio = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        if (dur <= 0 || w0 <= 0 || h0 <= 0) error("Video tidak dapat dibaca: $name")
        val (w, h) = if (rot % 180 == 0) w0 to h0 else h0 to w0
        return EvClip(id, uri, name, false, mime, dur, w, h, hasAudio)
    } finally {
        runCatching { mmr.release() }
    }
}

/** Thumbnail kecil untuk kartu klip. */
internal fun evThumb(context: Context, clip: EvClip, maxDim: Int = 160): Bitmap? = runCatching {
    val raw: Bitmap? = if (clip.isImage) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(clip.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxDim && bounds.outHeight / (sample * 2) >= maxDim) sample *= 2
        context.contentResolver.openInputStream(clip.uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    } else {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, clip.uri)
            mmr.getFrameAtTime(clip.startMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } finally {
            runCatching { mmr.release() }
        }
    }
    raw?.let { b ->
        val s = maxDim.toFloat() / maxOf(b.width, b.height)
        if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
            .also { if (it !== b) b.recycle() } else b
    }
}.getOrNull()

/** Ukuran output (genap) dari rasio + sisi pendek. */
internal fun evIsCancel(e: Throwable): Boolean = e is CancellationException
