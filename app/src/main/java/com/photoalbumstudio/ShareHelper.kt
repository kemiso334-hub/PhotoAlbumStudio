package com.photoalbumstudio

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object ShareHelper {

    private const val FILE_NAME = "photo_album.pdf"

    fun shareAlbum(context: Context) {
        val pages = AlbumStore.pages
        val templates = AlbumStore.pageTemplates.map { Templates.byId(it) }
        if (pages.isEmpty()) return

        val pdfFile = File(context.cacheDir, FILE_NAME)
        var ok = false
        var out: java.io.FileOutputStream? = null
        try {
            out = java.io.FileOutputStream(pdfFile)
            ok = PdfExporter.export(context.contentResolver, pages, templates, out)
        } catch (e: Exception) {
            ok = false
        } finally {
            try { out?.close() } catch (_: Exception) {}
        }
        if (!ok || !pdfFile.exists()) return

        val contentUri = FileProvider.getUriForFile(
            context,
            "com.photoalbumstudio.fileprovider",
            pdfFile
        )

        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
            putExtra(Intent.EXTRA_TEXT, context.getString(R.string.app_name))
        }
        val chooser = Intent.createChooser(send, context.getString(R.string.msg_sharing))
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(chooser)
    }
}
