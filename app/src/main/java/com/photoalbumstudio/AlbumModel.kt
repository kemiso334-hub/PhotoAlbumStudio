package com.photoalbumstudio

import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.ln

// Pure logic with no Android dependencies, so it can be tested on a computer.

/** A rectangle; templates use fractions of the page (0..1). */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

enum class PageSize(val label: String, val widthMm: Float, val heightMm: Float) {
    A4("A4", 210f, 297f),
    A5("A5", 148f, 210f),
    SQUARE("مربع 21×21", 210f, 210f);

    val widthPt: Float get() = widthMm * 72f / 25.4f
    val heightPt: Float get() = heightMm * 72f / 25.4f
}

enum class Quality(val label: String, val dpi: Int, val jpeg: Int) {
    SHARE("للمشاركة (ملف صغير)", 150, 80),
    PRINT("للطباعة", 250, 92),
    STUDIO("استوديو 300 DPI", 300, 95)
}

data class AlbumSettings(
    val title: String = "",
    val cover: Boolean = false,
    val coverUri: String = "",
    val size: PageSize = PageSize.A4,
    val background: Int = -1,          // ARGB, -1 = white
    val marginMm: Float = 0f,
    val gapMm: Float = 3f,
    val quality: Quality = Quality.PRINT
)

object Layout {

    /**
     * Stretch a template to fill the page and close its built-in gaps, so that
     * the user's margin and gap settings are the only spacing.
     */
    fun tighten(slots: List<Box>): List<Box> {
        val x = snap(slots.flatMap { listOf(it.left, it.right) })
        val y = snap(slots.flatMap { listOf(it.top, it.bottom) })
        return slots.map { Box(x.getValue(it.left), y.getValue(it.top), x.getValue(it.right), y.getValue(it.bottom)) }
    }

    /** Merge nearly equal edges, then rescale so the outer edges are 0 and 1. */
    private fun snap(edges: List<Float>): Map<Float, Float> {
        val groups = mutableListOf<MutableList<Float>>()
        for (e in edges.distinct().sorted()) {
            val group = groups.lastOrNull()
            if (group != null && e - group.first() <= 0.065f) group.add(e) else groups.add(mutableListOf(e))
        }
        val centers = groups.map { it.average().toFloat() }
        val min = centers.first()
        val span = (centers.last() - min).takeIf { it > 0f } ?: 1f
        return groups.indices.flatMap { i -> groups[i].map { it to (centers[i] - min) / span } }.toMap()
    }

    /** Place tight template slots on a page, applying margin and gap in millimetres. */
    fun place(slots: List<Box>, size: PageSize, marginMm: Float, gapMm: Float): List<Box> {
        val mx = marginMm / size.widthMm
        val my = marginMm / size.heightMm
        val gx = gapMm / 2f / size.widthMm
        val gy = gapMm / 2f / size.heightMm
        return slots.map {
            Box(
                mx + it.left * (1 - 2 * mx) + if (it.left > 0.001f) gx else 0f,
                my + it.top * (1 - 2 * my) + if (it.top > 0.001f) gy else 0f,
                mx + it.right * (1 - 2 * mx) - if (it.right < 0.999f) gx else 0f,
                my + it.bottom * (1 - 2 * my) - if (it.bottom < 0.999f) gy else 0f
            )
        }
    }
}

/** Picks layouts that suit the photos' orientation. */
object AutoLayout {

    /** [order] lists photo indexes in slot order; [templates] is one id per page. */
    data class Plan(val order: List<Int>, val templates: List<Int>)

