package com.photoalbumstudio

import android.net.Uri
import kotlin.random.Random

/**
 * Single source of truth for the album: selected images (URIs only, low memory),
 * the derived pages (exactly four images each), and the per-page layout template.
 */
object AlbumStore {
    var selectedUris: MutableList<Uri> = mutableListOf()
        private set

    /** Template id assigned to each page index. Adjacent pages never share a template. */
    var pageTemplates: MutableList<Int> = mutableListOf()

    /** The rendered pages, each a list of exactly four URIs (last page padded by repetition). */
    var pages: MutableList<List<Uri>> = mutableListOf()

    fun setSelection(uris: List<Uri>) {
        selectedUris.clear()
        selectedUris.addAll(uris)
        rebuild()
    }

    fun add(uri: Uri) {
        selectedUris.add(uri)
        rebuild()
    }

    fun removeAt(index: Int) {
        if (index in selectedUris.indices) {
            selectedUris.removeAt(index)
            rebuild()
        }
    }

    fun move(from: Int, to: Int) {
        if (from in selectedUris.indices && to in selectedUris.indices && from != to) {
            val item = selectedUris.removeAt(from)
            selectedUris.add(to, item)
            rebuild()
        }
    }

    fun replaceAt(index: Int, uri: Uri) {
        if (index in selectedUris.indices) {
            selectedUris[index] = uri
            rebuild()
        }
    }

    fun clear() {
        selectedUris.clear()
        rebuild()
    }

    val selectedCount: Int get() = selectedUris.size
    val estimatedPages: Int get() = if (selectedUris.isEmpty()) 0 else (selectedUris.size + 3) / 4

    /** Rebuild pages (exactly four images per page) and assign non-repeating adjacent templates. */
    private fun rebuild() {
        pages.clear()
        pageTemplates.clear()
        val n = selectedUris.size
        if (n == 0) return
        val pageCount = (n + 3) / 4
        for (i in 0 until pageCount) {
            val page = mutableListOf<Uri>()
            for (j in 0 until 4) {
                val srcIndex = i * 4 + j
                page.add(selectedUris[if (srcIndex < n) srcIndex else n - 1])
            }
            pages.add(page.toList())
        }
        assignTemplates(pageCount)
    }

    /** Assign templates so no two adjacent pages share the same layout. */
    private fun assignTemplates(pageCount: Int) {
        val total = Templates.count
        pageTemplates.clear()
        var prev = -1
        for (i in 0 until pageCount) {
            var cand = Random.nextInt(total)
            while (cand == prev && total > 1) {
                cand = Random.nextInt(total)
            }
            pageTemplates.add(Templates.byId(cand).id)
            prev = cand
        }
    }

    /** Shuffle layouts across the album, keeping adjacent pages different. */
    fun shuffleTemplates() {
        val n = pages.size
        if (n == 0) return
        val total = Templates.count
        pageTemplates.clear()
        var prev = -1
        for (i in 0 until n) {
            var cand = Random.nextInt(total)
            while (cand == prev && total > 1) {
                cand = Random.nextInt(total)
            }
            pageTemplates.add(Templates.byId(cand).id)
            prev = cand
        }
    }

    fun templateForPage(pageIndex: Int): PageTemplate =
        Templates.byId(pageTemplates.getOrElse(pageIndex) { -1 })

    fun setTemplateForPage(pageIndex: Int, templateId: Int) {
        if (pageIndex in pageTemplates.indices) {
            pageTemplates[pageIndex] = templateId
        }
    }
}
