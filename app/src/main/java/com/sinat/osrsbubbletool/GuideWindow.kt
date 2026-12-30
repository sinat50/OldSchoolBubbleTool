package com.sinat.osrsbubbletool

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.graphics.toColorInt

// The see-through windows the Puzzle Box and Light Box guides draw their outlines in (MoveGuideOverlay,
// LightBoxGuideOverlay): set up the same way, and lined up the same way once drawn. Other tools' overlays use
// guideWindowParams and lineUpGuide too. Below them, the parts the two solvers share.

// Goes under the keyboard, not over it. Android draws a window that can't take typing (FLAG_NOT_FOCUSABLE, as every
// window over the game is, so the game keeps the keyboard) above the keyboard: when the game brought its keyboard up
// (the GE's item search, the bank search, a price), Better GE's prices sat on its keys (the owner's phone, December
// 2026). With this flag as well, Android treats the window as one that works with the keyboard, and places it behind
// the keyboard. It still never takes the keyboard. Careful: on a window that CAN take typing, the same flag means the
// opposite (it can't use the keyboard at all), so a tool window drops it while you type in it (setWindowTakesKeyboard).
// Not on the long-press menu (it's opened on purpose and should stay usable) or the bar probes (BubbleService).
const val UNDER_KEYBOARD = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM

// A see-through window over `area` of the screen that taps pass straight through, allowed beside the camera cutout,
// under the game's keyboard
fun guideWindowParams(area: Rect) = WindowManager.LayoutParams(
    area.width(), area.height(),
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or UNDER_KEYBOARD or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    PixelFormat.TRANSLUCENT
).apply {
    gravity = Gravity.TOP or Gravity.START
    x = area.left
    y = area.top
    alpha = 0.8f   // Android only lets taps pass through overlays that are a little see-through
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
}

// The overlay may land a little away from where it was asked to be (status bar, camera cutout). Called once it's
// drawn: measures where it really is, and moves it to line up with `area`.
fun lineUpGuide(view: View, params: WindowManager.LayoutParams, area: Rect, windowManager: WindowManager) {
    val loc = IntArray(2)
    view.getLocationOnScreen(loc)
    if (loc[0] != area.left || loc[1] != area.top) {
        params.x += area.left - loc[0]
        params.y += area.top - loc[1]
        windowManager.updateViewLayout(view, params)
    }
}

// ---------------- Shared by the Puzzle Box and Light Box Solvers ----------------

// A guide stops by itself after this long with no move or press (battery: while it shows it looks at the puzzle many
// times a second, 25 for the puzzle box and 12 for the light box, even if the puzzle is just left open)
const val GUIDE_IDLE_STOP_MS = 5 * 60_000L

// The guides' colours: green for "do this now", yellow for what comes next (and for "press this" while the Light Box
// learns its buttons)
object GuideColours {
    val GREEN = "#3DDC5A".toColorInt()
    val YELLOW = "#FFD60A".toColorInt()
    val BANNER = "#E6201A10".toColorInt()   // the dark strip a guide's message is written on
}

// A paint for a guide's message: bold, centred
fun guideTextPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
    isFakeBoldText = true
}

// Writes a guide's message ("Move 3 of 42", "Press A") in `colour` on its dark strip `box`. `textShare`: how much of
// the strip's height the writing takes.
fun drawGuideBanner(canvas: Canvas, box: RectF, corner: Float, textShare: Float, message: String, colour: Int,
                    fill: Paint, text: Paint) {
    fill.color = GuideColours.BANNER
    canvas.drawRoundRect(box, corner, corner, fill)
    text.color = colour
    text.textSize = box.height() * textShare
    val y = box.centerY() - (text.descent() + text.ascent()) / 2
    canvas.drawText(message, box.centerX(), y, text)
}

// One guide window on the screen at a time: added over `area`, lined up once it's first drawn (its view calls
// lineUpOnce at the start of onDraw), and taken off again
class GuideWindowSlot(private val windowManager: WindowManager) {
    var view: View? = null
        private set
    private var params: WindowManager.LayoutParams? = null
    private var area = Rect()
    private var aligned = false

    val isShowing: Boolean get() = view != null

    fun show(v: View, area: Rect) {
        hide()
        this.area = Rect(area)
        val p = guideWindowParams(area)
        windowManager.addView(v, p)
        view = v
        params = p
        aligned = false
    }

    fun lineUpOnce() {
        if (aligned) return
        aligned = true
        val v = view ?: return
        val p = params ?: return
        lineUpGuide(v, p, area, windowManager)
    }

    fun redraw() { view?.invalidate() }

    fun hide() {
        view?.let { try { windowManager.removeView(it) } catch (e: Exception) { } }   // (a second screen it was on may be gone)
        view = null
        params = null
    }
}

// A new reading counts once it's been seen on two looks in a row, or has stood for `settleMs` (a screen unchanged
// since counts as still seeing it): a passing glitch doesn't count as a move. No Android parts (tested on the PC
// through MoveFollower). `value`: the reading being watched (-1: none).
class Settle(private val settleMs: Long) {
    var value = -1
        private set
    private var since = 0L
    private var seen = 0

    fun see(reading: Int, now: Long) {
        if (reading != value) {
            value = reading
            since = now
            seen = 1
        } else seen++
    }

    fun settled(now: Long) = seen >= 2 || now - since >= settleMs

    fun clear() { value = -1 }
}

// Hides the bubble and the tool's window while a solver takes a picture of the screen, so neither is read as the game,
// and shows them again. It remembers whether they're hidden, so stopping or closing in between shows them again.
class PictureHider(private val setOverlaysVisible: (Boolean) -> Unit) {
    var hidden = false
        private set

    fun hide() {
        setOverlaysVisible(false)
        hidden = true
    }

    fun show() {
        if (!hidden) return
        setOverlaysVisible(true)
        hidden = false
    }
}

// Screen capture is off (the first use since the bubble started): asks Android once, saying so with `say`, and runs
// `retry` once it's allowed. True when it had to ask (the caller then waits for `retry`).
fun askForCapture(capture: CaptureManager, say: (String) -> Unit, isDestroyed: () -> Boolean, retry: () -> Unit): Boolean {
    if (capture.isActive) return false
    say("Waiting for screen-capture permission...")
    capture.request { ok ->
        if (isDestroyed()) return@request   // closed down (dark mode, text size) while asking
        if (ok) retry() else say("Couldn't turn on screen capture: ${capture.lastError}.")
    }
    return true
}

// A solver window's main button: gold with `startText`, or a red-worded Stop while it works
fun showSolverButton(ui: Ui, button: TextView, working: Boolean, startText: String) {
    button.text = if (working) "Stop" else startText
    button.setTextColor(if (working) Palette.BAD else Palette.ON_GOLD)
    ui.press(button, if (working) Palette.RAISED else Palette.GOLD, Ui.CORNER, if (working) Palette.RULE else Palette.TIP_EDGE)
}
