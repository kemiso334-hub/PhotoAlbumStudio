package com.photoalbumstudio

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class Photo(val uri: Uri, val edit: PhotoTransform = PhotoTransform(), val caption: String = "")

/** Immutable snapshot of one page, safe to hand to a background thread. */
data class AlbumPage(
    val slots: List<Box>,                 // fractions of the page, spacing applied
    val uris: List<Uri>,
    val transforms: List<PhotoTransform>,
    val captions: List<String>,
    val settings: AlbumSettings,
    val isCover: Boolean = false,
    val templateId: Int = Templates.DEFAULT_ID
)

data class AlbumInfo(val id: Int, val name: String)

private data class State(
    val photos: List<Photo> = emptyList(),
    val templates: List<Int> = emptyList(),   // one per content page
    val settings: AlbumSettings = AlbumSettings()
)

/**
 * The open album plus the list of saved albums. Main thread only.
 * Every change replaces an immutable state, which is what makes undo simple.
 */
object AlbumStore {
    private var prefs: SharedPreferences? = null
    private var state = State()
    private val history = History<State>()
    private var albumList = mutableListOf<AlbumInfo>()
    var currentId = 1
        private set

    val selectedUris: List<Uri> get() = state.photos.map { it.uri }
    val selectedCount: Int get() = state.photos.size
    val photos: List<Photo> get() = state.photos
    val settings: AlbumSettings get() = state.settings
    val albums: List<AlbumInfo> get() = albumList
    val canUndo: Boolean get() = history.canUndo

    private val hasCover: Boolean get() = state.settings.cover && state.photos.isNotEmpty()
    private val starts: List<Int>
        get() {
            val result = mutableListOf<Int>()
            var used = 0
            while (used < state.photos.size) {
                result.add(used)
                used += templateAt(result.size - 1).slots.size
            }
            return result
        }

    /** Cover included. */
    val pageCount: Int get() = starts.size + if (hasCover) 1 else 0
    val estimatedPages: Int get() = pageCount

    private fun templateAt(contentPage: Int) =
        Templates.byId(state.templates.getOrElse(contentPage) { Templates.DEFAULT_ID })

    // ---------- pages ----------

    fun page(index: Int): AlbumPage = build(index, starts)

    fun snapshot(): List<AlbumPage> {
        val s = starts
        return (0 until pageCount).map { build(it, s) }
    }

    private fun build(index: Int, starts: List<Int>): AlbumPage {
        val settings = state.settings
        if (hasCover && index == 0) {
            val photo = state.photos.firstOrNull { it.uri.toString() == settings.coverUri }
                ?: state.photos.first()
            val mx = settings.marginMm / settings.size.widthMm
            val my = settings.marginMm / settings.size.heightMm
            return AlbumPage(
                listOf(Box(mx, my, 1f - mx, 0.82f)), listOf(photo.uri), listOf(photo.edit.copy(custom = false)),
                listOf(""), settings, isCover = true
            )
        }
        val content = index - if (hasCover) 1 else 0
        val template = templateAt(content)
        val from = starts[content]
        val list = state.photos.subList(from, minOf(from + template.slots.size, state.photos.size))
        return AlbumPage(
            Layout.place(template.tight, settings.size, settings.marginMm, settings.gapMm),
            list.map { it.uri }, list.map { it.edit }, list.map { it.caption },
            settings, templateId = template.id
        )
    }

    /** Photo index behind a slot, or -1 (cover or empty). */
    private fun indexOf(page: Int, slot: Int): Int {
        if (hasCover && page == 0) return -1
        val start = starts.getOrNull(page - if (hasCover) 1 else 0) ?: return -1
        val i = start + slot
        return if (i in state.photos.indices) i else -1
    }

    // ---------- editing ----------

    /** Remember the current state so the next change can be undone. */
    fun checkpoint() = history.push(state)

    fun undo(): Boolean {
        state = history.pop() ?: return false
        save()
        return true
    }

    private fun change(next: State) {
        if (next == state) return
        checkpoint()
        state = next
        save()
    }

    private inline fun changePhotos(block: MutableList<Photo>.() -> Unit) {
        change(state.copy(photos = state.photos.toMutableList().apply(block)))
    }

