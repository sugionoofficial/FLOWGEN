package com.flowgen.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Spannable
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/* ------------------------------------------------------------------ */
/*  Model                                                              */
/* ------------------------------------------------------------------ */

internal enum class EvFilter(val label: String) {
    NORMAL("Normal"), BW("Hitam Putih"), SEPIA("Sepia"), VINTAGE("Vintage"), WARM("Hangat"),
    COOL("Dingin"), VIVID("Vivid"), DRAMATIC("Dramatis"), FADED("Pudar"), INVERT("Negatif")
}

internal enum class EvRatio(val label: String, val value: Float) {
    ORIGINAL("Asli", 0f), R16_9("16:9", 16f / 9f), R9_16("9:16", 9f / 16f), R1_1("1:1", 1f), R4_5("4:5", 4f / 5f)
}

internal enum class EvTextPos(val label: String, val y: Float) { TOP("Atas", 0.82f), CENTER("Tengah", 0f), BOTTOM("Bawah", -0.82f) }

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
}

internal data class EvSettings(
    val filter: EvFilter = EvFilter.NORMAL,
    /** -0.5..0.5 */
    val brightness: Float = 0f,
    /** -0.5..0.5 */
    val contrast: Float = 0f,
    /** -60..60 */
    val saturation: Float = 0f,
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val ratio: EvRatio = EvRatio.ORIGINAL,
    val crop: Boolean = false,
    val shortSide: Int = 1080,
    val fadeIn: Boolean = false,
    val fadeOut: Boolean = false,
    val text: String = "",
    val textPos: EvTextPos = EvTextPos.BOTTOM,
    val masterVolume: Float = 1f,
    val musicUri: Uri? = null,
    val musicName: String = "",
    val musicVolume: Float = 0.6f
)

/* ------------------------------------------------------------------ */
/*  Probe                                                              */
/* ------------------------------------------------------------------ */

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
internal fun evOutputSize(clips: List<EvClip>, s: EvSettings): Pair<Int, Int> {
    val first = clips.firstOrNull()
    val ratio = if (s.ratio == EvRatio.ORIGINAL) {
        val r = if (first != null && first.width > 0 && first.height > 0) first.width.toFloat() / first.height else 16f / 9f
        if (s.rotation % 180 != 0) 1f / r else r
    } else s.ratio.value
    val short = s.shortSide
    val (w, h) = if (ratio >= 1f) (short * ratio).roundToInt() to short else short to (short / ratio).roundToInt()
    return (w / 2 * 2).coerceAtLeast(2) to (h / 2 * 2).coerceAtLeast(2)
}

/* ------------------------------------------------------------------ */
/*  Efek kustom                                                        */
/* ------------------------------------------------------------------ */

/** Matriks warna statis 4x4 (column-major). */
private class EvColorMatrix(private val m: FloatArray) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray = m
}

/** Fade dari / ke hitam berdasarkan waktu output. */
private class EvFadeMatrix(private val fadeInUs: Long, private val fadeOutUs: Long, private val totalUs: Long) : RgbMatrix {
    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        var f = 1f
        if (fadeInUs > 0 && presentationTimeUs < fadeInUs) f *= presentationTimeUs.toFloat() / fadeInUs
        if (fadeOutUs > 0 && totalUs > 0 && presentationTimeUs > totalUs - fadeOutUs) {
            f *= (totalUs - presentationTimeUs).coerceAtLeast(0L).toFloat() / fadeOutUs
        }
        f = f.coerceIn(0f, 1f)
        return floatArrayOf(f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, f, 0f, 0f, 0f, 0f, 1f)
    }
}

/**
 * Penguat volume (hingga 300%, dengan clipping aman) + fade in/out audio.
 * Mendukung PCM 16-bit & float.
 */
