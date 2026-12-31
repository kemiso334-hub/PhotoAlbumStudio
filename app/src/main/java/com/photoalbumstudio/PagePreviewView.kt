package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.AttributeSet
import android.view.View
import android.widget.Toast

/**
 * Fixed 2x2 grid page preview (A4): four equal photos fill the page completely,
 * two on top and two on bottom. Each photo slot is 10.5 x 14.85 cm (half page)
 * with zero gaps between photos and zero margins from page edges. Photos are
 * fit-inside their slot (full photo visible, aspect ratio preserved).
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

    var uris: List<Uri> = emptyList()
    var template: PageTemplate = Templates.byId(101)

    private val bitmaps = mutableListOf<Bitmap?>()
    private val slotRects = mutableListOf<RectF>()
    private val pageRect = RectF()
    private var pageW = 0f
    private var pageH = 0f

    private var decoded = false

    fun setPage(uris: List<Uri>, template: PageTemplate) {
        this.uris = uris
        this.template = template
        recycleBitmaps()
        bitmaps.clear()
        slotRects.clear()
        (0 until template.slots.size).forEach { bitmaps.add(null); slotRects.add(RectF()) }
        decoded = false
        requestLayout()
        invalidate()
    }

    private fun recycleBitmaps() {
        bitmaps.forEach { if (it != null) it.recycle() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        pageW = measuredWidth.toFloat()
        pageH = measuredHeight.toFloat()
        pageRect.set(0f, 0f, pageW, pageH)

        // Slots map the full page area with zero margins/gaps (2x2 = 10.5 x 14.85 cm each).
        val slots = template.slots
        for (i in slots.indices) {
            val s = slots[i]
            slotRects[i].set(
                s.left * pageW,
                s.top * pageH,
                s.right * pageW,
                s.bottom * pageH
            )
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

        val slots = template.slots
        for (i in slots.indices) {
            val slot = slotRects[i]
            val bmp = if (i < bitmaps.size) bitmaps.getOrNull(i) else null
            if (bmp != null) {
                drawPhotoFitInside(canvas, bmp, slot)
            }
        }
    }

    /** Fit the full photo inside its slot, preserving aspect ratio (no crop). */
    private fun drawPhotoFitInside(canvas: Canvas, bmp: Bitmap, slot: RectF) {
        val scale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = slot.left + (slot.width() - dw) / 2f
        val dy = slot.top + (slot.height() - dh) / 2f
        canvas.save()
        canvas.clipRect(slot)
        canvas.drawBitmap(bmp, null, RectF(dx, dy, dx + dw, dy + dh), null)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleBitmaps()
        bitmaps.clear()
    }
}
