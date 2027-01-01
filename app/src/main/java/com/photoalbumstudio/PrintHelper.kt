package com.photoalbumstudio

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager

object PrintHelper {

    /** [context] must be an Activity. */
    fun printAlbum(context: Context) {
        val pages = AlbumStore.snapshot()
        if (pages.isEmpty()) return
        val resolver = context.applicationContext.contentResolver
        val failed = context.getString(R.string.msg_export_failed)

        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal,
                callback: PrintDocumentAdapter.LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal.isCanceled) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder("photo_album_print.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(pages.size)
                    .build()
                callback.onLayoutFinished(info, oldAttributes != newAttributes)
            }

            override fun onWrite(
                pageRanges: Array<PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal,
                callback: PrintDocumentAdapter.WriteResultCallback
            ) {
                Thread {
                    val ok = try {
                        java.io.FileOutputStream(destination.fileDescriptor).use {
                            PdfExporter.export(resolver, pages, it, { cancellationSignal.isCanceled })
                        }
                    } catch (_: Exception) {
                        false
                    }
                    when {
                        cancellationSignal.isCanceled -> callback.onWriteCancelled()
                        ok -> callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                        else -> callback.onWriteFailed(failed)
                    }
                }.start()
            }
        }

        val attributes = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .build()
        context.getSystemService(PrintManager::class.java)
            .print("Photo Album Studio", adapter, attributes)
    }
}
