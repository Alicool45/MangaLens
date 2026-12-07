package com.livetranslate.mangalens

import android.graphics.Rect
import com.google.mlkit.vision.text.Text

/**
 * Turns the lines the text reader found into speech-bubble-sized groups.
 *
 * Manga dialogue is usually vertical and read right to left, so lines that sit
 * close together and share a font size are joined, then put in reading order.
 * Tiny furigana (reading hints beside kanji) is dropped.
 */
object TextGrouper {

    data class Group(val text: String, val box: Rect)

    private val JAPANESE = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff\\uff66-\\uff9f]")

    private class Line(val text: String, val box: Rect) {
        val vertical = box.height() > box.width() * 1.2f
        val size = minOf(box.width(), box.height()).coerceAtLeast(1)
    }

    fun group(result: Text): List<Group> {
        val all = ArrayList<Line>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val s = line.text.replace(" ", "").replace("　", "")
                if (JAPANESE.containsMatchIn(s)) all.add(Line(s, box))
            }
        }
        if (all.isEmpty()) return emptyList()

        val median = all.map { it.size }.sorted()[all.size / 2]
        val lines = all.filter { it.size >= median * 0.5f }
        val n = lines.size
        val parent = IntArray(n) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }

        for (i in 0 until n) {
            for (j in i + 1 until n) {
                val a = lines[i]
                val b = lines[j]
                val ratio = maxOf(a.size, b.size).toFloat() / minOf(a.size, b.size)
                if (ratio > 1.8f) continue
                val pad = (0.7f * (a.size + b.size) / 2f).toInt()
                val grown = Rect(a.box)
                grown.inset(-pad, -pad)
                if (Rect.intersects(grown, b.box)) parent[find(i)] = find(j)
            }
        }

        return lines.indices.groupBy { find(it) }.values.map { idx ->
            val ls = idx.map { lines[it] }
            val vertical = ls.count { it.vertical } * 2 >= ls.size && ls.any { it.vertical }
            val ordered = if (vertical) ls.sortedByDescending { it.box.centerX() } else ls.sortedBy { it.box.top }
            val box = Rect(ordered[0].box)
            ordered.forEach { box.union(it.box) }
            Group(ordered.joinToString("") { it.text }, box)
        }
    }
}
