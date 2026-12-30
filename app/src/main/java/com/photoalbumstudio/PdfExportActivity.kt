package com.photoalbumstudio

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

class PdfExportActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var progress: ProgressBar
    private val REQUEST_SAVE = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pdf_export)

        // btn_back is a TextView in this layout.
        findViewById<TextView>(R.id.btn_back).setOnClickListener { finish() }

        tvStatus = findViewById(R.id.tv_status) ?: throw RuntimeException("Missing view: tv_status")
        progress = findViewById(R.id.progress) ?: throw RuntimeException("Missing view: progress")

        findViewById<Button>(R.id.btn_choose_location).setOnClickListener {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/pdf"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, "photo_album.pdf")
            }
            startActivityForResult(intent, REQUEST_SAVE)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SAVE && resultCode == Activity.RESULT_OK) {
            data?.data?.let { exportTo(it) }
        }
    }

    private fun exportTo(uri: Uri) {
        progress.isIndeterminate = true
        progress.visibility = android.view.View.VISIBLE
        tvStatus.text = getString(R.string.msg_pdf_exported) + " …"

        val pages = AlbumStore.pages
        val templates = AlbumStore.pageTemplates.map { Templates.byId(it) }

        Thread {
            var ok = false
            var out: java.io.OutputStream? = null
            try {
                out = contentResolver.openOutputStream(uri, "w") ?: run { ok = false; return@Thread }
                ok = PdfExporter.export(contentResolver, pages, templates, out) { done, total ->
                    Handler(Looper.getMainLooper()).post {
                        tvStatus.text = "$done / $total"
                    }
                }
            } catch (e: Exception) {
                ok = false
            } finally {
                try { out?.close() } catch (_: Exception) {}
                Handler(Looper.getMainLooper()).post {
                    progress.visibility = android.view.View.GONE
                    if (ok) {
                        tvStatus.text = getString(R.string.msg_pdf_exported) + " $uri"
                        Toast.makeText(this@PdfExportActivity,
                            getString(R.string.msg_pdf_exported) + " " + uri,
                            Toast.LENGTH_LONG).show()
                    } else {
                        tvStatus.text = getString(R.string.msg_export_failed)
                    }
                }
            }
        }.start()
    }
}
