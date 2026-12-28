package com.photoalbumstudio

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.FileOutputStream

@SuppressLint("MissingPermission")
object PrintHelper {

    fun printAlbum(context: Context) {
        val pages = AlbumStore.pages
        val templates = AlbumStore.pageTemplates.map { Templates.byId(it) }
        if (pages.isEmpty()) return

        val pm = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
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
                val info = PrintDocumentInfo.Builder("photo_album.pdf")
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
                var fos: FileOutputStream? = null
                try {
                    fos = FileOutputStream(destination.fileDescriptor)
                    ok = PdfExporter.export(context.contentResolver, pages, templates, fos)
                } catch (e: Exception) {
                    ok = false
                } finally {
                    try { fos?.close() } catch (_: Exception) {}
                    try { destination.close() } catch (_: Exception) {}
                }
                if (cancellationSignal.isCanceled) {
                    callback.onWriteCancelled()
                } else {
                    callback.onWriteFinished(pageRanges)
                }
            }
        }
        pm.print("Photo Album Studio", adapter, null)
    }
}