    /**
     * [aspects] = width/height of every photo. [templates] maps id to tight slots.
     * Photos may change places within a page, never across pages.
     */
    fun plan(aspects: List<Float>, templates: Map<Int, List<Box>>, pageAspect: Float): Plan {
        val order = mutableListOf<Int>()
        val ids = mutableListOf<Int>()
        val used = mutableMapOf<Int, Int>()
        var start = 0
        // Layouts that leave large parts of the page empty are for manual use only.
        val full = templates.filterValues { slots -> slots.sumOf { (it.width * it.height).toDouble() } >= 0.75 }
        while (start < aspects.size) {
            val left = aspects.size - start
            var bestScore = Float.MAX_VALUE
            var bestId = -1
            var bestOrder = listOf<Int>()
            for ((id, slots) in full) {
                val n = slots.size
                // Never leave empty slots if a smaller layout exists.
                if (n > left && full.values.any { it.size <= left }) continue
                val photos = (start until start + minOf(n, left)).toList()
                val (fit, arranged) = bestArrangement(photos, slots, aspects, pageAspect)
                var score = fit
                if (id == ids.lastOrNull()) score += 0.5f
                score += 0.04f * (used[id] ?: 0)
                if (n == 1) score += 0.8f          // avoid an album of single photos
                if (n > 4) score += 0.1f
                if (score < bestScore) { bestScore = score; bestId = id; bestOrder = arranged }
            }
            ids.add(bestId)
            used[bestId] = (used[bestId] ?: 0) + 1
            order.addAll(bestOrder)
            start += bestOrder.size
        }
        return Plan(order, ids)
    }

    private fun bestArrangement(
        photos: List<Int>, slots: List<Box>, aspects: List<Float>, pageAspect: Float
    ): Pair<Float, List<Int>> {
        var best = Float.MAX_VALUE
        var result = photos
        fun visit(chosen: List<Int>, rest: List<Int>, cost: Float) {
            if (cost >= best) return
            if (rest.isEmpty()) { best = cost; result = chosen; return }
            val slot = slots[chosen.size]
            val slotAspect = slot.width * pageAspect / slot.height
            for (p in rest) visit(chosen + p, rest - p, cost + abs(ln(aspects[p] / slotAspect)))
        }
        visit(emptyList(), photos, 0f)
        return best / photos.size to result
    }
}

/** Bounded undo stack of immutable states. */
class History<T>(private val limit: Int = 50) {
    private val stack = ArrayDeque<T>()
    val canUndo: Boolean get() = stack.isNotEmpty()
    fun push(state: T) {
        if (stack.lastOrNull() == state) return
        stack.addLast(state)
        if (stack.size > limit) stack.removeFirst()
    }
    fun pop(): T? = stack.removeLastOrNull()
    fun clear() = stack.clear()
}

/**
 * Streaming PDF made of one JPEG per page. Only the current page is ever held in
 * memory, so album length is not limited by RAM.
 */
class JpegPdf(private val out: OutputStream) {
    private var position = 0L
    private val offsets = sortedMapOf<Int, Long>()
    private val pages = mutableListOf<Int>()
    private var next = 3                       // 1 = catalog, 2 = page tree

    init { write("%PDF-1.4\n") }

    private fun write(bytes: ByteArray) { out.write(bytes); position += bytes.size }
    private fun write(text: String) = write(text.toByteArray(Charsets.US_ASCII))

    private fun obj(number: Int, dictionary: String, stream: ByteArray? = null) {
        offsets[number] = position
        write("$number 0 obj\n$dictionary\n")
        if (stream != null) { write("stream\n"); write(stream); write("\nendstream\n") }
        write("endobj\n")
    }

    fun addPage(jpeg: ByteArray, pixelW: Int, pixelH: Int, widthPt: Float, heightPt: Float) {
        val image = next++
        val content = next++
        val page = next++
        obj(image, "<< /Type /XObject /Subtype /Image /Width $pixelW /Height $pixelH " +
            "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>", jpeg)
        val draw = "q $widthPt 0 0 $heightPt 0 0 cm /Im0 Do Q".toByteArray(Charsets.US_ASCII)
        obj(content, "<< /Length ${draw.size} >>", draw)
        obj(page, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $widthPt $heightPt] " +
            "/Resources << /XObject << /Im0 $image 0 R >> >> /Contents $content 0 R >>")
        pages.add(page)
    }

    fun finish() {
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, "<< /Type /Pages /Count ${pages.size} /Kids [${pages.joinToString(" ") { "$it 0 R" }}] >>")
        val xref = position
        write("xref\n0 $next\n0000000000 65535 f \n")
        for (offset in offsets.values) write(offset.toString().padStart(10, '0') + " 00000 n \n")
        write("trailer\n<< /Size $next /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }
}
