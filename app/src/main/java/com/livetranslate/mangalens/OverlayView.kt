package com.livetranslate.mangalens

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View

/** Full-screen, see-through layer that draws the translated text over each speech bubble. */
class OverlayView(ctx: Context) : View(ctx) {

    data class Item(val box: Rect, val text: String)

    private class Placed(val rect: RectF, val layout: StaticLayout, val innerWidth: Int)

    private var items: List<Item> = emptyList()
    private val placed = ArrayList<Placed>()
    private val d = ctx.resources.displayMetrics.density
    private val pad = 5 * d
    private val loc = IntArray(2)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55000000
        style = Paint.Style.STROKE
        strokeWidth = d
    }
    private val basePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF111111.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun hasItems() = items.isNotEmpty()

    fun setItems(list: List<Item>) {
        items = list
        placed.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (items.isEmpty()) return
        // Boxes are in screen pixels; shift if this window doesn't start at the corner.
        getLocationOnScreen(loc)
        if (placed.isEmpty()) place()
        val r = 7 * d
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        for (p in placed) {
            canvas.drawRoundRect(p.rect, r, r, fill)
            canvas.drawRoundRect(p.rect, r, r, edge)
            canvas.save()
            canvas.translate(p.rect.centerX() - p.innerWidth / 2f, p.rect.centerY() - p.layout.height / 2f)
            p.layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun place() {
        val sw = (width + loc[0]).toFloat()
        val sh = (height + loc[1]).toFloat()
        for (item in items) {
            val b = item.box
            if (item.text.isBlank()) continue
            // English runs sideways, so a tall narrow Japanese column gets a wider box.
            val area = b.width().toFloat() * b.height()
            val w = Math.sqrt(area * 1.6).toFloat()
                .coerceAtLeast(b.width().toFloat())
                .coerceAtLeast(72 * d)
                .coerceAtMost(sw * 0.6f)
            val inner = (w - 2 * pad).toInt().coerceAtLeast(10)
            val maxH = maxOf(b.height().toFloat(), 40 * d)
            var sp = 16f
            var layout = make(item.text, sp, inner)
            while (sp > 10f && layout.height + 2 * pad > maxH) {
                sp -= 1f
                layout = make(item.text, sp, inner)
            }
            val h = layout.height + 2 * pad
            var left = b.exactCenterX() - w / 2
            var top = b.exactCenterY() - h / 2
            left = left.coerceIn(0f, maxOf(0f, sw - w))
            top = top.coerceIn(0f, maxOf(0f, sh - h))
            // Always cover the original Japanese completely.
            val rect = RectF(
                minOf(left, b.left.toFloat()),
                minOf(top, b.top.toFloat()),
                maxOf(left + w, b.right.toFloat()),
                maxOf(top + h, b.bottom.toFloat())
            )
            placed.add(Placed(rect, layout, inner))
        }
    }

    private fun make(s: String, sp: Float, width: Int): StaticLayout {
        // Each layout keeps its own paint so sizes don't leak between boxes.
        val paint = TextPaint(basePaint)
        paint.textSize = sp * d * resources.configuration.fontScale
        return StaticLayout.Builder.obtain(s, 0, s.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
    }
}
