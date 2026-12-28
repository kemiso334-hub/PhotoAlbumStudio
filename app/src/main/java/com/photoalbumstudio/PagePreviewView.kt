package com.photoalbumstudio

import android.content.Context
import android.content.res.TypedArray
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Renders one album page: white paper background, four image slots laid out by the
 * assigned editorial template. Images are fitted centerInside (kept in proportion,
 * never stretched, never cropped beyond the slot).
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
    var template: PageTemplate = Templates.byId(1)
    private val bitmaps = arrayOfNulls<Bitmap>(4)
    private var decoded = false
    private val slotRects = Array(4) { RectF() }
    private val contentRect = RectF()
    private var measuring = false

    constructor(context: Context, uris: List<Uri>, template: PageTemplate) : this(context) {
        this.uris = uris
        this.template = template
    }

    fun setPage(uris: List<Uri>, template: PageTemplate) {
        this.uris = uris
        this.template = template
        recycleBitmaps()
        decoded = false
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measuring = true
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        measuring = false
        val w = measuredWidth
        val h = measuredHeight
        // Render as a portrait sheet: width fixed, height = width * sqrt(2) (A4 ratio),
        // but never exceed the offered height.
        val sheetH = (w * 1.4142f).toInt()
        val finalH = if (sheetH <= h) sheetH else h
        if (finalH != h || measuredWidth != w) {
            setMeasuredDimension(w, finalH)
        }
        if (!decoded && w > 0 && finalH > 0) {
            decodeBitmaps(w, finalH)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed || slotRects.any { it.isEmpty }) {
            computeSlots(width, height)
            if (!decoded && width > 0 && height > 0) {
                decodeBitmaps(width, height)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Shadow sheet.
        val shadow = RectF(4f, 4f, w, h)
        canvas.drawRoundRect(shadow, 12f, 12f, shadowPaint)
        // Paper.
        contentRect.set(0f, 0f, w - 4f, h - 4f)
        canvas.drawRoundRect(contentRect, 12f, 12f, paperPaint)

        if (slotRects.any { it.width() <= 0 || it.height() <= 0 }) computeSlots(width, height)

        for (i in template.slots.indices) {
            val slot = slotRects[i]
            if (slot.width() <= 0 || slot.height() <= 0) continue
            val bmp = bitmaps[i]
            if (bmp != null && !bmp.isRecycled) {
                drawBitmapCenterInside(canvas, bmp, slot)
            } else {
                // Empty placeholder slot.
                canvas.drawRoundRect(slot, 6f, 6f, borderPaint)
            }
            canvas.drawRoundRect(slot, 6f, 6f, borderPaint)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        recycleBitmaps()
    }

    private fun computeSlots(viewW: Int, viewH: Int) {
        // Paper content inset from view edges.
        val pad = 8f
        val cx = pad
        val cy = pad
        val cw = (viewW.toFloat() - pad * 2).coerceAtLeast(1f).toFloat()
        val ch = (viewH.toFloat() - pad * 2).coerceAtLeast(1f).toFloat()
        for (i in template.slots.indices) {
            val n = template.slots[i]
            slotRects[i].set(
                cx + n.left * cw,
                cy + n.top * ch,
                cx + n.right * cw,
                cy + n.bottom * ch
            )
        }
    }

    private fun decodeBitmaps(viewW: Int, viewH: Int) {
        computeSlots(viewW, viewH)
        val resolver = context.contentResolver
        for (i in uris.indices) {
            if (i >= 4) break
            val slot = slotRects[i]
            val reqW = slot.width().toInt().coerceAtLeast(1)
            val reqH = slot.height().toInt().coerceAtLeast(1)
            bitmaps[i] = ImageUtil.decodeSampledBitmap(resolver, uris[i], reqW, reqH)
        }
        decoded = true
        invalidate()
    }

    private fun recycleBitmaps() {
        for (i in bitmaps.indices) {
            val b = bitmaps[i]
            if (b != null && !b.isRecycled) {
                b.recycle()
                bitmaps[i] = null
            }
        }
        decoded = false
    }

    private fun drawBitmapCenterInside(canvas: Canvas, bmp: Bitmap, slot: RectF) {
        val scale = Math.min(slot.width() / bmp.width, slot.height() / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = slot.left + (slot.width() - dw) / 2f
        val dy = slot.top + (slot.height() - dh) / 2f
        val dst = RectF(dx, dy, dx + dw, dy + dh)
        canvas.drawBitmap(bmp, null, dst, null)
    }

}
