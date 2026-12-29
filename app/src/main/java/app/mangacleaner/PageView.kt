package app.mangacleaner

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

private val MARK = Color.argb(130, 240, 165, 60)

/** Shows the page and the marks. One finger paints, two fingers zoom and move. */
class PageView(context: Context) : View(context) {
    var bitmap: Bitmap? = null
        private set
    private var overlay: Bitmap? = null
    var brushDp = 24f
    var locked = false
    var showOriginal: Bitmap? = null
        set(value) { field = value; invalidate() }

    /** Called with the zoom relative to "whole page on screen", in percent. */
    var onZoom: (Int) -> Unit = {}
    private var fitScale = 1f

    /** Called with the pixels covered by a finished swipe. */
    var onStroke: (BooleanArray) -> Unit = {}

    private val transform = Matrix()
    private val inverse = Matrix()
    private val path = Path() // in page coordinates
    private var painting = false
    private var focusX = 0f
    private var focusY = 0f
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = MARK
    }
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            transform.postScale(d.scaleFactor, d.scaleFactor, d.focusX, d.focusY)
            invalidate()
            reportZoom()
            return true
        }
    })

    init {
        contentDescription = "Manga page. Paint with one finger, zoom and move with two."
    }

    fun setPage(page: Bitmap) {
        bitmap = page
        overlay = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        path.reset()
        fit()
    }

    fun setMask(mask: BooleanArray) {
        val o = overlay ?: return
        val px = IntArray(mask.size) { if (mask[it]) MARK else 0 }
        o.setPixels(px, 0, o.width, 0, 0, o.width, o.height)
        invalidate()
    }

    fun fit() {
        val b = bitmap ?: return
        if (width == 0) return
        val s = minOf(width / b.width.toFloat(), height / b.height.toFloat())
        transform.setScale(s, s)
        transform.postTranslate((width - b.width * s) / 2, (height - b.height * s) / 2)
        fitScale = s
        invalidate()
        reportZoom()
    }

    fun zoomBy(factor: Float) {
        transform.postScale(factor, factor, width / 2f, height / 2f)
        invalidate()
        reportZoom()
    }

    private fun scale() = FloatArray(9).also { transform.getValues(it) }[Matrix.MSCALE_X]

    private fun reportZoom() = onZoom(Math.round(scale() / fitScale * 100))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        canvas.concat(transform)
        val original = showOriginal
        if (original != null) {
            canvas.drawBitmap(original, 0f, 0f, imagePaint)
            return
        }
        canvas.drawBitmap(b, 0f, 0f, imagePaint)
        overlay?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        if (painting) canvas.drawPath(path, strokePaint)
    }

    private fun toPage(x: Float, y: Float): FloatArray {
        transform.invert(inverse)
        return floatArrayOf(x, y).also { inverse.mapPoints(it) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val b = bitmap ?: return false
        zoom.onTouchEvent(e)
        if (e.pointerCount > 1) {
            painting = false
            path.reset()
            val x = (e.getX(0) + e.getX(1)) / 2
            val y = (e.getY(0) + e.getY(1)) / 2
            if (e.actionMasked == MotionEvent.ACTION_MOVE) transform.postTranslate(x - focusX, y - focusY)
            focusX = x
            focusY = y
            invalidate()
            return true
        }
        val p = toPage(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (!locked) {
                painting = true
                strokePaint.strokeWidth = brushDp * resources.displayMetrics.density / scale()
                path.reset()
                path.moveTo(p[0], p[1])
                path.lineTo(p[0] + 0.1f, p[1])
            }
            MotionEvent.ACTION_MOVE -> if (painting) path.lineTo(p[0], p[1])
            MotionEvent.ACTION_UP -> if (painting) {
                painting = false
                val layer = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ALPHA_8)
                Canvas(layer).drawPath(path, Paint(strokePaint).apply { color = Color.BLACK })
                val alpha = java.nio.ByteBuffer.allocate(layer.byteCount)
                layer.copyPixelsToBuffer(alpha)
                val row = layer.rowBytes
                val stroke = BooleanArray(b.width * b.height) { alpha.get(it / b.width * row + it % b.width) < 0 }
                layer.recycle()
                path.reset()
                onStroke(stroke)
            }
            MotionEvent.ACTION_CANCEL -> { painting = false; path.reset() }
        }
        invalidate()
        return true
    }
}
