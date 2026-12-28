package com.sinat.osrsbubbletool

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit

// The Overload Timer: while an overload runs (Chambers of Xeric, or the Nightmare Zone), counts down to its next
// refresh, every 15 seconds, right on the overload's square in the game's buff bar. White, then yellow with a yellow
// frame just before it ("drink now": a brew's lowered stats come straight back), and red for the last 15 seconds,
// which end in the overload running out. Started once, it finds each overload by itself: raids keep your hands full
// (a player's idea, December 2026).
//
// OverloadWatch has the rules, OverloadReader reads the screen, OverloadOverlay draws. Nothing is ever tapped in the
// game. The looks are light (a few thousand pixels while it follows the square), so they're done on the main thread,
// straight from the capture's own picture (capture.sample). The plan and every measurement:
// .scratch/overload-timer/spec.md.
class OverloadTool(
    private val context: Context,
    windowManager: WindowManager,
    private val capture: CaptureManager,
    private val hideWindow: () -> Unit
) {
    companion object {
        const val WAKE_AHEAD_MS = 200L     // the capture starts again this long before a look after resting
        const val RETRY_MS = 50L           // no fresh picture just after waking: try again this much later,
        const val RETRIES = 4              // at most this many times
        const val BUZZ_MS = 120L
        const val LATEST_DRINK = 10        // yellow can start this many seconds or ticks before a refresh, at the most
    }

    private val ui = Ui(context)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("overload_timer", Context.MODE_PRIVATE)
    private val overlay = OverloadOverlay(context, windowManager)
    private val looks by lazy {
        OverloadReader.readLooks(context.assets.open("overload/looks.tsv").bufferedReader().use { it.readText() })
    }

    private var watch: OverloadWatch? = null   // null = off
    private var destroyed = false
    private var note: String? = null           // why it stopped, shown under the buttons
    private var status = ""
    private var statusView: TextView? = null
    private var holder: LinearLayout? = null
    private var resting = false
    private var retries = 0

    private var inSeconds: Boolean             // counts in seconds (unless you pick game ticks)
        get() = prefs.getBoolean("seconds", true)
        set(v) = prefs.edit { putBoolean("seconds", v) }
    private var buzz: Boolean                  // a short buzz when it's time to drink
        get() = prefs.getBoolean("buzz", false)
        set(v) = prefs.edit { putBoolean("buzz", v) }

    private var yellowAt: Int                  // the number yellow starts at: one for seconds, another for ticks
        get() = prefs.getInt(if (inSeconds) "yellow_seconds" else "yellow_ticks",
            if (inSeconds) OverloadClock.DRINK_SECONDS else OverloadClock.DRINK_TICKS).coerceIn(1, LATEST_DRINK)
        set(v) = prefs.edit { putInt(if (inSeconds) "yellow_seconds" else "yellow_ticks", v.coerceIn(1, LATEST_DRINK)) }

    private val captureStopped: () -> Unit = {
        if (!destroyed && watch != null) stop("Screen capture is off. Tap Start to turn it back on.")
    }

    init {
        capture.addStopListener(captureStopped)
    }

    // ---------------- Window contents ----------------

    fun buildView(): View {
        holder = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.SURFACE)
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
        }
        show()
        return ScrollView(context).apply {
            setBackgroundColor(Palette.SURFACE)
            addView(holder)
        }
    }

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = ui.dp(6) }

    private fun show() {
        val h = holder ?: return
        h.removeAllViews()
        statusView = null
        if (watch != null) {
            h.addView(ui.tipBox("Overload Timer is on") {
                addView(ui.text(status, 13f).also { statusView = it })
            }, full())
        } else {
            h.addView(ui.note("Counts down to each refresh, on the overload in the game's buff bar. Yellow: drink now. Red: it's running out."), full())
        }
        h.addView(ui.choices(listOf(true to "Seconds", false to "Ticks"), inSeconds) { inSeconds = it; countChanged() }, full())
        h.addView(yellowRow(), full())
        h.addView(ui.toggle("Vibrate", buzz) { buzz = !buzz; show() }, full())
        h.addView(if (watch != null) ui.button("Stop", Ui.ButtonStyle.DANGER) { stop(null) }
                  else ui.button("Start", Ui.ButtonStyle.GOLD) { start() }, full())
        note?.let { h.addView(if (it.startsWith("Waiting")) ui.note(it) else ui.banner(it), full()) }
    }

    // When the number turns yellow (and the phone buzzes, with Vibrate on)
    private fun yellowRow() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val unit = if (inSeconds) "second" else "tick"
        addView(ui.text("Yellow at $yellowAt $unit${if (yellowAt == 1) "" else "s"}", 13f, Palette.TEXT, 500),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ui.iconButton("minus", "Yellow later", fill = Palette.RAISED) { yellowAt -= 1; countChanged() })
        addView(ui.iconButton("plus", "Yellow sooner", fill = Palette.RAISED) { yellowAt += 1; countChanged() },
            LinearLayout.LayoutParams(ui.dp(Ui.TAP_SIZE), ui.dp(Ui.TAP_SIZE)).apply { leftMargin = ui.dp(8) })
    }

    // Seconds or ticks, or when yellow starts, was changed: at once, also while it's counting
    private fun countChanged() {
        watch?.drinkAt(yellowAt, inSeconds)
        draw(now())
        show()
    }

    // (only the words change, not the whole window)
    private fun setStatus(words: String) {
        if (words == status) return
        status = words
        statusView?.text = words
    }

    // ---------------- Watching ----------------

    private fun start() {
        note = null
        if (!capture.isActive) {
            note = "Waiting for screen-capture permission..."
            show()
            capture.request { ok ->
                if (destroyed) return@request
                if (ok) start() else { note = "Couldn't turn on screen capture: ${capture.lastError}."; show() }
            }
            return
        }
        watch = OverloadWatch(looks).also { it.drinkAt(yellowAt, inSeconds) }
        status = ""
        retries = 0
        capture.matchScreenSize()
        draw(now())
        show()
        hideWindow()   // out of the way; tap the bubble to stop it
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(lookRunnable, OverloadWatch.FOLLOW_MS)
    }

    private fun stop(message: String?) {
        watch = null
        handler.removeCallbacksAndMessages(null)
        if (resting) { capture.wake(this); resting = false }   // (leave it as other tools expect it)
        overlay.hide()
        note = message
        show()
    }

    // (the clock that keeps going while the phone sleeps, as the overload does)
    private fun now() = SystemClock.elapsedRealtime()

    private val lookRunnable = Runnable { if (!destroyed) lookOnce() }

    private fun lookOnce() {
        val w = watch ?: return
        val now = now()
        if (capture.gameHidden || !screenOn()) w.unseen(now)
        else {
            // (an odd picture that trips the reader: skip this look rather than crash)
            val looked = try { capture.sample { w.look(it, now); true } } catch (e: RuntimeException) { true }
            // No new picture. Just after a rest, one is on its way; otherwise nothing on the screen has changed, so
            // everything is where it was.
            if (looked == null && resting && retries < RETRIES) {
                retries++
                handler.postDelayed(lookRunnable, RETRY_MS)
                return
            }
        }
        retries = 0
        draw(now)
        if (w.buzzDue(now) && buzz) vibrate()
        val wait = w.nextLookMs(now)
        if (wait > OverloadWatch.HIDDEN_MS) {
            capture.rest(this)
            resting = true
            handler.postDelayed(wakeRunnable, wait - WAKE_AHEAD_MS)
        } else if (resting) { capture.wake(this); resting = false }
        handler.postDelayed(lookRunnable, wait)
    }

    private val wakeRunnable = Runnable {
        if (watch != null && !destroyed && !capture.gameHidden && screenOn()) capture.wake(this)
    }

    // Draws the number as it is now, on the overload's square
    private fun draw(now: Long) {
        val w = watch ?: return
        val shown = w.shown(now)
        val at = w.square
        setStatus(when (shown.look) {
            OverloadClock.Look.NONE -> "Waiting for an overload. The game's \"Display buff bar\" setting must be on."
            OverloadClock.Look.WAITING -> "Found your overload. The count starts within a minute."
            else -> "Counting down on your overload."
        })
        if (at == null || shown.look == OverloadClock.Look.NONE) { overlay.set(null); return }
        val number = (if (inSeconds) shown.seconds else shown.ticks).toString()
        overlay.set(when (shown.look) {
            OverloadClock.Look.WAITING -> OverloadOverlay.Drawing(at, "...", OverloadOverlay.GREY, false)
            OverloadClock.Look.NOW -> OverloadOverlay.Drawing(at, number, OverloadOverlay.YELLOW, true)
            OverloadClock.Look.ENDING -> OverloadOverlay.Drawing(at, number, OverloadOverlay.RED, false)
            else -> OverloadOverlay.Drawing(at, number, OverloadOverlay.WHITE, false)
        })
    }

    private fun screenOn() = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        vibrator?.vibrate(VibrationEffect.createOneShot(BUZZ_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    // ---------------- Called by BubbleService ----------------

    // The phone turned: the screen's size changed, so the square is found again
    fun onRotated() {
        val w = watch ?: return
        capture.matchScreenSize()
        w.forgetPlaces()
        overlay.hide()
    }

    // Still working with its window closed (the "Overload Timer Is Running" tag)
    fun isWatching() = watch != null

    fun destroy() {
        destroyed = true
        capture.removeStopListener(captureStopped)
        watch = null
        handler.removeCallbacksAndMessages(null)
        overlay.hide()
    }
}
