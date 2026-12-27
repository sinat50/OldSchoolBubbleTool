package com.sinat.osrsbubbletool

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import android.view.WindowManager
import kotlin.math.ceil
import kotlin.math.floor

// The Overload Timer's number, drawn on the overload's own square in the game's buff bar, with a yellow frame round the
// square when it's time to drink. A see-through window that taps pass straight through (guideWindowParams).
//
// The square jumps between two places as the inventory opens and closes, several times in a few seconds in a fight. So
// the window covers every place it's been in, and following it is only drawing somewhere else in the same window:
// quicker than moving a window about, and nothing flickers.
//
// The sizes are OverloadReader.Mark's: with the whole screen shared, the next look sees this drawing too, and is
// tested with it on the square (OverloadReaderTest).
class OverloadOverlay(private val context: Context, windowManager: WindowManager) {

    // What's drawn: the number (or "...") in its colour, with or without the frame, on this square
    class Drawing(val square: OverloadReader.Square, val words: String, val colour: Int, val frame: Boolean) {
        fun sameAs(o: Drawing?) = o != null && words == o.words && colour == o.colour && frame == o.frame &&
            square.left == o.square.left && square.top == o.square.top && square.size == o.square.size
    }

    companion object {
        const val WHITE = Color.WHITE
        const val YELLOW = Color.YELLOW
        const val RED = 0xFFFF5548.toInt()      // the overload is ending (lighter than the game's own red, to read well)
        const val GREY = 0xFFC8C8C8.toInt()     // not lined up yet
    }

    private val slot = GuideWindowSlot(windowManager)
    private var area = Rect()
    private var drawing: Drawing? = null

    // Draws this, or nothing (null)
    fun set(new: Drawing?) {
        if (new == null) {
            if (drawing == null) return
            drawing = null
            slot.redraw()
            return
        }
        if (new.sameAs(drawing)) return
        drawing = new
        // (the frame's outer edge, and a pixel for its soft edge)
        val out = ceil((OverloadReader.Mark.FRAME_GAP + OverloadReader.Mark.FRAME) * new.square.scale) + 1
        val needed = Rect(floor(new.square.left - out).toInt(), floor(new.square.top - out).toInt(),
            ceil(new.square.left + new.square.size + out).toInt(), ceil(new.square.top + new.square.size + out).toInt())
        if (slot.isShowing && area.contains(needed)) slot.redraw()
        else {
            // a place it hasn't been in yet: the window grows to cover it too
            if (slot.isShowing) needed.union(area)
            area = needed
            try {
                slot.show(MarkView(), area)
            } catch (e: Exception) {
                // couldn't draw over the screen: the tool's window still says what it sees
            }
        }
    }

    fun hide() {
        slot.hide()
        drawing = null
    }

    @SuppressLint("ViewConstructor")
    private inner class MarkView : View(context) {
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.createFromAsset(context.assets, "fonts/PTSans-Bold.ttf")
            textAlign = Paint.Align.CENTER
            strokeJoin = Paint.Join.ROUND
        }
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = YELLOW }

        override fun onDraw(canvas: Canvas) {
            slot.lineUpOnce()
            val d = drawing ?: return
            val k = d.square.scale; val mark = OverloadReader.Mark
            val left = d.square.left - area.left; val top = d.square.top - area.top
            val x = left + d.square.size / 2; val y = top + mark.FOOT * k
            text.textSize = mark.TEXT * k
            text.style = Paint.Style.STROKE
            text.strokeWidth = mark.EDGE * k
            text.color = Color.BLACK
            canvas.drawText(d.words, x, y, text)
            text.style = Paint.Style.FILL
            text.color = d.colour
            canvas.drawText(d.words, x, y, text)
            if (d.frame) {
                val out = (mark.FRAME_GAP + mark.FRAME / 2) * k
                frame.strokeWidth = mark.FRAME * k
                canvas.drawRect(left - out, top - out, left + d.square.size + out, top + d.square.size + out, frame)
            }
        }
    }
}
