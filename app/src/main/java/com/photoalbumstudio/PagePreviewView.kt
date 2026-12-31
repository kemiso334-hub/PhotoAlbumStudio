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
 * Renders one album page using the assigned template slots (default: 4 equal quadrants
 * filling the page). Each photo can be dragged (repositioned) and pinched (resized)
 * within its slot; aspect ratio is preserved (fit-inside).
 *
 * Transforms [dx, dy, scale] are applied per-slot on top of the template position.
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
    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    var uris: List<Uri> = emptyList()
    var template: PageTemplate = Templates.byId(AlbumStore.DEFAULT_TEMPLATE_ID)

    /** Per-slot transform overlay: dx, dy (pixels) + scale (1f = template size). */
    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val contentRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    private var activeSlot = -1
    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val slot = activeSlot
            if (slot in transforms.indices) {
                val t = transforms[slot]
                val newScale = (t.scale * detector.scaleFactor).coerceIn(0.25f, 4f)
                transforms[slot] = t.copy(scale = newScale)
                invalidate()
                onTransformChanged?.invoke(slot, transforms[slot])
            }
            return true
        }
    })

    fun setPage(uris: List<Uri>, template: PageTemplate, transforms: List<PhotoTransform>? = null) {
        this.uris = uris
        this.template = template
        this.transforms = (transforms?.toMutableList() ?: MutableList(template.slots.size) { PhotoTransform() })
        // ensure size matches slot count
        while (this.transforms.size < template.slots.size) this.transforms.add(PhotoTransform())
        recycleBitmaps()
        bitmaps.clear()
        slotRects.clear()
        (0 until template.slots.size).forEach { bitmaps.add(null); slotRects.add(RectF()) }
        decoded = false
        requestLayout()
        invalidate()
    }

    private var decoded = false

    fun recycleBitmaps() {
        bitmaps.forEach { if (it != null) it.recycle() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val w = measuredWidth.toFloat()
        val h = measuredHeight.toFloat()
        pageW = w
        pageH = h

        // Zero margins: slots fill the whole page content area.
        contentRect.set(0f, 0f, w, h)

        val slots = template.slots
        for (i in slots.indices) {
            val s = slots[i]
            slotRects[i].set(
                s.left * w,
                s.top * h,
                s.right * w,
                s.bottom * h
            )
        }
        if (!decoded) decodeBitmaps()
    }

    private fun decodeBitmaps() {
        decoded = true
        val context = context
        val slots = template.slots
        for (i in uris.indices) {
            if (i >= slotRects.size) break
            val slot = slotRects[i]
            val reqW = slot.width().toInt().coerceAtLeast(1)
            val reqH = slot.height().toInt().coerceAtLeast(1)
            val bmp = ImageUtil.decodeSampledBitmap(context.contentResolver, uris[i], reqW, reqH)
            bitmaps[i] = bmp
            if (bmp == null) {
                Toast.makeText(context, "فشل تحميل الصورة ${i + 1}", Toast.LENGTH_SHORT).show()
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(contentRect, 8f, 8f, paperPaint)
        canvas.drawRoundRect(contentRect, 8f, 8f, shadowPaint)
        canvas.drawRoundRect(contentRect, 8f, 8f, borderPaint)

        val slots = template.slots
        for (i in slots.indices) {
            val slot = slotRects[i]
            val bmp = if (i < bitmaps.size) bitmaps.getOrNull(i) else null
            if (bmp != null) {
                drawSlot(canvas, bmp, slot, transforms.getOrElse(i) { PhotoTransform() })
            }
            canvas.drawRoundRect(slot, 4f, 4f, slotPaint)
        }
    }

    private fun drawSlot(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        // fit-inside the slot (full photo visible, aspect preserved), then apply user scale/pan.
        val baseScale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val scale = baseScale * t.scale
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = slot.left + (slot.width() - dw) / 2f + t.dx
        val dy = slot.top + (slot.height() - dh) / 2f + t.dy
        canvas.save()
        canvas.clipRect(slot)
        canvas.drawBitmap(bmp, null, RectF(dx, dy, dx + dw, dy + dh), null)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeSlot = slotIndexAt(event.x, event.y)
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeSlot in transforms.indices && !scaleDetector.isInProgress) {
                    val t = transforms[activeSlot]
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    transforms[activeSlot] = t.copy(dx = t.dx + dx, dy = t.dy + dy)
                    lastX = event.x
                    lastY = event.y
                    invalidate()
                    onTransformChanged?.invoke(activeSlot, transforms[activeSlot])
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeSlot = -1
            }
        }
        return true
    }

    private fun slotIndexAt(x: Float, y: Float): Int {
        for (i in slotRects.indices) {
            if (slotRects[i].contains(x, y)) return i
        }
        return -1
    }

    fun slotRect(index: Int): RectF? = if (index in slotRects.indices) slotRects[index] else null

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleBitmaps()
        bitmaps.clear()
    }
}

/** Per-slot transform overlay. */
data class PhotoTransform(
    val scale: Float = 1f,
    val dx: Float = 0f,
    val dy: Float = 0f
)
