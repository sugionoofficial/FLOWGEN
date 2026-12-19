package com.flowgen.ai

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** Satu segmen ekspor: rentang sumber + efek video khusus segmen itu. */
internal data class ExportSegment(val range: ClipRange, val videoEffects: List<Effect>)

/**
 * Ekspor beberapa segmen (hasil jump-cut / reframe) menjadi satu MP4 utuh
 * memakai Composition Media3. Durasi hasil diverifikasi terhadap total rentang
 * sebelum file diserahkan, mengikuti pola [trimVideoAccurate].
 */
internal suspend fun exportClipSegmentsAccurate(
    context: Context,
    uri: Uri,
    segments: List<ExportSegment>,
    onProgress: (Float) -> Unit = {}
): Pair<File, String> = withContext(Dispatchers.IO) {
    require(segments.isNotEmpty()) { "Tidak ada segmen untuk diekspor." }
    segments.forEach {
        require(it.range.startMs >= 0L && it.range.endMs > it.range.startMs) { "Rentang segmen ekspor tidak valid." }
    }
    val requestedDurationMs = segments.sumOf { it.range.durationMs }
    val out = File(context.cacheDir, "flowgen_clip_${System.nanoTime()}.mp4")
    out.delete()

    val items = segments.map { seg ->
        val item = MediaItem.Builder().setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(seg.range.startMs)
                    .setEndPositionMs(seg.range.endMs)
                    .build()
            ).build()
        EditedMediaItem.Builder(item)
            .setEffects(Effects(emptyList(), seg.videoEffects))
            .build()
    }
    val sequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO))
        .apply { items.forEach { addItem(it) } }
        .build()
    val composition = Composition.Builder(listOf(sequence)).build()

    try {
        withContext(Dispatchers.Main) {
            coroutineScope {
                var transformer: Transformer? = null
                val poll = launch {
                    val holder = ProgressHolder()
                    while (true) {
                        delay(300)
                        val active = transformer ?: continue
                        if (active.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress.coerceIn(0, 100) / 100f)
                        }
                    }
                }
                try {
                    suspendCancellableCoroutine<Unit> { cont ->
                        val t = Transformer.Builder(context.applicationContext)
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .addListener(object : Transformer.Listener {
                                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                    if (cont.isActive) cont.resume(Unit)
                                }

                                override fun onError(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                    exportException: ExportException
                                ) {
                                    if (cont.isActive) cont.resumeWithException(
                                        IllegalStateException(
                                            "Ekspor klip gagal (${exportException.errorCodeName})",
                                            exportException
                                        )
                                    )
                                }
                            })
                            .build()
                        transformer = t
                        cont.invokeOnCancellation {
                            Handler(Looper.getMainLooper()).post { runCatching { t.cancel() } }
                        }
                        t.start(composition, out.absolutePath)
                    }
                } finally {
                    poll.cancel()
                }
            }
        }
        check(out.isFile && out.length() > 0L) { "File potongan kosong." }
        val actualDurationMs = MediaMetadataRetriever().run {
            try {
                setDataSource(out.absolutePath)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                release()
            }
        }
        check(actualDurationMs > 0L && abs(actualDurationMs - requestedDurationMs) <= 700L) {
            "Durasi hasil ($actualDurationMs ms) tidak sesuai total rentang ($requestedDurationMs ms)."
        }
        onProgress(1f)
        out to "mp4"
    } catch (e: Throwable) {
        out.delete()
        throw e
    }
}
