package com.flowgen.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class UpTarget(val label: String, val longSide: Int) {
    K1("1K", 1920), K2("2K", 2560), K4("4K", 3840)
}

/** Ukuran output (genap) dengan sisi panjang = target, rasio dipertahankan. */
internal fun upTargetSize(w: Int, h: Int, t: UpTarget): Pair<Int, Int> {
    val long = max(w, h).coerceAtLeast(1)
    val k = t.longSide.toFloat() / long
    return ((w * k).roundToInt() / 2 * 2).coerceAtLeast(2) to ((h * k).roundToInt() / 2 * 2).coerceAtLeast(2)
}

internal class UpPhotoResult(
    val file: File,
    val mime: String,
    val width: Int,
    val height: Int,
    val preview: Bitmap,
    val cropBefore: Bitmap?,
    val cropAfter: Bitmap?,
    val usedAi: Boolean,
    val note: String
)

internal class UpVideoResult(val file: File, val width: Int, val height: Int)

/* ------------------------------------------------------------------ */
/*  AI (Real-ESRGAN realesr-general-x4v3, ONNX Runtime)                */
/* ------------------------------------------------------------------ */

internal object UpscaleAi {
    private const val MODEL = "upscale/realesr-general-x4v3.onnx"
    private var session: OrtSession? = null
    private var inputName: String = "input"

    @Synchronized
    fun session(context: Context): OrtSession {
        session?.let { return it }
        val env = OrtEnvironment.getEnvironment()
        val bytes = context.assets.open(MODEL).use { it.readBytes() }
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))
        }
        val s = env.createSession(bytes, opts)
        inputName = s.inputNames.firstOrNull() ?: "input"
        session = s
        return s
    }

    /**
     * Upscale x4 per-tile lalu digambar langsung ke kanvas output [outW]x[outH]
     * (tanpa menyimpan seluruh hasil x4 di memori).
     */
    fun upscaleInto(
        context: Context,
        src: Bitmap,
        outW: Int,
        outH: Int,
        cancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): Bitmap {
        val s = session(context)
        val env = OrtEnvironment.getEnvironment()
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val w = src.width
        val h = src.height
        val sx = outW / (w * 4f)
        val sy = outH / (h * 4f)
        val tile = 192
        val pad = 16
        val tilesX = ceil(w / tile.toFloat()).toInt()
        val tilesY = ceil(h / tile.toFloat()).toInt()
        val total = tilesX * tilesY
        var done = 0
        for (ty in 0 until tilesY) {
            for (tx in 0 until tilesX) {
                if (cancelled()) throw CancellationException("Dibatalkan")
                val x0 = tx * tile
                val y0 = ty * tile
                val x1 = min(w, x0 + tile)
                val y1 = min(h, y0 + tile)
                val px0 = max(0, x0 - pad)
                val py0 = max(0, y0 - pad)
                val px1 = min(w, x1 + pad)
                val py1 = min(h, y1 + pad)
                val pw = px1 - px0
                val ph = py1 - py0
                val n = pw * ph
                val px = IntArray(n)
                src.getPixels(px, 0, pw, px0, py0, pw, ph)
                val inArr = FloatArray(3 * n)
                for (i in 0 until n) {
                    val c = px[i]
                    inArr[i] = ((c shr 16) and 0xFF) / 255f
                    inArr[n + i] = ((c shr 8) and 0xFF) / 255f
                    inArr[2 * n + i] = (c and 0xFF) / 255f
                }
                val ow = pw * 4
                val oh = ph * 4
                val cx0 = (x0 - px0) * 4
                val cy0 = (y0 - py0) * 4
                val cw = (x1 - x0) * 4
                val ch = (y1 - y0) * 4
                val core = IntArray(cw * ch)
                OnnxTensor.createTensor(env, FloatBuffer.wrap(inArr), longArrayOf(1, 3, ph.toLong(), pw.toLong())).use { t ->
                    s.run(mapOf(inputName to t)).use { r ->
                        val fb = (r.get(0) as OnnxTensor).floatBuffer
                        val o = FloatArray(fb.remaining())
                        fb.get(o)
                        val plane = ow * oh
                        for (yy in 0 until ch) {
                            val row = (cy0 + yy) * ow + cx0
                            val dstRow = yy * cw
                            for (xx in 0 until cw) {
                                val idx = row + xx
                                val rr = (o[idx] * 255f + 0.5f).toInt().coerceIn(0, 255)
                                val gg = (o[plane + idx] * 255f + 0.5f).toInt().coerceIn(0, 255)
                                val bb = (o[2 * plane + idx] * 255f + 0.5f).toInt().coerceIn(0, 255)
                                core[dstRow + xx] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                            }
                        }
                    }
                }
                val tb = Bitmap.createBitmap(core, cw, ch, Bitmap.Config.ARGB_8888)
                canvas.drawBitmap(tb, null, RectF(x0 * 4 * sx, y0 * 4 * sy, x1 * 4 * sx, y1 * 4 * sy), paint)
                tb.recycle()
                done++
                onProgress(done.toFloat() / total)
            }
        }
        return out
    }
}

