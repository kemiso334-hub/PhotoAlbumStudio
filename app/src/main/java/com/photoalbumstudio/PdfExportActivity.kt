package com.photoalbumstudio

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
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
        AlbumStore.init(this)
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
        val button = findViewById<Button>(R.id.btn_choose_location)
        button.isEnabled = false
        progress.isIndeterminate = true
        progress.visibility = View.VISIBLE
        tvStatus.text = "…"

        val pages = AlbumStore.snapshot()
        val resolver = applicationContext.contentResolver

        Thread {
            val ok = try {
                pages.isNotEmpty() && resolver.openOutputStream(uri, "w")?.use { out ->
                    PdfExporter.export(resolver, pages, out, onProgress = { done, total ->
                        runOnUiThread { tvStatus.text = "$done / $total" }
                    })
                } == true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                button.isEnabled = true
                progress.visibility = View.GONE
                val message = getString(if (ok) R.string.msg_pdf_exported else R.string.msg_export_failed)
                tvStatus.text = message
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}
