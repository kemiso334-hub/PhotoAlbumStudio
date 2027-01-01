package com.photoalbumstudio

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.util.concurrent.Executors

/** Screens built in code, so no XML or manifest changes are needed. */
object StudioUi {

    fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()

    fun button(context: Context, label: String, action: () -> Unit) = Button(context).apply {
        text = label
        setAllCaps(false)
        setOnClickListener { action() }
    }

    /** Put a scrollable row of buttons above the activity's XML layout. */
    fun addToolbar(activity: Activity, actions: List<Pair<String, () -> Unit>>) {
        val content = activity.findViewById(android.R.id.content) as ViewGroup
        val original = content.getChildAt(0) ?: return
        content.removeView(original)
        val row = LinearLayout(activity)
        actions.forEach { (label, action) -> row.addView(button(activity, label, action)) }
        val column = LinearLayout(activity)
        column.orientation = LinearLayout.VERTICAL
        column.addView(HorizontalScrollView(activity).apply { addView(row) })
        column.addView(original, LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(column)
    }

    fun askText(context: Context, title: String, value: String, done: (String) -> Unit) {
        val input = EditText(context)
        input.setText(value)
        AlertDialog.Builder(context).setTitle(title).setView(input)
            .setPositiveButton("حفظ") { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton("إلغاء", null).show()
    }

    // ---------- photo order ----------

    /** [replace] and [add] open the system picker; call the returned function to refresh. */
    fun managePhotos(activity: Activity, add: () -> Unit, replace: (Int) -> Unit, closed: () -> Unit): () -> Unit {
        val dialog = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        val loader = Executors.newSingleThreadExecutor()
        val list = ListView(activity)

        val adapter = object : BaseAdapter() {
            override fun getCount() = AlbumStore.selectedCount
            override fun getItem(position: Int) = position
            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = LinearLayout(activity)
                row.setGravity(Gravity.CENTER_VERTICAL)
                val photo = AlbumStore.photos[position]
                val image = ImageView(activity)
                image.tag = photo.uri
                row.addView(image, dp(activity, 72), dp(activity, 72))
                val resolver = activity.applicationContext.contentResolver
                val side = dp(activity, 72)
                loader.execute {
                    val bmp = ImageUtil.decodeSampledBitmap(resolver, photo.uri, side)
                    image.post { image.setImageBitmap(bmp) }
                }
                fun act(label: String, action: () -> Unit) {
                    val b = button(activity, label) { action(); notifyDataSetChanged() }
                    b.minWidth = 0
                    b.minimumWidth = 0
                    row.addView(b, dp(activity, 48), -2)
                }
                val number = button(activity, "${position + 1}") {
                    askText(activity, "انقل إلى الموضع", "${position + 1}") {
                        val to = it.toIntOrNull() ?: return@askText
                        AlbumStore.move(position, (to - 1).coerceIn(0, AlbumStore.selectedCount - 1))
                        notifyDataSetChanged()
                    }
                }
                row.addView(number, dp(activity, 56), -2)
                act("▲") { AlbumStore.move(position, position - 1) }
                act("▼") { AlbumStore.move(position, position + 1) }
                act("⋮") {
                    val items = arrayOf("استبدال", "حذف", "تعليق", "اجعلها صورة الغلاف")
                    AlertDialog.Builder(activity).setItems(items) { _, which ->
                        when (which) {
                            0 -> replace(position)
                            1 -> AlbumStore.removeAt(position)
                            2 -> askText(activity, "تعليق الصورة", photo.caption) {
                                AlbumStore.setCaption(position, it); notifyDataSetChanged()
                            }
                            3 -> AlbumStore.updateSettings(
                                AlbumStore.settings.copy(cover = true, coverUri = photo.uri.toString()))
                        }
                        notifyDataSetChanged()
                    }.show()
                }
                return row
            }
        }
        list.adapter = adapter

        val bar = LinearLayout(activity)
        bar.addView(button(activity, "إضافة صور", add))
        bar.addView(button(activity, "تراجع") { AlbumStore.undo(); adapter.notifyDataSetChanged() })
        bar.addView(button(activity, "تم") { dialog.dismiss() })
        val column = LinearLayout(activity)
        column.orientation = LinearLayout.VERTICAL
        column.addView(bar)
        column.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(column)
        dialog.setOnDismissListener { loader.shutdownNow(); closed() }
        dialog.show()
        return { adapter.notifyDataSetChanged() }
    }

    // ---------- albums ----------

    fun albums(activity: Activity, changed: () -> Unit) {
        val albums = AlbumStore.albums.toList()
        val names = albums.map { (if (it.id == AlbumStore.currentId) "● " else "") + it.name }.toTypedArray()
        val current = albums.first { it.id == AlbumStore.currentId }
        AlertDialog.Builder(activity).setTitle("الألبومات")
            .setItems(names) { _, i -> AlbumStore.openAlbum(albums[i].id); changed() }
            .setPositiveButton("ألبوم جديد") { _, _ ->
                askText(activity, "اسم الألبوم (مثلاً اسم الزبون)", "") {
                    AlbumStore.newAlbum(it.ifBlank { "ألبوم ${albums.size + 1}" }); changed()
                }
            }
            .setNeutralButton("تسمية الحالي") { _, _ ->
                askText(activity, "اسم الألبوم", current.name) {
                    if (it.isNotBlank()) AlbumStore.renameAlbum(current.id, it); changed()
                }
            }
            .setNegativeButton("حذف الحالي") { _, _ ->
                if (albums.size < 2) {
                    Toast.makeText(activity, "لا يمكن حذف الألبوم الوحيد", Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(activity).setMessage("حذف \"${current.name}\" نهائياً؟")
                        .setPositiveButton("حذف") { _, _ -> AlbumStore.deleteAlbum(current.id); changed() }
                        .setNegativeButton("إلغاء", null).show()
                }
            }
            .show()
    }

    // ---------- settings ----------

    fun settings(activity: Activity, changed: () -> Unit) {
        val s = AlbumStore.settings
        val column = LinearLayout(activity)
        column.orientation = LinearLayout.VERTICAL
        val pad = dp(activity, 16)
        column.setPadding(pad, pad, pad, pad)
        fun label(text: String) = TextView(activity).also { it.text = text; column.addView(it) }
        fun choice(title: String, items: List<String>, selected: Int): Spinner {
            label(title)
            val spinner = Spinner(activity)
            spinner.adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, items)
            spinner.setSelection(selected)
            column.addView(spinner)
            return spinner
        }
        fun slider(title: String, max: Int, value: Int): SeekBar {
            val caption = label("$title: $value مم")
            val bar = SeekBar(activity)
            bar.max = max
            bar.progress = value
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { caption.text = "$title: $p مم" }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
            column.addView(bar)
            return bar
        }

        val title = EditText(activity)
        title.hint = "عنوان الغلاف"
        title.setText(s.title)
        column.addView(title)
        val cover = CheckBox(activity)
        cover.text = "صفحة غلاف"
        cover.isChecked = s.cover
        column.addView(cover)
        val size = choice("مقاس الصفحة", PageSize.values().map { it.label }, s.size.ordinal)
        val colors = listOf("أبيض" to Color.WHITE, "أسود" to Color.BLACK, "عاجي" to 0xFFFFF8E7.toInt(),
            "رمادي" to 0xFFE0E0E0.toInt(), "كحلي" to 0xFF14213D.toInt())
        val color = choice("لون الخلفية", colors.map { it.first },
            colors.indexOfFirst { it.second == s.background }.coerceAtLeast(0))
        val margin = slider("الهوامش", 25, s.marginMm.toInt())
        val gap = slider("المسافة بين الصور", 12, s.gapMm.toInt())
        val quality = choice("جودة PDF", Quality.values().map { it.label }, s.quality.ordinal)

        AlertDialog.Builder(activity).setTitle("إعدادات الألبوم")
            .setView(ScrollView(activity).apply { addView(column) })
            .setPositiveButton("تطبيق") { _, _ ->
                AlbumStore.updateSettings(s.copy(
                    title = title.text.toString().trim(), cover = cover.isChecked,
                    size = PageSize.values()[size.selectedItemPosition],
                    background = colors[color.selectedItemPosition].second,
                    marginMm = margin.progress.toFloat(), gapMm = gap.progress.toFloat(),
                    quality = Quality.values()[quality.selectedItemPosition]
                ))
                changed()
            }
            .setNegativeButton("إلغاء", null).show()
    }

    // ---------- layout thumbnails ----------

    private class Thumbnail(context: Context, val template: PageTemplate, val selected: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val w = MeasureSpec.getSize(widthSpec)
            val size = AlbumStore.settings.size
            setMeasuredDimension(w, (w * size.heightMm / size.widthMm).toInt())
        }

        override fun onDraw(canvas: Canvas) {
            val pad = dp(context, 6).toFloat()
            val page = RectF(pad, pad, width - pad, height - pad)
            paint.color = if (selected) 0xFF0B6E6E.toInt() else 0xFFCCCCCC.toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.color = Color.WHITE
            canvas.drawRect(page, paint)
            paint.color = 0xFF90A4AE.toInt()
            for (slot in Layout.place(template.tight, AlbumStore.settings.size, 6f, 5f)) {
                canvas.drawRect(PageRenderer.slotRect(page, slot), paint)
            }
        }
    }