internal class EvGainProcessor(
    private val gain: Float,
    private val fadeInUs: Long = 0L,
    private val fadeOutUs: Long = 0L,
    private val totalUs: Long = 0L
) : BaseAudioProcessor() {
    private var framesDone = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val fmt = inputAudioFormat
        val out = replaceOutputBuffer(remaining)
        val isFloat = fmt.encoding == C.ENCODING_PCM_FLOAT
        val ch = fmt.channelCount.coerceAtLeast(1)
        val bpf = fmt.bytesPerFrame.coerceAtLeast(1)
        val sr = fmt.sampleRate.coerceAtLeast(1)
        val frames = remaining / bpf
        for (f in 0 until frames) {
            val tUs = (framesDone + f) * 1_000_000L / sr
            var g = gain
            if (fadeInUs > 0 && tUs < fadeInUs) g *= tUs.toFloat() / fadeInUs
            if (fadeOutUs > 0 && totalUs > 0 && tUs > totalUs - fadeOutUs) {
                g *= (totalUs - tUs).coerceAtLeast(0L).toFloat() / fadeOutUs
            }
            for (c in 0 until ch) {
                if (isFloat) {
                    out.putFloat((inputBuffer.getFloat() * g).coerceIn(-1f, 1f))
                } else {
                    out.putShort((inputBuffer.getShort() * g).roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
        }
        while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        framesDone += frames
        out.flip()
    }

    override fun onReset() {
        framesDone = 0L
    }
}

private class EvConstSpeed(private val speed: Float) : SpeedProvider {
    override fun getSpeed(timeUs: Long): Float = speed
    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
}

private val SEPIA = floatArrayOf(
    0.393f, 0.349f, 0.272f, 0f,
    0.769f, 0.686f, 0.534f, 0f,
    0.189f, 0.168f, 0.131f, 0f,
    0f, 0f, 0f, 1f
)

/** Campur matriks sepia dengan identitas (amount 0..1). */
private fun sepiaBlend(amount: Float): FloatArray {
    val id = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
    return FloatArray(16) { i -> id[i] + (SEPIA[i] - id[i]) * amount }
}

private fun filterEffects(f: EvFilter): List<Effect> = when (f) {
    EvFilter.NORMAL -> emptyList()
    EvFilter.BW -> listOf(RgbFilter.createGrayscaleFilter())
    EvFilter.INVERT -> listOf(RgbFilter.createInvertedFilter())
    EvFilter.SEPIA -> listOf(EvColorMatrix(SEPIA))
    EvFilter.VINTAGE -> listOf(
        EvColorMatrix(sepiaBlend(0.55f)),
        Contrast(-0.12f),
        RgbAdjustment.Builder().setRedScale(1.05f).setGreenScale(1.0f).setBlueScale(0.9f).build()
    )
    EvFilter.WARM -> listOf(RgbAdjustment.Builder().setRedScale(1.12f).setGreenScale(1.03f).setBlueScale(0.86f).build())
    EvFilter.COOL -> listOf(RgbAdjustment.Builder().setRedScale(0.88f).setGreenScale(1.0f).setBlueScale(1.15f).build())
    EvFilter.VIVID -> listOf(HslAdjustment.Builder().adjustSaturation(40f).build(), Contrast(0.12f))
    EvFilter.DRAMATIC -> listOf(HslAdjustment.Builder().adjustSaturation(-35f).build(), Contrast(0.35f))
    EvFilter.FADED -> listOf(Contrast(-0.25f), HslAdjustment.Builder().adjustSaturation(-25f).build(), Brightness(0.05f))
}

/* ------------------------------------------------------------------ */
/*  Export                                                             */
/* ------------------------------------------------------------------ */

internal class EvExportResult(val file: File, val width: Int, val height: Int, val durationMs: Long)

/**
 * Gabungkan semua klip + efek → MP4 (H.264/AAC).
 * [onProgress] (tahap, 0f..1f) dipanggil di thread utama.
 */
internal suspend fun evExport(
    context: Context,
    clipsIn: List<EvClip>,
    s: EvSettings,
    onProgress: (String, Float) -> Unit
): EvExportResult {
    require(clipsIn.isNotEmpty()) { "Tambahkan minimal satu klip." }
    val app = context.applicationContext
    val work = File(app.cacheDir, "edit_video").apply { mkdirs() }
    work.listFiles()?.forEach { runCatching { it.delete() } }

    // 1) Putar mundur — klip yang diminta dibalik dulu (video + audio).
    val reverseCount = clipsIn.count { it.reverse && !it.isImage }
    var done = 0
    val clips = clipsIn.map { c ->
        if (!c.reverse || c.isImage) return@map c
        val idx = ++done
        val out = File(work, "rev_${c.id}.mp4")
        withContext(Dispatchers.Main) { onProgress("Memutar mundur klip $idx/$reverseCount…", 0f) }
        val hasAudio = withContext(Dispatchers.IO) {
            val job = coroutineContext[Job]
            VideoReverser.reverse(app, c.uri, c.startMs, c.endMs, out, { job?.isActive == false }) { p ->
                Handler(Looper.getMainLooper()).post { onProgress("Memutar mundur klip $idx/$reverseCount…", p) }
            }
        }
        val dur = withContext(Dispatchers.IO) {
            val mmr = MediaMetadataRetriever()
            try {
                mmr.setDataSource(out.absolutePath)
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally { runCatching { mmr.release() } }
        } ?: (c.endMs - c.startMs)
        c.copy(uri = Uri.fromFile(out), durationMs = dur, startMs = 0L, endMs = dur, hasAudio = hasAudio, reverse = false)
    }

    // 2) Komposisi Media3.
    val (outW, outH) = evOutputSize(clipsIn, s)
    val totalMs = clips.sumOf { it.outMs }
    val totalUs = totalMs * 1000L
    val fadeUs = minOf(1_000_000L, totalUs / 4)
    val layout = if (s.crop) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT

    val globalVideo = ArrayList<Effect>()
    if (s.rotation % 360 != 0 || s.flipH || s.flipV) {
        globalVideo += ScaleAndRotateTransformation.Builder()
            .setScale(if (s.flipH) -1f else 1f, if (s.flipV) -1f else 1f)
            .setRotationDegrees((360 - s.rotation % 360) % 360f) // searah jarum jam
            .build()
    }
    globalVideo += Presentation.createForWidthAndHeight(outW, outH, layout)
    globalVideo += filterEffects(s.filter)
    if (s.brightness != 0f) globalVideo += Brightness(s.brightness.coerceIn(-1f, 1f))
    if (s.contrast != 0f) globalVideo += Contrast(s.contrast.coerceIn(-1f, 1f))
    if (s.saturation != 0f) globalVideo += HslAdjustment.Builder().adjustSaturation(s.saturation.coerceIn(-100f, 100f)).build()

    val items = clips.map { c ->
        val mi = if (c.isImage) {
            MediaItem.Builder().setUri(c.uri).setMimeType(c.mime).setImageDurationMs(c.imageMs).build()
        } else {
            MediaItem.Builder().setUri(c.uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(c.startMs.coerceAtLeast(0L))
                        .setEndPositionMs(c.endMs.coerceAtMost(c.durationMs))
                        .build()
                ).build()
        }
        val audio = if (!c.isImage && c.volume != 1f) listOf<AudioProcessor>(EvGainProcessor(c.volume)) else emptyList()
        val b = EditedMediaItem.Builder(mi).setEffects(Effects(audio, globalVideo.toList()))
        if (c.isImage) b.setFrameRate(30)
        else {
            if (c.speed != 1f) b.setSpeed(EvConstSpeed(c.speed))
            b.setFrameRate(60)
        }
        b.build()
    }

    val sequences = ArrayList<EditedMediaItemSequence>()
    sequences += EditedMediaItemSequence.withAudioAndVideoFrom(items)
    s.musicUri?.let { mu ->
        val music = EditedMediaItem.Builder(MediaItem.fromUri(mu))
            .setEffects(Effects(listOf<AudioProcessor>(EvGainProcessor(s.musicVolume)), emptyList()))
            .build()
        sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(music).setIsLooping(true).build()
    }

    val compVideo = ArrayList<Effect>()
    if (s.text.isNotBlank()) {
        val px = (minOf(outW, outH) * 0.065f).roundToInt().coerceAtLeast(18)
        val span = SpannableString(" ${s.text.trim()} ").apply {
            setSpan(AbsoluteSizeSpan(px), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(android.graphics.Color.WHITE), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val settings = StaticOverlaySettings.Builder().setBackgroundFrameAnchor(0f, s.textPos.y).build()
        compVideo += OverlayEffect(listOf<TextureOverlay>(TextOverlay.createStaticTextOverlay(span, settings)))
    }
    if (s.fadeIn || s.fadeOut) {
        compVideo += EvFadeMatrix(if (s.fadeIn) fadeUs else 0L, if (s.fadeOut) fadeUs else 0L, totalUs)
    }
    val compAudio = ArrayList<AudioProcessor>()
    if (s.masterVolume != 1f || s.fadeIn || s.fadeOut) {
        compAudio += EvGainProcessor(s.masterVolume, if (s.fadeIn) fadeUs else 0L, if (s.fadeOut) fadeUs else 0L, totalUs)
    }

    val composition = Composition.Builder(sequences)
        .setEffects(Effects(compAudio, compVideo))
        .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        .build()

    val outFile = File(work, "edit_${System.currentTimeMillis()}.mp4")
    outFile.delete()

    withContext(Dispatchers.Main) {
        onProgress("Menggabungkan & menerapkan efek…", 0f)
        coroutineScope {
            var transformer: Transformer? = null
            val poll = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(300)
                    val t = transformer ?: continue
                    if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress("Menggabungkan & menerapkan efek…", holder.progress / 100f)
                    }
                }
            }
            try {
                suspendCancellableCoroutine<Unit> { cont ->
                    val t = Transformer.Builder(app)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(
                                    IllegalStateException(
                                        "Gagal memproses video (${exportException.errorCodeName}): ${exportException.message ?: ""}".trim(),
                                        exportException
                                    )
                                )
                            }
                        })
                        .build()
                    transformer = t
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { runCatching { t.cancel() } } }
                    t.start(composition, outFile.absolutePath)
                }
            } finally {
                poll.cancel()
            }
        }
    }
    if (!outFile.exists() || outFile.length() <= 0L) throw IllegalStateException("File hasil kosong.")
    return EvExportResult(outFile, outW, outH, totalMs)
}

internal fun evIsCancel(e: Throwable): Boolean = e is CancellationException