/* ------------------------------------------------------------------ */
/*  Foto                                                               */
/* ------------------------------------------------------------------ */

/** Decode foto (orientasi EXIF diterapkan) dengan sisi panjang ≤ [maxLong]. */
private fun upDecode(context: Context, uri: Uri, maxLong: Int): Bitmap {
    val bmp: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val long = max(w, h)
            if (long > maxLong) {
                val k = maxLong.toFloat() / long
                dec.setTargetSize((w * k).roundToInt().coerceAtLeast(1), (h * k).roundToInt().coerceAtLeast(1))
            }
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxLong) sample *= 2
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Foto tidak dapat dibaca.")
        val orient = runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
        }
        if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }
    val soft = if (bmp.config != Bitmap.Config.ARGB_8888) bmp.copy(Bitmap.Config.ARGB_8888, false).also { bmp.recycle() } else bmp
    val long = max(soft.width, soft.height)
    if (long <= maxLong) return soft
    val k = maxLong.toFloat() / long
    return Bitmap.createScaledBitmap(soft, (soft.width * k).roundToInt().coerceAtLeast(1), (soft.height * k).roundToInt().coerceAtLeast(1), true)
        .also { if (it !== soft) soft.recycle() }
}

/** Ukuran input AI: ±1/4 target (sedikit supersampling), dibatasi 0,8 MP agar cepat. */
private fun upAiInputSize(srcW: Int, srcH: Int, outW: Int): Pair<Int, Int> {
    var k = (outW / 4f * 1.25f) / srcW
    k = min(k, 1f)
    val budget = 800_000f
    if (srcW * k * srcH * k > budget) k = sqrt(budget / (srcW.toFloat() * srcH))
    return (srcW * k).roundToInt().coerceAtLeast(16) to (srcH * k).roundToInt().coerceAtLeast(16)
}

/** Penajaman ringan (unsharp 4-tetangga), diproses baris demi baris. */
private fun upSharpen(b: Bitmap, amount: Float) {
    val w = b.width
    val h = b.height
    if (w < 3 || h < 3) return
    var prev = IntArray(w)
    var cur = IntArray(w)
    var next = IntArray(w)
    val out = IntArray(w)
    b.getPixels(cur, 0, w, 0, 0, w, 1)
    System.arraycopy(cur, 0, prev, 0, w)
    for (y in 0 until h) {
        if (y + 1 < h) b.getPixels(next, 0, w, 0, y + 1, w, 1) else System.arraycopy(cur, 0, next, 0, w)
        for (x in 0 until w) {
            val c = cur[x]
            val l = cur[if (x > 0) x - 1 else x]
            val r = cur[if (x < w - 1) x + 1 else x]
            val u = prev[x]
            val d = next[x]
            fun ch(shift: Int): Int {
                val cc = (c shr shift) and 0xFF
                val lap = 4 * cc - ((l shr shift) and 0xFF) - ((r shr shift) and 0xFF) - ((u shr shift) and 0xFF) - ((d shr shift) and 0xFF)
                return (cc + lap * amount / 4f).roundToInt().coerceIn(0, 255)
            }
            out[x] = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        b.setPixels(out, 0, w, 0, y, w, 1)
        val t = prev; prev = cur; cur = next; next = t
    }
}

/** Upscale non-AI: bilinear bertahap 2x + penajaman. */
private fun upStandard(src: Bitmap, outW: Int, outH: Int): Bitmap {
    var cur = src
    while (cur.width * 2 < outW && cur.height * 2 < outH) {
        val n = Bitmap.createScaledBitmap(cur, cur.width * 2, cur.height * 2, true)
        if (cur !== src) cur.recycle()
        cur = n
    }
    val res = Bitmap.createScaledBitmap(cur, outW, outH, true)
    if (cur !== src && cur !== res) cur.recycle()
    val mutable = if (res.isMutable) res else res.copy(Bitmap.Config.ARGB_8888, true).also { if (it !== res) res.recycle() }
    upSharpen(mutable, 0.6f)
    return mutable
}

private fun upScaledPreview(b: Bitmap, maxDim: Int): Bitmap {
    val k = maxDim.toFloat() / max(b.width, b.height)
    if (k >= 1f) return b.copy(Bitmap.Config.ARGB_8888, false)
    return Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true)
}

