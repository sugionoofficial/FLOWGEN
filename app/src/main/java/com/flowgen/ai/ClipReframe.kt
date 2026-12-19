package com.flowgen.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.media.FaceDetector
import android.opengl.GLES20
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

/** Satu sampel posisi subjek pada timeline sumber (pusat ternormalisasi 0..1). */
internal data class SubjectPoint(val tMs: Long, val cx: Float, val cy: Float)

/** Detektor subjek untuk auto-reframe 9:16. */
internal interface SubjectDetector {
    /** Pusat subjek ternormalisasi (0..1) atau null bila tidak terdeteksi. */
    fun detect(bitmap: Bitmap): Pair<Float, Float>?
}

/**
 * Deteksi wajah (pembicara) via API platform — nol dependensi, offline.
 * Cukup untuk konten talking-head; untuk subjek tubuh penuh gunakan
 * [OnnxSubjectDetector].
 */
internal class FaceSubjectDetector : SubjectDetector {
    private val targetW = 320
    private val targetH = 240
    // findFaces mengisi sendiri elemen array yang null (konstruktor Face private).
    private val faces = arrayOfNulls<FaceDetector.Face>(3)
    private var detector: FaceDetector? = null

    override fun detect(bitmap: Bitmap): Pair<Float, Float>? {
        val fitted = fitLetterbox(bitmap, targetW, targetH)
        val d = detector ?: FaceDetector(targetW, targetH, 3).also { detector = it }
        val found = try {
            d.findFaces(fitted.image, faces)
        } catch (_: Exception) {
            return null
        }
        var best: Pair<Float, Float>? = null
        var bestSize = 0f
        for (i in 0 until found) {
            val face = faces[i] ?: continue
            if (face.confidence() < 0.3f) continue
            val mid = PointF()
            face.getMidPoint(mid)
            val size = face.eyesDistance()
            if (size > bestSize) {
                bestSize = size
                best = fitted.toSource(mid.x / targetW, mid.y / targetH)
            }
        }
        return best
    }
}

private data class Letterboxed(val image: Bitmap, val padX: Float, val padY: Float, val scaledW: Float, val scaledH: Float) {
    fun toSource(nx: Float, ny: Float): Pair<Float, Float> {
        val px = nx * (scaledW + padX * 2) - padX
        val py = ny * (scaledH + padY * 2) - padY
        return (px / scaledW).coerceIn(0f, 1f) to (py / scaledH).coerceIn(0f, 1f)
    }
}

private fun fitLetterbox(bitmap: Bitmap, targetW: Int, targetH: Int): Letterboxed {
    val scale = min(targetW.toFloat() / bitmap.width, targetH.toFloat() / bitmap.height)
    val sw = (bitmap.width * scale).coerceAtLeast(1f)
    val sh = (bitmap.height * scale).coerceAtLeast(1f)
    val padX = (targetW - sw) / 2f
    val padY = (targetH - sh) / 2f
    val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
    val canvas = Canvas(out)
    canvas.drawColor(Color.BLACK)
    val dst = RectF(padX, padY, padX + sw, padY + sh)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(bitmap, null, dst, paint)
    return Letterboxed(out, padX, padY, sw, sh)
}

/**
 * Detektor subjek berbasis model ONNX opsional di `assets/clip/subject_tracker.onnx`.
 * Mendukung keluaran gaya YOLOv8 (1×84×8400 / 1×8400×84, kelas 0 = person)
 * dan keluaran datar [N,6] (x1,y1,x2,y2,skor,kelas). Tidak ada model = fitur
 * ini tidak dipakai; detektor wajah platform menjadi fallback.
 */
internal class OnnxSubjectDetector(context: Context) : SubjectDetector {
    private val session: OrtSession

    init {
        val env = OrtEnvironment.getEnvironment()
        val bytes = context.applicationContext.assets.open(MODEL_ASSET).use { it.readBytes() }
        val opts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = env.createSession(bytes, opts)
    }

