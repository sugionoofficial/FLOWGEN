package com.flowgen.ai.arena

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Foto referensi untuk agent (character sheet / moodboard).
 *
 * Gambar diperkecil ke sisi terpanjang [maxSide] px dan dikompres JPEG sebelum
 * diubah ke base64, supaya satu foto tetap jauh di bawah batas 1,5 MB yang
 * diterima edge function. Tidak ada file yang ditulis ke disk.
 */
internal fun loadArenaImage(
    context: Context,
    uri: Uri,
    maxSide: Int = 1024,
    quality: Int = 80
): ArenaImage? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val scaled = arenaScaleDown(decoded, maxSide)
        val buffer = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, buffer)
        val base64 = Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP)
        if (base64.length > 1_600_000) return null
        ArenaImage(mime = "image/jpeg", base64 = base64)
    }.getOrNull()
}

/** Thumbnail kecil untuk pratinjau di formulir (bukan untuk dikirim). */
internal fun arenaThumbnail(context: Context, uri: Uri, size: Int = 160): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }?.let { arenaScaleDown(it, size) }
    }.getOrNull()
}

/** Perkecil bitmap ke sisi terpanjang [maxSide] (dipakai juga oleh contact sheet video). */
internal fun arenaScaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
    val longest = maxOf(bitmap.width, bitmap.height)
    if (longest <= maxSide) return bitmap
    val ratio = maxSide.toFloat() / longest
    val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
    val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, width, height, true)
}
