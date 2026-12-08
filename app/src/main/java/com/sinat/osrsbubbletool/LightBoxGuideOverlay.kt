package com.sinat.osrsbubbletool

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.WindowManager

// Drawn on top of the light box in the game: instructions in its title bar,
// and outlines around the buttons to press. Taps pass straight through to the game.
class LightBoxGuideOverlay(private val context: Context, windowManager: WindowManager) {

    private val slot = GuideWindowSlot(windowManager)
    private var layout: LightBoxReader.Layout? = null
    private var area = Rect()
    private var buttonBoxes: List<RectF> = emptyList()   // the 8 buttons, in overlay pixels
    private var titleBox = RectF()                        // the title bar, in overlay pixels

    private var message = ""
    private var messageColor = Color.WHITE
    private var buttons: List<Int> = emptyList()
    private var buttonColor = GuideColours.GREEN

    val isShowing: Boolean get() = slot.isShowing

    // Covers the light box window. Positions are in screenshot pixels.
    fun show(layout: LightBoxReader.Layout) {
        hide()
        this.layout = layout
        area = layout.windowRect()
        // where the buttons and the title bar are inside the overlay, worked out once rather than on every redraw
        buttonBoxes = List(8) { RectF(layout.buttonRect(it)).apply { offset(-area.left.toFloat(), -area.top.toFloat()) } }
        titleBox = RectF(layout.titleRect()).apply { offset(-area.left.toFloat(), -area.top.toFloat()) }
        slot.show(GuideView(), area)
    }

    // What to show: a message in the title bar, and which buttons (0-7 = A-H) to outline
    fun set(message: String, messageColor: Int, buttons: List<Int>, buttonColor: Int) {
        this.message = message
        this.messageColor = messageColor
        this.buttons = buttons
        this.buttonColor = buttonColor
        slot.redraw()
    }

    fun hide() = slot.hide()

    @SuppressLint("ViewConstructor")
    private inner class GuideView : View(context) {
        private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = guideTextPaint()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            slot.lineUpOnce()
            val l = layout ?: return

            // button outlines
            box.color = buttonColor
            box.strokeWidth = l.spacing * 0.07f
            val half = box.strokeWidth / 2
            for (b in buttons) {
                val r = buttonBoxes.getOrNull(b) ?: continue
                canvas.drawRoundRect(r.left + half, r.top + half, r.right - half, r.bottom - half,
                    l.spacing * 0.05f, l.spacing * 0.05f, box)
            }

            // message in the title bar
            if (message.isNotEmpty()) {
                drawGuideBanner(canvas, titleBox, l.spacing * 0.08f, 0.55f, message, messageColor, fill, text)
            }
        }
    }
}
