package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.net.Uri
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fixed 2x2 grid page preview (A4): four photos per page, two on top and two on
 * bottom. Each photo space is half the page (10.5 x 14.85 cm for A4) with a small
 * gap between photos and zero margin from page edges.
 *
 * Per-photo editing (per slot):
 * - Drag: pan inside its slot.
 * - Pinch: uniform zoom (aspect kept).
 * - 8 resize handles (4 corners + 4 midpoints): each moves only its edge(s).
 *     TL → left+top, T → top, TR → right+top, R → right,
 *     BR → right+bottom, B → bottom, BL → left+bottom, L → left.
 * - Flip H/V, rotate L/R 90°.
 * Default: each photo is fit-inside its slot (aspect preserved) until resized.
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
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0B6E6E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val gapDp = 4f
    private val handleRadius = 16f
    private val MIN_RECT = 0.06f // normalized min width/height

    var uris: List<Uri> = emptyList()

    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private val customized = mutableSetOf<Int>()
    private var pageW = 0f
    private var pageH = 0f

    private var activeSlot = -1
    private var activeHandle = -1  // 0..7
    private var selectedSlot = 0
    private var lastX = 0f
    private var lastY = 0f
    private var pinchBase: PhotoTransform? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val i = activeSlot
            if (i in transforms.indices && activeHandle < 0) {
                if (pinchBase == null) pinchBase = transforms[i]
                val base = pinchBase ?: transforms[i]
                val rect = scaleRect(base, detector.scaleFactor)
                transforms[i] = base.copy(l = rect.left, t = rect.top, r = rect.right, b = rect.bottom).also { customized.add(i) }
                invalidate()
                onTransformChanged?.invoke(i, transforms[i])
            }
            return true
        }
    })

    fun setPage(uris: List<Uri>, transforms: List<PhotoTransform>? = null) {
        this.uris = uris.take(4)
        customized.clear()
        this.transforms = (transforms?.toMutableList() ?: MutableList(this.uris.size) { PhotoTransform() })
        while (this.transforms.size < this.uris.size) this.transforms.add(PhotoTransform())
        selectedSlot = if (this.uris.isEmpty()) -1 else 0
        activeHandle = -1
        pinchBase = null
        recycleBitmaps()
        bitmaps.clear()
        slotRects.clear()
        (0 until this.uris.size).forEach { bitmaps.add(null); slotRects.add(RectF()) }
        decoded = false
        requestLayout()
        invalidate()
    }

    fun flipHorizontal(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            transforms[i] = transforms[i].copy(flipH = !transforms[i].flipH)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun flipVertical(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            transforms[i] = transforms[i].copy(flipV = !transforms[i].flipV)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun rotateLeft(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            transforms[i] = transforms[i].copy(rotation = transforms[i].rotation - 90f)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun rotateRight(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            transforms[i] = transforms[i].copy(rotation = transforms[i].rotation + 90f)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    private var decoded = false

    private fun recycleBitmaps() {
        bitmaps.forEach { if (it != null) it.recycle() }
    }

    /** Fit-inside rect (normalized 0..1 within slot) for a bitmap in a slot. */
    private fun fitInsideRect(slot: RectF, bmp: Bitmap): FloatArray {
        val slotW = slot.width().coerceAtLeast(1f)
        val slotH = slot.height().coerceAtLeast(1f)
        val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
        val slotAspect = slotW / slotH
        val l: Float; var r: Float; var t: Float; var b: Float
        if (imgAspect >= slotAspect) {
            // width-limited
            val imgH = slotW / imgAspect
            l = 0f; r = 1f
            t = (slotH - imgH) / 2f / slotH; b = t + imgH / slotH
        } else {
            // height-limited
            val imgW = slotH * imgAspect
            r = (slotW - imgW) / 2f / slotW; l = r + imgW / slotW
            t = 0f; b = 1f
        }
        return floatArrayOf(l, t, r, b)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        pageW = measuredWidth.toFloat()
        pageH = measuredHeight.toFloat()
        pageRect.set(0f, 0f, pageW, pageH)

        val gapPx = gapDp * context.resources.displayMetrics.density
        val g2 = gapPx / 2f
        val halfW = pageW / 2f
        val halfH = pageH / 2f
        val layout = arrayOf(
            RectF(0f, 0f, halfW - g2, halfH - g2),
            RectF(halfW + g2, 0f, pageW, halfH - g2),
            RectF(0f, halfH + g2, halfW - g2, pageH),
            RectF(halfW + g2, halfH + g2, pageW, pageH)
        )
        for (i in layout.indices) {
            slotRects[i].set(layout[i])
        }
        if (!decoded) decodeBitmaps()
    }

    private fun decodeBitmaps() {
        decoded = true
        val context = context
        val reqW = pageW.toInt().coerceAtLeast(1)
        val reqH = pageH.toInt().coerceAtLeast(1)
        for (i in uris.indices) {
            if (i >= slotRects.size) break
            val bmp = ImageUtil.decodeSampledBitmap(context.contentResolver, uris[i], reqW, reqH)
            bitmaps[i] = bmp
            if (bmp == null) {
                Toast.makeText(context, "فشل تحميل الصورة ${i + 1}", Toast.LENGTH_SHORT).show()
                continue
            }
            // default rect = fit-inside (aspect preserved) unless user customized
            if (!customized.contains(i)) {
                val r = fitInsideRect(slotRects[i], bmp)
                transforms[i] = transforms[i].copy(l = r[0], t = r[1], r = r[2], b = r[3])
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(pageRect, 8f, 8f, paperPaint)
        canvas.drawRoundRect(pageRect, 8f, 8f, shadowPaint)
        canvas.drawRoundRect(pageRect, 8f, 8f, borderPaint)

        for (i in uris.indices) {
            val slot = if (i < slotRects.size) slotRects[i] else null
            val bmp = if (i < bitmaps.size) bitmaps.getOrNull(i) else null
            val t = if (i < transforms.size) transforms[i] else PhotoTransform()
            if (slot != null && bmp != null) {
                drawPhoto(canvas, bmp, slot, t)
                if (i == selectedSlot) drawResizeHandles(canvas, slot, bmp, t)
            }
        }
    }

    private fun rectFor(i: Int, slot: RectF, t: PhotoTransform): RectF =
        RectF(
            slot.left + t.l * slot.width(),
            slot.top + t.t * slot.height(),
            slot.left + t.r * slot.width(),
            slot.top + t.b * slot.height()
        )

    private fun drawPhoto(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val rectPx = rectFor(0, slot, t)
        val matrix = Matrix()
        matrix.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), rectPx, Matrix.ScaleToFit.FILL)
        if (t.flipH) matrix.postScale(-1f, 1f, bmp.width / 2f, bmp.height / 2f)
        if (t.flipV) matrix.postScale(1f, -1f, bmp.width / 2f, bmp.height / 2f)
        canvas.save()
        canvas.clipRect(slot)
        canvas.rotate(t.rotation, rectPx.centerX(), rectPx.centerY())
        canvas.drawBitmap(bmp, matrix, null)
        canvas.restore()
    }

    /** 8 handles: corners + midpoints (axis-aligned to the rect). */
    private fun handleCenters(slot: RectF, bmp: Bitmap, t: PhotoTransform): Array<PointF> {
        val rectPx = rectFor(0, slot, t)
        val lw = rectPx.width() / 2f
        val lh = rectPx.height() / 2f
        val cx = rectPx.centerX()
        val cy = rectPx.centerY()
        val lx = arrayOf(-lw, 0f, lw, lw, lw, 0f, -lw, -lw)
        val ly = arrayOf(-lh, -lh, -lh, 0f, lh, lh, lh, 0f)
        val out = Array(8) { idx -> PointF(cx + lx[idx], cy + ly[idx]) }
        return out
    }

    private fun drawResizeHandles(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val centers = handleCenters(slot, bmp, t)
        for (p in centers) {
            canvas.drawCircle(p.x, p.y, handleRadius, handlePaint)
            canvas.drawCircle(p.x, p.y, handleRadius, handleStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeSlot = slotIndexAt(event.x, event.y)
                if (activeSlot >= 0) selectedSlot = activeSlot
                val handle = if (activeSlot >= 0) handleIndexAt(activeSlot, event.x, event.y) else -1
                activeHandle = handle
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                when {
                    activeHandle >= 0 && activeSlot in transforms.indices -> {
                        resizeFromHandle(activeSlot, activeHandle, event.x, event.y)
                        invalidate()
                        onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                    }
                    activeSlot in transforms.indices && activeHandle < 0 && !scaleDetector.isInProgress -> {
                        val slot = slotRects[activeSlot]
                        val t = transforms[activeSlot]
                        val dxN = (event.x - lastX) / slot.width().coerceAtLeast(1f)
                        val dyN = (event.y - lastY) / slot.height().coerceAtLeast(1f)
                        val l = (t.l + dxN).coerceIn(-0.5f, 0.5f)
                        val r = (t.r + dxN).coerceIn(l + MIN_RECT, 1f)
                        val tt = (t.t + dyN).coerceIn(-0.5f, 0.5f)
                        val b = (t.b + dyN).coerceIn(tt + MIN_RECT, 1f)
                        transforms[activeSlot] = t.copy(l = l, r = r, t = tt, b = b).also { customized.add(activeSlot) }
                        lastX = event.x
                        lastY = event.y
                        invalidate()
                        onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeHandle = -1
                activeSlot = -1
                pinchBase = null
            }
        }
        return true
    }

    private fun slotIndexAt(x: Float, y: Float): Int {
        for (i in slotRects.indices.reversed()) {
            if (slotRects[i].contains(x, y)) return i
        }
        return -1
    }

    private fun handleIndexAt(i: Int, x: Float, y: Float): Int {
        val slot = slotRects.getOrNull(i) ?: return -1
        val bmp = bitmaps.getOrNull(i) ?: return -1
        val t = transforms.getOrNull(i) ?: return -1
        val centers = handleCenters(slot, bmp, t)
        for (idx in 0..7) {
            if (hypot((x - centers[idx].x).toDouble(), (y - centers[idx].y).toDouble()) <= handleRadius) return idx
        }
        return -1
    }

    /** Scale rect about its center by factor. */
    private fun scaleRect(base: PhotoTransform, factor: Float): RectF {
        val l = base.l; val t = base.t; val r = base.r; val b = base.b
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        val halfW = (r - l) / 2f * factor
        val halfH = (b - t) / 2f * factor
        return RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }

    /** Resize a single photo by moving the appropriate edges per handle. */
    private fun resizeFromHandle(i: Int, handle: Int, x: Float, y: Float) {
        val slot = slotRects[i]
        val t = transforms[i]
        val nx = (x - slot.left) / slot.width().coerceAtLeast(1f)
        val ny = (y - slot.top) / slot.height().coerceAtLeast(1f)
        var l = t.l; var r = t.r; var tt = t.t; var b = t.b
        when (handle) {
            0 -> { l = nx; tt = ny }        // TL: left + top
            1 -> { tt = ny }                // T: top only
            2 -> { r = nx; tt = ny }        // TR: right + top
            3 -> { r = nx }                 // R: right only
            4 -> { r = nx; b = ny }         // BR: right + bottom
            5 -> { b = ny }                 // B: bottom only
            6 -> { l = nx; b = ny }         // BL: left + bottom
            7 -> { l = nx }                 // L: left only
        }
        // clamp into slot and enforce min size
        l = l.coerceIn(-0.5f, 1f)
        r = r.coerceIn(l + MIN_RECT, 1f + 0.5f)
        tt = tt.coerceIn(-0.5f, 1f)
        b = b.coerceIn(tt + MIN_RECT, 1f + 0.5f)
        if (r - l < MIN_RECT) r = l + MIN_RECT
        if (b - tt < MIN_RECT) b = tt + MIN_RECT
        transforms[i] = t.copy(l = l, t = tt, r = r, b = b).also { customized.add(i) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleBitmaps()
        bitmaps.clear()
    }
}

/** Per-photo rect within its slot (normalized 0..1) + edit flags. */
data class PhotoTransform(
    val l: Float = 0f,
    val t: Float = 0f,
    val r: Float = 1f,
    val b: Float = 1f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val rotation: Float = 0f
)
