package com.photoalbumstudio

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class PreviewActivity : Activity() {

    private lateinit var rvPages: RecyclerView
    private lateinit var adapter: PageAdapter
    private lateinit var tvPageCount: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_preview)

        findViewById<TextView>(R.id.btn_back).setOnClickListener { finish() }

        tvPageCount = findViewById(R.id.tv_page_count)
        rvPages = findViewById(R.id.rv_pages)
        rvPages.layoutManager = GridLayoutManager(this, 2)
        adapter = PageAdapter()
        rvPages.adapter = adapter

        findViewById<Button>(R.id.btn_shuffle).setOnClickListener {
            AlbumStore.shuffleTemplates()
            adapter.notifyDataSetChanged()
            showToast(getString(R.string.msg_layouts_shuffled))
        }

        findViewById<Button>(R.id.btn_export_pdf).setOnClickListener {
            startActivity(Intent(this@PreviewActivity, PdfExportActivity::class.java))
        }
        findViewById<Button>(R.id.btn_print_album).setOnClickListener {
            PrintHelper.printAlbum(this)
        }
        findViewById<Button>(R.id.btn_share_album).setOnClickListener {
            ShareHelper.shareAlbum(this)
        }

        refreshHeader()
    }

    override fun onResume() {
        super.onResume()
        adapter.notifyDataSetChanged()
        refreshHeader()
    }

    private fun refreshHeader() {
        tvPageCount.text = getString(R.string.estimated_pages, AlbumStore.estimatedPages)
    }

    inner class PageAdapter : RecyclerView.Adapter<PageAdapter.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_page, parent, false)
            return ViewHolder(v)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val page = AlbumStore.pages[position]
            val template = AlbumStore.templateForPage(position)
            holder.preview.setPage(page, template)
            holder.tvNumber.text = getString(R.string.page_label, position + 1)
            holder.itemView.setOnClickListener {
                showLayoutPicker(position)
            }
        }

        override fun getItemCount() = AlbumStore.pages.size

        inner class ViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val preview: PagePreviewView = v.findViewById(R.id.page_preview)
            val tvNumber: TextView = v.findViewById(R.id.tv_page_number)
        }
    }

    private fun showLayoutPicker(pageIndex: Int) {
        val names = Templates.all.map { it.name }.toTypedArray()
        val currentId = AlbumStore.templateForPage(pageIndex).id
        var checked = 0
        for ((i, t) in Templates.all.withIndex()) {
            if (t.id == currentId) { checked = i; break }
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.change_layout))
            .setSingleChoiceItems(names, checked) { dialog, which ->
                AlbumStore.setTemplateForPage(pageIndex, Templates.all[which].id)
                adapter.notifyItemChanged(pageIndex)
                dialog.dismiss()
                showToast(getString(R.string.msg_layout_applied))
            }
            .setPositiveButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
