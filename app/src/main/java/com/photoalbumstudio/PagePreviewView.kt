package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Toast

/**
 * Fixed 2x2 grid page preview (A4): four photos per page, two on top and two on
 * bottom. Each photo space is half the page (10.5 x 14.85 cm) with a gap between
 * photos and zero margin from page edges. Each photo is fit-inside its slot (full
 * photo visible, aspect preserved), then the user can pan, zoom and flip it.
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

    private val gapDp = 4f

    /** Slot currently selected by the user (last touched). */
    private var selectedSlot = -1

    var uris: List<Uri> = emptyList()

    var transforms: MutableList<PhotoTransform> = mutableListOf()
    var onTransformChanged: ((Int, PhotoTransform) -> Unit)? = null

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    private var activeSlot = -1
    private var lastX = 0f
    private var lastY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val i = activeSlot
            if (i in transforms.indices) {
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
            }
        }
    }

    /** Draw photo fit-inside the slot, then apply scale + pan + flip + rotation. */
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

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeSlot = slotIndexAt(event.x, event.y)
                selectedSlot = activeSlot
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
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
