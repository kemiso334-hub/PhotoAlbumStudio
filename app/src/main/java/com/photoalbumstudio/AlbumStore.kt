package com.photoalbumstudio

import android.net.Uri
import kotlin.random.Random

/**
 * Single source of truth for the album: selected images (URIs only, low memory),
 * the derived pages, and the per-page layout template.
 *
 * Pages hold exactly [photosPerPage] images (the final page may hold fewer when the
 * selection does not divide evenly). Nothing is duplicated/padded.
 */
object AlbumStore {
    const val DEFAULT_TEMPLATE_ID = 101

    var selectedUris: MutableList<Uri> = mutableListOf()
        private set

    /** Number of images per page. Default 4. */
    var photosPerPage: Int = 4
        set(value) {
            field = value.coerceAtLeast(1)
            rebuild()
        }

    /** When true, every page uses the same template (fixed layout mode). */
    var fixedLayoutMode: Boolean = false

    /** Template id used for all pages when [fixedLayoutMode] is on (0 = random). */
    var fixedTemplateId: Int = 0

    /** Template id assigned to each page index. Adjacent pages never share a template. */
    var pageTemplates: MutableList<Int> = mutableListOf()

    /** Per-page per-slot photo transforms (scale, pan) for manual editing. */
    var pageTransforms: MutableList<MutableList<PhotoTransform>> = mutableListOf()

    /** The rendered pages, each a list of [photosPerPage] URIs (last page may be shorter). */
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

    fun removeFromSelected(index: Int) {
        removeAt(index)
    }

    val selectedCount: Int get() = selectedUris.size
    val estimatedPages: Int
        get() {
            if (selectedUris.isEmpty()) return 0
            return (selectedUris.size + photosPerPage - 1) / photosPerPage
        }

    /** Rebuild pages (photosPerPage images each, no padding) and assign templates. */
    private fun rebuild() {
        pages.clear()
        pageTemplates.clear()
        pageTransforms.clear()
        val n = selectedUris.size
        if (n == 0) return
        val pageCount = estimatedPages
        for (i in 0 until pageCount) {
            val page = mutableListOf<Uri>()
            val start = i * photosPerPage
            val end = minOf(start + photosPerPage, n)
            for (j in start until end) page.add(selectedUris[j])
            pages.add(page.toList())
            val transforms = MutableList(page.size) { idx ->
                val cols = 2
                val rows = if (page.size <= 2) 1 else 2
                val c = idx % cols
                val r = idx / cols
                val w = 1f / cols
                val h = 1f / rows
                PhotoTransform(c * w, r * h, (c + 1) * w, (r + 1) * h)
            }
            pageTransforms.add(transforms)
        }
        assignTemplates(pageCount)
    }

    /** Assign templates so every page uses the default 4-equal layout (id 101). */
    private fun assignTemplates(pageCount: Int) {
        val total = Templates.count
        pageTemplates.clear()
        var prev = -1
        for (i in 0 until pageCount) {
            var cand: Int
            if (fixedLayoutMode && fixedTemplateId != 0) {
                cand = fixedTemplateId
            } else {
                cand = DEFAULT_TEMPLATE_ID
            }
            pageTemplates.add(cand)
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
            var cand: Int
            if (fixedLayoutMode && fixedTemplateId != 0) {
                pageTemplates.add(fixedTemplateId)
                continue
            }
            do {
                cand = Random.nextInt(total)
            } while (cand == prev && total > 1)
            pageTemplates.add(cand)
            prev = cand
        }
    }

    /** Set the layout for all pages (fixed layout mode). */
    fun setFixedLayout(templateId: Int) {
        fixedLayoutMode = true
        fixedTemplateId = templateId
        assignTemplates(pageTemplates.size)
    }

    /** Clear fixed layout mode; restore per-page random assignment. */
    fun clearFixedLayout() {
        fixedLayoutMode = false
        fixedTemplateId = 0
        assignTemplates(pageTemplates.size)
    }

    /** Apply the current (fixed or per-page) layout to every page. */
    fun applyLayouts() {
        assignTemplates(pageTemplates.size)
    }

    fun templateForPage(pageIndex: Int): PageTemplate =
        Templates.byId(pageTemplates.getOrElse(pageIndex) { -1 })

    fun setTemplateForPage(pageIndex: Int, templateId: Int) {
        if (pageIndex in pageTemplates.indices) {
            pageTemplates[pageIndex] = templateId
        }
    }
}
