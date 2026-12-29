package com.sinat.osrsbubbletool

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withRotation
import com.sinat.osrsbubbletool.ToaColours.GLYPH_LIT
import com.sinat.osrsbubbletool.ToaColours.INK
import com.sinat.osrsbubbletool.ToaColours.MISS_GREY
import com.sinat.osrsbubbletool.ToaColours.OBELISK
import com.sinat.osrsbubbletool.ToaColours.OBELISK_LIT
import com.sinat.osrsbubbletool.ToaColours.TILE
import com.sinat.osrsbubbletool.ToaColours.TILE_HIDDEN
import com.sinat.osrsbubbletool.ToaColours.TILE_LIT
import com.sinat.osrsbubbletool.ToaColours.YELLOW
import com.sinat.osrsbubbletool.ToaPuzzles.Symbol
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// ToA Puzzle Helper: the five Path of Scabaras puzzles in the Tombs of Amascut, and the Path of Het's mirror puzzle. Each path has a Watch:
// it looks at the screen, works out where you are and what the puzzle shows (ScabarasReader, HetReader), and draws the answer on a small map
// at the bottom of the screen. The path of Scabaras' Watch goes on with you from puzzle to puzzle. Or you tap in what you see on the map
// yourself (Solve manually). What's entered is kept while the bubble is running, so you can close the window between puzzles.
class ToaPuzzleTool(
    private val context: Context,
    private val game: GameScreen,
    private val capture: CaptureManager,
    private val setWindowCompact: (Int) -> Unit,  // shrink the window into a corner, or back (BubbleService.COMPACT_…)
    private val bubbleArea: () -> IntArray?,      // where the bubble itself is on screen: left, top, right, bottom
    private val hideWindow: () -> Unit            // closes this tool's window
) {

    companion object {
        // How the Path of Scabaras' Watch works: in the instructions of each of its puzzles
        private const val WATCH_HELP = "Tap Watch at the puzzle, or any time on the Path of Scabaras. This window shrinks to a Stop button and " +
            "the puzzle you're at is drawn at the bottom of the screen, turned to match your camera. It goes on with you from puzzle to puzzle " +
            "until you tap Stop. You can walk, turn and zoom as you like: it only needs to see the puzzle's floor, so don't cover it with your " +
            "chat or inventory. "
        private const val HELP_SIZE_DP = Ui.TAP_SIZE   // the ? button
        private const val SMALL_BUTTON_DP = 28    // how tall the shrunk window's buttons are (every pixel counts in a raid)
        private const val SMALL_ICON_W_DP = 27    // how wide its - and + buttons are
        private const val MAP_CELL_DP = 26        // a square of the boards drawn at the bottom while watching
        private const val ICON_W_DP = 64          // the little board pictures on the list of puzzles
        private const val ICON_H_DP = 44
        private const val HET_MAP_DP = 147        // the Path of Het map drawn at the bottom of the screen (7 dp a square)
        private const val HET_MAP_LEFT_DP = 150   // where that map starts, until it's moved beside the small window
        private const val HOTKEYS_WIDTH = 250f / 1080   // ...and with automatic detection on, when there's no small window: just right of the game's hotkeys
                                                         // (the bottom left corner's buttons reach this far, as a part of the screen's shorter side)
        private const val HET_NOTE_MAX_DP = 170   // the small window's note wraps at this width, so it stays narrow
        private const val HET_NO_WAY_NOTE = "No way misses every fixed mirror, so this is the room's usual way."
        // How often the Path of Scabaras' Watch looks:
        private const val PATH_INTERVAL_MS = 500L         // usually
        private const val PATH_FLASH_MS = 150L            // while the sequence puzzle's tiles may flash (0.6 s each)
        private const val PATH_MATCH_MS = 333L            // at the matching boards (a symbol can vanish when you step off it)
        private const val PATH_QUICK_MS = 40L             // ...or this soon after a look that saw a symbol not settled yet
        private const val PATH_QUICK_LOOKS = 3            // at most this many quick looks in a row (a symbol you stand on
                                                          // that can't be made out mustn't keep it looking flat out)
        private const val PATH_LOST_MS = 2000L            // when no puzzle has been in sight for PATH_LOST_LOOKS looks
        private const val PATH_LOST_LOOKS = 3
        private const val PATH_WATCH_MAX_MS = 600_000L    // Watch stops by itself after 10 minutes
        private const val PATH_NUMBER_MS = 2000L          // how often it looks for the addition puzzle's number in the chat
        private const val QUARTER_SLACK = 55.0            // the maps turn once the camera is this many degrees off them
        private const val RAID_MS = 2500L                 // automatic detection, at none of the puzzles: a look this often...
        private const val RAID_SURE_MS = 600L             // ...and this soon after one that saw a puzzle, to be sure of it
        private const val RAID_MAX_MS = 3_600_000L        // ...for an hour at most
        private const val HET_INTERVAL_MS = 1000L         // how often the Path of Het's Watch looks (once a second)
        private const val HET_SETTLED_MS = 2000L          // ...every 2 seconds once the whole way has been seen
        private const val HET_WATCH_MAX_MS = 600_000L     // ...and stops by itself after 10 minutes
        private const val HET_BAR_WAIT_MS = 10_000L       // how long it waits for Het's seal's bar before showing a room
        private const val REST_FROM_MS = 300L             // the capture rests between looks at least this far apart (battery: Android stops copying the screen)...
        private const val WAKE_AHEAD_MS = 200L            // ...and starts again this long before the next one
        private const val RETRY_MS = 100L                 // no fresh picture yet: look again this soon...
        private const val RETRIES = 3                     // ...this many times at most, then wait for the next look
        private const val BRUSH_MATCHED = 9              // the matching page's brushes after the nine symbols
        private const val BRUSH_ERASE = 10
        // Where each matching tile is drawn: the left board in columns 0-2, the right board in columns 4-6 (the
        // statue sits between them), as (row, column)
        private val MATCH_CELLS = (0 until 18).map { t -> (t % 9) / 3 to (t % 3) + if (t < 9) 0 else 4 }
        private val NO_AREA = IntArray(4)   // an empty area (skipAppAreas)

    }

    private enum class Page(val title: String, val about: String) {
        MENU("", ""),
        LIGHT("Light puzzle", "Eight pressure plates in a ring: light them all"),
        ADDITION("Addition puzzle", "Symbols on the floor that add up to the tablet's number"),
        SEQUENCE("Sequence puzzle", "Tiles light up in turn: step on them in the same order"),
        OBELISK("Obelisk puzzle", "Hit the obelisks in the right order"),
        MATCHING("Matching puzzle", "Two boards of symbols: step on matching pairs"),
        HET("Path of Het: mirrors", "Mirrors turn the beam onto the statue")
    }

    private val ui = Ui(context)
    // The screen that what's being built now goes on: this tool's window, or the game's (`onGameScreen`), which on a
    // two-screen device can be another one, with more or fewer pixels to the inch
    private var buildingFor = context
    private val prefs = context.getSharedPreferences("toa_puzzles", Context.MODE_PRIVATE)
    private lateinit var holder: FrameLayout
    private var scroll: ScrollView? = null
    private var page = Page.MENU
    private var helpOpen = false   // the page's instructions are showing (the ? button)

    // ---------------- What you've entered (kept while the bubble runs) ----------------

    private var lightLit = 0                          // lit plates, one bit each
    private var lightEntered = false                  // you've tapped in what's lit, so show the answer
    private var lightTurn = 0f                        // how far its map is turned to match the camera
    private var additionTarget = 0                    // the tablet's number, 0 = not picked yet
    private val additionNumbers = ToaReader.NumberMemory()   // which number in the chat is this raid's
    private val additionLit = mutableSetOf<Int>()     // tiles already lit (walked on)
    private val sequence = mutableListOf<Int>()       // the tiles that lit up, in order
    private var sequenceTurn = 0f                     // how far the map is turned to match the camera
    private val obeliskOrder = mutableListOf<Int>()   // the right order, as far as it's known
    private val obeliskMisses = mutableSetOf<Int>()   // wrong guesses for the next obelisk
    private val obeliskUndo = ArrayDeque<Pair<List<Int>, Set<Int>>>()
    // what the Path of Scabaras' Watch has made out (the same code the PC replay tests use), with what you've seen on each matching tile
    private val path = ScabarasReader.Memory()
    private val matchMemory get() = path.matching
    private var matchTurn = 0f                        // how far the boards' map is turned (upside down facing west)
    private var matchBrush = 0                       // what a tap does: 0-8 a symbol, or BRUSH_MATCHED, BRUSH_ERASE
    private var matchManual = false                   // the symbols to tap in by hand are showing
    private var lightManual = false                   // each page's "Solve manually" is open (its map can be tapped)
    private var additionManual = false
    private var sequenceManual = false
    private var obeliskManual = false
    private var raidWatching = false                  // automatic detection is on (with the path's or the Path of Het's Watch, while you're at one)
    private val raid = RaidWatch.Memory()             // where its looks say you are
    private var raidStarted = 0L
    private var raidNote: String? = null              // why it stopped, or what it's waiting for
    private var pathWatching = false                  // the Path of Scabaras' Watch is on
    private var pathNote: String? = null              // why it stopped, or what it's waiting for
    private var hetAnswer = -1                        // the Path of Het way picked (0-8), -1 = none yet
    private var hetNoWay = false                      // no way goes round every fixed mirror read: hetAnswer is the usual way
    private var hetRoom = -1                          // the room picked (ToaPuzzles.HET_ROOMS), -1 = none
    private var hetCracked: BooleanArray? = null      // which of its walls are cracked this raid, as read (null: as usual)
    private var hetSeen: List<Int> = emptyList()       // fixed mirrors read on screen this raid (ToaPuzzles.hetSquare)
    private var hetUnseen: List<Int> = emptyList()     // open squares no read could see yet (behind a statue or wall)
    private var hetFacing: Map<Int, ToaPuzzles.Facing> = emptyMap()   // which way the seen ones face, where it was read
    private var hetWatching = false                    // the Path of Het's Watch is on
    private val hetMemory = HetReader.Memory()         // what its looks have made out so far
    private var hetWatchStarted = 0L
    private var hetTracking = false                    // Watch's last look saw the room (else lost, or the walls down)
    private var hetNote: String? = null               // what the last screen reading found

    // Which way the obelisk map is turned, in quarter turns clockwise (0 = the walls at the top and bottom)
    private var obeliskTurns: Int
        get() = prefs.getInt("obelisk_turns", 0)
        set(v) { prefs.edit { putInt("obelisk_turns", v) } }

    // Which way the addition map faces: how many quarter turns from north at the top. Starts with east
    // at the top, as you see the room walking in towards the exit.
    private var additionTurns: Int
        get() = prefs.getInt("addition_turns", 1)
        set(v) { prefs.edit { putInt("addition_turns", v) } }

    // Which way the Path of Het maps face, the same way: 0 north at the top, 1 east, 2 south, 3 west (as you walk
    // in: the room is entered from the east, so the caster is at the far end)
    private var hetTop: Int
        get() = prefs.getInt("het_top", 3)
        set(v) { prefs.edit { putInt("het_top", v) } }

    private val handler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var reading = 0   // counts screen readings, so an old one that finishes late is ignored

    private fun dp(v: Int) = (v * buildingFor.resources.displayMetrics.density).toInt()

    private inline fun onGameScreen(build: () -> Unit) {
        val was = buildingFor
        buildingFor = game.context
        try { build() } finally { buildingFor = was }
    }

    // The bubble is closing
    fun destroy() {
        raidWatching = false
        pathWatching = false
        hetWatching = false
        onScreen = false
        hideMapOverlay()
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        endWatchWorker()
    }

    fun buildView(): View {
        holder = FrameLayout(context).apply { setBackgroundColor(Palette.SURFACE) }
        // the window moved or changed size (shrinking into its corner, a longer note): the Path of Het's map follows it
        holder.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeHetMap() }
        show()
        return holder
    }

    // The window's ◀ button: from a puzzle back to the list
    fun canGoBack() = page != Page.MENU && !raidWatching

    fun goBack() {
        if (canGoBack()) { stopPathWatch(null); stopHetWatch(null); cancelReading(); leaveOnScreen(); page = Page.MENU; helpOpen = false; show(keepScroll = false) }
    }

    // The window was closed: stop watching (nothing can be seen to update) and take the map off the screen. Only automatic detection goes on:
    // the bubble's tag says it's running, and the map shows when you get to a puzzle.
    fun onWindowClosed() {
        if (raidWatching) return
        stopPathWatch(null)
        stopHetWatch(null)
        cancelReading()
        // (and the full page back, since the window opens at its full size again; the small row's Done would do nothing)
        if (onScreen) { onScreen = false; hideMapOverlay(); show() }
    }

    // The phone turned: the puzzle has moved on screen, so watching where it was is no use
    fun onRotated() {
        cancelReading()
        if (raidWatching) { capture.matchScreenSize(); backToRaid(); return }   // (it finds the puzzle again)
        stopPathWatch("Screen rotated. Tap Watch to start again.")
        stopHetWatch("Screen rotated. Tap Watch to start again.")
    }

    // Watching a puzzle (with the window shrunk to a corner): a dark-mode switch waits until it's done
    fun isWatching() = raidWatching || pathWatching || hetWatching

    // Stops waiting for screen-capture permission (what it was asked for doesn't start when it comes)
    private fun cancelReading() {
        reading++
        // notes that said it was waiting ("Waiting for...") would otherwise stay up for good
        fun idle(note: String?) = note?.takeUnless { it.endsWith("...") }
        pathNote = idle(pathNote); hetNote = idle(hetNote); raidNote = idle(raidNote)
    }

    // Done: the full window back, the map off the screen
    private fun leaveOnScreen() {
        stopHetWatch(null)
        if (!onScreen) return
        onScreen = false
        hideMapOverlay()
        setWindowCompact(BubbleService.COMPACT_OFF)
        show()
    }

    private fun open(p: Page) { page = p; helpOpen = false; show(keepScroll = false) }

    // Rebuilds the page. Keeps the scroll position, so tapping the map doesn't jump the page.
    private fun show(keepScroll: Boolean = true) {
        val y = if (keepScroll) scroll?.scrollY ?: 0 else 0
        holder.removeAllViews()
        val s = scrolling {
            // the puzzle's name at the top of its page, so it's clear the right one was picked (not on the few
            // buttons the window shrinks to)
            // (automatic detection: always the first page, with the button that turns it off, whichever puzzle you're at)
            val page = if (raidWatching) Page.MENU else page
            if (page != Page.MENU && !onScreen) addView(label(page.title, 15f, bold = true), full(4))
            when (page) {
                Page.MENU -> menu()
                Page.HET -> if (onScreen) hetSmall() else het()
                Page.LIGHT -> if (onScreen) pathSmall() else light()
                Page.ADDITION -> if (onScreen) pathSmall() else addition()
                Page.SEQUENCE -> if (onScreen) pathSmall() else sequence()
                Page.OBELISK -> if (onScreen) pathSmall() else obelisk()
                Page.MATCHING -> if (onScreen) pathSmall() else matching()
            }
        }
        scroll = s
        holder.addView(s)
        if (y > 0) s.post { s.scrollTo(0, y) }
    }

    // ---------------- The list ----------------

    private fun LinearLayout.menu() {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // (solid red while it's on, like the main screen's Close Bubble)
            addView(if (raidWatching) button("Disable automatic detection") { stopRaid(null) }.apply { setTextColor(Palette.ON_HEAD); ui.press(this, Palette.TAG_RED, Ui.CORNER) }
                else button("Enable automatic detection", Ui.ButtonStyle.GOLD) { watchRaid() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(helpButton(), LinearLayout.LayoutParams(dp(HELP_SIZE_DP), dp(HELP_SIZE_DP)).apply { leftMargin = dp(4) })
        }, full(4))
        help("Automatic detection: turn it on once at the start of the raid. This window closes, and a green tag at the top of the screen shows it's on. " +
            "When you get to a puzzle its map shows at the bottom of the screen, and goes away again when you leave. To turn it off, tap the bubble, then " +
            "Disable automatic detection. It turns itself off once the Path of Scabaras and the Path of Het are both done, or after an hour. For the Path " +
            "of Het, look down at the room from the doorway, zoomed out.\n\n" +
            "Or pick the puzzle you're in: the first five are on the Path of Scabaras, the mirrors on the Path of Het. Each has a Watch of its own; you " +
            "can also tap in what you see yourself, and the answer is marked on the map.")
        raidNote?.let { pageNote(it) }
        if (raidWatching) { raidPage(); return }
        addView(label("Or pick the puzzle you're in", 13f, bold = true), full(8))
        // (the puzzles as one ruled table)
        val table = ui.table()
        addView(table, full(6))
        Page.entries.drop(1).forEach { p ->
            table.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(5), dp(8), dp(5))
                ui.press(this, null)
                // a little picture of the puzzle's board, then its name
                addView(puzzleIcon(p), LinearLayout.LayoutParams(dp(ICON_W_DP), ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(10) })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ui.text(p.title, 14f, Palette.TEXT, 600))
                    addView(ui.note(p.about))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                setOnClickListener { open(p) }
            })
        }
    }

    // A small picture of a puzzle's board for the list, drawn like its map part-way through the puzzle.
    // Tapping it opens the puzzle, like the rest of the button.
    private fun puzzleIcon(p: Page): View {
        val tap = { _: Int -> open(p) }
        return when (p) {
            // the ring of eight plates, three of them lit
            Page.LIGHT -> TapMap(3, 3, (0 until 8).map { ToaPuzzles.lightCell(it) }, maxHeightDp = ICON_H_DP, onTap = tap) { canvas, i, r ->
                if (i == 1 || i == 4 || i == 6) painter.litPlate(canvas, r) else painter.plate(canvas, r)
            }
            // the floor of symbols, with a short walk lit
            Page.ADDITION -> TapMap(5, 5, (0 until 25).map { it / 5 to it % 5 }, maxHeightDp = ICON_H_DP, onTap = tap) { canvas, i, r ->
                val lit = i == 12 || i == 17 || i == 22
                painter.tile(canvas, r, if (lit) TILE_LIT else TILE)
                painter.glyph(canvas, ToaPuzzles.ADDITION_GRID[i], r, if (lit) GLYPH_LIT else YELLOW)
            }
            // the diamond of nine tiles, two of them flashing
            Page.SEQUENCE -> TapMap(5, 5, ToaPuzzles.SEQUENCE_CELLS, maxHeightDp = ICON_H_DP, onTap = tap) { canvas, i, r ->
                if (i == 2 || i == 6) painter.tile(canvas, r, TILE_LIT) else painter.plate(canvas, r)
            }
            // three obelisks on each wall, two lit pink
            Page.OBELISK -> TapMap(3, 3, (0 until ToaPuzzles.OBELISKS).map { o -> (if (o < 3) 0 else 2) to o % 3 },
                maxHeightDp = ICON_H_DP, onTap = tap) { canvas, o, r ->
                painter.tile(canvas, obeliskRect(r), if (o == 0 || o == 4) OBELISK_LIT else OBELISK)
            }
            // both boards: mostly grey, two symbols showing and one matched pair glowing
            Page.MATCHING -> TapMap(3, 7, MATCH_CELLS, maxHeightDp = ICON_H_DP, onTap = tap) { canvas, t, r ->
                when (t) {
                    0, 14 -> { painter.tile(canvas, r, TILE_LIT); painter.glyph(canvas, ToaPuzzles.MATCHING_SYMBOLS[0], r, GLYPH_LIT) }
                    4 -> { painter.tile(canvas, r, TILE); painter.glyph(canvas, ToaPuzzles.MATCHING_SYMBOLS[3], r, YELLOW) }
                    10 -> { painter.tile(canvas, r, TILE); painter.glyph(canvas, ToaPuzzles.MATCHING_SYMBOLS[6], r, YELLOW) }
                    else -> painter.tile(canvas, r, TILE_HIDDEN)
                }
            }
            // the room with one way through it
            Page.HET -> HetMapView(context, painter, hetMapData(ToaPuzzles.HET_ROOMS[0].way, 0, small = true), small = true, dp(ICON_H_DP)) { open(p) }
            Page.MENU -> View(context)
        }
    }

    // ---------------- Light puzzle ----------------

    private fun LinearLayout.light() {
        val answer = ToaPuzzles.solveLights(lightLit)
        addView(bar(button("Watch", Ui.ButtonStyle.GOLD) { watchPath() } to 2f,
            button("Clear") { forgetPath(); lightLit = 0; lightEntered = false; pathNote = null; show() } to 1f), full())
        help(WATCH_HELP + "Here, step on the plates with a green border, in any order. Stepping on a plate switches it and the two " +
            "beside it. Or tap Solve manually and tap each plate that's lit in the game: it glows pale, with a beam of light.")
        pathNote?.let { pageNote(it) }
        // the map to tap is kept behind Solve manually (Watch shows the answer at the bottom of the screen)
        manualButton(lightManual) { lightManual = !lightManual }
        if (lightManual) {
            addView(label("Tap each plate that's lit in the game.", 12f), full(4))
            // the answer only shows once you've told it what's lit, so all eight don't start with borders
            if (!lightEntered) addView(button("None are lit: show the answer") { lightEntered = true; show() }, full(4))
            addView(lightBoardView(230), full(6))
            val steps = Integer.bitCount(answer)
            if (lightEntered) {
                addView(status(if (steps == 0) "All eight lit: done! ✓" else "Step on the $steps green plate${if (steps == 1) "" else "s"}, in any order."), full(6))
            }
        }
    }

    // The ring of plates: lit ones glow, the ones to step on have a green border
    private fun lightBoardView(maxHeightDp: Int): View {
        val answer = ToaPuzzles.solveLights(lightLit)
        return TapMap(3, 3, (0 until 8).map { ToaPuzzles.lightCell(it) }, maxHeightDp = maxHeightDp, turn = lightTurn, onTap = { i ->
            if (lightManual) { lightLit = lightLit xor (1 shl i); lightEntered = true; show() }
        }) { canvas, i, r ->
            if (lightLit shr i and 1 == 1) painter.litPlate(canvas, r) else painter.plate(canvas, r)
            if (lightEntered && answer shr i and 1 == 1) painter.stepHere(canvas, r)
        }
    }

    // Screen capture is asked for once a bubble session. True if it's on; if not, it's asked for (`note` shows
    // what's happening) and `start` runs again once it's allowed.
    private fun captureReady(note: (String) -> Unit, start: () -> Unit): Boolean {
        if (capture.isActive) return true
        note("Waiting for screen-capture permission...")
        show()
        val asked = reading
        capture.request { ok ->
            if (destroyed || asked != reading) return@request   // closed or cancelled while asking
            if (ok) start() else { note("Couldn't turn on screen capture: ${capture.lastError}."); show() }
        }
        return false
    }

    // ---------------- Addition puzzle ----------------

    private fun LinearLayout.addition() {
        tip("open your chat to the Game tab, so the tablet's number shows.")
        // Watch, and the number it read from the chat box
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            fun lp(weight: Float) = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { setMargins(dp(2), 0, dp(2), 0) }
            addView(button("Watch", Ui.ButtonStyle.GOLD) { watchPath() }, lp(2.2f))
            addView(label(if (additionTarget == 0) "–" else "$additionTarget", 20f, bold = true).apply { gravity = Gravity.CENTER }, lp(1f))
            addView(helpButton(), LinearLayout.LayoutParams(dp(HELP_SIZE_DP), dp(HELP_SIZE_DP)).apply { leftMargin = dp(2) })
        }, full(4))
        help(WATCH_HELP + "Here, read the tablet with the chat box open to the Game tab, so the line \"The number … has been hastily chipped into " +
            "the stone.\" shows; − and + correct the number. Walk onto the green tiles one at a time, without crossing any others. It sees which " +
            "tiles you've lit, so if you go another way a new walk is worked out. Going over the number hurts.")
        pathNote?.let { pageNote(it) }
        // By hand: − and + set the number, and tiles you've lit can be tapped on the map
        manualButton(additionManual) { additionManual = !additionManual }
        if (additionManual) {
            addView(numberRow("Number:"), full(4))
            if (additionTarget != 0) addView(label("Went another way? Tap the tiles you lit on the map.", 12f), full(4))
        }
        if (additionTarget == 0) return

        val turns = additionTurns
        val top = listOf("north", "east", "south", "west")[turns]
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("Top of the map: $top", 12f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rowButton("Turn") { additionTurns = (turns + 3) % 4; show() })
            addView(rowButton("Clear") { forgetPath(); additionLit.clear(); show() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(4) })
        }, full(6))

        val answer = ToaPuzzles.solveAddition(additionTarget, additionLit)
        addView(additionBoardView(230), full(6))

        val total = ToaPuzzles.additionTotal(additionLit)
        addView(status(when {
            total == additionTarget -> "That's $additionTarget: done! ✓"
            answer == null && total > additionTarget -> "That's $total, over $additionTarget. When the tiles go dark, tap Clear."
            answer == null -> "No walk adds up from here. When the tiles go dark, tap Clear."
            else -> "Walk the green tiles one at a time."
        }), full(6))
    }

    // The floor of symbols, with the walk's tiles in green
    private fun additionBoardView(maxHeightDp: Int): View {
        val answer = ToaPuzzles.solveAddition(additionTarget, additionLit)
        val turns = additionTurns
        // Screen square (row, column) → tile number on the north-up grid
        val cells = (0 until 25).map { i ->
            // where tile i shows on screen after the turns
            var r = i / 5; var c = i % 5
            repeat(turns) { val nr = 4 - c; c = r; r = nr }
            r to c
        }
        val values = Symbol.entries.map { "${it.value}" }
        return TapMap(5, 5, cells, maxHeightDp = maxHeightDp, onTap = { i ->
            if (additionManual) {
                if (!additionLit.add(i)) additionLit.remove(i)
                show()
            }
        }) { canvas, i, r ->
            val sym = ToaPuzzles.ADDITION_GRID[i]
            val lit = i in additionLit
            painter.tile(canvas, r, if (lit) TILE_LIT else TILE)
            painter.glyph(canvas, sym, r, if (lit) GLYPH_LIT else YELLOW)
            painter.text(canvas, values[sym.ordinal], r.left + r.width() * 0.17f, r.top + r.height() * 0.2f, r.height() * 0.22f, if (lit) INK else Color.WHITE)
            if (answer != null && i in answer) painter.stepHere(canvas, r)
        }
    }

    // The addition puzzle's number, with − and + to correct it
    private fun numberRow(text: String) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(label(text, 12f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ui.iconButton("minus", "Lower the number", fill = Palette.RAISED) { changeTarget(-1) })
        addView(ui.iconButton("plus", "Raise the number", fill = Palette.RAISED) { changeTarget(1) },
            LinearLayout.LayoutParams(dp(Ui.TAP_SIZE), dp(Ui.TAP_SIZE)).apply { leftMargin = dp(4) })
    }

    // − and + next to the number: from nothing, − starts at the top and + at the bottom
    private fun changeTarget(by: Int) {
        additionTarget = if (additionTarget == 0) (if (by > 0) ToaPuzzles.ADDITION_MIN else ToaPuzzles.ADDITION_MAX)
            else (additionTarget + by).coerceIn(ToaPuzzles.ADDITION_MIN, ToaPuzzles.ADDITION_MAX)
        show()
        refreshMapOverlay()
        shrinkWindow()
    }

    // ---------------- Sequence puzzle ----------------

    private fun LinearLayout.sequence() {
        addView(bar(button("Watch", Ui.ButtonStyle.GOLD) { watchPath() } to 1.4f,
            button("Clear") { forgetPath(); sequence.clear(); sequenceTurn = 0f; pathNote = null; show() } to 1f), full())
        help(WATCH_HELP + "Here, press the button in the game: the tiles are numbered as they flash. Step on them from 1 to 5. Forgot it, or stepped " +
            "wrong? Press the button again for a new order. Or tap Solve manually and tap each tile yourself as it flashes (it glows pale, with " +
            "a beam of light).")
        pathNote?.let { pageNote(it) }
        // the map to tap is kept behind Solve manually (Watch numbers the tiles at the bottom of the screen)
        manualButton(sequenceManual) { sequenceManual = !sequenceManual }
        if (sequenceManual) {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(label("Tap each tile as it flashes.", 12f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(rowButton("Undo") { sequence.removeLastOrNull(); show() })
            }, full(4))
            addView(sequenceBoardView(230), full(6))
            addView(status(when (sequence.size) {
                0 -> "Waiting for the first tile."
                ToaPuzzles.SEQUENCE_LENGTH -> "Step on the tiles from 1 to ${ToaPuzzles.SEQUENCE_LENGTH}."
                else -> "${sequence.size} of ${ToaPuzzles.SEQUENCE_LENGTH} tiles."
            }), full(6))
        }
    }

    // The diamond of tiles, numbered in the order they lit up
    private fun sequenceBoardView(maxHeightDp: Int): View {
        // Each tile's number(s) in the order, worked out here so drawing makes nothing new
        val numbers = (0 until 9).map { t -> sequence.indices.filter { sequence[it] == t }.joinToString(",") { "${it + 1}" } }
        return TapMap(5, 5, ToaPuzzles.SEQUENCE_CELLS, maxHeightDp = maxHeightDp, turn = sequenceTurn, onTap = { i ->
            if (sequenceManual && sequence.size < ToaPuzzles.SEQUENCE_LENGTH) { sequence.add(i); show() }
        }) { canvas, i, r ->
            val n = numbers[i]
            if (n.isEmpty()) painter.plate(canvas, r) else painter.tile(canvas, r, TILE_LIT)
            if (n.isNotEmpty()) painter.text(canvas, n, r.centerX(), r.centerY(), r.height() * if (n.length > 2) 0.3f else 0.5f, INK)
        }
    }

    // ---------------- Obelisk puzzle ----------------

    private fun LinearLayout.obelisk() {
        fun remember() { obeliskUndo.addLast(obeliskOrder.toList() to obeliskMisses.toSet()) }
        addView(bar(button("Watch", Ui.ButtonStyle.GOLD) { watchPath() } to 1.4f,
            button("Clear") { forgetPath(); remember(); obeliskOrder.clear(); obeliskMisses.clear(); pathNote = null; show() } to 1f), full())
        help(WATCH_HELP + "Here, hit the obelisks to find the order: each right one lights up pink and is numbered, a wrong one puts them all out, so hit " +
            "the numbered ones again first. A pillar can hide one of them: it's only numbered when it's certain, so turn the camera to see all " +
            "six. Or tap Solve manually, and after each hit tap the obelisk if it lit up, or hold your finger on it if it didn't.")
        pathNote?.let { pageNote(it) }
        manualButton(obeliskManual) { obeliskManual = !obeliskManual }
        if (!obeliskManual) return
        addView(bar(button("Undo") { obeliskUndo.removeLastOrNull()?.let { (o, m) ->
                obeliskOrder.clear(); obeliskOrder.addAll(o); obeliskMisses.clear(); obeliskMisses.addAll(m); show() } } to 1f,
            button("Turn the map") { obeliskTurns = (obeliskTurns + 1) % 4; show() } to 1f), full(4))
        addView(obeliskBoardView(180, onLong = { o -> if (o !in obeliskOrder) { remember(); if (!obeliskMisses.add(o)) obeliskMisses.remove(o); show() } },
            onTap = { o -> if (o !in obeliskOrder) { remember(); obeliskOrder.add(o); obeliskMisses.clear(); show() } }), full(8))
        val choices = ToaPuzzles.obeliskChoices(obeliskOrder, obeliskMisses)
        addView(status(when {
            obeliskOrder.isEmpty() && obeliskMisses.isEmpty() -> "Hit any obelisk to start."
            choices.isEmpty() || obeliskOrder.size == ToaPuzzles.OBELISKS -> "All found: hit them in order 1 to ${obeliskOrder.size}."
            obeliskOrder.isEmpty() -> "Try one of the obelisks marked ?."
            else -> "Hit the numbered ones in order, then try one marked ?."
        }), full(8))
    }

    // The six obelisks, numbered in the order to hit them, as far as it's known
    private fun obeliskBoardView(maxHeightDp: Int, onLong: ((Int) -> Unit)? = null, onTap: (Int) -> Unit = {}): View {
        val numbers = (0 until ToaPuzzles.OBELISKS).map { o -> obeliskOrder.indexOf(o).let { if (it < 0) "" else "${it + 1}" } }
        // With north at the top: the north side's three on the top row, the south side's on the bottom row, the floor between them
        // (turned a quarter turn at a time, so they can be at the sides instead)
        val cells = (0 until ToaPuzzles.OBELISKS).map { o ->
            var r = if (o < 3) 2 else 0; var c = o % 3
            repeat(obeliskTurns) { val nr = c; c = 2 - r; r = nr }
            r to c
        }
        return TapMap(3, 3, cells, maxHeightDp = maxHeightDp, onLong = onLong, onTap = onTap) { canvas, o, r ->
            val tall = obeliskRect(r)
            val n = numbers[o]
            painter.tile(canvas, tall, if (n.isNotEmpty()) OBELISK_LIT else OBELISK)
            when {
                n.isNotEmpty() -> painter.text(canvas, n, tall.centerX(), tall.centerY(), r.height() * 0.45f, INK)
                o in obeliskMisses -> painter.text(canvas, "✗", tall.centerX(), tall.centerY(), r.height() * 0.45f, MISS_GREY)
                else -> painter.text(canvas, "?", tall.centerX(), tall.centerY(), r.height() * 0.4f, Color.WHITE)
            }
        }
    }

    // An obelisk is drawn tall and thin inside its square (one shared rectangle, so drawing makes nothing new)
    private val obeliskBox = RectF()
    private fun obeliskRect(r: RectF) = obeliskBox.apply { set(r.centerX() - r.width() * 0.22f, r.top, r.centerX() + r.width() * 0.22f, r.bottom) }

    // ---------------- Path of Het: mirrors ----------------

    private fun LinearLayout.het() {
        tip("stand in the doorway looking down at the room, zoomed out so most of it shows, then tap Watch.")
        addView(bar(button("Watch", Ui.ButtonStyle.GOLD) { watchHet() } to 1f), full(4))
        help("Watch looks at the screen once a second as you walk through the room: it finds which of the three " +
            "rooms you're in, this raid's cracked walls and the fixed mirrors standing about, and fills in what the " +
            "statues and walls hide as they come into view.\n\n" +
            "The map at the bottom of the screen shows where to put each mirror (gold), its shiny side facing as drawn " +
            "(the beam comes in and goes out on that side), and the cracked walls to mine (orange border). A grey " +
            "mirror is a fixed one already standing there. Rescan starts reading the room afresh; Done stops watching and brings this window back.\n\n" +
            "Keep it on while you mine the obelisk: it watches Het's seal's health bar (top left), clears the map as " +
            "soon as the seal starts losing health, and if it isn't broken reads the new layout as soon as its walls " +
            "rise. It stops once the seal is broken, after 10 minutes, or when you tap Done.")
        hetNote?.let { pageNote(it) }
    }

    // The window while the map is at the bottom of the screen: Rescan starts Watch afresh (on or stopped), Done
    // stops it and brings the full window back. Kept narrow, so the map sits close beside it (placeHetMap).
    private fun LinearLayout.hetSmall() {
        addView(smallRow(smallButton("Rescan", Ui.ButtonStyle.GOLD) { stopHetWatch(null); watchHet() },
            smallButton("Done") { leaveOnScreen() }))
        // Only once Watch has stopped: why (so it's clear when Rescan is needed), wrapped to the buttons' width. While
        // it watches, the map says it all (the owner found the room and mirror count clutter).
        if (!hetWatching) hetNote?.let { addView(smallNote(it, dp(HET_NOTE_MAX_DP)), full(2)) }
        // No way goes round every fixed mirror read: the map shows the room's usual way, so say so (even while watching)
        if (hetNoWay && hetAnswer >= 0) addView(smallNote(HET_NO_WAY_NOTE, dp(HET_NOTE_MAX_DP)), full(2))
    }

    // Watch: a look about once a second as you walk through the room. The first finds the room; the next ones follow
    // the camera from the last look (HetReader.watchLook, several times quicker than a full read), and each
    // adds what it can see to hetMemory: squares behind the caster and the walls fill in as you walk, and a fixed
    // mirror only counts once two looks agree. The map at the bottom updates as it goes. It keeps watching through
    // the round (HetReader.watchLook): when the walls go down it clears the map, and reads the next layout when it
    // rises. Stops after 10 minutes, or if you leave the game (and then takes the map off the screen).
    private fun watchHet() {
        if (!captureReady({ hetNote = it }) { watchHet() }) return
        capture.matchScreenSize()
        onScreen = true
        startHet()
    }

    private fun startHet() {
        hetWatching = true
        watchRun++
        hetMemory.start()
        hetTracking = false
        clearHetLayout()   // (the last Watch's answer goes too: this may be another layout)
        hetWatchStarted = SystemClock.uptimeMillis()
        hetNote = "Watching: looking for the room..."
        retries = 0
        shrinkWindow()
        showMapOverlay()
        show()
        refreshMapOverlay()
        handler.removeCallbacks(hetTick)
        handler.postDelayed(hetTick, 300L)
    }

    private fun stopHetWatch(note: String?) {
        if (raidWatching) { stopRaid(note); return }
        if (!hetWatching) return
        hetWatching = false
        handler.removeCallbacks(hetTick)
        handler.removeCallbacks(hetWake)
        endWatchWorker()
        hetNote = note   // (null: Done, ◀ or closing the window, so no old "Watching..." line is left on the page)
        if (!destroyed && ::holder.isInitialized) { show(); refreshMapOverlay() }
    }

    private val hetTick: Runnable = object : Runnable {
        override fun run() {
            if (!hetWatching || destroyed || raidPauses()) return
            // left the game: the map comes off the screen and the full window comes back, saying why
            if (capture.gameHidden) { stopHetWatch("You left the game, so watching stopped."); leaveOnScreen(); return }
            if (!raidWatching && SystemClock.uptimeMillis() - hetWatchStarted > HET_WATCH_MAX_MS) { stopHetWatch("Stopped watching after 10 minutes."); return }
            // once the whole way has been seen and the room is in view, it only needs to notice the walls going down: a
            // look every 2 seconds. Lost, or with the walls down, it looks every second to catch the next layout quickly.
            val settled = hetTracking && hetMemory.looks >= 3 && hetAnswer >= 0 && hetHiddenOnWay().isEmpty()
            val gap = if (settled) HET_SETTLED_MS else HET_INTERVAL_MS
            val shot = if (watchBusy) null else capture.take()   // (none while still working on the last look)
            if (shot == null && !watchBusy && retries < RETRIES) {
                // no fresh picture yet (the capture has only just woken): try again in a moment
                retries++
                handler.postDelayed(this, RETRY_MS)
                return
            }
            retries = 0
            handler.postDelayed(this, gap)
            if (shot == null) return
            // Battery: a look only every second or two, so the capture rests in between (Android stops copying every
            // frame of the screen) and wakes a moment before the next look, as the Idle Notifier's does
            capture.rest(this@ToaPuzzleTool)
            handler.removeCallbacks(hetWake)
            handler.postDelayed(hetWake, gap - WAKE_AHEAD_MS)
            // what's under this window and the map is the app, not the game: blanked out before reading
            val covered = appAreas()
            val from = hetMemory.lookFrom()
            val run = watchRun
            watchBusy = true
            watchWorker().execute {
                val started = SystemClock.uptimeMillis()
                val look = try {
                    for (c in covered) shot.blank(c[0], c[1], c[2], c[3])
                    HetReader.watchLook(shot, from)
                } catch (_: Exception) { null } finally { capture.done(shot) }
                // test builds only: how long each look took (adb logcat -s PathOfHet)
                if (debugBuild) Log.d("PathOfHet", "look ${SystemClock.uptimeMillis() - started} ms: room ${look?.reading?.room}, " +
                    "walls down ${look?.wallsDown}, seal ${look?.seal}")
                handler.post {
                    watchBusy = false
                    if (!hetWatching || destroyed) return@post
                    if (run != watchRun || look == null) return@post
                    val outcome = hetMemory.use(look)
                    // the seal broken: the room is done
                    if (raidWatching) {
                        if (hetMemory.broken) raid.done(RaidWatch.Place.HET, SystemClock.uptimeMillis())
                        if (hetMemory.broken || !raid.stillAtHet(outcome != HetReader.Memory.Outcome.LOST, look.seal, raidWindowOpen())) { backToRaid(); return@post }
                    }
                    if (hetMemory.broken) { stopHetWatch("Het's seal is broken: on to Akkha!"); return@post }
                    hetTracking = outcome == HetReader.Memory.Outcome.SAME || outcome == HetReader.Memory.Outcome.CHANGED
                    when (outcome) {
                        HetReader.Memory.Outcome.CLEARED -> {
                            // the round is over: forget this layout, and wait for the next one
                            clearHetLayout()
                            hetNote = "Watching: the room is clear. Waiting for the next layout..."
                            show(); refreshMapOverlay()
                        }
                        HetReader.Memory.Outcome.WALLS_DOWN -> if (hetMemory.room < 0) {
                            hetNote = "Watching: waiting for the walls to rise..."; show()
                        }
                        // (zoomed in close, or the camera turned fast: it keeps the answer and picks the room up again)
                        HetReader.Memory.Outcome.LOST -> if (hetMemory.room < 0) {
                            hetNote = "Watching: can't make out the room yet. Look down at it, zoomed out."; show()
                        }
                        // before Het's seal's bar shows, the walls haven't risen and the bare floor can fit a room by
                        // chance: nothing is shown for the first HET_BAR_WAIT_MS (after that it's shown anyway, in
                        // case this screen's bar can't be read)
                        else -> if (hetMemory.seal < 0f && SystemClock.uptimeMillis() - hetWatchStarted < HET_BAR_WAIT_MS) {
                            hetNote = "Watching: waiting for the walls to rise..."; show()
                        } else {
                            val first = hetMemory.room != hetRoom
                            if (first || hetMemory.looks <= 1 || outcome == HetReader.Memory.Outcome.CHANGED) useHetMemory()
                        }
                    }
                }
            }
        }
    }

    // Starts the resting capture again a moment before the Path of Het's next look, so a fresh picture is ready
    private val hetWake = Runnable { if (hetWatching && !destroyed && !capture.gameHidden) capture.wake(this) }

    // Takes the layout off the map and the page (a new Watch, or the walls down at the end of a round)
    private fun clearHetLayout() {
        hetRoom = -1; hetAnswer = -1; hetCracked = null; hetNoWay = false
        hetSeen = emptyList(); hetUnseen = emptyList(); hetFacing = emptyMap()
    }

    // Shows what Watch has made out: the room, this raid's cracked walls, the fixed mirrors settled so far, and the
    // best way round them
    private fun useHetMemory() {
        val r = hetMemory.room
        val room = ToaPuzzles.HET_ROOMS[r]
        hetRoom = r
        val read = hetMemory.cracked
        val cracked = BooleanArray(room.blocks.size) { i -> val c = read?.getOrNull(i) ?: -1; if (c < 0) room.usuallyCracked[i] else c == 1 }
        hetCracked = if (cracked.contentEquals(room.usuallyCracked)) null else cracked
        hetSeen = hetMemory.fixed
        hetUnseen = hetMemory.unseen
        hetFacing = hetMemory.facing
        // -1: no way goes round every fixed mirror read (then the room's usual way is drawn, and the small window says
        // so; a mirror read facing the wrong way on one of its corners is drawn over that corner's gold one)
        val best = ToaPuzzles.hetBestWay(room.wallsWith(cracked), hetSeen, hetFacing)
        hetNoWay = best < 0
        hetAnswer = if (best >= 0) best else room.way
        // (no "Watching room 3: 4 fixed mirrors found" line any more: the owner found it clutter, docs/toa-helper.md)
        show()
        refreshMapOverlay()
    }

    // The squares on the way shown that no read could see yet (a fixed mirror could be standing there)
    private fun hetHiddenOnWay() = if (hetAnswer < 0) emptyList() else ToaPuzzles.hetBeam(ToaPuzzles.HET_ANSWERS[hetAnswer]).filter { it in hetUnseen }

    // The corners of the way shown where a fixed mirror already stands: one read on screen this raid facing the way
    // the corner needs (or whose facing couldn't be read: then it has to face the way the map shows). One read facing
    // another way isn't one of them: it's drawn as it stands, in the beam's way.
    private fun hetFixedCorners(answer: Int) = ToaPuzzles.HET_ANSWERS.getOrElse(answer) { emptyList() }
        .filter { m -> m.square in hetSeen && (hetFacing[m.square] ?: m.facing) == m.facing }
        .map { it.square }

    // The picked room's walls, with this raid's cracks if the room was read (null: no room picked)
    private fun hetWalls(): IntArray? {
        val room = ToaPuzzles.HET_ROOMS.getOrNull(hetRoom) ?: return null
        return hetCracked?.let { room.wallsWith(it) } ?: room.walls
    }

    // What a Path of Het map of `room` with way `answer` shows: for the room Watch read, this raid's walls and fixed
    // mirrors (the small picture leaves out the ones off the way)
    private fun hetMapData(answer: Int, room: Int, small: Boolean): HetMapData {
        if (room != hetRoom) return HetMapData(answer, ToaPuzzles.HET_ROOMS.getOrNull(room)?.walls, emptyList(), emptyList(), emptyMap(), hetTop)
        val fixed = hetFixedCorners(answer)
        return HetMapData(answer, hetWalls(), fixed, if (small) emptyList() else hetSeen.filter { it !in fixed }, hetFacing, hetTop)
    }

    // ---------------- Matching puzzle ----------------

    private fun LinearLayout.matching() {
        addView(bar(button("Watch", Ui.ButtonStyle.GOLD) { watchPath() } to 1.2f,
            button("Clear") { matchMemory.clear(); pathNote = null; show() } to 1f), full())
        help(WATCH_HELP + "Here, walk the tiles: each symbol you reveal is filled in. When you flip a tile whose match is already known, both tiles turn " +
            "green: step on the other one. It sees most with both boards on screen. Or tap Solve manually: pick a symbol in the row above the " +
            "boards, then tap the tile. ✓ marks a pair as matched; ✗ rubs a tile out. Each board has each symbol once. Solo: the line, crook, " +
            "hand and bird pairs start matched.")
        pathNote?.let { pageNote(it) }

        // Filling it in by hand, boards and all, out of the way until asked for (Watch draws the boards at the
        // bottom of the screen)
        manualButton(matchManual) { matchManual = !matchManual }
        if (matchManual) {
            // The brushes: nine symbols, then "matched" and "erase". The one picked is filled in the header colour,
            // like every picked option (gold is kept for "do this now"); the tick and cross are drawn icons.
            val brushes = (0..BRUSH_ERASE).map { 0 to it }
            addView(TapMap(1, 11, brushes, maxHeightDp = 44, onTap = { b -> matchBrush = b; show() }) { canvas, b, r ->
                val picked = b == matchBrush
                painter.tile(canvas, r, if (picked) Palette.HEAD else Palette.BG)
                when (b) {
                    in 0..8 -> painter.glyph(canvas, ToaPuzzles.MATCHING_SYMBOLS[b], r, if (picked) Palette.ON_HEAD else GLYPH_LIT)
                    else -> {
                        val mark = StrokeIcon(Icons.path(if (b == BRUSH_MATCHED) "check" else "close"),
                            if (picked) Palette.ON_HEAD else if (b == BRUSH_MATCHED) Palette.OK else Palette.BAD)
                        val half = r.height() * 0.36f
                        mark.setBounds((r.centerX() - half).toInt(), (r.centerY() - half).toInt(),
                            (r.centerX() + half).toInt(), (r.centerY() + half).toInt())
                        mark.draw(canvas)
                    }
                }
            }, full(6))
            addView(matchBoardsView(maxHeightDp = 150), full(8))
            addView(status(when {
                matchMemory.done.size == 18 -> "All nine pairs matched: done!"
                matchMemory.activePair() != null -> "Step on the other green tile."
                else -> "Flip a tile: if its match is known, both turn green."
            }), full(8))
        }
    }

    // ---------------- Automatic detection: watching the whole raid ----------------
    // Turned on once at the start of the raid. While you're at none of the puzzles it takes a look now and then to tell where you are (RaidWatch.look);
    // at one, the Watch of its own path takes over (the next part, or the Path of Het's above), and when you've left it's back to that. The window
    // closes meanwhile (no small one in a corner, which took too much room in a raid: the owner's choice, December 2026), and the green tag says it's on. The
    // maps say what that window would have (refreshMapOverlay), and its other buttons are in the window opened again (raidPage).

    private fun watchRaid() {
        if (!captureReady({ raidNote = it }) { watchRaid() }) return
        capture.matchScreenSize()
        raidWatching = true
        raidStarted = SystemClock.uptimeMillis()
        raidNote = null; pathNote = null; hetNote = null
        // (a new raid: everything is different)
        raid.start()
        path.forget()
        for (p in Page.entries) clearPage(p)
        backToRaid()
        hideWindow()   // out of the way; tap the bubble to turn it off
    }

    // None of the puzzles is in sight (yet, or any more)
    private fun backToRaid() {
        stopLooks()
        hideMapOverlay()
        page = Page.MENU
        if (raid.finished) { stopRaid("Both puzzle paths are done, so automatic detection turned itself off."); return }
        raid.again()
        show()
        handler.postDelayed(raidTick, RAID_SURE_MS)
    }

    private fun stopRaid(note: String?) {
        if (!raidWatching) return
        raidWatching = false
        stopLooks()
        endWatchWorker()
        hideMapOverlay()
        page = Page.MENU
        raidNote = note
        pathNote = null; hetNote = null   // (or the Path of Het's page would still say it's watching)
        if (!destroyed && ::holder.isInitialized) show()
    }

    // Ends whichever Watch is on (a look still being read is ignored when it's done: watchRun)
    private fun stopLooks() {
        pathWatching = false
        hetWatching = false
        watchRun++
        for (r in listOf(raidTick, raidWake, pathTick, pathWake, hetTick, hetWake)) handler.removeCallbacks(r)
    }

    // Before each look while the whole raid is watched: true if there's to be none now (it's time to stop, or the game isn't on screen: then the map
    // goes away until you're back)
    private fun raidPauses(): Boolean {
        if (!raidWatching) return false
        when {
            !capture.isActive -> stopRaid("Screen capture stopped, so automatic detection did too.")
            SystemClock.uptimeMillis() - raidStarted > RAID_MAX_MS -> stopRaid("Automatic detection turned itself off after an hour.")
            capture.gameHidden || !screenOn() -> if (page != Page.MENU) backToRaid() else handler.postDelayed(raidTick, RAID_MS)
            else -> return false
        }
        return true
    }

    private fun screenOn() = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    private val raidTick: Runnable = object : Runnable {
        override fun run() {
            if (!raidWatching || destroyed || raidPauses()) return
            val shot = if (watchBusy) null else capture.take()
            if (shot == null && !watchBusy && retries < RETRIES) {
                // no fresh picture yet (the capture has only just woken): try again in a moment
                retries++
                handler.postDelayed(this, RETRY_MS)
                return
            }
            retries = 0
            nextRaidLook(RAID_MS)
            if (shot == null) return
            capture.rest(this@ToaPuzzleTool)   // (battery: Android stops copying the screen between looks)
            val covered = appAreas()
            val skip = skipAppAreas()
            val from = raid.lookFrom(SystemClock.uptimeMillis())
            val run = watchRun
            watchBusy = true
            watchWorker().execute {
                val started = SystemClock.uptimeMillis()
                val spot = try {
                    for (c in covered) shot.blank(c[0], c[1], c[2], c[3])
                    RaidWatch.look(shot, skip, from)
                } catch (_: Exception) { null } finally { capture.done(shot) }
                // test builds only: how long each look took (adb logcat -s RaidWatch)
                if (debugBuild) Log.d("RaidWatch", "look ${SystemClock.uptimeMillis() - started} ms: ${spot?.place} ${spot?.puzzle}, bar ${spot?.bar}")
                handler.post {
                    watchBusy = false
                    if (!raidWatching || destroyed || run != watchRun || spot == null) return@post
                    when (raid.add(spot)) {
                        RaidWatch.Place.SCABARAS -> {
                            page = pageOf(spot.puzzle ?: return@post)
                            // (a number in the chat from before you got here isn't this puzzle's)
                            if (page == Page.ADDITION) additionNumbers.arrive(SystemClock.uptimeMillis())
                            handler.removeCallbacks(raidTick); handler.removeCallbacks(raidWake)
                            startPath(spot.seen)
                        }
                        RaidWatch.Place.HET -> {
                            page = Page.HET
                            handler.removeCallbacks(raidTick); handler.removeCallbacks(raidWake)
                            startHet()
                        }
                        null -> if (raid.close) nextRaidLook(RAID_SURE_MS)
                    }
                }
            }
        }
    }

    // The next look after this long, with the resting capture started again a moment before it
    private fun nextRaidLook(gap: Long) {
        handler.removeCallbacks(raidTick); handler.removeCallbacks(raidWake)
        handler.postDelayed(raidTick, gap)
        handler.postDelayed(raidWake, gap - WAKE_AHEAD_MS)
    }
    private val raidWake = Runnable { if (raidWatching && !destroyed && !capture.gameHidden && screenOn()) capture.wake(this) }

    // The window is open over the game with automatic detection on: a puzzle that can't be seen may only be behind it
    private fun raidWindowOpen() = raidWatching && holder.isShown

    // The window opened again while it's on, under the button that turns it off: where you are, and what can be put right there
    private fun LinearLayout.raidPage() {
        pageNote(if (page == Page.MENU) "It's on: waiting for you to get to a puzzle." else "It's on. You're at the ${page.title.substringBefore(':')}.")
        when (page) {
            Page.ADDITION -> {
                addView(numberRow(if (additionTarget == 0) "The tablet's number: not read yet" else "The tablet's number: $additionTarget"), full(6))
                if (additionTarget == 0) alreadyRead { addView(button(it) { useAlreadyRead() }, full(6)) }
            }
            Page.HET -> addView(button("Rescan the room") { startHet(); hideWindow() }, full(6))
            else -> {}
        }
    }

    // ---------------- Watching the Path of Scabaras ----------------
    // One Watch for its five puzzles: each look finds where you stand and reads the puzzle you're at (ScabarasReader.look, on the background
    // thread), `path` adds it to what's known, and the page for that puzzle is drawn at the bottom of the screen. Walk on to another puzzle and
    // the page changes with you. It stops when the last puzzle (the matching one) is done, after 10 minutes, or when you leave the game.

    private var watchBusy = false
    private var watchStarted = 0L
    private var watchRun = 0                      // counts Watch starts, so a look from before a restart is ignored
    private var retries = 0                       // looks in a row put off for want of a fresh picture (RETRIES)
    private var quickLooks = 0                    // quick looks in a row (see PATH_QUICK_MS)
    private var lostLooks = 0                     // looks in a row with no puzzle in sight
    private var lastNumberLook = 0L               // when the chat was last looked at for the addition puzzle's number
    private var pathFresh = 0                     // what `path.fresh` was on the last look
    private var quarter = 0                       // which way the maps face: 0 east at the top, then quarter turns: 1 north, 2 west, 3 south
    private var mapOverlay: FrameLayout? = null   // the map drawn on its own at the bottom of the screen
    private var onScreen = false                  // watching: the map is at the bottom and the window shrunk to a corner

    private fun pageOf(puzzle: ScabarasReader.Puzzle) = when (puzzle) {
        ScabarasReader.Puzzle.LIGHT -> Page.LIGHT
        ScabarasReader.Puzzle.ADDITION -> Page.ADDITION
        ScabarasReader.Puzzle.SEQUENCE -> Page.SEQUENCE
        ScabarasReader.Puzzle.OBELISK -> Page.OBELISK
        ScabarasReader.Puzzle.MATCHING -> Page.MATCHING
    }

    private fun watchPath() {
        if (!captureReady({ pathNote = it }) { watchPath() }) return
        capture.matchScreenSize()
        onScreen = true
        startPath()
    }

    // (`found`: the raid's look that has just found you at a puzzle)
    private fun startPath(found: ScabarasReader.Seen? = null) {
        pathWatching = true
        watchRun++
        pathNote = null
        retries = 0; quickLooks = 0; lostLooks = 0; lastNumberLook = 0L
        watchStarted = SystemClock.uptimeMillis()
        path.startWatch(watchStarted, found)
        shrinkWindow()
        showMapOverlay()
        show()
        handler.postDelayed(pathTick, 300L)
    }

    // The window shrinks to a few buttons in a corner: bottom left for the addition puzzle (its number is read from the chat, top left) and the Path
    // of Het (the top left corner is where the game shows Het's seal and its health while you mine it)
    private fun shrinkWindow() {
        if (!onScreen) return   // (automatic detection: there's no small window)
        setWindowCompact(if (page == Page.ADDITION || page == Page.HET) BubbleService.COMPACT_BOTTOM_LEFT else BubbleService.COMPACT_TOP_LEFT)
    }

    private fun stopPathWatch(note: String?) {
        if (raidWatching) { stopRaid(note); return }
        if (!pathWatching) return
        pathWatching = false
        handler.removeCallbacks(pathTick)
        handler.removeCallbacks(pathWake)
        endWatchWorker()
        pathNote = note
        if (!destroyed && ::holder.isInitialized) leaveOnScreen()
    }

    // How long to the next look
    private fun pathGap() = when {
        lostLooks >= PATH_LOST_LOOKS -> PATH_LOST_MS
        page == Page.SEQUENCE && sequence.size < ToaPuzzles.SEQUENCE_LENGTH -> PATH_FLASH_MS
        page == Page.MATCHING -> PATH_MATCH_MS
        else -> PATH_INTERVAL_MS
    }

    private val pathTick: Runnable = object : Runnable {
        override fun run() {
            if (!pathWatching || destroyed || raidPauses()) return
            if (capture.gameHidden) { stopPathWatch("You left the game, so watching stopped."); return }
            val now = SystemClock.uptimeMillis()
            if (!raidWatching && now - watchStarted > PATH_WATCH_MAX_MS) { stopPathWatch("Stopped watching after 10 minutes."); return }
            val gap = pathGap()
            val shot = if (watchBusy) null else capture.take()   // (none while still working on the last look)
            if (shot == null && !watchBusy && gap >= REST_FROM_MS && retries < RETRIES) {
                // no fresh picture yet (the capture has only just woken): try again in a moment
                retries++
                handler.postDelayed(this, if (quickLooks > 0) PATH_QUICK_MS else RETRY_MS)
                return
            }
            retries = 0
            handler.postDelayed(this, gap)
            if (shot == null) return
            if (gap >= REST_FROM_MS) {
                capture.rest(this@ToaPuzzleTool)
                handler.removeCallbacks(pathWake)
                handler.postDelayed(pathWake, gap - WAKE_AHEAD_MS)
            }
            // what's under this window, the map and the bubble is the app, not the game
            val skip = skipAppAreas()
            val from = path.lookFrom()
            // (the chat, whether or not the floor is in sight: close up at the tablet, just where you read it, it often isn't)
            val number = page == Page.ADDITION && (raidWatching || path.puzzle == ScabarasReader.Puzzle.ADDITION) && now - lastNumberLook > PATH_NUMBER_MS
            if (number) lastNumberLook = now
            val run = watchRun
            watchBusy = true
            watchWorker().execute {
                val started = SystemClock.uptimeMillis()
                var seen: ScabarasReader.Seen? = null
                var read: ToaReader.ChatNumber? = null
                try {
                    seen = ScabarasReader.look(shot, skip, from)
                    if (number) read = ToaReader.readChatNumber(shot, skip)
                    if (seen.look == null) saveForDebugging("path", shot)
                } catch (_: Exception) {
                    // a look that went wrong counts as one that saw nothing
                } finally { capture.done(shot) }   // (handed back as soon as it's read)
                // test builds only: how long each look took (adb logcat -s PathOfScabaras)
                if (debugBuild) Log.d("PathOfScabaras", "look ${SystemClock.uptimeMillis() - started} ms: ${seen?.look}")
                handler.post {
                    watchBusy = false
                    // (stopped meanwhile, or stopped and started again: this look belongs to the old one)
                    if (!pathWatching || destroyed || run != watchRun) return@post
                    usePathLook(seen, number, read)
                }
            }
        }
    }

    // Starts the resting capture again a moment before the next look, so a fresh picture is ready
    private val pathWake = Runnable { if (pathWatching && !destroyed && !capture.gameHidden) capture.wake(this) }

    // Adds a look to what's known, and draws it if anything changed (`looked`: at the chat too, where `number` was)
    private fun usePathLook(seen: ScabarasReader.Seen?, looked: Boolean, number: ToaReader.ChatNumber?) {
        val before = pathShown()
        seen?.let { path.add(it, SystemClock.uptimeMillis()) }
        val look = seen?.look
        val wasLost = lostLooks >= PATH_LOST_LOOKS
        if (look?.puzzle != null) lostLooks = 0 else if (!raidWindowOpen()) lostLooks++
        if (look?.puzzle != null) {
            val from = page
            path.puzzle?.let { pageOf(it) }?.takeIf { it != page }?.let { page = it; shrinkWindow() }
            // (a number in the chat from before you got here isn't this puzzle's)
            if (page == Page.ADDITION && (from != page || wasLost)) additionNumbers.arrive(SystemClock.uptimeMillis())
            turnMaps(look.camera.turn)
        }
        // another puzzle, or another raid: what the page shows of this one is old
        if (path.fresh != pathFresh) { pathFresh = path.fresh; clearPage(page) }
        else if (looked) additionNumbers.add(number, SystemClock.uptimeMillis())?.let { additionTarget = it }
        when (path.puzzle) {
            // (the answer needs all eight: with one hidden, none is given rather than an old one)
            ScabarasReader.Puzzle.LIGHT -> {
                lightLit = path.lights.foldIndexed(0) { i, all, lit -> if (lit == 1) all or (1 shl i) else all }
                lightEntered = path.lights.none { it < 0 }
            }
            ScabarasReader.Puzzle.SEQUENCE -> if (path.sequence.isNotEmpty()) { sequence.clear(); sequence.addAll(path.sequence) }
            ScabarasReader.Puzzle.ADDITION -> { additionLit.clear(); additionLit.addAll(path.stepped) }
            ScabarasReader.Puzzle.OBELISK -> if (path.obeliskOrder.isNotEmpty() && path.obeliskOrder != obeliskOrder) {
                obeliskOrder.clear(); obeliskOrder.addAll(path.obeliskOrder); obeliskMisses.clear()
            }
            else -> {}
        }
        if (pathShown() != before) {
            show(); refreshMapOverlay()
            if (page == Page.ADDITION) shrinkWindow()   // (what's in the small window grows and shrinks: back against the bottom)
        }
        // the last puzzle on the path
        if (look?.puzzle == ScabarasReader.Puzzle.MATCHING && page == Page.MATCHING && matchMemory.done.size == 18) {
            if (raidWatching) { raid.done(RaidWatch.Place.SCABARAS, SystemClock.uptimeMillis()); backToRaid() } else stopPathWatch("All nine pairs matched: done!")
            return
        }
        if (raidWatching && !raid.stillAtPuzzle(look?.puzzle != null, raidWindowOpen())) { backToRaid(); return }
        // a matching symbol not settled yet: look again now instead of at the next regular look, before you step off it
        if (page == Page.MATCHING && matchMemory.unsure && lostLooks == 0 && quickLooks < PATH_QUICK_LOOKS) {
            quickLooks++
            handler.removeCallbacks(pathTick)
            capture.wake(this)
            handler.postDelayed(pathTick, PATH_QUICK_MS)
        } else quickLooks = 0
    }

    // Clear: Watch forgets this page's puzzle too, or it would come straight back
    private fun forgetPath() { if (path.puzzle?.let { pageOf(it) } == page) path.forget() }

    // Clears the page of the puzzle you've just come to (the matching boards are `path`'s own)
    private fun clearPage(page: Page) {
        when (page) {
            Page.LIGHT -> { lightLit = 0; lightEntered = false }
            Page.SEQUENCE -> sequence.clear()
            Page.ADDITION -> { additionLit.clear(); additionTarget = 0; lastNumberLook = 0L }
            Page.OBELISK -> { obeliskOrder.clear(); obeliskMisses.clear(); obeliskUndo.clear() }
            else -> {}
        }
    }

    // A plate can't be seen (a pillar is in front of it), so there's no answer yet
    private fun plateHidden() = pathWatching && page == Page.LIGHT && lostLooks == 0 && path.puzzle == ScabarasReader.Puzzle.LIGHT && !lightEntered

    // Everything the small window and the map show, to tell whether they need drawing again
    private fun pathShown(): List<Any?> = listOf(page, quarter, lostLooks >= PATH_LOST_LOOKS, plateHidden(), lightLit, lightEntered, additionTarget, additionNumbers.already, additionLit.toSet(),
        sequence.toList(), obeliskOrder.toList(), matchMemory.symbols.toMap(), matchMemory.done.toSet(), matchMemory.active)

    // Turns the maps to the way the camera faces (`turn`: 0 east, a quarter turn more for north), a quarter at a time. Not until it's well past
    // halfway, so they don't flicker between two.
    private fun turnMaps(turn: Float) {
        val degrees = Math.toDegrees(turn.toDouble())
        val off = abs(((degrees - quarter * 90) % 360 + 540) % 360 - 180)
        if (off > QUARTER_SLACK) quarter = Math.floorMod(Math.round(degrees / 90).toInt(), 4)
        lightTurn = quarter * 90f
        sequenceTurn = quarter * 90f
        matchTurn = if (quarter == 2) 180f else 0f      // (the two boards side by side don't fit on their side)
        // (these two are remembered, so only written when they change)
        val addition = (5 - quarter) % 4; if (additionTurns != addition) additionTurns = addition
        val obelisk = (quarter + 3) % 4; if (obeliskTurns != obelisk) obeliskTurns = obelisk
    }

    // The window while watching: Stop (and the addition puzzle's number, which can be corrected)
    private fun LinearLayout.pathSmall() {
        if (page != Page.ADDITION) {
            addView(smallButton("Stop", Ui.ButtonStyle.DANGER) { stopPathWatch(null) }.apply { setPadding(dp(11), dp(6), dp(11), dp(6)) })
            return
        }
        addView(smallRow(smallIconButton("minus", "Lower the number") { changeTarget(-1) },
            label(if (additionTarget == 0) "–" else "$additionTarget", 16f, bold = true).apply { gravity = Gravity.CENTER; setPadding(dp(5), 0, dp(5), 0) },
            smallIconButton("plus", "Raise the number") { changeTarget(1) },
            smallButton("Stop", Ui.ButtonStyle.DANGER) { stopPathWatch(null) }))
        if (additionTarget != 0) return
        addView(smallNote("Read the tablet, with the chat open to the Game tab."), full(2))
        alreadyRead { addView(smallButton(it) { useAlreadyRead() }, full(2)) }
    }

    // A number was in the chat before the puzzle was recognised. It could be the last raid's, so it's only used if you say so: with this button.
    private fun alreadyRead(button: (String) -> Unit) { additionNumbers.already?.let { button("Already read it? Use $it") } }
    private fun useAlreadyRead() {
        additionTarget = additionNumbers.already ?: return
        show(); refreshMapOverlay(); shrinkWindow()
    }

    // One background thread for Watch's looks, kept while watching (rather than a new one for each of the
    // ~1,000 looks in a 5-minute Watch), and ended when watching stops
    private var watcher: ExecutorService? = null
    // (Normal priority, not background like the garden's savers: a look must be read before the player steps off the
    // tile, so it mustn't wait behind the game. It never keeps the app alive on its own.)
    private fun watchWorker() = watcher ?: Executors.newSingleThreadExecutor { r ->
        Thread(r, "ToaWatch").apply { isDaemon = true }
    }.also { watcher = it }
    private fun endWatchWorker() { watcher?.shutdown(); watcher = null }   // (a look still running finishes first)


    // ---- The map at the bottom of the screen while watching ----
    // Just the squares, no background: they can't be tapped (taps go through to the game).

    private val windowManager = game.windowManager

    private fun showMapOverlay(): Unit = onGameScreen {
        if (mapOverlay != null) return
        val frame = FrameLayout(game.context)
        val params = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                UNDER_KEYBOARD,   // (under the game's keyboard, GuideWindow.kt)
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(4)
        }
        // the Path of Het's map goes to the left, beside the small window if there is one, keeping the middle of the screen clear for
        // the game's menus (the mirrors' Rotate and Push). It's measured from the screen's very edge (even beside the
        // camera cut-out), so where the window is on screen is where the map goes: placeHetMap.
        if (page == Page.HET) {
            params.gravity = Gravity.BOTTOM or Gravity.LEFT
            params.x = if (raidWatching) fullScreenSize(windowManager).let { (w, h) -> (minOf(w, h) * HOTKEYS_WIDTH).toInt() } else dp(HET_MAP_LEFT_DP)
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                params.fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        windowManager.addView(frame, params)
        mapOverlay = frame
        refreshMapOverlay()
        placeHetMap()
    }

    // Puts the Path of Het's map just right of the small window, from where the window is now. Runs whenever the
    // window's size or place changes (buildView), so it follows the window shrinking into its corner.
    private fun placeHetMap() {
        val frame = mapOverlay ?: return
        if (page != Page.HET || !onScreen || !holder.isAttachedToWindow || !game.withBubble) return
        val params = frame.layoutParams as? WindowManager.LayoutParams ?: return
        val x = holder.screenBox()[2] + dp(6)
        if (x == params.x) return
        params.x = x
        try { windowManager.updateViewLayout(frame, params) } catch (_: Exception) {}
    }

    private fun hideMapOverlay() {
        val frame = mapOverlay ?: return
        mapOverlay = null
        try { windowManager.removeView(frame) } catch (_: Exception) {}
    }

    // A short line above the map: no puzzle in sight for a while, or a plate hidden. With automatic detection on also what the small window says when
    // a puzzle is watched by itself.
    private fun mapNote() = when {
        // (first of all, as at the tablet the floor is often out of sight)
        raidWatching && page == Page.ADDITION && additionTarget == 0 -> additionNumbers.already?.let { "Read the tablet again, or tap the bubble to use $it" }
            ?: "Read the tablet with your Game chat open"
        pathWatching && lostLooks >= PATH_LOST_LOOKS -> "Looking for the puzzle…"
        plateHidden() -> "Turn the camera: a plate is hidden"
        !raidWatching -> null
        page == Page.HET && hetNoWay && hetAnswer >= 0 -> HET_NO_WAY_NOTE
        else -> null
    }

    // Redraws it with what's known now
    private fun refreshMapOverlay(): Unit = onGameScreen {
        val frame = mapOverlay ?: return
        frame.removeAllViews()
        val cell = dp(MAP_CELL_DP)
        frame.addView(LinearLayout(game.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            mapNote()?.let { note ->
                addView(label(note, 12f, bold = true).apply {
                    if (page == Page.HET) maxWidth = dp(HET_MAP_DP)   // (no wider than its map, which is in the corner)
                    setTextColor(Color.WHITE)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = GradientDrawable().apply { setColor("#99000000".toColorInt()); cornerRadius = dp(Ui.CORNER).toFloat() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(2) })
            }
            when (page) {
                Page.LIGHT -> addView(lightBoardView(MAP_CELL_DP * 3), LinearLayout.LayoutParams(cell * 3, cell * 3))
                Page.ADDITION -> addView(additionBoardView(MAP_CELL_DP * 4), LinearLayout.LayoutParams(cell * 4, cell * 4))
                Page.SEQUENCE -> addView(sequenceBoardView(MAP_CELL_DP * 4), LinearLayout.LayoutParams(cell * 4, cell * 4))
                Page.HET -> if (hetAnswer >= 0) {
                    addView(HetMapView(game.context, painter, hetMapData(hetAnswer, hetRoom, small = false), small = false, dp(HET_MAP_DP)),
                        LinearLayout.LayoutParams(dp(HET_MAP_DP), dp(HET_MAP_DP)))
                }
                Page.OBELISK -> addView(obeliskBoardView(MAP_CELL_DP * 4), LinearLayout.LayoutParams(cell * 4, cell * 4))
                else -> addView(matchBoardsView(maxHeightDp = MAP_CELL_DP * 3), LinearLayout.LayoutParams(cell * 7, cell * 3))
            }
        })
    }

    // Where the map is drawn on screen, and the line above it: each its own box (left, top, right, bottom). One box round both would hide much more of
    // the game from the readers, as the line is wider than the map: puzzles were missed because of it.
    private fun mapAreas(): List<IntArray> {
        val frame = mapOverlay?.takeIf { it.isShown } ?: return emptyList()
        val drawn = frame.getChildAt(0) as? ViewGroup ?: return emptyList()
        val pieces = (0 until drawn.childCount).map { drawn.getChildAt(it) }
        // (only just drawn afresh, and not measured yet: the box round both, as it was a moment ago)
        if (pieces.any { it.width == 0 }) return listOf(frame.screenBox())
        return pieces.map { it.screenBox() }
    }

    // Where a view is on screen: left, top, right, bottom
    private fun View.screenBox(): IntArray {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return intArrayOf(loc[0], loc[1], loc[0] + width, loc[1] + height)
    }

    // What the app itself draws over the game (this window while it shows, the map at the bottom, and the bubble), each as
    // left, top, right, bottom: it isn't the game, so the readers leave it out. (The bubble too: gold and brown, it was
    // read as a mirror when it lay over the Path of Het)
    private fun appAreas(): List<IntArray> {
        val out = ArrayList<IntArray>(4)
        if (holder.isShown && game.withBubble) out.add(holder.screenBox())
        out.addAll(mapAreas())
        if (game.withBubble) bubbleArea()?.let { out.add(it) }   // (on the other screen they cover nothing of the game)
        return out
    }

    // The same, for the readers that look pixel by pixel (ToaReader.Skip)
    private fun skipAppAreas(): ToaReader.Skip {
        val areas = appAreas()
        val a = areas.getOrNull(0) ?: NO_AREA; val b = areas.getOrNull(1) ?: NO_AREA
        val c = areas.getOrNull(2) ?: NO_AREA; val d = areas.getOrNull(3) ?: NO_AREA   // (at most four: the window, the map, its line and the bubble)
        return ToaReader.Skip { x, y ->
            (x >= a[0] && x < a[2] && y >= a[1] && y < a[3]) || (x >= b[0] && x < b[2] && y >= b[1] && y < b[3]) ||
                (x >= c[0] && x < c[2] && y >= c[1] && y < c[3]) || (x >= d[0] && x < d[2] && y >= d[1] && y < d[3])
        }
    }

    // Both boards: grey until a symbol is seen, purple with the symbol once seen, glowing once matched. When the
    // tile you've just flipped has a known match, both get a green border.
    private fun matchBoardsView(maxHeightDp: Int): View {
        val green = matchMemory.activePair()
        return TapMap(3, 7, MATCH_CELLS, maxHeightDp = maxHeightDp, turn = matchTurn, onTap = { t -> if (matchManual) { tapMatching(t); show() } }) { canvas, t, r ->
            // grey until you've seen its symbol, purple with a yellow symbol once seen, glowing once matched
            val sym = matchMemory.symbols[t]
            painter.tile(canvas, r, when { t in matchMemory.done -> TILE_LIT; sym != null -> TILE; else -> TILE_HIDDEN })
            sym?.let { painter.glyph(canvas, it, r, if (t in matchMemory.done) GLYPH_LIT else YELLOW) }
            if (green != null && (t == green.first || t == green.second)) painter.stepHere(canvas, r)
        }
    }

    private fun tapMatching(t: Int) {
        when (matchBrush) {
            in 0..8 -> matchMemory.tapSymbol(t, ToaPuzzles.MATCHING_SYMBOLS[matchBrush])
            BRUSH_MATCHED -> matchMemory.tapMatched(t)
            else -> matchMemory.erase(t)
        }
    }

    // ---------------- Drawing the maps ----------------

    // (how each piece looks is in ToaMaps.kt)
    private val painter = ToaPainter()

    // A map of square cells. Each cell sits at a (row, column) on the grid; empty squares are left blank.
    // Tapping a cell calls onTap with its number; holding it calls onLong (if given).
    @SuppressLint("ViewConstructor")
    private inner class TapMap(
        private val rows: Int,
        private val cols: Int,
        private val cells: List<Pair<Int, Int>>,
        maxHeightDp: Int = 230,
        private val turn: Float = 0f,   // degrees clockwise, so the map can match the camera's angle
        private val onLong: ((Int) -> Unit)? = null,
        private val onTap: (Int) -> Unit,
        private val drawCell: (Canvas, Int, RectF) -> Unit
    ) : View(buildingFor) {
        private val maxHeight = dp(maxHeightDp)
        private val rects = List(cells.size) { RectF() }

        private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { cellAt(e)?.let(onTap); return true }
            override fun onLongPress(e: MotionEvent) { val l = onLong ?: return; cellAt(e)?.let(l) }
        }).apply { setIsLongpressEnabled(onLong != null) }

        private val turnCos = cos(Math.toRadians(turn.toDouble())).toFloat()
        private val turnSin = sin(Math.toRadians(turn.toDouble())).toFloat()

        // Which cell a touch is on (turning the touch back the other way if the map is turned)
        private fun cellAt(e: MotionEvent): Int? {
            val dx = e.x - width / 2f
            val dy = e.y - height / 2f
            val x = width / 2f + dx * turnCos + dy * turnSin
            val y = height / 2f - dx * turnSin + dy * turnCos
            return rects.indexOfFirst { it.contains(x, y) }.takeIf { it >= 0 }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val cell = minOf(w.toFloat() / cols, maxHeight.toFloat() / rows)
            setMeasuredDimension(w, (cell * rows).toInt())
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            // a turned map is drawn smaller so its corners still fit
            val fit = 1f / (abs(turnCos) + abs(turnSin))
            val cell = minOf(w.toFloat() / cols, h.toFloat() / rows) * fit
            val left = (w - cell * cols) / 2f
            val top = (h - cell * rows) / 2f
            val pad = cell * 0.06f
            cells.forEachIndexed { i, (r, c) ->
                rects[i].set(left + c * cell + pad, top + r * cell + pad, left + (c + 1) * cell - pad, top + (r + 1) * cell - pad)
            }
        }

        override fun onDraw(canvas: Canvas) {
            painter.drawingTurn = turn
            canvas.withRotation(turn, width / 2f, height / 2f) {
                for (i in rects.indices) drawCell(this, i, rects[i])
            }
            painter.drawingTurn = 0f
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean { detector.onTouchEvent(event); return true }
    }

    // Test builds only (never the released app): keeps pictures the readers couldn't make sense of, so they can
    // be copied to a computer and looked at (adb shell run-as com.sinat.osrsbubbletool ls cache/toa_debug).
    // At most one every 2 seconds, and only the newest 30.
    private val debugBuild = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    @Volatile private var lastDebugSave = 0L

    private fun saveForDebugging(kind: String, shot: ScreenPicture) {
        if (!debugBuild) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDebugSave < 2_000L) return
        lastDebugSave = now
        try {
            val dir = File(context.cacheDir, "toa_debug").apply { mkdirs() }
            dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(29)?.forEach { it.delete() }
            File(dir, "${kind}_${System.currentTimeMillis()}.png").outputStream().use { shot.toBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (_: Exception) {
            // only a test aid: never let it get in the way
        }
    }

    // ---------------- Small building blocks ----------------

    private fun scrolling(build: LinearLayout.() -> Unit) = ScrollView(context).apply {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(12))
            build()
        })
    }

    private fun status(text: String) = ui.text(text, 13f, Palette.TEXT, 600)

    // A row of buttons, each with how much of the width it gets, and the ? at the end
    private fun bar(vararg items: Pair<View, Float>) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        items.forEach { (v, weight) ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        addView(helpButton(), LinearLayout.LayoutParams(dp(HELP_SIZE_DP), dp(HELP_SIZE_DP)).apply { leftMargin = dp(2) })
    }

    // A short tip above a page's buttons
    private fun LinearLayout.tip(text: String) = addView(ui.note("Tip: $text"), full())

    // What the last reading or Watch said, on a full page: plain bold writing (gold is kept for "do this now")
    private fun LinearLayout.pageNote(text: String) = addView(ui.text(text, 12f, Palette.TEXT, 600), full(4))

    // The same on the shrunk window. A reading that failed ("Couldn't read...") gets the warning sign, as it's the
    // note that matters most. 12 sp, the app's smallest writing.
    private fun smallNote(text: String, widest: Int? = null): View {
        val words = ui.text(text, 12f, Palette.TEXT, if (text.startsWith("Couldn't")) 400 else 600)
        widest?.let { words.maxWidth = it }
        if (!text.startsWith("Couldn't")) return words
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ui.icon("warning", Palette.CAUTION, 16))
            addView(words.apply { setPadding(dp(6), 0, 0, 0) })
        }
    }

    // The button that shows or hides a page's tap-it-in-yourself controls
    private fun LinearLayout.manualButton(open: Boolean, toggle: () -> Unit) =
        addView(button(if (open) "Hide manual solve" else "Solve manually") { toggle(); show() }, full(6))

    // Buttons for the shrunk window: small, side by side. The writing is a little lighter and closer to the button's
    // edges than on a full page, so the window is no bigger than it has to be during a raid.
    private fun smallButton(text: String, style: Ui.ButtonStyle = Ui.ButtonStyle.PLAIN, onClick: () -> Unit) =
        ui.button(text, style, onClick).apply {
            textSize = 12f
            typeface = ui.font(500)
            includeFontPadding = false
            minWidth = 0
            minHeight = dp(SMALL_BUTTON_DP)
            setPadding(dp(7), dp(6), dp(7), dp(6))
        }

    // An icon button the same height as the small buttons
    private fun smallIconButton(icon: String, name: String, onClick: () -> Unit) = FrameLayout(context).apply {
        minimumWidth = dp(SMALL_ICON_W_DP)
        minimumHeight = dp(SMALL_BUTTON_DP)
        contentDescription = name
        ui.press(this, Palette.RAISED, Ui.CORNER, Palette.RULE)
        addView(ui.icon(icon, Palette.TEXT, 16), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    private fun smallRow(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) leftMargin = dp(4) })
        }
    }

    // The small ? that shows or hides the page's instructions
    // (open: filled in the header colour, like a picked option)
    private fun helpButton() = ui.text("?", 15f, if (helpOpen) Palette.ON_HEAD else Palette.TEXT, 700).apply {
        gravity = Gravity.CENTER
        contentDescription = if (helpOpen) "Hide instructions" else "Show instructions"
        if (helpOpen) ui.press(this, Palette.HEAD, Ui.CORNER, Palette.BORDER) else ui.press(this, Palette.RAISED, Ui.CORNER, Palette.RULE)
        setOnClickListener { helpOpen = !helpOpen; show() }
    }

    // The instructions, only while the ? is on
    private fun LinearLayout.help(text: String) {
        if (!helpOpen) return
        addView(ui.card { addView(ui.text(text, 12f)) }, full(6))
    }

    private fun full(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    // A button that shares its row with others, so it drops the usual smallest width
    private fun button(text: String, style: Ui.ButtonStyle = Ui.ButtonStyle.PLAIN, onClick: () -> Unit) =
        ui.button(text, style, onClick).apply {
            minWidth = 0
            setPadding(dp(6), 0, dp(6), 0)
        }

    // A button only as wide as its word, beside some writing
    private fun rowButton(text: String, onClick: () -> Unit) =
        button(text, onClick = onClick).apply { setPadding(dp(12), 0, dp(12), 0) }

    private fun label(text: String, size: Float, bold: Boolean = false) =
        (if (buildingFor === context) ui else Ui(buildingFor)).text(text, size, Palette.TEXT, if (bold) 700 else 400)
}
