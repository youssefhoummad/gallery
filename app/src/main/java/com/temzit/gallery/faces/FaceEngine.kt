package com.temzit.gallery.faces

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class Detection(val score: Float, val x: Float, val y: Float, val w: Float, val h: Float, val lm: FloatArray)

class FaceResult(val embedding: FloatArray, val thumb: ByteArray, val score: Float)

/**
 * Fully offline face detection (YuNet, MIT) and embedding (SFace / MobileFaceNet, Apache-2.0)
 * through ONNX Runtime Mobile. Models are bundled in assets, nothing is downloaded.
 */
class FaceEngine(context: Context) {
    private val env = OrtEnvironment.getEnvironment()
    private val det: OrtSession
    private val rec: OrtSession
    private val canvasBuf = FloatBuffer.allocate(3 * SIZE * SIZE)

    init {
        fun load(name: String): OrtSession {
            val bytes = context.assets.open("faces/$name").use { it.readBytes() }
            val o = OrtSession.SessionOptions()
            o.setIntraOpNumThreads(2)
            return env.createSession(bytes, o)
        }
        det = load("yunet.ort")
        rec = load("sface.ort")
    }

    /** Detects faces in [bmp]; coordinates are in bmp pixels. */
    fun detect(bmp: Bitmap, threshold: Float = DET_THRESHOLD): List<Detection> {
        val s = SIZE.toFloat() / max(bmp.width, bmp.height)
        val nw = max(1, Math.round(bmp.width * s)).coerceAtMost(SIZE)
        val nh = max(1, Math.round(bmp.height * s)).coerceAtMost(SIZE)
        val scaled = Bitmap.createScaledBitmap(bmp, nw, nh, true)
        val px = IntArray(nw * nh)
        scaled.getPixels(px, 0, nw, 0, 0, nw, nh)
        if (scaled !== bmp) scaled.recycle()
        val plane = SIZE * SIZE
        val arr = canvasBuf.array()
        java.util.Arrays.fill(arr, 0f)
        for (y in 0 until nh) for (x in 0 until nw) {
            val p = px[y * nw + x]
            val i = y * SIZE + x
            arr[i] = (p and 0xFF).toFloat()               // B
            arr[plane + i] = ((p shr 8) and 0xFF).toFloat() // G
            arr[2 * plane + i] = ((p shr 16) and 0xFF).toFloat() // R
        }
        canvasBuf.rewind()
        val cands = ArrayList<Detection>()
        OnnxTensor.createTensor(env, canvasBuf, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { input ->
            det.run(mapOf("input" to input)).use { res ->
                fun out(name: String): FloatArray {
                    val t = res.get(name).get() as OnnxTensor
                    val b = t.floatBuffer
                    return FloatArray(b.remaining()).also { b.get(it) }
                }
                for (stride in intArrayOf(8, 16, 32)) {
                    val n = SIZE / stride
                    val cls = out("cls_$stride"); val obj = out("obj_$stride")
                    val bb = out("bbox_$stride"); val kp = out("kps_$stride")
                    for (i in cls.indices) {
                        val sc = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                        if (sc < threshold) continue
                        val r = i / n; val c = i % n
                        val cx = (c + bb[i * 4]) * stride
                        val cy = (r + bb[i * 4 + 1]) * stride
                        val w = exp(bb[i * 4 + 2]) * stride
                        val h = exp(bb[i * 4 + 3]) * stride
                        val lm = FloatArray(10)
                        for (k in 0 until 5) {
                            lm[2 * k] = (kp[i * 10 + 2 * k] + c) * stride / s
                            lm[2 * k + 1] = (kp[i * 10 + 2 * k + 1] + r) * stride / s
                        }
                        cands.add(Detection(sc, (cx - w / 2) / s, (cy - h / 2) / s, w / s, h / s, lm))
                    }
                }
            }
        }
        cands.sortByDescending { it.score }
        val keep = ArrayList<Detection>()
        for (c in cands) if (keep.none { iou(it, c) > NMS_IOU }) keep.add(c)
        return keep
    }

    /** Aligns the face to 112x112 and returns its normalized 128-d embedding plus a small JPEG crop. */
    fun embed(bmp: Bitmap, d: Detection): FaceResult {
        val face = align(bmp, d.lm)
        val px = IntArray(112 * 112)
        face.getPixels(px, 0, 112, 0, 0, 112, 112)
        face.recycle()
        val buf = FloatBuffer.allocate(3 * 112 * 112)
        val plane = 112 * 112
        val arr = buf.array()
        for (i in 0 until plane) {
            val p = px[i]
            arr[i] = ((p shr 16) and 0xFF).toFloat()        // R
            arr[plane + i] = ((p shr 8) and 0xFF).toFloat() // G
            arr[2 * plane + i] = (p and 0xFF).toFloat()     // B
        }
        buf.rewind()
        val e = OnnxTensor.createTensor(env, buf, longArrayOf(1, 3, 112, 112)).use { input ->
            rec.run(mapOf("data" to input)).use { res ->
                val t = res.get(0) as OnnxTensor
                val b = t.floatBuffer
                FloatArray(b.remaining()).also { b.get(it) }
            }
        }
        var norm = 0.0
        for (v in e) norm += v * v
        val inv = (1.0 / sqrt(norm.coerceAtLeast(1e-12))).toFloat()
        for (i in e.indices) e[i] *= inv
        return FaceResult(e, thumb(bmp, d), d.score)
    }

    private fun align(bmp: Bitmap, lm: FloatArray): Bitmap {
        // Least-squares similarity transform (rotation, uniform scale, translation) onto the SFace template.
        var sx = 0.0; var sy = 0.0; var dx = 0.0; var dy = 0.0
        for (k in 0 until 5) { sx += lm[2 * k]; sy += lm[2 * k + 1]; dx += TEMPLATE[2 * k]; dy += TEMPLATE[2 * k + 1] }
        sx /= 5; sy /= 5; dx /= 5; dy /= 5
        var num_r = 0.0; var num_i = 0.0; var den = 0.0
        for (k in 0 until 5) {
            val a = lm[2 * k] - sx; val b = lm[2 * k + 1] - sy
            val c = TEMPLATE[2 * k] - dx; val d = TEMPLATE[2 * k + 1] - dy
            num_r += a * c + b * d
            num_i += a * d - b * c
            den += a * a + b * b
        }
        val ar = (num_r / den).toFloat(); val ai = (num_i / den).toFloat()
        val tx = (dx - (ar * sx - ai * sy)).toFloat()
        val ty = (dy - (ai * sx + ar * sy)).toFloat()
        val m = Matrix()
        m.setValues(floatArrayOf(ar, -ai, tx, ai, ar, ty, 0f, 0f, 1f))
        val out = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun thumb(bmp: Bitmap, d: Detection): ByteArray {
        // Square crop centered on the face box with padding. Near a photo edge the window slides
        // inside the photo instead of being squeezed, so the face is never stretched.
        val side = min(max(d.w, d.h) * 1.6f, min(bmp.width, bmp.height).toFloat()).coerceAtLeast(8f)
        val cx = d.x + d.w / 2; val cy = d.y + d.h / 2
        val l = (cx - side / 2).coerceIn(0f, bmp.width - side)
        val t = (cy - side / 2).coerceIn(0f, bmp.height - side)
        val src = Rect(l.toInt(), t.toInt(), min(bmp.width, (l + side).toInt()), min(bmp.height, (t + side).toInt()))
        val out = Bitmap.createBitmap(THUMB, THUMB, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(bmp, src, Rect(0, 0, THUMB, THUMB), Paint(Paint.FILTER_BITMAP_FLAG))
        val bos = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        out.recycle()
        return bos.toByteArray()
    }

    private fun iou(a: Detection, b: Detection): Float {
        val x1 = max(a.x, b.x); val y1 = max(a.y, b.y)
        val x2 = min(a.x + a.w, b.x + b.w); val y2 = min(a.y + a.h, b.y + b.h)
        val i = max(0f, x2 - x1) * max(0f, y2 - y1)
        return i / (a.w * a.h + b.w * b.h - i)
    }

    companion object {
        const val SIZE = 640
        const val THUMB = 96
        const val DET_THRESHOLD = 0.7f
        const val NMS_IOU = 0.3f
        private val TEMPLATE = floatArrayOf(
            38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f
        ).map { it.toDouble() }.let { l -> DoubleArray(10) { l[it] } }
    }
}
