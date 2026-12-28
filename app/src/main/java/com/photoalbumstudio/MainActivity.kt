package com.photoalbumstudio

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var tvCount: TextView
    private lateinit var tvPages: TextView
    private val REQUEST_PICK = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvCount = findViewById(R.id.tv_selected_count)
        tvPages = findViewById(R.id.tv_estimated_pages)

        val btnSelect = findViewById<Button>(R.id.btn_select_photos)
        val btnCreate = findViewById<Button>(R.id.btn_create_album)
        val btnPreview = findViewById<Button>(R.id.btn_preview_album)
        val btnExport = findViewById<Button>(R.id.btn_export_pdf)
        val btnPrint = findViewById<Button>(R.id.btn_print_album)
        val btnShare = findViewById<Button>(R.id.btn_share_album)

        btnSelect.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            startActivityForResult(intent, REQUEST_PICK)
        }

        val goToPreview = {
            if (AlbumStore.selectedCount < 4) {
                showToast(getString(R.string.msg_select_at_least_four))
            } else {
                startActivity(Intent(this@MainActivity, PreviewActivity::class.java))
            }
        }

        btnCreate.setOnClickListener { goToPreview() }
        btnPreview.setOnClickListener { goToPreview() }

        btnExport.setOnClickListener {
            if (AlbumStore.selectedCount < 4) {
                showToast(getString(R.string.msg_select_at_least_four))
            } else {
                startActivity(Intent(this@MainActivity, PdfExportActivity::class.java))
            }
        }

        btnPrint.setOnClickListener {
            if (AlbumStore.selectedCount < 4) {
                showToast(getString(R.string.msg_select_at_least_four))
            } else {
                PrintHelper.printAlbum(this)
            }
        }

        btnShare.setOnClickListener {
            if (AlbumStore.selectedCount < 4) {
                showToast(getString(R.string.msg_select_at_least_four))
            } else {
                ShareHelper.shareAlbum(this)
            }
        }

        refreshUI()
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK && resultCode == Activity.RESULT_OK) {
            val uris = mutableListOf<Uri>()
            data?.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            } ?: run { data?.data?.let { uris.add(it) } }
            if (uris.isNotEmpty()) {
                AlbumStore.setSelection(uris)
            }
        }
        refreshUI()
    }

    private fun refreshUI() {
        val n = AlbumStore.selectedCount
        tvCount.text = if (n == 0) getString(R.string.no_selection)
            else getString(R.string.selected_count, n)
        tvPages.text = getString(R.string.estimated_pages, AlbumStore.estimatedPages)
        val enabled = n >= 4
        findViewById<Button>(R.id.btn_create_album).isEnabled = enabled
        findViewById<Button>(R.id.btn_preview_album).isEnabled = enabled
        findViewById<Button>(R.id.btn_export_pdf).isEnabled = enabled
        findViewById<Button>(R.id.btn_print_album).isEnabled = enabled
        findViewById<Button>(R.id.btn_share_album).isEnabled = enabled
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