    override fun detect(bitmap: Bitmap): Pair<Float, Float>? {
        val inputSize = 640
        val scaled = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        val input = FloatArray(3 * inputSize * inputSize)
        val pixels = IntArray(inputSize * inputSize)
        scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        for (i in pixels.indices) {
            val p = pixels[i]
            input[i] = ((p shr 16) and 0xFF) / 255f
            input[inputSize * inputSize + i] = ((p shr 8) and 0xFF) / 255f
            input[2 * inputSize * inputSize + i] = (p and 0xFF) / 255f
        }
        if (scaled !== bitmap) scaled.recycle()
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())).use { tensor ->
            val inputName = session.inputNames.first()
            session.run(mapOf(inputName to tensor)).use { result ->
                val out = result.get(0) as? OnnxTensor ?: return null
                val shape = out.info.shape
                val buffer = out.floatBuffer.duplicate()
                val data = FloatArray(buffer.remaining())
                buffer.get(data)
                return bestBox(data, shape)
            }
        }
    }

    private fun bestBox(data: FloatArray, shape: LongArray): Pair<Float, Float>? {
        // [N,6]: x1,y1,x2,y2,score,class
        if (shape.size == 2 && shape[1] == 6L) {
            var best: Pair<Float, Float>? = null
            var bestScore = 0.25f
            var i = 0
            while (i + 5 < data.size) {
                val score = data[i + 4]
                val cls = data[i + 5]
                if (score > bestScore && (cls == 0f || cls == -1f)) {
                    bestScore = score
                    best = (data[i] + data[i + 2]) / 2f to (data[i + 1] + data[i + 3]) / 2f
                }
                i += 6
            }
            return best
        }
        // Gaya YOLOv8: [1, 84, 8400] atau [1, 8400, 84]
        val channelsFirst = shape.size == 3 && shape[1] < shape[2]
        val boxCount = if (channelsFirst) shape[2].toInt() else shape[1].toInt()
        val stride = if (channelsFirst) shape[1].toInt() else shape[2].toInt()
        if (boxCount <= 0 || stride < 5 || data.size < boxCount * stride) return null
        var best: Pair<Float, Float>? = null
        var bestScore = 0.25f
        for (b in 0 until boxCount) {
            val base = if (channelsFirst) b else b * stride
            val step = if (channelsFirst) boxCount else 1
            val cx = data[base]
            val cy = data[base + step]
            var bestCls = 0f
            var clsScore = 0f
            for (c in 4 until stride) {
                val s = data[base + c * step]
                if (s > clsScore) {
                    clsScore = s
                    bestCls = (c - 4).toFloat()
                }
            }
            if (clsScore > bestScore && bestCls == 0f) {
                bestScore = clsScore
                best = (cx / 640f).coerceIn(0f, 1f) to (cy / 640f).coerceIn(0f, 1f)
            }
        }
        return best
    }

    companion object {
        private const val MODEL_ASSET = "clip/subject_tracker.onnx"

        /** Factory: null bila model opsional tidak ada di assets. */
        fun maybeCreate(context: Context): SubjectDetector? = try {
            context.applicationContext.assets.open(MODEL_ASSET).use { }
            OnnxSubjectDetector(context)
        } catch (_: Exception) {
            null
        }
    }
}

/** Pilih detektor terbaik yang tersedia: ONNX opsional, lalu deteksi wajah platform. */
internal fun createSubjectDetector(context: Context): SubjectDetector =
    OnnxSubjectDetector.maybeCreate(context) ?: FaceSubjectDetector()

/**
 * Lacak posisi subjek pada rentang video dengan langkah [stepMs]. Titik yang
 * gagal terdeteksi dibiarkan kosong dan diisi oleh interpolasi saat render.
 */
internal suspend fun trackSubject(
    context: Context,
    uri: android.net.Uri,
    range: ClipRange,
    detector: SubjectDetector,
    stepMs: Long = 1_500L,
    onProgress: (String) -> Unit = {}
): List<SubjectPoint> {
    val points = mutableListOf<SubjectPoint>()
    var t = range.startMs
    while (t < range.endMs) {
        val bmp = grabFrame(context, uri, t, 512)
        if (bmp != null) {
            val found = detector.detect(bmp)
            if (found != null) points += SubjectPoint(t, found.first, found.second)
            bmp.recycle()
        }
        t += stepMs
    }
    onProgress("Subjek terlacak pada ${points.size} titik.")
    return smoothTrack(points)
}

