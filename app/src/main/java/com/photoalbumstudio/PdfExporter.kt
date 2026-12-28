package com.photoalbumstudio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.OutputStream

/**
 * Generates a single A4 PDF album. One page at a time; each photo is decoded to slot
 * size, drawn, then recycled immediately, so RAM stays flat regardless of album size.
 */
object PdfExporter {

    private const val DPI = 150f
    private val MM_TO_PX = DPI / 25.4f
    private val PAGE_W = (210f * MM_TO_PX).toInt()
    private val PAGE_H = (297f * MM_TO_PX).toInt()
    private val MARGIN = 0.05f

    /**
     * Render [pages] (each exactly four URIs) with their templates into a PDF written to [out].
     * [onProgress] receives (completedPages, totalPages).
     */
    fun export(
        resolver: ContentResolver,
        pages: List<List<Uri>>,
        templates: List<PageTemplate>,
        out: OutputStream,
        onProgress: ((Int, Int) -> Unit)? = null
    ): Boolean {
        val document = PdfDocument()
        var ok = true
        var drawn = 0
        try {
            val total = pages.size
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (i in pages.indices) {
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, i + 1).create()
            val page = document.startPage(pageInfo)
            val canvas = page.canvas
                drawPaper(canvas, paint)
                val uris = pages[i]
                val template = templates[i]
                val slots = computeSlots(template)
                for (j in uris.indices) {
                    if (j >= 4) break
                    val slot = slots[j]
                    var bmp: Bitmap? = null
                    try {
                        bmp = ImageUtil.decodeSampledBitmap(
                            resolver, uris[j],
                            slot.width().toInt().coerceAtLeast(1),
                            slot.height().toInt().coerceAtLeast(1)
                        )
                        if (bmp != null && !bmp.isRecycled) {
                            drawBitmapCenterInside(canvas, bmp, slot)
                        }
                    } catch (e: Exception) {
                        // Skip a single bad image but keep building the album.
                    } finally {
                        if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    }
                }
                document.finishPage(page)
                drawn++
                onProgress?.invoke(drawn, total)
            }
            document.writeTo(out)
        } catch (e: Exception) {
            ok = false
        } finally {
            try { document.close() } catch (_: Exception) {}
            try { out.flush() } catch (_: Exception) {}
            try { out.close() } catch (_: Exception) {}
        }
        return ok
    }

    private fun drawPaper(canvas: Canvas, paint: Paint) {
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRect(0f, 0f, PAGE_W.toFloat(), PAGE_H.toFloat(), paint)
    }

    private fun computeSlots(template: PageTemplate): List<RectF> {
        val padW = PAGE_W * MARGIN
        val padH = PAGE_H * MARGIN
        val cx = padW
        val cy = padH
        val cw = (PAGE_W.toFloat() - padW * 2).coerceAtLeast(1f).toFloat()
        val ch = (PAGE_H.toFloat() - padH * 2).coerceAtLeast(1f).toFloat()
        return template.slots.map { n ->
            RectF(cx + n.left * cw, cy + n.top * ch, cx + n.right * cw, cy + n.bottom * ch)
        }
    }

    private fun drawBitmapCenterInside(canvas: Canvas, bmp: Bitmap, slot: RectF) {
        val scale = Math.min(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = slot.left + (slot.width() - dw) / 2f
        val dy = slot.top + (slot.height() - dh) / 2f
        canvas.drawBitmap(bmp, null, android.graphics.RectF(dx, dy, dx + dw, dy + dh), null)
    }

}
