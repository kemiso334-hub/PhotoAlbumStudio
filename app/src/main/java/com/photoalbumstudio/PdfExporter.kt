package com.photoalbumstudio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.OutputStream

/** Drawing rules shared by the preview, the PDF export and printing. */
object PageRenderer {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Slot rectangle of a template inside [page]. */
    fun slotRect(page: RectF, slot: RectF): RectF = RectF(
        page.left + slot.left * page.width(),
        page.top + slot.top * page.height(),
        page.left + slot.right * page.width(),
        page.top + slot.bottom * page.height()
    )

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
        if (t.custom) return slotRect(slot, RectF(t.l, t.t, t.r, t.b))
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
        canvas.drawBitmap(bmp, m, paint)
        canvas.restore()
    }
}

/**
 * Writes the album as an A4 PDF, one page at a time. Each photo is decoded for its
 * slot, drawn, then recycled.
 */
object PdfExporter {

    /** A4 in PostScript points (1/72 inch), the unit PdfDocument uses. */
    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val PIXELS_PER_POINT = 200f / 72f
    private const val MAX_SIDE = 3000

    /** Returns false on failure, cancellation, or if any photo could not be read. */
    fun export(
        resolver: ContentResolver,
        pages: List<AlbumPage>,
        out: OutputStream,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Int, Int) -> Unit)? = null
    ): Boolean {
        val document = PdfDocument()
        return try {
            val pageRect = RectF(0f, 0f, PAGE_W.toFloat(), PAGE_H.toFloat())
            for (i in pages.indices) {
                if (isCancelled()) return false
                val album = pages[i]
                val page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, i + 1).create())
                page.canvas.drawColor(Color.WHITE)
                for (j in album.uris.indices) {
                    val slot = PageRenderer.slotRect(pageRect, album.template.slots[j])
                    val t = album.transforms[j]
                    val crop = minOf(t.cropR - t.cropL, t.cropB - t.cropT).coerceAtLeast(0.08f)
                    val zoom = if (t.custom) maxOf(1f, t.r - t.l, t.b - t.t) else 1f
                    val side = (maxOf(slot.width(), slot.height()) * PIXELS_PER_POINT * zoom / crop)
                        .toInt().coerceAtMost(MAX_SIDE)
                    // A missing photo fails the export rather than leaving a silent blank.
                    val bmp = ImageUtil.decodeSampledBitmap(resolver, album.uris[j], side) ?: return false
                    PageRenderer.draw(page.canvas, bmp, slot, t)
                    bmp.recycle()
                }
                document.finishPage(page)
                onProgress?.invoke(i + 1, pages.size)
            }
            document.writeTo(out)
            out.flush()
            true
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            false
        } finally {
            try { document.close() } catch (_: Exception) {}
        }
    }
}
