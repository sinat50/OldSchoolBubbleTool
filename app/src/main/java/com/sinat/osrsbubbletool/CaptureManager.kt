package com.sinat.osrsbubbletool

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.IntentCompat

// Screen capture shared by every tool. Android asks for permission once, and capture
// then stays on until the bubble is closed (or you stop it from the status bar).
class CaptureManager(
    private val context: Context,
    private val game: GameScreen,                    // the screen the game is on
    private val windowsChangedAt: () -> Long,        // when one of the bubble's windows last changed (uptime, ms)
    private val onActiveChanged: (Boolean) -> Unit   // lets the bubble update its notification
) {
    companion object {
        private const val RETRY_ASK_MS = 5_000L  // ask again if an earlier request got no answer
    }

    private val capturer = ScreenCapturer(game) { handleStopped() }
    private val waiting = mutableListOf<(Boolean) -> Unit>()
    private val stopListeners = mutableListOf<() -> Unit>()
    private var lastAskedAt = 0L
    private var shuttingDown = false
    private var starting = false   // allowed, and waiting a moment to start (AYN devices, see onPermissionResult)
    private val handler = Handler(Looper.getMainLooper())

    val isActive: Boolean get() = capturer.isActive

    // Only the game is shared (Android 14+) and you've left it. The screen can't be seen until you go back.
    val gameHidden: Boolean get() = capturer.contentHidden

    // Why the last request failed, to show to you
    var lastError: String? = null
        private set

    // Makes sure capture is on, asking Android for permission if needed.
    // onResult(true) means screenshots can be taken now.
    fun request(onResult: (Boolean) -> Unit) {
        if (capturer.isActive) {
            onResult(true)
            return
        }
        if (!ScreenChoice.canRead(game.number, Build.VERSION.SDK_INT)) {
            lastError = "on this device, apps can only see the ${Screens.mainName()}. Play there, and set it in the bubble's Settings"
            onResult(false)
            return
        }
        waiting.add(onResult)
        if (starting) return   // (it's about to start)
        val now = SystemClock.uptimeMillis()
        // Not while the question is already on screen, or it would be asked twice
        // (unless it's been a while: it may have been left behind in the background)
        val questionUp = CapturePermissionActivity.showing && now - lastAskedAt < 30_000
        if (!questionUp && (waiting.size == 1 || now - lastAskedAt > RETRY_ASK_MS)) {
            lastAskedAt = now
            val ask = Intent(context, CapturePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            Screens.openOn(game.number, context) { context.startActivity(ask, it) }   // (on the game's screen, where you're looking)
        }
    }

    // Tools register here to hear when capture turns off
    fun addStopListener(listener: () -> Unit) {
        stopListeners.add(listener)
    }

    // A tool closing down: stop telling it (otherwise the list keeps every closed tool, and its pictures, in memory)
    fun removeStopListener(listener: () -> Unit) {
        stopListeners.remove(listener)
    }

    // Called by the bubble when Android answers the permission question
    fun onPermissionResult(intent: Intent) {
        val resultCode = intent.getIntExtra(BubbleService.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, BubbleService.EXTRA_RESULT_DATA, Intent::class.java)
        if (resultCode == Activity.RESULT_OK && data != null) {
            starting = true
            startWhenStill(resultCode, data, SystemClock.uptimeMillis())
        } else {
            lastError = "permission wasn't given"
            answer(false)
        }
    }

    // Starts the capture: at once, except on AYN devices (the Thor), where it waits until no window has changed for a
    // second (ScreenChoice.captureWait says why). `closedAt`: when Android's question closed.
    private fun startWhenStill(resultCode: Int, data: Intent, closedAt: Long) {
        if (shuttingDown) return
        val wait = ScreenChoice.captureWait(Build.MANUFACTURER, SystemClock.uptimeMillis() - maxOf(closedAt, windowsChangedAt()))
        if (wait > 0) {
            handler.postDelayed({ startWhenStill(resultCode, data, closedAt) }, wait)
            return
        }
        starting = false
        var ok = false
        try {
            onActiveChanged(true)   // Android requires this before capture starts
            capturer.start(resultCode, data)
            ok = true
            lastError = null
        } catch (e: Exception) {
            capturer.stop()   // don't leave a half-started capture running
            onActiveChanged(false)
            lastError = e.message ?: "unknown error"
        }
        answer(ok)
    }

    // Tells the tools waiting for the capture whether it's on
    private fun answer(ok: Boolean) {
        val callbacks = waiting.toList()
        waiting.clear()
        callbacks.forEach { it(ok) }
    }

    fun matchScreenSize() = capturer.matchScreenSize()

    // The newest picture of the screen, or null if nothing new is ready. The tool's own until it hands it back with `done`,
    // which it must do as soon as it has read it (on any thread): the same memory is then used for the next look.
    fun take(): ScreenPicture? = capturer.take()
    fun done(picture: ScreenPicture) = capturer.done(picture)

    // Looks at the newest screen image without making a picture of it (quick). Null if nothing changed.
    fun <T> sample(block: (ScreenCapturer.Frame) -> T): T? = capturer.sample(block)

    // For a tool that looks once in a while: pause straight after a look, and start again just before the next
    // (see ScreenCapturer.rest and wake; `tool`: itself)
    fun rest(tool: Any) = capturer.rest(tool)
    fun wake(tool: Any) = capturer.wake(tool)

    // Turns capture off for good (when the bubble closes)
    fun shutdown() {
        shuttingDown = true
        handler.removeCallbacksAndMessages(null)
        waiting.clear()
        capturer.stop()
    }

    private fun handleStopped() {
        if (shuttingDown) return
        onActiveChanged(false)
        stopListeners.toList().forEach { it() }
    }
}
