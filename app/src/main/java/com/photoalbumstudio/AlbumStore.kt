package com.photoalbumstudio

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Immutable snapshot of one page, safe to hand to a background thread. */
data class AlbumPage(
    val template: PageTemplate,
    val uris: List<Uri>,
    val transforms: List<PhotoTransform>
)

/**
 * Single source of truth for the album. Edits belong to the photo (not to a page
 * position), so they follow it when layouts change. Each page holds as many photos
 * as its template has slots. The album is saved so it survives process death.
 */
object AlbumStore {
    private const val PREFS = "album"
    private const val KEY = "state"

    private var prefs: SharedPreferences? = null

    private val selected = mutableListOf<Uri>()
    private val edits = mutableListOf<PhotoTransform>()   // parallel to [selected]
    private val pageTemplates = mutableListOf<Int>()
    private val pageStarts = mutableListOf<Int>()         // first photo index of each page

    val selectedUris: List<Uri> get() = selected
    val selectedCount: Int get() = selected.size
    val pageCount: Int get() = pageStarts.size
    val estimatedPages: Int get() = pageCount

    /** Load the saved album once. Safe to call from every entry point. */
    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        restore()
    }

    fun setSelection(uris: List<Uri>) {
        selected.clear()
        selected.addAll(uris)
        edits.clear()
        repeat(uris.size) { edits.add(PhotoTransform()) }
        pageTemplates.clear()
        rebuild()
        save()
    }

    fun add(uri: Uri) {
        selected.add(uri)
        edits.add(PhotoTransform())
        rebuild()
        save()
    }

    fun removeAt(index: Int) {
        if (index !in selected.indices) return
        selected.removeAt(index)
        edits.removeAt(index)
        rebuild()
        save()
    }

    fun move(from: Int, to: Int) {
        if (from !in selected.indices || to !in selected.indices || from == to) return
        selected.add(to, selected.removeAt(from))
        edits.add(to, edits.removeAt(from))
        rebuild()
        save()
    }

    fun replaceAt(index: Int, uri: Uri) {
        if (index !in selected.indices) return
        selected[index] = uri
        edits[index] = PhotoTransform()
        save()
    }

    fun clear() = setSelection(emptyList())

    fun page(index: Int): AlbumPage {
        val template = Templates.byId(pageTemplates[index])
        val start = pageStarts[index]
        val end = minOf(start + template.slots.size, selected.size)
        return AlbumPage(
            template,
            selected.subList(start, end).toList(),
            edits.subList(start, end).toList()
        )
    }

    fun snapshot(): List<AlbumPage> = (0 until pageCount).map { page(it) }

    /** Store an edit in memory; call [save] when the gesture or screen ends. */
    fun setTransform(pageIndex: Int, slot: Int, transform: PhotoTransform) {
        val i = (pageStarts.getOrNull(pageIndex) ?: return) + slot
        if (i in edits.indices) edits[i] = transform
    }

    /** Change one page's layout; later photos reflow automatically. */
    fun setTemplateForPage(pageIndex: Int, templateId: Int) {
        if (pageIndex !in pageTemplates.indices) return
        pageTemplates[pageIndex] = templateId
        rebuild()
        save()
    }

    /** Random layouts, never the same one on two adjacent pages. */
    fun shuffleTemplates() {
        val ids = Templates.all.map { it.id }
        pageTemplates.clear()
        var used = 0
        var previous = -1
        while (used < selected.size) {
            val id = ids.filter { it != previous }.random()
            pageTemplates.add(id)
            used += Templates.byId(id).slots.size
            previous = id
        }
        rebuild()
        save()
    }

    private fun rebuild() {
        pageStarts.clear()
        var used = 0
        while (used < selected.size) {
            val page = pageStarts.size
            if (page >= pageTemplates.size) pageTemplates.add(Templates.DEFAULT_ID)
            pageStarts.add(used)
            used += Templates.byId(pageTemplates[page]).slots.size
        }
        while (pageTemplates.size > pageStarts.size) pageTemplates.removeAt(pageTemplates.size - 1)
    }

    fun save() {
        val store = prefs ?: return
        val photos = JSONArray()
        for (i in selected.indices) {
            val t = edits[i]
            val values = floatArrayOf(t.l, t.t, t.r, t.b, t.rotation, t.cropL, t.cropT, t.cropR, t.cropB)
            val array = JSONArray()
            values.forEach { array.put(it.toDouble()) }
            photos.put(
                JSONObject()
                    .put("uri", selected[i].toString())
                    .put("values", array)
                    .put("flipH", t.flipH)
                    .put("flipV", t.flipV)
                    .put("custom", t.custom)
            )
        }
        val templates = JSONArray()
        pageTemplates.forEach { templates.put(it) }
        val state = JSONObject().put("photos", photos).put("templates", templates)
        store.edit().putString(KEY, state.toString()).apply()
    }

    private fun restore() {
        val text = prefs?.getString(KEY, null) ?: return
        try {
            val state = JSONObject(text)
            val photos = state.getJSONArray("photos")
            for (i in 0 until photos.length()) {
                val p = photos.getJSONObject(i)
                val v = p.getJSONArray("values")
                fun f(k: Int) = v.getDouble(k).toFloat()
                selected.add(Uri.parse(p.getString("uri")))
                edits.add(
                    PhotoTransform(
                        l = f(0), t = f(1), r = f(2), b = f(3), rotation = f(4),
                        cropL = f(5), cropT = f(6), cropR = f(7), cropB = f(8),
                        flipH = p.getBoolean("flipH"), flipV = p.getBoolean("flipV"),
                        custom = p.getBoolean("custom")
                    )
                )
            }
            val templates = state.getJSONArray("templates")
            for (i in 0 until templates.length()) pageTemplates.add(templates.getInt(i))
        } catch (_: Exception) {
            selected.clear()
            edits.clear()
            pageTemplates.clear()
        }
        rebuild()
    }
}