/**
 * Upscale foto ke target. Dipanggil di Dispatchers.Default/IO.
 * @param useAi true = Real-ESRGAN (lebih tajam, lebih lama), false = cepat.
 */
internal fun upscalePhoto(
    context: Context,
    uri: Uri,
    srcW: Int,
    srcH: Int,
    target: UpTarget,
    useAi: Boolean,
    png: Boolean,
    cancelled: () -> Boolean,
    onProgress: (String, Float) -> Unit
): UpPhotoResult {
    val (outW, outH) = upTargetSize(srcW, srcH, target)
    var usedAi = false
    var note = ""
    onProgress("Membaca foto…", 0f)
    val result: Bitmap = if (useAi) {
        try {
            val (aw, ah) = upAiInputSize(srcW, srcH, outW)
            val decoded = upDecode(context, uri, max(aw, ah))
            val aiIn = if (decoded.width == aw && decoded.height == ah) decoded
            else Bitmap.createScaledBitmap(decoded, aw, ah, true).also { if (it !== decoded) decoded.recycle() }
            onProgress("Memuat model AI…", 0f)
            UpscaleAi.session(context)
            val r = UpscaleAi.upscaleInto(context, aiIn, outW, outH, cancelled) { onProgress("AI upscale (Real-ESRGAN)…", it) }
            aiIn.recycle()
            usedAi = true
            r
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            note = "AI tidak tersedia di perangkat ini (${e.javaClass.simpleName}); memakai mode cepat."
            val src = upDecode(context, uri, min(max(srcW, srcH), target.longSide))
            onProgress("Upscale cepat…", 0.5f)
            upStandard(src, outW, outH).also { if (it !== src) src.recycle() }
        }
    } else {
        val src = upDecode(context, uri, min(max(srcW, srcH), target.longSide))
        onProgress("Upscale cepat…", 0.5f)
        upStandard(src, outW, outH).also { if (it !== src) src.recycle() }
    }
    if (cancelled()) throw CancellationException("Dibatalkan")

    // Potongan detail 100% (sebelum vs sesudah) dari tengah gambar.
    var before: Bitmap? = null
    var after: Bitmap? = null
    runCatching {
        val crop = min(320, min(outW, outH))
        val cx = (outW - crop) / 2
        val cy = (outH - crop) / 2
        after = Bitmap.createBitmap(result, cx, cy, crop, crop)
        val srcBmp = upDecode(context, uri, max(srcW, srcH).coerceAtMost(4096))
        val kk = srcBmp.width.toFloat() / outW
        val sr = Rect((cx * kk).toInt(), (cy * kk).toInt(), ((cx + crop) * kk).toInt().coerceAtLeast((cx * kk).toInt() + 1), ((cy + crop) * kk).toInt().coerceAtLeast((cy * kk).toInt() + 1))
        val b = Bitmap.createBitmap(crop, crop, Bitmap.Config.ARGB_8888)
        Canvas(b).drawBitmap(srcBmp, sr, Rect(0, 0, crop, crop), Paint(Paint.FILTER_BITMAP_FLAG))
        srcBmp.recycle()
        before = b
    }

    onProgress("Menyimpan…", 1f)
    val dir = File(context.cacheDir, "upscale").apply { mkdirs() }
    dir.listFiles()?.forEach { runCatching { it.delete() } }
    val file = File(dir, "upscale_${System.currentTimeMillis()}." + if (png) "png" else "jpg")
    FileOutputStream(file).use { fo ->
        result.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, if (png) 100 else 95, fo)
    }
    val preview = upScaledPreview(result, 1280)
    result.recycle()
    return UpPhotoResult(file, if (png) "image/png" else "image/jpeg", outW, outH, preview, before, after, usedAi, note)
}

