package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.hypot

/**
 * A4 preview of one album page, drawn with the same rules as the PDF.
 *
 * Per-photo editing:
 *  - 8 handles resize the photo's frame; each moves only its own edge(s).
 *    The photo covers the frame and is never stretched.
 *  - Drag to move, pinch to scale, flip, rotate by 90 degrees.
 *  - Crop mode: 8 handles on the crop boundary.
 */
class PagePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val handleRadius = 9f * density
    private val minSize = 0.06f
    private val minCrop = 0.08f

    private val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFBDBDBD.toInt()
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0B6E6E.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val cropOverlayPaint = Paint().apply { color = 0x66000000 }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null
    var onBeforeEdit: (() -> Unit)? = null
    var onGestureEnd: (() -> Unit)? = null
    var onSwap: ((Int, Int) -> Unit)? = null
    private var editing = false
    private var swapFrom = -1
    private var downX = 0f
    private var downY = 0f
    private val longPress = Runnable {
        // Long press picks a photo up; releasing over another one swaps them.
        if (page?.isCover == false && selectedSlot >= 0 && !cropMode) {
            swapFrom = selectedSlot
            activeHandle = -1
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }

    /** True = crop editing mode. */
    var cropMode: Boolean = false
        set(value) {
            field = value
            activeHandle = -1
            invalidate()
        }

    private var page: AlbumPage? = null
    private val transforms = mutableListOf<PhotoTransform>()
    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()

    var selectedSlot = -1
        private set
    private var activeHandle = -1   // 0..7 (TL,T,TR,R,BR,B,BL,L) or -1
    private var multiTouch = false
    private var lastX = 0f
    private var lastY = 0f

    private var executor = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val i = selectedSlot
                val t = customized(i) ?: return true
                val f = detector.scaleFactor
                val w = ((t.r - t.l) * f).coerceIn(minSize, 2f)
                val h = t.b - t.t
                // Same factor on both sides so the frame keeps its shape.
                val k = w / (t.r - t.l)
                val nh = h * k
                val cx = (t.l + t.r) / 2f
                val cy = (t.t + t.b) / 2f
                update(i, t.copy(l = cx - w / 2f, r = cx + w / 2f, t = cy - nh / 2f, b = cy + nh / 2f))
                return true
            }
        })

    fun setPage(page: AlbumPage) {
        this.page = page
        transforms.clear()
        transforms.addAll(page.transforms)
        selectedSlot = if (page.uris.isEmpty() || page.isCover) -1 else 0
        activeHandle = -1
        layoutSlots()
        loadBitmaps()
        invalidate()
    }

    fun flipHorizontal() = button { forTargets { it.copy(flipH = !it.flipH, l = 1f - it.r, r = 1f - it.l) } }

    fun flipVertical() = button { forTargets { it.copy(flipV = !it.flipV, t = 1f - it.b, b = 1f - it.t) } }

    fun rotateLeft() = rotate(-90f)

    fun rotateRight() = rotate(90f)

    private fun rotate(degrees: Float) = button {
        forTargets {
            // A single flip mirrors the direction of rotation.
            val step = if (it.flipH != it.flipV) -degrees else degrees
            it.copy(rotation = (it.rotation + step + 360f) % 360f, custom = false)
        }
    }

    fun resetCrop() = button {
        val t = transforms.getOrNull(selectedSlot) ?: return@button
        update(selectedSlot, t.copy(cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f, custom = false))
    }

    /** One button press is one undo step. The cover is edited through its settings. */
    private fun button(action: () -> Unit) {
        if (page?.isCover != false) return
        editing = false
        action()
        onGestureEnd?.invoke()
    }

    /** Apply to the selected photo, or to all photos when none is selected. */
    private fun forTargets(change: (PhotoTransform) -> PhotoTransform) {
        val targets = if (selectedSlot in transforms.indices) listOf(selectedSlot)
            else transforms.indices.toList()
        for (i in targets) update(i, change(transforms[i]))
    }

    private fun update(i: Int, t: PhotoTransform) {
        if (transforms[i] == t) return
        if (!editing) { editing = true; onBeforeEdit?.invoke() }
        transforms[i] = t
        onTransformChanged?.invoke(i, t)
        invalidate()
    }

    /** The photo's transform with an explicit frame, ready to be moved or resized. */
    private fun customized(i: Int): PhotoTransform? {
        if (cropMode) return null
        val t = transforms.getOrNull(i) ?: return null
        if (t.custom) return t
        val bmp = bitmaps.getOrNull(i) ?: return null
        val slot = slotRects[i]
        val f = PageRenderer.frame(bmp, slot, t)
        return t.copy(
            l = (f.left - slot.left) / slot.width(), t = (f.top - slot.top) / slot.height(),
            r = (f.right - slot.left) / slot.width(), b = (f.bottom - slot.top) / slot.height(),
            custom = true
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutSlots()
        loadBitmaps()
    }

    /** Fit an A4 page inside the view and place the template's slots on it. */
    private fun layoutSlots() {
        slotRects.clear()
        val current = page ?: return
        if (width == 0 || height == 0) return
        val margin = handleRadius
        val size = current.settings.size
        val scale = minOf((width - 2 * margin) / size.widthMm, (height - 2 * margin) / size.heightMm)
        val w = size.widthMm * scale
        val h = size.heightMm * scale
        pageRect.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        current.slots.forEach { slotRects.add(PageRenderer.slotRect(pageRect, it)) }
    }

    /** Decode the page's photos off the main thread. */
    private fun loadBitmaps() {
        val current = page ?: return
        val request = ++generation
        recycleBitmaps()
        if (slotRects.isEmpty() || executor.isShutdown) return
        repeat(current.uris.size) { bitmaps.add(null) }
        val resolver = context.applicationContext.contentResolver
        val sides = current.uris.indices.map {
            (maxOf(slotRects[it].width(), slotRects[it].height()) * 1.5f).toInt().coerceIn(1, 2048)
        }
        executor.execute {
            for (i in current.uris.indices) {
                if (request != generation) return@execute
                val bmp = ImageUtil.decodeSampledBitmap(resolver, current.uris[i], sides[i])
                post {
                    if (request != generation || i >= bitmaps.size) {
                        bmp?.recycle()
                    } else if (bmp == null) {
                        Toast.makeText(context, "فشل تحميل الصورة ${i + 1}", Toast.LENGTH_SHORT).show()
                    } else {
                        bitmaps[i] = bmp
                        invalidate()
                    }
                }
            }
        }
    }

    private fun recycleBitmaps() {
        bitmaps.forEach { it?.recycle() }
        bitmaps.clear()
    }

    override fun onDraw(canvas: Canvas) {
        val current = page ?: return
        if (slotRects.isEmpty()) return
        val bmp = bitmaps.getOrNull(selectedSlot)
        val skip = if (cropMode && bmp != null) selectedSlot else -1
        PageRenderer.drawPage(canvas, pageRect, current, transforms, bitmaps, skip)
        canvas.drawRect(pageRect, borderPaint)
        if (bmp == null) return
        // Handles and the crop view go on top of every photo.
        if (cropMode) drawCropView(canvas, bmp)
        else if (swapFrom >= 0) canvas.drawRect(slotRects[swapFrom], cropOverlayPaint)
        else drawHandles(canvas, visibleFrame(selectedSlot, bmp))
    }

    private fun visibleFrame(i: Int, bmp: Bitmap): RectF {
        val r = PageRenderer.frame(bmp, slotRects[i], transforms[i])
        if (!r.intersect(slotRects[i])) r.set(slotRects[i])
        return r
    }

    /** 8 handle points: TL, T, TR, R, BR, B, BL, L. */
    private fun handlePoints(r: RectF): Array<PointF> {
        val cx = r.centerX()
        val cy = r.centerY()
        return arrayOf(
            PointF(r.left, r.top), PointF(cx, r.top), PointF(r.right, r.top),
            PointF(r.right, cy), PointF(r.right, r.bottom), PointF(cx, r.bottom),
            PointF(r.left, r.bottom), PointF(r.left, cy)
        )
    }

    private fun drawHandles(canvas: Canvas, r: RectF) {
        for (p in handlePoints(r)) {
            canvas.drawCircle(p.x, p.y, handleRadius, handlePaint)
            canvas.drawCircle(p.x, p.y, handleRadius, handleStroke)
        }
    }

    /** The whole image as the user sees it (rotated/flipped), fit inside the slot. */
    private fun cropImageRect(bmp: Bitmap, t: PhotoTransform): RectF =
        PageRenderer.frame(
            bmp, slotRects[selectedSlot],
            t.copy(custom = false, cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f)
        )

    /** The crop boundary in view coordinates. */
    private fun cropBox(full: RectF, t: PhotoTransform): RectF {
        val c = RectF(t.cropL, t.cropT, t.cropR, t.cropB)
        PageRenderer.orientation(t).mapRect(c)
        return PageRenderer.slotRect(full, Box(c.left, c.top, c.right, c.bottom))
    }

    private fun drawCropView(canvas: Canvas, bmp: Bitmap) {
        val t = transforms[selectedSlot]
        val full = cropImageRect(bmp, t)
        canvas.drawRect(slotRects[selectedSlot], paperPaint)
        val whole = t.copy(
            l = (full.left - slotRects[selectedSlot].left) / slotRects[selectedSlot].width(),
            t = (full.top - slotRects[selectedSlot].top) / slotRects[selectedSlot].height(),
            r = (full.right - slotRects[selectedSlot].left) / slotRects[selectedSlot].width(),
            b = (full.bottom - slotRects[selectedSlot].top) / slotRects[selectedSlot].height(),
            custom = true, cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f
        )
        PageRenderer.draw(canvas, bmp, slotRects[selectedSlot], whole)
        val c = cropBox(full, t)
        canvas.drawRect(full.left, full.top, full.right, c.top, cropOverlayPaint)
        canvas.drawRect(full.left, c.bottom, full.right, full.bottom, cropOverlayPaint)
        canvas.drawRect(full.left, c.top, c.left, c.bottom, cropOverlayPaint)
        canvas.drawRect(c.right, c.top, full.right, c.bottom, cropOverlayPaint)
        canvas.drawRect(c, cropBorderPaint)
        drawHandles(canvas, c)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (page?.isCover != false) return true
        if (!cropMode && swapFrom < 0) scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                multiTouch = false
                editing = false
                swapFrom = -1
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                val bmp = bitmaps.getOrNull(selectedSlot)
                // Handles of the selected photo win, even where they overlap a neighbour.
                activeHandle = if (bmp == null) -1 else {
                    val box = if (cropMode) {
                        val t = transforms[selectedSlot]
                        cropBox(cropImageRect(bmp, t), t)
                    } else visibleFrame(selectedSlot, bmp)
                    hitHandle(handlePoints(box), event.x, event.y)
                }
                if (!cropMode && activeHandle < 0) {
                    selectedSlot = slotRects.indices.lastOrNull {
                        it < transforms.size && slotRects[it].contains(event.x, event.y)
                    } ?: -1
                    invalidate()
                }
                if (activeHandle < 0) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                multiTouch = true
                activeHandle = -1
            }
            MotionEvent.ACTION_MOVE -> {
                // Ignore finger jitter so a tap or long press does not move the photo.
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (!editing && hypot(event.x - downX, event.y - downY) < slop) return true
                removeCallbacks(longPress)
                if (swapFrom >= 0) return true
                if (cropMode) {
                    if (activeHandle >= 0) dragCropHandle(activeHandle, event.x, event.y)
                } else if (!multiTouch) {
                    if (activeHandle >= 0) resizeFromHandle(activeHandle, event.x, event.y)
                    else pan(event.x - lastX, event.y - lastY)
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                activeHandle = -1
                val from = swapFrom
                swapFrom = -1
                if (from >= 0 && event.actionMasked == MotionEvent.ACTION_UP) {
                    val to = slotRects.indices.firstOrNull {
                        it < transforms.size && slotRects[it].contains(event.x, event.y)
                    }
                    if (to != null && to != from) onSwap?.invoke(from, to)
                    invalidate()
                } else if (editing) onGestureEnd?.invoke()
            }
        }
        return true
    }

    private fun pan(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        val i = selectedSlot
        val t = customized(i) ?: return
        val w = t.r - t.l
        val h = t.b - t.t
        val nl = (t.l + dx / slotRects[i].width()).coerceIn(minOf(0f, 1f - w), maxOf(0f, 1f - w))
        val nt = (t.t + dy / slotRects[i].height()).coerceIn(minOf(0f, 1f - h), maxOf(0f, 1f - h))
        update(i, t.copy(l = nl, r = nl + w, t = nt, b = nt + h))
    }

    private fun hitHandle(pts: Array<PointF>, x: Float, y: Float): Int {
        var best = -1
        var bestDistance = handleRadius * 2.2f
        for (i in pts.indices) {
            val d = hypot(x - pts[i].x, y - pts[i].y)
            if (d <= bestDistance) { bestDistance = d; best = i }
        }
        return best
    }

    /** Move only the edge(s) belonging to [handle]. */
    private fun moveEdges(box: RectF, handle: Int, x: Float, y: Float, min: Float): RectF {
        val r = RectF(box)
        if (handle == 0 || handle == 6 || handle == 7) r.left = minOf(x, r.right - min).coerceAtLeast(0f)
        if (handle in 2..4) r.right = maxOf(x, r.left + min).coerceAtMost(1f)
        if (handle in 0..2) r.top = minOf(y, r.bottom - min).coerceAtLeast(0f)
        if (handle in 4..6) r.bottom = maxOf(y, r.top + min).coerceAtMost(1f)
        return r
    }

    private fun resizeFromHandle(handle: Int, x: Float, y: Float) {
        val i = selectedSlot
        val t = customized(i) ?: return
        val slot = slotRects[i]
        // Start from the visible part so a handle never jumps.
        val box = RectF(t.l.coerceAtLeast(0f), t.t.coerceAtLeast(0f),
            t.r.coerceAtMost(1f), t.b.coerceAtMost(1f))
        val r = moveEdges(box, handle,
            (x - slot.left) / slot.width(), (y - slot.top) / slot.height(), minSize)
        update(i, t.copy(l = r.left, t = r.top, r = r.right, b = r.bottom))
    }

    private fun dragCropHandle(handle: Int, x: Float, y: Float) {
        val bmp = bitmaps.getOrNull(selectedSlot) ?: return
        val t = transforms[selectedSlot]
        val full = cropImageRect(bmp, t)
        val toView = PageRenderer.orientation(t)
        val shown = RectF(t.cropL, t.cropT, t.cropR, t.cropB)
        toView.mapRect(shown)
        val moved = moveEdges(shown, handle,
            (x - full.left) / full.width(), (y - full.top) / full.height(), minCrop)
        val toSource = Matrix()
        toView.invert(toSource)
        toSource.mapRect(moved)
        update(selectedSlot, t.copy(
            cropL = moved.left.coerceIn(0f, 1f), cropT = moved.top.coerceIn(0f, 1f),
            cropR = moved.right.coerceIn(0f, 1f), cropB = moved.bottom.coerceIn(0f, 1f),
            custom = false
        ))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (executor.isShutdown) {
            executor = Executors.newSingleThreadExecutor()
            loadBitmaps()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        generation++
        removeCallbacks(longPress)
        executor.shutdown()
        recycleBitmaps()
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
    val cropB: Float = 1f,
    /** False = the frame is computed automatically (fit-inside). */
    val custom: Boolean = false
)
