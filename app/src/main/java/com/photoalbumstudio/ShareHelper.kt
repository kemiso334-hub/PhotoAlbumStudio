package com.photoalbumstudio

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

object ShareHelper {

    private const val FILE_NAME = "photo_album.pdf"
    private var busy = false   // main thread only

    fun shareAlbum(activity: Activity) {
        val pages = AlbumStore.snapshot()
        if (pages.isEmpty() || busy) return
        busy = true
        val app: Context = activity.applicationContext
        val pdfFile = File(app.cacheDir, FILE_NAME)
        Toast.makeText(app, R.string.msg_sharing, Toast.LENGTH_SHORT).show()

        Thread {
            val ok = try {
                java.io.FileOutputStream(pdfFile).use {
                    PdfExporter.export(app.contentResolver, pages, it)
                }
            } catch (_: Exception) {
                false
            }

            activity.runOnUiThread {
                busy = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                try {
                    check(ok)
                    val uri = FileProvider.getUriForFile(app, "com.photoalbumstudio.fileprovider", pdfFile)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, app.getString(R.string.app_name))
                        clipData = ClipData.newRawUri(FILE_NAME, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    activity.startActivity(
                        Intent.createChooser(send, app.getString(R.string.msg_sharing))
                    )
                } catch (_: Exception) {
                    Toast.makeText(app, R.string.msg_export_failed, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }
}