    fun setSelection(uris: List<Uri>) = change(state.copy(photos = uris.map { Photo(it) }, templates = emptyList()))
    fun addAll(uris: List<Uri>) = changePhotos { addAll(uris.map { Photo(it) }) }
    fun removeAt(index: Int) { if (index in state.photos.indices) changePhotos { removeAt(index) } }
    fun move(from: Int, to: Int) {
        if (from in state.photos.indices && to in state.photos.indices) changePhotos { add(to, removeAt(from)) }
    }
    fun replaceAt(index: Int, uri: Uri) {
        if (index in state.photos.indices) changePhotos { this[index] = Photo(uri, caption = this[index].caption) }
    }
    fun setCaption(index: Int, text: String) {
        if (index in state.photos.indices) changePhotos { this[index] = this[index].copy(caption = text) }
    }
    fun indexForSlot(page: Int, slot: Int): Int = indexOf(page, slot)

    fun swapSlots(page: Int, a: Int, b: Int) {
        val i = indexOf(page, a)
        val j = indexOf(page, b)
        if (i < 0 || j < 0 || i == j) return
        changePhotos {
            // Frames belong to the old slots, so let both photos fit their new ones.
            val first = this[i]
            this[i] = this[j].copy(edit = this[j].edit.copy(custom = false))
            this[j] = first.copy(edit = first.edit.copy(custom = false))
        }
    }

    /** Used while dragging: no undo step per movement; call [save] afterwards. */
    fun setTransform(page: Int, slot: Int, transform: PhotoTransform) {
        val i = indexOf(page, slot)
        if (i < 0) return
        state = state.copy(photos = state.photos.toMutableList().apply { this[i] = this[i].copy(edit = transform) })
    }

    fun setTemplateForPage(page: Int, templateId: Int) {
        val content = page - if (hasCover) 1 else 0
        if (content !in starts.indices) return
        val list = MutableList(maxOf(state.templates.size, content + 1)) {
            state.templates.getOrElse(it) { Templates.DEFAULT_ID }
        }
        list[content] = templateId
        change(state.copy(templates = list))
    }

    fun shuffleTemplates() {
        val result = mutableListOf<Int>()
        var used = 0
        while (used < state.photos.size) {
            val id = Templates.all.map { it.id }.filter { it != result.lastOrNull() }.random()
            result.add(id)
            used += Templates.byId(id).slots.size
        }
        change(state.copy(templates = result))
    }

    /** [aspects] must match [photos] in order. */
    fun autoLayout(aspects: List<Float>) {
        if (aspects.size != state.photos.size || aspects.isEmpty()) return
        val size = state.settings.size
        val plan = AutoLayout.plan(
            aspects, Templates.all.associate { it.id to it.tight }, size.widthMm / size.heightMm
        )
        change(state.copy(
            photos = plan.order.map { state.photos[it].let { p -> p.copy(edit = p.edit.copy(custom = false)) } },
            templates = plan.templates
        ))
    }

    fun updateSettings(settings: AlbumSettings) = change(state.copy(settings = settings))

