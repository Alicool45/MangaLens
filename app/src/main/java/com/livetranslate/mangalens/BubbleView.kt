package com.livetranslate.mangalens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/** The floating button: tap to translate or hide, hold for auto mode, drag to move. */
@SuppressLint("ViewConstructor")
class BubbleView(ctx: Context) : View(ctx) {

    interface Listener {
        fun onTap()
        fun onLongPress()
        fun onDrag(dx: Int, dy: Int)
    }

    companion object {
        const val IDLE = 0
        const val BUSY = 1
        const val SHOWING = 2
    }

    var listener: Listener? = null
    private var state = IDLE
    private var auto = false
    private val d = ctx.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3 * d
        color = 0xFFB8F5D0.toInt()
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = 22 * d
    }

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var longFired = false
    private val longPress = Runnable {
        longFired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        listener?.onLongPress()
    }

    fun setState(s: Int) {
        state = s
        invalidate()
    }

    fun setAuto(on: Boolean) {
        auto = on
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        fill.color = when (state) {
            BUSY -> 0xFFF2A900.toInt()
            SHOWING -> 0xFF1E8E5A.toInt()
            else -> 0xE6111111.toInt()
        }
        canvas.drawCircle(r, r, r - 4 * d, fill)
        if (auto) canvas.drawCircle(r, r, r - 2 * d, ring)
        val y = r - (label.descent() + label.ascent()) / 2
        canvas.drawText(if (state == BUSY) "…" else "訳", r, y, label)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY
                lastX = downX; lastY = downY
                dragging = false; longFired = false
                postDelayed(longPress, 550)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop)) {
                    dragging = true
                    removeCallbacks(longPress)
                }
                if (dragging) {
                    val dx = (e.rawX - lastX).toInt()
                    val dy = (e.rawY - lastY).toInt()
                    if (dx != 0 || dy != 0) {
                        listener?.onDrag(dx, dy)
                        lastX += dx
                        lastY += dy
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!dragging && !longFired) {
                    performClick()
                    listener?.onTap()
                }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
