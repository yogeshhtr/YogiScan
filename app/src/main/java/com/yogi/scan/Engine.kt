package com.yogi.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Image work for scanning: load upright, find the page, straighten it and clean it up. All on a background thread. */
object Engine {
    /** Longest side we work with (about 300 dpi for A4: sharp text, reasonable memory). */
    const val MAX = 2600

    // ------------------------------------------------------------------ loading

    /** Opens a photo upright (camera EXIF rotation applied), no bigger than [max]. */
    fun load(ctx: Context, uri: Uri, max: Int = MAX): Bitmap? {
        val cr = ctx.contentResolver
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2
        val raw = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: return null
        val rot = try {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) { 0 }
        var b = if (rot != 0) rotate(raw, rot) else raw
        val big = max(b.width, b.height)
        if (big > max) b = Bitmap.createScaledBitmap(b, b.width * max / big, b.height * max / big, true)
        return b
    }

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        val m = Matrix()
        m.postRotate(deg.toFloat())
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    // ------------------------------------------------------------------ finding the page

    /**
     * Finds the four corners of the paper: the biggest bright area (paper is usually lighter than the table),
     * then its extreme points. Returns TL, TR, BR, BL in image pixels; a gentle inset frame when nothing is found.
     */
    fun detect(b: Bitmap): List<PointF> {
        val w0 = b.width
        val h0 = b.height
        val k = 360f / max(w0, h0)
        val w = max(1, (w0 * k).toInt())
        val h = max(1, (h0 * k).toInt())
        val small = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        val g = IntArray(w * h) { (Color.red(px[it]) * 299 + Color.green(px[it]) * 587 + Color.blue(px[it]) * 114) / 1000 }
        // light blur against paper texture and text
        val bl = IntArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            var s = 0
            for (dy in -1..1) for (dx in -1..1) s += g[(y + dy) * w + x + dx]
            bl[y * w + x] = s / 9
        }
        // Otsu threshold
        val hist = IntArray(256)
        for (v in bl) hist[v.coerceIn(0, 255)]++
        val total = bl.size
        var sum = 0.0
        for (i in 0..255) sum += i * hist[i].toDouble()
        var sumB = 0.0
        var wB = 0
        var best = 0.0
        var thr = 128
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; thr = t }
        }
        // biggest connected bright area
        val label = IntArray(w * h)
        var bestLabel = 0
        var bestSize = 0
        var cur = 0
        val queue = IntArray(w * h)
        for (start in 0 until w * h) {
            if (label[start] != 0 || bl[start] <= thr) continue
            cur++
            var head = 0
            var tail = 0
            queue[tail++] = start
            label[start] = cur
            var size = 0
            while (head < tail) {
                val p = queue[head++]
                size++
                val x = p % w
                val y = p / w
                if (x > 0) { val q = p - 1; if (label[q] == 0 && bl[q] > thr) { label[q] = cur; queue[tail++] = q } }
                if (x < w - 1) { val q = p + 1; if (label[q] == 0 && bl[q] > thr) { label[q] = cur; queue[tail++] = q } }
                if (y > 0) { val q = p - w; if (label[q] == 0 && bl[q] > thr) { label[q] = cur; queue[tail++] = q } }
                if (y < h - 1) { val q = p + w; if (label[q] == 0 && bl[q] > thr) { label[q] = cur; queue[tail++] = q } }
            }
            if (size > bestSize) { bestSize = size; bestLabel = cur }
        }
        // too small or the whole picture: probably no clear page edge
        if (bestSize < total * 0.12 || bestSize > total * 0.97) return inset(w0, h0)
        var tl = Int.MAX_VALUE; var br = Int.MIN_VALUE; var tr = Int.MIN_VALUE; var blv = Int.MAX_VALUE
        var ptl = 0; var pbr = 0; var ptr = 0; var pbl = 0
        for (p in 0 until w * h) {
            if (label[p] != bestLabel) continue
            val x = p % w
            val y = p / w
            if (x + y < tl) { tl = x + y; ptl = p }
            if (x + y > br) { br = x + y; pbr = p }
            if (x - y > tr) { tr = x - y; ptr = p }
            if (x - y < blv) { blv = x - y; pbl = p }
        }
        fun pt(p: Int) = PointF((p % w) / k, (p / w) / k)
        return listOf(pt(ptl), pt(ptr), pt(pbr), pt(pbl))
    }

    fun inset(w: Int, h: Int): List<PointF> {
        val dx = w * 0.06f
        val dy = h * 0.06f
        return listOf(PointF(dx, dy), PointF(w - dx, dy), PointF(w - dx, h - dy), PointF(dx, h - dy))
    }

    // ------------------------------------------------------------------ straightening

    /** Cuts out the page between the four corners and makes it a flat rectangle. */
    fun warp(b: Bitmap, c: List<PointF>): Bitmap {
        fun d(a: PointF, z: PointF) = hypot((a.x - z.x).toDouble(), (a.y - z.y).toDouble()).toFloat()
        var ow = max(d(c[0], c[1]), d(c[3], c[2]))
        var oh = max(d(c[0], c[3]), d(c[1], c[2]))
        val s = min(1f, MAX / max(ow, oh))
        ow = max(1f, ow * s)
        oh = max(1f, oh * s)
        val out = Bitmap.createBitmap(ow.toInt(), oh.toInt(), Bitmap.Config.ARGB_8888)
        val m = Matrix()
        val src = floatArrayOf(c[0].x, c[0].y, c[1].x, c[1].y, c[2].x, c[2].y, c[3].x, c[3].y)
        val dst = floatArrayOf(0f, 0f, ow, 0f, ow, oh, 0f, oh)
        if (!m.setPolyToPoly(src, 0, dst, 0, 4)) return b.copy(Bitmap.Config.ARGB_8888, false)
        val cv = Canvas(out)
        cv.drawColor(Color.WHITE)
        cv.drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    // ------------------------------------------------------------------ cleaning up

    val FILTERS = listOf("Original", "Magic", "Grey", "B & W", "Ink saver")

    fun filter(src: Bitmap, f: Int): Bitmap = when (f) {
        1 -> matrix(src, ColorMatrix().apply {
            // brighter paper, deeper ink, a little more colour (stamps and signatures stay visible)
            setSaturation(1.15f)
            postConcat(ColorMatrix(floatArrayOf(1.35f, 0f, 0f, 0f, -28f, 0f, 1.35f, 0f, 0f, -28f, 0f, 0f, 1.35f, 0f, -28f, 0f, 0f, 0f, 1f, 0f)))
        })
        2 -> matrix(src, ColorMatrix().apply {
            setSaturation(0f)
            postConcat(ColorMatrix(floatArrayOf(1.2f, 0f, 0f, 0f, -12f, 0f, 1.2f, 0f, 0f, -12f, 0f, 0f, 1.2f, 0f, -12f, 0f, 0f, 0f, 1f, 0f)))
        })
        3 -> threshold(src, 12, false)
        4 -> threshold(src, 8, true)
        else -> src
    }

    private fun matrix(src: Bitmap, cm: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        return out
    }

    /**
     * Adaptive black & white: each pixel is compared with the average around it, so shadows and uneven light
     * don't turn the page grey. [soft] keeps a little grey on the edges of letters (Ink saver, easier to read).
     */
    private fun threshold(src: Bitmap, c: Int, soft: Boolean): Bitmap {
        val w = src.width
        val h = src.height
        // local averages from a quarter-size copy (fast, small memory)
        val sw = max(1, w / 4)
        val sh = max(1, h / 4)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val sp = IntArray(sw * sh)
        small.getPixels(sp, 0, sw, 0, 0, sw, sh)
        val integ = LongArray((sw + 1) * (sh + 1))
        for (y in 1..sh) {
            var row = 0L
            for (x in 1..sw) {
                val p = sp[(y - 1) * sw + x - 1]
                row += (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                integ[y * (sw + 1) + x] = integ[(y - 1) * (sw + 1) + x] + row
            }
        }
        val r = max(2, sw / 24)
        val mean = IntArray(sw * sh)
        for (y in 0 until sh) {
            val y0 = max(0, y - r); val y1 = min(sh, y + r + 1)
            for (x in 0 until sw) {
                val x0 = max(0, x - r); val x1 = min(sw, x + r + 1)
                val s = integ[y1 * (sw + 1) + x1] - integ[y0 * (sw + 1) + x1] - integ[y1 * (sw + 1) + x0] + integ[y0 * (sw + 1) + x0]
                mean[y * sw + x] = (s / ((x1 - x0) * (y1 - y0))).toInt()
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val line = IntArray(w)
        for (y in 0 until h) {
            src.getPixels(line, 0, w, 0, y, w, 1)
            val my = min(sh - 1, y / 4) * sw
            for (x in 0 until w) {
                val p = line[x]
                val v = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                val m = mean[my + min(sw - 1, x / 4)]
                val o = if (soft) {
                    val d = v - (m - c)
                    if (d >= 0) 255 else (255 + d * 6).coerceIn(0, 255)
                } else if (v < m - c) 0 else 255
                line[x] = Color.rgb(o, o, o)
            }
            out.setPixels(line, 0, w, 0, y, w, 1)
        }
        return out
    }

    fun save(b: Bitmap, f: File) {
        f.parentFile?.mkdirs()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    @Suppress("unused")
    private val api = Build.VERSION.SDK_INT
}
