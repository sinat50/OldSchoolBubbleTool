package com.sinat.osrsbubbletool

import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager

// Takes screenshots of the screen after you allow screen capture once.
//
// On Android 14+ you can choose to share only one app (Old School RuneScape). Its pictures are
// then just the game's window: they're placed where the game sits on the screen, so every tool
// still works in screen positions, and they're skipped while the game is hidden.
//
// Android only lets an app use each "allow" once: one projection, and one capture display
// on it. Making a second capture display (for example after the screen rotates) makes
// Android end the capture, and the permission question comes back. So this sets up the
// capture display once and only resizes it afterwards, which keeps capture on until the
// bubble is closed or you stop it yourself.
class ScreenCapturer(
    private val game: GameScreen,       // the screen to capture: the one the game is on
    private val onStopped: () -> Unit   // capture ended (stopped from the status bar, etc.)
) {
    private val context = game.context
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var width = 0
    private var height = 0
    private var paused = false

    // Android 14+: the size of what's being captured (0 until Android says), and whether it's
    // on screen. When sharing one app, it's hidden while you're in another app.
    private var contentW = 0
    private var contentH = 0
    private var visible = true

    // When no tool has looked at the screen for a few seconds, the capture is paused: Android
    // stops copying the screen, which costs nothing, but the permission stays so there's no
    // need to ask again. It restarts by itself the next time a tool needs it.
    private val pauseWhenIdle = Runnable { pause() }

    val isActive: Boolean get() = projection != null && display != null

    // True while only the game is shared and you've left it (you're in another app or on the home screen)
    val contentHidden: Boolean get() = !visible

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            handler.post {
                val wasActive = projection != null
                cleanUp()
                if (wasActive) onStopped()
            }
        }

        // Android 14+: the captured area changed size (for example the screen rotated)
        override fun onCapturedContentResize(width: Int, height: Int) {
            handler.post {
                contentW = width
                contentH = height
                resizeTo(width, height)
            }
        }

        // Android 14+: the shared app was hidden or shown again
        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            handler.post {
                visible = isVisible
                if (!isVisible) drain()   // don't keep the last picture from before it was hidden
            }
        }
    }

    // Starts capture with the answer from the permission question
    fun start(resultCode: Int, data: Intent) {
        stop()
        // (asked for by the app, not the bubble: Android holds on to whoever asked long after the sharing has ended, and a closed bubble would
        // stay in the memory with every tool that was opened)
        // (from the second screen when the game is there: Android 13 captures the screen that asks. With the main one, as always)
        val app = context.applicationContext
        val asker = if (game.number == ScreenChoice.MAIN) app else Screens.displays(app).getDisplay(game.number)?.let { app.createDisplayContext(it) }
            ?: throw IllegalStateException("the second screen is gone")
        val manager = asker.getSystemService(MediaProjectionManager::class.java)
        val p = manager.getMediaProjection(resultCode, data)
            ?: throw IllegalStateException("Android didn't allow screen capture")
        p.registerCallback(callback, handler)   // Android 14+ requires this before capturing
        projection = p

        val (w, h, dpi) = screenSize()
        width = w
        height = h
        val r = newReader(w, h)
        reader = r
        display = p.createVirtualDisplay(
            ScreenChoice.CAPTURE_NAME, w, h, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, handler
        ) ?: throw IllegalStateException("couldn't start screen capture")
        paused = false
        touch()
    }

    private companion object {
        const val IDLE_PAUSE_MS = 3_000L
        const val SPARE_MS = 5_000L   // the spare picture's memory is let go this long after a tool last took one
    }

    // Called whenever a tool uses the capture: makes sure it's running, and pauses it again
    // once nothing has used it for a few seconds
    private fun touch() {
        resume()
        handler.removeCallbacks(pauseWhenIdle)
        handler.postDelayed(pauseWhenIdle, IDLE_PAUSE_MS)
    }

    private fun resume() {
        if (!paused) return
        val d = display ?: return
        val r = reader ?: return
        d.surface = r.surface
        paused = false
    }

    private val rests = CaptureRest()     // which tools need it, and when

    // For a tool that looks only now and then (the Idle Notifier, once a second): pauses the capture straight after
    // its look instead of 3 seconds later, so Android isn't copying every screen frame in between. Left running for a
    // tool that never rests (a puzzle guide looks many times a second), and for another one that's about to look.
    fun rest(tool: Any) {
        if (rests.rested(tool.javaClass, SystemClock.uptimeMillis()) && !paused && display != null) {
            handler.removeCallbacks(pauseWhenIdle)
            pause()
        }
    }

    // Starts the capture again a moment before that tool's next look, so a fresh picture is ready by then. (It still pauses
    // by itself after a few seconds if no look follows.)
    fun wake(tool: Any) {
        if (display == null) return
        rests.woken(tool.javaClass, SystemClock.uptimeMillis())
        resume()
        handler.removeCallbacks(pauseWhenIdle)
        handler.postDelayed(pauseWhenIdle, IDLE_PAUSE_MS)
    }

    private fun pause() {
        val d = display ?: return
        d.surface = null   // stops screen copying without ending the capture
        paused = true
        drain()
    }

    // Throws away any old pictures so the next one is fresh
    private fun drain() {
        val r = reader ?: return
        while (true) {
            val old = try { r.acquireNextImage() } catch (e: Exception) { null } ?: break
            old.close()
        }
    }

    // Makes the capture match the screen again (after the phone turns), without starting over
    fun matchScreenSize() {
        touch()
        if (singleAppScreen() != null) return   // Android tells us the game's size itself
        val (w, h, _) = screenSize()
        resizeTo(w, h)
    }

    // When only one app is shared and its window is smaller than the screen: the screen's size (width to height), so
    // a look needs to ask for it only once. Otherwise null. (A single app that fills the screen is treated just like
    // the whole screen; and with the whole screen shared the size isn't asked for at all.)
    private fun singleAppScreen(): Pair<Int, Int>? {
        if (contentW <= 0 || contentH <= 0) return null
        val (w, h, _) = screenSize()
        return if ((contentW == w && contentH == h) || (contentW == h && contentH == w)) null else w to h
    }

    // Where the shared app's top-left corner is on the screen (w x h). Android doesn't say, so it's
    // worked out from the gap: a game moved aside for the camera cutout sits next to it,
    // otherwise it's centred. (The cutout is looked up every time: turning the phone right round
    // moves it to the other side without changing the screen's size.)
    private fun contentOffset(cw: Int, ch: Int, w: Int, h: Int): Pair<Int, Int> {
        val dx = (w - cw).coerceAtLeast(0)
        val dy = (h - ch).coerceAtLeast(0)
        var left = 0; var right = 0; var top = 0; var bottom = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val cut = context.getSystemService(DisplayManager::class.java)
                    .getDisplay(game.number)?.cutout
                if (cut != null) { left = cut.safeInsetLeft; right = cut.safeInsetRight; top = cut.safeInsetTop; bottom = cut.safeInsetBottom }
            } catch (e: Exception) {
                // no cutout information: centre it
            }
        }
        fun place(gap: Int, before: Int, after: Int) = when {
            gap == 0 -> 0
            before > 0 && kotlin.math.abs(gap - before) <= 2 -> gap          // gap is on the cutout side before it
            after > 0 && kotlin.math.abs(gap - after) <= 2 -> 0               // gap is after it
            before + after > 0 && kotlin.math.abs(gap - before - after) <= 2 -> before
            else -> gap / 2
        }
        return Pair(place(dx, left, right), place(dy, top, bottom))
    }

    private fun resizeTo(w: Int, h: Int) {
        val d = display ?: return
        if (w <= 0 || h <= 0 || (w == width && h == height)) return
        val dpi = context.resources.displayMetrics.densityDpi
        val old = reader
        val r = newReader(w, h)
        d.resize(w, h, dpi)
        if (!paused) d.surface = r.surface
        reader = r
        width = w
        height = h
        old?.close()
    }

    // How take and sample both start: the capture is used (so it runs, and pauses again later), and the newest
    // screen image is taken from it. Null while the shared game is hidden, or if nothing has changed since the last one.
    // The caller closes the image.
    private fun latestImage(): android.media.Image? {
        touch()
        if (!visible) { drain(); return null }   // the shared game is hidden
        val r = reader ?: return null
        val image = try {
            r.acquireLatestImage()
        } catch (e: Exception) {
            null
        }
        rests.used(image != null, SystemClock.uptimeMillis())
        return image
    }

    // Where an image from the capture goes on the screen: usually it's the whole screen; with only the game shared, in a
    // window smaller than the screen, the screen's size and where the window's top-left corner is
    private class Place(val screenW: Int, val screenH: Int, val left: Int = 0, val top: Int = 0)

    private fun placeOf(image: android.media.Image): Place {
        val screen = singleAppScreen()
        if (screen != null) {
            val (w, h) = screen
            if (image.width <= w && image.height <= h) {   // (bigger: the phone is mid-turn, so it's used as it is)
                val (x, y) = contentOffset(image.width, image.height, w, h)
                if (x + image.width <= w && y + image.height <= h) return Place(w, h, x, y)
            }
        }
        return Place(image.width, image.height)
    }

    // The pictures lent to the tools, and letting the spare one's memory go once no tool has taken one for a while
    private val pictures = PicturePool()
    private val dropSparePicture = Runnable { pictures.dropSpare() }

    // The newest picture of the whole screen, or null if nothing has changed since the last one. It's the tool's own until
    // it hands it back with `done`, as soon as it has read it: it may be read on another thread for as long as that takes,
    // as the capture's own image is let go here at once (so the capture can pause, rest or change size meanwhile).
    // Copying it takes about 5 ms.
    fun take(): ScreenPicture? {
        val image = latestImage() ?: return null
        image.use {
            val picture = pictures.take()
            try {
                val plane = image.planes[0]
                val at = placeOf(image)
                picture.load(plane.buffer, plane.rowStride, image.width, image.height, at.screenW, at.screenH, at.left, at.top)
                return picture
            } catch (e: RuntimeException) {   // an odd picture from the phone: skip it rather than crash
            } catch (e: OutOfMemoryError) {   // (a phone very short of memory: the same)
            }
            done(picture)
            return null
        }
    }

    // A tool has read its picture (any thread): the next look, whichever tool's it is, uses its memory again
    fun done(picture: ScreenPicture) {
        pictures.giveBack(picture)
        handler.removeCallbacks(dropSparePicture)
        handler.postDelayed(dropSparePicture, SPARE_MS)
    }

    // The newest screen image, read straight from the capture without copying it.
    // Quicker when only a few pixels are needed (each one is slower to look up than in a ScreenPicture). Null if nothing changed.
    // When only the game is shared, (offsetX, offsetY) is where its picture sits on the screen:
    // width and height are the screen's, and anything outside the game reads as black.
    class Frame(
        buffer: java.nio.ByteBuffer,
        private val rowStride: Int,
        private val pixelStride: Int,
        override val width: Int,
        override val height: Int,
        private val offsetX: Int = 0,
        private val offsetY: Int = 0,
        private val imageW: Int = width,
        private val imageH: Int = height
    ) : LightBoxReader.PixelSource {
        // (read a whole pixel at a time, red first)
        private val pixels = buffer.duplicate().order(java.nio.ByteOrder.BIG_ENDIAN)

        override fun rgb(x: Int, y: Int): Int {
            val px = x - offsetX
            val py = y - offsetY
            if (px < 0 || py < 0 || px >= imageW || py >= imageH) return 0
            return pixels.getInt(py * rowStride + px * pixelStride) ushr 8
        }
    }

    fun <T> sample(block: (Frame) -> T): T? {
        val image = latestImage() ?: return null
        image.use {
            val plane = image.planes[0]
            val at = placeOf(image)
            return block(Frame(plane.buffer, plane.rowStride, plane.pixelStride, at.screenW, at.screenH, at.left, at.top, image.width, image.height))
        }
    }

    // Ends capture for good
    fun stop() {
        val p = projection
        cleanUp()
        try {
            p?.unregisterCallback(callback)
            p?.stop()
        } catch (e: Exception) {
            // already stopped
        }
    }

    private fun cleanUp() {
        handler.removeCallbacks(pauseWhenIdle)
        paused = false
        display?.release()
        display = null
        reader?.close()
        reader = null
        pictures.dropSpare()
        projection = null
        width = 0
        height = 0
        contentW = 0
        contentH = 0
        visible = true
    }

    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)

    // The full screen size in pixels, and the screen's dots per inch
    private fun screenSize(): Triple<Int, Int, Int> {
        val (w, h) = fullScreenSize(game.windowManager)
        return Triple(w, h, context.resources.displayMetrics.densityDpi)
    }
}

// The full screen size in pixels (width to height), including the status bar and navigation bar. Shared by the
// bubble and the screen capture, so both always agree on it.
fun fullScreenSize(wm: WindowManager): Pair<Int, Int> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.currentWindowMetrics.bounds.let { it.width() to it.height() }
    } else {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        m.widthPixels to m.heightPixels
    }
