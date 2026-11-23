package com.yogi.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/** Shows the photo with the page outline; drag the four corners. A magnifier helps you place them exactly. */
class CropView(ctx: Context) : View(ctx) {
    var bitmap: Bitmap? = null
        set(v) { field = v; shader = null; invalidate() }
    /** corners in bitmap pixels: TL, TR, BR, BL */
    var corners: MutableList<PointF> = ArrayList()
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val m = Matrix()
    private val inv = Matrix()
    private val box = RectF()
    private var drag = -1
    private var touch = PointF()
    private var shader: BitmapShader? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT; strokeWidth = 2.5f * resources.displayMetrics.density; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x332FD3A6 }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint().apply { color = 0x88000000.toInt() }

    private fun layout() {
        val b = bitmap ?: return
        val pad = 22 * d
        val s = minOf((width - 2 * pad) / b.width, (height - 2 * pad) / b.height)
        val dx = (width - b.width * s) / 2
        val dy = (height - b.height * s) / 2
        m.reset()
        m.postScale(s, s)
        m.postTranslate(dx, dy)
        m.invert(inv)
        box.set(dx, dy, dx + b.width * s, dy + b.height * s)
    }

    private fun screen(p: PointF): PointF {
        val a = floatArrayOf(p.x, p.y)
        m.mapPoints(a)
        return PointF(a[0], a[1])
    }

    override fun onDraw(c: Canvas) {
        val b = bitmap ?: return
        layout()
        c.drawBitmap(b, m, img)
        if (corners.size != 4) return
        val pts = corners.map { screen(it) }
        val path = Path()
        path.moveTo(pts[0].x, pts[0].y)
        for (i in 1..3) path.lineTo(pts[i].x, pts[i].y)
        path.close()
        // dim everything outside the page
        val outside = Path()
        outside.addRect(box, Path.Direction.CW)
        outside.op(path, Path.Op.DIFFERENCE)
        c.drawPath(outside, shade)
        c.drawPath(path, fill)
        c.drawPath(path, line)
        for ((i, p) in pts.withIndex()) {
            dot.color = if (i == drag) Color.WHITE else C.ACCENT
            c.drawCircle(p.x, p.y, 13 * d, dot)
            dot.color = 0xFF0E1214.toInt()
            c.drawCircle(p.x, p.y, 5 * d, dot)
        }
        if (drag >= 0) loupe(c, b, pts[drag])
    }

    /** a round magnifier in the top corner away from the finger */
    private fun loupe(c: Canvas, b: Bitmap, at: PointF) {
        if (shader == null) shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val r = 52 * d
        val cx = if (at.x < width / 2) width - r - 16 * d else r + 16 * d
        val cy = r + 16 * d
        val zoom = 3f
        val sm = Matrix(m)
        sm.postScale(zoom, zoom, at.x, at.y)
        sm.postTranslate(cx - at.x, cy - at.y)
        shader?.setLocalMatrix(sm)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = shader
        c.drawCircle(cx, cy, r, p)
        c.drawCircle(cx, cy, r, line)
        c.drawLine(cx - 10 * d, cy, cx + 10 * d, cy, line)
        c.drawLine(cx, cy - 10 * d, cx, cy + 10 * d, line)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (bitmap == null || corners.size != 4) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pts = corners.map { screen(it) }
                var best = -1
                var bd = 48 * d
                for ((i, p) in pts.withIndex()) {
                    val dist = hypot(e.x - p.x, e.y - p.y)
                    if (dist < bd) { bd = dist; best = i }
                }
                drag = best
                touch = PointF(e.x, e.y)
                if (drag >= 0) parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return drag >= 0
            }
            MotionEvent.ACTION_MOVE -> if (drag >= 0) {
                val a = floatArrayOf(e.x.coerceIn(box.left, box.right), e.y.coerceIn(box.top, box.bottom))
                inv.mapPoints(a)
                corners[drag] = PointF(a[0], a[1])
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drag = -1; invalidate() }
        }
        return true
    }
}
