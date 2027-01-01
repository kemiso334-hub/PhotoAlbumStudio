package com.photoalbumstudio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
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

object PrintHelper {

    private const val RESOLUTION_SCALE = 2f
    private val FILL = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun printAlbum(context: Context) {
        val pages = AlbumStore.pages
        val templates = AlbumStore.pageTemplates.map { Templates.byId(it) }
        val pageTransforms = AlbumStore.pageTransforms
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
                    ok = renderPages(context.contentResolver, pages, templates, pageTransforms, fos)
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
        pageTransforms: List<MutableList<PhotoTransform>>,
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
                val transforms = pageTransforms.getOrElse(i) { mutableListOf() }
                for (j in uris.indices) {
                    if (j >= slots.size) break
                    val slot = slots[j]
                    val reqW = (slot.width() * RESOLUTION_SCALE).toInt().coerceAtLeast(1)
                    val reqH = (slot.height() * RESOLUTION_SCALE).toInt().coerceAtLeast(1)
                    var bmp: Bitmap? = null
                    try {
                        bmp = ImageUtil.decodeSampledBitmap(resolver, uris[j], reqW, reqH)
                        if (bmp != null && !bmp.isRecycled) {
                            val t = if (j < transforms.size) transforms[j] else PhotoTransform()
                            drawPhotoTransformed(canvas, bmp, slot, t)
                        }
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
        val cw = PAGE_W.toFloat()
        val ch = PAGE_H.toFloat()
        return listOf(
            RectF(0f, 0f, cw * 0.485f, ch * 0.485f),
            RectF(cw * 0.515f, 0f, cw, ch * 0.485f),
            RectF(0f, ch * 0.515f, cw * 0.485f, ch),
            RectF(cw * 0.515f, ch * 0.515f, cw, ch)
        )
    }

    private fun drawPhotoTransformed(canvas: Canvas, bmp: Bitmap, slot: RectF, t: PhotoTransform) {
        val src = RectF(
            bmp.width * t.cropL.coerceIn(0f, 1f),
            bmp.height * t.cropT.coerceIn(0f, 1f),
            bmp.width * t.cropR.coerceIn(0f, 1f),
            bmp.height * t.cropB.coerceIn(0f, 1f)
        )
        if (src.width() < 1f || src.height() < 1f) return
        val dest = destRectFor(slot, src, t)
        if (dest.width() < 1f || dest.height() < 1f) return
        val cx = dest.centerX(); val cy = dest.centerY()

        val m = Matrix()
        m.setRectToRect(src, dest, Matrix.ScaleToFit.FILL)
        if (t.rotation != 0f) m.postRotate(t.rotation, cx, cy)
        if (t.flipH || t.flipV) m.postScale(if (t.flipH) -1f else 1f, if (t.flipV) -1f else 1f, cx, cy)

        canvas.save()
        canvas.clipRect(slot)
        canvas.drawBitmap(bmp, m, null)
        canvas.restore()
    }

    /** rect-normalized dest; default (0,0,1,1) = fit-inside. */
    private fun destRectFor(slot: RectF, src: RectF, t: PhotoTransform): RectF {
        val isDefault = t.l == 0f && t.t == 0f && t.r == 1f && t.b == 1f
        if (isDefault) {
            val scale = Math.min(slot.width() / src.width(), slot.height() / src.height())
            val dw = src.width() * scale
            val dh = src.height() * scale
            val cx = slot.centerX(); val cy = slot.centerY()
            return RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f)
        }
        return RectF(
            slot.left + t.l * slot.width(),
            slot.top + t.t * slot.height(),
            slot.left + t.r * slot.width(),
            slot.top + t.b * slot.height()
        )
    }
}
