package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
 * photos and zero margin from page edges. Each photo is fit-inside its slot (full
 * photo visible, aspect preserved), then the user can pan, zoom, flip, rotate,
 * and crop it.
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
    private val cropOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66000000
        style = Paint.Style.FILL
    }
    private val cropHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val cropHandleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0B6E6E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val gapDp = 4f
    private val handleRadius = 22f

    /** Slot currently selected by the user (last touched). */
    private var selectedSlot = -1

    var uris: List<Uri> = emptyList()

    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    /** True = crop editing mode (4 corner handles adjust the crop rectangle). */
    var cropMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    private var activeSlot = -1
    private var lastX = 0f
    private var lastY = 0f
    /** Crop handle being dragged: -1 none, 0 TL, 1 TR, 2 BL, 3 BR. */
    private var activeCropHandle = -1

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val i = activeSlot
            if (i in transforms.indices && !cropMode) {
                val t = transforms[i]
                val newScale = (t.scale * detector.scaleFactor).coerceIn(0.25f, 6f)
                transforms[i] = t.copy(scale = newScale)
                invalidate()
                onTransformChanged?.invoke(i, transforms[i])
            }
            return true
        }
    })

    fun setPage(uris: List<Uri>, transforms: List<PhotoTransform>? = null) {
        this.uris = uris.take(4)
        this.transforms = (transforms?.toMutableList() ?: MutableList(this.uris.size) { PhotoTransform() })
        while (this.transforms.size < this.uris.size) this.transforms.add(PhotoTransform())
        selectedSlot = if (this.uris.isEmpty()) -1 else 0
        recycleBitmaps()
        bitmaps.clear()
        slotRects.clear()
        (0 until this.uris.size).forEach { bitmaps.add(null); slotRects.add(RectF()) }
        decoded = false
        requestLayout()
        invalidate()
    }

    /** Flip the selected photo horizontally; if none selected, flip all. */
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

    /** Flip the selected photo vertically; if none selected, flip all. */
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
                if (cropMode && i == selectedSlot) drawCropUi(canvas, bmp, slot, t)
            }
        }
    }

    /** Draw photo fit-inside the slot, then apply scale + pan + flip + rotation + crop. */
    private fun drawPhoto(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val src = cropSourceRect(bmp, t)
        val baseScale = Math.min(slot.width() / src.width(), slot.height() / src.height())
        val scale = baseScale * t.scale
        val dw = src.width() * scale
        val dh = src.height() * scale
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy

        canvas.save()
        canvas.clipRect(slot)
        canvas.translate(cx, cy)
        canvas.rotate(t.rotation)
        canvas.scale(if (t.flipH) -1f else 1f, if (t.flipV) -1f else 1f)
        canvas.translate(-dw / 2f, -dh / 2f)
        canvas.drawBitmap(bmp, Rect(src.left.toInt(), src.top.toInt(), src.right.toInt(), src.bottom.toInt()), RectF(0f, 0f, dw, dh), null)
        canvas.restore()
    }

    private fun cropSourceRect(bmp: Bitmap, t: PhotoTransform): RectF {
        val l = t.cropL.coerceIn(0f, 1f)
        val tt = t.cropT.coerceIn(0f, 1f)
        val r = t.cropR.coerceIn(0f, 1f)
        val b = t.cropB.coerceIn(0f, 1f)
        val left = minOf(l, r - 0.01f).coerceAtLeast(0f)
        val top = minOf(tt, b - 0.01f).coerceAtLeast(0f)
        val right = maxOf(r, left + 0.01f).coerceAtMost(1f)
        val bottom = maxOf(b, top + 0.01f).coerceAtMost(1f)
        return RectF(bmp.width * left, bmp.height * top, bmp.width * right, bmp.height * bottom)
    }

    /** The on-screen rect of the (cropped) photo inside its slot (for crop handles). */
    private fun photoDestRect(bmp: Bitmap, slot: RectF, t: PhotoTransform): RectF {
        val src = cropSourceRect(bmp, t)
        val baseScale = Math.min(slot.width() / src.width(), slot.height() / src.height())
        val scale = baseScale * t.scale
        val dw = src.width() * scale
        val dh = src.height() * scale
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy
        return RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f)
    }

    private fun drawCropUi(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val dest = photoDestRect(bmp, slot, t)
        // dim outside the crop area
        canvas.save()
        canvas.clipRect(slot)
        canvas.drawRect(dest.left, dest.top, dest.right, dest.top.coerceAtLeast(dest.top), cropOverlayPaint)
        canvas.restore()

        // border of the crop area
        canvas.drawRect(dest, cropBorderPaint)

        // 4 corner handles
        val corners = arrayOf(
            Pair(dest.left, dest.top), Pair(dest.right, dest.top),
            Pair(dest.left, dest.bottom), Pair(dest.right, dest.bottom)
        )
        for ((x, y) in corners) {
            canvas.drawCircle(x, y, handleRadius, cropHandlePaint)
            canvas.drawCircle(x, y, handleRadius, cropHandleStroke)
        }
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

    /** Reset the crop of the selected photo to the full image. */
    fun resetCrop(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
        if (target in transforms.indices) {
            transforms[target] = transforms[target].copy(cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f)
            onTransformChanged?.invoke(target, transforms[target])
            invalidate()
        }
    }

    /** Apply the current crop to the selected photo (keeps values; UI confirms). */
    fun applyCrop(index: Int = -1) {
        // nothing to compute — crop is applied live via transform
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!cropMode) scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeSlot = slotIndexAt(event.x, event.y)
                if (activeSlot < 0) { selectedSlot = -1 }
                if (cropMode && activeSlot >= 0) {
                    // hit test crop corner handles
                    val bmp = bitmaps.getOrNull(activeSlot)
                    val slot = slotRects[activeSlot]
                    val t = transforms[activeSlot]
                    if (bmp != null) {
                        val dest = photoDestRect(bmp, slot, t)
                        val corners = arrayOf(
                            Pair(dest.left, dest.top), Pair(dest.right, dest.top),
                            Pair(dest.left, dest.bottom), Pair(dest.right, dest.bottom)
                        )
                        activeCropHandle = -1
                        for ((idx, c) in corners.withIndex()) {
                            if (hypot((event.x - c.first).toDouble(), (event.y - c.second).toDouble()) <= handleRadius * 1.5f) {
                                activeCropHandle = idx
                                selectedSlot = activeSlot
                                break
                            }
                        }
                    }
                    lastX = event.x
                    lastY = event.y
                    return true
                }
                selectedSlot = activeSlot
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (cropMode) {
                    if (activeCropHandle >= 0 && activeSlot in transforms.indices) {
                        dragCrop(activeSlot, activeCropHandle, event.x, event.y)
                        invalidate()
                        onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                    }
                    return true
                }
                if (activeSlot in transforms.indices && !scaleDetector.isInProgress) {
                    val t = transforms[activeSlot]
                    val slot = slotRects[activeSlot]
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    val newDx = (t.dx + dx).coerceIn(-slot.width() / 2f, slot.width() / 2f)
                    val newDy = (t.dy + dy).coerceIn(-slot.height() / 2f, slot.height() / 2f)
                    transforms[activeSlot] = t.copy(dx = newDx, dy = newDy)
                    lastX = event.x
                    lastY = event.y
                    invalidate()
                    onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeSlot = -1
                activeCropHandle = -1
            }
        }
        return true
    }

    /** Drag a crop corner: converts screen → source-normalized crop coordinates. */
    private fun dragCrop(i: Int, handle: Int, x: Float, y: Float) {
        val bmp = bitmaps.getOrNull(i) ?: return
        val slot = slotRects[i]
        val t = transforms[i]
        val dest = photoDestRect(bmp, slot, t)
        if (dest.width() < 1f || dest.height() < 1f) return
        val fx = (x - dest.left) / dest.width()
        val fy = (y - dest.top) / dest.height()
        val cropW = t.cropR - t.cropL
        val cropH = t.cropB - t.cropT
        val sx = (t.cropL + fx * cropW).coerceIn(0f, 1f)
        val sy = (t.cropT + fy * cropH).coerceIn(0f, 1f)
        val minCrop = 0.08f
        var l = t.cropL; var tt = t.cropT; var r = t.cropR; var b = t.cropB
        when (handle) {
            0 -> { l = minOf(sx, r - minCrop); tt = minOf(sy, b - minCrop) }
            1 -> { r = maxOf(sx, l + minCrop); tt = minOf(sy, b - minCrop) }
            2 -> { l = minOf(sx, r - minCrop); b = maxOf(sy, tt + minCrop) }
            3 -> { r = maxOf(sx, l + minCrop); b = maxOf(sy, tt + minCrop) }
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
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val rotation: Float = 0f,
    val cropL: Float = 0f,
    val cropT: Float = 0f,
    val cropR: Float = 1f,
    val cropB: Float = 1f
)
