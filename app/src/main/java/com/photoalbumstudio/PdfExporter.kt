package com.photoalbumstudio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.io.OutputStream

/**
 * Generates a single A4 PDF album. One page at a time; each photo is decoded to slot
 * size, drawn, then recycled immediately, so RAM stays flat regardless of album size.
 *
 * Photos are fit-inside their slot (full photo visible, aspect preserved) and slots
 * reach the page edges with zero margins/gaps.
 */
object PdfExporter {

    private const val DPI = 150f
    private val MM_TO_PX = DPI / 25.4f
    private val PAGE_W = (210f * MM_TO_PX).toInt()
    private val PAGE_H = (297f * MM_TO_PX).toInt()

    /**
     * Render [pages] (each exactly four URIs) with their templates into a PDF written to [out].
     * [onProgress] receives (completedPages, totalPages).
     */
    fun export(
        resolver: ContentResolver,
        pages: List<List<Uri>>,
        templates: List<PageTemplate>,
        out: OutputStream,
        pageTransforms: List<MutableList<PhotoTransform>> = emptyList(),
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
                val transforms = pageTransforms.getOrElse(i) { mutableListOf() }
                for (j in uris.indices) {
                    if (j >= slots.size) break
                    val slot = slots[j]
                    val reqW = slot.width().toInt().coerceAtLeast(1)
                    val reqH = slot.height().toInt().coerceAtLeast(1)
                    var bmp: Bitmap? = null
                    try {
                        bmp = ImageUtil.decodeSampledBitmap(resolver, uris[j], reqW, reqH)
                        if (bmp != null && !bmp.isRecycled) {
                            val t = if (j < transforms.size) transforms[j] else PhotoTransform()
                            drawPhotoTransformed(canvas, bmp, slot, t)
                        }
                    } catch (_: Exception) {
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
        } catch (_: Exception) {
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
        // Fixed 2x2 grid with small gaps, filling the A4 page.
        val cw = PAGE_W.toFloat()
        val ch = PAGE_H.toFloat()
        return listOf(
            RectF(0f, 0f, cw * 0.485f, ch * 0.485f),
            RectF(cw * 0.515f, 0f, cw, ch * 0.485f),
            RectF(0f, ch * 0.515f, cw * 0.485f, ch),
            RectF(cw * 0.515f, ch * 0.515f, cw, ch)
        )
    }

    /** Draw photo fit-inside slot with user transform: scale, pan, flip, rotation, crop. */
    private fun drawPhotoTransformed(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val src = RectF(
            bmp.width * t.cropL.coerceIn(0f, 1f),
            bmp.height * t.cropT.coerceIn(0f, 1f),
            bmp.width * t.cropR.coerceIn(0f, 1f),
            bmp.height * t.cropB.coerceIn(0f, 1f)
        )
        if (src.width() < 1f || src.height() < 1f) return
        val baseScale = Math.min(slot.width() / src.width(), slot.height() / src.height())
        val scale = baseScale * t.scale
        val dw = src.width() * scale
        val dh = src.height() * scale
        val cx = slot.left + slot.width() / 2f + t.dx
        val cy = slot.top + slot.height() / 2f + t.dy

        canvas.save()
        canvas.clipRect(slot)
        canvas.translate(cx, cy)
        canvas.rotate(t.rotation)
        canvas.scale(if (t.flipH) -1f else 1f, if (t.flipV) -1f else 1f)
        canvas.translate(-dw / 2f, -dh / 2f)
        canvas.drawBitmap(bmp, Rect(src.left.toInt(), src.top.toInt(), src.right.toInt(), src.bottom.toInt()), RectF(0f, 0f, dw, dh), null)
        canvas.restore()
    }

}