    // ---------- albums ----------

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("album", Context.MODE_PRIVATE)
        prefs = p
        try {
            val index = JSONObject(p.getString("index", null) ?: "{}")
            val array = index.optJSONArray("albums") ?: JSONArray()
            for (i in 0 until array.length()) {
                val a = array.getJSONObject(i)
                albumList.add(AlbumInfo(a.getInt("id"), a.getString("name")))
            }
            currentId = index.optInt("current", 1)
        } catch (_: Exception) {
            albumList.clear()
        }
        if (albumList.isEmpty()) {
            // First run, or an album saved by the previous version under "state".
            currentId = 1
            albumList.add(AlbumInfo(1, "ألبوم 1"))
            p.getString("state", null)?.let { p.edit().putString(key(1), it).remove("state").apply() }
            saveIndex()
        }
        state = load(currentId)
    }

    fun newAlbum(name: String) {
        save()
        val id = (albumList.maxOfOrNull { it.id } ?: 0) + 1
        albumList.add(AlbumInfo(id, name))
        currentId = id
        state = State()
        history.clear()
        save()
        saveIndex()
    }

    fun openAlbum(id: Int) {
        if (albumList.none { it.id == id } || id == currentId) return
        save()
        currentId = id
        state = load(id)
        history.clear()
        saveIndex()
    }

    fun renameAlbum(id: Int, name: String) {
        val i = albumList.indexOfFirst { it.id == id }
        if (i >= 0) { albumList[i] = AlbumInfo(id, name); saveIndex() }
    }

    fun deleteAlbum(id: Int) {
        if (albumList.size < 2) return
        albumList.removeAll { it.id == id }
        prefs?.edit()?.remove(key(id))?.apply()
        if (id == currentId) {
            currentId = albumList.first().id
            state = load(currentId)
            history.clear()
        }
        saveIndex()
    }

    /** Photos any album (or undo step) of the open album may still need. */
    fun referencedUris(): Set<Uri> {
        val result = selectedUris.toMutableSet()
        for (a in albumList) if (a.id != currentId) result.addAll(load(a.id).photos.map { it.uri })
        return result
    }

    // ---------- storage ----------

    private fun key(id: Int) = "album_$id"

    private fun saveIndex() {
        val array = JSONArray()
        albumList.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)) }
        prefs?.edit()?.putString("index", JSONObject().put("albums", array).put("current", currentId).toString())?.apply()
    }

    fun save() {
        val store = prefs ?: return
        val photos = JSONArray()
        for (p in state.photos) {
            val t = p.edit
            val values = JSONArray()
            floatArrayOf(t.l, t.t, t.r, t.b, t.rotation, t.cropL, t.cropT, t.cropR, t.cropB)
                .forEach { values.put(it.toDouble()) }
            photos.put(JSONObject().put("uri", p.uri.toString()).put("values", values)
                .put("flipH", t.flipH).put("flipV", t.flipV).put("custom", t.custom)
                .put("caption", p.caption))
        }
        val templates = JSONArray()
        state.templates.forEach { templates.put(it) }
        val s = state.settings
        val settings = JSONObject().put("title", s.title).put("cover", s.cover).put("coverUri", s.coverUri)
            .put("size", s.size.name).put("background", s.background).put("margin", s.marginMm.toDouble())
            .put("gap", s.gapMm.toDouble()).put("quality", s.quality.name)
        val json = JSONObject().put("photos", photos).put("templates", templates).put("settings", settings)
        store.edit().putString(key(currentId), json.toString()).apply()
    }

    private fun load(id: Int): State {
        val text = prefs?.getString(key(id), null) ?: return State()
        return try {
            val json = JSONObject(text)
            val array = json.getJSONArray("photos")
            val photos = (0 until array.length()).map { i ->
                val p = array.getJSONObject(i)
                val v = p.getJSONArray("values")
                fun f(k: Int) = v.getDouble(k).toFloat()
                Photo(
                    Uri.parse(p.getString("uri")),
                    PhotoTransform(
                        l = f(0), t = f(1), r = f(2), b = f(3), rotation = f(4),
                        cropL = f(5), cropT = f(6), cropR = f(7), cropB = f(8),
                        flipH = p.getBoolean("flipH"), flipV = p.getBoolean("flipV"),
                        custom = p.getBoolean("custom")
                    ),
                    p.optString("caption", "")
                )
            }
            val t = json.getJSONArray("templates")
            val templates = (0 until t.length()).map { t.getInt(it) }
            val s = json.optJSONObject("settings") ?: JSONObject()
            val d = AlbumSettings()
            val settings = AlbumSettings(
                title = s.optString("title", d.title),
                cover = s.optBoolean("cover", d.cover),
                coverUri = s.optString("coverUri", d.coverUri),
                size = PageSize.values().firstOrNull { it.name == s.optString("size") } ?: d.size,
                background = s.optInt("background", d.background),
                marginMm = s.optDouble("margin", d.marginMm.toDouble()).toFloat(),
                gapMm = s.optDouble("gap", d.gapMm.toDouble()).toFloat(),
                quality = Quality.values().firstOrNull { it.name == s.optString("quality") } ?: d.quality
            )
            State(photos, templates, settings)
        } catch (_: Exception) {
            State()
        }
    }
}
