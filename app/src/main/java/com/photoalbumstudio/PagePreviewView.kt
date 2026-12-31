package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast

/**
 * Free arrangement preview: photos are NOT confined to slots. Each photo is a
 * freely movable rectangle on the full page. Drag to move, pinch to resize.
 * Aspect ratio is preserved (fit-inside). Zero margins/gaps are not enforced
 * because photos can be placed anywhere the user wants.
 */
class PagePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99BDBDBD.toInt()
        setShadowLayer(6f, 2f, 4f, 0x44000000.toInt())
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE0E0E0.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val photoBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    var uris: List<Uri> = emptyList()

    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    private val bitmaps = mutableListOf<Bitmap?>()
    private val photoRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    private var activePhoto = -1
    private var lastX = 0f
    private var lastY = 0f
    private var pinchStartScale = 1f
    private var pinchStartRect: RectF? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val i = activePhoto
            if (i in photoRects.indices) {
                val r = photoRects[i]
                val cx = (r.left + r.right) / 2f
                val cy = (r.top + r.bottom) / 2f
                val w = r.width() * detector.scaleFactor
                val h = r.height() * detector.scaleFactor
                val newR = RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
                // clamp inside page
                if (newR.left < 0f) newR.offset(-newR.left, 0f)
                if (newR.top < 0f) newR.offset(0f, -newR.top)
                if (newR.right > pageW) newR.offset(pageW - newR.right, 0f)
                if (newR.bottom > pageH) newR.offset(0f, pageH - newR.bottom)
                photoRects[i] = newR
                transforms[i] = rectToTransform(newR)
                invalidate()
                onTransformChanged?.invoke(i, transforms[i])
            }
            return true
        }
    })

    fun setPage(uris: List<Uri>, transforms: List<PhotoTransform>? = null) {
        this.uris = uris
        this.transforms = (transforms?.toMutableList() ?: MutableList(uris.size) { defaultTransformForIndex(it, uris.size) })
        // ensure size matches
        while (transforms != null && this.transforms.size < uris.size) this.transforms.add(defaultTransformForIndex(this.transforms.size, uris.size))
        recycleBitmaps()
        bitmaps.clear()
        photoRects.clear()
        (0 until uris.size).forEach { bitmaps.add(null); photoRects.add(RectF()) }
        decoded = false
        requestLayout()
        invalidate()
    }

    private fun defaultTransformForIndex(i: Int, count: Int): PhotoTransform {
        // default 2x2 grid, normalized
        val cols = 2
        val rows = if (count <= 2) 1 else 2
        val c = i % cols
        val r = i / cols
        val w = 1f / cols
        val h = 1f / rows
        return PhotoTransform(c * w, r * h, (c + 1) * w, (r + 1) * h)
    }

    private var decoded = false

    fun recycleBitmaps() {
        bitmaps.forEach { if (it != null) it.recycle() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        pageW = measuredWidth.toFloat()
        pageH = measuredHeight.toFloat()
        pageRect.set(0f, 0f, pageW, pageH)

        for (i in photoRects.indices) {
            val t = transforms.getOrElse(i) { defaultTransformForIndex(i, transforms.size) }
            photoRects[i].set(t.l * pageW, t.t * pageH, t.r * pageW, t.b * pageH)
        }
        if (!decoded) decodeBitmaps()
    }

    private fun decodeBitmaps() {
        decoded = true
        val context = context
        val reqW = pageW.toInt().coerceAtLeast(1)
        val reqH = pageH.toInt().coerceAtLeast(1)
        for (i in uris.indices) {
            if (i >= photoRects.size) break
            val bmp = ImageUtil.decodeSampledBitmap(context.contentResolver, uris[i], reqW, reqH)
            bitmaps[i] = bmp
            if (bmp == null) {
                Toast.makeText(context, "فشل تحميل الصورة ${i + 1}", Toast.LENGTH_SHORT).show()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(pageRect, 8f, 8f, paperPaint)
        canvas.drawRoundRect(pageRect, 8f, 8f, shadowPaint)
        canvas.drawRoundRect(pageRect, 8f, 8f, borderPaint)

        for (i in uris.indices) {
            val rect = if (i < photoRects.size) photoRects[i] else null
            val bmp = if (i < bitmaps.size) bitmaps.getOrNull(i) else null
            if (rect != null && bmp != null) {
                drawPhoto(canvas, bmp, rect)
            }
        }
    }

    private fun drawPhoto(canvas: Canvas, bmp: Bitmap, rect: RectF) {
        val scale = Math.min(rect.width() / bmp.width.toFloat(), rect.height() / bmp.height.toFloat())
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = rect.left + (rect.width() - dw) / 2f
        val dy = rect.top + (rect.height() - dh) / 2f
        canvas.save()
        canvas.clipRect(rect)
        canvas.drawBitmap(bmp, null, RectF(dx, dy, dx + dw, dy + dh), null)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePhoto = photoIndexAt(event.x, event.y)
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePhoto in photoRects.indices && !scaleDetector.isInProgress) {
                    val r = photoRects[activePhoto]
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    val newR = RectF(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy)
                    // clamp inside page
                    if (newR.left < 0f) newR.offset(-newR.left, 0f)
                    if (newR.top < 0f) newR.offset(0f, -newR.top)
                    if (newR.right > pageW) newR.offset(pageW - newR.right, 0f)
                    if (newR.bottom > pageH) newR.offset(0f, pageH - newR.bottom)
                    photoRects[activePhoto] = newR
                    transforms[activePhoto] = rectToTransform(newR)
                    lastX = event.x
                    lastY = event.y
                    invalidate()
                    onTransformChanged?.invoke(activePhoto, transforms[activePhoto])
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePhoto = -1
            }
        }
        return true
    }

    private fun photoIndexAt(x: Float, y: Float): Int {
        // top-most photo first
        for (i in photoRects.indices.reversed()) {
            if (photoRects[i].contains(x, y)) return i
        }
        return -1
    }

    private fun rectToTransform(r: RectF): PhotoTransform {
        return PhotoTransform(r.left / pageW, r.top / pageH, r.right / pageW, r.bottom / pageH)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleBitmaps()
        bitmaps.clear()
    }
}

/** Free photo placement: normalized rect (left, top, right, bottom) on the page. */
data class PhotoTransform(
    val l: Float = 0f,
    val t: Float = 0f,
    val r: Float = 1f,
    val b: Float = 1f
)
