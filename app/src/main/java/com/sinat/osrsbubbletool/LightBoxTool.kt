package com.sinat.osrsbubbletool

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit

// Light Box Solver, like RuneLite's: it asks you to press the buttons one at a time so the app can see what each
// does, until the ones it knows can solve the box, then it shows which buttons turn every bulb on. Instructions are
// drawn right on the light box, and this window gets out of the way while you solve.
class LightBoxTool(
    private val context: Context,
    windowManager: WindowManager,
    private val capture: CaptureManager,
    setOverlaysVisible: (Boolean) -> Unit,
    private val hideWindow: () -> Unit
) {
    companion object {
        const val CAPTURE_DELAY_MS = 500L  // wait after hiding the bubble before the first screenshot
        const val TRACK_INTERVAL_MS = 80L  // how often to look at the bulbs while solving
        const val SETTLE_MS = 160L         // a change counts as a press once seen twice, or after this long
        const val GONE_READS = 3           // light box missing this many looks in a row (~0.25 s) = closed
        const val SOLVED_SHOW_MS = 2_500L  // how long "Solved!" stays up
        private const val LETTERS = LightBoxLearner.LETTERS
    }

    private val ui = Ui(context)
    private val handler = Handler(Looper.getMainLooper())
    private val guide = LightBoxGuideOverlay(context, windowManager)
    private val prefs = context.getSharedPreferences("light_box", Context.MODE_PRIVATE)
    private var status: TextView? = null
    private var startButton: TextView? = null
    private var destroyed = false
    private val hider = PictureHider(setOverlaysVisible)   // the bubble and window, hidden while a picture is taken

    // Solving state
    private var layout: LightBoxReader.Layout? = null
    private var tracking = false
    private var misses = 0                       // looks in a row where the light box wasn't there
    private var finished = false                 // solved, showing "Solved!" for a moment
    private var session = 0                      // changes each time solving starts or stops
    private val learner = LightBoxLearner()      // what each button does, as far as it's known (tested on the PC)
    private var state = 0                        // bulbs currently on
    private val candidate = Settle(SETTLE_MS)    // the bulbs a look last saw
    private var solution: List<Int>? = null
    private var lastPressAt = 0L                 // when a press was last seen (or solving started): see GUIDE_IDLE_STOP_MS

    private val captureStopped: () -> Unit = {
        if (!destroyed && tracking) stop("Screen capture is off. Tap Solve light box to turn it back on.")
    }

    init {
        capture.addStopListener(captureStopped)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    // ---------------- Window contents ----------------

    fun buildView(): View {
        // (this window is small and sits over the game, so its button and writing are a little under the usual size)
        startButton = ui.button("Solve light box", Ui.ButtonStyle.GOLD) { if (tracking) stop("Stopped.") else start() }.apply {
            minHeight = dp(40)
        }
        status = ui.text("Open a light box, then tap Solve. Steps appear on it.", 12f).apply {
            setPadding(0, dp(4), 0, 0)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.SURFACE)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            addView(startButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    // The main button: gold to start, and a red-worded Stop while solving
    private fun showStartButton(solving: Boolean) {
        showSolverButton(ui, startButton ?: return, solving, "Solve light box")
    }

    // ---------------- Finding the light box ----------------

    private fun start() {
        if (askForCapture(capture, { status?.text = it }, { destroyed }) { start() }) return
        status?.text = "Looking for the light box..."
        val id = ++session   // a second tap, a rotation or Stop meanwhile makes this search out of date
        capture.matchScreenSize()
        hider.hide()
        handler.postDelayed({
            if (destroyed) return@postDelayed
            val shot = capture.take()
            hider.show()
            if (id != session) { shot?.let { capture.done(it) }; return@postDelayed }
            if (shot == null) {
                status?.text = "Couldn't capture the screen. Try again."
                return@postDelayed
            }
            Thread {
                // quick check where it was last time, otherwise search the whole screen
                var where = savedLayout()
                var read: Int? = null
                try {
                    read = where?.let { LightBoxReader.read(shot, it) }
                    if (read == null) {
                        where = LightBoxReader.locate(shot)
                        read = where?.let { LightBoxReader.read(shot, it) }
                    }
                } finally {
                    capture.done(shot)   // (handed back as soon as it's read)
                }
                val found = where
                val reading = read
                handler.post {
                    if (destroyed || id != session) return@post
                    if (found == null || reading == null) {
                        status?.text = "Couldn't find the light box. Make sure it's open, not covered by " +
                            "anything, and at least one bulb is lit, then try again."
                    } else {
                        saveLayout(found)
                        begin(found, reading)
                    }
                }
            }.start()
        }, CAPTURE_DELAY_MS)
    }

    private fun begin(found: LightBoxReader.Layout, reading: Int) {
        layout = found
        state = reading
        learner.reset()
        candidate.clear()
        misses = 0
        finished = false
        if (state == LightBoxReader.ALL_ON) {
            status?.text = "This light box is already solved!"
            return
        }
        guide.show(found)
        session++
        tracking = true
        showStartButton(true)
        lastPressAt = SystemClock.uptimeMillis()
        update()
        handler.removeCallbacks(trackRunnable)   // never two tracking loops at once
        handler.postDelayed(trackRunnable, TRACK_INTERVAL_MS)
        hideWindow()   // out of the way; tap the bubble to bring it back
    }

    // ---------------- Following your presses ----------------

    private val trackRunnable = object : Runnable {
        override fun run() {
            if (!tracking) return
            trackOnce()
            if (tracking) handler.postDelayed(this, TRACK_INTERVAL_MS)
        }
    }

    private fun trackOnce() {
        val l = layout ?: return
        // You left the game (when only the game is shared): take the outlines off the screen and stop,
        // rather than leaving them over other apps and watching a screen that can't be seen
        if (capture.gameHidden) {
            stop("You left the game, so solving stopped. Tap Solve light box to start again.")
            return
        }
        val now = SystemClock.uptimeMillis()
        // Stopped by itself after a few minutes with no press (battery: it looks 12 times a second while it guides)
        if (!finished && now - lastPressAt > GUIDE_IDLE_STOP_MS) {
            stop("No button pressed for 5 minutes, so solving stopped to save battery. Tap Solve light box to start again.")
            return
        }
        // Reads only the 750 pixels it needs straight from the capture: -1 = can't see it,
        // null = the screen hasn't changed since last time
        val reading = capture.sample { LightBoxReader.read(it, l) ?: -1 }
        if (reading == -1) {
            // closed (or covered): clear everything off the screen straight away
            if (++misses >= GONE_READS) {
                stop(if (finished) "Light box solved!" else "The light box was closed. Tap Solve light box to start again.")
            }
            return
        }
        misses = 0
        if (finished) return   // just watching for it to close
        if (reading != null) candidate.see(reading, now)
        val seen = candidate.value
        if (seen == -1 || seen == state) return
        // the bulbs change instantly, so two matching looks in a row is enough
        if (!candidate.settled(now)) return
        onPressed(state xor seen, seen)
    }

    // The bulbs changed: work out which button that was (LightBoxLearner, which also puts a mix-up right)
    private fun onPressed(flipped: Int, newState: Int) {
        state = newState
        lastPressAt = SystemClock.uptimeMillis()
        update(learner.pressed(flipped, learning = solution == null))
    }

    // Works out what to show next
    private fun update(note: String = "") {
        if (state == LightBoxReader.ALL_ON) {
            guide.set("Solved!", GuideColours.GREEN, emptyList(), GuideColours.GREEN)
            finished = true   // keep watching only so it disappears the moment the light box closes
            val thisSession = session
            handler.postDelayed({ if (session == thisSession) stop("Light box solved!") }, SOLVED_SHOW_MS)
            status?.text = "Light box solved!"
            return
        }
        val plan = LightBoxReader.solve(state, learner.effects)
        solution = plan
        if (plan != null) {
            val left = plan.size
            guide.set("Press the green button" + (if (left == 1) "" else "s ($left)"),
                Color.WHITE, plan, GuideColours.GREEN)
            status?.text = "Press the buttons outlined in green: " + plan.joinToString(", ") { "${LETTERS[it]}" } + "."
        } else {
            val next = learner.askNext()
            if (next == null) {
                // every button is known but nothing works: something was misread
                stop("Couldn't work out a solution. Tap Solve light box to try again.")
                return
            }
            guide.set("${note}Press ${LETTERS[next]}", GuideColours.YELLOW, listOf(next), GuideColours.YELLOW)
            status?.text = "${note}Press ${LETTERS[next]} in the game so the app can see what it does."
        }
    }

    private fun stop(message: String) {
        finished = false
        misses = 0
        session++
        tracking = false
        handler.removeCallbacks(trackRunnable)
        guide.hide()
        layout = null
        solution = null
        showStartButton(false)
        status?.text = message
    }

    // ---------------- Remembering where it was ----------------

    private fun savedLayout(): LightBoxReader.Layout? {
        if (!prefs.contains("x0")) return null
        return LightBoxReader.Layout(prefs.getFloat("x0", 0f), prefs.getFloat("y0", 0f), prefs.getFloat("spacing", 0f))
    }

    private fun saveLayout(l: LightBoxReader.Layout) {
        prefs.edit { putFloat("x0", l.x0).putFloat("y0", l.y0).putFloat("spacing", l.spacing) }
    }

    // ---------------- Called by BubbleService ----------------

    fun onRotated() {
        session++   // a search still running was for the old layout
        if (tracking || guide.isShowing) stop("Screen rotated. Tap Solve light box to start again.")
    }

    // Solving or guiding (the bubble waits for this before rebuilding the tools for dark mode)
    fun isGuiding() = tracking || guide.isShowing

    fun destroy() {
        destroyed = true
        capture.removeStopListener(captureStopped)
        // closed down in the half second before a picture: show the bubble and window again, since the
        // step that would have done it is cancelled below
        hider.show()
        tracking = false
        session++
        handler.removeCallbacksAndMessages(null)
        guide.hide()
    }
}