/** Haluskan jalur subjek (rata-rata bergerak 3 titik) supaya crop tidak gemetar. */
internal fun smoothTrack(points: List<SubjectPoint>): List<SubjectPoint> {
    if (points.size <= 2) return points
    return points.mapIndexed { i, p ->
        val from = (i - 1).coerceAtLeast(0)
        val to = (i + 2).coerceAtMost(points.size)
        val window = points.subList(from, to)
        SubjectPoint(
            p.tMs,
            window.map { it.cx }.average().toFloat(),
            window.map { it.cy }.average().toFloat()
        )
    }
}

/** Interpolasi posisi subjek pada waktu sumber [tMs] (clamp ke ujung). */
internal fun trackAt(points: List<SubjectPoint>, tMs: Long): Pair<Float, Float> {
    if (points.isEmpty()) return 0.5f to 0.5f
    if (tMs <= points.first().tMs) return points.first().cx to points.first().cy
    if (tMs >= points.last().tMs) return points.last().cx to points.last().cy
    for (i in 1 until points.size) {
        val prev = points[i - 1]
        val next = points[i]
        if (tMs in prev.tMs until next.tMs) {
            val frac = (tMs - prev.tMs).toFloat() / (next.tMs - prev.tMs).coerceAtLeast(1L)
            return (prev.cx + (next.cx - prev.cx) * frac) to (prev.cy + (next.cy - prev.cy) * frac)
        }
    }
    return points.last().cx to points.last().cy
}

private const val CROP_VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}
"""

// Crop halus yang mengikuti subjek: uRect = (kiri, kanan, bawah_tex, atas_tex)
// dalam koordinat tekstur 0..1 (v=1 = bagian atas visual).
private const val CROP_FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uRect;
varying vec2 vTexSamplingCoord;
void main() {
  vec2 uv = vec2(mix(uRect.x, uRect.y, vTexSamplingCoord.x), mix(uRect.z, uRect.w, vTexSamplingCoord.y));
  gl_FragColor = texture2D(uTexSampler, uv);
}
"""

/**
 * Effect crop 9:16 yang bergerak halus mengikuti jalur subjek.
 *
 * Keyframe disimpan relatif terhadap awal item ekspor (timeline lokal per
 * EditedMediaItem). Untuk item lanjutan pada komposisi multi-segmen, lookup
 * memakai waktu lokal lebih dulu lalu waktu kontinu ([outOffsetMs] fallback).
 */
internal class CropTrackEffect(
    private val keyframes: List<SubjectPoint>,
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val outOffsetMs: Long = 0L
) : GlEffect {
    override fun toGlShaderProgram(context: android.content.Context, useHdr: Boolean): GlShaderProgram =
        CropTrackProgram(useHdr, keyframes, sourceWidth, sourceHeight, outOffsetMs)
}

private class CropTrackProgram(
    useHdr: Boolean,
    private val keyframes: List<SubjectPoint>,
    private val sourceWidth: Int,
    private val sourceHeight: Int,
    private val outOffsetMs: Long
) : BaseGlShaderProgram(useHdr, 1) {
    private val glProgram: GlProgram = try {
        GlProgram(CROP_VERTEX, CROP_FRAGMENT)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }

    init {
        glProgram.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val localMs = (presentationTimeUs / 1000).coerceAtLeast(0L)
            val lookupMs = if (outOffsetMs > 0L && localMs >= outOffsetMs) localMs - outOffsetMs else localMs
            val (cx, cy) = trackAt(keyframes, lookupMs)
            val rect = computeCropRect(
                centerX = cx,
                centerY = cy,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight
            )
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setFloatsUniform(
                "uRect",
                floatArrayOf(rect.left, rect.right, 1f - rect.bottom, 1f - rect.top)
            )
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
