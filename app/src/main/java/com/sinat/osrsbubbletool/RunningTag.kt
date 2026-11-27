package com.sinat.osrsbubbletool

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import kotlin.math.roundToInt

// The small "Idle Notifier Is Running" tag at the top of the screen, shown while a tool keeps reading the screen
// with its window closed (BubbleService.updateRunningTag decides which tools). A dark rounded box with a green dot
// and green writing, one line per tool. Sideways, it sits between the game's chat tabs and its XP tracker: measured
// on the owner's phone (2340 x 1080), and made bigger or smaller with the screen's height, like the game's own
// buttons. Upright, it goes in the middle at the top.
//
// Taps go straight through it. Android only lets a tap through the app's see-through windows if together they cover
// the game by 80% at most (guideWindowParams), and two of them on top of each other cover it more than that. So
// while Mastering Mixology's drawing is on screen (one window over the whole screen), the tag is drawn in that
// window (`drawInside`) instead of a window of its own; otherwise it has its own, just as big as the tag.
//
// With the whole screen shared, the tools' next looks see it too, so it's drawn in colours the screen readers
// ignore: its box has blue in it, so it's never the olive or yellow of a Mixology progress bar, and its green has
// too much blue to be the stations' pure green sparkle (RunningTagTest). It has no shadow under the writing (a dark
// shadow over yellow comes out olive). Its straight edges fall on whole pixels, so they leave no faint line either.
// It doesn't change while it shows, so the Idle Notifier, which looks for change, doesn't notice it.
class RunningTag(private val context: Context, private val windowManager: WindowManager) {

    companion object {
        const val GREEN = 0x4ADE80          // the dot and the writing
        const val BOX = 0x0E1230            // the box: a very dark blue-grey...
        const val BOX_ALPHA = 240           // ...nearly solid (with the window's 80%, it covers three quarters of the game)

        // Sizes, in pixels of a screen 1080 pixels tall (the preview the owner liked, November 2026)
        private const val TEXT = 24f
        private const val PAD_X = 12f
        private const val PAD_Y = 5f
        private const val DOT = 10f
        private const val DOT_GAP = 8f
        private const val ROW_GAP = 6f
        // Sideways: the middle of the box this far from the screen's right edge, and of its first line this far down
        // (halfway between the chat tabs' end and the XP tracker's start, level with the middle of the tabs)
        private const val FROM_RIGHT = 971
        private const val MIDDLE_Y = 64

        // Where the tag goes on a screen this size: the middle of the box across the screen, and the middle of its
        // first line down from the top (in pixels), and how much bigger than on a 1080-pixel-tall screen it is
        fun spot(screenW: Int, screenH: Int): Triple<Float, Float, Float> {
            val k = minOf(screenW, screenH) / 1080f
            val middleX = if (screenW > screenH) screenW - FROM_RIGHT * k else screenW / 2f
            return Triple(middleX, MIDDLE_Y * k, k)
        }
    }

    private var lines = emptyList<String>()
    private var rows = emptyList<Rect>()   // each line's box, on the screen
    private var k = 1f                     // how much bigger than on a 1080-pixel-tall screen
    private var hidden = false             // hidden for a moment while a tool takes a picture of the screen
    private var host: View? = null         // Mixology's drawing, which draws the tag for now (see the top)
    private var own: View? = null          // the tag's own window
    private var ownArea = Rect()           // ...and where it is on the screen

    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (BOX_ALPHA shl 24) or BOX }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (0xFF shl 24) or GREEN }
    private val writing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = (0xFF shl 24) or GREEN
        typeface = Ui(context).font(600)
    }

    // Shows these lines (one per tool, none = hide it), placed for a screen this size; `barTop` = how far the status
    // bar reaches down (0 in the game, where it's hidden)
    fun show(lines: List<String>, screenW: Int, screenH: Int, barTop: Int) {
        this.lines = lines
        val (middleX, middleY, k) = spot(screenW, screenH)
        this.k = k
        writing.textSize = TEXT * k
        val metrics = writing.fontMetrics
        val h = (metrics.descent - metrics.ascent + 2 * PAD_Y * k).roundToInt()
        var y = barTop + (middleY - h / 2f).roundToInt().coerceAtLeast(0)
        rows = lines.map { line ->
            val w = ((2 * PAD_X + DOT + DOT_GAP) * k + writing.measureText(line)).roundToInt()
            val x = (middleX - w / 2f).roundToInt().coerceIn(0, maxOf(0, screenW - w))
            Rect(x, y, x + w, y + h).also { y += h + (ROW_GAP * k).roundToInt() }
        }
        refresh()
    }

    fun hide() = show(emptyList(), 1, 1, 0)

    // Hidden while a tool takes a picture of the screen, with the bubble and the windows (BubbleService.setOverlaysVisible)
    fun setVisible(visible: Boolean) {
        hidden = !visible
        own?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        host?.invalidate()
    }

    // Mixology's drawing (a window over the whole screen) draws the tag from now on: it calls `drawIn` at the end of
    // its own drawing. The tag's own window goes away.
    fun drawInside(view: View) {
        host = view
        refresh()
    }

    // ...and no longer does (its window is going away): the tag gets its own window back
    fun stopDrawingInside(view: View) {
        if (host !== view) return
        host = null
        refresh()
    }

    // Its own window while it has lines and nothing else draws it; and whatever draws it, drawn again
    private fun refresh() {
        own?.let { try { windowManager.removeView(it) } catch (e: Exception) { } }
        own = null
        host?.invalidate()
        if (rows.isEmpty() || host != null) return
        ownArea = Rect(rows[0])
        for (r in rows) ownArea.union(r)
        val v = OwnView()
        v.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        try {
            windowManager.addView(v, guideWindowParams(ownArea))
            own = v
        } catch (e: Exception) {
            // couldn't draw over the screen: the tool still works, just without its tag
        }
    }

    // Draws the tag on a canvas whose top-left corner is (`left`, `top`) on the screen
    private fun draw(canvas: Canvas, left: Int, top: Int) {
        if (hidden) return
        val metrics = writing.fontMetrics
        for ((i, r) in rows.withIndex()) {
            val l = (r.left - left).toFloat()
            val t = (r.top - top).toFloat()
            val h = r.height().toFloat()
            canvas.drawRoundRect(l, t, l + r.width(), t + h, h / 2, h / 2, back)
            val middle = t + h / 2
            canvas.drawCircle(l + (PAD_X + DOT / 2) * k, middle, DOT / 2 * k, dot)
            canvas.drawText(lines[i], l + (PAD_X + DOT + DOT_GAP) * k, middle - (metrics.ascent + metrics.descent) / 2, writing)
        }
    }

    // A host's own drawing: the tag where it is on the screen, wherever the host's window really landed
    private val at = IntArray(2)
    fun drawIn(canvas: Canvas, view: View) {
        view.getLocationOnScreen(at)
        draw(canvas, at[0], at[1])
    }

    @SuppressLint("ViewConstructor")
    private inner class OwnView : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            drawIn(canvas, this)
        }
    }
}
