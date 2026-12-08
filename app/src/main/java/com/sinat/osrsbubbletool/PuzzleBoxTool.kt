package com.sinat.osrsbubbletool

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.get
import java.util.Locale
import kotlin.math.abs

// The Puzzle Box Solver tool: finds the puzzle on screen, reads the tiles, solves it,
// and guides you with outlines on the puzzle while this window stays out of the way.
class PuzzleBoxTool(
    private val context: Context,
    windowManager: WindowManager,
    private val capture: CaptureManager,
    setOverlaysVisible: (Boolean) -> Unit,
    private val hideWindow: () -> Unit
) {
    companion object {
        const val CAPTURE_DELAY_MS = 500L  // wait after hiding the bubble before taking a screenshot
        const val MIN_FIT_CONFIDENCE = 2f  // below this, the line-up step is ignored
        // How often to check the puzzle while guiding you. A look reads only a few hundred pixels, so looking every
        // 40 ms instead of 80 (November 2026) costs little and lets the guide keep up with fast taps.
        const val TRACK_INTERVAL_MS = 40L
        const val SETTLE_MS = 160L         // a move off the plan counts once seen twice in a row, or after this long
                                           // (a planned move counts at once: see MoveFollower.look)
        const val REPLAN_TRIES = 3         // a re-read that isn't sure is tried on this many pictures before giving up
        const val LOOKAHEAD = 6            // how many planned moves ahead a fast tapper can get
        const val LOST_AFTER_MS = 6_000L   // stop guiding if the tiles can't be read for this long
        const val GONE_READS = 2           // frame missing this many looks in a row (~0.16 s) = closed
        const val SOLVED_SHOW_MS = 2_500L  // how long "Solved!" stays up
        const val REPLAN_WAIT_MS = 150L    // let the outlines disappear before re-reading the tiles
    }

    private val ui = Ui(context)
    private val handler = Handler(Looper.getMainLooper())
    private val puzzleArea = PuzzleAreaOverlay(context, windowManager)
    private val guide = MoveGuideOverlay(context, windowManager)
    private val prefs = context.getSharedPreferences("puzzle_box", Context.MODE_PRIVATE)
    private val references = PuzzleReferences(context)
    private var status: TextView? = null
    private var scanButton: TextView? = null
    private var areaButton: TextView? = null
    private var destroyed = false

    // Guiding state
    private var lastArea: Rect? = null        // where the tiles are, in screenshot pixels
    private var lastFrame = IntArray(0)       // the frame's colours around them when found (PuzzleFinder.frameColours)
    private var puzzleName = ""
    // the plan, how far along it you are, and the board as it is now (MoveFollower, tested on the PC)
    private val follower = MoveFollower(SETTLE_MS, LOOKAHEAD)
    private var lastSeen = 0L
    private var lastMoveAt = 0L                // when a move was last seen (or the plan made): see GUIDE_IDLE_STOP_MS
    private var tracking = false
    private var solving = false
    private var scanning = false               // from tapping Scan until the tiles are read (or the scan fails)
    private var misses = 0                     // looks in a row where the puzzle's frame wasn't there
    private var finished = false               // solved, showing "Solved!" for a moment
    private var finishes = 0                   // how many times "Solved!" has come up (a tile can jump back after it)
    private var replanAt = 0L                  // when to re-read the tiles, or 0 if not needed
    // changes whenever guiding stops, so old results are ignored (@Volatile: a search still running in the
    // background reads it too, and gives up as soon as it changes)
    @Volatile private var planId = 0
    private var replanFree: Set<Int>? = null   // the positions to re-read (null = the whole board)
    private var replanTries = 0

    private val captureStopped: () -> Unit = { onCaptureStopped() }
    private val hider = PictureHider(setOverlaysVisible)   // the bubble and window, hidden while a picture is taken

    init {
        capture.addStopListener(captureStopped)
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    // ---------------- Window contents ----------------

    fun buildView(): View {
        // (this window is small and sits over the game: the two buttons share one row, and drop the usual smallest width)
        scanButton = ui.button("Scan puzzle", Ui.ButtonStyle.GOLD) { if (tracking || solving) stopGuide("Stopped.") else scan() }.apply {
            minWidth = 0
            setPadding(dp(4), 0, dp(4), 0)
        }
        areaButton = ui.button("Set area") { toggleAreaSetup() }.apply {
            minWidth = 0
            setPadding(dp(4), 0, dp(4), 0)
        }
        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            addView(scanButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
            addView(areaButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { leftMargin = dp(4) })
        }

        // Guide style: coloured boxes around the tiles, or dots that shrink with each move
        guide.dots = prefs.getBoolean("dots", false)
        val styleChoice = ui.choices(listOf(false to "Boxes", true to "Dots"), guide.dots) { dots ->
            guide.dots = dots
            prefs.edit { putBoolean("dots", dots) }
            if (tracking && !finished && follower.solution.isNotEmpty()) status?.text = moveText()   // (the words match the look)
        }.apply {
            for (i in 0 until childCount) (getChildAt(i) as TextView).minHeight = dp(38)   // (a little low, to fit this window)
        }
        val styleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.text("Moves:", 12f, Palette.MUTED, 500),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
            addView(styleChoice, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        status = ui.text("Open a puzzle box and tap Scan puzzle. Moves appear on it.", 12f).apply {
            setPadding(0, dp(4), 0, dp(4))
        }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.SURFACE)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            addView(buttonRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(status, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(styleRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    // The main button: gold to scan, and a red-worded Stop while solving or guiding
    private fun showScanButton(guiding: Boolean) {
        showSolverButton(ui, scanButton ?: return, guiding, "Scan puzzle")
    }

    // ---------------- Puzzle area by hand (only needed if it can't be found automatically) ----------------

    private fun toggleAreaSetup() {
        if (puzzleArea.isShowing) {
            puzzleArea.saveAndHide()
            areaButton?.text = "Set area"
            status?.text = "Area saved. Tap Scan puzzle."
        } else {
            stopGuide(null)
            puzzleArea.show()
            areaButton?.text = "Save area"
            status?.text = "Only needed if Scan can't find the puzzle. Drag the gold frame roughly " +
                "over the tiles, then tap Save area."
        }
    }

    // ---------------- Scanning ----------------

    private fun scan() {
        stopGuide(null)
        if (puzzleArea.isShowing) toggleAreaSetup() // save and hide the frame so it's not in the screenshot

        // Capture is off (first scan since the bubble started): ask Android once
        if (askForCapture(capture, { status?.text = it }, { destroyed }) { scan() }) return

        status?.text = "Looking for the puzzle..."
        scanning = true
        val id = planId   // changes if you stop, rotate or set the area meanwhile: then this scan is dropped
        capture.matchScreenSize()
        hider.hide()
        handler.postDelayed({
            if (destroyed) return@postDelayed
            val shot = capture.grab()
            hider.show()
            if (id != planId) return@postDelayed
            if (shot == null) {
                scanning = false
                status?.text = "Couldn't capture the screen. Try again."
                return@postDelayed
            }
            // Finding and lining up the puzzle takes a moment, so it's done in the background
            // (on the main thread it could make the game stutter)
            Thread {
                val found = PuzzleFinder.findTiles(LightBoxReader.Pixels(shot))
                val result = prepare(shot, found)
                handler.post { if (!destroyed && id == planId) showResult(result, id) }
            }.start()
        }, CAPTURE_DELAY_MS)
    }

    // What a scan found. rough: where the puzzle roughly is (null = not found); area: the tiles, lined up
    // exactly; puzzle: the tiles cut out (null = off the screen), with `margin` extra pixels on every side so the
    // area can be nudged (TileMatcher.identifyNudged; margin 0 near the screen's edge); frame: the frame's colours
    // around them. (Nothing is shown in the window: the screenshot is let go once the tiles are read.)
    private class Scan(val rough: Rect?, val area: Rect?, val lined: Boolean, val fitConfidence: Float,
                       val puzzle: Bitmap?, val frame: IntArray = IntArray(0), val margin: Int = 0)

    // The slow part of a scan (background thread): line the grid up and cut out the tiles
    private fun prepare(shot: Bitmap, found: Rect?): Scan {
        val rough = found ?: puzzleArea.savedArea(shot.width, shot.height)
            ?: return Scan(null, null, false, 0f, null)

        // Line the grid up exactly. When the puzzle was found by its frame, that's already
        // exact, so the line-up is only used if it agrees closely.
        val fit = GridFinder.find(shot, rough)
        val fitWorked = fit != null && fit.confidence >= MIN_FIT_CONFIDENCE
        val area = when {
            found != null && fitWorked && closeTo(fit!!.area, found) -> fit.area
            found != null -> found
            fitWorked -> fit!!.area
            else -> rough
        }
        val lined = found != null || fitWorked
        val confidence = fit?.confidence ?: 0f

        val puzzle = crop(shot, area) ?: return Scan(rough, area, lined, confidence, null)
        val frame = PuzzleFinder.frameColours(BitmapPixels(shot), area)
        // the tiles with a margin around them, if it's all on the screen
        val margin = TileMatcher.nudgeMargin(puzzle.width)
        val wide = Rect(area).apply { inset(-margin, -margin) }
        if (puzzle.width == area.width() && puzzle.height == area.height() &&
            wide.left >= 0 && wide.top >= 0 && wide.right <= shot.width && wide.bottom <= shot.height) {
            val wider = Bitmap.createBitmap(shot, wide.left, wide.top, wide.width(), wide.height())
            return Scan(rough, area, lined, confidence, wider, frame, margin)
        }
        return Scan(rough, area, lined, confidence, puzzle, frame)
    }

    private fun showResult(scan: Scan, id: Int) {
        if (scan.rough == null) {
            scanning = false
            status?.text = "Couldn't find the puzzle. Make sure it's open and not covered, then scan again. " +
                "If it still isn't found, use Set area."
            return
        }
        val area = scan.area
        val puzzle = scan.puzzle
        if (area == null || puzzle == null) {
            scanning = false
            status?.text = "The puzzle area is off the screen. Scan again."
            return
        }
        lastArea = Rect(area)
        lastFrame = scan.frame

        val lined = scan.lined
        if (!lined) {
            val score = String.format(Locale.US, "%.1f", scan.fitConfidence)
            status?.text = "Couldn't line up the grid (confidence $score), so your frame was used."
        } else {
            status?.text = "Reading the tiles..."
        }

        // Identify the tiles by comparing them with each puzzle's colour summaries
        references.load { puzzles, error ->
            if (destroyed || id != planId) return@load   // stopped while the file was being read
            if (puzzles == null) {
                scanning = false
                status?.text = "Couldn't read the puzzle data: $error."
                return@load
            }
            // (in the background, like identify: a nudged reading can take a few tries)
            val margin = scan.margin
            Thread {
                val pixels = IntArray(puzzle.width * puzzle.height)
                puzzle.getPixels(pixels, 0, puzzle.width, 0, 0, puzzle.width, puzzle.height)
                val nudged = try { TileMatcher.identifyNudged(pixels, puzzle.width, puzzle.height, margin, puzzles) }
                             catch (e: Exception) { null }
                handler.post {
                    if (destroyed || id != planId) return@post   // stopped meanwhile
                    if (nudged == null) {
                        scanning = false
                        status?.text = "Couldn't read the tiles. Try scanning again."
                        return@post
                    }
                    // the guide follows the tiles where they were read best
                    if (nudged.dx != 0 || nudged.dy != 0) lastArea?.offset(nudged.dx, nudged.dy)
                    showMatch(nudged.result, lined)
                }
            }.start()
        }
    }

    // Two areas are the same puzzle position to within 4% of its size
    private fun closeTo(a: Rect, b: Rect): Boolean {
        val tol = b.width() * 0.04f
        return abs(a.left - b.left) <= tol && abs(a.top - b.top) <= tol &&
            abs(a.right - b.right) <= tol && abs(a.bottom - b.bottom) <= tol
    }

    private fun showMatch(match: TileMatcher.Result, lined: Boolean) {
        scanning = false   // (solving takes over from here)

        // (the numbers: the average difference, how much worse the next puzzle fits, and the worst tile; shown only
        // when a reading is refused, so the owner can report them, TileMatcher.MAX_...)
        val gridNote = if (lined) "" else " (Grid wasn't lined up, so the reading may be off.)"
        val fixNote = if (match.correctedPositions.isEmpty()) "" else
            " Two look-alike tiles were swapped to make it solvable."

        val doubt = match.doubt()
        if (doubt == null) {
            status?.text = "${match.puzzleName}.$gridNote$fixNote Working out the moves..."
            solveAndGuide(match.board, match.puzzleName)
        } else {
            status?.text = "Couldn't read the tiles clearly: $doubt (${match.numbers()}).$gridNote Is something covering " +
                "the puzzle? Scan again."
        }
    }

    // ---------------- Solving and guiding ----------------

    // keepLooks: the tiles' looks at the last move still match this board (a re-plan straight from a known move),
    // so moves made while the new plan is worked out can still be told
    private fun solveAndGuide(board: IntArray, name: String, keepLooks: Boolean = false) {
        val id = planId
        solving = true
        showScanButton(true)
        val start = board.copyOf()
        Thread {
            // (the search gives up once you stop, turn the phone or close the tool, so Stop and Scan never leave
            // two searches running at once)
            val moves = try { PuzzleSolver.solve(start) { id != planId } }
                catch (e: OutOfMemoryError) { null }   // a very hard scramble on a low-memory phone
            handler.post {
                if (id != planId || destroyed) return@post  // guiding was stopped meanwhile
                solving = false
                when {
                    moves == null -> stopGuide("Couldn't work out a solution. Try scanning again.")
                    moves.isEmpty() -> {
                        if (guide.isShowing) finish() else stopGuide("This puzzle is already solved!")
                    }
                    else -> startGuide(moves, start, name, keepLooks)
                }
            }
        }.start()
    }

    private fun startGuide(moves: List<Int>, start: IntArray, name: String, keepLooks: Boolean) {
        val area = lastArea ?: return
        val firstTime = !guide.isShowing
        puzzleName = name
        follower.start(moves, start, keepLooks)
        lastSeen = SystemClock.uptimeMillis()
        lastMoveAt = lastSeen
        if (firstTime) guide.show(area)
        updateGuide()
        showScanButton(true)
        if (!tracking) {
            tracking = true
            handler.postDelayed(trackRunnable, TRACK_INTERVAL_MS)
        }
        if (firstTime) hideWindow()   // out of the way; tap the bubble to bring it back
    }

    private fun updateGuide() {
        guide.setMoves(follower.solution.drop(follower.step))
        guide.setMessage("Move ${follower.step + 1} of ${follower.solution.size}")
        status?.text = moveText()
    }

    // What to tap, in the words of the chosen look (MoveGuideOverlay): coloured outlines, or yellow dots that are
    // all the same colour and get smaller for each move after
    private fun moveText(): String {
        val move = "Move ${follower.step + 1} of ${follower.solution.size}: "
        return if (guide.dots) move + "tap the tile with the biggest dot. The smaller dots are the next moves."
        else move + "tap the tile outlined in green. Yellow, orange and red are the next moves."
    }

    // Stops guiding. message = what to show in the window, or null to leave it as it is.
    private fun stopGuide(message: String?) {
        scanning = false
        finished = false
        misses = 0
        tracking = false
        solving = false
        replanAt = 0L
        replanFree = null
        replanTries = 0
        handler.removeCallbacks(trackRunnable)
        // stopped while the bubble was hidden for a picture: show it again (a scan waiting for its picture is
        // dropped anyway, as planId changes below)
        hider.show()
        guide.hide()
        follower.stop()
        planId++
        showScanButton(false)
        if (message != null) status?.text = message
    }

    private val trackRunnable = object : Runnable {
        override fun run() {
            if (!tracking) return
            trackOnce()
            if (tracking) handler.postDelayed(this, TRACK_INTERVAL_MS)
        }
    }

    // Checks whether the empty space has moved, reading only a few pixels per tile
    private fun trackOnce() {
        val area = lastArea ?: return
        val now = SystemClock.uptimeMillis()

        // You left the game (when only the game is shared): take the outlines off the screen and stop,
        // rather than leaving them over other apps and watching a screen that can't be seen
        if (capture.gameHidden) {
            stopGuide("You left the game, so the guide stopped. Tap Scan puzzle to carry on.")
            return
        }

        if (solving || replanAt != 0L) {
            // Time to re-read the tiles. This needs the newest picture of the screen, so it goes before the
            // check below, which would use that picture up and leave the re-plan waiting for another one.
            if (!solving && now >= replanAt) {
                // no fresh picture of the screen for a long while: give up rather than show "Re-planning..." for good
                if (now - replanAt > LOST_AFTER_MS) {
                    stopGuide("Lost sight of the puzzle. If it's still open, tap Scan puzzle to carry on.")
                    return
                }
                replanNow(area)
                return
            }
            // While re-planning, still notice if the puzzle is closed, so the guide doesn't linger
            val gone = capture.sample { !PuzzleFinder.frameVisible(it, area, lastFrame) }
            if (gone == true && ++misses >= GONE_READS) {
                stopGuide("The puzzle was closed. Tap Scan puzzle to start again.")
                return
            }
            if (gone == false) misses = 0
            return
        }

        // Stopped by itself after a few minutes with no move (battery: it looks 25 times a second while it guides)
        if (!finished && now - lastMoveAt > GUIDE_IDLE_STOP_MS) {
            stopGuide("No move for 5 minutes, so the guide stopped to save battery. Tap Scan puzzle to carry on.")
            return
        }

        // null = the screen hasn't changed since the last look
        val look = capture.sample {
            if (!PuzzleFinder.frameVisible(it, area, lastFrame)) Look.Closed
            // (also while "Solved!" shows: the game can still make the last tile jump back, see MoveFollower)
            else Look.Tiles(PuzzleFinder.emptySpace(it, area, guide.coveredTiles), PuzzleFinder.tileLooks(it, area))
        }
        if (look == Look.Closed) {
            // closed: clear everything off the screen straight away
            if (++misses >= GONE_READS) {
                stopGuide(if (finished) "Puzzle solved! Scan again for another one."
                          else "The puzzle was closed. Tap Scan puzzle to start again.")
            }
            return
        }
        if (look != null) misses = 0
        val tiles = look as? Look.Tiles
        if (tiles != null) {
            follower.seeLooks(tiles.looks)
            if (tiles.empty == -1) {
                if (now - lastSeen > LOST_AFTER_MS) {
                    stopGuide("Lost sight of the puzzle. If it's still open, tap Scan puzzle to carry on.")
                }
                return
            }
        }
        lastSeen = now
        val event = follower.look(tiles?.empty, now) ?: return
        lastMoveAt = now
        // (a tile that jumps back after "Solved!", or a board that turns out different: the guide carries on)
        if (finished && !(event is MoveFollower.Event.Moved && follower.done)) finished = false
        when (event) {
            is MoveFollower.Event.Moved -> if (follower.done) finish() else updateGuide()
            // a tile jumped back (the game drew its server's board, or you put the tile back): the same plan, a step
            // earlier, with nothing to work out or read
            is MoveFollower.Event.Back -> updateGuide()
            is MoveFollower.Event.OffPlan -> {
                showReplanning()
                solveAndGuide(event.board, puzzleName, keepLooks = true)
            }
            is MoveFollower.Event.Reread -> {
                // read the tiles again (the bubble hidden, as it could be over the puzzle) and work out a new plan
                showReplanning()
                replanFree = event.free
                replanTries = 0
                hider.hide()
                replanAt = SystemClock.uptimeMillis() + REPLAN_WAIT_MS
            }
        }
    }

    // What one look at the puzzle saw (capture.sample gives null instead when the screen hasn't changed)
    private sealed class Look {
        object Closed : Look()      // the puzzle's frame is gone: it was closed
        // where the empty space is (-1: can't tell, a tile is sliding), and the tiles' looks (PuzzleFinder.tileLooks)
        class Tiles(val empty: Int, val looks: IntArray) : Look()
    }

    // A move off the plan: the guide waits for the new plan
    private fun showReplanning() {
        guide.setMoves(emptyList())
        guide.setMessage("Re-planning...", MoveGuideOverlay.MOVE_COLORS[1])
        status?.text = "That wasn't the planned move, so the app is working out a new plan..."
    }

    private fun replanNow(area: Rect) {
        val shot = capture.grab() ?: return   // wait for a fresh picture
        hider.show()
        // the puzzle closed just after the move: there's nothing to read (the tiles would be read from the game)
        if (!PuzzleFinder.frameVisible(BitmapPixels(shot), area, lastFrame)) {
            stopGuide("The puzzle was closed. Tap Scan puzzle to start again.")
            return
        }
        val puzzle = crop(shot, area) ?: return
        replanAt = 0L
        solving = true
        val id = planId   // changes if you stop or scan again meanwhile: then this re-plan is dropped
        val known = follower.board?.copyOf()
        val free = replanFree
        references.load { puzzles, _ ->
            if (!tracking || id != planId) return@load
            if (puzzles == null) {
                stopGuide("Lost track of the puzzle. Tap Scan puzzle to start again.")
                return@load
            }
            // it's the same puzzle as before, so only compare with that one (quicker, and a half-slid tile
            // can't make it look like a different puzzle)
            val same = puzzles.filter { it.name == puzzleName }.ifEmpty { puzzles }
            identify(puzzle, same, known, free) { match ->
                if (!tracking || id != planId) return@identify
                val doubt = if (match == null) "no reading" else match.doubt()
                if (match == null || doubt != null) {
                    // not sure: try again on the next pictures (a tile may have been mid-slide, or more moves were
                    // made meanwhile, so the whole board is read this time), then give up
                    solving = false
                    replanFree = null
                    if (++replanTries >= REPLAN_TRIES) {
                        stopGuide("Lost track of the puzzle ($doubt). Tap Scan puzzle to start again.")
                    } else {
                        hider.hide()
                        replanAt = SystemClock.uptimeMillis() + REPLAN_WAIT_MS
                    }
                    return@identify
                }
                replanFree = null
                solveAndGuide(match.board, match.puzzleName)
            }
        }
    }

    // Reads the tiles by comparing them with the colour summaries. It takes a moment, so it's done in the
    // background (on the main thread it could make the game stutter). onDone runs on the main thread.
    // known + free: a re-read of only some tiles (TileMatcher.identify).
    private fun identify(puzzle: Bitmap, puzzles: List<PuzzleReferences.Puzzle>, known: IntArray? = null,
                         free: Set<Int>? = null, onDone: (TileMatcher.Result?) -> Unit) {
        Thread {
            val match = try { TileMatcher.identify(puzzle, puzzles, known, free) } catch (e: Exception) { null }
            handler.post { if (!destroyed) onDone(match) }
        }.start()
    }

    private fun finish() {
        // Keeps watching for a moment: so it disappears the moment the puzzle closes, and because the game can still
        // make the last tile jump back up to a second after the last move (then the guide carries on, trackOnce)
        finished = true
        guide.setMoves(emptyList())
        guide.setMessage("Solved!", GuideColours.GREEN)
        status?.text = "Puzzle solved!"
        val id = planId
        val finish = ++finishes
        handler.postDelayed({
            if (id == planId && finished && finish == finishes) stopGuide("Puzzle solved! Scan again for another one.")
        }, SOLVED_SHOW_MS)
    }

    // Reads a few pixels straight from a picture (LightBoxReader.Pixels copies the whole picture first,
    // which is only worth it when most of it is looked at)
    private class BitmapPixels(private val bitmap: Bitmap) : LightBoxReader.PixelSource {
        override val width get() = bitmap.width
        override val height get() = bitmap.height
        override fun rgb(x: Int, y: Int) = bitmap[x, y]
    }

    private fun crop(shot: Bitmap, area: Rect): Bitmap? {
        val r = Rect(area)
        if (!r.intersect(0, 0, shot.width, shot.height) || r.width() < TileMatcher.GRID || r.height() < TileMatcher.GRID) return null
        return Bitmap.createBitmap(shot, r.left, r.top, r.width(), r.height())
    }

    // Screen capture was turned off (for example from the status bar)
    private fun onCaptureStopped() {
        if (destroyed) return
        stopGuide("Screen capture is off. Tap Scan puzzle to turn it back on.")
    }

    // ---------------- Called by BubbleService ----------------

    // Closing the window keeps the guide going on the puzzle. Tap the bubble to bring
    // the window back, and Stop to end it.
    fun onWindowClosed() {
        if (puzzleArea.isShowing) {
            puzzleArea.hide()
            areaButton?.text = "Set area"
            status?.text = "Area not saved. Tap Set area to try again."   // (the frame and its Save area button are gone)
        }
    }

    fun onRotated() {
        stopGuide("Screen rotated. Tap Scan puzzle to start again.")
        if (puzzleArea.isShowing) {
            puzzleArea.hide()
            areaButton?.text = "Set area"
        }
    }

    // Scanning, solving or guiding (the bubble waits for this before rebuilding the tools for dark mode)
    fun isGuiding() = scanning || solving || tracking || guide.isShowing

    fun destroy() {
        destroyed = true
        capture.removeStopListener(captureStopped)
        // closed down in the half second before a picture: show the bubble and window again, since the
        // step that would have done it is cancelled below
        hider.show()
        handler.removeCallbacksAndMessages(null)   // including a scan that was about to take its picture
        stopGuide(null)
        puzzleArea.hide()
    }
}
