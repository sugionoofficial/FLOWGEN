package com.flowgen.ai.arena

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.ceil

/**
 * Contact sheet hasil "bedah video": beberapa frame berurutan digabung menjadi
 * SATU gambar (kiri→kanan lalu atas→bawah) yang diberi nomor + timestamp.
 *
 * Kenapa satu gambar, bukan banyak? Edge function `arena-agent` menerima
 * maksimal 3 lampiran gambar, jadi 6 frame dikemas sebagai satu contact sheet —
 * model tetap melihat urutan dan waktu tiap frame, dan ukuran kiriman kecil.
 */
data class ArenaVideoSheet(
    val image: ArenaImage,
    val thumb: Bitmap,
    val frameCount: Int,
    val durationMs: Long
) {
    val durationLabel: String
        get() {
            val total = (durationMs / 1000L).coerceAtLeast(1L)
            val minutes = total / 60L
            val seconds = total % 60L
            return if (minutes > 0) "%d:%02d".format(minutes, seconds) else "$total dtk"
        }
}

/**
 * Ambil [frames] frame merata dari video (default 6), susun jadi contact sheet
 * JPEG ≤ 1024 px. Semua diproses di perangkat; video tidak diunggah, hanya
 * sheet-nya yang ikut satu permintaan agent.
 */
internal fun arenaVideoContactSheet(
    context: Context,
    uri: Uri,
    frames: Int = 6,
    cell: Int = 380,
    quality: Int = 80,
    maxSide: Int = 1024
): ArenaVideoSheet? = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val durationMs = retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        if (durationMs < 500L) return null

        val wanted = frames.coerceIn(3, 9)
        val samples = ArrayList<Pair<Long, Bitmap>>(wanted)
        for (index in 0 until wanted) {
            // Titik tengah tiap potongan waktu → frame mewakili fase gerakan.
            val at = (durationMs * (index + 0.5) / wanted).toLong().coerceIn(0L, durationMs - 1L)
            val frame = arenaFrameAt(retriever, at * 1_000L, cell) ?: continue
            samples.add(at to frame)
        }
        if (samples.size < 3) return null

        val columns = if (samples.size <= 4) 2 else 3
        val rows = ceil(samples.size / columns.toDouble()).toInt()
        val sheet = Bitmap.createBitmap(columns * cell, rows * cell, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.BLACK)

        val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 0, 0, 0) }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = cell * 0.105f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val src = Rect()
        val dst = Rect()
        samples.forEachIndexed { index, sample ->
            val (atMs, frame) = sample
            val column = index % columns
            val row = index / columns
            src.set(0, 0, frame.width, frame.height)
            dst.set(column * cell, row * cell, column * cell + cell, row * cell + cell)
            canvas.drawBitmap(frame, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            val label = "%d · %.1fs".format(index + 1, atMs / 1000.0)
            canvas.drawRect(
                dst.left.toFloat(),
                dst.top.toFloat(),
                dst.left + cell * 0.46f,
                dst.top + cell * 0.17f,
                badge
            )
            canvas.drawText(label, dst.left + cell * 0.045f, dst.top + cell * 0.13f, labelPaint)
        }

        val scaled = arenaScaleDown(sheet, maxSide)
        val buffer = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, buffer)
        val base64 = Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP)
        if (base64.length > 1_600_000) return null

        ArenaVideoSheet(
            image = ArenaImage(mime = "image/jpeg", base64 = base64),
            thumb = arenaScaleDown(sheet, 320),
            frameCount = samples.size,
            durationMs = durationMs
        )
    } finally {
        runCatching { retriever.release() }
    }
}.getOrNull()

private fun arenaFrameAt(retriever: MediaMetadataRetriever, atUs: Long, size: Int): Bitmap? = runCatching {
    if (android.os.Build.VERSION.SDK_INT >= 27) {
        retriever.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size)
    } else {
        retriever.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?.let { arenaScaleDown(it, size) }
    }
}.getOrNull()