    fun layoutPicker(activity: Activity, currentId: Int, picked: (Int) -> Unit) {
        val grid = GridView(activity)
        grid.numColumns = 3
        grid.adapter = object : BaseAdapter() {
            override fun getCount() = Templates.all.size
            override fun getItem(position: Int) = Templates.all[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                Thumbnail(activity, Templates.all[position], Templates.all[position].id == currentId)
        }
        val dialog = AlertDialog.Builder(activity).setTitle("اختر التخطيط").setView(grid)
            .setNegativeButton("إلغاء", null).create()
        grid.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            picked(Templates.all[position].id)
        }
        dialog.show()
    }

    /** Read photo shapes in the background, then apply matching layouts. */
    fun autoLayout(activity: Activity, done: () -> Unit) {
        val uris = AlbumStore.selectedUris
        val album = AlbumStore.currentId
        val resolver = activity.applicationContext.contentResolver
        val wait = AlertDialog.Builder(activity).setMessage("جارٍ التوزيع…").setCancelable(false).show()
        Thread {
            val aspects = uris.map { ImageUtil.aspect(resolver, it) }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                wait.dismiss()
                if (album == AlbumStore.currentId && uris == AlbumStore.selectedUris) AlbumStore.autoLayout(aspects)
                done()
            }
        }.start()
    }
}