/* ------------------------------------------------------------------ */
/*  Video (GPU: scaling + penajaman adaptif ala CAS)                   */
/* ------------------------------------------------------------------ */

private const val UP_VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

private const val UP_FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uTexel;
uniform float uSharp;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 c4 = texture2D(uTexSampler, vTexSamplingCoord);
  vec3 c = c4.rgb;
  vec3 n = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, -uTexel.y)).rgb;
  vec3 s = texture2D(uTexSampler, vTexSamplingCoord + vec2(0.0, uTexel.y)).rgb;
  vec3 e = texture2D(uTexSampler, vTexSamplingCoord + vec2(uTexel.x, 0.0)).rgb;
  vec3 w = texture2D(uTexSampler, vTexSamplingCoord + vec2(-uTexel.x, 0.0)).rgb;
  vec3 mn = min(c, min(min(n, s), min(e, w)));
  vec3 mx = max(c, max(max(n, s), max(e, w)));
  vec3 amp = clamp(min(mn, 1.0 - mx) / max(mx, vec3(0.0001)), 0.0, 1.0);
  amp = sqrt(amp);
  float peak = -1.0 / mix(8.0, 5.0, clamp(uSharp, 0.0, 1.0));
  vec3 wt = amp * peak;
  vec3 res = ((n + s + e + w) * wt + c) / (1.0 + 4.0 * wt);
  gl_FragColor = vec4(clamp(res, 0.0, 1.0), c4.a);
}
"""

private class UpSharpenProgram(useHdr: Boolean, private val amount: Float) : BaseGlShaderProgram(useHdr, 1) {
    private val glProgram: GlProgram = try {
        GlProgram(UP_VERTEX, UP_FRAGMENT)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var texel = floatArrayOf(0f, 0f)

    init {
        glProgram.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texel = floatArrayOf(1f / inputWidth.coerceAtLeast(1), 1f / inputHeight.coerceAtLeast(1))
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setFloatsUniform("uTexel", texel)
            glProgram.setFloatUniform("uSharp", amount)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}

private class UpSharpenEffect(private val amount: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = UpSharpenProgram(useHdr, amount)
}

/** Upscale video ke target (H.264, bitrate tinggi). */
internal suspend fun upscaleVideo(
    context: Context,
    uri: Uri,
    srcW: Int,
    srcH: Int,
    target: UpTarget,
    sharpen: Float,
    onProgress: (Float) -> Unit
): UpVideoResult {
    val app = context.applicationContext
    val (outW, outH) = upTargetSize(srcW, srcH, target)
    val effects = ArrayList<Effect>()
    effects += Presentation.createForWidthAndHeight(outW, outH, Presentation.LAYOUT_SCALE_TO_FIT)
    if (sharpen > 0f) effects += UpSharpenEffect(sharpen)
    val item = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setEffects(Effects(emptyList(), effects)).build()
    val composition = Composition.Builder(listOf(EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO)).addItem(item).build()))
        .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        .build()
    val bitrate = when (target) {
        UpTarget.K1 -> 14_000_000
        UpTarget.K2 -> 24_000_000
        UpTarget.K4 -> 45_000_000
    }
    val dir = File(app.cacheDir, "upscale").apply { mkdirs() }
    dir.listFiles()?.forEach { runCatching { it.delete() } }
    val out = File(dir, "upscale_${System.currentTimeMillis()}.mp4")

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
                    val encoder = DefaultEncoderFactory.Builder(app)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                        .setEnableFallback(true)
                        .build()
                    val t = Transformer.Builder(app)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encoder)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(
                                    IllegalStateException("Gagal upscale video (${exportException.errorCodeName}): ${exportException.message ?: ""}".trim(), exportException)
                                )
                            }
                        })
                        .build()
                    transformer = t
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { runCatching { t.cancel() } } }
                    t.start(composition, out.absolutePath)
                }
            } finally {
                poll.cancel()
            }
        }
    }
    if (!out.exists() || out.length() <= 0L) throw IllegalStateException("File hasil kosong.")
    // Ukuran sebenarnya (encoder bisa fallback ke resolusi lebih kecil).
    val (rw, rh) = withContext(Dispatchers.IO) {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(out.absolutePath)
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: outW
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: outH
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot % 180 == 0) w to h else h to w
        } catch (_: Exception) {
            outW to outH
        } finally {
            runCatching { mmr.release() }
        }
    }
    return UpVideoResult(out, rw, rh)
}
