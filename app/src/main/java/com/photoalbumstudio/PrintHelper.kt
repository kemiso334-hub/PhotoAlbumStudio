package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager

/**
 * Direct printing that mirrors the Android print pipeline: each page is drawn from the
 * ORIGINAL image URIs at print resolution (never from previews), laid out with the same
 * template/positions as the album. No intermediate PDF file is written or recompressed.
 *
 * The print framework itself rasterizes the pages; what matters is that each photo is
 * decoded from its source URI at the print page resolution and center-fit/cropped, so the
 * printed quality is limited only by the source image and paper, not by thumbnail data.
 */
object PrintHelper {

    private const val RESOLUTION_SCALE = 2f // 2x page pixels of source used per slot
    private val FILL = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun printAlbum(context: Context) {
        val pages = AlbumStore.pages
        val templates = AlbumStore.pageTemplates.map { Templates.byId(it) }
        if (pages.isEmpty()) return

        val pm = context.getSystemService(android.print.PrintManager::class.java)
        val adapter = object : PrintDocumentAdapter() {
            override fun onStart() {}
            override fun onFinish() {}

            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal,
                callback: PrintDocumentAdapter.LayoutResultCallback,
                extras: Bundle?
            ) {
                val info = PrintDocumentInfo.Builder("photo_album_print")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(pages.size)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pageRanges: Array<PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal,
                callback: PrintDocumentAdapter.WriteResultCallback
            ) {
                var ok = false
                var fos: java.io.FileOutputStream? = null
                try {
                    fos = java.io.FileOutputStream(destination.fileDescriptor)
                    ok = renderPages(context.contentResolver, pages, templates, fos)
                } catch (_: Exception) {
                    ok = false
                } finally {
                    try { fos?.close() } catch (_: Exception) {}
                    try { destination.close() } catch (_: Exception) {}
                }
                if (cancellationSignal.isCanceled) callback.onWriteCancelled()
                else callback.onWriteFinished(pageRanges)
            }
        }
        pm.print("Photo Album Studio", adapter, null)
    }

    private fun renderPages(
        resolver: android.content.ContentResolver,
        pages: List<List<Uri>>,
        templates: List<PageTemplate>,
        out: java.io.OutputStream
    ): Boolean {
        val document = android.graphics.pdf.PdfDocument()
        var ok = true
        var drawn = 0
        try {
            for (i in pages.indices) {
                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, i + 1).create()
                val page = document.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                val uris = pages[i]
                val template = templates[i]
                val slots = computeSlots(template)
                for (j in uris.indices) {
                    if (j >= slots.size) break
                    val slot = slots[j]
                    val reqW = (slot.width() * RESOLUTION_SCALE).toInt().coerceAtLeast(1)
                    val reqH = (slot.height() * RESOLUTION_SCALE).toInt().coerceAtLeast(1)
                    var bmp: Bitmap? = null
                    try {
                        bmp = ImageUtil.decodeSampledBitmap(resolver, uris[j], reqW, reqH)
                        if (bmp != null && !bmp.isRecycled) drawCenterInside(canvas, bmp, slot)
                    } catch (_: Exception) {
                        // skip bad image, keep the page
                    } finally {
                        if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    }
                }
                document.finishPage(page)
                drawn++
                if (i % 25 == 0) onProgress?.invoke(drawn, pages.size)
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

    /** Optional progress hook (for future UI wiring). */
    var onProgress: ((Int, Int) -> Unit)? = null

    private const val DPI = 150f
    private val MM_TO_PX = DPI / 25.4f
    private val PAGE_W = (210f * MM_TO_PX).toInt()
    private val PAGE_H = (297f * MM_TO_PX).toInt()

    private fun computeSlots(template: PageTemplate): List<RectF> {
        val lo = 0.05f
        val hi = 0.97f
        val span = hi - lo
        val cw = PAGE_W.toFloat()
        val ch = PAGE_H.toFloat()
        val expandX = cw * 0.030f
        val expandY = ch * 0.030f
        return template.slots.map { n ->
            val r = RectF(
                (n.left - lo) / span * cw,
                (n.top - lo) / span * ch,
                (n.right - lo) / span * cw,
                (n.bottom - lo) / span * ch
            )
            r.inset(-expandX, -expandY)
            r.left = r.left.coerceAtLeast(0f)
            r.top = r.top.coerceAtLeast(0f)
            r.right = r.right.coerceAtMost(PAGE_W.toFloat())
            r.bottom = r.bottom.coerceAtMost(PAGE_H.toFloat())
            r
        }
    }

    private fun drawCenterInside(canvas: Canvas, bmp: Bitmap, slot: RectF) {
        val scale = Math.max(slot.width() / bmp.width.toFloat(), slot.height() / bmp.height.toFloat())
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dx = slot.left + (slot.width() - dw) / 2f
        val dy = slot.top + (slot.height() - dh) / 2f
        canvas.save()
        canvas.clipRect(slot)
        canvas.drawBitmap(bmp, null, RectF(dx, dy, dx + dw, dy + dh), null)
        canvas.restore()
    }
}
