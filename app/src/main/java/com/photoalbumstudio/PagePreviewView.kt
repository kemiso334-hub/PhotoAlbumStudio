package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast
import kotlin.math.hypot

/**
 * Fixed 2x2 grid page preview (A4): four photos per page, two on top and two on
 * bottom. Each photo space is half the page (10.5 x 14.85 cm) with a gap between
 * photos and zero margin from page edges.
 *
 * Per-photo editing:
 *  - 8 resize handles (4 corners + 4 edge midpoints); dragging a handle moves
 *    ONLY its own edge(s) (left handle → left edge only, top → top only, ...).
 *  - Drag inside the photo to pan it inside the slot.
 *  - Pinch to scale the photo.
 *  - Flip H/V, rotate ±90°.
 *  - Crop mode: 8 handles on the crop boundary; each handle crops only its side.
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
    private val cropOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66000000
        style = Paint.Style.FILL
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val gapDp = 4f
    private val handleRadius = 22f
    private val minSize = 0.06f
    private val minCrop = 0.08f

    private var selectedSlot = -1

    var uris: List<Uri> = emptyList()

    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    /** True = crop editing mode: shows crop boundary with 8 handles. */
    var cropMode: Boolean = false
        set(value) {
            field = value
            activeHandle = -1
            activeCropHandle = -1
            invalidate()
        }

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    /** Photo indexes whose display rect was set by the user (not auto fit-inside). */
    private val customized = mutableSetOf<Int>()

    private var activeSlot = -1
    private var activeHandle = -1      // 0..7 (TL,T,TR,R,BR,B,BL,L) or -1
    private var activeCropHandle = -1  // same numbering for crop edges
    private var lastX = 0f
    private var lastY = 0f
    private var pinchBase: PhotoTransform? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val i = activeSlot
            if (i in transforms.indices && !cropMode && activeHandle < 0) {
                if (pinchBase == null) pinchBase = transforms[i]
                val base = pinchBase ?: transforms[i]
                val f = detector.scaleFactor
                val cx = (base.l + base.r) / 2f
                val cy = (base.t + base.b) / 2f
                val hw = (base.r - base.l) / 2f * f
                val hh = (base.b - base.t) / 2f * f
                val l = (cx - hw).coerceIn(-0.5f, 1f)
                val r = (cx + hw).coerceIn(l + minSize, 1.5f)
                val t = (cy - hh).coerceIn(-0.5f, 1f)
                val b = (cy + hh).coerceIn(t + minSize, 1.5f)
                transforms[i] = base.copy(l = l, r = r, t = t, b = b)
                customized.add(i)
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
        activeCropHandle = -1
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
        val target = if (index >= 0) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            val t = transforms[i]
            transforms[i] = t.copy(flipH = !t.flipH)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun flipVertical(index: Int = -1) {
        val target = if (index >= 0) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            val t = transforms[i]
            transforms[i] = t.copy(flipV = !t.flipV)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun rotateLeft(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            val t = transforms[i]
            transforms[i] = t.copy(rotation = t.rotation - 90f)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun rotateRight(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        val targets = if (target >= 0 && target in transforms.indices) listOf(target) else transforms.indices.toList()
        for (i in targets) {
            val t = transforms[i]
            transforms[i] = t.copy(rotation = t.rotation + 90f)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    /** Reset crop to the full image. */
    fun resetCrop(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        if (target in transforms.indices) {
            transforms[target] = transforms[target].copy(cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f)
            onTransformChanged?.invoke(target, transforms[target])
            invalidate()
        }
    }

    /** Reset display rect of the photo to the default fit-inside box. */
    fun resetRect(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        if (target !in transforms.indices) return
        val bmp = bitmaps.getOrNull(target) ?: return
        val slot = slotRects[target]
        val r = fitInsideRect(slot, bmp)
        transforms[target] = transforms[target].copy(l = r[0], t = r[1], r = r[2], b = r[3])
        customized.remove(target)
        onTransformChanged?.invoke(target, transforms[target])
        invalidate()
    }

    private var decoded = false

    private fun recycleBitmaps() {
        bitmaps.forEach { if (it != null) it.recycle() }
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

    /** Fit-inside rectangle (normalized 0..1 within the slot) for a bitmap. */
    private fun fitInsideRect(slot: RectF, bmp: Bitmap): FloatArray {
        val slotW = slot.width().coerceAtLeast(1f)
        val slotH = slot.height().coerceAtLeast(1f)
        val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
        val slotAspect = slotW / slotH
        return if (imgAspect >= slotAspect) {
            val imgH = slotW / imgAspect
            val t = (slotH - imgH) / 2f / slotH
            floatArrayOf(0f, t, 1f, t + imgH / slotH)
        } else {
            val imgW = slotH * imgAspect
            val l = (slotW - imgW) / 2f / slotW
            floatArrayOf(l, 0f, l + imgW / slotW, 1f)
        }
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
            if (i !in customized) {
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
                if (cropMode && i == selectedSlot) {
                    drawCropView(canvas, bmp, slot)
                } else {
                    drawPhoto(canvas, bmp, slot, t)
                    if (i == selectedSlot) drawHandles(canvas, destRect(slot, t))
                }
            }
        }
    }

    private fun destRect(slot: RectF, t: PhotoTransform): RectF = RectF(
        slot.left + t.l * slot.width(),
        slot.top + t.t * slot.height(),
        slot.left + t.r * slot.width(),
        slot.top + t.b * slot.height()
    )

    private fun cropSourceRect(bmp: Bitmap, t: PhotoTransform): Rect {
        val l = t.cropL.coerceIn(0f, 1f)
        val tt = t.cropT.coerceIn(0f, 1f)
        val r = t.cropR.coerceIn(0f, 1f)
        val b = t.cropB.coerceIn(0f, 1f)
        val left = minOf(l, r - 0.01f).coerceAtLeast(0f)
        val top = minOf(tt, b - 0.01f).coerceAtLeast(0f)
        val right = maxOf(r, left + 0.01f).coerceAtMost(1f)
        val bottom = maxOf(b, top + 0.01f).coerceAtMost(1f)
        return Rect(
            (bmp.width * left).toInt(), (bmp.height * top).toInt(),
            (bmp.width * right).toInt().coerceAtLeast(1), (bmp.height * bottom).toInt().coerceAtLeast(1)
        )
    }

    private fun drawPhoto(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val src = cropSourceRect(bmp, t)
        if (src.width() < 1 || src.height() < 1) return
        val dest = destRect(slot, t)
        if (dest.width() < 1f || dest.height() < 1f) return
        val cx = dest.centerX(); val cy = dest.centerY()

        val m = Matrix()
        m.setRectToRect(RectF(src), dest, Matrix.ScaleToFit.FILL)
        if (t.rotation != 0f) m.postRotate(t.rotation, cx, cy)
        if (t.flipH || t.flipV) m.postScale(if (t.flipH) -1f else 1f, if (t.flipV) -1f else 1f, cx, cy)

        canvas.save()
        canvas.clipRect(slot)
        canvas.drawBitmap(bmp, m, null)
        canvas.restore()
    }

    /** 8 handle points: TL, T, TR, R, BR, B, BL, L. */
    private fun handlePoints(r: RectF): Array<PointF> {
        val cx = r.centerX(); val cy = r.centerY()
        return arrayOf(
            PointF(r.left, r.top), PointF(cx, r.top), PointF(r.right, r.top),
            PointF(r.right, cy), PointF(r.right, r.bottom), PointF(cx, r.bottom),
            PointF(r.left, r.bottom), PointF(r.left, cy)
        )
    }

    private fun drawHandles(canvas: Canvas, r: RectF) {
        for (p in handlePoints(r)) {
            canvas.drawCircle(p.x, p.y, handleRadius * 0.55f, handlePaint)
            canvas.drawCircle(p.x, p.y, handleRadius * 0.55f, handleStroke)
        }
    }

    /** Crop mode: show the full image fit inside the slot + crop boundary + 8 handles. */
    private fun drawCropView(canvas: Canvas, bmp: Bitmap, slot: RectF) {
        val full = fitInsideRectPixels(slot, bmp)
        // draw full image
        val m = Matrix()
        m.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), full, Matrix.ScaleToFit.FILL)
        canvas.save()
        canvas.clipRect(slot)
        canvas.drawBitmap(bmp, m, null)
        canvas.restore()

        val t = transforms.getOrElse(selectedSlot) { PhotoTransform() }
        val c = RectF(
            full.left + t.cropL.coerceIn(0f, 1f) * full.width(),
            full.top + t.cropT.coerceIn(0f, 1f) * full.height(),
            full.left + t.cropR.coerceIn(0f, 1f) * full.width(),
            full.top + t.cropB.coerceIn(0f, 1f) * full.height()
        )
        // dim outside crop area
        canvas.save()
        canvas.clipRect(slot)
        canvas.drawRect(full.left, full.top, full.right, c.top, cropOverlayPaint)
        canvas.drawRect(full.left, c.bottom, full.right, full.bottom, cropOverlayPaint)
        canvas.drawRect(full.left, c.top, c.left, c.bottom, cropOverlayPaint)
        canvas.drawRect(c.right, c.top, full.right, c.bottom, cropOverlayPaint)
        canvas.restore()
        canvas.drawRect(c, cropBorderPaint)
        for (p in handlePoints(c)) {
            canvas.drawCircle(p.x, p.y, handleRadius * 0.55f, handlePaint)
            canvas.drawCircle(p.x, p.y, handleRadius * 0.55f, handleStroke)
        }
    }

    private fun fitInsideRectPixels(slot: RectF, bmp: Bitmap): RectF {
        val slotW = slot.width(); val slotH = slot.height()
        val imgAspect = bmp.width.toFloat() / bmp.height.toFloat()
        val slotAspect = slotW / slotH
        return if (imgAspect >= slotAspect) {
            val h = slotW / imgAspect
            RectF(slot.left, slot.top + (slotH - h) / 2f, slot.right, slot.top + (slotH + h) / 2f)
        } else {
            val w = slotH * imgAspect
            RectF(slot.left + (slotW - w) / 2f, slot.top, slot.left + (slotW + w) / 2f, slot.bottom)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!cropMode) scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (cropMode) {
                    // hit-test crop handles on the selected photo
                    val bmp = bitmaps.getOrNull(selectedSlot) ?: run { activeCropHandle = -1; return true }
                    val slot = slotRects[selectedSlot]
                    val full = fitInsideRectPixels(slot, bmp)
                    val t = transforms[selectedSlot]
                    val c = RectF(
                        full.left + t.cropL * full.width(),
                        full.top + t.cropT * full.height(),
                        full.left + t.cropR * full.width(),
                        full.top + t.cropB * full.height()
                    )
                    activeCropHandle = hitHandle(handlePoints(c), event.x, event.y)
                    lastX = event.x; lastY = event.y
                    return true
                }

                activeSlot = slotIndexAt(event.x, event.y)
                if (activeSlot < 0) {
                    selectedSlot = -1
                    activeHandle = -1
                } else {
                    selectedSlot = activeSlot
                    val bmp = bitmaps.getOrNull(activeSlot)
                    val t = transforms[activeSlot]
                    val r = destRect(slotRects[activeSlot], t)
                    activeHandle = if (bmp != null) hitHandle(handlePoints(r), event.x, event.y) else -1
                }
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (cropMode) {
                    if (activeCropHandle >= 0 && selectedSlot in transforms.indices) {
                        dragCropHandle(selectedSlot, activeCropHandle, event.x, event.y)
                        invalidate()
                        onTransformChanged?.invoke(selectedSlot, transforms[selectedSlot])
                    }
                    return true
                }
                if (activeHandle >= 0 && activeSlot in transforms.indices) {
                    resizeFromHandle(activeSlot, activeHandle, event.x, event.y)
                    invalidate()
                    onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                } else if (activeSlot in transforms.indices && !scaleDetector.isInProgress) {
                    val slot = slotRects[activeSlot]
                    val t = transforms[activeSlot]
                    val dx = (event.x - lastX) / slot.width().coerceAtLeast(1f)
                    val dy = (event.y - lastY) / slot.height().coerceAtLeast(1f)
                    val w = t.r - t.l; val h = t.b - t.t
                    val minL = minOf(0f, 1f - w)
                    val maxL = maxOf(0f, 1f - w)
                    val minT = minOf(0f, 1f - h)
                    val maxT = maxOf(0f, 1f - h)
                    val nl = (t.l + dx).coerceIn(minL, maxL)
                    val nt = (t.t + dy).coerceIn(minT, maxT)
                    transforms[activeSlot] = t.copy(l = nl, r = nl + w, t = nt, b = nt + h)
                    customized.add(activeSlot)
                    lastX = event.x; lastY = event.y
                    invalidate()
                    onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeHandle = -1
                activeCropHandle = -1
                pinchBase = null
            }
        }
        return true
    }

    private fun hitHandle(pts: Array<PointF>, x: Float, y: Float): Int {
        var best = -1
        var bestD = handleRadius * 1.5f
        for (i in pts.indices) {
            val d = hypot((x - pts[i].x).toDouble(), (y - pts[i].y).toDouble()).toFloat()
            if (d <= bestD) { bestD = d; best = i }
        }
        return best
    }

    /** Drag a resize handle: moves ONLY the corresponding edge(s). */
    private fun resizeFromHandle(i: Int, handle: Int, x: Float, y: Float) {
        val slot = slotRects[i]
        val t = transforms[i]
        val nx = ((x - slot.left) / slot.width().coerceAtLeast(1f)).coerceIn(0f, 1f)
        val ny = ((y - slot.top) / slot.height().coerceAtLeast(1f)).coerceIn(0f, 1f)
        var l = t.l; var r = t.r; var tt = t.t; var b = t.b
        when (handle) {
            0 -> { l = minOf(nx, r - minSize); tt = minOf(ny, b - minSize) }  // TL
            1 -> { tt = minOf(ny, b - minSize) }                              // T
            2 -> { r = maxOf(nx, l + minSize); tt = minOf(ny, b - minSize) }  // TR
            3 -> { r = maxOf(nx, l + minSize) }                               // R
            4 -> { r = maxOf(nx, l + minSize); b = maxOf(ny, tt + minSize) }  // BR
            5 -> { b = maxOf(ny, tt + minSize) }                              // B
            6 -> { l = minOf(nx, r - minSize); b = maxOf(ny, tt + minSize) }  // BL
            7 -> { l = minOf(nx, r - minSize) }                               // L
        }
        transforms[i] = t.copy(l = l.coerceIn(0f, 1f), r = r.coerceIn(0f, 1f),
            t = tt.coerceIn(0f, 1f), b = b.coerceIn(0f, 1f))
        customized.add(i)
    }

    /** Drag a crop handle: crops ONLY the corresponding side(s). */
    private fun dragCropHandle(i: Int, handle: Int, x: Float, y: Float) {
        val bmp = bitmaps.getOrNull(i) ?: return
        val slot = slotRects[i]
        val full = fitInsideRectPixels(slot, bmp)
        if (full.width() < 1f || full.height() < 1f) return
        val sx = ((x - full.left) / full.width()).coerceIn(0f, 1f)
        val sy = ((y - full.top) / full.height()).coerceIn(0f, 1f)
        val t = transforms[i]
        var l = t.cropL; var r = t.cropR; var tt = t.cropT; var b = t.cropB
        when (handle) {
            0 -> { l = minOf(sx, r - minCrop); tt = minOf(sy, b - minCrop) }
            1 -> { tt = minOf(sy, b - minCrop) }
            2 -> { r = maxOf(sx, l + minCrop); tt = minOf(sy, b - minCrop) }
            3 -> { r = maxOf(sx, l + minCrop) }
            4 -> { r = maxOf(sx, l + minCrop); b = maxOf(sy, tt + minCrop) }
            5 -> { b = maxOf(sy, tt + minCrop) }
            6 -> { l = minOf(sx, r - minCrop); b = maxOf(sy, tt + minCrop) }
            7 -> { l = minOf(sx, r - minCrop) }
        }
        transforms[i] = t.copy(cropL = l.coerceIn(0f, 1f), cropT = tt.coerceIn(0f, 1f),
            cropR = r.coerceIn(0f, 1f), cropB = b.coerceIn(0f, 1f))
    }

    private fun slotIndexAt(x: Float, y: Float): Int {
        for (i in slotRects.indices.reversed()) {
            if (slotRects[i].contains(x, y)) return i
        }
        return -1
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleBitmaps()
        bitmaps.clear()
    }
}

data class PhotoTransform(
    /** Display rectangle normalized to the slot (0..1). Default = full slot. */
    val l: Float = 0f,
    val t: Float = 0f,
    val r: Float = 1f,
    val b: Float = 1f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val rotation: Float = 0f,
    val cropL: Float = 0f,
    val cropT: Float = 0f,
    val cropR: Float = 1f,
    val cropB: Float = 1f
)
