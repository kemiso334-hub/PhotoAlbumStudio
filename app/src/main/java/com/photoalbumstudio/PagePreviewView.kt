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
 * Per-photo manual editing: drag to pan inside its space, pinch to zoom,
 * corner resize handles, flip horizontal/vertical, rotate left/right 90°.
 * Aspect ratio is preserved (fit-inside). Tap a photo to select it (handles shown).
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

    var uris: List<Uri> = emptyList()

    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    private var activeSlot = -1
    private var activeHandle = -1  // -1 none, 0=TL 1=TR 2=BL 3=BR
    private var selectedSlot = 0
    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val i = activeSlot
            if (i in transforms.indices && activeHandle < 0) {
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
        activeHandle = -1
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
            val t = transforms[i]
            transforms[i] = t.copy(flipH = !t.flipH)
            onTransformChanged?.invoke(i, transforms[i])
        }
        invalidate()
    }

    fun flipVertical(index: Int = -1) {
        val target = if (index >= 0 && index in transforms.indices) index else selectedSlot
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
                if (i == selectedSlot) drawResizeHandles(canvas, bmp, slot, t)
            }
        }
    }

    private fun drawPhoto(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val baseScale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val scale = baseScale * t.scale
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy

        canvas.save()
        canvas.clipRect(slot)
        canvas.translate(cx, cy)
        canvas.rotate(t.rotation)
        canvas.scale(if (t.flipH) -scale else scale, if (t.flipV) -scale else scale)
        canvas.translate(-bmp.width / 2f, -bmp.height / 2f)
        canvas.drawBitmap(bmp, 0f, 0f, null)
        canvas.restore()
    }

    private fun drawResizeHandles(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val baseScale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val scale = baseScale * t.scale
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy
        val halfW = bmp.width * scale / 2f
        val halfH = bmp.height * scale / 2f
        val rad = Math.toRadians(t.rotation.toDouble())
        val cos = cos(rad).toFloat()
        val sin = sin(rad).toFloat()
        val corners = arrayOf(
            Pair(-halfW, -halfH), Pair(halfW, -halfH),
            Pair(-halfW, halfH), Pair(halfW, halfH)
        )
        for ((cxOff, cyOff) in corners) {
            val x = cx + cos * cxOff - sin * cyOff
            val y = cy + sin * cxOff + cos * cyOff
            canvas.drawCircle(x, y, handleRadius, handlePaint)
            canvas.drawCircle(x, y, handleRadius, handleStroke)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeSlot = slotIndexAt(event.x, event.y)
                selectedSlot = if (activeSlot >= 0) activeSlot else selectedSlot
                val handle = if (activeSlot >= 0) handleIndexAt(activeSlot, event.x, event.y) else -1
                if (handle >= 0) {
                    activeHandle = handle
                } else {
                    activeHandle = -1
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeHandle >= 0 && activeSlot in transforms.indices) {
                    resizeFromHandle(activeSlot, activeHandle, event.x, event.y)
                    invalidate()
                    onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                } else if (activeSlot in transforms.indices && activeHandle < 0 && !scaleDetector.isInProgress) {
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
                activeHandle = -1
                activeSlot = -1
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
        val baseScale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val scale = baseScale * t.scale
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy
        val halfW = bmp.width * scale / 2f
        val halfH = bmp.height * scale / 2f
        val rad = Math.toRadians(t.rotation.toDouble())
        val cos = cos(rad).toFloat()
        val sin = sin(rad).toFloat()
        val corners = arrayOf(
            Pair(-halfW, -halfH), Pair(halfW, -halfH),
            Pair(-halfW, halfH), Pair(halfW, halfH)
        )
        for ((idx, pair) in corners.withIndex()) {
            val (cxOff, cyOff) = pair
            val px = cx + cos * cxOff - sin * cyOff
            val py = cy + sin * cxOff + cos * cyOff
            if (hypot((x - px).toDouble(), (y - py).toDouble()) <= handleRadius) return idx
        }
        return -1
    }

    private fun resizeFromHandle(i: Int, handle: Int, x: Float, y: Float) {
        val slot = slotRects[i]
        val bmp = bitmaps.getOrNull(i) ?: return
        val t = transforms[i]
        val baseScale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy
        val dist = hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
        val halfW0 = bmp.width * baseScale / 2f
        val halfH0 = bmp.height * baseScale / 2f
        val dist0 = hypot(halfW0.toDouble(), halfH0.toDouble()).toFloat()
        val newScale = (dist / dist0.coerceAtLeast(0.001f)).coerceIn(0.25f, 6f)
        transforms[i] = t.copy(scale = newScale)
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
    val rotation: Float = 0f
)
