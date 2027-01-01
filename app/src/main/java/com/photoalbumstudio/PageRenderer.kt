package com.photoalbumstudio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

/** Drawing rules shared by the preview, the PDF export and printing. */
object PageRenderer {

    private fun bitmapPaint() = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun slotRect(page: RectF, slot: Box): RectF = RectF(
        page.left + slot.left * page.width(),
        page.top + slot.top * page.height(),
        page.left + slot.right * page.width(),
        page.top + slot.bottom * page.height()
    )

    private fun isDark(color: Int) =
        Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114 < 128_000

    /** Background, photos and text of a page. Missing bitmaps are skipped. */
    fun drawPage(canvas: Canvas, pageRect: RectF, page: AlbumPage, edits: List<PhotoTransform>,
                 bitmaps: List<Bitmap?>, skip: Int = -1) {
        canvas.drawRect(pageRect, Paint().apply { color = page.settings.background })
        for (i in page.uris.indices) {
            val bmp = bitmaps.getOrNull(i) ?: continue
            if (i != skip) draw(canvas, bmp, slotRect(pageRect, page.slots[i]), edits[i])
        }
        drawText(canvas, pageRect, page, skip)
    }

    fun drawText(canvas: Canvas, pageRect: RectF, page: AlbumPage, skip: Int = -1) {
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        if (page.isCover) {
            text.color = if (isDark(page.settings.background)) Color.WHITE else Color.BLACK
            text.typeface = Typeface.DEFAULT_BOLD
            line(canvas, page.settings.title, pageRect.centerX(), pageRect.top + pageRect.height() * 0.92f,
                pageRect.width() * 0.9f, pageRect.width() * 0.08f, text)
            return
        }
        val strip = Paint().apply { color = 0x99000000.toInt() }
        text.color = Color.WHITE
        for (i in page.captions.indices) {
            val caption = page.captions[i]
            if (caption.isBlank() || i == skip) continue
            val slot = slotRect(pageRect, page.slots[i])
            val height = minOf(pageRect.width() * 0.045f, slot.height() * 0.2f)
            canvas.drawRect(slot.left, slot.bottom - height, slot.right, slot.bottom, strip)
            line(canvas, caption, slot.centerX(), slot.bottom - height * 0.28f,
                slot.width() * 0.94f, height * 0.65f, text)
        }
    }

    /** One line, shrunk until it fits [maxWidth]. */
    private fun line(canvas: Canvas, value: String, x: Float, y: Float, maxWidth: Float, size: Float, paint: Paint) {
        paint.textSize = size
        val width = paint.measureText(value)
        if (width > maxWidth) paint.textSize = size * maxWidth / width
        canvas.drawText(value, x, y, paint)
    }

    /** Rotation then flip around the centre of the unit square (source -> as seen). */
    fun orientation(t: PhotoTransform): Matrix = Matrix().apply {
        postRotate(t.rotation, 0.5f, 0.5f)
        postScale(if (t.flipH) -1f else 1f, if (t.flipV) -1f else 1f, 0.5f, 0.5f)
    }

    private fun sideways(t: PhotoTransform) = Math.round(t.rotation / 90f) % 2 != 0

    private fun source(bmp: Bitmap, t: PhotoTransform) = RectF(
        bmp.width * t.cropL, bmp.height * t.cropT,
        bmp.width * t.cropR, bmp.height * t.cropB
    )

    /** Where the photo's frame sits: the user's rectangle, or fit-inside by default. */
    fun frame(bmp: Bitmap, slot: RectF, t: PhotoTransform): RectF {
        if (t.custom) return slotRect(slot, Box(t.l, t.t, t.r, t.b))
        val src = source(bmp, t)
        val w = if (sideways(t)) src.height() else src.width()
        val h = if (sideways(t)) src.width() else src.height()
        val scale = minOf(slot.width() / w, slot.height() / h)
        val dw = w * scale
        val dh = h * scale
        return RectF(
            slot.centerX() - dw / 2f, slot.centerY() - dh / 2f,
            slot.centerX() + dw / 2f, slot.centerY() + dh / 2f
        )
    }

    /** Draw the cropped photo so it covers its frame without ever stretching. */
    fun draw(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val src = source(bmp, t)
        val dest = frame(bmp, slot, t)
        if (src.width() < 1f || src.height() < 1f || dest.width() < 1f || dest.height() < 1f) return
        val w = if (sideways(t)) src.height() else src.width()
        val h = if (sideways(t)) src.width() else src.height()
        val scale = maxOf(dest.width() / w, dest.height() / h)

        val m = Matrix()
        m.postTranslate(-src.centerX(), -src.centerY())
        m.postRotate(t.rotation)
        m.postScale(if (t.flipH) -scale else scale, if (t.flipV) -scale else scale)
        m.postTranslate(dest.centerX(), dest.centerY())

        // The clip must also exclude the cropped-away part of the bitmap.
        val visible = RectF(src)
        m.mapRect(visible)

        canvas.save()
        canvas.clipRect(slot)
        canvas.clipRect(dest)
        canvas.clipRect(visible)
        canvas.drawBitmap(bmp, m, bitmapPaint())
        canvas.restore()
    }
}
