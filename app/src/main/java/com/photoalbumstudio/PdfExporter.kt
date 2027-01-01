package com.photoalbumstudio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/** Renders the album to PDF one page at a time, at the chosen print quality. */
object PdfExporter {

    /** Returns false on failure, cancellation, or if any photo could not be read. */
    fun export(
        resolver: ContentResolver,
        pages: List<AlbumPage>,
        out: OutputStream,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Int, Int) -> Unit)? = null
    ): Boolean {
        if (pages.isEmpty()) return false
        return try {
            val pdf = JpegPdf(out)
            pages.forEachIndexed { i, page ->
                if (isCancelled()) return false
                val size = page.settings.size
                val quality = page.settings.quality
                val w = Math.round(size.widthMm / 25.4f * quality.dpi)
                val h = Math.round(size.heightMm / 25.4f * quality.dpi)
                val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(sheet)
                    val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
                    canvas.drawColor(page.settings.background)
                    for (j in page.uris.indices) {
                        val slot = PageRenderer.slotRect(rect, page.slots[j])
                        val t = page.transforms[j]
                        val crop = minOf(t.cropR - t.cropL, t.cropB - t.cropT).coerceAtLeast(0.08f)
                        val zoom = if (t.custom) maxOf(1f, t.r - t.l, t.b - t.t) else 1f
                        val side = (maxOf(slot.width(), slot.height()) * 1.2f * zoom / crop)
                            .toInt().coerceAtMost(6000)
                        // A missing photo fails the export rather than leaving a silent blank.
                        val bmp = ImageUtil.decodeSampledBitmap(resolver, page.uris[j], side) ?: return false
                        PageRenderer.draw(canvas, bmp, slot, t)
                        bmp.recycle()
                    }
                    PageRenderer.drawText(canvas, rect, page)
                    val jpeg = ByteArrayOutputStream()
                    if (!sheet.compress(Bitmap.CompressFormat.JPEG, quality.jpeg, jpeg)) return false
                    pdf.addPage(jpeg.toByteArray(), w, h, size.widthPt, size.heightPt)
                } finally {
                    sheet.recycle()
                }
                onProgress?.invoke(i + 1, pages.size)
            }
            pdf.finish()
            true
        } catch (_: Exception) {
            false
        } catch (_: OutOfMemoryError) {
            false
        }
    }
}
