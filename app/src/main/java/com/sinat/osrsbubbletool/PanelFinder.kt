package com.sinat.osrsbubbletool

import android.graphics.Rect
import kotlin.math.abs

// Finds parts of the game screen by the thin black line the game draws around its windows:
// the side panel (inventory, equipment...), the spellbook tab button, and an open rune pouch.
// They're always the same shape, so the tools can find them instead of you marking them by hand.
// The finding itself has no Android parts (Box, not Rect), so it can be tested on a computer.
object PanelFinder {

    // An area of the screen; right and bottom are just outside it, as with Android's Rect
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        fun toRect() = Rect(left, top, right, bottom)
    }

    private class Line(val at: Int, val start: Int, val length: Int)

    private const val BLACK = 80          // r + g + b below this: the black outline (or a dark scene)
    private const val NEARLY_BLACK = 150

    // The side panel (inventory, equipment, spellbook...): a bit taller than wide, with a stone frame just inside its
    // black outline and the column of tab buttons beside it. Looking for a black line alone isn't enough: in a dark
    // place (a cave, the Inferno) the scene is black too, so the outline seemed to go on past the panel's corners and
    // the box came out a few pixels too big, or none was found (a player's report, December 2026: every item was then
    // read slightly out of place). The frame is drawn the same whatever is behind it.
    // On some screen sizes the thin outline is drawn half over the scene beside it and isn't quite black, so if nothing
    // is found, a dark grey line is accepted too.
    // whole: only a panel with nothing over its edges (Gear Loadouts keeps a picture of it, so it waits for a menu to
    // go); otherwise some of each side can be covered.
    fun findPanel(p: LightBoxReader.PixelSource, whole: Boolean = false): Box? {
        val least = if (whole) WHOLE_SIDE else MIN_SIDE
        return findFramed(p, BLACK, least) ?: findFramed(p, NEARLY_BLACK, least)
    }

    private fun findFramed(p: LightBoxReader.PixelSource, dark: Int, least: Float): Box? {
        val edges = framedEdges(p, dark)
        class Found(val box: Box, val shows: Float)
        val found = ArrayList<Found>()
        for (left in edges.left) for (right in edges.right) {
            val width = right - left
            if (width < MIN_PANEL_WIDTH) continue
            for (top in edges.top) for (bottom in edges.bottom) {
                val height = bottom - top
                if (height < width * PANEL_MIN_ASPECT || height > width * PANEL_MAX_ASPECT) continue
                val sides = floatArrayOf(sideShows(p, dark, left, top, bottom, 1, 0), sideShows(p, dark, right, top, bottom, -1, 0),
                    sideShows(p, dark, top, left, right, 0, 1), sideShows(p, dark, bottom, left, right, 0, -1))
                // the inside of the black outline
                if (sides.all { it >= least }) found.add(Found(Box(left + 1, top + 1, right, bottom), sides.sum()))
            }
        }
        // The outline is a pixel or two thick, and thicker still against a black scene: of the boxes whose sides show
        // about as well, the smallest (the outline's inner edge, the same whatever is behind the panel)
        val good = found.filter { hasTabButtons(p, it.box) }
        val most = good.maxOfOrNull { it.shows } ?: return null
        return good.filter { it.shows >= most - 0.15f }.minByOrNull { it.box.width * it.box.height }?.box
    }

    private const val MIN_PANEL_WIDTH = 100
    private const val PANEL_MIN_ASPECT = 1.27f    // the side panel is 1.35 times as tall as wide
    private const val PANEL_MAX_ASPECT = 1.43f
    private const val MIN_SIDE = 0.55f            // how much of each side must show (a tooltip can cover some)
    private const val WHOLE_SIDE = 0.9f           // and for a panel with nothing over it
    private const val EDGE_GAP = 6                // pixels an edge may be broken for (specks, a compressed picture)
    private const val SIDE_SPOTS = 60             // places looked at along each side

    // How much of one side of a box shows as the panel's outline: black, with the frame's stone 3 and 5 pixels inside
    // it. at: the side's column (a left or right side) or row; from, to: its two ends; dx, dy: which way is inside.
    private fun sideShows(p: LightBoxReader.PixelSource, dark: Int, at: Int, from: Int, to: Int, dx: Int, dy: Int): Float {
        var shows = 0
        for (i in 0 until SIDE_SPOTS) {
            val along = from + (to - from) * (i + 2) / (SIDE_SPOTS + 3)   // (not the corners, which are drawn differently)
            if (if (dx != 0) isEdge(p, dark, at, along, dx, 0) else isEdge(p, dark, along, at, 0, dy)) shows++
        }
        return shows / SIDE_SPOTS.toFloat()
    }

    private fun isEdge(p: LightBoxReader.PixelSource, dark: Int, x: Int, y: Int, dx: Int, dy: Int): Boolean {
        val farX = x + 5 * dx; val farY = y + 5 * dy
        if (farX < 0 || farY < 0 || farX >= p.width || farY >= p.height) return false
        return isDark(p.rgb(x, y), dark) && isFrame(p.rgb(x + 3 * dx, y + 3 * dy)) && isFrame(p.rgb(farX, farY))
    }

    private fun isDark(c: Int, limit: Int) = ((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF) < limit

    // The columns and rows that could be a side of the panel
    private class Edges(val left: List<Int>, val right: List<Int>, val top: List<Int>, val bottom: List<Int>)

    // The side panel's frame: a warm grey stone (about 80 to 110 red, a little less green, less blue still)
    private fun isFrame(c: Int): Boolean {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        return r in 62..128 && r - g in 0..18 && g - b in 1..32 && r - b in 8..44
    }

    // Every column and row with a stretch of black line that has the frame's stone beside it. (Only a stretch: the
    // whole side is checked by sideShows, as something can cover part of it.)
    private fun framedEdges(p: LightBoxReader.PixelSource, dark: Int): Edges {
        val w = p.width; val h = p.height
        val tall = maxOf(40, h / 16); val wide = maxOf(40, w / 36)
        val left = Stretches(w, tall); val right = Stretches(w, tall); val top = Stretches(h, wide); val bottom = Stretches(h, wide)
        for (y in 0 until h) for (x in 0 until w) {
            if (!isDark(p.rgb(x, y), dark)) continue
            if (isEdge(p, dark, x, y, 1, 0)) left.add(x, y)
            if (isEdge(p, dark, x, y, -1, 0)) right.add(x, y)
            if (isEdge(p, dark, x, y, 0, 1)) top.add(y, x)
            if (isEdge(p, dark, x, y, 0, -1)) bottom.add(y, x)
        }
        return Edges(left.long(), right.long(), top.long(), bottom.long())
    }

    // For each line (a column or a row), its longest stretch of edge pixels, given one by one in order
    private class Stretches(lines: Int, private val least: Int) {
        private val from = IntArray(lines)
        private val last = IntArray(lines) { Int.MIN_VALUE / 2 }
        private val longest = IntArray(lines)

        fun add(line: Int, at: Int) {
            if (at - last[line] > EDGE_GAP + 1) from[line] = at
            last[line] = at
            if (at - from[line] + 1 > longest[line]) longest[line] = at - from[line] + 1
        }

        // The lines with a long enough stretch (if there are very many, the longest ones)
        fun long(): List<Int> = longest.indices.filter { longest[it] >= least }.sortedByDescending { longest[it] }.take(MOST_LINES)
    }

    private const val MOST_LINES = 40

    // A tab button's box: they're in two columns right of the panel, 7 rows (the panel and the 7 rows are as tall)
    private fun tabButton(panel: Box, column: Int, row: Int): Box {
        val left = panel.right + panel.width * 0.012f + column * panel.width * 0.198f
        val colW = panel.width * 0.198f
        val rowH = panel.height / 7f
        return Box(left.toInt(), (panel.top + row * rowH).toInt(), (left + colW).toInt(), (panel.top + (row + 1) * rowH).toInt())
    }

    // A tab button's colour (red, green, blue), from a band just inside its edge (its picture is in the middle), or
    // null if it's off the screen
    private fun buttonColour(p: LightBoxReader.PixelSource, panel: Box, column: Int, row: Int): IntArray? {
        val button = tabButton(panel, column, row)
        var r = 0; var g = 0; var b = 0; var n = 0
        for (fx in floatArrayOf(0.12f, 0.16f, 0.84f, 0.88f)) for (fy in floatArrayOf(0.12f, 0.16f, 0.84f, 0.88f)) {
            val x = (button.left + button.width * fx).toInt(); val y = (button.top + button.height * fy).toInt()
            if (x < 0 || y < 0 || x >= p.width || y >= p.height) continue
            val c = p.rgb(x, y)
            r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; n++
        }
        return if (n == 0) null else intArrayOf(r / n, g / n, b / n)
    }

    // The spellbook tab button, whose picture shows which spellbook you're on: left column, 4th row down
    fun spellbookTab(panel: Box): Box = tabButton(panel, 0, 3)

    // Whether a tab is the open one: its button is red (119, 51, 40), the others brownish grey (88, 78, 64). The
    // inventory is column 0 row 0, the equipment column 0 row 1.
    fun tabOpen(p: LightBoxReader.PixelSource, panel: Box, column: Int, row: Int): Boolean {
        val c = buttonColour(p, panel, column, row) ?: return false
        return c[0] - c[1] > 40
    }

    // Whether the 14 tab buttons are beside a box: most of them the buttons' brownish grey (about 87, 77, 63), or red
    // for the open one
    private fun hasTabButtons(p: LightBoxReader.PixelSource, panel: Box): Boolean {
        var buttons = 0
        for (column in 0 until 2) for (row in 0 until 7) {
            val (r, g, b) = buttonColour(p, panel, column, row) ?: continue
            val grey = r in 40..140 && r - g in 4..20 && g - b in 6..22
            val red = r - g > 40
            if (grey || red) buttons++
        }
        return buttons >= MIN_TAB_BUTTONS
    }

    // Whether a side panel found earlier is still there: its tab buttons are still beside it (a few pixels each, far
    // cheaper than finding it again)
    fun stillThere(p: LightBoxReader.PixelSource, panel: Box): Boolean = hasTabButtons(p, panel)

    private const val MIN_TAB_BUTTONS = 11   // of 14 (a few can be covered: a tooltip, a highlighted tab)

    const val INVENTORY_TAB = 0   // its row (in column 0)
    const val EQUIPMENT_TAB = 1

    // An open rune pouch's window (it's almost square), or null if none is open. Its frame is checked too: in a dark
    // place, any part of the black scene can look like a window's outline.
    fun runePouchWindow(p: LightBoxReader.PixelSource): Box? = biggestOutline(p, 0.85f, 1.0f) { it.height >= p.height * MIN_POUCH_HEIGHT && hasPouchFrame(p, it) }

    // The part of an open rune pouch's window with the runes and their amounts, without its title, the pouch's pictures
    // and the inventory under them. They're in the same place whichever pouch it is: a divine one's 4 runes reach a
    // little further out than a regular one's 3 (measured on the owner's six screenshots, December 2026).
    fun runePouchRunes(window: Box) = Box(window.left + (window.width * 0.215f).toInt(), window.top + (window.height * 0.178f).toInt(),
        window.left + (window.width * 0.787f).toInt(), window.top + (window.height * 0.298f).toInt())

    private const val MIN_POUCH_HEIGHT = 0.3f   // of the screen's (it's 0.63 on the owner's phone)

    // Whether a box has the rune pouch window's brown just inside its frame (about 71, 63, 51), all the way round. (The
    // side panel's frame and the tab buttons are lighter: 227 in all, not 185.)
    private fun hasPouchFrame(p: LightBoxReader.PixelSource, box: Box): Boolean {
        val deep = maxOf(4, (box.width * 0.02f).toInt())
        var most = 0
        for (side in 0 until 4) {
            var brown = 0
            for (i in 1..20) {
                val x = when (side) { 0 -> box.left + deep; 1 -> box.right - 1 - deep; else -> box.left + box.width * i / 21 }
                val y = when (side) { 2 -> box.top + deep; 3 -> box.bottom - 1 - deep; else -> box.top + box.height * i / 21 }
                if (x < 0 || y < 0 || x >= p.width || y >= p.height) continue
                val c = p.rgb(x, y)
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                if (r + g + b in 160..212 && r - b in 8..36) brown++
            }
            if (brown >= 14) most++
        }
        return most == 4
    }

    // The biggest window outlined in black whose height / width is between minAspect and maxAspect, and that `accept`
    // agrees is the window looked for
    private fun biggestOutline(p: LightBoxReader.PixelSource, minAspect: Float, maxAspect: Float, accept: (Box) -> Boolean = { true }): Box? {
        val w = p.width
        val h = p.height
        fun black(x: Int, y: Int) = isDark(p.rgb(x, y), BLACK)

        // Every long black run in each row, and the longest in each column. Gaps of up to 2 pixels are allowed,
        // so a speck of noise in the line doesn't break it. (Every run in a row, not just the longest: in a dark
        // scene, the floor beside the panel can make a longer black run in the same row as its top edge.)
        val colBest = IntArray(w); val colStart = IntArray(w); val colRun = IntArray(w); val colGap = IntArray(w)
        val rows = mutableListOf<Line>()
        val longRow = w * 0.12f
        for (y in 0 until h) {
            var run = 0; var gap = 0
            for (x in 0 until w) {
                if (black(x, y)) {
                    run += 1 + gap; gap = 0
                    colRun[x] += 1 + colGap[x]; colGap[x] = 0
                    if (colRun[x] > colBest[x]) { colBest[x] = colRun[x]; colStart[x] = y - colRun[x] + 1 }
                } else {
                    if (run > 0 && ++gap > 2) {
                        // the run ended 3 pixels back
                        if (run >= longRow) rows.add(Line(y, x - gap - run + 1, run))
                        run = 0; gap = 0
                    }
                    if (colRun[x] > 0 && ++colGap[x] > 2) { colRun[x] = 0; colGap[x] = 0 }
                }
            }
            if (run >= longRow) rows.add(Line(y, w - gap - run, run))
        }
        val cols = (0 until w).filter { colBest[it] >= h * 0.3f }.map { Line(it, colStart[it], colBest[it]) }
        if (rows.size < 2 || cols.size < 2) return null

        // A top and bottom edge the same width, with a left and right edge joining them
        var best: Box? = null
        for (i in rows.indices) for (j in i + 1 until rows.size) {
            val top = rows[i]; val bottom = rows[j]
            val height = bottom.at - top.at
            if (height < 20) continue
            // Where both edges overlap (something dark beside a line can make it look longer)
            val from = maxOf(top.start, bottom.start)
            val to = minOf(top.start + top.length, bottom.start + bottom.length)
            // Quick checks before the slower search for side edges (dark scenes give hundreds of rows):
            // the width can't be more than the overlap (plus a little), nor under 0.8 × the shorter edge
            val span = to - from
            if (span < 30) continue
            if (height > maxAspect * (span + 10)) continue
            if (height < minAspect * 0.8f * minOf(top.length, bottom.length)) continue
            // Side edges: long black lines that run from the top edge down to (nearly) the bottom edge. A line may
            // start higher up: something dark above the window can carry it on past the top edge.
            val near = height * 0.03f + 6
            val sides = cols.filter {
                it.at in (from - 5)..(to + 5) &&
                    it.start <= top.at + near && it.start + it.length >= top.at + height * 0.9f
            }
            // the lines nearest the ends of the top and bottom edges
            val mid = (from + to) / 2
            val leftLine = sides.filter { it.at < mid }.minByOrNull { abs(it.at - (from - 1)) } ?: continue
            val rightLine = sides.filter { it.at > mid }.minByOrNull { abs(it.at - to) } ?: continue
            val width = rightLine.at - leftLine.at
            if (width < 40 || width < 0.8f * minOf(top.length, bottom.length)) continue
            val aspect = height / width.toFloat()
            if (aspect !in minAspect..maxAspect) continue
            // the inside of the black outline
            val r = Box(leftLine.at + 1, top.at + 1, rightLine.at, bottom.at)
            if ((best == null || r.width * r.height > best.width * best.height) && accept(r)) best = r
        }
        return best
    }
}
